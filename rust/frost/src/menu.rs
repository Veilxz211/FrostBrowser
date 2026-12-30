//! The menu that is cranked out of the "+" bubble.
use crate::{app::{Cmd, Form, Frost}, draw::{self, fill, icon}, i18n::tr, math::{Shot, Spring, pop_ease, ramp}, panels::Which, theme::{a, mix}};
use egui::{Align2, Color32, Rect, Sense, Ui, Vec2, pos2, vec2};

#[derive(Clone, Copy, PartialEq, Debug)]
pub(crate) enum Act { New, Private, Tabs, Like, History, Downloads, Favorites, Find, Tools, Settings, Main, Pdf, Print, Pip, Dark, Mute, Copy, Dev, Zoom, Undo, Keys, Phone, Send, Safe }

pub(crate) struct Crank { s: Spring, open: bool, held: bool, tools: bool, notch: i32, like: Shot, hover: [f32; 16] }

const PAD: f32 = 7.0;
const RULE: f32 = 11.0;

impl Crank {
    pub fn new() -> Self { Crank { s: Spring::new(0.0, 0.74, 330.0), open: false, held: false, tools: false, notch: 0, like: Shot::new(0.7), hover: [0.0; 16] } }
    pub fn is_open(&self) -> bool { self.open || self.held }
    pub fn amount(&self) -> f32 { self.s.x.clamp(0.0, 1.0) }
    pub fn open(&mut self) { self.tools = self.tools && self.s.x > 0.02; self.open = true; self.s.go(1.0); }
    pub fn shut(&mut self) { self.open = false; self.held = false; self.s.go(0.0); }
    pub fn toggle(&mut self) { if self.open { self.shut(); } else { self.open(); } }
    pub fn grab(&mut self) { self.held = true; self.tools = false; self.notch = 0; }
    pub fn pull(&mut self, v: f32, dt: f32, cmds: &mut Vec<Cmd>) {
        if !self.held { return; }
        let v = v.max(0.0);
        // past the end it gives a little
        self.s.hold(if v > 1.0 { 1.0 + 0.08 * (1.0 - (-(v - 1.0) * 3.0).exp()) } else { v }, dt);
        let n = (v.min(1.0) * 9.0) as i32;
        if n != self.notch { self.notch = n; cmds.push(Cmd::Tick(0.35)); }
    }
    pub fn release(&mut self) {
        if !self.held { return; }
        self.held = false;
        if self.s.x > 0.28 || self.s.v > 2.0 { self.open(); } else { self.shut(); }
    }
    pub fn liked(&mut self, on: bool) { if on { self.like.fire(); } }
}

