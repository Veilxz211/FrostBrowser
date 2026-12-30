//! What Frost remembers, in plain files on this device.
use crate::{theme::{Accent, BarSize, ThemeMode}, urls::Engine};
use serde::{Deserialize, Serialize, de::DeserializeOwned};
use std::{collections::HashMap, fs, path::{Path, PathBuf}, time::{SystemTime, UNIX_EPOCH}};

#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum Language { #[default] System, Polish, English }

/// Where the bar of a computer is.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum Side { #[default] Left, Right, Top, Bottom }
impl Side { pub fn upright(self) -> bool { matches!(self, Side::Left | Side::Right) } }

/// What the bar of a computer is like: over the page's own colour, a card next to the page's card, or
/// written straight on the window.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum Style { #[default] Over, Cards, Plain }

/// How the chosen tab is marked.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum TabLook { #[default] Soft, Color, Line, Outline }

/// Where the button of a new tab lies: away from the tabs at the end of the panel, before them, right behind them, or nowhere.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum Plus { #[default] End, First, Last, Off }

/// How one page gives way to another.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum Turn { #[default] Fade, Slide, Off }

/// Where the light runs while a page loads.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum Glow { #[default] Address, Page, Line, Off }

/// A button that can be put on the bar of a computer.
#[derive(Clone, Copy, PartialEq, Eq, Hash, Debug, Serialize, Deserialize)]
pub enum Tool { Settings, Downloads, History, Favorites, Phone, Private, Safe, Undo, Dark, Copy, Send }
impl Tool { pub const ALL: [Tool; 11] = [Tool::Settings, Tool::Downloads, Tool::History, Tool::Favorites, Tool::Phone, Tool::Private, Tool::Safe, Tool::Undo, Tool::Dark, Tool::Copy, Tool::Send]; }

