//! The one bar: a capsule with the page's name and the "+" bubble it can be poured into.
use crate::{app::{Cmd, Form, Frost, FrostRect, Slide}, draw::{self, icon}, i18n::tr, liquid::{self, Stream}, math::{Shot, Spring, lerp, ramp}, theme::{a, mix}, urls};
use egui::{Align2, Color32, Painter, Pos2, Rect, Sense, Stroke, Ui, Vec2, pos2, vec2};

#[derive(Clone, Copy, PartialEq, Debug)]
enum Drag { No, Undecided, Hide, Turn, Lift, Pull, Menu }

pub(crate) struct Bar {
    folded: bool,
    /// 0 = all out, 1 = all in the bubble.
    fold: Spring,
    /// The same, while a finger has hold of the bar's end and until it has come to rest.
    grip: Spring,
    held: bool,
    sag: Spring,
    drag: Drag,
    armed: bool,
    gulp: Spring,
    splash: Shot,
    drops: usize,
    by_finger: bool,
    sheen: Shot,
    sheen_right: bool,
    spin: Shot,
    landed: Shot,
    bump: Spring,
    name: Spring,
    travelled: f32,
    pressed_at: Option<f64>,
    hover: f32,
    plus_hover: f32,
    turn: Spring,
}

#[derive(Clone, Copy)]
pub(crate) struct Geo { pub cap: Rect, pub plus: Pos2, pub r: f32 }

impl Bar {
    pub fn new() -> Self {
        Bar {
            folded: false, fold: Spring::new(0.0, 0.92, 84.0), grip: Spring::new(0.0, 0.9, 210.0), held: false, sag: Spring::new(0.0, 0.5, 300.0), drag: Drag::No, armed: false,
            gulp: Spring::new(0.0, 0.42, 320.0), splash: Shot::new(0.75), drops: 0, by_finger: false, sheen: Shot::new(0.85), sheen_right: true, spin: Shot::new(0.6), landed: Shot::new(2.4),
            bump: Spring::bouncy(0.0), name: Spring::snappy(0.0), travelled: 0.0, pressed_at: None, hover: 0.0, plus_hover: 0.0, turn: Spring::bouncy(0.0),
        }
    }
    fn t(&self) -> f32 { (if self.held { self.grip.x } else { self.fold.x }).clamp(0.0, 1.0) }
    pub fn unfold(&mut self) { if self.drag == Drag::No { self.set(false); } }
    fn set(&mut self, folded: bool) {
        self.travelled = 0.0;
        if self.folded == folded { return; }
        self.folded = folded;
        self.fold.go(if folded { 1.0 } else { 0.0 });
        if !folded { self.sheen_right = false; self.sheen.fire_in(0.42); }
    }
    pub fn scrolled(&mut self, by: f32, y: f32) {
        if self.drag != Drag::No || self.held { return; }
        if y <= 4.0 { self.set(false); return; }
        if by * self.travelled < 0.0 { self.travelled = 0.0; }
        self.travelled += by;
        if self.travelled > 36.0 { self.set(true); } else if self.travelled < -60.0 { self.set(false); }
    }
    pub fn arrived(&mut self) { self.sheen_right = true; self.sheen.fire(); }
    pub fn landed(&mut self) { self.landed.fire(); self.splash.fire(); self.drops = 5; }
    pub fn spin(&mut self) { self.spin.fire(); }
    pub fn bump(&mut self) { self.bump.x = 1.0; self.bump.go(0.0); }
    pub fn name_from(&mut self, dir: f32) { self.name.x = dir; self.name.go(0.0); }
}

/// A finger that took hold of something at `from`, whose resting place is `rest`: at first it keeps its
/// distance, and slips right under the finger on the way.
fn under(finger: f32, from: f32, rest: f32) -> f32 { finger - (from - rest) * (1.0 - ramp((finger - from).abs(), 0.0, 120.0)) }