struct Row { /// A line above sets it apart from the row before.
    rule: bool, act: Act, icon: &'static str, label: &'static str, key: &'static str, on: bool, enabled: bool, badge: Option<String> }

impl Frost {
    fn crank_rows(&self) -> Vec<Row> {
        let page = self.selected.is_some();
        let t = self.current();
        let r = |act, icon, label, key| Row { rule: false, act, icon, label, key, on: false, enabled: true, badge: None };
        if self.crank.tools {
            let mut v = vec![
                r(Act::Main, icon::CARET_LEFT, tr("Narzędzia strony", "Page tools"), ""),
                r(Act::Zoom, icon::MAGNIFYING_GLASS_PLUS, tr("Powiększenie", "Zoom"), ""),
                Row { on: t.is_some_and(|t| t.dark), ..r(Act::Dark, icon::MOON, tr("Ciemna strona", "Dark page"), "Alt N") },
                Row { on: t.is_some_and(|t| t.muted), ..r(Act::Mute, icon::SPEAKER_X, tr("Wycisz kartę", "Mute tab"), "Ctrl M") },
                r(Act::Pip, icon::PICTURE_IN_PICTURE, tr("Obraz w obrazie", "Picture in picture"), "Alt P"),
                r(Act::Copy, icon::LINK, tr("Kopiuj adres", "Copy address"), "Alt C"),
                r(Act::Send, icon::PAPER_PLANE_TILT, tr("Wyślij na telefon", "Send to the phone"), "Alt W"),
                r(Act::Pdf, icon::FILE_PDF, tr("Zapisz jako PDF", "Save as PDF"), ""),
                r(Act::Print, icon::PRINTER, tr("Drukuj", "Print"), "Ctrl P"),
            ];
            if self.form == Form::Phone { v.retain(|r| r.act != Act::Send); }
            if self.form == Form::Desktop { v.push(r(Act::Dev, icon::CODE, tr("Narzędzia programisty", "Developer tools"), "F12")); }
            return v;
        }
        let liked = t.is_some_and(|t| self.store.is_favorite(&t.url));
        let n = self.deck(self.private()).len();
        let mut v = vec![];
        if page {
            v.push(Row { on: liked, ..r(Act::Like, icon::HEART, if liked { tr("Ulubiona", "Favourite") } else { tr("Dodaj do ulubionych", "Add to favourites") }, "Ctrl D") });
            v.push(r(Act::Find, icon::FILE_MAGNIFYING_GLASS, tr("Znajdź na stronie", "Find in page"), "Ctrl F"));
            v.push(r(Act::Tools, icon::SLIDERS_HORIZONTAL, tr("Narzędzia strony", "Page tools"), "›"));
            if self.form == Form::Phone { v.push(Row { badge: Some(n.to_string()), ..r(Act::Tabs, icon::CARDS_THREE, tr("Wszystkie karty", "All tabs"), "") }); }
        } else if !self.closed.is_empty() {
            v.push(r(Act::Undo, icon::ARROW_U_UP_LEFT, tr("Przywróć zamkniętą", "Reopen closed tab"), "Ctrl ⇧ T"));
        }
        let desktop = self.form == Form::Desktop;
        let first = Row { rule: desktop && !v.is_empty(), ..r(Act::History, icon::CLOCK_COUNTER_CLOCKWISE, tr("Historia", "History"), "Ctrl H") };
        v.push(first);
        v.push(r(Act::Downloads, icon::DOWNLOAD_SIMPLE, tr("Pobrane", "Downloads"), "Ctrl J"));
        if desktop { v.push(r(Act::Safe, icon::KEY, tr("Hasła", "Passwords"), "Alt U")); v.push(r(Act::Phone, icon::DEVICE_MOBILE, tr("Telefon", "Phone"), "Alt T")); }
        let end = [r(Act::Private, icon::DETECTIVE, tr("Karta prywatna", "Private tab"), "Ctrl ⇧ N"), r(Act::New, icon::PLUS, tr("Nowa karta", "New tab"), "Ctrl T")];
        if desktop {
            // what is wanted most comes first
            v.splice(0..0, end.into_iter().rev());
            if let Some(r) = v.get_mut(2) { r.rule = true; }
            v.push(Row { rule: true, ..r(Act::Keys, icon::KEYBOARD, tr("Skróty klawiszowe", "Shortcuts"), "F1") });
        }
        v.push(r(Act::Settings, icon::GEAR_SIX, tr("Ustawienia", "Settings"), "Ctrl ,"));
        if !desktop { v.extend([r(Act::Private, icon::DETECTIVE, tr("Karta prywatna", "Private tab"), ""), r(Act::New, icon::PLUS, tr("Nowa karta", "New tab"), "")]); }
        v
    }
    fn crank_row(&self) -> f32 { if self.form == Form::Desktop { 36.0 } else { 44.0 } }
    pub(crate) fn crank_height(&self) -> f32 { let all = self.crank_rows(); all.len() as f32 * self.crank_row() + all.iter().filter(|r| r.rule).count() as f32 * RULE + 2.0 * PAD }

