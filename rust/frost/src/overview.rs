//! All tabs as cards. The page itself shrinks into its card, under the finger if there is one.
use crate::{app::{Cmd, Form, Frost, TabId}, draw::{self, icon}, i18n::tr, math::{Spring, lerp, ramp}, theme::a};
use egui::{Align2, Color32, Rect, Sense, Stroke, Ui, Vec2, pos2, vec2};
use std::collections::HashMap;

pub(crate) struct Overview {
    pub s: Spring,
    open: bool,
    held: bool,
    private: bool,
    deck: Spring,
    pub scroll: Scroll,
    /// Where cards are drawn: they flow to their new places when one is closed.
    places: HashMap<TabId, (Spring, Spring)>,
    drag: Option<(TabId, Vec2)>,
    /// Cards thrown away: where from, how far.
    gone: Vec<(Rect, Option<egui::TextureHandle>, Spring)>,
    fresh: bool,
}

/// A list that moves with the wheel or with a finger, and rolls on.
pub(crate) struct Scroll { pub at: f32, v: f32, held: bool }
impl Scroll {
    pub fn new() -> Self { Scroll { at: 0.0, v: 0.0, held: false } }
    /// `area` listens; `most` is how far there is to scroll.
    pub fn run(&mut self, ui: &Ui, area: Rect, id: &str, most: f32, dt: f32, moving: &mut bool, finger: bool) {
        let most = most.max(0.0);
        let r = ui.interact(area, ui.scope_id().with(id), if finger { Sense::drag() } else { Sense::hover() });
        if finger && r.dragged() {
            let d = -r.drag_delta().y;
            let out = (self.at < 0.0 && d < 0.0) || (self.at > most && d > 0.0);
            self.at += if out { d * 0.35 } else { d };
            if dt > 0.0 { self.v = lerp(self.v, d / dt, 0.4); }
            self.held = true;
            *moving = true;
            return;
        }
        self.held = false;
        if r.contains_pointer() || ui.rect_contains_pointer(area) {
            let w = ui.input(|i| i.smooth_scroll_delta().y);
            if w != 0.0 { self.at = (self.at - w).clamp(0.0, most); self.v = 0.0; *moving = true; }
        }
        if self.v.abs() > 8.0 { self.at += self.v * dt; self.v *= (-dt * 3.2).exp(); *moving = true; } else { self.v = 0.0; }
        let to = self.at.clamp(0.0, most);
        if (self.at - to).abs() > 0.3 { self.at = lerp(self.at, to, 1.0 - (-dt * 14.0).exp()); self.v *= 0.7; *moving = true; } else { self.at = to; }
    }
}

impl Overview {
    /// Whether the card of this page lies in its place.
    pub(crate) fn rests(&self, id: TabId, private: bool) -> bool { self.private == private && self.drag.is_none_or(|d| d.0 != id) }
    pub fn new() -> Self {
        Overview { s: Spring::new(0.0, 0.92, 230.0), open: false, held: false, private: false, deck: Spring::snappy(0.0), scroll: Scroll::new(), places: HashMap::new(), drag: None, gone: vec![], fresh: true }
    }
    pub fn amount(&self) -> f32 { self.s.x.clamp(0.0, 1.0) }
    pub fn is_open(&self) -> bool { self.open || self.held }
    pub fn open(&mut self, private: bool) { self.start(private); self.open = true; self.s.go(1.0); }
    fn start(&mut self, private: bool) { if self.s.x < 0.01 { self.private = private; self.deck.set(if private { 1.0 } else { 0.0 }); self.places.clear(); self.fresh = true; } }
    pub fn shut(&mut self) { self.open = false; self.held = false; self.s.go(0.0); }
    pub fn grab(&mut self, private: bool) { self.start(private); self.held = true; }
    pub fn pull(&mut self, v: f32, dt: f32) { if self.held { self.s.hold(v.clamp(0.0, 1.0), dt); } }
    pub fn release(&mut self) {
        if !self.held { return; }
        self.held = false;
        self.open = self.s.x > 0.25 || self.s.v > 1.5;
        self.s.go(if self.open { 1.0 } else { 0.0 });
    }
    pub fn deck(&mut self, private: bool) { self.private = private; self.deck.go(if private { 1.0 } else { 0.0 }); self.scroll = Scroll::new(); }
    pub fn deck_slide(&self) -> f32 { self.deck.x.clamp(0.0, 1.0) }
    /// Which deck the colours belong to.
    pub fn private_shown(&self, current: bool) -> bool { if self.is_open() { self.private } else { current } }
}

