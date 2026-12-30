//! The state of the browser, what the platform tells it and what it wants from the platform.
use crate::{bar::Bar, dock::Dock, draw, i18n::{self, tr}, linked::Linked, math::{Spring, lerp, lerp_rect, ramp}, menu::{Act, Crank}, overview::Overview, panels::Panels, popups::Popups, search::Search, store::{self, Download, DownloadState, Language, Link, Session, Side, Store, Style, Turn}, theme::{Palette, ThemeMode, mix}, urls};
use egui::{Color32, Context, Key, Modifiers, Pos2, Rect, TextureHandle, Ui, pos2, vec2};
use std::{collections::{HashMap, HashSet}, path::PathBuf};

pub type TabId = u32;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Form { Phone, Desktop }

pub struct Config { pub dir: PathBuf, pub form: Form, pub version: String, pub system_polish: bool, pub fonts: Vec<Vec<u8>> }

/// What the platform is asked to do.
#[derive(Clone, Debug, PartialEq, serde::Serialize)]
pub enum Cmd {
    Open { id: TabId, url: String, private: bool },
    /// A page opened by another page: the platform already has it waiting under `token`.
    Adopt { id: TabId, token: u64, private: bool },
    Close { id: TabId },
    Go { id: TabId, url: String },
    Back { id: TabId },
    Forward { id: TabId },
    Reload { id: TabId, hard: bool },
    Stop { id: TabId },
    /// This one has the keyboard and is awake.
    Select { id: Option<TabId> },
    Snap { id: TabId },
    Find { id: TabId, text: String, step: i32 },
    FindEnd { id: TabId },
    Zoom { id: TabId, by: f32 },
    Print { id: TabId },
    SavePdf { id: TabId },
    Mute { id: TabId, on: bool },
    /// It has a place of its own: a link to another site opens beside it.
    Keep { id: TabId, on: bool },
    DarkPage { id: TabId, on: bool },
    Pip { id: TabId },
    DevTools { id: TabId },
    /// The last private tab is gone: so is everything it left behind.
    ForgetPrivate,
    ForgetBrowsing,
    ForgetPermits,
    Suggest { url: String, turn: u64 },
    MenuPick { token: u64, item: i32 },
    MenuDismiss { token: u64 },
    Permit { token: u64, allow: bool },
    Login { token: u64, name: String, password: String },
    LoginCancel { token: u64 },
    PopupAllow { token: u64 },
    PopupDrop { token: u64 },
    CancelDownload { id: u64 },
    OpenFile { path: String },
    ShowFile { path: String },
    CopyText(String),
    /// Answered with [`Event::Clipboard`].
    ReadClipboard,
    PrefsChanged,
    MakeDefault,
    Fullscreen(bool),
    DragWindow, Minimize, Maximize, CloseWindow,
    /// Looks for browsers to move in from; answered with [`Event::Sources`].
    FindSources,
    /// Answered with [`Event::Brought`].
    Bring(crate::safe::Move),
    /// Passwords from a file somebody has yet to choose.
    BringFile,
    /// Puts one of the [`Event::Offers`] into the page.
    Fill { id: TabId, offer: u64 },
    SaveKey { token: u64, keep: crate::safe::Keep },
    /// The password goes to the clipboard, and only there.
    CopyKey { id: u64 },
    DropKey { id: u64 },
    DropMail(String),
    DropKeys,
    /// A small tremble under the finger.
    Tick(f32),
}

#[derive(Clone, Debug, Default, serde::Deserialize)]
#[serde(default)]
pub struct MenuItem { pub id: i32, pub label: String, pub enabled: bool, pub checked: bool, pub line: bool, pub items: Vec<MenuItem> }

/// What the platform tells about pages and files.
#[derive(Clone, Debug, serde::Deserialize)]
pub enum Event {
    Title { id: TabId, title: String },
    Url { id: TabId, url: String },
    History { id: TabId, back: bool, forward: bool },
    Started { id: TabId },
    Finished { id: TabId, error: Option<PageError> },
    /// The page has something to show.
    Painted { id: TabId },
    /// How far the page was scrolled just now, and where it is.
    Scrolled { id: TabId, by: f32, y: f32 },
    /// Its colour along the top edge.
    TopColor { id: TabId, rgb: [u8; 3] },
    /// The colour it is written on. It isn't there any more when pages are see-through: Frost puts it under them.
    Ground { id: TabId, rgb: [u8; 3] },
    Icon { id: TabId, url: String, w: usize, h: usize, rgba: Vec<u8> },
    Snapshot { id: TabId, w: usize, h: usize, rgba: Vec<u8> },
    Audio { id: TabId, playing: bool },
    Blocked { id: TabId },
    Crashed { id: TabId },
    Closed { id: TabId },
    Fullscreen { id: TabId, on: bool },
    /// The page wants a new tab for `url`; it waits under `token`.
    NewTab { from: TabId, token: u64, background: bool },
    PopupBlocked { from: TabId, token: u64, url: String },
    OpenUrl { url: String },
    OpenPrivate { url: String },
    Found { id: TabId, at: u32, of: u32 },
    Zoomed { id: TabId, factor: f32 },
    Suggestions { turn: u64, words: Vec<String> },
    Menu { id: TabId, token: u64, #[serde(deserialize_with = "point")] at: Pos2, items: Vec<MenuItem> },
    AskPermit { id: TabId, token: u64, origin: String, kind: String },
    AskLogin { id: TabId, token: u64, host: String },
    Download(Download),
    Toast { text: String },
    Clipboard { text: String },
    /// There is news from the other device.
    Linked,
    Sources(Vec<crate::safe::Source>),
    Brought(crate::safe::Brought),
    /// Everything in the safe, without the secrets.
    Keys { logins: Vec<crate::safe::Item>, mails: Vec<String>, people: Vec<crate::safe::Item> },
    /// What would fit the field at `at`: left, top, width and height.
    Offers { id: TabId, at: [f32; 4], list: Vec<crate::safe::Offer> },
    OffersGone { id: TabId },
    /// Somebody has just signed in with something that isn't in the safe, or is different there.
    AskSave { id: TabId, token: u64, host: String, name: String, again: bool },
}

fn point<'a, D: serde::Deserializer<'a>>(d: D) -> Result<Pos2, D::Error> { serde::Deserialize::deserialize(d).map(|[x, y]: [f32; 2]| pos2(x, y)) }

#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Deserialize)]
pub enum PageError { Offline, NotFound, Refused, TimedOut, Unsafe, Other, Crashed }

/// A page and the place it is shown in. It is always laid out for the whole page area and scaled to
/// the width of `rect`; what does not fit the height is cut off.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct PageLayer {
    pub id: TabId, pub rect: Rect, pub radius: f32, pub alpha: f32,
    /// Lies under a see-through page, as solid as `solid` says.
    pub ground: Color32, pub solid: f32,
}

/// Pages show through here, blurred.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct FrostRect { pub rect: Rect, pub radius: f32, pub alpha: f32 }

#[derive(Clone, Debug)]
pub struct Frame {
    pub cmds: Vec<Cmd>,
    /// Bottom one first.
    pub pages: Vec<PageLayer>,
    pub frosts: Vec<FrostRect>,
    /// Under everything.
    pub base: Color32,
    /// How much `base` covers; under 1 the blurred desktop shows through it.
    pub veil: f32,
    /// Pages have no ground of their own.
    pub clear: bool,
    /// How soft what lies behind the window is.
    pub blur: f32,
    /// Where pages are laid out.
    pub area: Rect,
    /// Keys go to the interface, not to the page.
    pub keyboard: bool,
    pub dark: bool,
    pub title: String,
}

