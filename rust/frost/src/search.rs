//! The search field that grows out of the bar, with answers above it.
use crate::{app::{Cmd, Form, Frost, TabId}, draw::{self, icon}, i18n::tr, math::{Spring, lerp, lerp_rect, ramp}, theme::{a, mix}, urls};
use egui::{Align2, Id, Key, Rect, Sense, Ui, Vec2, pos2, vec2};

#[derive(Clone, Debug, PartialEq)]
enum Hit { Go(String), Search(String), Word(String), Jump(TabId), Page { url: String, title: String, liked: bool }, Sum(String), Short(&'static str, String) }

pub(crate) struct Search {
    s: Spring,
    open: bool,
    fresh: bool,
    text: String,
    asked: String,
    /// Opens a new tab; otherwise the current one goes there.
    new_tab: bool,
    pub private: bool,
    pub suggestions: Vec<String>,
    pub stale: bool,
    hits: Vec<Hit>,
    at: usize,
    moved: bool,
    height: Spring,
    /// What was typed, without the rest of an address that Frost added.
    typed: String,
    /// The field it unfolds from, when that isn't the address on the bar.
    pub from: Option<Rect>,
}

impl Search {
    pub fn new() -> Self {
        Search { s: Spring::new(0.0, 0.82, 330.0), open: false, fresh: false, text: String::new(), asked: String::new(), new_tab: false, private: false, suggestions: vec![], stale: false, hits: vec![], at: 0, moved: false, height: Spring::new(0.0, 0.9, 420.0), typed: String::new(), from: None }
    }
    pub fn amount(&self) -> f32 { self.s.x.clamp(0.0, 1.0) }
    pub fn is_open(&self) -> bool { self.open }
    pub fn open(&mut self, new_tab: bool, private: bool, text: &str) {
        self.open = true; self.fresh = true; self.new_tab = new_tab; self.private = private;
        self.text = text.into(); self.asked = text.into(); self.suggestions.clear(); self.stale = true; self.at = 0; self.moved = false; self.typed = text.into(); self.from = None;
        self.s.go(1.0);
    }
    pub fn shut(&mut self) { self.open = false; self.s.go(0.0); }
}

const ROW: f32 = 46.0;

impl Frost {
    fn answers(&mut self) {
        let edited = self.search.text != self.search.asked;
        let t = self.search.typed.trim().to_owned();
        // the rest of a well-known address may be there already
        let whole = self.search.text.trim().to_owned();
        let mut v: Vec<Hit> = vec![];
        if t.is_empty() || (!edited && !self.search.new_tab) {
            // nothing typed yet: what was open lately
            for h in self.store.history.iter().rev().filter(|h| !self.current().is_some_and(|c| c.url == h.url)).take(5) { v.push(Hit::Page { url: h.url.clone(), title: h.title.clone(), liked: self.store.is_favorite(&h.url) }); }
        } else {
            if let Some((name, url)) = urls::shortcut_of(&t) { v.push(Hit::Short(name, url)); }
            else if whole.len() > t.len() && let Some(u) = urls::address_of(&whole) { v.push(Hit::Go(u)); v.push(Hit::Search(t.clone())); }
            else if let Some(u) = urls::address_of(&t) { v.push(Hit::Go(u)); v.push(Hit::Search(t.clone())); }
            else { v.push(Hit::Search(t.clone())); }
            if let Some(s) = urls::sum(&t) { v.insert(0, Hit::Sum(s)); }
            let low = t.to_lowercase();
            for x in self.tabs.iter().filter(|x| x.private == self.search.private && Some(x.id) != self.selected && (x.title.to_lowercase().contains(&low) || x.host().contains(&low))).take(2) { v.push(Hit::Jump(x.id)); }
            for f in self.store.favorites.iter().filter(|f| f.title.to_lowercase().contains(&low) || f.url.to_lowercase().contains(&low)).take(2) { v.push(Hit::Page { url: f.url.clone(), title: f.title.clone(), liked: true }); }
            for h in self.store.look_up(&t, 4) { if !v.iter().any(|x| matches!(x, Hit::Page { url, .. } if *url == h.url)) { v.push(Hit::Page { url: h.url.clone(), title: h.title.clone(), liked: false }); } }
            for w in self.search.suggestions.iter().filter(|w| w.to_lowercase() != low).take(5) { v.push(Hit::Word(w.clone())); }
            v.truncate(8);
        }
        self.search.hits = v;
    }

    /// The field on a computer that becomes the search.
    fn unfolds_from(&self) -> Rect {
        let r = self.search.from.unwrap_or(self.dock_address());
        if r.width() > 20.0 && r.height() > 20.0 && self.screen.contains(r.center()) && !self.fullscreen { return r; }
        // a page over the whole screen has no bar
        Rect::from_center_size(pos2(self.screen.center().x, self.screen.top() + 36.0), vec2(640.0_f32.min(self.screen.width() - 40.0), 40.0))
    }
    /// The end of the address of a page known well that begins like this.
    fn rest_of(&self, t: &str) -> Option<String> {
        if self.form != Form::Desktop || self.search.private || t.chars().count() < 2 || t.contains(char::is_whitespace) || t.contains('/') { return None; }
        let low = t.to_lowercase();
        let host = |u: &str| urls::host(u).trim_start_matches("www.").to_owned();
        let mine = self.store.pins.iter().map(|p| host(&p.url)).chain(self.store.favorites.iter().map(|f| host(&f.url)));
        // a short word is more often looked for than meant as the beginning of an address
        let often = self.store.look_up(&low, 6).into_iter().filter(|v| v.times > 4 && low.chars().count() > 3).map(|v| host(&v.url));
        mine.chain(often).find(|h| h.len() > low.len() && h.starts_with(&low)).map(|h| h[low.len()..].to_owned())
    }

    pub(crate) fn search_panel(&mut self, ui: &mut Ui) {
        let mut s = self.search.s;
        let desktop = self.form == Form::Desktop;
        // on a computer it unfolds from the address, quickly and without a bounce
        if desktop { s.tune(1.0, 760.0); }
        self.run(&mut s);
        let k = s.x;
        self.search.s = s;
        if s.x < 0.004 && !self.search.open { return; }
        let o = k.clamp(0.0, 1.0);
        let p = if self.search.private { crate::theme::Palette::private() } else { self.p };
        // on a phone it opens out of the bar
        let from = if desktop { self.unfolds_from() } else { self.geo().cap };
        let painter = ui.painter().clone();
        if !desktop { painter.rect_filled(self.screen, 0.0, a(egui::Color32::BLACK, if p.dark { 0.46 } else { 0.26 } * o)); }
        if self.search.open {
            self.hits.push(self.screen);
            self.keyboard = true;
            if ui.interact(self.screen, ui.scope_id().with("search scrim"), Sense::click()).clicked() { self.search.shut(); }
        }
        if self.search.stale { self.search.stale = false; self.answers(); if !self.search.moved { self.search.at = 0; } }
        let n = self.search.hits.len();
        let row_h = if desktop { 42.0 } else { ROW };
        let field_h = if desktop { from.height() + 8.0 } else { from.height() };
        // it stands on the bar when that lies at the bottom
        let down = desktop && from.center().y < self.screen.center().y + 80.0;
        let want = n as f32 * row_h + if n > 0 { 14.0 } else { 0.0 };
        let mut h = self.search.height;
        if desktop { h.tune(1.0, 900.0); }
        if self.search.fresh { h.set(want); } else { h.go(want); }
        self.run(&mut h);
        self.search.height = h;
        let w = if self.form == Form::Phone { self.screen.width() - 24.0 } else { (self.screen.width() - 48.0).min(720.0) };
        let full = if desktop {
            // the field stays where the address is, and only gets a little bigger
            let w = (from.width() + 12.0).max(560.0).min(self.screen.width() - 16.0);
            let left = (from.center().x - w / 2.0).clamp(self.screen.left() + 8.0, self.screen.right() - 8.0 - w);
            let (top, low) = (from.top() - 4.0, from.bottom() + 4.0);
            if down { Rect::from_min_max(pos2(left, top), pos2(left + w, (low + h.x).min(self.screen.bottom() - 8.0))) } else { Rect::from_min_max(pos2(left, (top - h.x).max(self.screen.top() + 8.0)), pos2(left + w, low)) }
        } else {
            let (low, mid) = (from.bottom(), self.screen.center().x);
            Rect::from_min_max(pos2(mid - w / 2.0, (low - field_h - h.x).max(self.area.top() + 8.0)), pos2(mid + w / 2.0, low))
        };
        let mut r = lerp_rect(from, full, o);
        if k > 1.0 && !desktop { r.min.y -= (k - 1.0) * 60.0; }
        let rad = if desktop { let r = self.store.prefs.tab_round.max(4.0).min(from.height() / 2.0); lerp(r, (r + 4.0).min(24.0), o) } else { lerp(from.height() / 2.0, 26.0, o) };
        let alpha = ramp(o, 0.0, if desktop { 0.35 } else { 0.20 });
        draw::lift(&painter, r, rad, p.dark, alpha);
        draw::panel(&painter, r, rad, a(p.pop, alpha), a(p.outline, alpha));
        if desktop {
            // a light that rests while somebody types; it starts to run once the page is on its way
            let glow = |k: f32| mix(p.accent, p.accent2, 0.5 + 0.5 * (std::f32::consts::TAU * 2.0 * k).cos());
            let far = 14.0;
            draw::rim(&painter, r, rad, &[(0.0, 1.0), (far * 0.25, 0.45), (far * 0.6, 0.14), (far, 0.0)], |k| a(glow(k), 0.42 * o));
            draw::rim(&painter, r, rad, &[(-1.7, 0.0), (-1.0, 1.0), (0.2, 1.0), (0.9, 0.0)], |k| a(glow(k), 0.85 * o));
        }
        let clip = painter.with_clip_rect(r);
        let inside = ramp(o, 0.35, 0.9);

        // ---- the field: where the bar was, or on a computer on top of its answers
        let field = if desktop && down { Rect::from_min_size(r.min, vec2(r.width(), field_h.min(r.height()))) } else { Rect::from_min_max(pos2(r.left(), r.bottom() - field_h), r.max) };
        // the words begin where those of the address do
        let (gx, tx, fs) = if desktop { (26.0, 42.0, if from.height() > 50.0 { 16.0 } else { 14.5 }) } else { (30.0, 52.0, 17.0) };
        draw::glyph(&clip, pos2(field.left() + gx, field.center().y), if self.search.private { icon::DETECTIVE } else { icon::MAGNIFYING_GLASS }, if desktop { fs + 1.5 } else { 20.0 }, a(p.ink, ramp(o, 0.3, 0.7)));
        if n > 0 { clip.hline(field.left() + 18.0..=field.right() - 18.0, if down { field.bottom() } else { field.top() }, egui::Stroke::new(1.0, a(p.outline, inside))); }
        let id = Id::unique("frost search");
        let mut run = None;
        if self.search.open {
            let (mut up, mut down, mut enter, mut alt) = (false, false, false, false);
            ui.input_mut(|i| {
                up = i.consume_key(egui::Modifiers::NONE, Key::ArrowUp);
                down = i.consume_key(egui::Modifiers::NONE, Key::ArrowDown);
                alt = i.modifiers.alt;
                enter = i.key_pressed(Key::Enter);
            });
            // up goes further away from a field at the bottom
            if n > 0 && (up || down) {
                let cur = self.search.at as i32 + if up != down { 1 } else { -1 };
                self.search.at = cur.rem_euclid(n as i32) as usize;
                self.search.moved = true;
            }
            let before = self.search.text.clone();
            let hint = if self.search.private { tr("Szukaj prywatnie", "Search privately") } else { tr("Szukaj lub wpisz adres", "Search or type an address") };
            let mut text = std::mem::take(&mut self.search.text);
            let edit = egui::TextEdit::singleline(&mut text).id(id).frame(egui::Frame::NONE).font(draw::text(fs)).text_color(p.content).hint_text(egui::RichText::new(hint).color(p.secondary).font(draw::text(fs))).desired_width(f32::INFINITY).align(Align2::LEFT_CENTER).lock_focus(true);
            let place = Rect::from_min_max(field.min + vec2(tx, 0.0), field.max - vec2(56.0, 0.0));
            let resp = ui.put(place, edit);
            self.search.text = text;
            if self.search.fresh {
                self.search.fresh = false;
                resp.request_focus();
                if !self.search.text.is_empty() {
                    let mut st = egui::TextEdit::load_state(ui.ctx(), id).unwrap_or_default();
                    st.cursor.set_char_range(Some(egui::text::CCursorRange::two(egui::text::CCursor::new(0), egui::text::CCursor::new(self.search.text.chars().count()))));
                    st.store(ui.ctx(), id);
                }
            } else if !resp.has_focus() && !enter { resp.request_focus(); }
            if self.search.text != before {
                self.search.stale = true;
                self.search.moved = false;
                let t = self.search.text.clone();
                // only what is typed on at the end is finished, never what was just deleted
                let on = t.len() > self.search.typed.len() && t.starts_with(&self.search.typed);
                self.search.typed = t.clone();
                if on && let Some(rest) = self.rest_of(&t) {
                    let from = t.chars().count();
                    self.search.text.push_str(&rest);
                    let mut st = egui::TextEdit::load_state(ui.ctx(), id).unwrap_or_default();
                    // chosen, so that the next letter takes its place
                    st.cursor.set_char_range(Some(egui::text::CCursorRange::two(egui::text::CCursor::new(from + rest.chars().count()), egui::text::CCursor::new(from))));
                    st.store(ui.ctx(), id);
                }
                if t.trim().is_empty() { self.search.suggestions.clear(); }
                self.ask_suggestions(&t);
                self.moving = true;
            }
            if !self.search.text.is_empty() {
                let x = Rect::from_center_size(pos2(field.right() - 30.0, field.center().y), Vec2::splat(34.0));
                let q = ui.interact(x, ui.scope_id().with("clear"), Sense::click());
                crate::bar::button(&clip, x, icon::X, 16.0, p.secondary, if q.hovered() { p.hover } else { egui::Color32::TRANSPARENT });
                if q.clicked() { self.search.text.clear(); self.search.typed.clear(); self.search.suggestions.clear(); self.search.stale = true; resp.request_focus(); }
            }
            if enter {
                if self.search.stale { self.answers(); }
                run = if self.search.text.trim().is_empty() && !self.search.moved { None }
                    else if !self.search.moved { Some((Hit::Go(urls::from_input(&self.search.text, self.store.prefs.engine)), alt)) }
                    else { self.search.hits.get(self.search.at).cloned().map(|h| (h, alt)) };
                if run.is_none() { self.search.shut(); }
            }
        } else {
            let t = if self.search.text.is_empty() { String::new() } else { self.search.text.clone() };
            draw::label(&clip, pos2(field.left() + tx, field.center().y), Align2::LEFT_CENTER, &t, draw::text(fs), a(p.content, if desktop { ramp(o, 0.05, 0.35) } else { ramp(o, 0.55, 0.95) }), field.width() - 110.0);
        }

        // ---- the answers, the best one next to the field
        let hits = self.search.hits.clone();
        for (i, hit) in hits.iter().enumerate() {
            let e = if desktop { ramp(o, 0.35, 0.95) } else { ramp(o, 0.30 + 0.06 * i as f32, 0.62 + 0.05 * i as f32) };
            let y = if down { field.bottom() + 7.0 + i as f32 * row_h } else if desktop { field.top() - 7.0 - (i + 1) as f32 * row_h } else { field.top() - 7.0 - (i + 1) as f32 * ROW + 14.0 * (1.0 - e) };
            let row = Rect::from_min_size(pos2(r.left() + 8.0, y), vec2(r.width() - 16.0, row_h));
            if !row.intersects(r) || e <= 0.0 { continue; }
            let q = ui.interact(row.intersect(r), ui.scope_id().with(("hit", i)), Sense::click());
            if q.hovered() && ui.input(|i| i.pointer.is_moving()) { self.search.at = i; self.search.moved = true; }
            let on = i == self.search.at && (self.search.moved || !self.search.text.trim().is_empty() && self.search.text != self.search.asked);
            let lit = ui.ctx().animate_bool_with_time(q.id.with("on"), on, 0.08);
            clip.rect_filled(row.shrink2(vec2(0.0, 1.5)), draw::radius(if desktop { 10.0 } else { 16.0 }), a(p.content, 0.075 * lit * e));
            let c = pos2(row.left() + 23.0, row.center().y);
            let (g, title, sub): (&str, String, String) = match hit {
                Hit::Go(u) => (icon::GLOBE, u.trim_start_matches("https://").trim_start_matches("http://").to_owned(), tr("Otwórz adres", "Open address").into()),
                Hit::Search(t) => (icon::MAGNIFYING_GLASS, t.clone(), self.store.prefs.engine.label().into()),
                Hit::Word(t) => (icon::MAGNIFYING_GLASS, t.clone(), String::new()),
                Hit::Short(name, _) => (icon::LIGHTNING, self.search.text.trim().split_once(' ').map_or("", |x| x.1).to_owned(), (*name).into()),
                Hit::Sum(s) => (icon::CALCULATOR, format!("= {s}"), tr("Kopiuj wynik", "Copy the result").into()),
                Hit::Jump(id) => ("", self.tab(*id).map(|t| t.name()).unwrap_or_default(), tr("Przejdź do karty", "Switch to tab").into()),
                Hit::Page { url, title, .. } => ("", if title.is_empty() { urls::host(url) } else { title.clone() }, urls::host(url)),
            };
            if g.is_empty() {
                let host = match hit { Hit::Jump(id) => self.tab(*id).map(|t| t.host()).unwrap_or_default(), Hit::Page { url, .. } => urls::host(url), _ => String::new() };
                let tex = self.icon(&ui.ctx().clone(), &host);
                draw::favicon(&clip, Rect::from_center_size(c, Vec2::splat(if desktop { 19.0 } else { 22.0 })), tex.as_ref(), &host, e);
            } else { draw::glyph(&clip, c, g, if desktop { 17.0 } else { 19.0 }, a(if on { p.content } else { p.secondary }, e)); }
            let end = draw::line(&clip, &sub, draw::text(12.5), a(if matches!(hit, Hit::Jump(_)) { p.ink } else { p.secondary }, e), row.width() * 0.36);
            let ew = end.size().x;
            draw::put(&clip, end, pos2(row.right() - 16.0, c.y), Align2::RIGHT_CENTER);
            let mut x = row.left() + 46.0;
            if matches!(hit, Hit::Page { liked: true, .. }) { draw::glyph_filled(&clip, pos2(x + 6.0, c.y), draw::fill::HEART, 13.0, a(egui::Color32::from_rgb(0xFF, 0x4D, 0x6D), e)); x += 19.0; }
            draw::label(&clip, pos2(x, c.y), Align2::LEFT_CENTER, &title, draw::text(if desktop { 14.0 } else { 15.0 }), a(p.content, e), row.right() - x - ew - 34.0);
            if q.clicked() { run = Some((hit.clone(), ui.input(|i| i.modifiers.command))); }
        }
        if let Some((hit, other)) = run { self.follow_hit(hit, other); }
    }

    fn follow_hit(&mut self, hit: Hit, other_tab: bool) {
        self.cmds.push(Cmd::Tick(0.6));
        let url = match hit {
            Hit::Go(u) | Hit::Page { url: u, .. } | Hit::Short(_, u) => u,
            Hit::Search(t) | Hit::Word(t) => self.store.prefs.engine.url(&t),
            Hit::Jump(id) => { self.search.shut(); self.over.shut(); self.turn_to(id); return; }
            Hit::Sum(s) => { self.search.shut(); self.cmds.push(Cmd::CopyText(s)); self.popups.toast(icon::CALCULATOR, tr("Skopiowano wynik", "Result copied")); return; }
        };
        let private = self.search.private;
        let fresh = self.search.new_tab || other_tab || self.selected.is_none() || private != self.private();
        self.search.shut();
        self.over.shut();
        if fresh { self.open(&url, private, false); } else { self.go(&url); }
    }
}
