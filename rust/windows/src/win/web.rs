//! The pages: one WebView2 for each tab, drawn into a layer of the window.
use super::{Shared, keys, scene::{PageVisual, Scene}, sys};
use crate::{guard::{Verdict, data_url}, win::later};
use frost::{Cmd, Event, TabId, app::{MenuItem, PageError}, egui::{Key, Pos2, Rect}, i18n::tr, safe::Keep, store::{self, Download, DownloadState}, urls};
use frost_keys::vault::{Field, Known as Fit, Offer};
use std::{cell::{Cell, RefCell}, collections::{HashMap, HashSet}, path::{Path, PathBuf}, rc::Rc};
use webview2_com::{Microsoft::Web::WebView2::Win32::*, *};
use windows::{
    Win32::{
        Foundation::{HWND, POINT, RECT},
        System::Com::{IStream, STATSTG, STATFLAG_NONAME, STREAM_SEEK_SET, StructuredStorage::CreateStreamOnHGlobal},
        UI::{Input::KeyboardAndMouse::*, Shell::{FOLDERID_Downloads, SHCreateMemStream}, WindowsAndMessaging::HCURSOR},
    },
    core::{BOOL, HSTRING, Interface, PCWSTR, PWSTR, Result, w},
};


/// Text and yes-or-no answers come back through pointers.
fn text(f: impl FnOnce(*mut PWSTR) -> Result<()>) -> String { let mut p = PWSTR::null(); if f(&mut p).is_ok() { take_pwstr(p) } else { String::new() } }
fn yes(f: impl FnOnce(*mut BOOL) -> Result<()>) -> bool { let mut b = BOOL(0); let _ = f(&mut b); b.as_bool() }
macro_rules! get { ($t:ty, $f:expr) => {{ let mut v: $t = Default::default(); let _ = $f(&mut v); v }}; }

/// What the handlers of one page share.
struct Known { private: bool, page: RefCell<String>, target: RefCell<String>, exceptions: RefCell<HashSet<String>>, generic: Cell<bool>, middle: Cell<f64>, failed: RefCell<Option<(String, PageError)>>, forced: Cell<bool>, own: Cell<bool>, offers: RefCell<Vec<Offer>>, typed: RefCell<Option<Typed>>, user: RefCell<(String, f64)> }
/// What somebody has just signed in with; it is asked about once it turns out to be right.
struct Typed { url: String, name: String, password: String, at: f64 }

pub struct Page { ctl: ICoreWebView2Controller, comp: ICoreWebView2CompositionController, view: ICoreWebView2, pub look: PageVisual, known: Rc<Known>, bounds: RECT, visible: bool, dark: bool, scripts: Rc<RefCell<Vec<String>>> }

enum Waiting {
    Window { args: ICoreWebView2NewWindowRequestedEventArgs, later: ICoreWebView2Deferral, from: TabId, background: bool },
    Menu { args: ICoreWebView2ContextMenuRequestedEventArgs, later: ICoreWebView2Deferral, link: String, words: String, private: bool },
    Permit { args: ICoreWebView2PermissionRequestedEventArgs, later: ICoreWebView2Deferral },
    App { url: String },
    Login { args: ICoreWebView2BasicAuthenticationRequestedEventArgs, later: ICoreWebView2Deferral },
    Save { url: String, name: String, password: String },
}

pub struct Web {
    sh: Rc<Shared>,
    hwnd: HWND,
    env: Option<ICoreWebView2Environment>,
    pages: HashMap<TabId, Page>,
    /// Asked for before their page was there.
    early: Vec<Cmd>,
    making: HashSet<TabId>,
    waiting: HashMap<u64, Waiting>,
    downloads: HashMap<u64, ICoreWebView2DownloadOperation>,
    next: u64,
    pub current: Option<TabId>,
    pub area: Rect,
    /// Pixels to a point of the interface, and to a point of a page.
    pub scale: f32,
    pub dpi: f32,
    clear: bool,
    pub dark: bool,
    pub failed: bool,
}

fn env10(e: &ICoreWebView2Environment) -> Result<ICoreWebView2Environment10> { e.cast() }

impl Web {
    pub fn new(sh: Rc<Shared>, hwnd: HWND, dir: &Path) -> Self {
        let options = CoreWebView2EnvironmentOptions::default();
        unsafe {
            options.set_additional_browser_arguments("--autoplay-policy=user-gesture-required --enable-features=OverlayScrollbar,msOverlayScrollbarWinStyle,FluentOverlayScrollbar --disable-features=msSmartScreenProtection,msEdgeSidebarV2".into());
            options.set_scroll_bar_style(COREWEBVIEW2_SCROLLBAR_STYLE_FLUENT_OVERLAY);
            options.set_language(if frost::i18n::polish() { "pl" } else { "en" }.into());
        }
        let options: ICoreWebView2EnvironmentOptions = options.into();
        let s = sh.clone();
        let made = CreateCoreWebView2EnvironmentCompletedHandler::create(Box::new(move |r, env| { later(&s, move |w| match (r, env) { (Ok(()), Some(e)) => w.start(e), _ => w.failed = true }); Ok(()) }));
        let ok = unsafe { CreateCoreWebView2EnvironmentWithOptions(PCWSTR::null(), &HSTRING::from(dir.join("Pages").as_path()), &options, &made) };
        Web { sh, hwnd, env: None, pages: HashMap::new(), early: vec![], making: HashSet::new(), waiting: HashMap::new(), downloads: HashMap::new(), next: 1, current: None, area: Rect::ZERO, scale: 1.0, dpi: 1.0, clear: false, dark: false, failed: ok.is_err() }
    }
    fn start(&mut self, e: ICoreWebView2Environment) { self.env = Some(e); for c in std::mem::take(&mut self.early) { self.run(c); } }
    fn wait(&mut self, w: Waiting) -> u64 { self.next += 1; self.waiting.insert(self.next, w); self.next }

    // ---------------------------------------------------------------- new pages

    fn make(&mut self, id: TabId, private: bool, then: impl FnOnce(&mut Web, &ICoreWebView2) + 'static) {
        let Some(env) = self.env.clone() else { return };
        self.making.insert(id);
        let sh = self.sh.clone();
        let done = CreateCoreWebView2CompositionControllerCompletedHandler::create(Box::new(move |r, comp| {
            later(&sh, move |w| {
                // it may have been closed while it was being made
                let wanted = w.making.remove(&id);
                match (r, comp) {
                    (Ok(()), Some(c)) if wanted => match w.dress(id, private, c) { Ok(v) => { then(w, &v); w.catch_up(id); } Err(_) => w.sh.event(Event::Crashed { id }) },
                    (_, Some(c)) => { if let Ok(c) = c.cast::<ICoreWebView2Controller>() { let _ = unsafe { c.Close() }; } }
                    _ => w.sh.event(Event::Crashed { id }),
                }
            });
            Ok(())
        }));
        let r = (|| unsafe {
            let e = env10(&env)?;
            let o = e.CreateCoreWebView2ControllerOptions()?;
            o.SetIsInPrivateModeEnabled(private)?;
            e.CreateCoreWebView2CompositionControllerWithOptions(self.hwnd, &o, &done)
        })();
        if r.is_err() { self.making.remove(&id); self.failed = true; }
    }
    fn catch_up(&mut self, id: TabId) {
        let (mine, rest) = std::mem::take(&mut self.early).into_iter().partition(|c| about(c) == Some(id));
        self.early = rest;
        for c in mine { self.run(c); }
    }

