//! History, downloads, favourites and settings: a card in the middle on a computer, a sheet on a phone.
use crate::{app::{Cmd, Form, Frost, local_secs}, draw::{self, icon}, i18n::{count, tr}, math::{Spring, ramp}, menu::switch, overview::Scroll, store::{DownloadState, Glow, Language, Plus, Prefs, Side, Style, TabLook, Turn, now}, theme::{Accent, BarSize, Palette, ThemeMode, a, mix}, urls::{self, Engine}};
use egui::{Align2, Color32, Id, Painter, Rect, Sense, Stroke, Ui, Vec2, pos2, vec2};

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Which { History, Downloads, Favorites, Phone, Keys, Settings }

pub(crate) struct Panels { s: Spring, open: bool, which: Which, scroll: Scroll, search: String, fresh: bool, sure: Option<(&'static str, f64)>, page: usize, late: bool, /// The button that is being dragged about, and where it was taken.
    pub carry: Option<(crate::store::Tool, Vec2)>, pub tools: Vec<(crate::store::Tool, Rect)> }
/// The page of the settings with all shortcuts.
pub(crate) const KEYS: usize = 8;
/// Where the buttons of the bar are moved about.
pub(crate) const ICONS: usize = 1;
/// The one for moving in from another browser.
pub(crate) const MOVE: usize = 10;
/// How wide the side with the names of the pages is.
const SIDE: f32 = 224.0;

impl Panels {
    pub fn new() -> Self { Panels { s: Spring::new(0.0, 0.84, 300.0), open: false, which: Which::History, scroll: Scroll::new(), search: String::new(), fresh: false, sure: None, page: 0, late: false, carry: None, tools: vec![] } }
    pub fn open(&mut self, w: Which) { self.open = true; self.which = w; self.scroll = Scroll::new(); self.search.clear(); self.fresh = true; self.sure = None; self.s.go(1.0); }
    pub fn open_at(&mut self, w: Which, page: usize) { self.open(w); self.page = page; }
    pub fn shut(&mut self) { self.open = false; self.carry = None; self.s.go(0.0); }
    pub fn is_open(&self) -> bool { self.open }
    pub fn which(&self) -> Which { self.which }
    /// Another one in the same place.
    pub fn swap(&mut self, w: Which) { let s = self.s; self.open(w); self.s = s; self.s.go(1.0); }
}

/// Rows that belong together lie on one card; its height is known only at the end.
struct Card { slot: egui::layers::ShapeIdx, top: f32, n: usize }

/// Lays rows out one under another inside a scrolled area.
pub(crate) struct List<'a> {
    pub ui: &'a mut Ui, pub p: Painter, pub view: Rect, pub y: f32, pub alpha: f32, live: bool, i: usize, /// Tells rows with the same name on different pages apart.
    tag: usize,
    pal: Palette, card: Option<Card>,
    /// What is searched for: only rows that have it are shown.
    find: Option<String>,
    /// The name over the next card.
    head: Option<String>,
}
impl<'a> List<'a> {
    fn new(ui: &'a mut Ui, p: Painter, view: Rect, from: f32, alpha: f32, live: bool, pal: Palette) -> Self { List { ui, p, view, y: view.top() - from, alpha, live, i: 0, tag: 0, pal, card: None, find: None, head: None } }
    pub fn row(&mut self, h: f32) -> Option<Rect> {
        let r = Rect::from_min_size(pos2(self.view.left(), self.y), vec2(self.view.width(), h));
        self.y += h;
        self.i += 1;
        r.intersects(self.view).then_some(r)
    }
    /// A row on a card.
    pub fn item(&mut self, h: f32) -> Option<Rect> {
        if self.card.is_none() {
            match self.head.take() {
                Some(name) => { let c = a(self.pal.secondary, self.alpha); if let Some(r) = self.row(34.0) { draw::label(&self.p, pos2(r.left() + 16.0, r.bottom() - 13.0), Align2::LEFT_CENTER, &name, draw::semi(12.5), c, r.width() - 32.0); } }
                None => self.y += 4.0,
            }
            self.card = Some(Card { slot: self.p.add(egui::Shape::Noop), top: self.y, n: 0 });
        }
        let (view, al, line) = (self.view, self.alpha, self.pal.outline);
        if let Some(c) = &mut self.card { if c.n > 0 && self.y > view.top() - 1.0 { self.p.rect_filled(Rect::from_min_size(pos2(view.left() + 16.0, self.y - 0.5), vec2(view.width() - 32.0, 1.0)), 0.0, a(line, 0.8 * al)); } c.n += 1; }
        self.row(h)
    }
    /// The card is complete.
    pub fn close(&mut self) {
        let Some(c) = self.card.take() else { return };
        let r = Rect::from_min_max(pos2(self.view.left(), c.top), pos2(self.view.right(), self.y));
        self.p.set(c.slot, egui::epaint::RectShape::new(r, draw::radius(16.0), a(self.pal.card, self.alpha), Stroke::new(1.0, a(self.pal.outline, 0.8 * self.alpha)), egui::StrokeKind::Inside));
        self.y += 10.0;
    }
    /// Whether these words are not what is looked for.
    fn skip(&self, words: &[&str]) -> bool { self.find.as_ref().is_some_and(|f| !f.split_whitespace().all(|w| words.iter().any(|x| x.to_lowercase().contains(w)))) }
    pub fn searching(&self) -> bool { self.find.is_some() }
    pub fn live(&self) -> bool { self.live }
    pub fn field(&mut self, r: Rect, e: egui::TextEdit) -> egui::Response {
        let mut ui = self.ui.new_child(egui::UiBuilder::new().max_rect(r));
        ui.set_clip_rect(self.view);
        ui.set_opacity(self.alpha * self.ui.opacity());
        ui.put(r, e)
    }
    pub fn click(&self, r: Rect, id: impl std::hash::Hash + std::fmt::Debug) -> egui::Response { self.ui.interact(if self.live { r.intersect(self.view) } else { Rect::NOTHING }, self.ui.scope_id().with(("panel", self.tag, id)), Sense::click()) }
}

enum Do { Open(String), Forget(String), ClearHistory, File(String), Show(String), Cancel(u64), Drop(u64), Unlike(String), ClearDownloads }

impl Frost {
    pub(crate) fn panel(&mut self, ui: &mut Ui) {
        let mut s = self.panels.s;
        let k = self.appear(ui, &mut s);
        self.panels.s = s;
        if s.x < 0.004 && !self.panels.open { return; }
        let o = k.clamp(0.0, 1.0);
        let p = self.p;
        let painter = ui.painter().clone();
        let phone = self.form == Form::Phone;
        // what is being changed about the looks has to be seen
        let looks = !phone && self.panels.which == Which::Settings && self.panels.page < 4;
        let dim = ui.ctx().animate_value_with_time(ui.scope_id().with("panel dim"), if looks { 0.35 } else { 1.0 }, 0.2);
        painter.rect_filled(self.screen, 0.0, a(Color32::BLACK, if p.dark { 0.38 } else { 0.18 } * o * dim));
        if self.panels.open {
            self.hits.push(self.screen);
            self.keyboard = true;
            if ui.interact(self.screen, ui.scope_id().with("panel scrim"), Sense::click()).clicked() { self.panels.shut(); }
        }
        let size = if phone { vec2(self.screen.width(), self.screen.height() - self.insets.0 - 24.0) } else { vec2((self.screen.width() - 48.0).min(if self.panels.which == Which::Settings { 900.0 } else { 700.0 }), (self.screen.height() - 90.0).min(if self.panels.which == Which::Settings { 720.0 } else { 660.0 })) };
        let at = if phone { pos2(self.screen.center().x, self.screen.bottom() - size.y / 2.0 + size.y * (1.0 - k)) } else {
            // beside the bar, so that what is being changed there can be seen
            let half = size.x / 2.0 + 8.0;
            let x = self.middle().clamp(self.screen.left() + half, (self.screen.right() - half).max(self.screen.left() + half));
            pos2(x.round(), self.screen.center().y.round())
        };
        let size = vec2(size.x.round(), (size.y / 2.0).round() * 2.0);
        let r = Rect::from_center_size(at, size);
        let al = ramp(o, 0.0, 0.5);
        ui.interact(r, ui.scope_id().with("panel body"), Sense::click());
        // a wide soft shadow and a tight one: the panel lies above everything
        draw::shadow(&painter, r, 22.0, 80.0, if p.dark { 0.50 } else { 0.20 } * al);
        draw::shadow(&painter, r, 22.0, 14.0, if p.dark { 0.24 } else { 0.06 } * al);
        draw::panel(&painter, r, 22.0, a(p.sheet, al), a(p.outline, al));

        let which = self.panels.which;
        if which == Which::Settings { self.settings(ui, r, al); }
        let head = Rect::from_min_size(r.min, vec2(r.width(), 68.0));
        // history, downloads and favourites live side by side
        let sides = [(Which::History, tr("Historia", "History")), (Which::Favorites, tr("Ulubione", "Favourites")), (Which::Downloads, tr("Pobrane", "Downloads")), (Which::Phone, tr("Telefon", "Phone")), (Which::Keys, tr("Hasła", "Passwords"))];
        let sides = &sides[..if phone { 3 } else { 5 }];
        if which == Which::Settings { if phone { draw::label(&painter, pos2(head.left() + 24.0, head.center().y + 2.0), Align2::LEFT_CENTER, tr("Ustawienia", "Settings"), draw::bold(20.0), a(p.content, al), 300.0); } }
        else {
            let mut x = head.left() + 18.0;
            for &(w, name) in sides {
                let on = w == which;
                let id = ui.scope_id().with(("side", name));
                let q = draw::line(&painter, name, draw::semi(14.5), Color32::PLACEHOLDER, 220.0);
                let b = Rect::from_min_size(pos2(x, head.center().y - 15.0), vec2(q.size().x + 24.0, 34.0));
                let resp = ui.interact(b, id, Sense::click());
                let lit = ui.ctx().animate_bool_with_time(id.with("on"), on, 0.12);
                let hot = ui.ctx().animate_bool_with_time(id, resp.hovered() && !on, 0.10);
                if hot > 0.0 { painter.rect_filled(b, draw::radius(11.0), a(p.hover, hot * al)); }
                if lit > 0.0 { painter.rect_filled(b, draw::radius(11.0), a(p.chip, 1.25 * lit * al)); }
                painter.galley_with_override_text_color(Align2::CENTER_CENTER.anchor_size(b.center(), q.size()).min, q, a(mix(p.secondary, p.content, lit.max(hot * 0.7)), al));
                if resp.clicked() && !on { self.panels.swap(w); }
                x = b.right() + 4.0;
            }
        }
        let cross = Rect::from_center_size(pos2(head.right() - 34.0, head.center().y + 2.0), Vec2::splat(32.0));
        let q = ui.interact(cross, ui.scope_id().with("panel x"), Sense::click());
        let hot = ui.ctx().animate_bool_with_time(q.id, q.hovered(), 0.10);
        crate::bar::button(&painter, cross, icon::X, 15.0, a(mix(p.secondary, p.content, hot), al), a(p.chip, (0.7 + 0.7 * hot) * al));
        if q.clicked() { self.panels.shut(); }
        if which == Which::Settings { self.panels.fresh = false; return; }

        let mut view = Rect::from_min_max(pos2(r.left() + 16.0, head.bottom()), pos2(r.right() - 16.0, r.bottom() - 1.0 - if phone { self.insets.1 } else { 0.0 }));
        if matches!(which, Which::History | Which::Favorites) || which == Which::Keys && !(self.safe.logins.is_empty() && self.safe.mails.is_empty() && self.safe.people.is_empty()) {
            let f = Rect::from_min_size(view.min + vec2(4.0, 0.0), vec2(view.width() - 8.0, 38.0));
            self.finder(ui, &painter, f, tr("Szukaj", "Search"), al);
            view.min.y = f.bottom() + 8.0;
        }
        self.panels.fresh = false;

        let clip = painter.with_clip_rect(view);
        let mut l = List::new(ui, clip, view, self.panels.scroll.at, al, self.panels.open, p);
        let top = l.y;
        let todo = match which { Which::History => self.history_list(&mut l), Which::Downloads => self.download_list(&mut l), Which::Phone => self.phone_list(&mut l).map(Do::Open), Which::Keys => { let words = self.panels.search.clone(); self.key_list(&mut l, &words).map(Do::Open) } _ => self.favorite_list(&mut l) };
        let most = l.y - top + 16.0 - view.height();
        let mut sc = std::mem::replace(&mut self.panels.scroll, Scroll::new());
        sc.run(ui, view, "panel list", most, self.dt, &mut self.moving, false);
        self.panels.scroll = sc;
        match todo {
            None => {}
            Some(Do::Open(u)) => { let private = self.private(); self.panels.shut(); self.over.shut(); self.open(&u, private, ui.input(|i| i.modifiers.command)); }
            Some(Do::Forget(u)) => self.store.forget(&u),
            Some(Do::Unlike(u)) => { self.store.toggle_favorite(&u, ""); }
            Some(Do::ClearHistory) => { self.store.forget_history(); self.icons.clear(); }
            Some(Do::File(path)) => self.cmds.push(Cmd::OpenFile { path }),
            Some(Do::Show(path)) => self.cmds.push(Cmd::ShowFile { path }),
            Some(Do::Cancel(id)) => self.cmds.push(Cmd::CancelDownload { id }),
            Some(Do::Drop(id)) => { self.store.downloads.retain(|d| d.id != id); self.store.touch_downloads(); }
            Some(Do::ClearDownloads) => { self.store.downloads.retain(|d| d.state == DownloadState::Running); self.store.touch_downloads(); }
        }
    }