pub struct Tab {
    pub id: TabId,
    pub url: String,
    pub title: String,
    pub private: bool,
    /// The platform has a page for it; tabs from the last session wait until they are looked at.
    pub live: bool,
    pub loading: bool,
    pub painted: bool,
    pub back: bool,
    pub forward: bool,
    pub top: Option<Color32>,
    pub ground: Option<Color32>,
    pub audio: bool,
    pub muted: bool,
    pub dark: bool,
    pub zoom: f32,
    pub blocked: u32,
    pub error: Option<PageError>,
    pub snap: Option<TextureHandle>,
    pub(crate) snap_due: Option<f64>,
    /// The tab it was opened from.
    pub(crate) opener: Option<TabId>,
    /// The platform knows that it has a place of its own.
    pub(crate) kept: bool,
    /// The place at the top of the panel it belongs to; it isn't in the row of tabs then.
    pub pin: Option<u32>,
    /// When it was last brought to the front.
    pub(crate) used: f64,
}
/// Something that was closed: a page, or a place at the top of the panel.
pub(crate) struct Gone { pub link: Link, pub place: Option<usize> }

impl Tab {
    pub fn host(&self) -> String { urls::host(&self.url) }
    pub fn name(&self) -> String { if self.title.trim().is_empty() { self.host() } else { self.title.clone() } }
}

/// One page leaving sideways while its neighbour arrives.
pub(crate) struct Slide { pub a: TabId, pub b: Option<TabId>, pub dir: f32, pub s: Spring, pub held: bool }

pub const STRIP: f32 = 34.0;
const GAP: f32 = 18.0;

pub struct Frost {
    pub store: Store,
    pub form: Form,
    pub version: String,
    system_polish: bool,
    pub system_dark: bool,
    pub(crate) tabs: Vec<Tab>,
    pub(crate) selected: Option<TabId>,
    next_id: TabId,
    pub(crate) closed: Vec<Gone>,
    pub(crate) icons: HashMap<String, Option<TextureHandle>>,
    icons_light: HashMap<String, TextureHandle>,
    icons_asked: HashSet<String>,
    pub(crate) cmds: Vec<Cmd>,
    pub(crate) p: Palette,
    pub(crate) screen: Rect,
    /// Where the page lies when nothing moves.
    pub area: Rect,
    pub(crate) time: f64,
    pub(crate) dt: f32,
    pub(crate) moving: bool,
    pub(crate) hits: Vec<Rect>,
    /// Where the window can be taken and moved, except where something else is.
    pub(crate) holds: Vec<Rect>,
    pub(crate) grips: Vec<Rect>,
    pub(crate) frosts: Vec<FrostRect>,
    pub(crate) keyboard: bool,
    pub(crate) slide: Option<Slide>,
    /// Which one appears, over which one.
    rise: Option<(TabId, Option<TabId>, Spring)>,
    leaving: Vec<(TabId, Spring)>,
    pub(crate) fullscreen: bool,
    strip: [f32; 3],
    corner_max: Rect,
    veil: f32,
    /// Status bar and gesture bar of a phone.
    pub insets: (f32, f32),
    /// The keyboard on the screen is up for the page: the page ends above it and the bar makes room.
    pub page_keys: bool,
    /// The system can show what is behind the window.
    pub can_clear: bool,
    pub maximized: bool,
    pub(crate) bar: Bar,
    pub(crate) dock: Dock,
    pub(crate) crank: Crank,
    pub(crate) over: Overview,
    pub(crate) search: Search,
    pub(crate) panels: Panels,
    pub(crate) popups: Popups,
    pub(crate) linked: Linked,
    pub(crate) safe: crate::safe::Safe,
    pub(crate) pointer: Option<Pos2>,
    saved_at: f64,
    pub(crate) start_in: Spring,
    turn: u64,
}

impl Frost {
    pub fn new(ctx: &Context, c: Config) -> Self {
        ctx.set_fonts(draw::fonts(c.fonts));
        let store = Store::open(&c.dir);
        let mut f = Frost {
            form: c.form, version: c.version, system_polish: c.system_polish, system_dark: false, tabs: vec![], selected: None, next_id: 1, closed: vec![],
            icons: HashMap::new(), icons_light: HashMap::new(), icons_asked: HashSet::new(), cmds: vec![], p: Palette::new(false, store.prefs.accent, store.prefs.hue),
            screen: Rect::from_min_size(Pos2::ZERO, vec2(1280.0, 800.0)), area: Rect::from_min_size(pos2(0.0, STRIP), vec2(1280.0, 800.0 - STRIP)),
            time: 0.0, dt: 0.0, moving: false, hits: vec![], holds: vec![], grips: vec![], veil: -1.0, frosts: vec![], keyboard: false, slide: None, rise: None, leaving: vec![],
            fullscreen: false, strip: [-1.0; 3], corner_max: Rect::NOTHING, insets: (0.0, 0.0), page_keys: false, can_clear: false, maximized: false, bar: Bar::new(), dock: Dock::new(), crank: Crank::new(), over: Overview::new(), search: Search::new(),
            panels: Panels::new(), popups: Popups::new(), linked: Linked::read(store.load("link.json")), safe: crate::safe::Safe::new(), pointer: None, saved_at: 0.0, start_in: Spring::glide(0.0), turn: 0, store,
        };
        f.speak();
        if f.store.prefs.restore {
            let s = f.store.session.clone();
            for l in s.tabs {
                let id = f.id();
                f.tabs.push(new_tab(id, l.url, l.title, false));
            }
            f.selected = f.tabs.get(s.selected).or(f.tabs.last()).map(|t| t.id);
            if let Some(p) = s.pin.and_then(|p| f.store.pin(p)).cloned().filter(|_| f.form == Form::Desktop) { let id = f.id(); f.tabs.insert(0, Tab { pin: Some(p.id), ..new_tab(id, p.url, p.title, false) }); f.selected = Some(id); }
            if let Some(id) = f.selected { f.wake(id); f.cmds.push(Cmd::Select { id: Some(id) }); }
        }
        f
    }
    pub(crate) fn speak(&mut self) {
        i18n::set_polish(match self.store.prefs.language { Language::System => self.system_polish, Language::Polish => true, Language::English => false });
    }
    pub(crate) fn id(&mut self) -> TabId { self.next_id += 1; self.next_id - 1 }

    // ---------------------------------------------------------------- tabs

    pub fn tab(&self, id: TabId) -> Option<&Tab> { self.tabs.iter().find(|t| t.id == id) }
    pub(crate) fn tab_mut(&mut self, id: TabId) -> Option<&mut Tab> { self.tabs.iter_mut().find(|t| t.id == id) }
    pub fn current(&self) -> Option<&Tab> { self.selected.and_then(|id| self.tab(id)) }
    pub fn private(&self) -> bool { self.current().is_some_and(|t| t.private) }
    /// The tabs of one deck, in order; those with a place at the top aren't among them.
    pub(crate) fn deck(&self, private: bool) -> Vec<TabId> { self.tabs.iter().filter(|t| t.private == private && t.pin.is_none()).map(|t| t.id).collect() }

    fn wake(&mut self, id: TabId) {
        let Some(t) = self.tab_mut(id) else { return };
        if t.live { return; }
        t.live = true; t.kept = false;
        t.loading = true;
        let (url, private) = (t.url.clone(), t.private);
        self.cmds.push(Cmd::Open { id, url, private });
        self.dress(id);
    }
    /// What a fresh page has to know.
    fn dress(&mut self, id: TabId) {
        if self.store.prefs.dark_pages && self.p.dark { if let Some(t) = self.tab_mut(id) { t.dark = true; } self.cmds.push(Cmd::DarkPage { id, on: true }); }
    }