impl Frost {
    pub(crate) fn geo(&self) -> Geo {
        let h = self.store.prefs.bar.height();
        let s = self.screen;
        let (w, up) = if self.form == Form::Phone { (s.width() - 24.0, 8.0 + self.insets.1) } else { ((s.width() - 48.0).min(640.0), 16.0) };
        let left = s.center().x - w / 2.0;
        let y = s.bottom() - up - h;
        Geo { cap: Rect::from_min_size(pos2(left, y), vec2(w - h - 8.0, h)), plus: pos2(left + w - h / 2.0, y + h / 2.0), r: h / 2.0 }
    }

    pub(crate) fn bar(&mut self, ui: &mut Ui) {
        let mut b = std::mem::replace(&mut self.bar, Bar::new());
        self.bar_in(ui, &mut b);
        // what was asked of the bar while it was drawn
        let asked = std::mem::replace(&mut self.bar, b);
        if asked.sheen.at < 1.0 { self.bar.sheen = asked.sheen; self.bar.sheen_right = asked.sheen_right; }
        if asked.spin.at < 1.0 { self.bar.spin = asked.spin; }
        if asked.bump.x != 0.0 { self.bar.bump = asked.bump; }
        if asked.name.x != 0.0 { self.bar.name = asked.name; }
    }