const TITLE: f32 = 38.0;

impl Frost {
    fn grid(&self) -> (usize, Vec2, f32, f32) {
        let a = self.area;
        let n = self.deck(self.over.private).len().max(1);
        let (gap, side) = if self.form == Form::Phone { (14.0, 16.0) } else { (24.0, 40.0) };
        let w = a.width() - 2.0 * side;
        let want = if self.form == Form::Phone { 180.0 } else { match n { 1 => 560.0, 2 => 460.0, 3..=6 => 340.0, _ => 280.0 } };
        let cols = (((w + gap) / (want + gap)).round() as usize).clamp(if self.form == Form::Phone { 2 } else { 1 }, 8).min(n.max(if self.form == Form::Phone { 2 } else { 1 }));
        let cw = ((w - gap * (cols - 1) as f32) / cols as f32).min(want * 1.25);
        let ratio = (a.height() / a.width()).clamp(0.5, if self.form == Form::Phone { 1.45 } else { 0.72 });
        (cols, vec2(cw, cw * ratio), gap, side)
    }
    /// On a computer the switch between ordinary and private tabs lies above the cards.
    fn cards_head(&self) -> f32 { if self.form == Form::Desktop && self.deck(true).len() + self.over.private as usize > 0 { 60.0 } else { 0.0 } }
    fn grid_top(&self, rows: usize, ch: f32, gap: f32) -> f32 {
        let head = self.cards_head();
        let room = self.foot() - self.area.top() - head;
        let all = rows as f32 * (ch + TITLE + gap) - gap;
        self.area.top() + head + if all < room - 48.0 { (room - all) / 2.0 } else { 24.0 }
    }
    fn slot(&self, i: usize, n: usize) -> Rect {
        let (cols, size, gap, _) = self.grid();
        let rows = n.div_ceil(cols).max(1);
        let in_row = if i / cols == rows - 1 && rows == 1 { n - (rows - 1) * cols } else { cols };
        let w = in_row as f32 * (size.x + gap) - gap;
        let left = self.area.center().x - w / 2.0;
        Rect::from_min_size(pos2(left + (i % cols) as f32 * (size.x + gap), self.grid_top(rows, size.y, gap) + (i / cols) as f32 * (size.y + TITLE + gap) - self.over.scroll.at), size)
    }
    /// The place of a tab's card.
    pub(crate) fn card_rect(&self, id: TabId) -> Rect {
        let private = self.tab(id).is_some_and(|t| t.private);
        let deck = self.deck(private);
        let i = deck.iter().position(|x| *x == id).unwrap_or(0);
        self.slot(i, deck.len())
    }

