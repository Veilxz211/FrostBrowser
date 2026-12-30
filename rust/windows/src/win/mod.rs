//! The window: what comes in from Windows, the loop, and one picture after another.
mod gpu;
mod keys;
mod scene;
mod sys;
mod web;

use crate::guard::{self, Guard};
use frost::{Cmd, Config, Event, Form, Frame, Frost, TabId, egui::{self, Key, Modifiers, PointerButton, Pos2, RawInput, Rect, pos2, vec2}, i18n::tr, store::Prefs};
use gpu::Gpu;
use scene::Scene;
use std::{cell::{Cell, RefCell}, path::PathBuf, rc::Rc, sync::{Mutex, mpsc}, time::Instant};
use web::Web;
use windows::{
    Win32::{
        Foundation::*,
        Graphics::{Dwm::{DWMWA_USE_IMMERSIVE_DARK_MODE, DwmSetWindowAttribute}, Gdi::{GetMonitorInfoW, HBRUSH, MONITOR_DEFAULTTONEAREST, MONITORINFO, MonitorFromWindow, ScreenToClient, ValidateRect}},
        System::{Com::{COINIT_APARTMENTTHREADED, CoInitializeEx}, DataExchange::COPYDATASTRUCT, LibraryLoader::GetModuleHandleW, Threading::{CreateMutexW, INFINITE}},
        UI::{
            HiDpi::{DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2, GetDpiForWindow, GetSystemMetricsForDpi, SetProcessDpiAwarenessContext},
            Input::{Ime::{CFS_POINT, COMPOSITIONFORM, ImmGetContext, ImmReleaseContext, ImmSetCompositionWindow}, KeyboardAndMouse::*},
            Shell::SetCurrentProcessExplicitAppUserModelID,
            WindowsAndMessaging::*,
        },
    },
    core::{BOOL, HSTRING, PCWSTR, w},
};

const CLASS: PCWSTR = w!("FrostWindow");
const WM_MOUSELEAVE: u32 = 0x2A3;
const FAR: u32 = WM_APP + 1;
const VERSION: &str = env!("CARGO_PKG_VERSION");

enum Msg { Event(Event), Do(Box<dyn FnOnce(&mut Web)>), Open(String, bool) }
type Outside = Box<dyn FnOnce(&Rc<Shared>)>;

/// What handlers of pages can reach at any moment.
struct Shared {
    /// Sites whose own picture was asked for since the start.
    pictured: RefCell<std::collections::HashSet<String>>,
    frost: RefCell<Frost>,
    prefs: RefCell<Prefs>,
    guard: RefCell<Guard>,
    safe: keys::Safe,
    scene: RefCell<Option<Scene>>,
    hwnd: isize,
    queue: RefCell<Vec<Msg>>,
    /// Things that make Windows call back at once, so nothing may be held while they run.
    after: RefCell<Vec<Outside>>,
    wake: Cell<bool>,
    refocus: Cell<bool>,
    cursor: Cell<isize>,
    own_cursor: Cell<isize>,
    on_page: Cell<bool>,
    start: Instant,
    /// Tells on the error output what happens, for tests.
    trace: bool,
    /// For the trace: pictures drawn since when, and what for.
    tally: Cell<(f64, [u32; 5])>,
    tx: mpsc::Sender<Far>,
}
/// News from other threads.
enum Far { Event(Event), Guard(guard::Loaded) }
#[derive(Clone)]
struct Line { tx: mpsc::Sender<Far>, hwnd: isize }
impl Line {
    fn post(&self, f: Far) { if self.tx.send(f).is_ok() { let _ = unsafe { PostMessageW(Some(HWND(self.hwnd as _)), FAR, WPARAM(0), LPARAM(0)) }; } }
    fn send(&self, e: Event) { self.post(Far::Event(e)); }
}