    /// The field that narrows a list down.
    fn finder(&mut self, ui: &mut Ui, painter: &Painter, f: Rect, hint: &str, al: f32) {
        let p = self.p;
        let id = Id::unique("panel search");
        let lit = ui.ctx().animate_bool_with_time(id.with("lit"), ui.memory(|m| m.has_focus(id)), 0.12);
        painter.rect_filled(f, draw::radius(11.0), a(p.chip, 0.9 * al));
        painter.rect_stroke(f, draw::radius(11.0), Stroke::new(1.0, a(mix(p.outline, a(p.accent, 0.55), lit), al)), egui::StrokeKind::Inside);
        draw::glyph(painter, pos2(f.left() + 18.0, f.center().y), icon::MAGNIFYING_GLASS, 15.5, a(p.secondary, al));
        let mut t = std::mem::take(&mut self.panels.search);
        let was = t.len();
        let place = Rect::from_min_max(f.min + vec2(34.0, 0.0), f.max - vec2(if t.is_empty() { 10.0 } else { 32.0 }, 0.0));
        let hint = egui::RichText::new(hint).color(a(p.secondary, 0.9));
        let resp = ui.put(place, egui::TextEdit::singleline(&mut t).id(id).frame(egui::Frame::NONE).font(draw::text(14.0)).hint_text(hint).desired_width(f32::INFINITY).align(Align2::LEFT_CENTER));
        if t.len() != was { self.panels.scroll = Scroll::new(); }
        if !t.is_empty() {
            let b = Rect::from_center_size(pos2(f.right() - 18.0, f.center().y), Vec2::splat(24.0));
            let q = ui.interact(b, id.with("clear"), Sense::click());
            draw::glyph(painter, b.center(), icon::X, 12.5, a(if q.hovered() { p.content } else { p.secondary }, al));
            if q.clicked() { t.clear(); resp.request_focus(); }
        }
        self.panels.search = t;
        if self.panels.fresh && self.panels.open && self.form != Form::Phone && self.panels.which != Which::Settings { resp.request_focus(); }
    }

    pub(crate) fn nothing(&self, l: &List, g: &str, title: &str) {
        let c = l.view.center() - vec2(0.0, 30.0);
        draw::glyph(&l.p, c, g, 46.0, a(self.p.secondary, 0.6 * l.alpha));
        draw::label(&l.p, c + vec2(0.0, 48.0), Align2::CENTER_CENTER, title, draw::semi(16.0), a(self.p.secondary, l.alpha), l.view.width());
    }

    /// A button that wants to be pressed twice.
    pub(crate) fn twice(&mut self, l: &mut List, name: &'static str, what: &str) -> bool {
        let p = self.p;
        let armed = self.panels.sure.is_some_and(|(n, t)| n == name && self.time - t < 4.0);
        let text = if armed { tr("Na pewno? Kliknij jeszcze raz", "Sure? Press once more") } else { what };
        let q = if self.panels.which == Which::Settings {
            if l.skip(&[what]) { return false; }
            let Some(r) = l.item(48.0) else { return false };
            let q = l.click(r, name);
            if armed || q.hovered() { l.p.rect_filled(r.shrink(5.0), draw::radius(11.0), a(p.danger, if armed { 0.18 } else { 0.09 } * l.alpha)); }
            draw::label(&l.p, pos2(r.left() + 16.0, r.center().y), Align2::LEFT_CENTER, text, draw::text(14.0), a(p.danger, l.alpha), r.width() - 32.0);
            q
        } else {
            let Some(r) = l.row(42.0) else { return false };
            let g = draw::line(&l.p, text, draw::text(13.0), a(if armed { Color32::WHITE } else { p.secondary }, l.alpha), 320.0);
            let b = Rect::from_min_size(pos2(r.right() - g.size().x - 28.0, r.top() + 5.0), vec2(g.size().x + 24.0, 30.0));
            let q = l.click(b, name);
            if armed || q.hovered() { l.p.rect_filled(b, draw::radius(10.0), a(if armed { p.danger } else { p.chip }, l.alpha)); }
            draw::put(&l.p, g, b.center(), Align2::CENTER_CENTER);
            q
        };
        if q.clicked() { if armed { self.panels.sure = None; return true; } self.panels.sure = Some((name, self.time)); }
        false
    }

