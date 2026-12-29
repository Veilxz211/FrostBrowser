//! History, downloads, favourites and settings: a card in the middle on a computer, a sheet on a phone.
use crate::{app::{Cmd, Form, Frost, local_secs}, draw::{self, icon}, i18n::{count, tr}, math::{Spring, lerp, ramp}, menu::switch, overview::Scroll, store::{Clear, DownloadState, Language, now}, theme::{Accent, BarSize, ThemeMode, a}, urls::{self, Engine}};
use egui::{Align2, Color32, Id, Painter, Rect, Sense, Stroke, Ui, Vec2, pos2, vec2};

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Which { History, Downloads, Favorites, Settings }

pub(crate) struct Panels { s: Spring, open: bool, which: Which, scroll: Scroll, search: String, fresh: bool, sure: Option<(&'static str, f64)>, page: usize }

impl Panels {
    pub fn new() -> Self { Panels { s: Spring::new(0.0, 0.84, 300.0), open: false, which: Which::History, scroll: Scroll::new(), search: String::new(), fresh: false, sure: None, page: 0 } }
    pub fn open(&mut self, w: Which) { self.open = true; self.which = w; self.scroll = Scroll::new(); self.search.clear(); self.fresh = true; self.sure = None; self.s.go(1.0); }
    pub fn open_at(&mut self, w: Which, page: usize) { self.open(w); self.page = page; }
    pub fn shut(&mut self) { self.open = false; self.s.go(0.0); }
    pub fn is_open(&self) -> bool { self.open }
}

/// Lays rows out one under another inside a scrolled area.
struct List<'a> { ui: &'a Ui, p: Painter, view: Rect, y: f32, alpha: f32, live: bool, i: usize }
impl List<'_> {
    fn row(&mut self, h: f32) -> Option<Rect> {
        let r = Rect::from_min_size(pos2(self.view.left(), self.y), vec2(self.view.width(), h));
        self.y += h;
        self.i += 1;
        r.intersects(self.view).then_some(r)
    }
    fn click(&self, r: Rect, id: impl std::hash::Hash + std::fmt::Debug) -> egui::Response { self.ui.interact(if self.live { r.intersect(self.view) } else { Rect::NOTHING }, self.ui.scope_id().with(("panel", id)), Sense::click()) }
}

enum Do { Open(String), Forget(String), ClearHistory, File(String), Show(String), Cancel(u64), Drop(u64), Unlike(String), ClearDownloads }