    fn bar_in(&mut self, ui: &mut Ui, b: &mut Bar) {
        let g = self.geo();
        let p = self.p;
        let desktop = self.form == Form::Desktop;
        let painter = ui.painter().clone();
        let empty = self.selected.is_none();
        if empty || self.over.is_open() { b.set(false); }
        if self.crank.is_open() && b.folded && b.drag == Drag::No { b.set(false); }

        for s in [&mut b.fold, &mut b.gulp, &mut b.bump, &mut b.name, &mut b.turn] { self.run(s); }
        if b.drag != Drag::Hide && b.drag != Drag::Pull {
            self.run(&mut b.sag);
            if b.held {
                b.grip.go(if b.folded { 1.0 } else { 0.0 });
                self.run(&mut b.grip);
                if !b.grip.moving() && !b.fold.moving() { b.held = false; }
            }
        }
        for s in [&mut b.splash, &mut b.sheen, &mut b.spin, &mut b.landed] { if s.step(self.dt) { self.moving = true; } }

        let t = b.t();
        let away = ramp(self.search.amount(), 0.0, 0.22); // the search panel grows out of the capsule
        let show = 1.0 - away;
        let travel = g.plus.x - (g.cap.left() + g.r);
        let pointer = ui.input(|i| i.pointer.interact_pos());
        let origin = ui.input(|i| i.pointer.press_origin());

        // ---- the capsule
        let cap_open = t < 0.5 || matches!(b.drag, Drag::Hide | Drag::Turn | Drag::Lift | Drag::Undecided);
        let mut tapped = None;
        if cap_open && show > 0.5 {
            self.hits.push(if b.drag == Drag::No { g.cap } else { self.screen });
            let r = ui.interact(g.cap, ui.scope_id().with("capsule"), Sense::click_and_drag());
            let over_it = r.hovered() && b.drag == Drag::No;
            b.hover = ease(b.hover, if over_it { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
            if r.drag_started() { b.drag = Drag::Undecided; b.armed = false; }
            if r.dragged() && let (Some(at), Some(from)) = (pointer, origin) {
                let d = at - from;
                if b.drag == Drag::Undecided && d.length() > 5.0 {
                    let side = d.x.abs() > d.y.abs();
                    b.drag = if side && d.x > 0.0 && (from.x < g.cap.left() + 104.0 || self.neighbour(-1, false).is_none()) && !empty && !self.over.is_open() { Drag::Hide }
                        else if side && !self.over.is_open() && !empty { Drag::Turn }
                        else if !side && d.y < 0.0 && !empty { Drag::Lift } else { Drag::No };
                    if b.drag == Drag::Hide { b.grip.set(t); b.held = true; self.cmds.push(Cmd::Tick(0.35)); }
                    if b.drag == Drag::Lift && !self.over.is_open() { self.over.grab(self.private()); if let Some(id) = self.selected { self.snap(id); } }
                }
                match b.drag {
                    Drag::Hide => {
                        let v = (under(at.x, from.x, g.cap.left() + g.r) - g.cap.left() - g.r) / travel;
                        b.grip.hold(v.clamp(0.0, 1.0), self.dt);
                        b.sag.hold(d.y, self.dt);
                        if (v > 0.3) != b.armed { b.armed = v > 0.3; self.cmds.push(Cmd::Tick(if b.armed { 0.8 } else { 0.4 })); }
                    }
                    Drag::Turn => {
                        let (step, dir) = if d.x < 0.0 { (1, 1.0) } else { (-1, -1.0) };
                        let other = self.neighbour(step, false);
                        let w = self.area.width().min(900.0);
                        let v = if other.is_some() { d.x.abs() / w * if desktop { 1.6 } else { 1.0 } } else { 0.10 * (1.0 - (-d.x.abs() / 160.0).exp()) };
                        let mut s = match self.slide.take() { Some(s) if s.held && s.dir == dir => s.s, _ => Spring::new(0.0, 0.95, 260.0) };
                        s.hold(v.min(1.0), self.dt);
                        if let Some(o) = other && !self.tab(o).is_some_and(|t| t.live) { self.cmds.push(Cmd::Tick(0.0)); }
                        if let Some(a) = self.selected { self.slide = Some(Slide { a, b: other, dir, s, held: true }); }
                    }
                    Drag::Lift => self.over.pull(-d.y / (self.area.height() * 0.42), self.dt),
                    _ => {}
                }
                self.moving = true;
            }
            if r.drag_stopped() {
                match b.drag {
                    Drag::Hide => {
                        if b.grip.x > 0.3 || b.grip.v > 1.6 { b.by_finger = true; b.set(true); self.cmds.push(Cmd::Tick(0.6)); }
                    }
                    Drag::Turn => if let Some(mut s) = self.slide.take() {
                        s.held = false;
                        let go = s.b.filter(|_| s.s.x > 0.22 || s.s.v > 1.2);
                        s.s.go(if go.is_some() { 1.0 } else { 0.0 });
                        if let Some(id) = go { self.bring(id); self.cmds.push(Cmd::Tick(0.6)); }
                        // the same picture, but the other page is now the one that stays
                        self.slide = Some(s);
                    },
                    Drag::Lift => { self.over.release(); self.cmds.push(Cmd::Tick(0.5)); }
                    _ => {}
                }
                b.drag = Drag::No;
            }
            if r.clicked() { tapped = pointer.or(r.interact_pointer_pos()); }
            if r.middle_clicked() && let Some(id) = self.selected { self.close(id); }
            // the wheel over the bar leafs through the tabs
            if over_it && self.slide.is_none() && !self.over.is_open() {
                let w = ui.input(|i| i.smooth_scroll_delta());
                b.travelled += if w.x.abs() > w.y.abs() { w.x } else { w.y };
                if b.travelled.abs() > 28.0 { let step = if b.travelled < 0.0 { 1 } else { -1 }; b.travelled = 0.0; if let Some(id) = self.neighbour(step, false) { self.turn_to(id); } }
            }
        } else { b.hover = 0.0; if !matches!(b.drag, Drag::Pull | Drag::Menu) { b.drag = Drag::No; } }

        let plus_rect = Rect::from_center_size(g.plus, Vec2::splat(2.0 * g.r));
        self.hits.push(if matches!(b.drag, Drag::Pull | Drag::Menu) { self.screen } else { plus_rect });
        let bubble = ui.interact(plus_rect, ui.scope_id().with("plus"), Sense::click_and_drag());
        b.plus_hover = ease(b.plus_hover, if bubble.hovered() { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
        if bubble.is_pointer_button_down_on() && b.drag == Drag::No {
            let from = *b.pressed_at.get_or_insert(self.time);
            if self.time - from > 0.34 && !self.crank.is_open() && !self.search.is_open() && ui.input(|i| i.pointer.primary_down()) { self.crank.open(); b.drag = Drag::Menu; self.cmds.push(Cmd::Tick(0.8)); }
            self.moving = true;
        } else { b.pressed_at = None; }
        if bubble.dragged() && let (Some(at), Some(from)) = (pointer, origin) {
            let d = at - from;
            if matches!(b.drag, Drag::No | Drag::Undecided) && d.length() > 5.0 {
                b.drag = if b.folded && d.x < 0.0 && d.x.abs() > d.y.abs() { Drag::Pull } else if d.y < 0.0 { Drag::Menu } else { Drag::Undecided };
                if b.drag == Drag::Pull { b.grip.set(t); b.held = true; b.armed = false; self.cmds.push(Cmd::Tick(0.35)); }
                if b.drag == Drag::Menu && !self.crank.is_open() { self.crank.grab(); }
            }
            match b.drag {
                Drag::Pull => {
                    let v = (g.plus.x - under(at.x, from.x, g.plus.x)) / travel;
                    b.grip.hold((1.0 - v).clamp(0.0, 1.0), self.dt);
                    b.sag.hold(d.y, self.dt);
                    if (v > 0.3) != b.armed { b.armed = v > 0.3; self.cmds.push(Cmd::Tick(if b.armed { 0.8 } else { 0.4 })); }
                }
                Drag::Menu => { let h = self.crank_height(); self.crank.pull(-d.y / h, self.dt, &mut self.cmds); }
                _ => {}
            }
            self.moving = true;
        }
        if bubble.drag_stopped() || (!bubble.is_pointer_button_down_on() && matches!(b.drag, Drag::Pull | Drag::Menu)) {
            match b.drag {
                Drag::Pull => if b.grip.x < 0.7 || b.grip.v < -1.6 { b.set(false); self.cmds.push(Cmd::Tick(0.6)); },
                Drag::Menu => self.crank.release(),
                _ => {}
            }
            b.drag = Drag::No;
        }
        // the finger may just have moved it
        let t = b.t();
        let taken = if b.held { t * travel } else { 0.0 };
        let solid = (1.0 - ramp(t, 0.02, 0.14)) * show;
        let cap = Rect::from_min_max(pos2((g.cap.left() + taken).min(g.cap.right() - 2.0 * g.r), g.cap.top()), g.cap.max);
        let stream = Stream { left: g.cap.left(), right: g.cap.right(), r: g.r, c: g.plus, held: b.held, sag: b.sag.x };
        let ink = mix(p.accent2, p.accent, 0.25);
        let running = t > 0.004 && (t < 0.996 || b.held);
        if running { stream.glow(&painter, t, p.accent2); }

        if solid > 0.01 {
            self.frosts.push(FrostRect { rect: cap, radius: g.r, alpha: solid });
            draw::shadow(&painter, cap, g.r, 26.0, if p.dark { 0.34 } else { 0.13 } * solid);
            // over the bare start screen or the cards there is nothing to blur
            let fill = if empty || self.over.amount() > 0.02 { mix(p.bar, p.pop, 0.75) } else { p.bar };
            draw::panel(&painter, cap, g.r, a(fill, solid), a(p.outline, solid));
            if b.hover > 0.01 { painter.rect_filled(cap, draw::radius(g.r), a(p.hover, solid * b.hover * 0.6)); }
            draw::sheen(&painter, cap, g.r, b.sheen.now(), b.sheen_right, p.accent2, if p.dark { 0.24 } else { 0.42 } * solid);
            let clip = painter.with_clip_rect(cap.intersect(painter.clip_rect()));
            self.capsule(ui, &clip, b, cap, solid, pointer, tapped);
        } else if let Some(at) = tapped { self.capsule(ui, &painter.with_clip_rect(Rect::NOTHING), b, cap, 0.0, Some(at), Some(at)); }

        if running {
            let body = if p.dark { p.bar } else { mix(p.bar, Color32::WHITE, 0.4) };
            stream.draw(&painter, t, a(body, ramp(t, 0.0, 0.05)), ink, p.accent);
        }

        // what arrives makes the bubble swallow
        let full = ramp(t, 0.55, 0.95);
        if t > 0.90 && b.folded && b.splash.at >= 1.0 && b.gulp.to == 0.0 {
            b.gulp.v = 5.5;
            b.gulp.to = 0.0001;
            b.drops = if b.by_finger { 7 } else { 3 };
            b.splash.fire();
            b.by_finger = false;
        }
        if t < 0.5 { b.gulp.to = 0.0; }

        // ---- the bubble
        let loading = self.downloading();
        if bubble.clicked() {
            self.cmds.push(Cmd::Tick(0.6));
            if self.crank.is_open() { self.crank.shut(); }
            else if b.folded { b.gulp.v = 4.0; b.splash.fire(); b.drops = 5; b.set(false); }
            else if self.search.is_open() { self.search.shut(); }
            else if loading.is_some() || b.landed.at < 1.0 { b.landed.at = 1.0; self.panels.open(crate::panels::Which::Downloads); }
            else { b.gulp.v = 3.0; let private = self.over.private_shown(self.private()); self.search.open(true, private, ""); }
        }
        if bubble.secondary_clicked() { self.crank.toggle(); }

        let open = self.crank.amount().max(if self.search.is_open() { 1.0 } else { 0.0 });
        b.turn.go(if open > 0.5 { 1.0 } else { 0.0 });
        let press = if bubble.is_pointer_button_down_on() { 0.94 } else { 1.0 };
        let rr = g.r * press * (1.0 + 0.10 * full * (1.0 - full) * 4.0 * 0.5 + 0.05 * b.gulp.x + 0.02 * b.plus_hover);
        let (sx, sy) = (rr * (1.0 + 0.10 * b.gulp.x), rr * (1.0 - 0.10 * b.gulp.x));
        let (mut c1, mut c2) = (p.accent2, p.accent);
        let green = if b.landed.at < 1.0 { ramp(b.landed.now(), 0.0, 0.06) * (1.0 - ramp(b.landed.now(), 0.8, 1.0)) } else { 0.0 };
        c1 = mix(c1, Color32::from_rgb(0x4A, 0xDE, 0x80), green);
        c2 = mix(c2, p.good, green);
        draw::halo(&painter, g.plus, rr, 16.0 + 14.0 * b.plus_hover, c1, 0.20 * full + 0.16 * b.plus_hover + 0.25 * (1.0 - b.splash.now()) * if b.splash.at < 1.0 { 1.0 } else { 0.0 });
        liquid::drops(&painter, g.plus, rr * 0.96, b.splash.now(), if b.splash.at < 1.0 { b.drops } else { 0 }, ink);
        liquid::splash(&painter, g.plus, rr, b.splash.now(), c2, c1, b.drops, 1.0);
        let body = Rect::from_center_size(g.plus, vec2(2.0 * sx, 2.0 * sy));
        draw::shadow(&painter, body, rr, 22.0, if p.dark { 0.36 } else { 0.18 });
        draw::gradient(&painter, body, rr, c1, c2);
        let white = Color32::WHITE;
        if green > 0.3 { draw::glyph(&painter, g.plus, icon::CHECK, 26.0, a(white, green)); }
        else if let Some(done) = loading {
            draw::glyph(&painter, g.plus, icon::ARROW_DOWN, 22.0, white);
            ring(&painter, g.plus, g.r - 6.0, done, self.time, white);
            self.moving = true;
        } else {
            // a plus drawn by hand turns without a hitch into an x
            let at = std::f32::consts::FRAC_PI_4 * b.turn.x;
            for k in 0..2 {
                let d = Vec2::angled(at + k as f32 * std::f32::consts::FRAC_PI_2) * g.r * 0.36;
                painter.line_segment([g.plus - d, g.plus + d], Stroke::new(2.8, white));
                for e in [g.plus - d, g.plus + d] { painter.circle_filled(e, 1.4, white); }
            }
        }
    }

    /// What is written on the capsule, and its buttons.
    #[allow(clippy::too_many_arguments)]
    fn capsule(&mut self, ui: &Ui, p: &Painter, b: &mut Bar, cap: Rect, alpha: f32, pointer: Option<Pos2>, tapped: Option<Pos2>) {
        let pal = self.p;
        let desktop = self.form == Form::Desktop;
        let y = cap.center().y;
        let o = ramp(self.over.amount(), 0.38, 0.72);
        let hot = |r: Rect| b.hover > 0.5 && pointer.is_some_and(|q| r.contains(q));
        let hit = |r: Rect| tapped.is_some_and(|q| r.contains(q));

        // over the cards: which deck
        if o > 0.01 {
            let private = self.over.private_shown(self.private());
            let n = [self.deck(false).len(), self.deck(true).len()];
            let inner = cap.shrink(6.0);
            let half = inner.width() / 2.0;
            let slide = self.over.deck_slide();
            let knob = Rect::from_min_size(inner.min + vec2(half * slide, 0.0), vec2(half, inner.height()));
            p.rect_filled(knob, draw::radius(knob.height() / 2.0), a(pal.chip, alpha * o * 1.6));
            for (i, (g, name)) in [(icon::CARDS_THREE, tr("Karty", "Tabs")), (icon::DETECTIVE, tr("Prywatne", "Private"))].into_iter().enumerate() {
                let r = Rect::from_min_size(inner.min + vec2(half * i as f32, 0.0), vec2(half, inner.height()));
                let on = private == (i == 1);
                let c = a(if on { pal.content } else { pal.secondary }, alpha * o);
                let text = draw::line(p, &format!("{name}  {}", n[i]), draw::semi(14.5), c, half - 50.0);
                let w = text.size().x + 26.0;
                draw::glyph(p, pos2(r.center().x - w / 2.0 + 9.0, y), g, 18.0, c);
                draw::put(p, text, pos2(r.center().x - w / 2.0 + 26.0, y), Align2::LEFT_CENTER);
                if o > 0.6 && hit(r) && !on { self.over.deck(i == 1); self.cmds.push(Cmd::Tick(0.5)); }
            }
        }
        let alpha = alpha * (1.0 - ramp(self.over.amount(), 0.06, 0.36));
        let live = o < 0.5;
        if alpha < 0.01 && tapped.is_none() { return; }

        let Some(t) = self.current() else {
            let g = draw::line(p, tr("Szukaj lub wpisz adres", "Search or type an address"), draw::text(15.0), a(pal.secondary, alpha), cap.width() - 80.0);
            draw::glyph(p, pos2(cap.left() + 29.0, y), icon::MAGNIFYING_GLASS, 20.0, a(pal.secondary, alpha));
            draw::put(p, g, pos2(cap.left() + 50.0, y), Align2::LEFT_CENTER);
            if desktop {
                let more = Rect::from_center_size(pos2(cap.right() - 30.0, y), Vec2::splat(40.0));
                button(p, more, icon::DOTS_THREE, 24.0, a(pal.content, alpha), a(pal.hover, if hot(more) { alpha } else { 0.0 }));
                if hit(more) { self.crank.toggle(); return; }
            }
            if tapped.is_some() { self.edit_address(); }
            return;
        };
        let (back, forward, loading, audio, muted, id) = (t.back, t.forward, t.loading, t.audio, t.muted, t.id);
        let n = self.deck(t.private).len();

        let slot = |x: f32| Rect::from_center_size(pos2(x, y), Vec2::splat(40.0));
        let (mut left, mut right) = (cap.left() + 8.0, cap.right() - 8.0);
        let lit = |on: bool| a(pal.content, alpha * if on { 1.0 } else { 0.28 });
        let bk = slot(left + 22.0);
        button(p, bk, icon::CARET_LEFT, 21.0, lit(back), a(pal.hover, if hot(bk) && back { alpha } else { 0.0 }));
        left += 44.0;
        let fw = slot(left + 18.0);
        if desktop { button(p, fw, icon::CARET_RIGHT, 21.0, lit(forward), a(pal.hover, if hot(fw) && forward { alpha } else { 0.0 })); left += 40.0; }
        let more = slot(right - 22.0);
        let tabs = slot(right - 62.0);
        if desktop {
            button(p, more, icon::DOTS_THREE, 24.0, lit(true), a(pal.hover, if hot(more) { alpha } else { 0.0 }));
            // the number of tabs in a small card
            p.rect_filled(tabs, draw::radius(20.0), a(pal.hover, if hot(tabs) { alpha } else { 0.0 }));
            let k = 1.0 + 0.25 * b.bump.x;
            let card = Rect::from_center_size(tabs.center(), Vec2::splat(20.0 * k));
            p.rect_stroke(card, draw::radius(6.0), Stroke::new(1.7, mix(lit(true), pal.ink, b.bump.x)), egui::StrokeKind::Middle);
            p.text(card.center(), Align2::CENTER_CENTER, if n > 99 { "∞".into() } else { n.to_string() }, draw::bold(if n > 9 { 10.5 } else { 11.5 }), lit(true));
            right -= 84.0;
        }
        let rl = slot(right - 22.0);
        {
            let turn = std::f32::consts::TAU * { let x = b.spin.now(); if b.spin.at < 1.0 { 1.0 - (1.0 - x).powi(3) } else { 0.0 } };
            p.rect_filled(rl, draw::radius(20.0), a(pal.hover, if hot(rl) { alpha } else { 0.0 }));
            if loading && b.spin.at >= 1.0 { draw::glyph(p, rl.center(), icon::X, 18.0, lit(true)); } else {
                let g = draw::line(p, icon::ARROW_CLOCKWISE, draw::text(20.0), lit(true), 40.0);
                let at = Align2::CENTER_CENTER.anchor_size(rl.center(), g.size());
                p.add(egui::epaint::TextShape::new(at.min, g, lit(true)).with_angle_and_anchor(turn, Align2::CENTER_CENTER));
            }
        }
        right -= 44.0;
        let mut sound = None;
        if audio || muted {
            let s = slot(right - 14.0);
            button(p, s, if muted { icon::SPEAKER_X } else { icon::SPEAKER_HIGH }, 18.0, a(if muted { pal.secondary } else { pal.ink }, alpha), a(pal.hover, if hot(s) { alpha } else { 0.0 }));
            right -= 36.0;
            sound = Some(s);
        }

        // the name; while the pages are pushed sideways the names go with them
        let mid = Rect::from_min_max(pos2(left, cap.top()), pos2(right, cap.bottom()));
        let clip = p.with_clip_rect(mid.intersect(p.clip_rect()));
        let ctx = ui.ctx().clone();
        let names: Vec<(crate::app::TabId, f32, f32)> = match self.slide.as_ref().filter(|s| s.held || s.b.is_some()) {
            Some(s) => {
                let v = s.s.x.clamp(0.0, 1.0);
                let w = mid.width() * 0.6;
                let mut v2 = vec![(s.a, -s.dir * v * w, 1.0 - v)];
                if let Some(o) = s.b { v2.push((o, s.dir * (1.0 - v) * w, v)); }
                v2
            }
            None => vec![(id, b.name.x * 46.0, 1.0 - b.name.x.abs().min(1.0))],
        };
        for (id, dx, k) in names {
            let Some(t) = self.tab(id) else { continue };
            let host = t.host();
            let words = urls::search_query(&t.url).unwrap_or_else(|| if t.url.is_empty() { tr("Nowa karta", "New tab").into() } else { host.clone() });
            let tex = self.icon(&ctx, &host);
            let g = draw::line(p, &words, draw::semi(15.5), a(pal.content, alpha * k), mid.width() - 44.0);
            let w = g.size().x + 30.0;
            // in the middle of the capsule when there is room
            let x = (cap.center().x - w / 2.0).clamp(mid.left() + 6.0, (mid.right() - w - 6.0).max(mid.left() + 6.0)) + dx;
            draw::favicon(&clip, Rect::from_center_size(pos2(x + 11.0, y), Vec2::splat(22.0)), tex.as_ref(), &host, alpha * k);
            draw::put(&clip, g, pos2(x + 30.0, y), Align2::LEFT_CENTER);
        }
        // a small light runs along the lower edge while the page loads
        if loading {
            let k = ((self.time * 0.85).fract() as f32 * std::f32::consts::PI).sin();
            let there = if (self.time * 0.85) as i64 % 2 == 0 { ((self.time * 0.85).fract()) as f32 } else { 1.0 - (self.time * 0.85).fract() as f32 };
            let track = cap.width() - 2.0 * cap.height();
            let e = there * there * (3.0 - 2.0 * there);
            let w = 34.0 + 70.0 * k;
            let x = cap.left() + cap.height() + e * track;
            let r = Rect::from_center_size(pos2(x, cap.bottom() - 3.4), vec2(w, 2.6));
            draw::halo(p, r.center(), 2.0, 26.0, pal.accent2, 0.35 * alpha);
            p.rect_filled(r, draw::radius(1.3), a(pal.accent2, alpha));
            self.moving = true;
        }

        if tapped.is_none() || !live { return; }
        self.cmds.push(Cmd::Tick(0.5));
        if hit(bk) { if back { self.cmds.push(Cmd::Back { id }); } }
        else if desktop && hit(fw) { if forward { self.cmds.push(Cmd::Forward { id }); } }
        else if desktop && hit(more) { self.crank.toggle(); }
        else if desktop && hit(tabs) { self.toggle_overview(); }
        else if hit(rl) { if loading { self.cmds.push(Cmd::Stop { id }); if let Some(t) = self.tab_mut(id) { t.loading = false; } } else { b.spin.fire(); self.reload(false); } }
        else if sound.is_some_and(hit) { if let Some(t) = self.tab_mut(id) { t.muted = !muted; } self.cmds.push(Cmd::Mute { id, on: !muted }); }
        else { self.edit_address(); }
    }
}

pub(crate) fn button(p: &Painter, r: Rect, g: &str, size: f32, color: Color32, under: Color32) {
    if under.a() > 0 { p.rect_filled(r, draw::radius(r.height() / 2.0), under); }
    draw::glyph(p, r.center(), g, size, color);
}

/// Goes towards `to` by itself; for small things like a hover.
pub(crate) fn ease(x: f32, to: f32, dt: f32, moving: &mut bool) -> f32 {
    if (x - to).abs() < 0.004 { return to; }
    *moving = true;
    lerp(x, to, 1.0 - (-dt * 16.0).exp())
}

fn ring(p: &Painter, c: Pos2, r: f32, done: f32, time: f64, color: Color32) {
    p.circle_stroke(c, r, Stroke::new(2.4, a(color, 0.28)));
    let from = -0.25 + if done <= 0.0 { (time * 0.8).fract() as f32 } else { 0.0 };
    let len = if done <= 0.0 { 0.25 } else { done.min(1.0) };
    let n = (48.0 * len).ceil().max(2.0) as usize;
    let pts = (0..=n).map(|i| c + Vec2::angled(std::f32::consts::TAU * (from + len * i as f32 / n as f32)) * r).collect();
    p.line(pts, Stroke::new(2.6, color));
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn the_end_slips_under_the_finger() {
        assert_eq!(under(200.0, 200.0, 130.0), 130.0);
        assert_eq!(under(330.0, 200.0, 130.0), 330.0);
        let mut last = 0.0;
        for x in 200..500 { let v = under(x as f32, 200.0, 130.0); assert!(v >= last); last = v; }
    }
}