    pub fn open(&mut self, url: &str, private: bool, background: bool) -> TabId {
        let url = if self.store.prefs.clean_links { urls::clean(url) } else { url.to_owned() };
        let id = self.id();
        let opener = self.selected.filter(|_| background && self.form == Form::Desktop);
        self.insert(Tab { opener, ..new_tab(id, url, String::new(), private) }, background);
        id
    }
    fn insert(&mut self, t: Tab, background: bool) {
        let id = t.id;
        // next to the page it came from
        let mut at = match self.current().map(|c| (c.id, c.pin.is_some())) {
            // from a page at the top of the panel it goes to the top of the row
            Some((_, true)) => self.tabs.iter().position(|x| x.pin.is_none() && !x.private),
            Some((id, _)) => self.tabs.iter().position(|x| x.id == id).map(|i| i + 1),
            None => None,
        }.unwrap_or(self.tabs.len());
        // several from the same page lie in the order they were opened
        if background && t.opener.is_some() { while self.tabs.get(at).is_some_and(|x| x.opener == t.opener && x.private == t.private && x.pin.is_none()) { at += 1; } }
        let same = self.current().is_none_or(|c| c.private == t.private);
        if same { self.tabs.insert(at, t); } else { self.tabs.push(t); }
        self.wake(id);
        if background { self.bar.bump(); } else {
            self.arrive(id);
        }
        self.remember();
    }
    /// A page comes up that wasn't open before.
    pub(crate) fn arrive(&mut self, id: TabId) {
        let from = self.selected.filter(|s| *s != id);
        self.bring(id);
        let mut s = if self.form == Form::Desktop { Spring::new(0.0, 1.0, 700.0) } else { Spring::new(0.0, 0.9, 170.0) };
        s.go(1.0);
        self.slide = None;
        self.rise = Some((id, from, s));
        self.bar.unfold();
    }

    /// Selects a tab without any movement.
    pub(crate) fn bring(&mut self, id: TabId) {
        if self.selected == Some(id) { return; }
        if let Some(old) = self.selected { self.snap(old); }
        self.find_end();
        self.selected = Some(id);
        let now = self.time;
        if let Some(t) = self.tab_mut(id) { t.used = now; }
        self.wake(id);
        self.cmds.push(Cmd::Select { id: Some(id) });
        self.remember();
    }
    /// Selects a tab; its page slides in from the side it lies on.
    pub(crate) fn turn_to(&mut self, id: TabId) {
        let Some(from) = self.selected else { self.arrive(id); return };
        if from == id { return; }
        let ix = |x| self.tabs.iter().position(|t| t.id == x);
        let dir = if ix(id) > ix(from) { 1.0 } else { -1.0 };
        self.bring(id);
        if self.over.amount() > 0.01 || self.form == Form::Desktop && self.store.prefs.turn == Turn::Off { return; }
        let mut s = if self.form == Form::Desktop && self.store.prefs.turn == Turn::Fade { Spring::new(0.0, 1.0, 620.0) } else { Spring::new(0.0, 0.95, 260.0) };
        s.go(1.0);
        self.rise = None;
        self.slide = Some(Slide { a: from, b: Some(id), dir, s, held: false });
        self.bar.name_from(dir);
    }
    pub(crate) fn neighbour(&self, step: i32, around: bool) -> Option<TabId> {
        let cur = self.current()?;
        let mut deck = self.deck(cur.private);
        // the open ones from the top of the panel come first, as they lie there
        if !cur.private && self.form == Form::Desktop { deck.splice(0..0, self.store.pins.iter().filter_map(|p| self.pin_page(p.id))); }
        let i = deck.iter().position(|x| *x == cur.id)? as i32 + step;
        let n = deck.len() as i32;
        if n < 2 { return None; }
        if around { Some(deck[i.rem_euclid(n) as usize]) } else { deck.get(usize::try_from(i).ok()?).copied() }
    }

    pub fn close(&mut self, id: TabId) {
        let Some(i) = self.tabs.iter().position(|t| t.id == id) else { return };
        let next = if self.selected == Some(id) {
            let deck = self.deck(self.tabs[i].private);
            let k = deck.iter().position(|x| *x == id).unwrap_or(0);
            // back to the page it came from, or else to a neighbour
            let back = if self.tabs[i].pin.is_some() { self.tabs.iter().filter(|t| t.id != id && !t.private).max_by(|a, b| a.used.total_cmp(&b.used)).map(|t| t.id) } else { self.tabs[i].opener.filter(|o| deck.contains(o) || self.tab(*o).is_some_and(|t| t.pin.is_some() && !self.tabs[i].private)) };
            back.as_ref().or_else(|| deck.get(k + 1)).or_else(|| k.checked_sub(1).and_then(|k| deck.get(k))).copied()
                // the last private tab is gone: back to the ordinary ones
                .or_else(|| self.tabs.iter().rev().find(|t| t.id != id && t.pin.is_none()).map(|t| t.id))
        } else { self.selected };
        let t = self.tabs.remove(i);
        if !t.private && t.pin.is_none() && t.url.starts_with("http") { self.closed.push(Gone { link: Link { url: t.url.clone(), title: t.title.clone() }, place: None }); }
        self.popups.forget_tab(id, &mut self.cmds);
        if self.selected == Some(id) {
            self.search.shut();
            self.popups.find_open = false;
            self.slide = None;
            self.rise = None;
            self.selected = None;
            if t.live && self.over.amount() < 0.01 {
                let mut s = Spring::new(0.0, 1.0, if self.form == Form::Desktop { 700.0 } else { 190.0 });
                s.go(1.0);
                self.leaving.push((id, s));
            } else if t.live { self.cmds.push(Cmd::Close { id }); }
            if let Some(n) = next { self.selected = Some(n); let now = self.time; if let Some(t) = self.tab_mut(n) { t.used = now; } self.wake(n); }
            self.cmds.push(Cmd::Select { id: next });
        } else if t.live { self.cmds.push(Cmd::Close { id }); }
        if t.private && !self.tabs.iter().any(|t| t.private) { self.cmds.push(Cmd::ForgetPrivate); }
        if self.selected.is_none() { self.over.shut(); self.crank.shut(); self.fullscreen = false; }
        self.bar.unfold();
        self.remember();
    }
    pub(crate) fn undo_close(&mut self) {
        let Some(g) = self.closed.pop() else { return };
        match g.place { Some(at) => { self.store.keep(&g.link.url, &g.link.title, at); self.moving = true; } None => { self.open(&g.link.url, false, false); } }
    }

    pub(crate) fn go(&mut self, url: &str) {
        let Some(id) = self.selected else { self.open(url, false, false); return };
        let url = if self.store.prefs.clean_links { urls::clean(url) } else { url.to_owned() };
        if let Some(t) = self.tab_mut(id) { t.url = url.clone(); t.loading = true; t.error = None; }
        self.cmds.push(Cmd::Go { id, url });
        self.bar.unfold();
    }
    pub(crate) fn on_current(&mut self, f: impl FnOnce(TabId) -> Cmd) { if let Some(id) = self.selected { self.cmds.push(f(id)); } }
    pub(crate) fn reload(&mut self, hard: bool) {
        let Some(id) = self.selected else { return };
        if let Some(t) = self.tab_mut(id) { t.error = None; t.loading = true; }
        self.bar.spin();
        self.cmds.push(Cmd::Reload { id, hard });
    }
    pub(crate) fn snap(&mut self, id: TabId) { if self.tab(id).is_some_and(|t| t.live && t.painted && t.error.is_none()) { self.cmds.push(Cmd::Snap { id }); } }

    pub(crate) fn toggle_favorite(&mut self) {
        let Some((url, name)) = self.current().map(|t| (t.url.clone(), t.name())) else { return };
        let on = self.store.toggle_favorite(&url, &name);
        self.crank.liked(on);
        self.popups.toast(if on { draw::icon::HEART } else { draw::icon::HEART_BREAK }, tr(if on { "Dodano do ulubionych" } else { "Usunięto z ulubionych" }, if on { "Added to favourites" } else { "Removed from favourites" }));
    }

    pub(crate) fn remember(&mut self) {
        let mut tabs = vec![];
        let mut selected = 0;
        for t in self.tabs.iter().filter(|t| !t.private && t.pin.is_none() && t.url.starts_with("http")) {
            if self.selected == Some(t.id) { selected = tabs.len(); }
            tabs.push(Link { url: t.url.clone(), title: t.title.clone() });
        }
        self.store.set_session(Session { tabs, selected, pin: self.current().and_then(|t| t.pin) });
        self.link_tabs();
    }

    // ---------------------------------------------------------------- icons