    #[allow(clippy::too_many_arguments)]
    fn link_row(&mut self, l: &mut List, url: &str, title: &str, end: &str, cross: Do) -> Option<Do> {
        let r = l.row(54.0)?;
        let p = self.p;
        let i = l.i;
        let q = l.click(r, ("link", i));
        if q.hovered() { l.p.rect_filled(r.shrink2(vec2(0.0, 1.0)), draw::radius(16.0), a(p.hover, l.alpha)); }
        let host = urls::host(url);
        let tex = self.icon(&l.ui.ctx().clone(), &host);
        draw::favicon(&l.p, Rect::from_center_size(pos2(r.left() + 28.0, r.center().y), Vec2::splat(26.0)), tex.as_ref(), &host, l.alpha);
        let title = if title.is_empty() { host.as_str() } else { title };
        draw::label(&l.p, pos2(r.left() + 54.0, r.center().y - 9.0), Align2::LEFT_CENTER, title, draw::semi(14.5), a(p.content, l.alpha), r.width() - 160.0);
        draw::label(&l.p, pos2(r.left() + 54.0, r.center().y + 10.0), Align2::LEFT_CENTER, &host, draw::text(12.5), a(p.secondary, l.alpha), r.width() - 160.0);
        let x = Rect::from_center_size(pos2(r.right() - 26.0, r.center().y), Vec2::splat(32.0));
        let xq = l.click(x, ("cross", i));
        if q.hovered() || xq.hovered() || self.form == Form::Phone { crate::bar::button(&l.p, x, icon::X, 14.0, a(p.secondary, l.alpha), if xq.hovered() { a(p.chip, l.alpha) } else { Color32::TRANSPARENT }); }
        else { draw::label(&l.p, pos2(r.right() - 16.0, r.center().y), Align2::RIGHT_CENTER, end, draw::text(12.5), a(p.secondary, l.alpha), 90.0); }
        if xq.clicked() { return Some(cross); }
        q.clicked().then(|| Do::Open(url.into()))
    }
    pub(crate) fn section(&self, l: &mut List, name: &str) {
        let mut c = name.chars();
        let name = &c.next().map(|f| f.to_string() + &c.as_str().to_lowercase()).unwrap_or_default();
        l.close();
        if l.searching() { return; }
        if self.panels.which == Which::Settings { l.head = Some(name.into()); return; }
        if let Some(r) = l.row(38.0) { draw::label(&l.p, pos2(r.left() + 16.0, r.bottom() - 14.0), Align2::LEFT_CENTER, name, draw::semi(12.5), a(self.p.secondary, l.alpha), r.width()); }
    }

    fn history_list(&mut self, l: &mut List) -> Option<Do> {
        let words = self.panels.search.to_lowercase();
        let all: Vec<_> = self.store.history.iter().rev().filter(|v| words.split_whitespace().all(|w| v.title.to_lowercase().contains(w) || v.url.to_lowercase().contains(w))).take(1500).cloned().collect();
        if all.is_empty() { self.nothing(l, icon::CLOCK_COUNTER_CLOCKWISE, if words.is_empty() { tr("Historia jest pusta", "No history yet") } else { tr("Nic nie pasuje", "Nothing matches") }); return None; }
        let mut out = None;
        if words.is_empty() && self.twice(l, "history", tr("Wyczyść historię", "Clear history")) { out = Some(Do::ClearHistory); }
        let today = local_secs(now()).div_euclid(86400);
        let mut last = i64::MIN;
        for v in all {
            let t = local_secs(v.at);
            let day = t.div_euclid(86400);
            if day != last { last = day; self.section(l, &day_name(day, today)); }
            let clock = format!("{}:{:02}", t.rem_euclid(86400) / 3600, t.rem_euclid(3600) / 60);
            if let Some(d) = self.link_row(l, &v.url, &v.title, &clock, Do::Forget(v.url.clone())) { out = Some(d); }
        }
        out
    }
    fn favorite_list(&mut self, l: &mut List) -> Option<Do> {
        let words = self.panels.search.to_lowercase();
        let all: Vec<_> = self.store.favorites.iter().filter(|v| words.split_whitespace().all(|w| v.title.to_lowercase().contains(w) || v.url.to_lowercase().contains(w))).cloned().collect();
        if all.is_empty() { self.nothing(l, icon::HEART, tr("Polub stronę, a znajdziesz ją tutaj", "Pages you like will wait for you here")); return None; }
        let mut out = None;
        for v in all { if let Some(d) = self.link_row(l, &v.url, &v.title, "", Do::Unlike(v.url.clone())) { out = Some(d); } }
        out
    }
    fn download_list(&mut self, l: &mut List) -> Option<Do> {
        let all: Vec<_> = self.store.downloads.iter().rev().cloned().collect();
        if all.is_empty() { self.nothing(l, icon::DOWNLOAD_SIMPLE, tr("Nic tu jeszcze nie ma", "Nothing here yet")); return None; }
        let p = self.p;
        let mut out = None;
        if self.twice(l, "downloads", tr("Wyczyść listę", "Clear the list")) { out = Some(Do::ClearDownloads); }
        for d in all {
            let Some(r) = l.row(62.0) else { continue };
            let q = l.click(r, ("file", d.id));
            if q.hovered() { l.p.rect_filled(r.shrink2(vec2(0.0, 1.0)), draw::radius(16.0), a(p.hover, l.alpha)); }
            let c = pos2(r.left() + 30.0, r.center().y);
            l.p.circle_filled(c, 19.0, a(p.accent, 0.14 * l.alpha));
            draw::glyph(&l.p, c, kind_icon(&d.name), 19.0, a(p.ink, l.alpha));
            draw::label(&l.p, pos2(r.left() + 62.0, c.y - 10.0), Align2::LEFT_CENTER, &d.name, draw::semi(14.5), a(p.content, l.alpha), r.width() - 160.0);
            let sub = match d.state {
                DownloadState::Running if d.total > 0 => format!("{} / {}", bytes(d.got), bytes(d.total)),
                DownloadState::Running => bytes(d.got),
                DownloadState::Done => format!("{} · {}", bytes(d.got.max(d.total)), urls::host(&d.url)),
                DownloadState::Failed => tr("Nie udało się pobrać", "Failed").into(),
            };
            draw::label(&l.p, pos2(r.left() + 62.0, c.y + 10.0), Align2::LEFT_CENTER, &sub, draw::text(12.5), a(if d.state == DownloadState::Failed { p.danger } else { p.secondary }, l.alpha), r.width() - 160.0);
            if d.state == DownloadState::Running && d.total > 0 {
                let t = Rect::from_min_size(pos2(r.left() + 62.0, r.bottom() - 6.0), vec2(r.width() - 130.0, 3.0));
                l.p.rect_filled(t, draw::radius(1.5), a(p.chip, l.alpha));
                l.p.rect_filled(Rect::from_min_size(t.min, vec2(t.width() * d.got as f32 / d.total as f32, 3.0)), draw::radius(1.5), a(p.accent2, l.alpha));
            }
            let b = |k: f32| Rect::from_center_size(pos2(r.right() - 26.0 - 36.0 * k, c.y), Vec2::splat(32.0));
            let mut small = |k: f32, g: &str, what: Do| { let q = l.click(b(k), ("file", d.id, k as i32)); crate::bar::button(&l.p, b(k), g, 16.0, a(p.secondary, l.alpha), if q.hovered() { a(p.chip, l.alpha) } else { Color32::TRANSPARENT }); if q.clicked() { out = Some(what); } };
            if d.state == DownloadState::Running { small(0.0, icon::X, Do::Cancel(d.id)); } else {
                small(0.0, icon::X, Do::Drop(d.id));
                if d.state == DownloadState::Done { small(1.0, icon::FOLDER_OPEN, Do::Show(d.path.clone())); }
            }
            if q.clicked() && d.state == DownloadState::Done && out.is_none() { out = Some(Do::File(d.path.clone())); }
        }
        out
    }

    // ---------------------------------------------------------------- settings