    fn dress(&mut self, id: TabId, private: bool, comp: ICoreWebView2CompositionController) -> Result<ICoreWebView2> {
        let sh = self.sh.clone();
        let look = sh.scene.borrow().as_ref().ok_or(windows::core::Error::empty())?.page()?;
        let known = Rc::new(Known { private, own: Cell::new(false), page: Default::default(), target: Default::default(), exceptions: Default::default(), generic: Cell::new(true), middle: Cell::new(-9.0), failed: Default::default(), forced: Cell::new(false), offers: Default::default(), typed: Default::default(), user: Default::default() });
        unsafe {
            let ctl: ICoreWebView2Controller = comp.cast()?;
            let v = ctl.CoreWebView2()?;
            comp.SetRootVisualTarget(&look.inner)?;
            if let Ok(c) = ctl.cast::<ICoreWebView2Controller3>() { let _ = c.SetShouldDetectMonitorScaleChanges(false); let _ = c.SetRasterizationScale(self.dpi as f64); }
            let s = v.Settings()?;
            let _ = s.SetIsStatusBarEnabled(true);
            let _ = s.SetIsBuiltInErrorPageEnabled(false);
            let _ = s.SetAreHostObjectsAllowed(false);
            if let Ok(s) = s.cast::<ICoreWebView2Settings3>() { let _ = s.SetAreBrowserAcceleratorKeysEnabled(false); }
            let mut t = 0i64;
            let mut tok = || &mut t as *mut i64;

            // ---- where it is and how it goes ----
            let (h, k) = (sh.clone(), known.clone());
            v.add_NavigationStarting(&NavigationStartingEventHandler::create(Box::new(move |v, a| {
                let (Some(v), Some(a)) = (v, a) else { return Ok(()) };
                let uri = text(|p| a.Uri(p));
                let (by_hand, again) = (yes(|b| a.IsUserInitiated(b)), yes(|b| a.IsRedirected(b)));
                if h.prefs(|p| p.clean_links) && by_hand && !again && !a.RequestHeaders().is_ok_and(|r| yes(|b| r.Contains(w!("Content-Type"), b))) {
                    let c = urls::clean(&uri);
                    if c != uri { let _ = a.SetCancel(true); return v.Navigate(&HSTRING::from(c)); }
                }
                *k.target.borrow_mut() = uri;
                h.event(Event::Started { id });
                Ok(())
            })), tok())?;
            let (h, k) = (sh.clone(), known.clone());
            v.add_ContentLoading(&ContentLoadingEventHandler::create(Box::new(move |v, a| {
                let Some(v) = v else { return Ok(()) };
                if a.is_some_and(|a| yes(|b| a.IsErrorPage(b))) { return Ok(()); }
                let uri = text(|p| v.Source(p));
                *k.page.borrow_mut() = uri.clone();
                if h.prefs(|p| p.block_ads) {
                    let l = h.guard.borrow().look(&uri);
                    *k.exceptions.borrow_mut() = l.exceptions;
                    k.generic.set(l.generic);
                    // those for YouTube are there already, from before the page began
                    let js = format!("{}{}", if youtube(&uri) { String::new() } else { l.script }, style(&l.css));
                    if !js.is_empty() { let _ = v.ExecuteScript(&HSTRING::from(js), None); }
                }
                h.event(Event::Painted { id });
                Ok(())
            })), tok())?;
            let h = sh.clone();
            v.add_SourceChanged(&SourceChangedEventHandler::create(Box::new(move |v, _| { if let Some(v) = v { h.event(Event::Url { id, url: text(|p| v.Source(p)) }); } Ok(()) })), tok())?;
            let h = sh.clone();
            v.add_HistoryChanged(&HistoryChangedEventHandler::create(Box::new(move |v, _| { if let Some(v) = v { h.event(Event::History { id, back: yes(|b| v.CanGoBack(b)), forward: yes(|b| v.CanGoForward(b)) }); } Ok(()) })), tok())?;
            let h = sh.clone();
            v.add_DocumentTitleChanged(&DocumentTitleChangedEventHandler::create(Box::new(move |v, _| { if let Some(v) = v { h.event(Event::Title { id, title: text(|p| v.DocumentTitle(p)) }); } Ok(()) })), tok())?;
            let (h, k) = (sh.clone(), known.clone());
            v.add_NavigationCompleted(&NavigationCompletedEventHandler::create(Box::new(move |_, a| {
                let Some(a) = a else { return Ok(()) };
                let code = a.cast::<ICoreWebView2NavigationCompletedEventArgs2>().map_or(0, |a| get!(i32, |p| a.HttpStatusCode(p)));
                let why = get!(COREWEBVIEW2_WEB_ERROR_STATUS, |p| a.WebErrorStatus(p));
                if h.trace { eprintln!("{:7.2} status {why:?} http {code}", h.now()); }
                let error = if yes(|b| a.IsSuccess(b)) || code > 0 { None } else {
                    // the engine tries a dead address again by itself and gives up halfway
                    let to = k.target.borrow();
                    reason(why).or_else(|| k.failed.borrow().as_ref().filter(|(u, _)| *u == *to).map(|(_, e)| *e))
                };
                *k.failed.borrow_mut() = error.map(|e| (k.target.borrow().clone(), e));
                h.event(Event::Finished { id, error });
                Ok(())
            })), tok())?;
            let h = sh.clone();
            v.add_ProcessFailed(&ProcessFailedEventHandler::create(Box::new(move |_, a| {
                let k = a.map(|a| get!(COREWEBVIEW2_PROCESS_FAILED_KIND, |p| a.ProcessFailedKind(p)));
                if matches!(k, Some(COREWEBVIEW2_PROCESS_FAILED_KIND_RENDER_PROCESS_EXITED | COREWEBVIEW2_PROCESS_FAILED_KIND_BROWSER_PROCESS_EXITED)) { h.event(Event::Crashed { id }); }
                Ok(())
            })), tok())?;
            let h = sh.clone();
            v.add_WindowCloseRequested(&WindowCloseRequestedEventHandler::create(Box::new(move |_, _| { h.event(Event::Closed { id }); Ok(()) })), tok())?;
            let h = sh.clone();
            v.add_ContainsFullScreenElementChanged(&ContainsFullScreenElementChangedEventHandler::create(Box::new(move |v, _| { if let Some(v) = v { h.event(Event::Fullscreen { id, on: yes(|b| v.ContainsFullScreenElement(b)) }); } Ok(()) })), tok())?;
            let h = sh.clone();
            ctl.add_ZoomFactorChanged(&ZoomFactorChangedEventHandler::create(Box::new(move |c, _| { if let Some(c) = c { h.event(Event::Zoomed { id, factor: get!(f64, |p| c.ZoomFactor(p)) as f32 }); } Ok(()) })), tok())?;

            // ---- what the page says ----
            let (h, k) = (sh.clone(), known.clone());
            v.add_WebMessageReceived(&WebMessageReceivedEventHandler::create(Box::new(move |v, a| {
                let (Some(v), Some(a)) = (v, a) else { return Ok(()) };
                let Ok(m) = serde_json::from_str::<serde_json::Value>(&text(|p| a.WebMessageAsJson(p))) else { return Ok(()) };
                let n = |x: &serde_json::Value| x.as_f64().unwrap_or(0.0) as f32;
                match m["k"].as_str() {
                    Some("scroll") => h.event(Event::Scrolled { id, by: n(&m["by"]), y: n(&m["y"]) }),
                    Some("icon") if !k.private => {
                        let (url, from) = (text(|p| a.Source(p)), m["u"].as_str().unwrap_or("").to_string());
                        if from.starts_with("http") && from.len() < 2000 && h.pictured.borrow_mut().insert(frost::urls::host(&url)) {
                            let line = h.far();
                            std::thread::spawn(move || if let Some((w, h, rgba)) = super::sys::get(&from).and_then(|b| crate::icon::read(&b)) { line.send(Event::Icon { id, url, w, h, rgba }); });
                        }
                    }
                    Some("own") => if k.own.get() { own(&v, true); },
                    Some("top") => { let c = |i: usize| n(&m["c"][i]).clamp(0.0, 255.0) as u8; h.event(Event::TopColor { id, rgb: [c(0), c(1), c(2)] }); }
                    Some("ground") => {
                        let c = |i: usize| n(&m["c"][i]).clamp(0.0, 255.0) as u8;
                        let rgb = [c(0), c(1), c(2)];
                        // a page made dark by force still says it is white
                        let light = rgb.iter().map(|v| *v as u32).sum::<u32>() > 480;
                        h.event(Event::Ground { id, rgb: if light && k.forced.get() { [0x12, 0x12, 0x12] } else { rgb } });
                    }
                    Some("names") if k.generic.get() && h.prefs(|p| p.block_ads) => {
                        let list = |x: &serde_json::Value| x.as_array().map(|a| a.iter().filter_map(|s| s.as_str().map(String::from)).take(5000).collect::<Vec<_>>()).unwrap_or_default();
                        let css = h.guard.borrow().named(&list(&m["c"]), &list(&m["i"]), &k.exceptions.borrow());
                        if !css.is_empty() { let _ = v.ExecuteScript(&HSTRING::from(style(&css)), None); }
                    }
                    // whose page it is, the engine says and not the page
                    Some("field") => {
                        let field = match m["f"].as_str() { Some("name") => Field::Name, Some("password") => Field::Password, Some("mail") => Field::Mail, _ => Field::Person };
                        let all = h.safe.get().offers(&text(|p| a.Source(p)), field, m["v"].as_str().unwrap_or(""));
                        let r = [0, 1, 2, 3].map(|i| n(&m["r"][i]));
                        let list = keys::offers(&all);
                        *k.offers.borrow_mut() = all;
                        if list.is_empty() { h.event(Event::OffersGone { id }); return Ok(()); }
                        later(&h, move |w| {
                            let at = [w.area.left() + r[0] / w.scale, w.area.top() + r[1] / w.scale, r[2] / w.scale, r[3] / w.scale];
                            if at.iter().all(|v| v.is_finite()) { w.sh.event(Event::Offers { id, at, list }); }
                        });
                    }
                    Some("blur") => h.event(Event::OffersGone { id }),
                    Some("user") => *k.user.borrow_mut() = (m["name"].as_str().unwrap_or("").chars().take(500).collect(), h.now()),
                    Some("login") if !private && h.prefs(|p| p.save_passwords) => {
                        let s = |x: &serde_json::Value| x.as_str().filter(|s| s.len() < 5000).unwrap_or("").to_owned();
                        let (mut name, password) = (s(&m["name"]), s(&m["password"]));
                        // the name may have been on the page before
                        let user = k.user.borrow();
                        if name.is_empty() && h.now() - user.1 < 600.0 { name = user.0.clone(); }
                        if !password.is_empty() { *k.typed.borrow_mut() = Some(Typed { url: text(|p| a.Source(p)), name, password, at: h.now() }); }
                    }
                    Some("out") => { k.typed.take(); }
                    Some("in") => if let Some(t) = k.typed.take().filter(|t| h.now() - t.at < 120.0) {
                        let again = match h.safe.get().know(&t.url, &t.name, &t.password) { Fit::New => false, Fit::Changed(_) => true, Fit::Same | Fit::Never => return Ok(()) };
                        later(&h, move |w| {
                            let (host, name) = (urls::host(&t.url), t.name.clone());
                            let token = w.wait(Waiting::Save { url: t.url, name: t.name, password: t.password });
                            w.sh.event(Event::AskSave { id, token, host, name, again });
                        });
                    },
                    _ => {}
                }
                Ok(())
            })), tok())?;

            // ---- ads ----
            let (h, k, e) = (sh.clone(), known.clone(), self.env.clone().unwrap());
            v.add_WebResourceRequested(&WebResourceRequestedEventHandler::create(Box::new(move |_, a| {
                let Some(a) = a else { return Ok(()) };
                if !h.prefs(|p| p.block_ads) { return Ok(()); }
                let uri = text(|p| a.Request().and_then(|r| r.Uri(p)));
                let what = get!(COREWEBVIEW2_WEB_RESOURCE_CONTEXT, |p| a.ResourceContext(p));
                let target = k.target.borrow();
                if what == COREWEBVIEW2_WEB_RESOURCE_CONTEXT_DOCUMENT && (uri == *target || target.split('#').next() == uri.split('#').next()) { return Ok(()); }
                let page = k.page.borrow();
                let from = if page.starts_with("http") { &*page } else { &*target };
                match h.guard.borrow().blocks(&uri, from, kind(what)) {
                    Verdict::Pass => {}
                    Verdict::Block => { a.SetResponse(&e.CreateWebResourceResponse(None, 403, w!("Blocked"), w!("Access-Control-Allow-Origin: *"))?)?; h.event(Event::Blocked { id }); }
                    Verdict::Instead(d) => if let Some((mime, body)) = data_url(&d) {
                        a.SetResponse(&e.CreateWebResourceResponse(SHCreateMemStream(Some(&body)).as_ref(), 200, w!("OK"), &HSTRING::from(format!("Content-Type: {mime}\r\nAccess-Control-Allow-Origin: *")))?)?;
                        h.event(Event::Blocked { id });
                    }
                }
                Ok(())
            })), tok())?;
            match v.cast::<ICoreWebView2_22>() {
                Ok(v) => v.AddWebResourceRequestedFilterWithRequestSourceKinds(w!("*"), COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL, COREWEBVIEW2_WEB_RESOURCE_REQUEST_SOURCE_KINDS_ALL)?,
                Err(_) => { #[allow(deprecated)] v.AddWebResourceRequestedFilter(w!("*"), COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL)?; }
            }

            // ---- things it asks for ----
            let (h, k) = (sh.clone(), known.clone());
            v.add_NewWindowRequested(&NewWindowRequestedEventHandler::create(Box::new(move |_, a| {
                let Some(a) = a else { return Ok(()) };
                let (url, wanted) = (text(|p| a.Uri(p)), yes(|b| a.IsUserInitiated(b)));
                let bad = h.prefs(|p| p.block_ads) && h.guard.borrow().blocks(&url, &k.page.borrow(), "popup") != Verdict::Pass;
                let background = (GetKeyState(VK_CONTROL.0 as i32) < 0 || h.now() - k.middle.get() < 1.0) && GetKeyState(VK_SHIFT.0 as i32) >= 0;
                let d = a.GetDeferral()?;
                let block = bad || (!wanted && h.prefs(|p| p.block_popups));
                later(&h, move |w| {
                    let token = w.wait(Waiting::Window { args: a, later: d, from: id, background });
                    w.sh.event(if block { Event::PopupBlocked { from: id, token, url } } else { Event::NewTab { from: id, token, background } });
                });
                Ok(())
            })), tok())?;
            let h = sh.clone();
            v.add_PermissionRequested(&PermissionRequestedEventHandler::create(Box::new(move |_, a| {
                let Some(a) = a else { return Ok(()) };
                let kind = match get!(COREWEBVIEW2_PERMISSION_KIND, |p| a.PermissionKind(p)) {
                    COREWEBVIEW2_PERMISSION_KIND_CAMERA => "camera", COREWEBVIEW2_PERMISSION_KIND_MICROPHONE => "microphone", COREWEBVIEW2_PERMISSION_KIND_GEOLOCATION => "location",
                    COREWEBVIEW2_PERMISSION_KIND_NOTIFICATIONS => "notifications", COREWEBVIEW2_PERMISSION_KIND_CLIPBOARD_READ => "clipboard",
                    COREWEBVIEW2_PERMISSION_KIND_MULTIPLE_AUTOMATIC_DOWNLOADS => "downloads", COREWEBVIEW2_PERMISSION_KIND_FILE_READ_WRITE => "files",
                    COREWEBVIEW2_PERMISSION_KIND_AUTOPLAY => return a.SetState(COREWEBVIEW2_PERMISSION_STATE_DEFAULT),
                    _ => "other",
                };
                let origin = origin(&text(|p| a.Uri(p)));
                if let Ok(a) = a.cast::<ICoreWebView2PermissionRequestedEventArgs3>() { let _ = a.SetSavesInProfile(false); }
                let d = a.GetDeferral()?;
                later(&h, move |w| { let token = w.wait(Waiting::Permit { args: a, later: d }); w.sh.event(Event::AskPermit { id, token, origin, kind: kind.into() }); });
                Ok(())
            })), tok())?;
            if let Ok(v) = v.cast::<ICoreWebView2_18>() {
                let h = sh.clone();
                v.add_LaunchingExternalUriScheme(&LaunchingExternalUriSchemeEventHandler::create(Box::new(move |_, a| {
                    let Some(a) = a else { return Ok(()) };
                    let (url, from) = (text(|p| a.Uri(p)), text(|p| a.InitiatingOrigin(p)));
                    a.SetCancel(true)?;
                    later(&h, move |w| { let token = w.wait(Waiting::App { url }); w.sh.event(Event::AskPermit { id, token, origin: from, kind: "app".into() }); });
                    Ok(())
                })), tok())?;
            }
            if let Ok(v) = v.cast::<ICoreWebView2_10>() {
                let h = sh.clone();
                v.add_BasicAuthenticationRequested(&BasicAuthenticationRequestedEventHandler::create(Box::new(move |_, a| {
                    let Some(a) = a else { return Ok(()) };
                    let (host, d) = (urls::host(&text(|p| a.Uri(p))), a.GetDeferral()?);
                    later(&h, move |w| { let token = w.wait(Waiting::Login { args: a, later: d }); w.sh.event(Event::AskLogin { id, token, host }); });
                    Ok(())
                })), tok())?;
            }
            if let Ok(v) = v.cast::<ICoreWebView2_11>() {
                let h = sh.clone();
                v.add_ContextMenuRequested(&ContextMenuRequestedEventHandler::create(Box::new(move |_, a| {
                    let Some(a) = a else { return Ok(()) };
                    let at = get!(POINT, |p| a.Location(p));
                    let mut items = menu(&a.MenuItems()?)?;
                    let t = a.ContextMenuTarget()?;
                    let link = if yes(|b| t.HasLinkUri(b)) { text(|p| t.LinkUri(p)) } else { String::new() };
                    let words = if yes(|b| t.HasSelection(b)) { text(|p| t.SelectionText(p)).trim().to_string() } else { String::new() };
                    let own = |id, label: String| MenuItem { id, label, enabled: true, checked: false, line: false, items: vec![] };
                    if !private && link.starts_with("http") { items.insert(1.min(items.len()), own(PRIVATE, tr("Otwórz w karcie prywatnej", "Open in private tab").into())); }
                    if !words.is_empty() { let short: String = words.chars().take(24).collect(); items.insert(0, own(SEARCH, format!("{} „{short}{}”", tr("Szukaj", "Search for"), if short.len() < words.len() { "…" } else { "" }))); }
                    a.SetHandled(true)?;
                    let d = a.GetDeferral()?;
                    later(&h, move |w| {
                        let at = w.area.min + frost::egui::vec2(at.x as f32, at.y as f32) / w.scale;
                        let token = w.wait(Waiting::Menu { args: a, later: d, link, words, private });
                        w.sh.event(Event::Menu { id, token, at, items });
                    });
                    Ok(())
                })), tok())?;
            }
            if let Ok(v) = v.cast::<ICoreWebView2_4>() {
                let h = sh.clone();
                v.add_DownloadStarting(&DownloadStartingEventHandler::create(Box::new(move |_, a| {
                    let Some(a) = a else { return Ok(()) };
                    a.SetHandled(true)?;
                    let op = a.DownloadOperation()?;
                    if !h.prefs(|p| p.ask_where) { later(&h, move |w| w.download(op, private)); return Ok(()); }
                    let d = a.GetDeferral()?;
                    h.outside(move |h| {
                        match sys::save_as(HWND(h.hwnd as _), &text(|p| a.ResultFilePath(p))) {
                            Some(f) => { let _ = a.SetResultFilePath(&HSTRING::from(f)); later(h, move |w| w.download(op, private)); }
                            None => { let _ = a.SetCancel(true); }
                        }
                        let _ = d.Complete();
                    });
                    Ok(())
                })), tok())?;
            }

            // ---- sound, icon, pointer, keys ----
            if let Ok(v) = v.cast::<ICoreWebView2_8>() {
                let h = sh.clone();
                v.add_IsDocumentPlayingAudioChanged(&IsDocumentPlayingAudioChangedEventHandler::create(Box::new(move |v, _| { if let Some(v) = v.and_then(|v| v.cast::<ICoreWebView2_8>().ok()) { h.event(Event::Audio { id, playing: yes(|b| v.IsDocumentPlayingAudio(b)) }); } Ok(()) })), tok())?;
            }
            if let Ok(v) = v.cast::<ICoreWebView2_15>() {
                let h = sh.clone();
                v.add_FaviconChanged(&FaviconChangedEventHandler::create(Box::new(move |v, _| {
                    let Some(v) = v.and_then(|v| v.cast::<ICoreWebView2_15>().ok()) else { return Ok(()) };
                    if text(|p| v.FaviconUri(p)).is_empty() { return Ok(()); }
                    let (h, url) = (h.clone(), text(|p| v.Source(p)));
                    v.GetFavicon(COREWEBVIEW2_FAVICON_IMAGE_FORMAT_PNG, &GetFaviconCompletedHandler::create(Box::new(move |_, s| {
                        if let Some(b) = s.and_then(|s| bytes(&s)) && let Some((w, hh, rgba)) = crate::icon::png(&b) { h.event(Event::Icon { id, url, w, h: hh, rgba }); }
                        Ok(())
                    })))
                })), tok())?;
            }
            let h = sh.clone();
            comp.add_CursorChanged(&CursorChangedEventHandler::create(Box::new(move |c, _| { if let Some(c) = c { h.cursor.set(get!(HCURSOR, |p| c.Cursor(p)).0 as isize); h.set_cursor(); } Ok(()) })), tok())?;
            let (h, page) = (sh.clone(), v.clone());
            ctl.add_AcceleratorKeyPressed(&AcceleratorKeyPressedEventHandler::create(Box::new(move |_, a| {
                let Some(a) = a else { return Ok(()) };
                let e = get!(COREWEBVIEW2_KEY_EVENT_KIND, |p| a.KeyEventKind(p));
                if e != COREWEBVIEW2_KEY_EVENT_KIND_KEY_DOWN && e != COREWEBVIEW2_KEY_EVENT_KIND_SYSTEM_KEY_DOWN { return Ok(()); }
                let Some(key) = super::key_of(get!(u32, |p| a.VirtualKey(p)) as u16) else { return Ok(()) };
                // a page that fills the screen lets go of it by itself
                if key == Key::Escape && yes(|b| page.ContainsFullScreenElement(b)) { return Ok(()); }
                if let Ok(mut f) = h.frost.try_borrow_mut() && f.key(key, super::modifiers()) { a.SetHandled(true)?; h.wake.set(true); }
                Ok(())
            })), tok())?;

            let page = Page { ctl, comp, view: v.clone(), look, known, bounds: RECT::default(), visible: true, dark: false, scripts: Default::default() };
            self.pages.insert(id, page);
            self.teach(id);
            self.colours(id);
            Ok(v)
        }
    }

    /// Scripts that run at the very start of every page of this tab.
    fn teach(&mut self, id: TabId) {
        let Some(p) = self.pages.get(&id) else { return };
        unsafe {
            for s in p.scripts.borrow_mut().drain(..) { let _ = p.view.RemoveScriptToExecuteOnDocumentCreated(&HSTRING::from(s)); }
            let (refuse, block, rail) = self.sh.prefs(|p| (p.refuse_cookies, p.block_ads, p.hide_rail));
            let mut all = vec![include_str!("../page.js").replace("FROST_REFUSE", if refuse { "true" } else { "false" }).replace("FROST_RAIL", if rail { "true" } else { "false" }).replace("FROST_CLEAR", if self.clear { "true" } else { "false" })];
            if block {
                let y = self.sh.guard.borrow().look("https://www.youtube.com/watch?v=x").script;
                if !y.is_empty() { all.push(format!("if(/(^|\\.)youtube\\.com$/.test(location.hostname)){{{y}}}")); }
            }
            for s in all {
                let list = p.scripts.clone();
                let _ = p.view.AddScriptToExecuteOnDocumentCreated(&HSTRING::from(s), &AddScriptToExecuteOnDocumentCreatedCompletedHandler::create(Box::new(move |_, id| { list.borrow_mut().push(id); Ok(()) })));
            }
            if let Ok(pr) = p.view.cast::<ICoreWebView2_13>().and_then(|v| v.Profile()).and_then(|p| p.cast::<ICoreWebView2Profile6>()) {
                // Frost asks by itself. What the engine kept before, it still fills in
                let _ = pr.SetIsPasswordAutosaveEnabled(false);
                let own = { let v = self.sh.safe.get(); !v.mails().is_empty() || !v.people().is_empty() };
                let _ = pr.SetIsGeneralAutofillEnabled(!p.known.private && !own);
            }
        }
    }
    pub fn guard_changed(&mut self) { for id in self.pages.keys().copied().collect::<Vec<_>>() { self.teach(id); } }

    /// Light or dark, for pages that know how, and by force for those that don't.
    fn colours(&mut self, id: TabId) {
        let Some(p) = self.pages.get(&id) else { return };
        unsafe {
            if let Ok(pr) = p.view.cast::<ICoreWebView2_13>().and_then(|v| v.Profile()) { let _ = pr.SetPreferredColorScheme(if self.dark { COREWEBVIEW2_PREFERRED_COLOR_SCHEME_DARK } else { COREWEBVIEW2_PREFERRED_COLOR_SCHEME_LIGHT }); }
            if let Ok(c) = p.ctl.cast::<ICoreWebView2Controller2>() { let c2 = if self.clear { COREWEBVIEW2_COLOR::default() } else if self.dark { COREWEBVIEW2_COLOR { A: 255, R: 0x12, G: 0x14, B: 0x1A } } else { COREWEBVIEW2_COLOR { A: 255, R: 255, G: 255, B: 255 } }; let _ = c.SetDefaultBackgroundColor(c2); }
            let force = p.dark || (self.dark && self.sh.prefs(|p| p.dark_pages));
            if p.known.forced.replace(force) != force { self.tell(p, true); }
            let _ = p.view.CallDevToolsProtocolMethod(w!("Emulation.setAutoDarkModeOverride"), &HSTRING::from(if force { r#"{"enabled":true}"# } else { "{}" }), None);
        }
    }
    fn tell(&self, p: &Page, again: bool) { let _ = unsafe { p.view.PostWebMessageAsJson(&HSTRING::from(format!(r#"{{"frost":"clear","on":{},"again":{again}}}"#, self.clear))) }; }
    /// Whether pages show what is behind them.
    pub fn set_clear(&mut self, on: bool) {
        if self.clear == on { return; }
        self.clear = on;
        self.guard_changed();
        self.recolour();
        for p in self.pages.values() { self.tell(p, false); }
    }
    pub fn set_dark(&mut self, on: bool) { if self.dark != on { self.dark = on; self.recolour(); } }
    pub fn recolour(&mut self) { for id in self.pages.keys().copied().collect::<Vec<_>>() { self.colours(id); } }

    // ---------------------------------------------------------------- what it is told

    pub fn run(&mut self, c: Cmd) {
        if let Some(id) = about(&c) && !self.pages.contains_key(&id) && !matches!(c, Cmd::Open { .. } | Cmd::Adopt { .. } | Cmd::Close { .. }) {
            if self.making.contains(&id) || self.env.is_none() { self.early.push(c); }
            return;
        }
        if self.env.is_none() && matches!(c, Cmd::Open { .. }) { self.early.push(c); return; }
        let page = |id: &TabId| &self.pages[id];
        unsafe {
            match c {
                Cmd::Open { id, url, private } => self.make(id, private, move |_, v| { let _ = v.Navigate(&HSTRING::from(url)); }),
                Cmd::Adopt { id, token, private } => {
                    let Some(Waiting::Window { args, later, .. }) = self.waiting.remove(&token) else { return };
                    self.make(id, private, move |_, v| { let _ = args.SetNewWindow(v); let _ = args.SetHandled(true); let _ = later.Complete(); });
                }
                Cmd::Close { id } => {
                    self.making.remove(&id);
                    self.early.retain(|c| about(c) != Some(id));
                    if let Some(p) = self.pages.remove(&id) { if let Some(s) = self.sh.scene.borrow_mut().as_mut() { s.drop_page(id, &p.look); } let _ = p.ctl.Close(); }
                    if self.current == Some(id) { self.current = None; }
                }
                Cmd::Go { id, url } => { let _ = page(&id).view.Navigate(&HSTRING::from(url)); }
                Cmd::Back { id } => { let _ = page(&id).view.GoBack(); }
                Cmd::Forward { id } => { let _ = page(&id).view.GoForward(); }
                Cmd::Reload { id, hard } => { let v = &page(&id).view; if hard { let _ = v.CallDevToolsProtocolMethod(w!("Page.reload"), w!(r#"{"ignoreCache":true}"#), None); } else { let _ = v.Reload(); } }
                Cmd::Stop { id } => { let _ = page(&id).view.Stop(); }
                Cmd::Snap { id } => self.snap(id),
                Cmd::Find { id, text, step } => self.find(id, &text, step),
                Cmd::FindEnd { id } => { if let Ok(f) = page(&id).view.cast::<ICoreWebView2_28>().and_then(|v| v.Find()) { let _ = f.Stop(); } }
                Cmd::Zoom { id, by } => {
                    let c = &page(&id).ctl;
                    let now = get!(f64, |p| c.ZoomFactor(p));
                    const STEPS: [f64; 16] = [0.25, 0.33, 0.5, 0.67, 0.75, 0.8, 0.9, 1.0, 1.1, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0, 4.0];
                    let z = if by == 0.0 { 1.0 } else if by > 0.0 { STEPS.into_iter().find(|s| *s > now + 0.01).unwrap_or(4.0) } else { STEPS.into_iter().rev().find(|s| *s < now - 0.01).unwrap_or(0.25) };
                    let _ = c.SetZoomFactor(z);
                }
                Cmd::Print { id } => { if let Ok(v) = page(&id).view.cast::<ICoreWebView2_16>() { let _ = v.ShowPrintUI(COREWEBVIEW2_PRINT_DIALOG_KIND_BROWSER); } }
                Cmd::SavePdf { id } => self.pdf(id),
                Cmd::Mute { id, on } => { if let Ok(v) = page(&id).view.cast::<ICoreWebView2_8>() { let _ = v.SetIsMuted(on); } }
                Cmd::Keep { id, on } => { let p = page(&id); p.known.own.set(on); own(&p.view, on); }
                Cmd::DarkPage { id, on } => { if let Some(p) = self.pages.get_mut(&id) { p.dark = on; } self.colours(id); }
                Cmd::Pip { id } => { let _ = page(&id).view.CallDevToolsProtocolMethod(w!("Runtime.evaluate"), &HSTRING::from(serde_json::json!({ "userGesture": true, "expression": "(()=>{if(document.pictureInPictureElement)return document.exitPictureInPicture();const v=[...document.querySelectorAll('video')].filter(v=>v.readyState>0).sort((a,b)=>b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight)[0];if(v){v.disablePictureInPicture=false;v.requestPictureInPicture()}})()" }).to_string()), None); }
                Cmd::DevTools { id } => { let _ = page(&id).view.OpenDevToolsWindow(); }
                Cmd::Select { id } => self.current = id,
                // the last page of a private profile takes everything with it
                Cmd::ForgetPrivate | Cmd::ForgetPermits => {}
                Cmd::ForgetBrowsing => { if let Some(p) = self.pages.values().find(|p| !p.known.private).or(self.pages.values().next()) && let Ok(pr) = p.view.cast::<ICoreWebView2_13>().and_then(|v| v.Profile()).and_then(|p| p.cast::<ICoreWebView2Profile2>()) { let _ = pr.ClearBrowsingDataAll(None); } else { self.forget_later(); } }
                Cmd::MenuPick { token, item } => {
                    let Some(Waiting::Menu { args, later, link, words, private }) = self.waiting.remove(&token) else { return };
                    match item {
                        PRIVATE => self.sh.open(link, true),
                        SEARCH => { let u = self.sh.prefs(|p| p.engine).url(&words); self.sh.open(u, private); }
                        i => { let _ = args.SetSelectedCommandId(i); }
                    }
                    let _ = later.Complete();
                }
                Cmd::MenuDismiss { token } => { if let Some(Waiting::Menu { later, .. }) = self.waiting.remove(&token) { let _ = later.Complete(); } }
                Cmd::Permit { token, allow } => match self.waiting.remove(&token) {
                    Some(Waiting::Permit { args, later }) => { let _ = args.SetState(if allow { COREWEBVIEW2_PERMISSION_STATE_ALLOW } else { COREWEBVIEW2_PERMISSION_STATE_DENY }); let _ = later.Complete(); }
                    Some(Waiting::App { url }) if allow => sys::launch(&url),
                    _ => {}
                },
                Cmd::Login { token, name, password } => if let Some(Waiting::Login { args, later }) = self.waiting.remove(&token) {
                    if let Ok(r) = args.Response() { let _ = r.SetUserName(&HSTRING::from(name)); let _ = r.SetPassword(&HSTRING::from(password)); }
                    let _ = later.Complete();
                },
                Cmd::LoginCancel { token } => if let Some(Waiting::Login { args, later }) = self.waiting.remove(&token) { let _ = args.SetCancel(true); let _ = later.Complete(); },
                Cmd::PopupAllow { token } => if let Some(Waiting::Window { from, background, .. }) = self.waiting.get(&token) { self.sh.event(Event::NewTab { from: *from, token, background: *background }); },
                Cmd::PopupDrop { token } => if let Some(Waiting::Window { args, later, .. }) = self.waiting.remove(&token) { let _ = args.SetHandled(true); let _ = later.Complete(); },
                Cmd::Fill { id, offer } => {
                    let p = page(&id);
                    let url = text(|t| p.view.Source(t));
                    let what = match p.known.offers.borrow().get(offer as usize) {
                        Some(Offer::Login { id, .. }) => self.sh.safe.get().hand(*id, &url).map(|(name, password)| serde_json::json!({ "frost": "fill", "name": name, "password": password })),
                        Some(Offer::Mail(m)) => Some(serde_json::json!({ "frost": "fill", "mail": m })),
                        Some(Offer::Person { id, .. }) => self.sh.safe.get().person(*id).map(|q| serde_json::json!({ "frost": "fill", "person": q.fields })),
                        None => None,
                    };
                    // the engine drops it when the page has changed by then
                    if let Some(w) = what { let _ = p.view.PostWebMessageAsJson(&HSTRING::from(w.to_string())); }
                }
                Cmd::SaveKey { token, keep } => if let Some(Waiting::Save { url, name, password }) = self.waiting.remove(&token) {
                    let done = { let mut v = self.sh.safe.get(); match keep { Keep::Yes => v.keep(&url, &name, &password), Keep::Never => v.never(&url), Keep::No => true } };
                    if !done { self.sh.event(keys::unsaved()); }
                    if keep == Keep::Yes { self.sh.event(self.sh.safe.list()); }
                },
                Cmd::CancelDownload { id } => { if let Some(d) = self.downloads.get(&id) { let _ = d.Cancel(); } }
                Cmd::PrefsChanged => { self.guard_changed(); self.recolour(); }
                _ => {}
            }
        }
    }
    /// With no page open there is nothing to ask, so one is made just for that.
    fn forget_later(&mut self) {
        let id = TabId::MAX;
        self.make(id, false, move |w, v| unsafe {
            if let Ok(pr) = v.cast::<ICoreWebView2_13>().and_then(|v| v.Profile()).and_then(|p| p.cast::<ICoreWebView2Profile2>()) {
                let sh = w.sh.clone();
                let _ = pr.ClearBrowsingDataAll(&ClearBrowsingDataCompletedHandler::create(Box::new(move |_| { later(&sh, move |w| w.run(Cmd::Close { id })); Ok(()) })));
            }
        });
    }

    fn snap(&mut self, id: TabId) {
        let p = &self.pages[&id];
        if !p.visible { return; }
        unsafe {
            let Ok(s) = CreateStreamOnHGlobal(Default::default(), true) else { return };
            let (tx, kept) = (self.sh.far(), s.clone());
            let _ = p.view.CapturePreview(COREWEBVIEW2_CAPTURE_PREVIEW_IMAGE_FORMAT_PNG, &s, &CapturePreviewCompletedHandler::create(Box::new(move |r| {
                if r.is_ok() && let Some(b) = bytes(&kept) {
                    std::thread::spawn(move || if let Some((w, h, rgba)) = crate::icon::png(&b) { let (w, h, rgba) = halve(w, h, rgba, 760); tx.send(Event::Snapshot { id, w, h, rgba }); });
                }
                Ok(())
            })));
        }
    }

    fn find(&mut self, id: TabId, what: &str, step: i32) {
        let r = (|| unsafe {
            let f = self.pages[&id].view.cast::<ICoreWebView2_28>()?.Find()?;
            if step != 0 { return if step > 0 { f.FindNext() } else { f.FindPrevious() }; }
            let o = self.env.as_ref().unwrap().cast::<ICoreWebView2Environment15>()?.CreateFindOptions()?;
            o.SetFindTerm(&HSTRING::from(what))?;
            o.SetShouldHighlightAllMatches(true)?;
            o.SetSuppressDefaultFindDialog(true)?;
            let sh = self.sh.clone();
            let tell = move |f: &ICoreWebView2Find| { let (at, of) = (get!(i32, |p| f.ActiveMatchIndex(p)), get!(i32, |p| f.MatchCount(p))); sh.event(Event::Found { id, at: at.max(0) as u32, of: of.max(0) as u32 }); };
            let (a, b, g) = (tell.clone(), tell.clone(), f.clone());
            let mut t = 0i64;
            f.add_MatchCountChanged(&FindMatchCountChangedEventHandler::create(Box::new(move |f, _| { if let Some(f) = f { a(&f); } Ok(()) })), &mut t)?;
            f.add_ActiveMatchIndexChanged(&FindActiveMatchIndexChangedEventHandler::create(Box::new(move |f, _| { if let Some(f) = f { b(&f); } Ok(()) })), &mut t)?;
            f.Start(&o, &FindStartCompletedHandler::create(Box::new(move |_| { tell(&g); Ok(()) })))
        })();
        if r.is_err() { let _ = unsafe { self.pages[&id].view.ExecuteScript(&HSTRING::from(format!("window.find({},false,{},true)", serde_json::json!(what), step < 0)), None) }; }
    }

    fn pdf(&mut self, id: TabId) {
        let p = &self.pages[&id];
        let (dir, name) = (sys::folder(&FOLDERID_Downloads).unwrap_or_else(std::env::temp_dir), text(|t| unsafe { p.view.DocumentTitle(t) }));
        let (path, sh, private, url) = (sys::free_name(&dir, &name, "pdf"), self.sh.clone(), p.known.private, p.known.page.borrow().clone());
        let done = path.clone();
        self.next += 1;
        let n = number(self.next);
        let handler = PrintToPdfCompletedHandler::create(Box::new(move |_, ok| {
            if ok { let size = std::fs::metadata(&done).map_or(0, |m| m.len()); sh.event(Event::Download(entry(n, &done, &url, size, size, DownloadState::Done, private))); }
            else { sh.event(Event::Toast { text: tr("Nie udało się zapisać", "Couldn't save it").into() }); }
            Ok(())
        }));
        if let Ok(v) = p.view.cast::<ICoreWebView2_7>() { let _ = unsafe { v.PrintToPdf(&HSTRING::from(path.as_path()), None, &handler) }; }
    }

    fn download(&mut self, op: ICoreWebView2DownloadOperation, private: bool) {
        self.next += 1;
        let n = number(self.next);
        let (sh, last) = (self.sh.clone(), Rc::new(Cell::new(0.0)));
        let tell = move |op: &ICoreWebView2DownloadOperation, now: bool| unsafe {
            let state = match get!(COREWEBVIEW2_DOWNLOAD_STATE, |p| op.State(p)) { COREWEBVIEW2_DOWNLOAD_STATE_COMPLETED => DownloadState::Done, COREWEBVIEW2_DOWNLOAD_STATE_INTERRUPTED => DownloadState::Failed, _ => DownloadState::Running };
            // ten times a second is plenty
            if !now && state == DownloadState::Running && sh.now() - last.get() < 0.1 { return; }
            last.set(sh.now());
            let path = PathBuf::from(text(|p| op.ResultFilePath(p)));
            sh.event(Event::Download(entry(n, &path, &text(|p| op.Uri(p)), get!(i64, |p| op.BytesReceived(p)).max(0) as u64, get!(i64, |p| op.TotalBytesToReceive(p)).max(0) as u64, state, private)));
            if state != DownloadState::Running { later(&sh, move |w| { w.downloads.remove(&n); }); }
        };
        tell(&op, true);
        unsafe {
            let (a, b, mut t) = (tell.clone(), tell, 0i64);
            let _ = op.add_BytesReceivedChanged(&BytesReceivedChangedEventHandler::create(Box::new(move |o, _| { if let Some(o) = o { a(&o, false); } Ok(()) })), &mut t);
            let _ = op.add_StateChanged(&StateChangedEventHandler::create(Box::new(move |o, _| { if let Some(o) = o { b(&o, true); } Ok(()) })), &mut t);
        }
        self.downloads.insert(n, op);
    }
    pub fn downloading(&self) -> bool { !self.downloads.is_empty() }

    // ---------------------------------------------------------------- every picture

    pub fn arrange(&mut self, scene: &mut Scene, f: &frost::Frame) -> Result<()> {
        self.area = f.area;
        let s = self.scale;
        let px = |v: f32| (v * s).round() as i32;
        let want = RECT { left: px(f.area.left()), top: px(f.area.top()), right: px(f.area.right()), bottom: px(f.area.bottom()) };
        for (id, p) in &mut self.pages {
            let shown = f.pages.iter().any(|l| l.id == *id);
            unsafe {
                // pages out of sight are told their size when they come back
                if shown && p.bounds != want { p.bounds = want; let _ = p.ctl.SetBounds(want); }
                if shown != p.visible {
                    p.visible = shown;
                    let _ = p.ctl.SetIsVisible(shown);
                    if let Ok(v) = p.view.cast::<ICoreWebView2_19>() { let _ = v.SetMemoryUsageTargetLevel(if shown { COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_NORMAL } else { COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_LOW }); }
                }
            }
        }
        let mut looks: HashMap<u32, &mut PageVisual> = self.pages.iter_mut().map(|(id, p)| (*id, &mut p.look)).collect();
        scene.arrange(f.base, f.veil, &f.pages, (f.area.width(), f.area.height()), &f.frosts, s, &mut looks)
    }
    pub fn rescale(&mut self, s: f32, dpi: f32) { self.scale = s; self.dpi = dpi; for p in self.pages.values_mut() { p.bounds = RECT::default(); if let Ok(c) = p.ctl.cast::<ICoreWebView2Controller3>() { let _ = unsafe { c.SetRasterizationScale(dpi as f64) }; } } }
    pub fn moved(&self) { for p in self.pages.values() { let _ = unsafe { p.ctl.NotifyParentWindowPositionChanged() }; } }
    pub fn focus(&self, id: TabId) { if let Some(p) = self.pages.get(&id) { let _ = unsafe { p.ctl.MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC) }; } }

    /// Hands a mouse message to the page in sight. `at` is in points of the window.
    pub fn mouse(&self, msg: u32, keys: u32, data: u32, at: Pos2) {
        let Some(p) = self.current.and_then(|id| self.pages.get(&id)) else { return };
        if msg == 0x207 { p.known.middle.set(self.sh.now()); }
        let q = (at - self.area.min) * self.scale;
        let _ = unsafe { p.comp.SendMouseInput(COREWEBVIEW2_MOUSE_EVENT_KIND(msg as i32), COREWEBVIEW2_MOUSE_EVENT_VIRTUAL_KEYS(keys as i32), data, POINT { x: q.x as i32, y: q.y as i32 }) };
    }
    pub fn close(&mut self) { for (_, p) in self.pages.drain() { let _ = unsafe { p.ctl.Close() }; } }
}

const PRIVATE: i32 = -101;
const SEARCH: i32 = -102;

/// Tells the page whether links to other sites leave it alone.
fn own(v: &ICoreWebView2, on: bool) { let _ = unsafe { v.PostWebMessageAsJson(&HSTRING::from(format!(r#"{{"frost":"own","on":{on}}}"#))) }; }

fn about(c: &Cmd) -> Option<TabId> {
    Some(match c {
        Cmd::Open { id, .. } | Cmd::Adopt { id, .. } | Cmd::Close { id } | Cmd::Go { id, .. } | Cmd::Back { id } | Cmd::Forward { id } | Cmd::Reload { id, .. } | Cmd::Stop { id } | Cmd::Snap { id } | Cmd::Find { id, .. }
        | Cmd::FindEnd { id } | Cmd::Zoom { id, .. } | Cmd::Print { id } | Cmd::SavePdf { id } | Cmd::Mute { id, .. } | Cmd::Keep { id, .. } | Cmd::DarkPage { id, .. } | Cmd::Pip { id } | Cmd::DevTools { id } | Cmd::Fill { id, .. } => *id,
        _ => return None,
    })
}

/// Turns the engine's menu into ours, without the entries that make no sense here.
fn menu(all: &ICoreWebView2ContextMenuItemCollection) -> Result<Vec<MenuItem>> {
    let mut out: Vec<MenuItem> = vec![];
    unsafe {
        for i in 0..get!(u32, |p| all.Count(p)) {
            let it = all.GetValueAtIndex(i)?;
            let (name, kind) = (text(|p| it.Name(p)), get!(COREWEBVIEW2_CONTEXT_MENU_ITEM_KIND, |p| it.Kind(p)));
            if matches!(name.as_str(), "share" | "webSelect" | "webCapture" | "createQrCode" | "readAloud" | "collections" | "openLinkInNewTab" | "other" | "copyLinkToHighlight" | "sendToDevices") { continue; }
            let line = kind == COREWEBVIEW2_CONTEXT_MENU_ITEM_KIND_SEPARATOR;
            // no two lines in a row and none at the top
            if line && out.last().is_none_or(|l| l.line) { continue; }
            let label = if name == "openLinkInNewWindow" { tr("Otwórz w nowej karcie", "Open in new tab").into() } else { text(|p| it.Label(p)).replace("&&", "\u{1}").replace('&', "").replace('\u{1}', "&") };
            let items = if kind == COREWEBVIEW2_CONTEXT_MENU_ITEM_KIND_SUBMENU { menu(&it.Children()?)? } else { vec![] };
            out.push(MenuItem { id: get!(i32, |p| it.CommandId(p)), label, enabled: yes(|b| it.IsEnabled(b)), checked: yes(|b| it.IsChecked(b)), line, items });
        }
    }
    while out.last().is_some_and(|l| l.line) { out.pop(); }
    Ok(out)
}

fn reason(e: COREWEBVIEW2_WEB_ERROR_STATUS) -> Option<PageError> {
    Some(match e {
        COREWEBVIEW2_WEB_ERROR_STATUS_OPERATION_CANCELED | COREWEBVIEW2_WEB_ERROR_STATUS_CONNECTION_ABORTED => return None,
        COREWEBVIEW2_WEB_ERROR_STATUS_HOST_NAME_NOT_RESOLVED => PageError::NotFound,
        COREWEBVIEW2_WEB_ERROR_STATUS_DISCONNECTED => PageError::Offline,
        COREWEBVIEW2_WEB_ERROR_STATUS_TIMEOUT => PageError::TimedOut,
        COREWEBVIEW2_WEB_ERROR_STATUS_CANNOT_CONNECT | COREWEBVIEW2_WEB_ERROR_STATUS_SERVER_UNREACHABLE | COREWEBVIEW2_WEB_ERROR_STATUS_CONNECTION_RESET => PageError::Refused,
        COREWEBVIEW2_WEB_ERROR_STATUS_CERTIFICATE_COMMON_NAME_IS_INCORRECT | COREWEBVIEW2_WEB_ERROR_STATUS_CERTIFICATE_EXPIRED | COREWEBVIEW2_WEB_ERROR_STATUS_CERTIFICATE_REVOKED | COREWEBVIEW2_WEB_ERROR_STATUS_CERTIFICATE_IS_INVALID | COREWEBVIEW2_WEB_ERROR_STATUS_CLIENT_CERTIFICATE_CONTAINS_ERRORS => PageError::Unsafe,
        _ => PageError::Other,
    })
}
fn kind(c: COREWEBVIEW2_WEB_RESOURCE_CONTEXT) -> &'static str {
    match c {
        COREWEBVIEW2_WEB_RESOURCE_CONTEXT_DOCUMENT => "subdocument", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_STYLESHEET => "stylesheet", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_IMAGE => "image", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_MEDIA => "media",
        COREWEBVIEW2_WEB_RESOURCE_CONTEXT_FONT => "font", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_SCRIPT => "script", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_XML_HTTP_REQUEST | COREWEBVIEW2_WEB_RESOURCE_CONTEXT_FETCH | COREWEBVIEW2_WEB_RESOURCE_CONTEXT_EVENT_SOURCE => "xmlhttprequest",
        COREWEBVIEW2_WEB_RESOURCE_CONTEXT_WEBSOCKET => "websocket", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_PING => "ping", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_CSP_VIOLATION_REPORT => "csp_report", _ => "other",
    }
}
fn youtube(u: &str) -> bool { let h = urls::host(u); h == "youtube.com" || h.ends_with(".youtube.com") }
fn origin(u: &str) -> String { let mut p = u.splitn(4, '/'); format!("{}//{}", p.next().unwrap_or(""), p.nth(1).unwrap_or("")) }
fn style(css: &str) -> String { if css.is_empty() { return String::new(); } format!("(()=>{{const s=document.createElement('style');s.textContent={};const f=()=>(document.head||document.documentElement).appendChild(s);if(document.documentElement)f();else addEventListener('readystatechange',f,{{once:true}})}})();", serde_json::json!(css)) }
/// Told apart from those of earlier days, which are still on the list.
fn number(n: u64) -> u64 { store::now() << 16 | n & 0xFFFF }
fn entry(id: u64, path: &Path, url: &str, got: u64, total: u64, state: DownloadState, private: bool) -> Download {
    Download { id, name: path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default(), path: path.display().to_string(), url: url.into(), got, total, state, at: store::now(), private }
}

fn bytes(s: &IStream) -> Option<Vec<u8>> {
    unsafe {
        let mut st = STATSTG::default();
        s.Stat(&mut st, STATFLAG_NONAME).ok()?;
        let _ = s.Seek(0, STREAM_SEEK_SET, None);
        let mut b = vec![0u8; st.cbSize as usize];
        let mut n = 0;
        while n < b.len() { let mut got = 0; if s.Read(b[n..].as_mut_ptr() as _, (b.len() - n) as u32, Some(&mut got)).is_err() || got == 0 { break; } n += got as usize; }
        b.truncate(n);
        (n > 0).then_some(b)
    }
}
/// Half the size, as many times as it takes: small pictures of pages stay smooth this way.
fn halve(mut w: usize, mut h: usize, mut px: Vec<u8>, most: usize) -> (usize, usize, Vec<u8>) {
    while w > most * 5 / 4 && h > 1 {
        let (nw, nh) = (w / 2, h / 2);
        let mut o = Vec::with_capacity(nw * nh * 4);
        for y in 0..nh { for x in 0..nw { let i = (y * 2 * w + x * 2) * 4; for c in 0..4 { o.push(((px[i + c] as u32 + px[i + 4 + c] as u32 + px[i + w * 4 + c] as u32 + px[i + w * 4 + 4 + c] as u32) / 4) as u8); } } }
        (w, h, px) = (nw, nh, o);
    }
    (w, h, px)
}