    pub(crate) fn icon(&mut self, ctx: &Context, host: &str) -> Option<TextureHandle> {
        if self.p.dark && let Some(i) = self.icons_light.get(host) { return Some(i.clone()); }
        if let Some(i) = self.icons.get(host) { return i.clone(); }
        let t = self.store.load_icon(host).map(|(size, px)| self.icon_ready(ctx, host, size, &px));
        self.icons.insert(host.into(), t.clone());
        t
    }
    fn icon_ready(&mut self, ctx: &Context, host: &str, size: [usize; 2], px: &[u8]) -> TextureHandle {
        // a black mark would be lost on a dark Frost, so there it is white
        match draw::inverse(px) {
            Some(w) => { self.icons_light.insert(host.into(), ctx.load_texture(format!("light icon {host}"), egui::ColorImage::from_rgba_unmultiplied(size, &w), ICON)); }
            None => { self.icons_light.remove(host); }
        }
        ctx.load_texture(format!("icon {host}"), egui::ColorImage::from_rgba_unmultiplied(size, px), ICON)
    }

    // ---------------------------------------------------------------- the platform speaks

    pub fn event(&mut self, ctx: &Context, e: Event) {
        self.moving = true;
        let time = self.time;
        match e {
            Event::Title { id, title } => {
                let Some(t) = self.tab_mut(id) else { return };
                if t.title == title { return; }
                t.title = title.clone();
                let (url, private) = (t.url.clone(), t.private);
                if !private { self.store.retitle(&url, &title); }
                self.remember();
            }
            Event::Url { id, url } => {
                let Some(t) = self.tab_mut(id) else { return };
                if t.url == url { return; }
                if urls::host(&t.url) != urls::host(&url) { t.title.clear(); t.top = None; t.ground = None; }
                t.url = url;
                self.remember();
            }
            Event::History { id, back, forward } => if let Some(t) = self.tab_mut(id) { t.back = back; t.forward = forward; },
            Event::Started { id } => { self.offer_gone(id, true); if let Some(t) = self.tab_mut(id) { t.loading = true; t.blocked = 0; if self.selected == Some(id) { self.bar.unfold(); } } }
            Event::Finished { id, error } => {
                let Some(t) = self.tab_mut(id) else { return };
                t.loading = false;
                t.error = error;
                if error.is_some() { t.top = None; }
                t.snap_due = Some(time + 0.9);
                let (url, title, private) = (t.url.clone(), t.title.clone(), t.private);
                if error.is_none() && !private { self.store.visit(&url, &title); self.link_visit(); }
            }
            // what went wrong stays in sight until there is something better to show: engines try again by themselves
            Event::Painted { id } => if let Some(t) = self.tab_mut(id) { t.painted = true; t.error = None; t.snap_due = Some(time + 0.9); },
            Event::Scrolled { id, by, y } => {
                if let Some(t) = self.tab_mut(id) { t.snap_due = Some(time + 0.8); }
                if self.selected == Some(id) && self.form == Form::Phone && self.store.prefs.hide_on_scroll { self.bar.scrolled(by, y); }
            }
            Event::TopColor { id, rgb } => if let Some(t) = self.tab_mut(id) { t.top = Some(Color32::from_rgb(rgb[0], rgb[1], rgb[2])); },
            Event::Ground { id, rgb } => if let Some(t) = self.tab_mut(id) { t.ground = Some(Color32::from_rgb(rgb[0], rgb[1], rgb[2])); },
            Event::Icon { id, url, w, h, rgba } => {
                if w == 0 || h == 0 || w > 512 || rgba.len() != w * h * 4 { return; }
                let host = urls::host(&url);
                let private = self.tab(id).is_some_and(|t| t.private);
                // the small one from the engine doesn't push out a sharper one
                let t = self.icon(ctx, &host).filter(|t| t.resolution()[0] > w).unwrap_or_else(|| {
                    if !private && (w > 32 || self.icons_asked.insert(host.clone())) { self.store.save_icon(&host, w, &rgba); }
                    self.icon_ready(ctx, &host, [w, h], &rgba)
                });
                // a page with a place at the top may lead somewhere else at once, and would stay without a picture
                if let Some(own) = self.tab(id).and_then(|t| t.pin).and_then(|p| self.store.pin(p)).map(|p| urls::host(&p.url)).filter(|h| *h != host) && self.icon(ctx, &own).is_none() { self.store.save_icon(&own, w, &rgba); self.icons.insert(own, Some(t.clone())); }
                self.icons.insert(host, Some(t));
            }
            Event::Snapshot { id, w, h, rgba } => {
                if w == 0 || rgba.len() != w * h * 4 { return; }
                let Some(t) = self.tab_mut(id) else { return };
                let img = egui::ColorImage::from_rgba_unmultiplied([w, h], &rgba);
                match &mut t.snap { Some(s) => s.set(img, egui::TextureOptions::LINEAR), None => t.snap = Some(ctx.load_texture(format!("page {id}"), img, egui::TextureOptions::LINEAR)) }
            }
            Event::Audio { id, playing } => if let Some(t) = self.tab_mut(id) { t.audio = playing; },
            Event::Blocked { id } => if let Some(t) = self.tab_mut(id) { t.blocked += 1; },
            Event::Crashed { id } => if let Some(t) = self.tab_mut(id) { t.error = Some(PageError::Crashed); t.loading = false; },
            Event::Closed { id } => self.close(id),
            Event::Fullscreen { id, on } => if self.selected == Some(id) && self.fullscreen != on { self.fullscreen = on; self.cmds.push(Cmd::Fullscreen(on)); },
            Event::NewTab { from, token, background } => {
                let private = self.tab(from).is_some_and(|t| t.private);
                let id = self.id();
                let mut t = new_tab(id, String::new(), String::new(), private);
                t.live = true; t.kept = false;
                t.loading = true;
                t.opener = Some(from);
                self.cmds.push(Cmd::Adopt { id, token, private });
                self.dress(id);
                self.insert(t, background);
            }
            Event::PopupBlocked { from, token, url } => self.popups.blocked(from, token, &url, &mut self.cmds),
            Event::OpenUrl { url } => { let private = self.private(); self.open(&url, private, false); }
            Event::OpenPrivate { url } => { self.open(&url, true, false); }
            Event::Found { id, at, of } => if self.selected == Some(id) { self.popups.found = Some((at, of)); },
            Event::Zoomed { id, factor } => {
                let cur = self.selected == Some(id);
                if let Some(t) = self.tab_mut(id) && (t.zoom - factor).abs() > 0.004 { t.zoom = factor; if cur { self.popups.toast(draw::icon::MAGNIFYING_GLASS_PLUS, &format!("{:.0}%", factor * 100.0)); } }
            }
            Event::Suggestions { turn, words } => if turn == self.turn { self.search.suggestions = words; self.search.stale = true; },
            Event::Menu { id, token, at, items } => if self.selected == Some(id) && !items.is_empty() { self.popups.menu(token, at, items, &mut self.cmds); } else { self.cmds.push(Cmd::MenuDismiss { token }); },
            Event::AskPermit { id, token, origin, kind } => {
                let private = self.tab(id).is_some_and(|t| t.private);
                match self.store.permit(&origin, &kind).filter(|_| !private) {
                    Some(allow) => self.cmds.push(Cmd::Permit { token, allow }),
                    None => self.popups.ask_permit(id, token, origin, kind, private),
                }
            }
            Event::AskLogin { id, token, host } => self.popups.ask_login(id, token, host),
            Event::Download(d) => self.download(d),
            Event::Clipboard { text } => self.send_text(&text),
            Event::Linked => {}
            Event::Sources(all) => self.found_sources(all),
            Event::Brought(b) => self.brought(b),
            Event::Keys { logins, mails, people } => { self.safe.logins = logins; self.safe.mails = mails; self.safe.people = people; }
            Event::Offers { id, at, list } => self.offer(id, Rect::from_min_size(pos2(at[0], at[1]), vec2(at[2], at[3])), list),
            Event::OffersGone { id } => self.offer_gone(id, false),
            Event::AskSave { id, token, host, name, again } => self.popups.ask_save(id, token, host, name, again, &mut self.cmds),
            Event::Toast { text } => self.popups.toast(draw::icon::INFO, &text),
        }
    }