    fn settings(&mut self, ui: &mut Ui, r: Rect, al: f32) {
        let p = self.p;
        let painter = ui.painter().clone();
        let phone = self.form == Form::Phone;
        let mut pages = vec![
            (Page::Bar, icon::SIDEBAR_SIMPLE, tr("Pasek i układ", "Bar and layout")), (Page::Icons, icon::DOTS_SIX, tr("Ikonki na pasku", "Icons on the bar")), (Page::Tabs, icon::CARDS_THREE, tr("Karty", "Tabs")), (Page::Look, icon::PAINT_BRUSH, tr("Wygląd", "Look")), (Page::Start, icon::HOUSE, tr("Ekran startowy", "Start screen")),
            (Page::Search, icon::MAGNIFYING_GLASS, tr("Szukanie", "Search")), (Page::Privacy, icon::SHIELD_CHECK, tr("Prywatność", "Privacy")), (Page::Web, icon::BROWSER, tr("Strony", "Pages")), (Page::Keys, icon::KEYBOARD, tr("Skróty", "Shortcuts")), (Page::Phone, icon::DEVICE_MOBILE, tr("Telefon", "Phone")), (Page::Move, icon::DOWNLOAD, tr("Przenoszenie", "Moving in")), (Page::About, icon::INFO, tr("O Froście", "About Frost")),
        ];
        if phone { pages.retain(|p| !matches!(p.0, Page::Bar | Page::Icons | Page::Tabs | Page::Start | Page::Keys | Page::Phone | Page::Move)); }
        let cur = self.panels.page.min(pages.len() - 1);
        let typed = self.panels.search.trim().to_lowercase();
        let finding = !typed.is_empty();
        let mut go = None;
        let list = if phone {
            let bar = Rect::from_min_size(r.min + vec2(16.0, 68.0), vec2(r.width() - 32.0, 44.0));
            let w = bar.width() / pages.len() as f32;
            for (i, (_, g, _)) in pages.iter().enumerate() {
                let b = Rect::from_min_size(bar.min + vec2(w * i as f32, 0.0), vec2(w, 44.0));
                if i == cur { painter.rect_filled(b, draw::radius(14.0), a(p.chip, 1.3 * al)); }
                draw::glyph(&painter, b.center(), g, 21.0, a(if i == cur { p.ink } else { p.secondary }, al));
                if ui.interact(b, ui.scope_id().with(("page", i)), Sense::click()).clicked() && i != cur { go = Some(i); }
            }
            Rect::from_min_max(pos2(r.left() + 16.0, bar.bottom() + 8.0), pos2(r.right() - 16.0, r.bottom() - 1.0 - self.insets.1))
        } else {
            // the names of the pages stand on a side of their own
            let side = Rect::from_min_max(r.min + vec2(1.0, 1.0), pos2(r.left() + SIDE, r.bottom() - 1.0));
            painter.rect_filled(side, egui::CornerRadius { nw: 21, sw: 21, ne: 0, se: 0 }, a(p.side, al));
            painter.rect_filled(Rect::from_min_size(side.right_top(), vec2(1.0, side.height())), 0.0, a(p.outline, 0.8 * al));
            draw::label(&painter, pos2(side.left() + 24.0, side.top() + 34.0), Align2::LEFT_CENTER, tr("Ustawienia", "Settings"), draw::bold(18.0), a(p.content, al), 180.0);
            let f = Rect::from_min_size(side.min + vec2(13.0, 60.0), vec2(side.width() - 26.0, 34.0));
            self.finder(ui, &painter, f, tr("Szukaj w ustawieniach", "Search settings"), al);
            let from = f.bottom() + 12.0;
            // little gaps set apart what belongs together
            let gaps = [3usize, 5, 8, 11];
            let h = ((side.bottom() - 12.0 - from - gaps.len() as f32 * 9.0) / pages.len() as f32).clamp(24.0, 36.0);
            for (i, (_, g, name)) in pages.iter().enumerate() {
                let y = from + i as f32 * h + gaps.iter().filter(|x| i >= **x).count() as f32 * 9.0;
                let b = Rect::from_min_size(pos2(side.left() + 13.0, y), vec2(side.width() - 26.0, h));
                let q = ui.interact(b, ui.scope_id().with(("page", i)), Sense::click());
                let on = i == cur && !finding;
                let lit = ui.ctx().animate_bool_with_time(q.id.with("on"), on, 0.12);
                let hot = ui.ctx().animate_bool_with_time(q.id, q.hovered() && !on, 0.10);
                let b = b.shrink2(vec2(0.0, 1.0));
                if hot > 0.0 { painter.rect_filled(b, draw::radius(10.0), a(p.hover, hot * al)); }
                if lit > 0.0 { draw::shadow(&painter, b, 10.0, 6.0, if p.dark { 0.16 } else { 0.07 } * lit * al); painter.rect_filled(b, draw::radius(10.0), a(p.raised, lit * al)); }
                draw::glyph(&painter, pos2(b.left() + 20.0, b.center().y), g, 17.5, a(mix(p.secondary, p.ink, lit), al));
                draw::label(&painter, pos2(b.left() + 39.0, b.center().y), Align2::LEFT_CENTER, name, if on { draw::semi(13.5) } else { draw::text(13.5) }, a(mix(p.content, p.secondary, 0.25 * (1.0 - lit)), al), b.width() - 48.0);
                if q.clicked() && !on { go = Some(i); }
            }
            let head = Rect::from_min_max(pos2(side.right(), r.top()), pos2(r.right(), r.top() + 66.0));
            let name = if finding { tr("Wyniki", "Results") } else { pages[cur].2 };
            draw::label(&painter, pos2(head.left() + 44.0, head.center().y + 2.0), Align2::LEFT_CENTER, name, draw::bold(18.0), a(p.content, al), head.width() - 120.0);
            // a line comes under the name once something has gone beneath it
            let under = (self.panels.scroll.at / 24.0).clamp(0.0, 1.0);
            painter.rect_filled(Rect::from_min_size(head.left_bottom(), vec2(head.width() - 1.0, 1.0)), 0.0, a(p.outline, under * al));
            Rect::from_min_max(pos2(head.left() + 28.0, head.bottom() + 1.0), pos2(r.right() - 28.0, r.bottom() - 1.0))
        };
        if let Some(i) = go { self.panels.page = i; self.panels.search.clear(); self.panels.scroll = Scroll::new(); self.panels.sure = None; }
        let mut l = List::new(ui, painter.with_clip_rect(list), list, self.panels.scroll.at, al, self.panels.open, p);
        let top = l.y;
        let mut pr = self.store.prefs.clone();
        let was = pr.clone();
        if finding {
            l.find = Some(typed);
            for (i, (page, _, name)) in pages.iter().enumerate() {
                l.close();
                l.head = Some((*name).into());
                l.tag = i + 1;
                match page {
                    Page::Icons => self.way(&mut l, tr("Ikonki na pasku", "Icons on the bar"), i),
                    Page::Move => for w in [tr("Przenieś z Zen lub Firefoksa", "Move in from Zen or Firefox"), tr("Hasła z pliku CSV", "Passwords from a CSV file")] { self.way(&mut l, w, i); },
                    _ => self.settings_page(&mut l, &mut pr, *page),
                }
            }
            l.close();
            if l.y - top < 1.0 { l.y += 1.0; self.nothing(&l, icon::MAGNIFYING_GLASS, tr("Nic nie pasuje", "Nothing matches")); }
        } else {
            l.tag = cur + 1;
            self.settings_page(&mut l, &mut pr, pages[cur].0);
            l.close();
        }
        let most = l.y - top + 20.0 - list.height();
        let mut sc = std::mem::replace(&mut self.panels.scroll, Scroll::new());
        sc.run(ui, list, "settings list", most, self.dt, &mut self.moving, phone);
        self.panels.scroll = sc;
        if pr != was { self.store.prefs = pr; self.panels.late = true; self.moving = true; }
        // while something is being pulled nobody else has to hear of every step
        if self.panels.late && !ui.input(|i| i.pointer.primary_down()) { self.panels.late = false; self.prefs_changed(); }
    }