    /// Called with the popups, so it lies above everything of the page.
    pub(crate) fn crank_ui(&mut self, ui: &mut Ui) {
        let mut s = self.crank.s;
        let k = if self.crank.held { s.x } else { self.appear(ui, &mut s) };
        self.crank.s = s;
        if self.crank.like.step(self.dt) { self.moving = true; }
        if s.x < 0.004 && !self.crank.is_open() { self.crank.tools = false; return; }
        let p = self.p;
        let desktop = self.form == Form::Desktop;
        // it grows out of its button: up or down, to the left or to the right, wherever there is room
        let (from, near) = if desktop { (self.dock.more, 6.0) } else { let g = self.geo(); (Rect::from_min_max(pos2(g.plus.x - g.r, g.cap.top()), pos2(g.plus.x + g.r, g.cap.bottom())), 10.0) };
        let up = from.center().y > self.screen.center().y;
        let to_left = from.center().x > self.screen.center().x;
        let rows = self.crank_rows();
        let high = self.crank_row();
        let w = if desktop { 264.0 } else { 272.0f32.min(self.screen.width() - 32.0) };
        let h = self.crank_height();
        let foot = pos2(if to_left { from.right() } else { from.left() }, if up { from.top() - near } else { from.bottom() + near });
        if self.crank.open {
            self.hits.push(self.screen);
            if ui.interact(self.screen, ui.scope_id().with("crank scrim"), Sense::click_and_drag()).is_pointer_button_down_on() {
                // a press on the button itself is for the button
                let on_plus = ui.input(|i| i.pointer.interact_pos()).is_some_and(|q| from.contains(q));
                if !on_plus { self.crank.shut(); }
            }
        }
        let o = k.clamp(0.0, 1.0);
        let over = (k - 1.0).max(0.0);
        // it grows out of the bubble: narrow and low at first
        let width = w * (0.32 + 0.68 * ramp(o, 0.0, 0.45)) * (1.0 - over * 0.08);
        let height = (h * o * (1.0 + over * 0.25)).max(24.0);
        let r = Rect::from_two_pos(foot, pos2(if to_left { foot.x - width } else { foot.x + width }, if up { foot.y - height } else { foot.y + height }));
        let alpha = ramp(o, 0.0, 0.08);
        // presses on the menu stay with it: a row only listens to clicks, and the drag would go to what lies outside
        if self.crank.open { ui.interact(r, ui.scope_id().with("crank body"), Sense::click_and_drag()); }
        let painter = ui.painter().clone();
        let rad = if desktop { 16.0 } else { 24.0 };
        draw::lift(&painter, r, rad, p.dark, alpha);
        draw::panel(&painter, r, rad, a(p.pop, alpha), a(p.outline, alpha));
        let clip = painter.with_clip_rect(r.intersect(painter.clip_rect()));
        let n = rows.len();
        let mut chosen = None;
        let mut below = 0.0;
        for (i, row) in rows.iter().enumerate() {
            if row.rule { below += RULE; }
            // from the top of the menu, however it hangs
            let down = PAD + i as f32 * high + below;
            // the row next to the bubble jumps out first
            let from = if up { n - 1 - i } else { i } as f32 / n as f32;
            let e = ((o - from * 0.86) / (1.0 / n as f32 * 1.6)).clamp(0.0, 1.0);
            if e <= 0.0 { continue; }
            let pop = pop_ease(e);
            let place = Rect::from_min_size(pos2(if to_left { foot.x - w } else { foot.x } + PAD, if up { foot.y - h + down + (1.0 - pop) * 16.0 } else { foot.y + down - (1.0 - pop) * 16.0 }), vec2(w - 2.0 * PAD, high));
            if row.rule { clip.rect_filled(Rect::from_min_size(place.min + vec2(9.0, -RULE / 2.0), vec2(place.width() - 18.0, 1.0)), 0.0, a(p.outline, e)); }
            let resp = ui.interact(place.intersect(r), ui.scope_id().with(("crank", i, self.crank.tools)), Sense::click());
            let live = self.crank.open && s.x > 0.8;
            let v = crate::bar::ease(self.crank.hover[i.min(15)], if resp.hovered() && live { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
            self.crank.hover[i.min(15)] = v;
            if v > 0.0 { clip.rect_filled(place, draw::radius(if desktop { 10.0 } else { 16.0 }), a(p.hover, 1.3 * v)); }
            let c = if row.on { p.ink } else { p.content };
            let dot = pos2(place.left() + if desktop { 19.0 } else { 24.0 }, place.center().y);
            let like = self.crank.like.now();
            let beat = if row.act == Act::Like && self.crank.like.at < 1.0 && !desktop { 1.0 + 0.45 * (std::f32::consts::PI * like).sin() * (1.0 - like) } else { 1.0 };
            let size = if desktop { 17.5 } else { 20.0 } * (0.5 + 0.5 * pop) * beat;
            if row.act == Act::Like && row.on {
                draw::glyph_filled(&clip, dot, fill::HEART, size, a(Color32::from_rgb(0xFF, 0x4D, 0x6D), e));
                draw::splash(&painter, dot, 9.0, if self.crank.like.at < 1.0 && !desktop { like } else { 1.0 }, Color32::from_rgb(0xFF, 0x4D, 0x6D), Color32::from_rgb(0xFF, 0xA3, 0xB5), 7, 0.8);
            } else { draw::glyph(&clip, dot, row.icon, size, a(if desktop { mix(mix(p.secondary, p.content, 0.4), c, v) } else { mix(c, p.ink, v) }, e)); }
            let bold = row.act == Act::Main;
            draw::label(&clip, pos2(place.left() + if desktop { 40.0 } else { 48.0 }, place.center().y), Align2::LEFT_CENTER, row.label, if bold { draw::semi(14.0) } else { draw::text(if desktop { 13.5 } else { 14.5 }) }, a(c, e), place.width() - 110.0);
            let end = pos2(place.right() - 14.0, place.center().y);
            if row.act == Act::Zoom {
                let z = self.current().map_or(1.0, |t| t.zoom);
                draw::label(&clip, end - vec2(38.0, 0.0), Align2::CENTER_CENTER, &format!("{:.0}%", z * 100.0), draw::semi(13.0), a(p.secondary, e), 60.0);
                for (dx, sign, g) in [(78.0, -1.0, icon::MINUS), (0.0, 1.0, icon::PLUS)] {
                    let b = Rect::from_center_size(end - vec2(dx, 0.0), Vec2::splat(30.0));
                    let q = ui.interact(b, ui.scope_id().with(("zoom", g)), Sense::click());
                    crate::bar::button(&clip, b, g, 15.0, a(p.content, e), a(if q.hovered() { p.chip } else { p.hover }, e));
                    if q.clicked() && live { self.on_current(|id| Cmd::Zoom { id, by: sign }); }
                }
            } else if matches!(row.act, Act::Dark | Act::Mute) {
                switch(&clip, end - vec2(20.0, 0.0), row.on, p, e);
            } else if let Some(b) = &row.badge {
                let g = draw::line(&clip, b, draw::bold(12.0), a(p.ink, e), 40.0);
                let q = Align2::RIGHT_CENTER.anchor_size(end, g.size() + vec2(14.0, 6.0));
                clip.rect_filled(q, draw::radius(q.height() / 2.0), a(p.accent, 0.16 * e));
                draw::put(&clip, g, q.center(), Align2::CENTER_CENTER);
            } else if self.form == Form::Desktop || row.key == "›" { draw::label(&clip, end, Align2::RIGHT_CENTER, row.key, draw::text(12.0), a(p.secondary, 0.8 * e), 80.0); }
            if resp.clicked() && live && row.enabled && row.act != Act::Zoom { chosen = Some(row.act); }
        }
        if let Some(act) = chosen { self.cmds.push(Cmd::Tick(0.6)); self.act(act); }
    }

    pub(crate) fn act(&mut self, act: Act) {
        let stay = matches!(act, Act::Tools | Act::Main | Act::Like | Act::Dark | Act::Mute | Act::Zoom);
        if !stay { self.crank.shut(); }
        let Some(id) = self.selected.or(Some(0)) else { return };
        match act {
            Act::New => self.search.open(true, false, ""),
            Act::Private => self.search.open(true, true, ""),
            Act::Tabs => self.toggle_overview(),
            Act::Like => self.toggle_favorite(),
            Act::History => self.panels.open(Which::History),
            Act::Downloads => self.panels.open(Which::Downloads),
            Act::Favorites => self.panels.open(Which::Favorites),
            Act::Settings => self.panels.open(Which::Settings),
            Act::Safe => self.panels.open(Which::Keys),
            Act::Phone => self.panels.open(Which::Phone),
            Act::Send => self.send_page(),
            Act::Find => self.find_start(),
            Act::Tools | Act::Main => { self.crank.tools = act == Act::Tools; self.crank.s.x = 0.72; self.crank.s.v = 1.0; self.crank.s.go(1.0); }
            Act::Undo => self.undo_close(),
            Act::Keys => self.panels.open_at(Which::Settings, crate::panels::KEYS),
            Act::Pdf => self.cmds.push(Cmd::SavePdf { id }),
            Act::Print => self.cmds.push(Cmd::Print { id }),
            Act::Pip => self.cmds.push(Cmd::Pip { id }),
            Act::Dev => self.cmds.push(Cmd::DevTools { id }),
            Act::Copy => if let Some(t) = self.tab(id) { let u = crate::urls::clean(&t.url); self.cmds.push(Cmd::CopyText(u)); self.popups.toast(icon::LINK, tr("Skopiowano adres", "Address copied")); },
            Act::Dark => if let Some(t) = self.tab_mut(id) { t.dark = !t.dark; let on = t.dark; self.cmds.push(Cmd::DarkPage { id, on }); },
            Act::Mute => self.flip_sound(id),
            Act::Zoom => {}
        }
    }
}

pub(crate) fn switch(p: &egui::Painter, c: egui::Pos2, on: bool, pal: crate::theme::Palette, alpha: f32) {
    let k = p.ctx().animate_bool_with_time(egui::Id::unique(("switch", c.x as i32, c.y as i32)), on, 0.16);
    let r = Rect::from_center_size(c, vec2(38.0, 22.0));
    p.rect_filled(r, draw::radius(11.0), a(mix(a(pal.content, 0.17), pal.accent, k), alpha));
    let knob = Rect::from_center_size(pos2(r.left() + 11.0 + 16.0 * k, c.y), Vec2::splat(17.0));
    draw::shadow(p, knob, 8.5, 5.0, 0.30 * alpha);
    p.circle_filled(knob.center(), 8.5, a(Color32::WHITE, alpha));
}