    fn download(&mut self, d: Download) {
        let was = self.store.downloads.iter().find(|x| x.id == d.id).map(|x| x.state);
        if d.state == DownloadState::Done && was != Some(DownloadState::Done) { self.bar.landed(); self.popups.downloaded(&d); }
        if d.state == DownloadState::Failed && was == Some(DownloadState::Running) { self.popups.toast(draw::icon::WARNING_CIRCLE, tr("Pobieranie nie powiodło się", "The download failed")); }
        let saved = was != Some(d.state);
        match self.store.downloads.iter_mut().find(|x| x.id == d.id) {
            Some(x) => *x = d,
            None => { self.popups.toast(draw::icon::DOWNLOAD_SIMPLE, &format!("{} {}", tr("Pobieram", "Downloading"), d.name)); self.store.downloads.push(d); }
        }
        if saved { self.store.touch_downloads(); }
    }
    /// How far all running downloads are together.
    pub fn downloading(&self) -> Option<f32> {
        let run: Vec<_> = self.store.downloads.iter().filter(|d| d.state == DownloadState::Running).collect();
        if run.is_empty() { return None; }
        let (got, all) = run.iter().filter(|d| d.total > 0).fold((0, 0), |s, d| (s.0 + d.got, s.1 + d.total));
        Some(if all == 0 { 0.0 } else { got as f32 / all as f32 })
    }

    pub(crate) fn ask_suggestions(&mut self, text: &str) {
        self.turn += 1;
        let t = text.trim();
        if t.is_empty() || !self.store.prefs.suggestions || self.search.private || urls::address_of(t).is_some() || t.starts_with('!') || t.len() > 100 { return; }
        self.cmds.push(Cmd::Suggest { url: self.store.prefs.engine.suggest_url(t), turn: self.turn });
    }

    // ---------------------------------------------------------------- keys

    /// Keys that belong to the browser, wherever the keyboard is. Says whether it took this one.
    pub fn key(&mut self, key: Key, m: Modifiers) -> bool {
        self.moving = true;
        let ctrl = m.command || m.ctrl;
        match key {
            Key::Escape => return self.step_back(),
            Key::ArrowDown if !ctrl && !m.alt && !m.shift => return self.offers_key(),
            Key::T if ctrl && m.shift => self.undo_close(),
            Key::T if ctrl => self.search.open(true, false, ""),
            Key::N if ctrl && m.shift => self.search.open(true, true, ""),
            Key::N if ctrl => self.search.open(true, false, ""),
            Key::W if ctrl && m.shift => self.cmds.push(Cmd::CloseWindow),
            Key::W | Key::F4 if ctrl => if let Some(id) = self.selected { self.close(id) },
            Key::Tab if ctrl => if let Some(id) = self.neighbour(if m.shift { -1 } else { 1 }, true) { self.turn_to(id) },
            Key::PageDown if ctrl && m.shift => self.nudge_tab(1),
            Key::PageUp if ctrl && m.shift => self.nudge_tab(-1),
            Key::PageDown if ctrl => if let Some(id) = self.neighbour(1, true) { self.turn_to(id) },
            Key::PageUp if ctrl => if let Some(id) = self.neighbour(-1, true) { self.turn_to(id) },
            Key::Num1 | Key::Num2 | Key::Num3 | Key::Num4 | Key::Num5 | Key::Num6 | Key::Num7 | Key::Num8 | Key::Num9 if ctrl && !m.alt => {
                let deck = self.deck(self.private());
                let n = key as usize - Key::Num1 as usize;
                if let Some(id) = if n == 8 { deck.last() } else { deck.get(n) } { self.turn_to(*id); }
            }
            Key::Num1 | Key::Num2 | Key::Num3 | Key::Num4 | Key::Num5 | Key::Num6 | Key::Num7 | Key::Num8 | Key::Num9 if m.alt && !ctrl && self.form == Form::Desktop => {
                let Some(p) = self.store.pins.get(key as usize - Key::Num1 as usize).map(|p| p.id) else { return false };
                self.open_pin(p);
            }
            Key::L if ctrl => self.edit_address(),
            Key::D if m.alt => self.edit_address(),
            Key::F6 => self.edit_address(),
            // with Alt, so that pages keep Ctrl+B, Ctrl+K and the like for themselves
            Key::K if m.alt && !ctrl => if let Some(id) = self.selected { self.duplicate(id) },
            Key::B if m.alt && !ctrl => {
                let s = &mut self.store.prefs.side;
                *s = match (*s, m.shift) { (Side::Left, false) | (Side::Right, true) => Side::Top, (Side::Top, false) | (Side::Bottom, true) => Side::Right, (Side::Right, false) | (Side::Left, true) => Side::Bottom, (Side::Bottom, false) | (Side::Top, true) => Side::Left };
                self.crank.shut();
                self.prefs_changed();
            }
            Key::S if m.alt && !ctrl && self.form == Form::Desktop => self.flip_slim(),
            Key::T if m.alt && self.form == Form::Desktop => self.panels.open(crate::panels::Which::Phone),
            Key::W if m.alt && self.form == Form::Desktop => self.send_page(),
            Key::C if m.alt && !ctrl => if self.selected.is_some() { self.act(Act::Copy) },
            Key::N if m.alt && !ctrl => if self.selected.is_some() { self.act(Act::Dark) },
            Key::P if m.alt && !ctrl => self.on_current(|id| Cmd::Pip { id }),
            Key::F if m.alt && !ctrl => { self.search.shut(); self.panels.shut(); self.crank.toggle(); }
            Key::O if ctrl && m.shift => self.panels.open(crate::panels::Which::Favorites),
            Key::U if m.alt && !ctrl && self.form == Form::Desktop => self.panels.open(crate::panels::Which::Keys),
            Key::F1 => self.act(Act::Keys),
            Key::D if ctrl => self.toggle_favorite(),
            Key::F if ctrl => self.find_start(),
            Key::F3 => self.find_step(if m.shift { -1 } else { 1 }),
            Key::G if ctrl => self.find_step(if m.shift { -1 } else { 1 }),
            Key::R if ctrl => self.reload(m.shift),
            Key::F5 => self.reload(ctrl || m.shift),
            Key::ArrowLeft if m.alt => self.on_current(|id| Cmd::Back { id }),
            Key::ArrowRight if m.alt => self.on_current(|id| Cmd::Forward { id }),
            Key::H if ctrl => self.panels.open(crate::panels::Which::History),
            Key::J if ctrl => self.panels.open(crate::panels::Which::Downloads),
            Key::Comma if ctrl => self.panels.open(crate::panels::Which::Settings),
            Key::P if ctrl => self.on_current(|id| Cmd::Print { id }),
            Key::A if ctrl && m.shift && self.form == Form::Phone => self.toggle_overview(),
            Key::Plus | Key::Equals if ctrl => self.on_current(|id| Cmd::Zoom { id, by: 1.0 }),
            Key::Minus if ctrl => self.on_current(|id| Cmd::Zoom { id, by: -1.0 }),
            Key::Num0 if ctrl => self.on_current(|id| Cmd::Zoom { id, by: 0.0 }),
            Key::F11 => { self.fullscreen = !self.fullscreen; self.cmds.push(Cmd::Fullscreen(self.fullscreen)); }
            Key::F12 => self.on_current(|id| Cmd::DevTools { id }),
            Key::I if ctrl && m.shift => self.on_current(|id| Cmd::DevTools { id }),
            Key::M if ctrl => if let Some(id) = self.selected { self.flip_sound(id) },
            _ => return false,
        }
        true
    }
    /// Escape, or the back gesture of a phone: closes what is on top.
    pub fn step_back(&mut self) -> bool {
        if self.offers_back() { return true; }
        if self.popups.step_back(&mut self.cmds) { return true; }
        if self.popups.find_open { self.find_end(); return true; }
        if self.crank.is_open() { self.crank.shut(); return true; }
        if self.search.is_open() { self.search.shut(); return true; }
        if self.panels.is_open() { self.panels.shut(); return true; }
        if self.over.is_open() { self.over.shut(); return true; }
        if self.fullscreen { self.fullscreen = false; self.cmds.push(Cmd::Fullscreen(false)); return true; }
        if self.current().is_some_and(|t| t.loading) && self.form == Form::Desktop { self.on_current(|id| Cmd::Stop { id }); if let Some(id) = self.selected && let Some(t) = self.tab_mut(id) { t.loading = false; } return true; }
        false
    }
    /// The back gesture of a phone. False when there is nowhere left to go back to.
    pub fn go_back(&mut self) -> bool {
        if self.step_back() { return true; }
        let Some(t) = self.current() else { return false };
        let (id, from) = (t.id, t.opener.filter(|o| self.tab(*o).is_some()));
        if t.back { self.cmds.push(Cmd::Back { id }); } else if from.is_some() { self.close(id); } else { return false; }
        true
    }
    pub(crate) fn edit_address(&mut self) {
        self.crank.shut();
        self.over.shut();
        self.panels.shut();
        let text = self.current().map(|t| urls::search_query(&t.url).unwrap_or_else(|| t.url.clone())).unwrap_or_default();
        self.search.open(self.selected.is_none(), self.private(), &text);
    }
    pub(crate) fn toggle_overview(&mut self) {
        // with no tabs left there is nothing to look over
        if self.tabs.is_empty() || self.form == Form::Desktop { return; }
        if self.over.is_open() { self.over.shut(); } else { if let Some(id) = self.selected { self.snap(id); } self.find_end(); self.search.shut(); self.crank.shut(); self.over.open(self.private()); }
    }
    pub(crate) fn find_start(&mut self) { if self.selected.is_some() { self.popups.find_open = true; self.popups.find_fresh = true; } }
    pub(crate) fn find_step(&mut self, step: i32) {
        if !self.popups.find_open { self.find_start(); return; }
        let text = self.popups.find_text.clone();
        if !text.is_empty() { self.on_current(|id| Cmd::Find { id, text, step }); }
    }
    pub(crate) fn find_end(&mut self) {
        if !self.popups.find_open { return; }
        self.popups.find_open = false;
        self.popups.found = None;
        self.on_current(|id| Cmd::FindEnd { id });
    }
    pub(crate) fn prefs_changed(&mut self) { self.speak(); self.store.touch_prefs(); self.cmds.push(Cmd::PrefsChanged); }