    fn settings_page(&mut self, l: &mut List, pr: &mut Prefs, page: Page) {
        let (p, al) = (self.p, l.alpha);
        let phone = self.form == Form::Phone;
        match page {
            Page::Bar => self.bar_page(l, pr),
            Page::Icons => self.trays(l, pr),
            Page::Tabs => {
                self.scenes(l, tr("Wybrana karta", "The chosen tab"), &mut pr.tab_look, &[(TabLook::Soft, tr("Miękka", "Soft")), (TabLook::Color, tr("Kolorowa", "Colour")), (TabLook::Line, tr("Kreska", "Line")), (TabLook::Outline, tr("Obrys", "Outline"))], &|p, r, look, pal, al| {
                    let row = |i: f32| Rect::from_min_size(r.min + vec2(14.0, 14.0 + 20.0 * i), vec2(r.width() - 28.0, 16.0));
                    for i in [0.0, 2.0] { p.rect_filled(Rect::from_min_size(row(i).min + vec2(6.0, 6.0), vec2(40.0, 4.0)), draw::radius(2.0), a(pal.secondary, 0.5 * al)); }
                    let k = row(1.0);
                    let mut ink = pal.content;
                    match look {
                        TabLook::Soft => { draw::shadow(p, k, 6.0, 5.0, 0.16 * al); p.rect_filled(k, draw::radius(6.0), a(pal.raised, al)); }
                        TabLook::Color => { draw::gradient(p, k, 6.0, a(pal.accent2, al), a(pal.accent, al)); ink = Color32::WHITE; }
                        TabLook::Line => { p.rect_filled(k, draw::radius(6.0), a(pal.hover, 1.6 * al)); p.rect_filled(Rect::from_min_size(k.min + vec2(1.0, 3.0), vec2(2.5, 10.0)), draw::radius(1.0), a(pal.accent, al)); }
                        TabLook::Outline => { p.rect_stroke(k, draw::radius(6.0), Stroke::new(1.5, a(pal.accent, al)), egui::StrokeKind::Inside); }
                    }
                    p.rect_filled(Rect::from_min_size(k.min + vec2(6.0, 6.0), vec2(52.0, 4.0)), draw::radius(2.0), a(ink, 0.8 * al));
                });
                self.slide(l, tr("Wysokość kart", "Height of tabs"), &mut pr.tab_height, 30.0, 54.0, 1.0, "px");
                self.slide(l, tr("Zaokrąglenie kart i przycisków", "Roundness of tabs and buttons"), &mut pr.tab_round, 0.0, 27.0, 1.0, "px");
                self.section(l, tr("Zachowanie", "Behaviour"));
                self.pick(l, tr("Przejście między kartami", "From one tab to another"), &mut pr.turn, &[(Turn::Fade, tr("Przenikanie", "Fade")), (Turn::Slide, tr("Przesuwanie", "Slide")), (Turn::Off, tr("Od razu", "At once"))]);
                self.pick(l, tr("Przycisk nowej karty", "Button of a new tab"), &mut pr.plus, &[(Plus::End, tr("Na końcu", "At the end")), (Plus::First, tr("Przed kartami", "Before the tabs")), (Plus::Last, tr("Za kartami", "After the tabs")), (Plus::Off, tr("Brak", "None"))]);
                self.flip(l, tr("Krzyżyk zawsze widoczny", "The cross is always there"), tr("Wyłączone: pojawia się pod myszą", "Off: it comes up under the mouse"), &mut pr.cross_always);
                self.flip(l, tr("Podgląd karty pod myszą", "Preview under the mouse"), "", &mut pr.previews);
                self.flip(l, tr("Otwieraj karty z ostatniego razu", "Open the tabs from last time"), "", &mut pr.restore);
            }
            Page::Look => {
                self.pick(l, tr("Motyw", "Theme"), &mut pr.theme, &[(ThemeMode::System, tr("Systemowy", "System")), (ThemeMode::Light, tr("Jasny", "Light")), (ThemeMode::Dark, tr("Ciemny", "Dark"))]);
                self.accents(l, &mut pr.accent, pr.hue);
                if pr.accent == Accent::Own { self.slide(l, tr("Odcień", "Shade"), &mut pr.hue, 0.0, 360.0, 1.0, "°"); }
                if !phone { self.section(l, tr("Przezroczystość", "See-through")); }
                if self.can_clear {
                    if !phone {
                        self.slide(l, tr("Przezroczystość okna", "See-through window"), &mut pr.glass, 0.0, 90.0, 1.0, "%");
                        self.slide(l, tr("Rozmycie tego, co za oknem", "Blur behind the window"), &mut pr.blur, 0.0, 60.0, 1.0, "px");
                    }
                    self.slide(l, tr("Przezroczystość stron", "See-through pages"), &mut pr.page_glass, 0.0, 80.0, 1.0, "%");
                } else if !phone { self.note(l, tr("Okno może być przezroczyste, gdy w Windows są włączone „Efekty przezroczystości” (Personalizacja, Kolory).", "The window can be see-through once “Transparency effects” are on in Windows (Personalisation, Colours).")); }
                self.section(l, tr("Interfejs", "Interface"));
                if phone {
                    self.pick(l, tr("Wielkość paska", "Size of the bar"), &mut pr.bar, &[(BarSize::Small, tr("Mały", "Small")), (BarSize::Normal, tr("Normalny", "Normal")), (BarSize::Large, tr("Duży", "Large"))]);
                    self.flip(l, tr("Chowaj pasek przy przewijaniu", "Hide the bar while scrolling"), tr("Chowa się do plusa i wraca, gdy przewiniesz w górę", "It goes into the plus and comes back when you scroll up"), &mut pr.hide_on_scroll);
                    self.flip(l, tr("Powitanie na ekranie startowym", "Greeting on the start screen"), "", &mut pr.greeting);
                } else { self.slide(l, tr("Wielkość interfejsu", "Size of the interface"), &mut pr.size, 80.0, 140.0, 5.0, "%"); }
                if !phone { self.pick(l, tr("Światło, gdy strona się wczytuje", "Light while a page loads"), &mut pr.glow, &[(Glow::Address, tr("Wokół adresu", "Around the address")), (Glow::Page, tr("Wokół strony", "Around the page")), (Glow::Line, tr("Kreska", "A line")), (Glow::Off, tr("Brak", "None"))]); }
                self.slide(l, tr("Szybkość animacji", "Speed of motion"), &mut pr.pace, 50.0, 200.0, 5.0, "%");
                self.flip(l, tr("Mniej ruchu", "Less motion"), tr("Wszystko zmienia się od razu", "Everything changes at once"), &mut pr.reduce_motion);
                self.pick(l, tr("Język", "Language"), &mut pr.language, &[(Language::System, tr("Systemowy", "System")), (Language::Polish, "Polski"), (Language::English, "English")]);
                l.close();
                if self.twice(l, "looks", tr("Przywróć wygląd domyślny", "Back to the original look")) { *pr = pr.plain_looks(); }
            }
            Page::Start => {
                self.flip(l, tr("Powitanie", "Greeting"), "", &mut pr.greeting);
                self.flip(l, tr("Pole szukania", "Search field"), "", &mut pr.start_search);
                self.flip(l, tr("Ulubione i często odwiedzane", "Favourites and frequent pages"), "", &mut pr.start_tiles);
                self.slide(l, tr("Zorza w tle", "Aurora in the background"), &mut pr.aurora, 0.0, 100.0, 5.0, "%");
            }
            Page::Search => {
                self.pick(l, tr("Wyszukiwarka", "Search engine"), &mut pr.engine, &Engine::ALL.map(|e| (e, e.label())));
                self.flip(l, tr("Podpowiedzi z wyszukiwarki", "Suggestions from the search engine"), tr("To, co piszesz, trafia do niej na bieżąco. Nigdy z prywatnych kart", "What you type is sent to it as you go. Never from private tabs"), &mut pr.suggestions);
                self.section(l, tr("SKRÓTY W PASKU", "SHORTCUTS IN THE BAR"));
                for (k, name, _) in urls::SHORTCUTS {
                    if l.skip(&[name, k]) { continue; }
                    if let Some(r) = l.item(40.0) {
                        draw::label(&l.p, pos2(r.left() + 16.0, r.center().y), Align2::LEFT_CENTER, name, draw::text(14.0), a(p.content, al), 300.0);
                        crate::dock::keys(&l.p, pos2(r.right() - 16.0, r.center().y), &format!("!{k}"), p, al);
                    }
                }
            }
            Page::Privacy => {
                self.flip(l, tr("Blokuj reklamy i śledzenie", "Block ads and trackers"), tr("Listy EasyList, EasyPrivacy i uBlock Origin", "Lists from EasyList, EasyPrivacy and uBlock Origin"), &mut pr.block_ads);
                self.flip(l, tr("Blokuj wyskakujące okna", "Block pop-ups"), tr("Okna, których nikt nie kliknął", "Windows that nobody clicked for"), &mut pr.block_popups);
                self.flip(l, tr("Odrzucaj ciasteczka za mnie", "Refuse cookies for me"), tr("Klika „odrzuć” w popularnych okienkach zgody", "Presses “reject” in common cookie notices"), &mut pr.refuse_cookies);
                self.flip(l, tr("Czyść linki", "Clean links"), tr("Usuwa z adresów ogony śledzące, np. fbclid i utm", "Removes tracking tails such as fbclid and utm"), &mut pr.clean_links);
                self.section(l, tr("Dane", "Data"));
                self.flip(l, tr("Zapisuj historię", "Keep history"), "", &mut pr.keep_history);
                self.flip(l, tr("Proponuj zapisanie haseł", "Offer to save passwords"), tr("Hasła zostają na tym urządzeniu", "Passwords stay on this device"), &mut pr.save_passwords);
                self.section(l, tr("Czyszczenie", "Clearing"));
                if !phone && (!self.safe.logins.is_empty() || !self.safe.mails.is_empty() || !self.safe.people.is_empty()) && self.twice(l, "safe", tr("Usuń zapisane hasła i adresy", "Delete saved passwords and addresses")) { self.cmds.push(Cmd::DropKeys); self.popups.toast(icon::CHECK, tr("Gotowe", "Done")); }
                if self.twice(l, "permits", tr("Zapomnij zgody dla stron", "Forget site permissions")) { self.store.forget_permits(); self.cmds.push(Cmd::ForgetPermits); self.popups.toast(icon::CHECK, tr("Gotowe", "Done")); }
                if self.twice(l, "all", tr("Wyczyść ciasteczka, pamięć podręczną i historię", "Clear cookies, cache and history")) { self.store.forget_history(); self.icons.clear(); self.cmds.push(Cmd::ForgetBrowsing); self.popups.toast(icon::BROOM, tr("Wyczyszczono", "Cleared")); }
            }
            Page::Web => {
                if phone { self.flip(l, tr("Otwieraj karty z ostatniego razu", "Open the tabs from last time"), "", &mut pr.restore); }
                self.flip(l, tr("Ciemne strony", "Dark pages"), tr("Przy ciemnym motywie przyciemnia strony, które same tego nie potrafią", "With the dark theme, darkens pages that can't do it themselves"), &mut pr.dark_pages);
                if !phone { self.flip(l, tr("Ukryj boczny pasek Google", "Hide Google's side strip"), tr("Wąski pasek z „G” po lewej stronie wyników wyszukiwania", "The narrow strip with the “G” along the left of the results"), &mut pr.hide_rail); }
                self.flip(l, tr("Pytaj, gdzie zapisać pliki", "Ask where to save files"), "", &mut pr.ask_where);
                if self.form == Form::Desktop && self.button_row(l, tr("Domyślna przeglądarka", "Default browser"), tr("Linki z innych programów otworzą się w Froście", "Links from other programs open in Frost"), tr("Ustaw", "Set")) { self.cmds.push(Cmd::MakeDefault); }
            }
            Page::Keys => for (name, all) in crate::dock::shortcuts() {
                self.section(l, name);
                for (k, what) in all {
                    if l.skip(&[what, k]) { continue; }
                    let Some(r) = l.item(40.0) else { continue };
                    draw::label(&l.p, pos2(r.left() + 16.0, r.center().y), Align2::LEFT_CENTER, what, draw::text(14.0), a(p.content, al), r.width() - 190.0);
                    crate::dock::keys(&l.p, pos2(r.right() - 16.0, r.center().y), k, p, al);
                }
            },
            Page::Phone => self.phone_page(l, pr),
            Page::Move => self.move_page(l),
            Page::About => {
                if !l.searching() && let Some(r) = l.row(176.0) {
                    let c = pos2(r.center().x, r.top() + 62.0);
                    let b = Rect::from_center_size(c, Vec2::splat(76.0));
                    draw::shadow(&l.p, b, 20.0, 26.0, 0.22 * al);
                    logo(&l.p, b, al);
                    draw::label(&l.p, c + vec2(0.0, 62.0), Align2::CENTER_CENTER, "Frost", draw::bold(22.0), a(p.content, al), 300.0);
                    let n = self.store.history.len();
                    let seen = format!("{} {} · {n} {}", tr("Wersja", "Version"), self.version, count(n, tr("strona w historii", "page in history"), tr("strony w historii", "pages in history"), tr("stron w historii", "pages in history")));
                    draw::label(&l.p, c + vec2(0.0, 86.0), Align2::CENTER_CENTER, &seen, draw::text(13.0), a(p.secondary, al), 400.0);
                }
                if self.button_row(l, tr("Kod źródłowy", "Source code"), "github.com/Veilxz211/FrostBrowser", tr("Otwórz", "Open")) { self.panels.shut(); self.open("https://github.com/Veilxz211/FrostBrowser", false, false); }
                if self.button_row(l, tr("Licencje", "Licences"), tr("Frost: MIT. Inter: OFL. Ikony Phosphor i egui: MIT. adblock-rust: MPL 2.0", "Frost: MIT. Inter: OFL. Phosphor icons and egui: MIT. adblock-rust: MPL 2.0"), "MIT") { self.panels.shut(); self.open("https://github.com/Veilxz211/FrostBrowser/blob/main/LICENSE", false, false); }
            }
        }
    }