impl Frost {
    pub(crate) fn panel(&mut self, ui: &mut Ui) {
        let mut s = self.panels.s;
        self.run(&mut s);
        self.panels.s = s;
        if s.x < 0.004 && !self.panels.open { return; }
        let o = s.x.clamp(0.0, 1.0);
        let p = self.p;
        let painter = ui.painter().clone();
        let phone = self.form == Form::Phone;
        painter.rect_filled(self.screen, 0.0, a(Color32::BLACK, if p.dark { 0.46 } else { 0.26 } * o));
        if self.panels.open {
            self.hits.push(self.screen);
            self.keyboard = true;
            if ui.interact(self.screen, ui.scope_id().with("panel scrim"), Sense::click()).clicked() { self.panels.shut(); }
        }
        let size = if phone { vec2(self.screen.width(), self.screen.height() - self.insets.0 - 24.0) } else { vec2((self.screen.width() - 48.0).min(if self.panels.which == Which::Settings { 860.0 } else { 720.0 }), (self.screen.height() - 90.0).min(680.0)) };
        let at = if phone { pos2(self.screen.center().x, self.screen.bottom() - size.y / 2.0 + size.y * (1.0 - s.x)) } else { self.screen.center() + vec2(0.0, 8.0 + 46.0 * (1.0 - s.x)) };
        let r = Rect::from_center_size(at, size * if phone { 1.0 } else { lerp(0.94, 1.0, s.x) });
        let al = ramp(o, 0.0, 0.5);
        ui.interact(r, ui.scope_id().with("panel body"), Sense::click());
        draw::shadow(&painter, r, 28.0, 60.0, if p.dark { 0.55 } else { 0.22 } * al);
        draw::panel(&painter, r, 28.0, a(if p.dark { p.pop } else { p.base }, al), a(p.outline, al));

        let which = self.panels.which;
        let title = match which { Which::History => tr("Historia", "History"), Which::Downloads => tr("Pobrane", "Downloads"), Which::Favorites => tr("Ulubione", "Favourites"), Which::Settings => tr("Ustawienia", "Settings") };
        let head = Rect::from_min_size(r.min, vec2(r.width(), 68.0));
        let mut x = head.left() + 28.0;
        // history, downloads and favourites live side by side
        let sides = [(Which::History, tr("Historia", "History")), (Which::Favorites, tr("Ulubione", "Favourites")), (Which::Downloads, tr("Pobrane", "Downloads"))];
        if which == Which::Settings { draw::label(&painter, pos2(x, head.center().y + 2.0), Align2::LEFT_CENTER, title, draw::bold(22.0), a(p.content, al), 400.0); }
        else {
            for (w, name) in sides {
                let on = w == which;
                let g = draw::line(&painter, name, if on { draw::bold(20.0) } else { draw::semi(16.0) }, a(if on { p.content } else { p.secondary }, al), 220.0);
                let q = Rect::from_min_size(pos2(x, head.top()), vec2(g.size().x + 18.0, head.height()));
                draw::put(&painter, g, pos2(x, head.center().y + 2.0), Align2::LEFT_CENTER);
                if ui.interact(q, ui.scope_id().with(("side", name)), Sense::click()).clicked() && !on { let s = self.panels.s; self.panels.open(w); self.panels.s = s; }
                x += q.width();
            }
        }
        let cross = Rect::from_center_size(pos2(head.right() - 36.0, head.center().y + 2.0), Vec2::splat(36.0));
        let q = ui.interact(cross, ui.scope_id().with("panel x"), Sense::click());
        crate::bar::button(&painter, cross, icon::X, 17.0, a(p.content, al), a(if q.hovered() { p.chip } else { p.hover }, al));
        if q.clicked() { self.panels.shut(); }

        let mut view = Rect::from_min_max(pos2(r.left() + 16.0, head.bottom()), pos2(r.right() - 16.0, r.bottom() - 1.0 - if phone { self.insets.1 } else { 0.0 }));
        if which == Which::Settings { self.settings(ui, view, al); return; }

        if matches!(which, Which::History | Which::Favorites) {
            let f = Rect::from_min_size(view.min + vec2(4.0, 0.0), vec2(view.width() - 8.0, 42.0));
            painter.rect_filled(f, draw::radius(21.0), a(p.chip, al));
            draw::glyph(&painter, pos2(f.left() + 22.0, f.center().y), icon::MAGNIFYING_GLASS, 17.0, a(p.secondary, al));
            let mut t = std::mem::take(&mut self.panels.search);
            let resp = ui.put(Rect::from_min_max(f.min + vec2(42.0, 0.0), f.max - vec2(16.0, 0.0)), egui::TextEdit::singleline(&mut t).id(Id::unique("panel search")).frame(egui::Frame::NONE).font(draw::text(15.0)).hint_text(tr("Szukaj", "Search")).desired_width(f32::INFINITY).align(Align2::LEFT_CENTER));
            self.panels.search = t;
            if self.panels.fresh && self.panels.open && !phone { resp.request_focus(); }
            view.min.y = f.bottom() + 10.0;
        }
        self.panels.fresh = false;

        let clip = painter.with_clip_rect(view);
        let mut l = List { ui, p: clip, view, y: view.top() - self.panels.scroll.at, alpha: al, live: self.panels.open, i: 0 };
        let top = l.y;
        let todo = match which { Which::History => self.history_list(&mut l), Which::Downloads => self.download_list(&mut l), _ => self.favorite_list(&mut l) };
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

    fn nothing(&self, l: &List, g: &str, title: &str) {
        let c = l.view.center() - vec2(0.0, 30.0);
        draw::glyph(&l.p, c, g, 46.0, a(self.p.secondary, 0.6 * l.alpha));
        draw::label(&l.p, c + vec2(0.0, 48.0), Align2::CENTER_CENTER, title, draw::semi(16.0), a(self.p.secondary, l.alpha), l.view.width());
    }

    /// A button that wants to be pressed twice.
    fn twice(&mut self, l: &mut List, name: &'static str, what: &str) -> bool {
        let Some(r) = l.row(46.0) else { return false };
        let p = self.p;
        let armed = self.panels.sure.is_some_and(|(n, t)| n == name && self.time - t < 4.0);
        let text = if armed { tr("Na pewno? Kliknij jeszcze raz", "Sure? Press once more") } else { what };
        let g = draw::line(&l.p, text, draw::semi(13.5), a(if armed { Color32::WHITE } else { p.danger }, l.alpha), 320.0);
        let b = Rect::from_min_size(pos2(r.right() - g.size().x - 36.0, r.top() + 6.0), vec2(g.size().x + 28.0, 32.0));
        let q = l.click(b, name);
        l.p.rect_filled(b, draw::radius(16.0), a(if armed { p.danger } else { a(p.danger, if q.hovered() { 0.20 } else { 0.11 }) }, l.alpha));
        draw::put(&l.p, g, b.center(), Align2::CENTER_CENTER);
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
    fn section(&self, l: &mut List, name: &str) {
        if let Some(r) = l.row(38.0) { draw::label(&l.p, pos2(r.left() + 12.0, r.bottom() - 14.0), Align2::LEFT_CENTER, name, draw::semi(12.5), a(self.p.ink, l.alpha), r.width()); }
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

    fn settings(&mut self, ui: &mut Ui, view: Rect, al: f32) {
        let p = self.p;
        let painter = ui.painter().clone();
        let mut pages = vec![(icon::PAINT_BRUSH, tr("Wygląd", "Look")), (icon::MAGNIFYING_GLASS, tr("Szukanie", "Search")), (icon::SHIELD_CHECK, tr("Prywatność", "Privacy")), (icon::BROWSER, tr("Strony", "Pages")), (icon::INFO, tr("O Froście", "About Frost"))];
        let phone = self.form == Form::Phone;
        if !phone { pages.insert(4, (icon::KEYBOARD, tr("Skróty", "Shortcuts"))); }
        let cur = self.panels.page.min(pages.len() - 1);
        let mut list = view;
        if phone { list.min.y += 52.0; } else { list.min.x += 196.0; }
        for (i, (g, name)) in pages.iter().enumerate() {
            let r = if phone { let w = view.width() / pages.len() as f32; Rect::from_min_size(view.min + vec2(w * i as f32, 0.0), vec2(w, 44.0)) } else { Rect::from_min_size(view.min + vec2(0.0, i as f32 * 46.0), vec2(180.0, 44.0)) };
            let q = ui.interact(r, ui.scope_id().with(("page", i)), Sense::click());
            let on = i == cur;
            if on || q.hovered() { painter.rect_filled(r, draw::radius(16.0), a(if on { a(p.accent, 0.15) } else { p.hover }, al)); }
            let c = a(if on { p.ink } else { p.content }, al);
            if phone { draw::glyph(&painter, r.center(), g, 21.0, c); } else {
                draw::glyph(&painter, pos2(r.left() + 24.0, r.center().y), g, 19.0, c);
                draw::label(&painter, pos2(r.left() + 46.0, r.center().y), Align2::LEFT_CENTER, name, draw::semi(14.5), c, 126.0);
            }
            if q.clicked() && !on { self.panels.page = i; self.panels.scroll = Scroll::new(); self.panels.sure = None; }
        }
        let mut l = List { ui, p: painter.with_clip_rect(list), view: list, y: list.top() - self.panels.scroll.at, alpha: al, live: self.panels.open, i: 100 * cur };
        let top = l.y;
        let mut pr = self.store.prefs.clone();
        let was = pr.clone();
        match cur {
            0 => {
                self.pick(&mut l, tr("Motyw", "Theme"), &mut pr.theme, &[(ThemeMode::System, tr("Systemowy", "System")), (ThemeMode::Light, tr("Jasny", "Light")), (ThemeMode::Dark, tr("Ciemny", "Dark"))]);
                self.accents(&mut l, &mut pr.accent);
                self.pick(&mut l, tr("Wielkość paska", "Size of the bar"), &mut pr.bar, &[(BarSize::Small, tr("Mały", "Small")), (BarSize::Normal, tr("Normalny", "Normal")), (BarSize::Large, tr("Duży", "Large"))]);
                if self.can_clear { self.pick(&mut l, tr("Przezroczystość okna", "See-through window"), &mut pr.clear, &[(Clear::Off, tr("Brak", "Off")), (Clear::Soft, tr("Lekka", "Soft")), (Clear::Strong, tr("Mocna", "Strong"))]); }
                if !phone { self.flip(&mut l, tr("Pasek na stronie", "The bar lies on the page"), tr("Strona sięga pod pasek, a on chowa się przy przewijaniu", "The page goes on under the bar, which hides while you scroll"), &mut pr.float_bar); }
                else { self.flip(&mut l, tr("Chowaj pasek przy przewijaniu", "Hide the bar while scrolling"), tr("Wlewa się do plusa i wraca, gdy przewiniesz w górę", "It pours into the plus and comes back when you scroll up"), &mut pr.hide_on_scroll); }
                self.flip(&mut l, tr("Powitanie na ekranie startowym", "Greeting on the start screen"), "", &mut pr.greeting);
                self.flip(&mut l, tr("Mniej ruchu", "Less motion"), tr("Bez płynów i sprężyn", "No liquid, no springs"), &mut pr.reduce_motion);
                self.pick(&mut l, tr("Język", "Language"), &mut pr.language, &[(Language::System, tr("Systemowy", "System")), (Language::Polish, "Polski"), (Language::English, "English")]);
            }
            1 => {
                self.pick(&mut l, tr("Wyszukiwarka", "Search engine"), &mut pr.engine, &Engine::ALL.map(|e| (e, e.label())));
                self.flip(&mut l, tr("Podpowiedzi z wyszukiwarki", "Suggestions from the search engine"), tr("To, co piszesz, trafia do niej na bieżąco. Nigdy z prywatnych kart", "What you type is sent to it as you go. Never from private tabs"), &mut pr.suggestions);
                self.section(&mut l, tr("SKRÓTY W PASKU", "SHORTCUTS IN THE BAR"));
                for (k, name, _) in urls::SHORTCUTS {
                    if let Some(r) = l.row(32.0) {
                        draw::label(&l.p, pos2(r.left() + 12.0, r.center().y), Align2::LEFT_CENTER, &format!("!{k}"), draw::bold(13.5), a(p.ink, al), 60.0);
                        draw::label(&l.p, pos2(r.left() + 62.0, r.center().y), Align2::LEFT_CENTER, name, draw::text(14.0), a(p.content, al), 300.0);
                    }
                }
            }
            2 => {
                self.flip(&mut l, tr("Blokuj reklamy i śledzenie", "Block ads and trackers"), tr("Listy EasyList, EasyPrivacy i uBlock Origin", "Lists from EasyList, EasyPrivacy and uBlock Origin"), &mut pr.block_ads);
                self.flip(&mut l, tr("Blokuj wyskakujące okna", "Block pop-ups"), tr("Okna, których nikt nie kliknął", "Windows that nobody clicked for"), &mut pr.block_popups);
                self.flip(&mut l, tr("Odrzucaj ciasteczka za mnie", "Refuse cookies for me"), tr("Klika „odrzuć” w popularnych okienkach zgody", "Presses “reject” in common cookie notices"), &mut pr.refuse_cookies);
                self.flip(&mut l, tr("Czyść linki", "Clean links"), tr("Usuwa z adresów ogony śledzące, np. fbclid i utm", "Removes tracking tails such as fbclid and utm"), &mut pr.clean_links);
                self.flip(&mut l, tr("Zapisuj historię", "Keep history"), "", &mut pr.keep_history);
                self.flip(&mut l, tr("Proponuj zapisanie haseł", "Offer to save passwords"), tr("Hasła zostają na tym urządzeniu", "Passwords stay on this device"), &mut pr.save_passwords);
                if self.twice(&mut l, "permits", tr("Zapomnij zgody dla stron", "Forget site permissions")) { self.store.forget_permits(); self.cmds.push(Cmd::ForgetPermits); self.popups.toast(icon::CHECK, tr("Gotowe", "Done")); }
                if self.twice(&mut l, "all", tr("Wyczyść ciasteczka, pamięć podręczną i historię", "Clear cookies, cache and history")) { self.store.forget_history(); self.icons.clear(); self.cmds.push(Cmd::ForgetBrowsing); self.popups.toast(icon::BROOM, tr("Wyczyszczono", "Cleared")); }
            }
            3 => {
                self.flip(&mut l, tr("Otwieraj karty z ostatniego razu", "Open the tabs from last time"), "", &mut pr.restore);
                self.flip(&mut l, tr("Ciemne strony", "Dark pages"), tr("Przy ciemnym motywie przyciemnia strony, które same tego nie potrafią", "With the dark theme, darkens pages that can't do it themselves"), &mut pr.dark_pages);
                self.flip(&mut l, tr("Pytaj, gdzie zapisać pliki", "Ask where to save files"), "", &mut pr.ask_where);
                if self.form == Form::Desktop && self.button_row(&mut l, tr("Domyślna przeglądarka", "Default browser"), tr("Linki z innych programów otworzą się w Froście", "Links from other programs open in Frost"), tr("Ustaw", "Set")) { self.cmds.push(Cmd::MakeDefault); }
            }
            4 if !phone => for (name, all) in crate::dock::shortcuts() {
                self.section(&mut l, name);
                for (k, what) in all {
                    let Some(r) = l.row(36.0) else { continue };
                    draw::label(&l.p, pos2(r.left() + 12.0, r.center().y), Align2::LEFT_CENTER, what, draw::text(14.0), a(p.content, al), r.width() - 170.0);
                    crate::dock::keys(&l.p, pos2(r.right() - 12.0, r.center().y), k, p, al);
                }
            },
            _ => {
                if let Some(r) = l.row(150.0) {
                    let c = pos2(r.center().x, r.top() + 52.0);
                    logo(&l.p, Rect::from_center_size(c, Vec2::splat(76.0)), al);
                    draw::label(&l.p, c + vec2(0.0, 60.0), Align2::CENTER_CENTER, "Frost", draw::bold(22.0), a(p.content, al), 300.0);
                    draw::label(&l.p, c + vec2(0.0, 84.0), Align2::CENTER_CENTER, &format!("{} {}", tr("wersja", "version"), self.version), draw::text(13.0), a(p.secondary, al), 300.0);
                }
                let n = self.store.history.len();
                if let Some(r) = l.row(40.0) { draw::label(&l.p, r.center(), Align2::CENTER_CENTER, &format!("{} {}", n, count(n, tr("strona w historii", "page in history"), tr("strony w historii", "pages in history"), tr("stron w historii", "pages in history"))), draw::text(13.0), a(p.secondary, al), 300.0); }
                if self.button_row(&mut l, tr("Kod źródłowy", "Source code"), "github.com/Veilxz211/FrostBrowser", tr("Otwórz", "Open")) { self.panels.shut(); self.open("https://github.com/Veilxz211/FrostBrowser", false, false); }
                if self.button_row(&mut l, tr("Licencje", "Licences"), tr("Frost: MIT. Inter: OFL. Ikony Phosphor i egui: MIT. adblock-rust: MPL 2.0", "Frost: MIT. Inter: OFL. Phosphor icons and egui: MIT. adblock-rust: MPL 2.0"), "MIT") { self.panels.shut(); self.open("https://github.com/Veilxz211/FrostBrowser/blob/main/LICENSE", false, false); }
            }
        }
        let most = l.y - top + 20.0 - list.height();
        let mut sc = std::mem::replace(&mut self.panels.scroll, Scroll::new());
        sc.run(ui, list, "settings list", most, self.dt, &mut self.moving, false);
        self.panels.scroll = sc;
        if pr != was { self.store.prefs = pr; self.prefs_changed(); self.moving = true; }
    }

    fn words(&self, l: &List, r: Rect, title: &str, sub: &str, room: f32) {
        let p = self.p;
        let dy = if sub.is_empty() { 0.0 } else { 9.5 };
        draw::label(&l.p, pos2(r.left() + 12.0, r.center().y - dy), Align2::LEFT_CENTER, title, draw::semi(14.5), a(p.content, l.alpha), r.width() - room);
        if !sub.is_empty() { draw::label(&l.p, pos2(r.left() + 12.0, r.center().y + 10.5), Align2::LEFT_CENTER, sub, draw::text(12.5), a(p.secondary, l.alpha), r.width() - room); }
    }
    fn flip(&mut self, l: &mut List, title: &str, sub: &str, v: &mut bool) {
        let Some(r) = l.row(58.0) else { return };
        let q = l.click(r, ("flip", l.i));
        if q.hovered() { l.p.rect_filled(r.shrink2(vec2(0.0, 1.0)), draw::radius(16.0), a(self.p.hover, l.alpha)); }
        self.words(l, r, title, sub, 86.0);
        switch(&l.p, pos2(r.right() - 34.0, r.center().y), *v, self.p, l.alpha);
        if q.clicked() { *v = !*v; self.cmds.push(Cmd::Tick(0.5)); }
    }
    fn button_row(&mut self, l: &mut List, title: &str, sub: &str, what: &str) -> bool {
        let Some(r) = l.row(60.0) else { return false };
        self.words(l, r, title, sub, 130.0);
        let g = draw::line(&l.p, what, draw::semi(13.5), a(self.p.ink, l.alpha), 100.0);
        let b = Rect::from_center_size(pos2(r.right() - 12.0 - (g.size().x + 30.0) / 2.0, r.center().y), vec2(g.size().x + 30.0, 34.0));
        let q = l.click(b, ("button", l.i));
        l.p.rect_filled(b, draw::radius(17.0), a(self.p.accent, if q.hovered() { 0.24 } else { 0.15 } * l.alpha));
        draw::put(&l.p, g, b.center(), Align2::CENTER_CENTER);
        q.clicked()
    }
    /// One of a few: pills that wrap when there are many.
    fn pick<T: Copy + PartialEq>(&mut self, l: &mut List, title: &str, v: &mut T, all: &[(T, &str)]) {
        let p = self.p;
        if let Some(r) = l.row(36.0) { draw::label(&l.p, pos2(r.left() + 12.0, r.bottom() - 13.0), Align2::LEFT_CENTER, title, draw::semi(14.5), a(p.content, l.alpha), r.width()); }
        let (mut x, mut row) = (0.0, l.row(42.0));
        for (i, (t, name)) in all.iter().enumerate() {
            let g = draw::line(&l.p, name, draw::semi(13.5), Color32::PLACEHOLDER, 200.0);
            let w = g.size().x + 30.0;
            if x + w > l.view.width() - 20.0 { x = 0.0; row = l.row(42.0); }
            if let Some(r) = row {
                let b = Rect::from_min_size(pos2(r.left() + 10.0 + x, r.top() + 4.0), vec2(w, 34.0));
                let on = *t == *v;
                let q = l.click(b, ("pick", title, i));
                if on { draw::gradient(&l.p, b, 17.0, a(p.accent2, l.alpha), a(p.accent, l.alpha)); } else { l.p.rect_filled(b, draw::radius(17.0), a(p.chip, if q.hovered() { 1.0 } else { 0.8 } * l.alpha)); }
                l.p.galley_with_override_text_color(Align2::CENTER_CENTER.anchor_size(b.center(), g.size()).min, g, a(if on { Color32::WHITE } else { p.content }, l.alpha));
                if q.clicked() { *v = *t; self.cmds.push(Cmd::Tick(0.5)); }
            }
            x += w + 8.0;
        }
        l.y += 6.0;
    }
    fn accents(&mut self, l: &mut List, v: &mut Accent) {
        let p = self.p;
        if let Some(r) = l.row(36.0) { draw::label(&l.p, pos2(r.left() + 12.0, r.bottom() - 13.0), Align2::LEFT_CENTER, tr("Kolor", "Colour"), draw::semi(14.5), a(p.content, l.alpha), r.width()); }
        let Some(r) = l.row(54.0) else { return };
        for (i, c) in Accent::ALL.into_iter().enumerate() {
            let at = pos2(r.left() + 32.0 + i as f32 * 50.0, r.center().y);
            let b = Rect::from_center_size(at, Vec2::splat(34.0));
            let q = l.click(b.expand(6.0), ("accent", i));
            let (c1, c2) = c.colors();
            draw::gradient(&l.p, if q.hovered() { b.expand(1.5) } else { b }, 18.0, a(c2, l.alpha), a(c1, l.alpha));
            if c == *v { l.p.circle_stroke(at, 21.5, Stroke::new(2.2, a(p.ink, l.alpha))); }
            if q.clicked() { *v = c; self.cmds.push(Cmd::Tick(0.5)); }
        }
    }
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