    // ---------------------------------------------------------------- one picture

    /// Whether a point belongs to the interface; everything else belongs to the page.
    pub fn takes(&self, at: Pos2) -> bool { self.selected.is_none() || !self.area.contains(at) || self.hits.iter().any(|r| r.contains(at)) }
    /// The strip at the top that moves the window.
    pub fn drags(&self, at: Pos2) -> bool { self.form == Form::Desktop && !self.fullscreen && self.holds.iter().any(|r| r.contains(at)) && !self.grips.iter().chain(&self.hits).any(|r| r.contains(at)) }
    /// The button that makes the window fill the screen, for the layouts Windows offers there.
    pub fn max_button(&self) -> Rect { if self.fullscreen { Rect::NOTHING } else if self.strip_height() > 0.0 { self.corner_max } else { self.dock.max_button() } }

    pub(crate) fn run(&mut self, s: &mut Spring) { if self.store.prefs.reduce_motion { s.set(s.to); } else if s.step(self.dt * self.store.prefs.pace / 100.0) { self.moving = true; } }

    /// For what appears and goes away. On a computer it only fades, right where it lies: from here on
    /// everything in `ui` is as faint as `s` says, and the shape is the final one at once.
    pub(crate) fn appear(&mut self, ui: &mut Ui, s: &mut Spring) -> f32 {
        if self.form == Form::Phone { self.run(s); return s.x; }
        s.tune(1.0, 620.0);
        self.run(s);
        ui.set_opacity(s.x.clamp(0.0, 1.0));
        1.0
    }

    /// Draws everything into `ui`. Ask for the next frame while [`Frost::is_moving`].
    pub fn frame(&mut self, ui: &mut Ui) -> Frame {
        let ctx = ui.ctx().clone();
        self.screen = ctx.content_rect();
        let time = ctx.input(|i| i.time);
        self.dt = ((time - self.time) as f32).clamp(0.0, 0.05);
        self.time = time;
        self.moving = false;
        self.keyboard = false;
        self.hits.clear();
        self.holds.clear();
        self.grips.clear();
        self.frosts.clear();
        self.link_poll(&ctx);
        let dark = match self.store.prefs.theme { ThemeMode::System => self.system_dark, ThemeMode::Light => false, ThemeMode::Dark => true };
        self.p = if self.over.private_shown(self.private()) { Palette::private() } else { Palette::new(dark, self.store.prefs.accent, self.store.prefs.hue) };
        // whatever happens to lie behind the window, the quieter words stay readable
        if self.can_clear { self.p.secondary = crate::theme::mix(self.p.secondary, self.p.content, 0.4); }
        self.style(&ctx);
        if self.form == Form::Desktop { self.plan(); } else {
            let foot = if self.page_keys { self.insets.1 } else { 0.0 };
            self.area = Rect::from_min_max(self.screen.min + vec2(0.0, if self.fullscreen { 0.0 } else { self.insets.0 }), self.screen.max - vec2(0.0, foot));
        }

        if self.tabs.is_empty() && self.over.is_open() { self.over.shut(); }
        let mut o = self.over.s;
        if self.form == Form::Desktop { o.tune(1.0, 520.0); }
        self.run(&mut o);
        self.over.s = o;

        let pages = self.pages();
        self.start_screen(ui);
        self.overview(ui);
        self.errors(ui, &pages);
        if self.form == Form::Desktop && self.selected.is_some() {
            // a thin line where the page ends, so its round corners are as smooth as everything else
            if !self.fullscreen && !self.spread() { let c = if self.floor_dark() { Color32::WHITE } else { Color32::BLACK }; ui.painter().rect_stroke(self.area, draw::radius(self.store.prefs.page_round), egui::Stroke::new(1.0, crate::theme::a(c, 0.10)), egui::StrokeKind::Inside); }
            self.page_glow(ui);
        }
        if !self.fullscreen { self.strip(ui); }
        if self.fullscreen { self.bar.beat(self.dt, true, &mut self.moving); }
        else if self.form == Form::Desktop { self.dock(ui); }
        else if !self.page_keys { self.bar(ui); }
        self.offers_ui(ui);
        ui.set_opacity(1.0);
        self.find_bar(ui);
        ui.set_opacity(1.0);
        self.search_panel(ui);
        ui.set_opacity(1.0);
        self.panel(ui);
        ui.set_opacity(1.0);
        self.popups_ui(ui);

        // pictures of pages for the overview, once they have come to rest
        let due: Vec<TabId> = self.tabs.iter().filter(|t| t.snap_due.is_some_and(|d| d <= time) && self.selected == Some(t.id)).map(|t| t.id).collect();
        for id in due { if let Some(t) = self.tab_mut(id) { t.snap_due = None; } if self.over.amount() < 0.01 && self.slide.is_none() { self.snap(id); } }
        if let Some(d) = self.current().and_then(|t| t.snap_due) { ctx.request_repaint_after_secs((d - time).max(0.0) as f32 + 0.02); }
        if self.store.dirty() {
            if time - self.saved_at > 2.0 { self.store.save(); self.saved_at = time; } else { ctx.request_repaint_after_secs(2.1); }
        }
        if self.moving { ctx.request_repaint(); }
        let (base, veil) = self.floor();
        Frame {
            veil, clear: self.clear_pages(), blur: self.store.prefs.blur,
            cmds: { for t in &mut self.tabs { if t.live && t.kept != t.pin.is_some() { t.kept = !t.kept; self.cmds.push(Cmd::Keep { id: t.id, on: t.kept }); } } std::mem::take(&mut self.cmds) }, pages, frosts: std::mem::take(&mut self.frosts), base, area: self.area, keyboard: self.keyboard, dark,
            title: self.current().filter(|t| !t.private).map(|t| t.name()).unwrap_or_default(),
        }
    }
    /// Pages show what lies behind them.
    pub(crate) fn clear_pages(&self) -> bool { self.can_clear && self.store.prefs.page_glass >= 1.0 }
    fn ground(&self, id: TabId) -> Color32 { self.tab(id).and_then(|t| t.ground.or(t.top)).unwrap_or(self.p.base) }
    /// The page's colour is that of the whole window.
    fn spread(&self) -> bool { self.form == Form::Phone || self.store.prefs.style == Style::Over }
    /// How much the ground of a page covers when it lies still; the floor is under it as well.
    fn solid(&self) -> f32 {
        if self.spread() { return 0.0; }
        let (window, page) = (self.store.prefs.glass / 100.0, self.store.prefs.page_glass / 100.0);
        if self.fullscreen || window <= 0.01 { 1.0 - page } else { (1.0 - page / window).clamp(0.0, 1.0) }
    }
    /// What lies under everything, and how much it covers of what is behind the window.
    fn floor(&mut self) -> (Color32, f32) {
        let o = self.over.amount();
        let page = self.selected.filter(|_| self.spread());
        let c = page.map_or(self.p.base, |id| if self.clear_pages() || self.form == Form::Desktop && self.store.prefs.side.upright() { self.ground(id) } else { self.tab(id).and_then(|t| t.top).unwrap_or(self.p.base) });
        let want = mix(c, self.p.base, o);
        let want = [want.r() as f32, want.g() as f32, want.b() as f32];
        // it flows over to the next colour
        if self.strip[0] < 0.0 || self.store.prefs.reduce_motion { self.strip = want; }
        let k = 1.0 - (-self.dt * 11.0).exp();
        for (c, w) in self.strip.iter_mut().zip(want) { if (*c - w).abs() > 0.6 { *c += (w - *c) * k; self.moving = true; } else { *c = w; } }
        let pr = &self.store.prefs;
        let veil = if !self.can_clear { 1.0 } else {
            let window = 1.0 - pr.glass / 100.0;
            if page.is_some() && self.clear_pages() { lerp(1.0 - pr.page_glass / 100.0, window, o) } else if self.fullscreen { 1.0 } else { window }
        };
        if self.veil < 0.0 || self.store.prefs.reduce_motion { self.veil = veil; }
        self.veil = if (self.veil - veil).abs() < 0.004 { veil } else { self.moving = true; lerp(self.veil, veil, k) };
        (Color32::from_rgb(self.strip[0] as u8, self.strip[1] as u8, self.strip[2] as u8), self.veil)
    }
    /// The colour under everything asks for light letters.
    pub(crate) fn floor_dark(&self) -> bool { if self.strip[0] < 0.0 { self.p.dark } else { 0.299 * self.strip[0] + 0.587 * self.strip[1] + 0.114 * self.strip[2] <= 140.0 } }
    pub fn is_moving(&self) -> bool { self.moving }
    /// Writes down everything; for when the window closes.
    pub fn save(&mut self) { self.remember(); self.store.save(); }