    fn bar_page(&mut self, l: &mut List, pr: &mut Prefs) {
        // ---- whole layouts to begin with
        let d = Prefs::default();
        let sets: [(&str, Prefs); 6] = [
            ("Frost", Prefs { ..d.clone() }),
            (tr("Wyspy", "Islands"), Prefs { style: Style::Cards, tab_look: TabLook::Color, ..d.clone() }),
            (tr("Ikony", "Icons"), Prefs { slim: true, ..d.clone() }),
            (tr("Prawa", "Right"), Prefs { side: Side::Right, style: Style::Cards, ..d.clone() }),
            (tr("Klasyczny", "Classic"), Prefs { side: Side::Top, style: Style::Plain, tab_look: TabLook::Soft, ..d.clone() }),
            (tr("Dół", "Bottom"), Prefs { side: Side::Bottom, ..d.clone() }),
        ];
        let same = |x: &Prefs, y: &Prefs| (x.side, x.style, x.slim) == (y.side, y.style, y.slim);
        let mut set = sets.iter().position(|s| same(&s.1, pr)).unwrap_or(99);
        let was = set;
        let names: Vec<(usize, &str)> = sets.iter().enumerate().map(|(i, s)| (i, s.0)).collect();
        let shapes: Vec<_> = sets.iter().map(|s| (s.1.side, s.1.style, s.1.slim)).collect();
        self.scenes(l, tr("Gotowe układy", "Ready layouts"), &mut set, &names, &|p, r, i, pal, al| little(p, r, shapes[i], pal, al));
        if set != was { let s = &sets[set].1; pr.side = s.side; pr.style = s.style; pr.slim = s.slim; pr.tab_look = s.tab_look; pr.corner = s.corner; pr.gap = s.gap; }

        self.section(l, tr("Układ", "Layout"));
        self.flip(l, tr("Pasek na górze", "Bar along the top"), tr("Przyciski i adres na górze okna, a panel zostaje na karty", "The buttons and the address on top, the panel is left to the tabs"), &mut pr.top_bar);
        if pr.top_bar { self.slide(l, tr("Szerokość adresu", "Width of the address"), &mut pr.address, 320.0, 1200.0, 10.0, "px"); }
        let (side, style, slim) = (pr.side, pr.style, pr.slim);
        self.scenes(l, tr("Gdzie jest pasek", "Where the bar is"), &mut pr.side, &[(Side::Left, tr("Po lewej", "Left")), (Side::Right, tr("Po prawej", "Right")), (Side::Top, tr("Na górze", "Top")), (Side::Bottom, tr("Na dole", "Bottom"))], &|p, r, x, pal, al| little(p, r, (x, style, slim), pal, al));
        self.scenes(l, tr("Jaki jest pasek", "What the bar is like"), &mut pr.style, &[(Style::Over, tr("Nad stroną", "Over the page")), (Style::Cards, tr("Osobna wyspa", "An island")), (Style::Plain, tr("Bez tła", "No background"))], &|p, r, x, pal, al| little(p, r, (side, x, slim), pal, al));
        if side.upright() {
            self.flip(l, tr("Tylko ikony", "Only icons"), tr("Wąski pasek bez napisów", "A narrow bar without words"), &mut pr.slim);
            if !pr.slim { self.slide(l, tr("Szerokość paska", "Width of the bar"), &mut pr.width, 200.0, 380.0, 2.0, "px"); }
        } else { self.pick(l, tr("Wysokość paska", "Height of the bar"), &mut pr.bar, &[(BarSize::Small, tr("Niski", "Low")), (BarSize::Normal, tr("Normalny", "Normal")), (BarSize::Large, tr("Wysoki", "High"))]); }
        self.section(l, tr("Kształt i kolor", "Shape and colour"));
        self.slide(l, tr("Zaokrąglenie paska", "Roundness of the bar"), &mut pr.round, 0.0, 36.0, 1.0, "px");
        if style != Style::Over { self.slide(l, tr("Zaokrąglenie strony", "Roundness of the page"), &mut pr.page_round, 0.0, 32.0, 1.0, "px"); }
        self.slide(l, tr("Odstępy", "Gaps"), &mut pr.gap, 0.0, 24.0, 1.0, "px");
        if style != Style::Plain {
            self.slide(l, tr("Krycie paska", "How solid the bar is"), &mut pr.fill, 0.0, 100.0, 1.0, "%");
            self.slide(l, tr("Domieszka koloru", "Colour mixed in"), &mut pr.tint, 0.0, 100.0, 1.0, "%");
            self.flip(l, tr("Cień pod paskiem", "Shadow under the bar"), "", &mut pr.shadow);
        }

        self.section(l, tr("Co jest na pasku", "What is on the bar"));
        self.flip(l, tr("Logo Frosta", "The Frost logo"), "", &mut pr.brand);
        if side.upright() && !slim { self.pick(l, tr("Stałe karty w rzędzie", "Keepers side by side"), &mut pr.pin_cols, &[(2, "2"), (3, "3"), (4, "4"), (5, "5"), (6, "6")]); }
        if side.upright() && !slim && !pr.top_bar { self.flip(l, tr("Cały adres strony", "The whole address"), tr("Wyłączone: tylko nazwa strony", "Off: only the name of the site"), &mut pr.whole_address); }
        if side != Side::Bottom && !slim && !pr.top_bar { self.flip(l, tr("Przyciski okna w rogu", "Window buttons in the corner"), tr("Wyłączone: są na pasku, a strona ma więcej miejsca", "Off: they are on the bar and the page has more room"), &mut pr.corner); }
    }

    pub(crate) fn note(&mut self, l: &mut List, words: &str) {
        l.close();
        if l.searching() { return; }
        let g = l.p.layout(words.into(), draw::text(12.5), a(self.p.secondary, l.alpha), l.view.width() - 32.0);
        let Some(r) = l.row(g.size().y + 14.0) else { return };
        l.p.galley(pos2(r.left() + 16.0, r.top() + 2.0), g, self.p.secondary);
    }
    /// A number that is pulled along a line.
    #[allow(clippy::too_many_arguments)]
    fn slide(&mut self, l: &mut List, title: &str, v: &mut f32, low: f32, high: f32, step: f32, unit: &str) {
        if l.skip(&[title]) { return; }
        let Some(r) = l.item(50.0) else { return };
        let p = self.p;
        let id = l.ui.scope_id().with(("slide", l.tag, title));
        let t = Rect::from_min_max(pos2(r.right() - 270.0_f32.min(r.width() * 0.5), r.center().y - 2.0), pos2(r.right() - 74.0, r.center().y + 2.0));
        draw::label(&l.p, pos2(r.left() + 16.0, r.center().y), Align2::LEFT_CENTER, title, draw::text(14.0), a(p.content, l.alpha), t.left() - r.left() - 32.0);
        let q = l.ui.interact(if l.live { t.expand2(vec2(10.0, 15.0)).intersect(l.view) } else { Rect::NOTHING }, id, Sense::click_and_drag());
        if q.is_pointer_button_down_on() && let Some(at) = q.interact_pointer_pos() {
            let to = low + ((at.x - t.left()) / t.width()).clamp(0.0, 1.0) * (high - low);
            let to = (to / step).round() * step;
            if (to - *v).abs() > 0.001 { *v = to.clamp(low, high); self.moving = true; }
        }
        let k = ((*v - low) / (high - low)).clamp(0.0, 1.0);
        let hot = l.ui.ctx().animate_bool_with_time(id, q.hovered() || q.is_pointer_button_down_on(), 0.10);
        if unit == "°" { draw::shaded(&l.p, t.expand2(vec2(0.0, 1.0)), 3.0, |_| a(p.chip, l.alpha)); for i in 0..48 { let w = t.width() / 48.0; l.p.rect_filled(Rect::from_min_size(pos2(t.left() + w * i as f32, t.top() - 1.0), vec2(w + 0.5, 6.0)), 0.0, a(egui::ecolor::Hsva::new(i as f32 / 48.0, 0.72, 0.92, 1.0).into(), l.alpha)); } }
        else {
            l.p.rect_filled(t, draw::radius(2.0), a(p.content, 0.13 * l.alpha));
            l.p.rect_filled(Rect::from_min_max(t.min, pos2(t.left() + t.width() * k, t.bottom())), draw::radius(2.0), a(p.accent, l.alpha));
        }
        let c = pos2(t.left() + t.width() * k, t.center().y);
        let knob = Rect::from_center_size(c, Vec2::splat(16.0 + 2.0 * hot));
        draw::shadow(&l.p, knob, 9.0, 6.0, 0.30 * l.alpha);
        l.p.circle_filled(c, knob.width() / 2.0, a(Color32::WHITE, l.alpha));
        let gap = if unit == "%" || unit == "°" { "" } else { " " };
        draw::label(&l.p, pos2(r.right() - 16.0, r.center().y), Align2::RIGHT_CENTER, &format!("{:.0}{gap}{unit}", *v), draw::text(13.0), a(mix(p.secondary, p.content, hot), l.alpha), 54.0);
    }
    /// One of a few, each with a small picture of what it means.
    #[allow(clippy::type_complexity)]
    fn scenes<T: Copy + PartialEq>(&mut self, l: &mut List, title: &str, v: &mut T, all: &[(T, &str)], paint: &dyn Fn(&Painter, Rect, T, Palette, f32)) {
        if l.skip(&[title]) { return; }
        let p = self.p;
        let room = l.view.width() - 32.0;
        let cols = if room >= 560.0 { 4 } else { (room / 128.0).floor().max(2.0) as usize };
        const GAP: f32 = 12.0;
        let w = (room - GAP * (cols - 1) as f32) / cols as f32;
        let h = (w * 0.60).round();
        let rows = all.len().div_ceil(cols) as f32;
        let Some(r) = l.item(44.0 + rows * (h + 34.0) + 2.0) else { return };
        draw::label(&l.p, pos2(r.left() + 16.0, r.top() + 24.0), Align2::LEFT_CENTER, title, draw::text(14.0), a(p.content, l.alpha), room);
        for (i, (t, name)) in all.iter().enumerate() {
            let b = Rect::from_min_size(pos2(r.left() + 16.0 + (i % cols) as f32 * (w + GAP), r.top() + 44.0 + (i / cols) as f32 * (h + 34.0)), vec2(w, h));
            let on = *t == *v;
            let q = l.click(Rect::from_min_size(b.min, vec2(w, h + 24.0)), ("scene", title, i));
            let hot = l.ui.ctx().animate_bool_with_time(q.id, q.hovered(), 0.10);
            let lit = l.ui.ctx().animate_bool_with_time(q.id.with("on"), on, 0.14);
            l.p.rect_filled(b, draw::radius(12.0), a(p.chip, (0.8 + 0.5 * hot) * l.alpha));
            paint(&l.p, b, *t, p, l.alpha);
            l.p.rect_stroke(b, draw::radius(12.0), Stroke::new(1.0, a(p.outline, l.alpha)), egui::StrokeKind::Inside);
            if lit > 0.01 { l.p.rect_stroke(b.expand(2.5), draw::radius(14.5), Stroke::new(2.0, a(p.accent, lit * l.alpha)), egui::StrokeKind::Inside); }
            draw::label(&l.p, pos2(b.center().x, b.bottom() + 14.0), Align2::CENTER_CENTER, name, if on { draw::semi(12.5) } else { draw::text(12.5) }, a(if on { p.content } else { p.secondary }, l.alpha), w);
            if q.clicked() { *v = *t; self.cmds.push(Cmd::Tick(0.5)); }
        }
    }