    pub(crate) fn overview(&mut self, ui: &mut Ui) {
        let o = self.over.amount();
        let mut d = self.over.deck;
        self.run(&mut d);
        self.over.deck = d;
        if o < 0.002 { self.over.gone.clear(); return; }
        let p = self.p;
        let painter = ui.painter().clone();
        if self.over.is_open() { self.hits.push(self.area); }
        let deck = self.deck(self.over.private);
        let (cols, size, gap, _) = self.grid();
        let rows = deck.len().div_ceil(cols).max(1);
        let most = rows as f32 * (size.y + TITLE + gap) + 40.0 - (self.foot() - self.area.top() - self.cards_head());
        if self.over.fresh {
            // the page's own card is in sight from the start
            self.over.fresh = false;
            self.over.scroll.at = 0.0;
            if let Some(i) = self.selected.and_then(|s| deck.iter().position(|x| *x == s)) {
                let r = self.slot(i, deck.len());
                let low = self.foot() - TITLE - 20.0;
                if r.bottom() > low { self.over.scroll.at = (r.bottom() - low).min(most.max(0.0)); }
            }
        }
        let mut scroll = std::mem::replace(&mut self.over.scroll, Scroll::new());
        scroll.run(ui, self.area, "cards", if self.over.open { most } else { scroll.at }, self.dt, &mut self.moving, self.form == Form::Phone);
        self.over.scroll = scroll;
        let bg = ui.interact(self.area, ui.scope_id().with("cards bg"), Sense::click());
        if bg.clicked() && self.over.open { self.over.shut(); }
        // on a computer the cards appear where they are; on a phone the page shrinks into its own
        let desktop = self.form == Form::Desktop;
        let alpha = if desktop { o.min(1.0) } else { ramp(o, 0.52, 0.95) };
        if deck.is_empty() {
            let c = pos2(self.area.center().x, self.area.center().y - 40.0);
            draw::glyph(&painter, c, icon::DETECTIVE, 54.0, a(p.ink, 0.8 * alpha));
            draw::label(&painter, c + vec2(0.0, 54.0), Align2::CENTER_CENTER, tr("Brak prywatnych kart", "No private tabs"), draw::semi(18.0), a(p.content, alpha), 400.0);
            draw::label(&painter, c + vec2(0.0, 82.0), Align2::CENTER_CENTER, tr("To, co tu otworzysz, zniknie po zamknięciu.", "What you open here is gone once closed."), draw::text(14.0), a(p.secondary, alpha), 460.0);
        }
        let pointer = ui.input(|i| i.pointer.interact_pos());
        let mut pick = None;
        let mut close = None;
        let n = deck.len();
        for (i, id) in deck.iter().enumerate() {
            let want = self.slot(i, n);
            let (mut sx, mut sy) = *self.over.places.entry(*id).or_insert((Spring::snappy(want.left()), Spring::snappy(want.top() + self.over.scroll.at)));
            sx.go(want.left());
            sy.go(want.top() + self.over.scroll.at);
            self.run(&mut sx);
            self.run(&mut sy);
            self.over.places.insert(*id, (sx, sy));
            let mut r = Rect::from_min_size(pos2(sx.x, sy.x - self.over.scroll.at), size);
            let cur = self.selected == Some(*id);
            // the others come up a little behind
            let own = if cur && !desktop { 1.0 } else { alpha };
            if !cur && !desktop { r = Rect::from_center_size(r.center() + vec2(0.0, 26.0 * (1.0 - alpha)), r.size() * lerp(0.93, 1.0, alpha)); }
            let mut fade = 1.0;
            if let Some((_, d)) = self.over.drag.filter(|x| x.0 == *id) { r = r.translate(vec2(d.x * 0.15, d.y)); fade = 1.0 - ramp(d.y.abs(), 60.0, 320.0) * 0.7; }
            if !r.expand(60.0).intersects(self.area) { continue; }
            let resp = ui.interact(r.union(Rect::from_min_size(r.left_bottom(), vec2(r.width(), TITLE))), ui.scope_id().with(("card", id)), Sense::click_and_drag());
            let hov = ui.ctx().animate_bool_with_time(resp.id.with("h"), resp.hovered() && self.over.open, 0.12);
            let r2 = r.expand(3.0 * hov);
            let landed = !cur || desktop || o >= 0.999;
            if cur && !landed && !self.over.open && o > 0.8 && let Some(s) = self.tab(*id).and_then(|t| t.snap.clone()) {
                // the picture lets go of the page a moment after it set off, when the page is surely there
                draw::picture(&painter, &s, crate::math::lerp_rect(self.area, self.card_rect(*id), o), 18.0 * ramp(o, 0.0, 0.3), 1.0, true);
            }
            let at = own * fade;
            if landed || !cur { draw::shadow(&painter, r2, 18.0, 34.0 + 10.0 * hov, if p.dark { 0.42 } else { 0.15 } * at); }
            let Some(t) = self.tab(*id) else { continue };
            let (name, host, snap, audio, top) = (t.name(), t.host(), t.snap.clone(), t.audio && !t.muted, t.top);
            if landed {
                if snap.is_some() { painter.rect_filled(r2, draw::radius(18.0), a(self.tab(*id).and_then(|t| t.ground).unwrap_or(p.pop), at)); }
                match &snap {
                    Some(s) => draw::picture(&painter, s, r2, 18.0, at, true),
                    None => if !cur || desktop || !self.tab(*id).is_some_and(|t| t.live) {
                        painter.rect_filled(r2, draw::radius(18.0), a(top.unwrap_or(p.pop), at));
                        let tex = self.icon(&ui.ctx().clone(), &host);
                        draw::favicon(&painter, Rect::from_center_size(r2.center(), Vec2::splat(52.0)), tex.as_ref(), &host, at);
                    },
                }
                let line = if cur { a(p.accent2, 0.9 * if desktop { at } else { ramp(o, 0.8, 1.0) }) } else { a(p.outline, at) };
                painter.rect_stroke(if cur { r2.expand(2.5) } else { r2 }, draw::radius(if cur { 20.5 } else { 18.0 }), Stroke::new(if cur { 2.2 } else { 1.0 }, line), if cur { egui::StrokeKind::Middle } else { egui::StrokeKind::Inside });
            }
            let ty = r2.bottom() + TITLE / 2.0 + 1.0;
            let ta = alpha * fade;
            let tex = self.icon(&ui.ctx().clone(), &host);
            draw::favicon(&painter, Rect::from_center_size(pos2(r2.left() + 14.0, ty), Vec2::splat(18.0)), tex.as_ref(), &host, ta);
            draw::label(&painter, pos2(r2.left() + 31.0, ty), Align2::LEFT_CENTER, &name, draw::semi(13.0), a(p.content, ta), r2.width() - if audio { 66.0 } else { 40.0 });
            if audio { draw::glyph(&painter, pos2(r2.right() - 14.0, ty), icon::SPEAKER_HIGH, 15.0, a(p.ink, ta)); }
            // the cross: always there under a finger, under a mouse when it comes near
            let x_in = if cur && !landed { 0.0 } else if self.form == Form::Phone { if cur { ramp(o, 0.98, 1.0) } else { 1.0 } } else { hov };
            let x = Rect::from_center_size(pos2(r2.right() - 20.0, r2.top() + 20.0), Vec2::splat(28.0));
            let xr = ui.interact(x, resp.id.with("x"), Sense::click());
            if x_in > 0.02 {
                painter.circle_filled(x.center(), 14.0 * (0.7 + 0.3 * x_in), a(Color32::from_rgb(0x16, 0x19, 0x20), if xr.hovered() { 0.92 } else { 0.66 } * x_in * at));
                draw::glyph(&painter, x.center(), icon::X, 14.0, a(Color32::WHITE, x_in * at));
            }
            if !self.over.open { continue; }
            if xr.clicked() || resp.middle_clicked() { close = Some((*id, r2, snap)); continue; }
            if resp.dragged() && self.form == Form::Desktop && let (Some(q), Some(from)) = (pointer, ui.input(|i| i.pointer.press_origin())) { self.over.drag = Some((*id, q - from)); self.moving = true; }
            if resp.drag_stopped() {
                let d = self.over.drag.take().map_or(Vec2::ZERO, |d| d.1);
                let v = ui.input(|i| i.pointer.velocity().y);
                if d.y < -90.0 || v < -900.0 { close = Some((*id, r2, snap)); }
                else { sx.x = r.left(); sy.x = r.top() + self.over.scroll.at; self.over.places.insert(*id, (sx, sy)); }
                continue;
            }
            if resp.clicked() { pick = Some(*id); }
        }
        if self.cards_head() > 0.0 && alpha > 0.5 {
            let r = Rect::from_center_size(pos2(self.area.center().x, self.area.top() + 34.0), vec2(280.0, 38.0));
            let n = [self.deck(false).len(), self.deck(true).len()];
            let private = self.over.private;
            painter.rect_filled(r, draw::radius(19.0), p.pop);
            self.decks(ui, &painter, r, n, private, "cards decks");
        }
        let mut gone = std::mem::take(&mut self.over.gone);
        gone.retain_mut(|(r, tex, s)| {
            self.run(s);
            if !s.moving() { return false; }
            let q = if desktop { *r } else { Rect::from_center_size(r.center() - vec2(0.0, 220.0 * s.x), r.size() * (1.0 - 0.12 * s.x)) };
            let al = 1.0 - ramp(s.x, 0.0, 0.85);
            match tex { Some(t) => draw::picture(&painter, t, q, 18.0, al, true), None => { painter.rect_filled(q, draw::radius(18.0), a(p.pop, al)); } }
            true
        });
        self.over.gone = gone;
        if let Some((id, r, tex)) = close {
            let mut s = Spring::new(0.0, 1.0, if desktop { 700.0 } else { 200.0 });
            s.go(1.0);
            self.over.gone.push((r, tex, s));
            self.cmds.push(Cmd::Tick(0.7));
            let private = self.over.private;
            self.close(id);
            // an empty private deck: back to the ordinary cards
            if private && self.deck(true).is_empty() && !self.tabs.is_empty() { self.over.deck(false); }
        }
        if let Some(id) = pick { self.cmds.push(Cmd::Tick(0.5)); if self.selected != Some(id) { self.bring(id); } self.over.shut(); }
    }
}