    fn style(&self, ctx: &Context) {
        let p = self.p;
        ctx.set_theme(if p.dark { egui::Theme::Dark } else { egui::Theme::Light });
        ctx.all_styles_mut(|s| {
            s.visuals.override_text_color = Some(p.content);
            s.visuals.selection.bg_fill = crate::theme::a(p.accent, 0.38);
            s.visuals.selection.stroke.color = p.content;
            s.visuals.text_cursor.stroke = egui::Stroke::new(2.0, p.ink);
            s.visuals.weak_text_color = Some(p.secondary);
            s.interaction.selectable_labels = false;
        });
    }

    /// Where every page is right now.
    fn pages(&mut self) -> Vec<PageLayer> {
        let area = self.area;
        let desktop = self.form == Form::Desktop;
        let clear = self.clear_pages();
        let round = if self.fullscreen || self.spread() { 0.0 } else { self.store.prefs.page_round };
        let rest = if clear { self.solid() } else { 0.0 };
        let mut out: Vec<PageLayer> = vec![];
        let full = |id, d: egui::Vec2, alpha| PageLayer { id, rect: area.translate(d), radius: round, alpha, ground: Color32::BLACK, solid: rest };
        let o = self.over.amount();
        if let Some(mut s) = self.slide.take() {
            if !s.held { self.run(&mut s.s); }
            let v = s.s.x;
            let done = !s.held && !s.s.moving();
            // pages go the way their tabs lie: one under another or side by side
            let up = desktop && self.store.prefs.side.upright();
            let way = |x: f32| if up { vec2(0.0, x) } else { vec2(x, 0.0) };
            if !done || s.held {
                if desktop && self.store.prefs.turn == Turn::Fade {
                    let v = v.clamp(0.0, 1.0);
                    out.push(full(s.a, vec2(0.0, 0.0), if clear { 1.0 - ramp(v, 0.0, 0.55) } else { 1.0 }));
                    if let Some(b) = s.b { out.push(full(b, vec2(0.0, 0.0), ramp(v, if clear { 0.25 } else { 0.0 }, 0.9))); }
                } else {
                    let w = if up { area.height() } else { area.width() } + GAP;
                    out.push(full(s.a, way(-s.dir * v * w), 1.0));
                    if let Some(b) = s.b { out.push(full(b, way(s.dir * (1.0 - v) * w), 1.0)); }
                }
                self.slide = Some(s);
            }
        }
        if out.is_empty() && let Some(id) = self.selected {
            if o > 0.0 {
                // the page shrinks into its card
                // and stays under its picture there: page and picture reach the screen by different ways,
                // so swapping them at one moment would leave a hole for a frame
                let hand = o < 0.999 || self.over.rests(id, self.private());
                let solid = if clear { lerp(rest, 1.0, ramp(o, 0.0, 0.5)) } else { 0.0 };
                // on a computer it only fades away where it is, and the cards appear in its place
                if hand && desktop { out.push(full(id, vec2(0.0, 0.0), 1.0 - o.min(1.0))); }
                else if hand { let card = self.card_rect(id); out.push(PageLayer { rect: lerp_rect(area, card, o), radius: lerp(round, 18.0, ramp(o, 0.0, 0.3)), solid, ..full(id, vec2(0.0, 0.0), 1.0) }); }
            } else if let Some((r, from, mut s)) = self.rise.take() {
                self.run(&mut s);
                let under = from.filter(|_| r == id);
                if s.moving() && r == id {
                    if let Some(u) = under && self.tab(u).is_some_and(|t| t.live) { out.push(full(u, vec2(0.0, 0.0), if clear { 1.0 - ramp(s.x, 0.0, 0.4) } else { 1.0 })); }
                    // on a computer it only appears; a whole window flying up is too much
                    let (small, far) = if desktop { (0.0, 0.0) } else { (0.10, 0.22) };
                    let size = area.size() * (1.0 - small + small * s.x);
                    let rect = Rect::from_min_size(pos2(area.center().x - size.x / 2.0, area.top() + (1.0 - s.x) * area.height() * far), size);
                    out.push(PageLayer { rect, radius: if desktop { round } else { lerp(22.0, round, ramp(s.x, 0.8, 1.0)) }, ..full(id, vec2(0.0, 0.0), ramp(s.x, 0.0, if desktop { 0.95 } else { 0.45 })) });
                    self.rise = Some((r, from, s));
                } else { out.push(full(id, vec2(0.0, 0.0), 1.0)); }
            } else { out.push(full(id, vec2(0.0, 0.0), 1.0)); }
        }
        let mut stay = vec![];
        for (id, mut s) in std::mem::take(&mut self.leaving) {
            self.run(&mut s);
            if s.moving() {
                let (small, far) = if desktop { (0.0, 0.0) } else { (0.14, 0.9) };
                if clear { for l in &mut out { l.alpha *= ramp(s.x, 0.15, 0.7); } }
                let size = area.size() * (1.0 - small * s.x);
                let rect = Rect::from_min_size(pos2(area.center().x - size.x / 2.0, area.top() + s.x * area.height() * far), size);
                let gone = if desktop { ramp(s.x, 0.0, 0.95) } else { ramp(s.x, 0.45, 0.95) };
                out.push(PageLayer { rect, radius: if desktop { round } else { lerp(round, 22.0, ramp(s.x, 0.0, 0.1)) }, ..full(id, vec2(0.0, 0.0), 1.0 - gone) });
                stay.push((id, s));
            } else { self.cmds.push(Cmd::Close { id }); }
        }
        self.leaving = stay;
        out.retain(|l| l.rect.intersects(self.screen));
        for l in &mut out { l.ground = self.ground(l.id); }
        // a page with nothing on it yet would flash white
        if !desktop { for l in &mut out { if self.tab(l.id).is_some_and(|t| !t.painted) { l.alpha = 0.0; } } }
        out
    }