impl Shared {
    fn event(&self, e: Event) {
        if self.trace { let t = match &e { Event::Icon { .. } | Event::Snapshot { .. } | Event::Scrolled { .. } | Event::Blocked { .. } => String::new(), Event::Brought(b) => format!("Brought {:?} new {} changed {} same {} failed {} contacts {} favourites {} visits {}", b.trouble, b.new, b.changed, b.same, b.failed, b.contacts, b.favorites.len(), b.visits.len()), e => format!("{e:?}") }; if !t.is_empty() { eprintln!("{:7.2} {t}", self.now()); } }
        self.queue.borrow_mut().push(Msg::Event(e)); self.wake.set(true);
    }
    fn open(&self, url: String, private: bool) { self.queue.borrow_mut().push(Msg::Open(url, private)); self.wake.set(true); }
    fn outside(&self, f: impl FnOnce(&Rc<Shared>) + 'static) { self.after.borrow_mut().push(Box::new(f)); self.wake.set(true); }
    fn prefs<R>(&self, f: impl FnOnce(&Prefs) -> R) -> R { f(&self.prefs.borrow()) }
    fn now(&self) -> f64 { self.start.elapsed().as_secs_f64() }
    fn far(&self) -> Line { Line { tx: self.tx.clone(), hwnd: self.hwnd } }
    fn set_cursor(&self) { let c = if self.on_page.get() { self.cursor.get() } else { self.own_cursor.get() }; unsafe { SetCursor(Some(HCURSOR(c as _))); } }
}
fn later(sh: &Rc<Shared>, f: impl FnOnce(&mut Web) + 'static) { sh.queue.borrow_mut().push(Msg::Do(Box::new(f))); sh.wake.set(true); }

struct App {
    sh: Rc<Shared>,
    hwnd: HWND,
    ctx: egui::Context,
    web: Web,
    gpu: Gpu,
    rx: mpsc::Receiver<Far>,
    events: Vec<egui::Event>,
    size: (u32, u32),
    /// Pixels to a point: that of the screen, times the size of the interface.
    scale: f32,
    dpi: f32,
    /// Ctrl, Alt and Shift as the interface knows them.
    keys: Modifiers,
    /// When the next picture is due, if at all.
    due: Option<f64>,
    ready: bool,
    focus: Option<TabId>,
    held: Option<bool>,
    inside: bool,
    high: u16,
    full: Option<(WINDOWPLACEMENT, WINDOW_STYLE)>,
    title: String,
    dark: Option<bool>,
}

thread_local! { static APP: RefCell<Option<App>> = const { RefCell::new(None) }; }

pub fn main() {
    unsafe {
        let _ = SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        let _ = SetCurrentProcessExplicitAppUserModelID(w!("Frost.Browser"));
    }
    frost::i18n::set_polish(sys::polish());
    let args: Vec<String> = std::env::args().skip(1).collect();
    let exe = std::env::current_exe().unwrap_or_default();
    let named_setup = exe.file_stem().is_some_and(|n| n.to_string_lossy().to_lowercase().contains("setup"));
    if args.iter().any(|a| a == "--uninstall") { shut_other(); sys::uninstall(); return; }
    if named_setup || args.iter().any(|a| a == "--install") {
        shut_other();
        match sys::install(VERSION) {
            Ok(exe) => { if !args.iter().any(|a| a == "--quiet") { let _ = std::process::Command::new(exe).spawn(); } }
            Err(e) => sys::complain(&format!("{}\n\n{e}", tr("Nie udało się zainstalować Frosta.", "Couldn't install Frost."))),
        }
        return;
    }
    let url = args.iter().find(|a| !a.starts_with("--")).map(|a| if std::path::Path::new(a).is_file() { file_url(a) } else { a.clone() });

    // one Frost at a time: a second one hands its link over
    let dir = sys::data_dir();
    let _ = std::fs::create_dir_all(&dir);
    // says what went wrong, for a report
    let note = dir.join("crash.txt");
    std::panic::set_hook(Box::new(move |i| { let _ = std::fs::write(&note, format!("Frost {VERSION}\n{i}\n{}", std::backtrace::Backtrace::force_capture())); }));
    let _only = unsafe { CreateMutexW(None, true, &HSTRING::from(format!("Frost-{}", dir.display().to_string().replace('\\', "/")))) };
    if unsafe { GetLastError() } == ERROR_ALREADY_EXISTS && !args.iter().any(|a| a == "--again") && let Ok(other) = unsafe { FindWindowW(CLASS, None) } {
        let t = url.unwrap_or_default();
        let c = COPYDATASTRUCT { dwData: 1, cbData: t.len() as u32, lpData: t.as_ptr() as _ };
        unsafe { let _ = SetForegroundWindow(other); SendMessageW(other, WM_COPYDATA, None, Some(LPARAM(&c as *const _ as isize))); }
        return;
    }
    if let Err(e) = run(dir, url) { sys::complain(&format!("{}\n\n{e}", tr("Frost nie mógł się uruchomić.", "Frost couldn't start."))); }
}

fn file_url(p: &str) -> String { let p = std::fs::canonicalize(p).map_or(p.to_string(), |p| p.display().to_string()); format!("file:///{}", p.trim_start_matches(r"\\?\").replace('\\', "/").replace('%', "%25").replace(' ', "%20").replace('#', "%23")) }
fn shut_other() {
    for _ in 0..40 {
        let Ok(w) = (unsafe { FindWindowW(CLASS, None) }) else { return };
        let _ = unsafe { PostMessageW(Some(w), WM_CLOSE, WPARAM(1), LPARAM(0)) };
        std::thread::sleep(std::time::Duration::from_millis(150));
    }
}

fn run(dir: PathBuf, url: Option<String>) -> windows::core::Result<()> {
    let mut v = windows::core::PWSTR::null();
    if unsafe { webview2_com::Microsoft::Web::WebView2::Win32::GetAvailableCoreWebView2BrowserVersionString(PCWSTR::null(), &mut v) }.is_err() || v.is_null() {
        sys::complain(tr("Frost pokazuje strony przez Microsoft Edge WebView2, którego brakuje na tym komputerze. Otworzę stronę, z której można go pobrać.", "Frost shows pages with Microsoft Edge WebView2, which is missing on this computer. The page to get it from will open now."));
        sys::launch("https://go.microsoft.com/fwlink/p/?LinkId=2124703");
        return Ok(());
    }
    let hwnd = unsafe {
        let inst: HINSTANCE = GetModuleHandleW(None)?.into();
        let icon = LoadImageW(Some(inst), PCWSTR(1 as _), IMAGE_ICON, 0, 0, LR_DEFAULTSIZE).map(|h| HICON(h.0)).unwrap_or_default();
        let small = LoadImageW(Some(inst), PCWSTR(1 as _), IMAGE_ICON, GetSystemMetrics(SM_CXSMICON), GetSystemMetrics(SM_CYSMICON), LR_DEFAULTCOLOR).map(|h| HICON(h.0)).unwrap_or(icon);
        RegisterClassExW(&WNDCLASSEXW { cbSize: size_of::<WNDCLASSEXW>() as u32, style: CS_DBLCLKS, lpfnWndProc: Some(proc), hInstance: inst, hIcon: icon, hIconSm: small, hCursor: LoadCursorW(None, IDC_ARROW)?, hbrBackground: HBRUSH::default(), lpszClassName: CLASS, ..Default::default() });
        CreateWindowExW(WS_EX_NOREDIRECTIONBITMAP, CLASS, w!("Frost"), WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN, CW_USEDEFAULT, CW_USEDEFAULT, 1280, 820, None, None, Some(inst), None)?
    };
    let scale = unsafe { GetDpiForWindow(hwnd) } as f32 / 96.0;
    let place = dir.join("window.json");
    let remembered = std::fs::read(&place).ok().and_then(|b| serde_json::from_slice::<[i32; 5]>(&b).ok());
    unsafe {
        match remembered {
            Some([l, t, r, b, _]) => { let p = WINDOWPLACEMENT { length: size_of::<WINDOWPLACEMENT>() as u32, showCmd: SW_HIDE.0 as u32, rcNormalPosition: RECT { left: l, top: t, right: r, bottom: b }, ..Default::default() }; let _ = SetWindowPlacement(hwnd, &p); }
            None => { let _ = SetWindowPos(hwnd, None, 0, 0, (1280.0 * scale) as i32, (820.0 * scale) as i32, SWP_NOMOVE | SWP_NOZORDER); }
        }
        // the frame is ours from the start
        let _ = SetWindowPos(hwnd, None, 0, 0, 0, 0, SWP_FRAMECHANGED | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER);
    }
    let mut rc = RECT::default();
    unsafe { GetClientRect(hwnd, &mut rc)?; }
    let size = ((rc.right - rc.left).max(1) as u32, (rc.bottom - rc.top).max(1) as u32);

    frost::app::CLOCK.store(sys::clock(), std::sync::atomic::Ordering::Relaxed);
    let ctx = egui::Context::default();
    ctx.options_mut(|o| o.max_passes = std::num::NonZeroUsize::MIN);
    let fonts = ["segoeui.ttf", "seguisym.ttf"].iter().filter_map(|f| std::fs::read(std::path::Path::new(r"C:\Windows\Fonts").join(f)).ok()).collect();
    let mut frost = Frost::new(&ctx, Config { dir: dir.clone(), form: Form::Desktop, version: VERSION.into(), system_polish: sys::polish(), fonts });
    frost.system_dark = sys::dark();
    if let Some(u) = url { frost.open(&u, false, false); }
    let gpu = Gpu::new(size.0, size.1)?;
    let (tx, rx) = mpsc::channel();
    let sh = Rc::new(Shared {
        pictured: Default::default(),
        prefs: RefCell::new(frost.store.prefs.clone()), frost: RefCell::new(frost), guard: Default::default(), safe: keys::Safe::open(&dir), scene: RefCell::new(None), hwnd: hwnd.0 as isize, queue: Default::default(), after: Default::default(),
        wake: Cell::new(true), refocus: Cell::new(true), cursor: Cell::new(0), own_cursor: Cell::new(unsafe { LoadCursorW(None, IDC_ARROW)? }.0 as isize), on_page: Cell::new(false), start: Instant::now(), trace: std::env::var_os("FROST_TRACE").is_some(), tally: Cell::new((0.0, [0; 5])), tx,
    });
    *sh.scene.borrow_mut() = Some(Scene::new(hwnd, &gpu.swap, scale)?);
    sh.frost.borrow_mut().can_clear = sys::clear(hwnd);

    sh.event(sh.safe.list());
    // what blocks ads: last time's at once, fresh lists in the background
    let lists = dir.join("Lists");
    if let Some(l) = guard::cached(&lists) { sh.guard.borrow_mut().take(&l); }
    if guard::stale(&lists) || !sh.guard.borrow().ready() {
        let line = sh.far();
        std::thread::spawn(move || if let Some(l) = guard::build(&lists, &sys::get) { line.post(Far::Guard(l)); });
    }
    // the phone, if there is one
    let line = Mutex::new(sh.far());
    sh.frost.borrow_mut().link_start(std::env::var("COMPUTERNAME").unwrap_or_else(|_| "PC".into()), std::sync::Arc::new(move || if let Ok(l) = line.lock() { l.send(Event::Linked) }));
    let mut web = Web::new(sh.clone(), hwnd, &dir);
    (web.scale, web.dpi) = (scale, scale);
    let app = App { sh: sh.clone(), hwnd, ctx, web, gpu, rx, events: vec![], keys: Modifiers::default(), size, scale, dpi: scale, due: Some(0.0), ready: false, focus: None, held: None, inside: false, high: 0, full: None, title: String::new(), dark: None };
    APP.set(Some(app));
    with(|a| a.picture());
    unsafe { let _ = ShowWindow(hwnd, if remembered.is_some_and(|r| r[4] == 1) { SW_SHOWMAXIMIZED } else { SW_SHOW }); let _ = SetForegroundWindow(hwnd); }

    let mut msg = MSG::default();
    loop {
        while unsafe { PeekMessageW(&mut msg, None, 0, 0, PM_REMOVE) }.as_bool() {
            if msg.message == WM_QUIT { APP.set(None); return Ok(()); }
            unsafe { let _ = TranslateMessage(&msg); DispatchMessageW(&msg); }
        }
        for f in sh.after.take() { f(&sh); }
        // draw when the last picture is on the screen and there is something new
        let (gate, wait) = with(|a| a.next()).unwrap_or((None, INFINITE));
        if gate.is_none() && wait == 0 { with(|a| a.picture()); continue; }
        let gates: Vec<HANDLE> = gate.into_iter().collect();
        let r = unsafe { MsgWaitForMultipleObjectsEx(Some(&gates), wait, QS_ALLINPUT, MWMO_INPUTAVAILABLE) };
        if !gates.is_empty() && (r == WAIT_OBJECT_0 || r == WAIT_TIMEOUT) { with(|a| a.ready = true); }
    }
}

fn with<R>(f: impl FnOnce(&mut App) -> R) -> Option<R> { APP.with(|a| a.try_borrow_mut().ok().and_then(|mut a| a.as_mut().map(f))) }

extern "system" fn proc(hwnd: HWND, msg: u32, wp: WPARAM, lp: LPARAM) -> LRESULT {
    if let Some(Some(r)) = with(|a| a.message(msg, wp, lp)) { return r; }
    match msg {
        WM_NCCALCSIZE if wp.0 != 0 => unsafe {
            // no title bar: its place belongs to Frost
            let p = lp.0 as *mut NCCALCSIZE_PARAMS;
            let top = (*p).rgrc[0].top;
            if GetWindowLongW(hwnd, GWL_STYLE) as u32 & WS_CAPTION.0 != WS_CAPTION.0 { return LRESULT(0); }
            let r = DefWindowProcW(hwnd, msg, wp, lp);
            if r.0 != 0 { return r; }
            let d = GetDpiForWindow(hwnd);
            (*p).rgrc[0].top = if IsZoomed(hwnd).as_bool() { top + GetSystemMetricsForDpi(SM_CYSIZEFRAME, d) + GetSystemMetricsForDpi(SM_CXPADDEDBORDER, d) } else { top };
            LRESULT(0)
        },
        WM_ERASEBKGND => LRESULT(1),
        WM_DESTROY => { unsafe { PostQuitMessage(0) }; LRESULT(0) }
        _ => unsafe { DefWindowProcW(hwnd, msg, wp, lp) },
    }
}

impl App {
    fn next(&mut self) -> (Option<HANDLE>, u32) {
        let now = self.sh.now();
        if self.sh.wake.get() || !self.events.is_empty() { self.due = Some(now); }
        match self.due {
            Some(t) if t <= now + 0.0005 => if self.ready { (None, 0) } else { (Some(self.gpu.ready), 100) },
            Some(t) => (None, (((t - now) * 1000.0).ceil() as u32).max(1)),
            None => (None, INFINITE),
        }
    }
    fn poke(&mut self) { self.sh.wake.set(true); }

    /// Takes in what happened and draws the next picture.
    fn picture(&mut self) {
        if self.sh.trace {
            let (since, mut n) = self.sh.tally.get();
            let now = self.sh.now();
            let why = if !self.events.is_empty() { 1 } else if !self.sh.queue.borrow().is_empty() { 2 } else if self.sh.wake.get() { 3 } else { 4 };
            n[0] += 1; n[why] += 1;
            if now - since > 2.0 { eprintln!("{now:7.2} pictures {} in {:.1} s: hands {}, news {}, woken {}, moving {}", n[0], now - since, n[1], n[2], n[3], n[4]); self.sh.tally.set((now, [0; 5])); } else { self.sh.tally.set((since, n)); }
        }
        self.sh.wake.set(false);
        self.ready = false;
        self.due = None;
        let scale = self.dpi * self.sh.prefs(|p| p.size) / 100.0;
        if (scale - self.scale).abs() > 0.001 || (self.web.dpi - self.dpi).abs() > 0.001 { self.scale = scale; self.web.rescale(scale, self.dpi); }
        while let Ok(f) = self.rx.try_recv() {
            match f { Far::Event(e) => { let moved = matches!(e, Event::Brought(_)); self.sh.event(e); if moved { self.web.guard_changed(); } } Far::Guard(l) => { if self.sh.guard.borrow_mut().take(&l) { self.web.guard_changed(); } } }
        }
        for m in self.sh.queue.take() {
            match m {
                Msg::Event(e) => self.sh.frost.borrow_mut().event(&self.ctx, e),
                Msg::Do(f) => { f(&mut self.web); self.sh.refocus.set(true); }
                Msg::Open(u, p) => { self.sh.frost.borrow_mut().open(&u, p, false); }
            }
        }
        if std::mem::take(&mut self.web.failed) { self.sh.outside(|_| sys::complain(tr("Silnik stron (WebView2) nie chce się uruchomić. Spróbuj zamknąć i otworzyć Frosta albo zaktualizować Microsoft Edge.", "The page engine (WebView2) won't start. Try closing and opening Frost, or updating Microsoft Edge."))); }

        let screen = Rect::from_min_size(Pos2::ZERO, vec2(self.size.0 as f32, self.size.1 as f32) / self.scale);
        let mut events = std::mem::take(&mut self.events);
        // only when they did change: every event asks for one more picture
        let keys = modifiers();
        if keys != self.keys { self.keys = keys; events.insert(0, egui::Event::ModifiersChanged(keys)); }
        let input = RawInput {
            screen_rect: Some(screen), time: Some(self.sh.now()), events, focused: true, max_texture_side: Some(8192),
            viewports: std::iter::once((egui::ViewportId::ROOT, egui::ViewportInfo { native_pixels_per_point: Some(self.scale), ..Default::default() })).collect(), ..Default::default()
        };
        let (mut frame, mut cmds): (Option<Frame>, Vec<Cmd>) = (None, vec![]);
        let mut out = {
            let mut f = self.sh.frost.borrow_mut();
            f.maximized = unsafe { IsZoomed(self.hwnd) }.as_bool();
            self.ctx.run_ui(input, |ui| { let mut x = f.frame(ui); cmds.append(&mut x.cmds); frame = Some(x); })
        };
        let frame = frame.unwrap();
        for c in cmds { self.command(c); }
        let mut lost = false;
        for (id, ds) in std::mem::take(&mut out.textures_delta.set) { for d in &ds { lost |= self.gpu.upload(id, d).is_err(); } }
        for s in &mut out.shapes { frost::draw::even(&mut s.shape, out.pixels_per_point); }
        let prims = self.ctx.tessellate(std::mem::take(&mut out.shapes), out.pixels_per_point);
        self.web.set_clear(frame.clear);
        self.web.set_dark(frame.dark);
        if self.dark != Some(frame.dark) { self.dark = Some(frame.dark); let v = BOOL::from(frame.dark); let _ = unsafe { DwmSetWindowAttribute(self.hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, &v as *const _ as _, 4) }; }
        if let Some(s) = self.sh.scene.borrow_mut().as_mut() { let _ = s.soften(frame.blur * self.scale); let _ = self.web.arrange(s, &frame); }
        lost |= self.gpu.draw(&prims, self.scale, true).is_err();
        for id in std::mem::take(&mut out.textures_delta.free) { self.gpu.free(&id); }
        if lost { self.again(); return; }

        // the keyboard goes where the eyes are
        let want = if frame.keyboard { None } else { self.web.current };
        if (want != self.focus || self.sh.refocus.take()) && unsafe { GetForegroundWindow() } == self.hwnd {
            if self.sh.trace { eprintln!("{:7.2} keyboard to {want:?}", self.sh.now()); }
            self.focus = want;
            self.sh.outside(move |sh| match want { Some(id) => { with(|a| a.web.focus(id)); } None => { let _ = unsafe { SetFocus(Some(HWND(sh.hwnd as _))) }; } });
        }
        if frame.title != self.title {
            self.title = frame.title.clone();
            let t = if frame.title.is_empty() { "Frost".to_string() } else { format!("{} – Frost", frame.title) };
            self.sh.outside(move |sh| { let _ = unsafe { SetWindowTextW(HWND(sh.hwnd as _), &HSTRING::from(t)) }; });
        }
        let p = &out.platform_output;
        for c in &p.commands { if let egui::OutputCommand::CopyText(t) = c { sys::copy(self.hwnd, t); } }
        let id = match p.cursor_icon { egui::CursorIcon::Text => IDC_IBEAM, egui::CursorIcon::PointingHand => IDC_HAND, egui::CursorIcon::ResizeHorizontal => IDC_SIZEWE, _ => IDC_ARROW };
        let c = unsafe { LoadCursorW(None, id) }.unwrap_or_default().0 as isize;
        if self.sh.own_cursor.replace(c) != c && self.inside && !self.sh.on_page.get() { self.sh.set_cursor(); }
        if let Some(i) = &p.ime {
            let at = i.cursor_rect.left_bottom() * self.scale;
            unsafe { let h = ImmGetContext(self.hwnd); if !h.is_invalid() { let _ = ImmSetCompositionWindow(h, &COMPOSITIONFORM { dwStyle: CFS_POINT, ptCurrentPos: POINT { x: at.x as i32, y: at.y as i32 }, ..Default::default() }); let _ = ImmReleaseContext(self.hwnd, h); } }
        }
        let delay = out.viewport_output.get(&egui::ViewportId::ROOT).map_or(f64::MAX, |v| v.repaint_delay.as_secs_f64());
        if delay < 86400.0 { self.due = Some(self.sh.now() + delay); }
    }

    /// The graphics card went away: a fresh start brings everything back in a moment.
    fn again(&mut self) {
        self.sh.frost.borrow_mut().save();
        if let Ok(exe) = std::env::current_exe() { let _ = std::process::Command::new(exe).arg("--again").spawn(); }
        std::process::exit(0);
    }

    fn command(&mut self, c: Cmd) {
        let h = self.hwnd;
        match c {
            Cmd::Suggest { url, turn } => { let line = self.sh.far(); std::thread::spawn(move || if let Some(words) = sys::get(&url).and_then(|b| suggestions(&b)) { line.send(Event::Suggestions { turn, words }); }); }
            Cmd::CopyText(t) => sys::copy(h, &t),
            Cmd::ReadClipboard => self.sh.event(Event::Clipboard { text: sys::paste(h).unwrap_or_default() }),
            Cmd::OpenFile { path } => sys::launch(&path),
            Cmd::ShowFile { path } => sys::show_in_folder(&path),
            Cmd::MakeDefault => { if let Ok(e) = std::env::current_exe() { let _ = sys::register(&e); } sys::launch("ms-settings:defaultapps?registeredAppUser=Frost"); }
            Cmd::Minimize => self.sh.outside(move |s| { let _ = unsafe { ShowWindow(HWND(s.hwnd as _), SW_MINIMIZE) }; }),
            Cmd::Maximize => self.sh.outside(move |s| { let w = HWND(s.hwnd as _); let _ = unsafe { ShowWindow(w, if IsZoomed(w).as_bool() { SW_RESTORE } else { SW_MAXIMIZE }) }; }),
            Cmd::CloseWindow => { let _ = unsafe { PostMessageW(Some(h), WM_CLOSE, WPARAM(0), LPARAM(0)) }; }
            Cmd::DragWindow => self.sh.outside(move |s| unsafe { let _ = ReleaseCapture(); SendMessageW(HWND(s.hwnd as _), WM_NCLBUTTONDOWN, Some(WPARAM(HTCAPTION as usize)), None); }),
            Cmd::Fullscreen(on) => self.fullscreen(on),
            Cmd::Tick(_) => {}
            Cmd::FindSources => self.sh.safe.sources(self.sh.far()),
            Cmd::Bring(m) => self.sh.safe.bring(m, self.sh.far()),
            Cmd::BringFile => self.sh.outside(|s| if let Some(f) = sys::open_csv(HWND(s.hwnd as _)) { s.safe.bring_file(f, s.far()); }),
            Cmd::CopyKey { id } => if let Some(l) = self.sh.safe.get().login(id) { keys::copy(h, &l.password); },
            Cmd::DropKey { .. } | Cmd::DropMail(_) | Cmd::DropKeys => {
                let done = { let mut v = self.sh.safe.get(); match &c { Cmd::DropKey { id } => v.remove(*id), Cmd::DropMail(m) => v.remove_mail(m), _ => v.clear() } };
                if !done { self.sh.event(keys::unsaved()); }
                self.sh.event(self.sh.safe.list());
            }
            Cmd::PrefsChanged => { *self.sh.prefs.borrow_mut() = self.sh.frost.borrow().store.prefs.clone(); self.web.run(c); }
            c => self.web.run(c),
        }
    }

    fn fullscreen(&mut self, on: bool) {
        unsafe {
            let h = self.hwnd;
            if on && self.full.is_none() {
                let mut p = WINDOWPLACEMENT { length: size_of::<WINDOWPLACEMENT>() as u32, ..Default::default() };
                let _ = GetWindowPlacement(h, &mut p);
                let style = WINDOW_STYLE(GetWindowLongW(h, GWL_STYLE) as u32);
                self.full = Some((p, style));
                let mut m = MONITORINFO { cbSize: size_of::<MONITORINFO>() as u32, ..Default::default() };
                let _ = GetMonitorInfoW(MonitorFromWindow(h, MONITOR_DEFAULTTONEAREST), &mut m);
                self.sh.outside(move |s| { let h = HWND(s.hwnd as _); let r = m.rcMonitor; SetWindowLongW(h, GWL_STYLE, (style & !(WS_OVERLAPPEDWINDOW | WS_MAXIMIZE)).0 as i32); let _ = SetWindowPos(h, Some(HWND_TOP), r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_FRAMECHANGED | SWP_NOOWNERZORDER); });
            } else if !on && let Some((p, style)) = self.full.take() {
                self.sh.outside(move |s| { let h = HWND(s.hwnd as _); SetWindowLongW(h, GWL_STYLE, style.0 as i32); let _ = SetWindowPlacement(h, &p); let _ = SetWindowPos(h, None, 0, 0, 0, 0, SWP_FRAMECHANGED | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOOWNERZORDER); });
            }
        }
    }

    fn save(&mut self) {
        let mut f = self.sh.frost.borrow_mut();
        f.save();
        let mut p = WINDOWPLACEMENT { length: size_of::<WINDOWPLACEMENT>() as u32, ..Default::default() };
        if unsafe { GetWindowPlacement(self.hwnd, &mut p) }.is_ok() {
            if let Some((q, _)) = self.full { p = q; }
            let (r, max) = (p.rcNormalPosition, p.showCmd == SW_SHOWMAXIMIZED.0 as u32);
            let _ = std::fs::write(f.store.dir().join("window.json"), format!("[{},{},{},{},{}]", r.left, r.top, r.right, r.bottom, max as i32));
        }
    }

    // ---------------------------------------------------------------- what comes in

    fn at(&self, lp: LPARAM) -> Pos2 { pos2((lp.0 & 0xFFFF) as i16 as f32, (lp.0 >> 16 & 0xFFFF) as i16 as f32) / self.scale }
    fn at_screen(&self, lp: LPARAM) -> Pos2 {
        let mut p = POINT { x: (lp.0 & 0xFFFF) as i16 as i32, y: (lp.0 >> 16 & 0xFFFF) as i16 as i32 };
        let _ = unsafe { ScreenToClient(self.hwnd, &mut p) };
        pos2(p.x as f32, p.y as f32) / self.scale
    }
    /// Says who a point belongs to, and tells the other one that the pointer left.
    fn whose(&mut self, at: Pos2) -> bool {
        let page = self.held.unwrap_or_else(|| self.web.current.is_some() && !self.sh.frost.borrow().takes(at));
        if page != self.sh.on_page.replace(page) {
            if page { self.events.push(egui::Event::PointerGone); } else { self.web.mouse(WM_MOUSELEAVE, 0, 0, pos2(0.0, 0.0)); }
            self.sh.set_cursor();
        }
        page
    }

    fn message(&mut self, msg: u32, wp: WPARAM, lp: LPARAM) -> Option<LRESULT> {
        const DONE: Option<LRESULT> = Some(LRESULT(0));
        let button = |b, pressed, at| egui::Event::PointerButton { pos: at, button: b, pressed, modifiers: modifiers() };
        match msg {
            FAR => { self.poke(); DONE }
            WM_SIZE => {
                let s = ((lp.0 & 0xFFFF) as u32, (lp.0 >> 16 & 0xFFFF) as u32);
                if s.0 > 0 && s.1 > 0 && s != self.size && wp.0 != SIZE_MINIMIZED as usize {
                    self.size = s;
                    if self.gpu.resize(s.0, s.1).is_err() { self.again(); }
                    // straight away: while the edge is being dragged the loop below doesn't run
                    self.picture();
                }
                DONE
            }
            WM_PAINT => { let _ = unsafe { ValidateRect(Some(self.hwnd), None) }; self.poke(); DONE }
            WM_MOVE => { self.web.moved(); None }
            WM_GETMINMAXINFO => { let m = unsafe { &mut *(lp.0 as *mut MINMAXINFO) }; m.ptMinTrackSize = POINT { x: (460.0 * self.scale) as i32, y: (420.0 * self.scale) as i32 }; DONE }
            WM_DPICHANGED => {
                self.dpi = (wp.0 & 0xFFFF) as f32 / 96.0;
                let r = unsafe { *(lp.0 as *const RECT) };
                self.sh.outside(move |s| { let _ = unsafe { SetWindowPos(HWND(s.hwnd as _), None, r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_NOZORDER | SWP_NOACTIVATE) }; });
                self.poke();
                DONE
            }
            WM_SETTINGCHANGE => { let d = sys::dark(); let mut f = self.sh.frost.borrow_mut(); f.system_dark = d; f.can_clear = sys::clear(self.hwnd); drop(f); self.poke(); None }
            WM_TIMECHANGE => { frost::app::CLOCK.store(sys::clock(), std::sync::atomic::Ordering::Relaxed); None }
            WM_SETFOCUS => { if self.focus.is_some() { self.sh.refocus.set(true); } self.poke(); DONE }
            WM_ACTIVATE => { if wp.0 & 0xFFFF != 0 { let c = sys::clear(self.hwnd); if let Ok(mut f) = self.sh.frost.try_borrow_mut() { f.can_clear = c; } self.sh.refocus.set(true); self.poke(); } else { self.events.push(egui::Event::PointerGone); } None }
            WM_COPYDATA => {
                let c = unsafe { &*(lp.0 as *const COPYDATASTRUCT) };
                if c.dwData == 1 && c.cbData > 0 && c.cbData < 1 << 16 { let t = unsafe { std::slice::from_raw_parts(c.lpData as *const u8, c.cbData as usize) }; self.sh.open(String::from_utf8_lossy(t).into_owned(), false); }
                self.sh.outside(|s| { let h = HWND(s.hwnd as _); if unsafe { IsIconic(h) }.as_bool() { let _ = unsafe { ShowWindow(h, SW_RESTORE) }; } });
                Some(LRESULT(1))
            }
            WM_CLOSE => {
                if wp.0 == 0 && self.web.downloading() {
                    self.sh.outside(|s| { let h = HWND(s.hwnd as _); let q = HSTRING::from(tr("Pobieranie jeszcze trwa. Zamknąć mimo to?", "A download is still running. Close anyway?")); if unsafe { MessageBoxW(Some(h), &q, w!("Frost"), MB_YESNO | MB_ICONQUESTION) } == IDYES { let _ = unsafe { PostMessageW(Some(h), WM_CLOSE, WPARAM(1), LPARAM(0)) }; } });
                    return DONE;
                }
                self.save();
                self.web.close();
                self.sh.outside(|s| { let _ = unsafe { DestroyWindow(HWND(s.hwnd as _)) }; });
                DONE
            }
            WM_ENDSESSION => { self.save(); DONE }

            // ---- where on the window ----
            WM_NCHITTEST => {
                let mut wr = RECT::default();
                let (x, y) = ((lp.0 & 0xFFFF) as i16 as i32, (lp.0 >> 16 & 0xFFFF) as i16 as i32);
                let _ = unsafe { GetWindowRect(self.hwnd, &mut wr) };
                if self.full.is_some() { return Some(LRESULT(HTCLIENT as isize)); }
                // the sides and the bottom are still Windows' own
                let r = unsafe { DefWindowProcW(self.hwnd, msg, wp, lp) };
                if !matches!(r.0 as u32, HTCLIENT | HTCAPTION | HTTOP | HTSYSMENU | HTMINBUTTON | HTMAXBUTTON | HTCLOSE) { return Some(r); }
                let at = self.at_screen(lp);
                let zoomed = unsafe { IsZoomed(self.hwnd) }.as_bool();
                if !zoomed && at.y < 5.0 { let e = (14.0 * self.scale) as i32; return Some(LRESULT(if x < wr.left + e { HTTOPLEFT } else if x > wr.right - e { HTTOPRIGHT } else { HTTOP } as isize)); }
                let _ = y;
                if self.held.is_none() && self.sh.frost.borrow().max_button().contains(at) { return Some(LRESULT(HTMAXBUTTON as isize)); }
                Some(LRESULT(if self.held.is_none() && self.sh.frost.borrow().drags(at) { HTCAPTION } else { HTCLIENT } as isize))
            }
            // the middle button is told as Windows' own so that it offers its layouts; the rest is done here
            WM_NCMOUSEMOVE => { self.track(true); if wp.0 == HTMAXBUTTON as usize { let at = self.at_screen(lp); self.events.push(egui::Event::PointerMoved(at)); self.inside = true; } else { self.events.push(egui::Event::PointerGone); } if self.sh.on_page.replace(false) { self.web.mouse(WM_MOUSELEAVE, 0, 0, pos2(0.0, 0.0)); } None }
            WM_NCLBUTTONDOWN | WM_NCLBUTTONDBLCLK if wp.0 == HTMAXBUTTON as usize => { let at = self.at_screen(lp); self.events.push(button(PointerButton::Primary, true, at)); DONE }
            WM_NCLBUTTONUP if wp.0 == HTMAXBUTTON as usize => { let at = self.at_screen(lp); self.events.push(button(PointerButton::Primary, false, at)); DONE }
            WM_NCMOUSELEAVE => { self.events.push(egui::Event::PointerGone); None }

            // ---- pointer ----
            WM_MOUSEMOVE => {
                let at = self.at(lp);
                self.track(false);
                if self.whose(at) { self.web.mouse(msg, wp.0 as u32 & 0xFFFF, 0, at); } else { self.events.push(egui::Event::PointerMoved(at)); }
                DONE
            }
            WM_MOUSELEAVE => { self.inside = false; if self.sh.on_page.replace(false) { self.web.mouse(msg, 0, 0, pos2(0.0, 0.0)); } self.events.push(egui::Event::PointerGone); DONE }
            WM_LBUTTONDOWN | WM_LBUTTONDBLCLK | WM_RBUTTONDOWN | WM_RBUTTONDBLCLK | WM_MBUTTONDOWN | WM_MBUTTONDBLCLK | WM_LBUTTONUP | WM_RBUTTONUP | WM_MBUTTONUP | WM_XBUTTONDOWN | WM_XBUTTONUP | WM_XBUTTONDBLCLK => {
                let at = self.at(lp);
                let page = self.whose(at);
                let down = !matches!(msg, WM_LBUTTONUP | WM_RBUTTONUP | WM_MBUTTONUP | WM_XBUTTONUP);
                if matches!(msg, WM_XBUTTONDOWN | WM_XBUTTONUP | WM_XBUTTONDBLCLK) {
                    // the side buttons go back and forward from anywhere
                    if down { let k = if wp.0 >> 16 & 1 != 0 { Key::ArrowLeft } else { Key::ArrowRight }; self.sh.frost.borrow_mut().key(k, Modifiers::ALT); self.poke(); }
                    return Some(LRESULT(1));
                }
                if down { if self.held.is_none() { self.held = Some(page); unsafe { SetCapture(self.hwnd); } } }
                if page {
                    if down && self.focus != self.web.current { self.sh.refocus.set(true); self.poke(); }
                    self.web.mouse(msg, wp.0 as u32 & 0xFFFF, 0, at);
                } else {
                    let b = match msg { WM_LBUTTONDOWN | WM_LBUTTONDBLCLK | WM_LBUTTONUP => PointerButton::Primary, WM_RBUTTONDOWN | WM_RBUTTONDBLCLK | WM_RBUTTONUP => PointerButton::Secondary, _ => PointerButton::Middle };
                    self.events.push(egui::Event::PointerMoved(at));
                    self.events.push(button(b, down, at));
                }
                if !down && wp.0 & 0x13 == 0 && self.held.take().is_some() { self.sh.outside(|_| { let _ = unsafe { ReleaseCapture() }; }); }
                DONE
            }
            WM_CAPTURECHANGED => { self.held = None; None }
            WM_MOUSEWHEEL | WM_MOUSEHWHEEL => {
                let at = self.at_screen(lp);
                let d = (wp.0 >> 16 & 0xFFFF) as i16;
                if self.whose(at) { self.web.mouse(msg, wp.0 as u32 & 0xFFFF, d as i32 as u32, at); } else {
                    let v = d as f32 / 120.0;
                    self.events.push(egui::Event::PointerMoved(at));
                    self.events.push(egui::Event::MouseWheel { unit: egui::MouseWheelUnit::Line, delta: if msg == WM_MOUSEWHEEL { vec2(0.0, v) } else { vec2(-v, 0.0) }, phase: egui::TouchPhase::Move, source: egui::MouseWheelSource::Wheel, modifiers: modifiers() });
                }
                DONE
            }
            WM_SETCURSOR if (lp.0 & 0xFFFF) as u32 == HTCLIENT => { self.sh.set_cursor(); Some(LRESULT(1)) }

            // ---- keys ----
            WM_KEYDOWN | WM_SYSKEYDOWN | WM_KEYUP | WM_SYSKEYUP => {
                let sys_key = matches!(msg, WM_SYSKEYDOWN | WM_SYSKEYUP);
                let down = matches!(msg, WM_KEYDOWN | WM_SYSKEYDOWN);
                let m = modifiers();
                let Some(key) = key_of(wp.0 as u16) else { return None };
                self.poke();
                if down && self.sh.frost.borrow_mut().key(key, m) { return DONE; }
                if sys_key { return None; }
                if down && m.ctrl {
                    match key { Key::C => self.events.push(egui::Event::Copy), Key::X => self.events.push(egui::Event::Cut), Key::V => if let Some(t) = sys::paste(self.hwnd) { self.events.push(egui::Event::Paste(t.replace("\r\n", "\n"))); }, _ => {} }
                }
                self.events.push(egui::Event::Key { key, physical_key: None, pressed: down, repeat: lp.0 >> 30 & 1 != 0, modifiers: m });
                None
            }
            // Alt with a letter is a shortcut here; without this Windows looks for a menu and beeps
            WM_SYSCHAR if wp.0 != 0x20 => DONE,
            WM_CHAR => {
                let u = wp.0 as u16;
                if (0xD800..0xDC00).contains(&u) { self.high = u; return DONE; }
                let c = if (0xDC00..0xE000).contains(&u) { char::decode_utf16([self.high, u]).next().and_then(|c| c.ok()) } else { char::from_u32(u as u32) };
                if let Some(c) = c.filter(|c| !c.is_control()) { self.events.push(egui::Event::Text(c.to_string())); }
                DONE
            }
            _ => None,
        }
    }
    /// Windows tells about the pointer leaving only when asked to.
    fn track(&mut self, frame: bool) {
        if self.inside && !frame { return; }
        self.inside = !frame;
        let _ = unsafe { TrackMouseEvent(&mut TRACKMOUSEEVENT { cbSize: size_of::<TRACKMOUSEEVENT>() as u32, dwFlags: if frame { TME_LEAVE | TME_NONCLIENT } else { TME_LEAVE }, hwndTrack: self.hwnd, dwHoverTime: 0 }) };
    }
}

fn suggestions(b: &[u8]) -> Option<Vec<String>> {
    let v: serde_json::Value = serde_json::from_slice(b).or_else(|_| serde_json::from_str(&String::from_utf8_lossy(b))).ok()?;
    Some(v.get(1)?.as_array()?.iter().filter_map(|x| x.as_str().map(String::from)).take(6).collect())
}

fn modifiers() -> Modifiers {
    let on = |k: VIRTUAL_KEY| unsafe { GetKeyState(k.0 as i32) } < 0;
    let (mut ctrl, mut alt) = (on(VK_CONTROL), on(VK_MENU));
    // the right Alt writes letters such as ą; Windows tells of it as of Ctrl and Alt together
    if on(VK_RMENU) && on(VK_LCONTROL) { ctrl = on(VK_RCONTROL); alt = false; }
    Modifiers { alt, ctrl, shift: on(VK_SHIFT), mac_cmd: false, command: ctrl }
}

fn key_of(vk: u16) -> Option<Key> {
    const LETTERS: [Key; 26] = [Key::A, Key::B, Key::C, Key::D, Key::E, Key::F, Key::G, Key::H, Key::I, Key::J, Key::K, Key::L, Key::M, Key::N, Key::O, Key::P, Key::Q, Key::R, Key::S, Key::T, Key::U, Key::V, Key::W, Key::X, Key::Y, Key::Z];
    const DIGITS: [Key; 10] = [Key::Num0, Key::Num1, Key::Num2, Key::Num3, Key::Num4, Key::Num5, Key::Num6, Key::Num7, Key::Num8, Key::Num9];
    const F: [Key; 12] = [Key::F1, Key::F2, Key::F3, Key::F4, Key::F5, Key::F6, Key::F7, Key::F8, Key::F9, Key::F10, Key::F11, Key::F12];
    Some(match vk {
        0x41..=0x5A => LETTERS[vk as usize - 0x41], 0x30..=0x39 => DIGITS[vk as usize - 0x30], // with Alt these write letters by their numbers
        0x60..=0x69 if unsafe { GetKeyState(VK_MENU.0 as i32) } >= 0 => DIGITS[vk as usize - 0x60], 0x70..=0x7B => F[vk as usize - 0x70],
        0x08 => Key::Backspace, 0x09 => Key::Tab, 0x0D => Key::Enter, 0x1B => Key::Escape, 0x20 => Key::Space, 0x21 => Key::PageUp, 0x22 => Key::PageDown, 0x23 => Key::End, 0x24 => Key::Home,
        0x25 => Key::ArrowLeft, 0x26 => Key::ArrowUp, 0x27 => Key::ArrowRight, 0x28 => Key::ArrowDown, 0x2D => Key::Insert, 0x2E => Key::Delete,
        0x6B | 0xBB => Key::Plus, 0x6D | 0xBD => Key::Minus, 0xBC => Key::Comma, 0xBE => Key::Period, _ => return None,
    })
}