#[derive(Clone, PartialEq, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct Prefs {
    pub theme: ThemeMode,
    pub accent: Accent,
    pub bar: BarSize,
    pub reduce_motion: bool,
    pub hide_on_scroll: bool,
    pub language: Language,
    pub engine: Engine,
    pub suggestions: bool,
    pub keep_history: bool,
    pub block_ads: bool,
    pub block_popups: bool,
    pub refuse_cookies: bool,
    pub clean_links: bool,
    pub save_passwords: bool,
    pub dark_pages: bool,
    /// What a computer and a phone have in common.
    pub share_tabs: bool,
    pub share_history: bool,
    pub share_favorites: bool,
    /// Without the narrow strip Google has along the left of its results.
    pub hide_rail: bool,
    pub restore: bool,
    pub ask_where: bool,
    pub greeting: bool,
    pub tour: u32,

    // ---- how much shows through, in hundredths
    /// The window.
    pub glass: f32,
    /// The pages themselves.
    pub page_glass: f32,
    /// How soft the things behind the window are, in points.
    pub blur: f32,

    // ---- the bar and the pages of a computer
    pub side: Side,
    pub style: Style,
    /// Only pictures, no words.
    pub slim: bool,
    pub width: f32,
    pub gap: f32,
    pub round: f32,
    pub page_round: f32,
    /// How solid the bar is, in hundredths.
    pub fill: f32,
    /// How much of the accent is mixed into it.
    pub tint: f32,
    pub shadow: bool,
    /// A bar along the top with the address and the buttons; the panel is left to the tabs.
    pub top_bar: bool,
    /// How wide the address on it may be.
    pub address: f32,
    /// Buttons of the window in the corner instead of on the bar.
    pub corner: bool,
    pub brand: bool,
    /// How many favourites were on the panel, before pages got a place of their own there.
    pub tiles: u8,
    /// How many kept pages lie side by side.
    pub pin_cols: u8,
    /// The buttons at the end of the bar, in order; nothing until somebody moves one.
    pub foot: Option<Vec<Tool>>,
    /// The same for the narrow bar.
    pub foot_slim: Option<Vec<Tool>>,
    /// The buttons next to the menu along the top.
    pub top_tools: Vec<Tool>,
    pub glow: Glow,
    pub whole_address: bool,
    pub show_history: bool,
    pub show_favorites: bool,
    pub show_downloads: bool,
    pub show_private: bool,
    pub show_phone: bool,
    pub tab_height: f32,
    pub tab_round: f32,
    pub tab_look: TabLook,
    pub cross_always: bool,
    pub previews: bool,
    /// The button for a new tab lies above the tabs.
    pub plus: Plus,
    pub turn: Turn,

    // ---- the start screen
    pub start_search: bool,
    pub start_tiles: bool,
    /// What is open on the phone.
    pub start_phone: bool,
    pub aurora: f32,

    /// The shade of an accent of one's own, in degrees.
    pub hue: f32,
    /// How quick everything moves, in hundredths.
    pub pace: f32,
    /// How big the interface is, in hundredths.
    pub size: f32,
}
impl Prefs {
    /// Everything about looks as it was at first; what is not about looks stays.
    pub fn plain_looks(&self) -> Prefs {
        let d = Prefs::default();
        Prefs {
            language: self.language, engine: self.engine, suggestions: self.suggestions, keep_history: self.keep_history, block_ads: self.block_ads, block_popups: self.block_popups,
            refuse_cookies: self.refuse_cookies, clean_links: self.clean_links, save_passwords: self.save_passwords, dark_pages: self.dark_pages, hide_rail: self.hide_rail, share_tabs: self.share_tabs, share_history: self.share_history, share_favorites: self.share_favorites, restore: self.restore, ask_where: self.ask_where, tour: self.tour, ..d
        }
    }
    pub fn narrow(&self) -> bool { self.slim && self.side.upright() }
    /// What lies at the end of the bar as it is now.
    pub fn foot(&self) -> Vec<Tool> {
        if self.narrow() { return self.foot_slim.clone().unwrap_or_else(|| vec![Tool::Settings, Tool::Downloads, Tool::Phone]); }
        self.foot.clone().unwrap_or_else(|| [(true, Tool::Settings), (self.show_downloads, Tool::Downloads), (self.show_history, Tool::History), (self.show_favorites, Tool::Favorites), (self.show_phone, Tool::Phone), (self.show_private, Tool::Private)].into_iter().filter(|x| x.0).map(|x| x.1).collect())
    }
    pub fn set_foot(&mut self, all: Vec<Tool>) { if self.narrow() { self.foot_slim = Some(all); } else { self.foot = Some(all); } }
    /// A file changed by hand can't bring the window out of shape.
    fn sane(mut self) -> Self {
        let c = |v: &mut f32, a: f32, b: f32, d: f32| *v = if v.is_finite() { v.clamp(a, b) } else { d };
        c(&mut self.glass, 0.0, 90.0, 40.0); c(&mut self.page_glass, 0.0, 80.0, 30.0); c(&mut self.blur, 0.0, 60.0, 24.0);
        c(&mut self.width, 200.0, 380.0, 256.0); c(&mut self.address, 320.0, 1200.0, 680.0); c(&mut self.gap, 0.0, 24.0, 10.0); c(&mut self.round, 0.0, 36.0, 24.0); c(&mut self.page_round, 0.0, 32.0, 16.0);
        c(&mut self.fill, 0.0, 100.0, 72.0); c(&mut self.tint, 0.0, 100.0, 0.0); c(&mut self.tab_height, 30.0, 54.0, 40.0); c(&mut self.tab_round, 0.0, 27.0, 14.0);
        c(&mut self.aurora, 0.0, 100.0, 60.0); c(&mut self.hue, 0.0, 360.0, 210.0); c(&mut self.pace, 50.0, 200.0, 100.0); c(&mut self.size, 80.0, 140.0, 100.0);
        self.pin_cols = self.pin_cols.clamp(2, 8);
        self
    }
}
impl Default for Prefs {
    fn default() -> Self {
        Prefs {
            theme: ThemeMode::System, accent: Accent::Frost, bar: BarSize::Normal, reduce_motion: false, hide_on_scroll: true,
            language: Language::System, engine: Engine::Google, suggestions: true, keep_history: true, block_ads: true, block_popups: true,
            refuse_cookies: true, clean_links: true, save_passwords: true, dark_pages: false, hide_rail: true, share_tabs: true, share_history: true, share_favorites: true, restore: true, ask_where: false, greeting: true, tour: 0,
            glass: 40.0, page_glass: 30.0, blur: 24.0,
            side: Side::Left, style: Style::Over, slim: false, width: 256.0, gap: 10.0, round: 24.0, page_round: 16.0, fill: 84.0, tint: 0.0, shadow: true, top_bar: true, address: 680.0, corner: false, brand: true, tiles: 8, pin_cols: 4, foot: None, foot_slim: None, top_tools: vec![], glow: Glow::Address,
            whole_address: false, show_history: true, show_favorites: true, show_downloads: true, show_private: true, show_phone: true,
            tab_height: 40.0, tab_round: 14.0, tab_look: TabLook::Soft, cross_always: false, previews: true, plus: Plus::End, turn: Turn::Fade,
            start_search: true, start_tiles: true, start_phone: true, aurora: 60.0, hue: 210.0, pace: 100.0, size: 100.0,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Link { pub url: String, pub title: String }

/// A page with a place of its own at the top of the panel. It is a tab already, open or not.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Pin { pub id: u32, pub url: String, pub title: String }

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Visit { pub url: String, pub title: String, pub at: u64, pub times: u32 }

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Session { pub tabs: Vec<Link>, pub selected: usize, /// The kept page that was in sight.
    pub pin: Option<u32> }

#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub enum DownloadState { Running, Done, Failed }

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Download { pub id: u64, pub name: String, pub path: String, pub url: String, pub got: u64, pub total: u64, pub state: DownloadState, pub at: u64, #[serde(default)] pub private: bool }

pub fn now() -> u64 { SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs()) }

const MOST_VISITS: usize = 8000;

pub struct Store {
    dir: PathBuf,
    pub prefs: Prefs,
    pub favorites: Vec<Link>,
    pub pins: Vec<Pin>,
    /// Newest last.
    pub history: Vec<Visit>,
    pub session: Session,
    pub downloads: Vec<Download>,
    /// "origin kind" -> allowed?
    pub permits: HashMap<String, bool>,
    dirty: u8,
}

const PREFS: u8 = 1;
const FAVORITES: u8 = 2;
const HISTORY: u8 = 4;
const SESSION: u8 = 8;
const DOWNLOADS: u8 = 16;
const PERMITS: u8 = 32;
const PINS: u8 = 64;

fn read<T: DeserializeOwned + Default>(dir: &Path, name: &str) -> T {
    let path = dir.join(name);
    let Ok(text) = fs::read(&path) else { return T::default() };
    serde_json::from_slice(&text).unwrap_or_else(|_| {
        // keep what can't be read, it may still be rescued by hand
        let _ = fs::rename(&path, dir.join(format!("{name}.broken")));
        T::default()
    })
}
/// Written next to the old file first, so a crash never leaves half of it.
fn write<T: Serialize>(dir: &Path, name: &str, what: &T) {
    let Ok(text) = serde_json::to_vec(what) else { return };
    let tmp = dir.join(format!("{name}.new"));
    if fs::write(&tmp, text).is_ok() { let _ = fs::rename(&tmp, dir.join(name)); }
}

impl Store {
    pub fn open(dir: &Path) -> Self {
        let _ = fs::create_dir_all(dir.join("icons"));
        let mut downloads: Vec<Download> = read(dir, "downloads.json");
        for d in &mut downloads { if d.state == DownloadState::Running { d.state = DownloadState::Failed; } }
        let (prefs, favorites) = (read::<Prefs>(dir, "prefs.json").sane(), read::<Vec<Link>>(dir, "favorites.json"));
        // the tiles were favourites once: what was in sight there stays
        let (pins, dirty) = if dir.join("pins.json").exists() || favorites.is_empty() { (read(dir, "pins.json"), 0) } else {
            let most = if prefs.narrow() { prefs.tiles.min(4) } else { prefs.tiles } as usize;
            (favorites.iter().take(most).enumerate().map(|(i, l)| Pin { id: i as u32 + 1, url: l.url.clone(), title: l.title.clone() }).collect(), PINS)
        };
        Store {
            prefs, favorites, pins, history: read(dir, "history.json"),
            session: read(dir, "session.json"), permits: read(dir, "permits.json"), downloads, dir: dir.into(), dirty,
        }
    }
    pub fn dir(&self) -> &Path { &self.dir }
    pub fn touch_prefs(&mut self) { self.dirty |= PREFS; }
    pub fn touch_downloads(&mut self) { self.dirty |= DOWNLOADS; }
    pub fn dirty(&self) -> bool { self.dirty != 0 }

    pub fn save(&mut self) {
        let d = std::mem::take(&mut self.dirty);
        if d & PREFS != 0 { write(&self.dir, "prefs.json", &self.prefs); }
        if d & FAVORITES != 0 { write(&self.dir, "favorites.json", &self.favorites); }
        if d & PINS != 0 { write(&self.dir, "pins.json", &self.pins); }
        if d & HISTORY != 0 { write(&self.dir, "history.json", &self.history); }
        if d & SESSION != 0 { write(&self.dir, "session.json", &self.session); }
        if d & PERMITS != 0 { write(&self.dir, "permits.json", &self.permits); }
        if d & DOWNLOADS != 0 { write(&self.dir, "downloads.json", &self.downloads.iter().filter(|d| !d.private).collect::<Vec<_>>()); }
    }

    pub fn save_as<T: Serialize>(&self, name: &str, what: &T) { write(&self.dir, name, what); }
    pub fn load<T: DeserializeOwned + Default>(&self, name: &str) -> T { read(&self.dir, name) }
    pub fn history_changed(&mut self) { if self.history.len() > MOST_VISITS { self.history.drain(..self.history.len() - MOST_VISITS); } self.dirty |= HISTORY; }
    pub fn set_favorites(&mut self, all: Vec<Link>) { self.favorites = all; self.dirty |= FAVORITES; }

    pub fn pin(&self, id: u32) -> Option<&Pin> { self.pins.iter().find(|p| p.id == id) }
    /// Gives a page a place of its own, and says which.
    pub fn keep(&mut self, url: &str, title: &str, at: usize) -> u32 {
        let id = self.pins.iter().map(|p| p.id).max().unwrap_or(0) + 1;
        self.pins.insert(at.min(self.pins.len()), Pin { id, url: url.into(), title: title.into() });
        self.dirty |= PINS;
        id
    }
    pub fn touch_pins(&mut self) { self.dirty |= PINS; }

    pub fn set_session(&mut self, s: Session) { self.session = s; self.dirty |= SESSION; }
    pub fn permit(&mut self, origin: &str, kind: &str) -> Option<bool> { self.permits.get(&format!("{origin} {kind}")).copied() }
    pub fn set_permit(&mut self, origin: &str, kind: &str, yes: bool) { self.permits.insert(format!("{origin} {kind}"), yes); self.dirty |= PERMITS; }
    pub fn forget_permits(&mut self) { self.permits.clear(); self.dirty |= PERMITS; }

    pub fn is_favorite(&self, url: &str) -> bool { self.favorites.iter().any(|f| f.url == url) }
    pub fn toggle_favorite(&mut self, url: &str, title: &str) -> bool {
        self.dirty |= FAVORITES;
        if let Some(i) = self.favorites.iter().position(|f| f.url == url) { self.favorites.remove(i); return false; }
        self.favorites.push(Link { url: url.into(), title: title.into() });
        true
    }

    pub fn visit(&mut self, url: &str, title: &str) {
        if !self.prefs.keep_history || !url.starts_with("http") { return; }
        let mut v = match self.history.iter().rposition(|v| v.url == url) { Some(i) => self.history.remove(i), None => Visit { url: url.into(), title: String::new(), at: 0, times: 0 } };
        v.at = now();
        v.times += 1;
        if !title.is_empty() { v.title = title.into(); }
        self.history.push(v);
        if self.history.len() > MOST_VISITS { self.history.drain(..self.history.len() - MOST_VISITS); }
        self.dirty |= HISTORY;
    }
    pub fn retitle(&mut self, url: &str, title: &str) {
        if let Some(v) = self.history.iter_mut().rev().take(20).find(|v| v.url == url) && v.title != title { v.title = title.into(); self.dirty |= HISTORY; }
    }
    pub fn forget(&mut self, url: &str) { self.history.retain(|v| v.url != url); self.dirty |= HISTORY; }
    pub fn forget_history(&mut self) { self.history.clear(); self.dirty |= HISTORY; let _ = fs::remove_dir_all(self.dir.join("icons")); let _ = fs::create_dir_all(self.dir.join("icons")); }

    /// Pages that answer to the words, best first: often and lately visited ones win.
    pub fn look_up(&self, words: &str, most: usize) -> Vec<&Visit> {
        let words: Vec<String> = words.to_lowercase().split_whitespace().map(Into::into).collect();
        if words.is_empty() { return vec![]; }
        let t = now();
        let mut found: Vec<(f32, &Visit)> = self.history.iter().filter_map(|v| {
            let (u, title) = (v.url.to_lowercase(), v.title.to_lowercase());
            if !words.iter().all(|w| u.contains(w.as_str()) || title.contains(w.as_str())) { return None; }
            let h = crate::urls::host(&v.url);
            let starts = if h.starts_with(words[0].as_str()) { 6.0 } else if title.starts_with(words[0].as_str()) { 2.0 } else { 0.0 };
            let days = t.saturating_sub(v.at) as f32 / 86400.0;
            Some((starts + (v.times as f32).ln_1p() * 1.5 - (1.0 + days).ln() * 0.6 - v.url.len() as f32 * 0.01, v))
        }).collect();
        found.sort_by(|a, b| b.0.total_cmp(&a.0));
        found.into_iter().take(most).map(|f| f.1).collect()
    }

    /// The sites opened most often, one page each, without the favourites.
    pub fn frequent(&self, most: usize) -> Vec<Link> {
        let mut by: HashMap<String, (u32, &Visit)> = HashMap::new();
        for v in &self.history {
            if crate::urls::search_query(&v.url).is_some() { continue; }
            let e = by.entry(crate::urls::host(&v.url)).or_insert((0, v));
            e.0 += v.times;
            if (v.times, std::cmp::Reverse(v.url.len())) > (e.1.times, std::cmp::Reverse(e.1.url.len())) { e.1 = v; }
        }
        let favs: Vec<String> = self.favorites.iter().map(|f| crate::urls::host(&f.url)).collect();
        let mut all: Vec<_> = by.into_iter().filter(|(h, (n, _))| *n >= 3 && !favs.contains(h)).collect();
        all.sort_by(|a, b| b.1.0.cmp(&a.1.0).then(a.0.cmp(&b.0)));
        all.into_iter().take(most).map(|(h, (_, v))| Link { url: v.url.clone(), title: if v.title.is_empty() { h } else { v.title.clone() } }).collect()
    }

    fn icon_path(&self, host: &str) -> PathBuf {
        let safe: String = host.chars().map(|c| if c.is_ascii_alphanumeric() || c == '.' || c == '-' { c } else { '_' }).take(120).collect();
        self.dir.join("icons").join(safe + ".rgba")
    }
    pub fn save_icon(&self, host: &str, w: usize, rgba: &[u8]) {
        let mut v = (w as u32).to_le_bytes().to_vec();
        v.extend_from_slice(rgba);
        let _ = fs::write(self.icon_path(host), v);
    }
    pub fn load_icon(&self, host: &str) -> Option<([usize; 2], Vec<u8>)> {
        let v = fs::read(self.icon_path(host)).ok()?;
        let w = u32::from_le_bytes(v.get(..4)?.try_into().ok()?) as usize;
        let px = v[4..].to_vec();
        (w > 0 && w <= 512 && !px.is_empty() && px.len().is_multiple_of(w * 4)).then(|| ([w, px.len() / 4 / w], px))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn store(name: &str) -> Store {
        let d = std::env::temp_dir().join(format!("frost-test-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        Store::open(&d)
    }
    #[test]
    fn remembers_after_a_restart() {
        let mut s = store("restart");
        s.visit("https://onet.pl/", "Onet");
        s.toggle_favorite("https://onet.pl/", "Onet");
        s.prefs.block_ads = false;
        s.touch_prefs();
        s.save();
        let t = Store::open(s.dir());
        assert_eq!(t.history.len(), 1);
        assert!(t.is_favorite("https://onet.pl/") && !t.prefs.block_ads);
        fs::write(s.dir().join("prefs.json"), "{ nonsense").unwrap();
        assert!(Store::open(s.dir()).prefs.block_ads);
        assert!(s.dir().join("prefs.json.broken").exists());
        let _ = fs::remove_dir_all(s.dir());
    }
    #[test]
    fn tiles_become_pages_with_a_place() {
        let mut s = store("pins");
        for i in 0..6 { s.toggle_favorite(&format!("https://{i}.example/"), "x"); }
        s.prefs.slim = true;
        s.touch_prefs();
        s.save();
        let mut t = Store::open(s.dir());
        assert_eq!(t.pins.iter().map(|p| p.url.as_str()).collect::<Vec<_>>(), ["https://0.example/", "https://1.example/", "https://2.example/", "https://3.example/"]);
        t.pins.clear();
        t.touch_pins();
        t.save();
        // once they are gone they don't come back
        assert!(Store::open(s.dir()).pins.is_empty());
        let _ = fs::remove_dir_all(s.dir());
    }
    #[test]
    fn the_foot_goes_on_from_the_old_switches() {
        let p: Prefs = serde_json::from_str(r#"{"show_history":false,"show_private":false,"show_cards":true}"#).unwrap();
        assert_eq!(p.foot(), [Tool::Settings, Tool::Downloads, Tool::Favorites, Tool::Phone]);
        let mut p = p;
        p.slim = true;
        p.set_foot(vec![Tool::Phone]);
        assert_eq!(p.foot(), [Tool::Phone]);
        p.slim = false;
        assert_eq!(p.foot().len(), 4);
    }
    #[test]
    fn finds_what_is_visited_often() {
        let mut s = store("find");
        for _ in 0..5 { s.visit("https://onet.pl/", "Onet – Jesteś na bieżąco"); }
        s.visit("https://pl.wikipedia.org/wiki/Onet", "Onet – Wikipedia");
        assert_eq!(s.look_up("onet", 5)[0].url, "https://onet.pl/");
        assert_eq!(s.look_up("onet wiki", 5).len(), 1);
        assert_eq!(s.frequent(5).len(), 1);
        let _ = fs::remove_dir_all(s.dir());
    }
}