    fn words(&self, l: &List, r: Rect, title: &str, sub: &str, room: f32) {
        let p = self.p;
        let dy = if sub.is_empty() { 0.0 } else { 9.0 };
        draw::label(&l.p, pos2(r.left() + 16.0, r.center().y - dy), Align2::LEFT_CENTER, title, draw::text(14.0), a(p.content, l.alpha), r.width() - room);
        if !sub.is_empty() { draw::label(&l.p, pos2(r.left() + 16.0, r.center().y + 9.5), Align2::LEFT_CENTER, sub, draw::text(12.5), a(p.secondary, l.alpha), r.width() - room); }
    }
    pub(crate) fn flip(&mut self, l: &mut List, title: &str, sub: &str, v: &mut bool) {
        if l.skip(&[title, sub]) { return; }
        let Some(r) = l.item(if sub.is_empty() { 48.0 } else { 58.0 }) else { return };
        let q = l.click(r, ("flip", title));
        let hot = l.ui.ctx().animate_bool_with_time(q.id, q.hovered(), 0.10);
        self.words(l, r, title, sub, 90.0);
        switch(&l.p, pos2(r.right() - 35.0, r.center().y), *v, self.p, l.alpha * (0.94 + 0.06 * hot));
        if q.clicked() { *v = !*v; self.cmds.push(Cmd::Tick(0.5)); }
    }
    pub(crate) fn button_row(&mut self, l: &mut List, title: &str, sub: &str, what: &str) -> bool {
        if l.skip(&[title, sub]) { return false; }
        let Some(r) = l.item(if sub.is_empty() { 50.0 } else { 58.0 }) else { return false };
        self.words(l, r, title, sub, 140.0);
        let g = draw::line(&l.p, what, draw::semi(13.0), a(self.p.content, l.alpha), 110.0);
        let b = Rect::from_min_max(pos2(r.right() - 14.0 - g.size().x - 28.0, r.center().y - 15.5), pos2(r.right() - 14.0, r.center().y + 15.5));
        let q = l.click(b, ("button", title));
        let hot = l.ui.ctx().animate_bool_with_time(q.id, q.hovered(), 0.10);
        l.p.rect_filled(b, draw::radius(10.0), a(self.p.chip, (1.1 + 0.7 * hot) * l.alpha));
        draw::put(&l.p, g, b.center(), Align2::CENTER_CENTER);
        q.clicked()
    }
    /// One of a few: a row of words with a light under the chosen one, or loose ones when there are many.
    fn pick<T: Copy + PartialEq>(&mut self, l: &mut List, title: &str, v: &mut T, all: &[(T, &str)]) {
        let names: Vec<&str> = all.iter().map(|x| x.1).collect();
        if l.skip(&[&[title][..], &names].concat()) { return; }
        let p = self.p;
        let g: Vec<_> = names.iter().map(|n| draw::line(&l.p, n, draw::semi(13.0), Color32::PLACEHOLDER, 200.0)).collect();
        let room = l.view.width() - 32.0;
        let need = |g: &egui::Galley| g.size().x + 26.0;
        let wide: f32 = g.iter().map(|g| need(g)).sum::<f32>() + 6.0;
        let name = draw::line(&l.p, title, draw::text(14.0), a(p.content, l.alpha), room);
        let now = all.iter().position(|x| x.0 == *v);
        let mut put = |l: &List, r: Rect, i: usize, on: bool, loose: bool, cmds: &mut Vec<Cmd>| {
            let q = l.click(r, ("pick", title, i));
            if loose || q.hovered() && !on { l.p.rect_filled(r, draw::radius(9.0), a(if loose && on { p.accent } else { p.chip }, if loose { if q.hovered() || on { 1.0 } else { 0.8 } } else { 0.6 } * l.alpha)); }
            l.p.galley_with_override_text_color(Align2::CENTER_CENTER.anchor_size(r.center(), g[i].size()).min, g[i].clone(), a(if on { if loose { Color32::WHITE } else { p.content } } else { mix(p.secondary, p.content, if q.hovered() { 1.0 } else { 0.2 }) }, l.alpha));
            if q.clicked() { *v = all[i].0; cmds.push(Cmd::Tick(0.5)); }
        };
        if wide <= room {
            // beside the name when there is room for both
            let side = name.size().x + 28.0 + wide <= room;
            let Some(r) = l.item(if side { 50.0 } else { 88.0 }) else { return };
            draw::put(&l.p, name, pos2(r.left() + 16.0, if side { r.center().y } else { r.top() + 24.0 }), Align2::LEFT_CENTER);
            let t = if side { Rect::from_min_max(pos2(r.right() - 14.0 - wide, r.center().y - 17.0), pos2(r.right() - 14.0, r.center().y + 17.0)) } else { Rect::from_min_size(pos2(r.left() + 16.0, r.top() + 42.0), vec2(wide, 34.0)) };
            l.p.rect_filled(t, draw::radius(11.0), a(p.chip, 0.9 * l.alpha));
            let mut at: Vec<Rect> = vec![];
            let mut x = t.left() + 3.0;
            for g in &g { at.push(Rect::from_min_size(pos2(x, t.top() + 3.0), vec2(need(g), 28.0))); x += need(g); }
            if let Some(i) = now {
                let id = l.ui.scope_id().with(("thumb", l.tag, title));
                let x = l.ui.ctx().animate_value_with_time(id, at[i].left() - t.left(), 0.14);
                let w = l.ui.ctx().animate_value_with_time(id.with("w"), at[i].width(), 0.14);
                let b = Rect::from_min_size(pos2(t.left() + x, at[i].top()), vec2(w, 28.0));
                draw::shadow(&l.p, b, 9.0, 6.0, if p.dark { 0.26 } else { 0.12 } * l.alpha);
                l.p.rect_filled(b, draw::radius(9.0), a(p.raised, l.alpha));
            }
            for (i, r) in at.into_iter().enumerate() { put(l, r, i, now == Some(i), false, &mut self.cmds); }
            return;
        }
        let (mut x, mut y, mut at) = (0.0, 0.0, vec![]);
        for g in &g { if x > 0.0 && x + need(g) > room { x = 0.0; y += 38.0; } at.push(Rect::from_min_size(pos2(x, y), vec2(need(g), 32.0))); x += need(g) + 6.0; }
        let Some(r) = l.item(42.0 + y + 32.0 + 14.0) else { return };
        draw::put(&l.p, name, pos2(r.left() + 16.0, r.top() + 24.0), Align2::LEFT_CENTER);
        for (i, q) in at.into_iter().enumerate() { put(l, q.translate(r.min.to_vec2() + vec2(16.0, 42.0)), i, now == Some(i), true, &mut self.cmds); }
    }
    fn accents(&mut self, l: &mut List, v: &mut Accent, hue: f32) {
        let title = tr("Kolor", "Colour");
        if l.skip(&[title]) { return; }
        let p = self.p;
        let Some(r) = l.item(54.0) else { return };
        draw::label(&l.p, pos2(r.left() + 16.0, r.center().y), Align2::LEFT_CENTER, title, draw::text(14.0), a(p.content, l.alpha), 90.0);
        let step = ((r.width() - 130.0) / 10.0).min(36.0);
        for (i, c) in Accent::ALL.into_iter().enumerate() {
            let at = pos2(r.right() - 32.0 - (9 - i) as f32 * step, r.center().y);
            let b = Rect::from_center_size(at, Vec2::splat((step - 12.0).min(22.0)));
            let q = l.click(b.expand(6.0), ("accent", i));
            let (c1, c2) = c.colors(hue);
            let hot = l.ui.ctx().animate_bool_with_time(q.id, q.hovered(), 0.10);
            draw::gradient(&l.p, b.expand(1.5 * hot), 18.0, a(mix(c1, c2, 0.55), l.alpha), a(c1, l.alpha));
            if c == Accent::Own { draw::glyph(&l.p, at, icon::EYEDROPPER, b.width() * 0.55, a(Color32::WHITE, l.alpha)); }
            if c == *v { l.p.circle_stroke(at, b.width() / 2.0 + 4.0, Stroke::new(2.0, a(p.content, 0.85 * l.alpha))); }
            if q.clicked() { *v = c; self.cmds.push(Cmd::Tick(0.5)); }
        }
    }
    /// A row that leads to a page.
    fn way(&mut self, l: &mut List, title: &str, page: usize) {
        if l.skip(&[title]) { return; }
        let Some(r) = l.item(48.0) else { return };
        let q = l.click(r, ("way", title));
        if q.hovered() { l.p.rect_filled(r.shrink(5.0), draw::radius(11.0), a(self.p.hover, l.alpha)); }
        self.words(l, r, title, "", 60.0);
        draw::glyph(&l.p, pos2(r.right() - 24.0, r.center().y), icon::CARET_RIGHT, 14.0, a(self.p.secondary, l.alpha));
        if q.clicked() { self.panels.page = page; self.panels.search.clear(); self.panels.scroll = Scroll::new(); }
    }
}

#[derive(Clone, Copy, PartialEq)]
enum Page { Bar, Icons, Tabs, Look, Start, Search, Privacy, Web, Keys, Phone, Move, About }

/// A window in small: the bar and the page as they would lie.
fn little(p: &Painter, r: Rect, (side, style, slim): (Side, Style, bool), pal: Palette, al: f32) {
    let r = r.shrink(10.0);
    let page = a(if pal.dark { mix(pal.pop, Color32::WHITE, 0.16) } else { Color32::WHITE }, al);
    let floor = if style == Style::Over { page } else { a(pal.secondary, 0.22 * al) };
    p.rect_filled(r, draw::radius(8.0), floor);
    let g = 4.0;
    let t = if side.upright() { if slim { 9.0 } else { r.width() * 0.27 } } else { 10.0 };
    let bar = match side {
        Side::Left => Rect::from_min_max(r.min + vec2(g, g), pos2(r.left() + g + t, r.bottom() - g)),
        Side::Right => Rect::from_min_max(pos2(r.right() - g - t, r.top() + g), r.max - vec2(g, g)),
        Side::Top => Rect::from_min_max(r.min + vec2(g, g), pos2(r.right() - g, r.top() + g + t)),
        Side::Bottom => Rect::from_min_max(pos2(r.left() + g, r.bottom() - g - t), r.max - vec2(g, g)),
    };
    let mut q = r.shrink(g);
    match side { Side::Left => q.min.x = bar.right() + g, Side::Right => q.max.x = bar.left() - g, Side::Top => q.min.y = bar.bottom() + g, Side::Bottom => q.max.y = bar.top() - g }
    if style != Style::Over { p.rect_filled(q, draw::radius(5.0), page); }
    for (i, w) in [0.7, 0.9, 0.5].into_iter().enumerate() { p.rect_filled(Rect::from_min_size(q.min + vec2(6.0, 7.0 + 7.0 * i as f32), vec2((q.width() - 12.0) * w, 3.0)), draw::radius(1.5), a(pal.secondary, 0.30 * al)); }
    if style != Style::Plain { draw::shadow(p, bar, 5.0, 8.0, 0.22 * al); draw::gradient(p, bar, 5.0, a(pal.accent2, al), a(pal.accent, al)); }
    else { let n = 3; for i in 0..n { let c = if side.upright() { bar.center_top() + vec2(0.0, 6.0 + 9.0 * i as f32) } else { bar.left_center() + vec2(8.0 + 16.0 * i as f32, 0.0) }; let s = if side.upright() { vec2(bar.width() - 4.0, 4.0) } else { vec2(12.0, 4.0) }; p.rect_filled(Rect::from_center_size(c, s), draw::radius(2.0), a(pal.accent, al)); } }
}

/// The Frost mark: a twig of rime shaped like an F, and a snowflake next to it.
pub(crate) fn logo(p: &Painter, r: Rect, alpha: f32) {
    let c = |x, y, z| a(Color32::from_rgb(x, y, z), alpha);
    draw::gradient(p, r, r.width() * 0.26, c(0x4F, 0xC3, 0xFF), c(0x36, 0x48, 0xEE));
    // the drawing is made for a 108 grid of which the middle 72 is seen
    let k = r.width() / 72.0 * 0.82;
    let at = |x: f32, y: f32| r.center() + vec2(x - 54.0, y - 54.0) * k;
    let w = 14.0 * k;
    let bar = |x1, y1, x2, y2, al: f32| {
        let (q1, q2): (egui::Pos2, egui::Pos2) = (at(x1, y1), at(x2, y2));
        let mid = q1 + (q2 - q1) / 2.0;
        let len = (q2 - q1).length() + w;
        let s = egui::epaint::RectShape::filled(Rect::from_center_size(mid, vec2(len, w)), draw::radius(w / 2.0), a(Color32::WHITE, al * alpha)).with_angle((q2 - q1).angle());
        p.add(s);
    };
    bar(43.5, 45.0, 43.5, 75.0, 0.45);
    bar(43.5, 45.0, 65.5, 32.3, 0.95);
    bar(43.5, 64.0, 58.5, 55.3, 0.70);
    p.circle_filled(at(66.0, 71.5), 6.6 * k, a(Color32::WHITE, alpha));
}

pub(crate) fn bytes(n: u64) -> String {
    let (v, u) = if n >= 1 << 30 { (n as f64 / (1u64 << 30) as f64, "GB") } else if n >= 1 << 20 { (n as f64 / (1 << 20) as f64, "MB") } else { ((n as f64 / 1024.0).max(if n > 0 { 1.0 } else { 0.0 }), "kB") };
    let s = if u == "kB" || v >= 100.0 { format!("{v:.0} {u}") } else { format!("{v:.1} {u}") };
    if crate::i18n::polish() { s.replace('.', ",") } else { s }
}

fn kind_icon(name: &str) -> &'static str {
    match name.rsplit('.').next().unwrap_or("").to_lowercase().as_str() {
        "png" | "jpg" | "jpeg" | "gif" | "webp" | "avif" | "svg" | "bmp" => icon::IMAGE,
        "mp4" | "mkv" | "webm" | "mov" | "avi" => icon::FILM_STRIP,
        "mp3" | "flac" | "wav" | "ogg" | "m4a" => icon::MUSIC_NOTE,
        "zip" | "rar" | "7z" | "gz" | "xz" | "tar" => icon::FILE_ZIP,
        "pdf" => icon::FILE_PDF,
        "exe" | "msi" | "apk" => icon::PACKAGE,
        _ => icon::FILE,
    }
}