    /// The strip along the top: the page's name and the window's buttons, unless they are on the bar.
    fn strip(&mut self, ui: &mut Ui) {
        if self.form == Form::Phone { return; }
        let h = self.strip_height();
        if h == 0.0 {
            // what is left of the frame over the bar and the page moves the window
            self.holds.push(Rect::from_min_max(self.screen.min, pos2(self.screen.right(), self.area.top().min(self.store.prefs.gap))));
            return;
        }
        let r = Rect::from_min_size(self.screen.min, vec2(self.screen.width(), h));
        self.holds.push(r);
        let o = self.over.amount();
        let dark = self.floor_dark();
        let ink = if dark { Color32::from_rgb(0xF2, 0xF4, 0xF8) } else { Color32::from_rgb(0x12, 0x15, 0x1C) };
        let p = ui.painter().clone();
        if let Some(t) = self.current().filter(|_| o < 0.5 && !self.topped()) {
            let private = t.private;
            let g = draw::line(&p, &t.name(), draw::text(12.0), crate::theme::a(ink, 0.7 * (1.0 - 2.0 * o)), (r.width() - 340.0).max(60.0));
            let at = draw::put(&p, g, r.center(), egui::Align2::CENTER_CENTER);
            if private { draw::glyph_filled(&p, at.left_center() - vec2(14.0, 0.0), draw::fill::DETECTIVE, 14.0, crate::theme::a(ink, 0.7)); }
        }
        for (i, (g, cmd)) in [(draw::icon::MINUS, Cmd::Minimize), (if self.maximized { draw::icon::COPY_SIMPLE } else { draw::icon::SQUARE }, Cmd::Maximize), (draw::icon::X, Cmd::CloseWindow)].into_iter().enumerate() {
            let b = Rect::from_min_size(pos2(r.right() - 46.0 * (3 - i) as f32, r.top()), vec2(46.0, r.height()));
            self.grips.push(b);
            if i == 1 { self.corner_max = b; }
            let resp = ui.interact(b, ui.scope_id().with(("caption", i)), egui::Sense::click());
            let hot = resp.hovered();
            if hot { p.rect_filled(b, 0.0, if i == 2 { Color32::from_rgb(0xE8, 0x3B, 0x41) } else { crate::theme::a(ink, 0.10) }); }
            draw::glyph(&p, b.center(), g, 13.0, if hot && i == 2 { Color32::WHITE } else { ink });
            if resp.clicked() { self.cmds.push(cmd); }
        }
    }
}

/// Pictures of sites are drawn at many sizes.
const ICON: egui::TextureOptions = egui::TextureOptions::LINEAR.with_mipmap_mode(Some(egui::TextureFilter::Linear));

pub(crate) fn new_tab(id: TabId, url: String, title: String, private: bool) -> Tab {
    Tab { id, url, title, private, live: false, loading: false, painted: false, back: false, forward: false, top: None, ground: None, audio: false, muted: false, dark: false, zoom: 1.0, blocked: 0, error: None, snap: None, snap_due: None, opener: None, pin: None, kept: false, used: 0.0 }
}

pub(crate) fn greeting() -> &'static str {
    // the clock of this place, without asking for a whole calendar library
    let h = local_hour();
    if (5..12).contains(&h) { tr("Dzień dobry", "Good morning") } else if (12..18).contains(&h) { tr("Cześć", "Good afternoon") } else if (18..23).contains(&h) { tr("Dobry wieczór", "Good evening") } else { tr("Nocna zmiana?", "Up late?") }
}
/// Minutes between this place's clock and UTC; the platform knows them.
pub static CLOCK: std::sync::atomic::AtomicI32 = std::sync::atomic::AtomicI32::new(60);
pub(crate) fn local_secs(at: u64) -> i64 { at as i64 + 60 * CLOCK.load(std::sync::atomic::Ordering::Relaxed) as i64 }
fn local_hour() -> i64 { local_secs(store::now()).rem_euclid(86400) / 3600 }

// for the platforms and for tests
impl Frost {
    pub fn bar_place(&self) -> (Rect, Pos2) { let g = self.geo(); (g.cap, g.plus) }
    /// Above this the bottom of the page is free.
    pub(crate) fn foot(&self) -> f32 { if self.form == Form::Desktop { self.area.bottom() - 6.0 } else { self.geo().cap.top() } }
    /// The place things in the middle are centred on.
    pub(crate) fn middle(&self) -> f32 { if self.form == Form::Desktop { self.area.center().x } else { self.screen.center().x } }
    pub fn overview_open(&self) -> bool { self.over.is_open() }
    /// Tabs in the row, without those at the top of the panel.
    pub fn row_count(&self) -> usize { self.deck(self.private()).len() }
    pub fn show_trays(&mut self) { self.panels.open_at(crate::panels::Which::Settings, crate::panels::ICONS); }
    pub fn tool_place(&self, t: crate::store::Tool) -> Option<Rect> { self.panels.tools.iter().find(|x| x.0 == t).map(|x| x.1) }
    pub fn card_place(&self, i: usize) -> Option<Rect> { self.deck(self.private()).get(i).map(|id| self.card_rect(*id)) }
    pub fn tab_count(&self) -> usize { self.tabs.len() }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// How many pictures are drawn in the ten seconds after a page has come to rest.
    fn at_rest(form: Form) -> usize {
        let dir = std::env::temp_dir().join(format!("frost-rest-{form:?}-{}", std::process::id()));
        let ctx = Context::default();
        let mut f = Frost::new(&ctx, Config { dir: dir.clone(), form, version: "0".into(), system_polish: false, fonts: vec![] });
        f.can_clear = form == Form::Desktop;
        f.open("https://example.com", false, false);
        let id = f.tabs[0].id;
        let (mut now, mut n) = (0.0, 0);
        let mut told = false;
        while now < 30.0 {
            if now > 1.0 && !told {
                told = true;
                f.event(&ctx, Event::Started { id });
                f.event(&ctx, Event::Url { id, url: "https://example.com/".into() });
                f.event(&ctx, Event::Painted { id });
                f.event(&ctx, Event::Title { id, title: "Example".into() });
                f.event(&ctx, Event::Ground { id, rgb: [13, 17, 23] });
                f.event(&ctx, Event::TopColor { id, rgb: [13, 17, 23] });
                f.event(&ctx, Event::Finished { id, error: None });
            }
            let input = egui::RawInput { screen_rect: Some(Rect::from_min_size(pos2(0.0, 0.0), vec2(1280.0, 800.0))), time: Some(now), ..Default::default() };
            let mut out = ctx.run_ui(input, |ui| { f.frame(ui); });
            out.textures_delta.clear();
            if now > 20.0 { n += 1; }
            let next = out.viewport_output[&egui::ViewportId::ROOT].repaint_delay.as_secs_f64();
            now += if told { next.clamp(1.0 / 60.0, 5.0) } else { 1.0 / 60.0 };
        }
        let _ = std::fs::remove_dir_all(dir);
        n
    }

    #[test]
    fn a_page_at_rest_costs_nothing() {
        for form in [Form::Desktop, Form::Phone] { let n = at_rest(form); assert!(n < 6, "{form:?} drew {n} pictures"); }
    }
}