fn day_name(day: i64, today: i64) -> String {
    match today - day { 0 => return tr("DZISIAJ", "TODAY").into(), 1 => return tr("WCZORAJ", "YESTERDAY").into(), _ => {} }
    let (y, m, d) = date(day);
    let pl = ["STYCZNIA", "LUTEGO", "MARCA", "KWIETNIA", "MAJA", "CZERWCA", "LIPCA", "SIERPNIA", "WRZEŚNIA", "PAŹDZIERNIKA", "LISTOPADA", "GRUDNIA"];
    let en = ["JANUARY", "FEBRUARY", "MARCH", "APRIL", "MAY", "JUNE", "JULY", "AUGUST", "SEPTEMBER", "OCTOBER", "NOVEMBER", "DECEMBER"];
    let name = tr(pl[m as usize - 1], en[m as usize - 1]);
    if y == date(today).0 { format!("{d} {name}") } else { format!("{d} {name} {y}") }
}
/// Days since 1970 to year, month and day.
fn date(z: i64) -> (i64, i64, i64) {
    let z = z + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    (yoe + era * 400 + i64::from(m <= 2), m, doy - (153 * mp + 2) / 5 + 1)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn dates() {
        assert_eq!(date(0), (1970, 1, 1));
        assert_eq!(date(19_782), (2024, 2, 29));
        assert_eq!(date(20_816), (2026, 12, 29));
    }
    #[test]
    fn sizes() {
        crate::i18n::set_polish(true);
        assert_eq!(bytes(0), "0 kB");
        assert_eq!(bytes(1_572_864), "1,5 MB");
    }
}
