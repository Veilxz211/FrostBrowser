//! The bar of a computer: buttons, the address and every open tab in one row along the bottom.
use crate::{app::{Cmd, Form, Frost, MenuItem, TabId}, bar::{button, ease}, draw::{self, fill, icon}, i18n::tr, math::{Shot, Spring, lerp, ramp}, theme::{a, mix}, urls};
use egui::{Align2, Color32, Painter, Pos2, Rect, Sense, Stroke, StrokeKind, Ui, Vec2, pos2, vec2};

/// What the menu of a tab is known by; the platform's menus never have this number.
pub(crate) const OWN: u64 = u64::MAX;
/// Air around the bar.
const AIR: f32 = 8.0;
const GAP: f32 = 4.0;
const WIDEST: f32 = 224.0;
const NARROWEST: f32 = 104.0;

/// One tab as it is seen, also for a moment after it was closed.
struct View { id: TabId, w: Spring, shift: Spring, seen: Spring, base: f32, gone: bool, hover: f32, cross: f32, shine: Shot, host: String, name: String }

#[derive(Clone, Copy, PartialEq)]
enum Hot { Tab(TabId), Tip(&'static str, &'static str) }

pub(crate) struct Dock {
    /// 0 = a capsule in the middle, 1 = the whole width.
    pub wide: Spring,
    address_w: Spring,
    views: Vec<View>,
    scroll: Spring,
    /// How far the edges of the light under the chosen tab are from where they belong.
    left: Spring,
    right: Spring,
    chosen: Option<TabId>,
    knob: Option<(f32, f32)>,
    /// Tabs keep their width while they are being closed with the mouse, so the next cross comes under it.
    frozen: Option<f32>,
    count: usize,
    held: Option<(TabId, f32)>,
    hot: Option<(Hot, Rect, f64)>,
    card: Spring,
    card_at: Spring,
    shown: Option<(Hot, Rect)>,
    menu_of: TabId,
    address: Rect,
    address_hover: f32,
}

impl Dock {
    pub fn new() -> Self {
        Dock {
            wide: Spring::new(0.0, 0.82, 190.0), address_w: Spring::snappy(240.0), views: vec![], scroll: Spring::new(0.0, 1.0, 260.0), left: Spring::new(0.0, 0.8, 300.0), right: Spring::new(0.0, 0.8, 300.0),
            chosen: None, knob: None, frozen: None, count: 0, held: None, hot: None, card: Spring::new(0.0, 0.8, 420.0), card_at: Spring::new(0.0, 0.85, 340.0), shown: None, menu_of: 0, address: Rect::NOTHING, address_hover: 0.0,
        }
    }
}

impl Frost {
    /// The bar has a place of its own under the page instead of lying on it.
    pub(crate) fn docked(&self) -> bool { self.form == Form::Desktop && !self.store.prefs.float_bar }
    /// How much of the window's foot the bar takes.
    pub(crate) fn dock_height(&self) -> f32 { self.bar_height() + 2.0 * AIR }
    pub(crate) fn bar_height(&self) -> f32 { self.store.prefs.bar.height() - if self.form == Form::Desktop { 6.0 } else { 0.0 } }
    /// How far the bar reaches out to the sides.
    pub(crate) fn width_now(&self) -> f32 { (self.dock.wide.x * (1.0 - ramp(self.over.amount(), 0.0, 0.8))).max(0.0) }
    /// The bar of a computer: its rectangle with the bubble.
    pub(crate) fn dock_rect(&self) -> Rect {
        let (s, h, k) = (self.screen, self.bar_height(), self.width_now());
        let w = lerp((s.width() - 48.0).min(600.0), s.width() - 2.0 * AIR, k).min(s.width() - 2.0 * AIR);
        Rect::from_center_size(pos2(s.center().x, s.bottom() - lerp(16.0, AIR, k) - h / 2.0), vec2(w, h))
    }
    /// Where the search panel grows from.
    pub(crate) fn address_rect(&self) -> Option<Rect> { (self.form == Form::Desktop && self.selected.is_some() && self.dock.address.is_positive()).then_some(self.dock.address) }

    pub(crate) fn dock_step(&mut self) {
        if self.form != Form::Desktop { return; }
        let mut w = self.dock.wide;
        w.go(if self.selected.is_some() { 1.0 } else { 0.0 });
        // the tabs from last time are simply there
        if self.time < 0.2 { w.set(w.to); }
        self.run(&mut w);
        self.dock.wide = w;
        if self.selected.is_none() { self.dock.views.clear(); self.dock.chosen = None; self.dock.knob = None; self.dock.address = Rect::NOTHING; self.dock.hot = None; self.dock.count = 0; }
    }

    /// Everything on the bar while there are tabs.
    pub(crate) fn row(&mut self, ui: &mut Ui, cap: Rect, solid: f32, spin: f32, bump: f32, name: f32) {
        let alpha = solid * ramp(self.width_now(), 0.45, 0.95);
        let mut d = std::mem::replace(&mut self.dock, Dock::new());
        self.row_in(ui, &mut d, cap, alpha, spin, bump, name);
        self.dock = d;
    }

    #[allow(clippy::too_many_arguments)]
    fn row_in(&mut self, ui: &mut Ui, d: &mut Dock, cap: Rect, alpha: f32, spin: f32, bump: f32, name: f32) {
        let Some(t) = self.current() else { return };
        let (id, back, forward, loading, private) = (t.id, t.back, t.forward, t.loading, t.private);
        let p = self.p;
        let painter = ui.painter().with_clip_rect(cap.expand2(vec2(0.0, 2.0)).intersect(ui.painter().clip_rect()));
        let live = alpha > 0.6;
        let y = cap.center().y;
        let size = (cap.height() - 14.0).min(40.0);
        let mut hot = None;
        let lit = |on: bool| a(p.content, alpha * if on { 1.0 } else { 0.28 });

        // ---- back, forward, reload
        let mut press = |ui: &Ui, painter: &Painter, x: f32, key: &'static str, on: bool, says: (&'static str, &'static str)| -> (Rect, bool) {
            let r = Rect::from_center_size(pos2(x, y), Vec2::splat(size));
            let q = ui.interact(if live { r } else { Rect::NOTHING }, ui.scope_id().with(("dock", key)), Sense::click());
            let v = ui.ctx().animate_bool_with_time(q.id, q.hovered() && on, 0.10);
            let down = q.is_pointer_button_down_on() && on;
            if v > 0.0 { painter.rect_filled(if down { r.shrink(1.5) } else { r }, draw::radius(size / 2.0), a(p.hover, alpha * v * if down { 2.4 } else { 1.7 })); }
            if q.hovered() { hot = Some((Hot::Tip(says.0, says.1), r)); }
            (r, q.clicked() && on)
        };
        let mut x = cap.left() + 8.0 + size / 2.0;
        let (r, go) = press(ui, &painter, x, "back", back, (tr("Wstecz", "Back"), "Alt ←"));
        draw::glyph(&painter, r.center(), icon::ARROW_LEFT, 19.0, lit(back));
        if go { self.cmds.push(Cmd::Back { id }); }
        x += size + 2.0;
        let (r, go) = press(ui, &painter, x, "forward", forward, (tr("Dalej", "Forward"), "Alt →"));
        draw::glyph(&painter, r.center(), icon::ARROW_RIGHT, 19.0, lit(forward));
        if go { self.cmds.push(Cmd::Forward { id }); }
        x += size + 2.0;
        let (r, go) = press(ui, &painter, x, "reload", true, if loading { (tr("Zatrzymaj", "Stop"), "Esc") } else { (tr("Odśwież", "Reload"), "Ctrl R") });
        if loading && spin >= 1.0 { draw::glyph(&painter, r.center(), icon::X, 17.0, lit(true)); } else {
            let turn = std::f32::consts::TAU * if spin < 1.0 { 1.0 - (1.0 - spin).powi(3) } else { 0.0 };
            let g = draw::line(&painter, icon::ARROW_CLOCKWISE, draw::text(19.0), lit(true), 40.0);
            let at = Align2::CENTER_CENTER.anchor_size(r.center(), g.size());
            painter.add(egui::epaint::TextShape::new(at.min, g, lit(true)).with_angle_and_anchor(turn, Align2::CENTER_CENTER));
        }
        if go { if loading { self.cmds.push(Cmd::Stop { id }); if let Some(t) = self.tab_mut(id) { t.loading = false; } } else { self.reload(false); } }
        x += size / 2.0 + 6.0;

        // ---- on the right: the menu and the overview
        let mut right = cap.right() - 8.0 - size / 2.0;
        let (r, go) = press(ui, &painter, right, "more", true, (tr("Menu", "Menu"), "Alt F"));
        draw::glyph(&painter, r.center(), icon::DOTS_THREE, 23.0, lit(true));
        if go { self.crank.toggle(); }
        right -= size + 2.0;
        let n = self.deck(private).len();
        let (r, go) = press(ui, &painter, right, "cards", true, (tr("Wszystkie karty", "All tabs"), "Ctrl ⇧ A"));
        let k = 1.0 + 0.25 * bump;
        let c = Rect::from_center_size(r.center(), Vec2::splat(19.0 * k));
        painter.rect_stroke(c, draw::radius(6.0), Stroke::new(1.6, mix(lit(true), p.ink, bump)), StrokeKind::Middle);
        painter.text(c.center(), Align2::CENTER_CENTER, if n > 99 { "∞".into() } else { n.to_string() }, draw::bold(if n > 9 { 10.0 } else { 11.0 }), lit(true));
        if go { self.toggle_overview(); }
        right -= size / 2.0 + 6.0;

        // ---- the address
        let room = right - x;
        let want = (cap.width() * 0.21).clamp(110.0, 330.0);
        // many tabs push it together a little
        let want = (want - 16.0 * (n as f32 - 4.0).clamp(0.0, 8.0)).max(want.min(180.0)).min(room * 0.6);
        d.address_w.go(want);
        if d.count == 0 { d.address_w.set(want); }
        self.run(&mut d.address_w);
        let ad = Rect::from_min_max(pos2(x, y - size / 2.0), pos2(x + d.address_w.x, y + size / 2.0));
        d.address = ad;
        self.address(ui, &painter, d, ad, alpha, live, name);
        x = ad.right() + 8.0;

        // ---- the tabs
        let all = Rect::from_min_max(pos2(x, cap.top()), pos2(right, cap.bottom()));
        if all.width() > 24.0 { self.tab_row(ui, d, all, alpha, live, &mut hot); }
        self.tips(ui, d, hot, cap);
    }

    #[allow(clippy::too_many_arguments)]
    fn address(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect, alpha: f32, live: bool, name: f32) {
        let Some(t) = self.current() else { return };
        let p = self.p;
        let (url, loading) = (t.url.clone(), t.loading);
        let liked = self.store.is_favorite(&url);
        // the heart is a button of its own; the rest is the bar's, so it can still be dragged
        let heart = Rect::from_center_size(pos2(r.right() - 19.0, r.center().y), Vec2::splat(30.0));
        let over = live && ui.input(|i| i.pointer.hover_pos()).is_some_and(|q| r.contains(q)) && !self.busy();
        d.address_hover = ease(d.address_hover, if over { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
        let rad = r.height() / 2.0;
        painter.rect_filled(r, draw::radius(rad), a(p.chip, alpha * (1.0 + 0.5 * d.address_hover)));
        painter.rect_stroke(r, draw::radius(rad), Stroke::new(1.0, a(mix(p.outline, p.accent, 0.5 * d.address_hover), alpha)), StrokeKind::Inside);
        let shown = 1.0 - name.abs().min(1.0);
        let clip = painter.with_clip_rect(r.shrink2(vec2(6.0, 0.0)));
        let c = r.center().y;
        let dx = name * 26.0;
        let (g, ink, words, rest) = match urls::search_query(&url) {
            Some(q) => (icon::MAGNIFYING_GLASS, p.secondary, q, String::new()),
            None if url.is_empty() => (icon::GLOBE, p.secondary, tr("Nowa karta", "New tab").into(), String::new()),
            None => {
                let safe = url.starts_with("https://");
                let bare = url.split_once("://").map_or(url.as_str(), |x| x.1).trim_start_matches("www.");
                let cut = bare.find('/').unwrap_or(bare.len());
                let (h, tail) = bare.split_at(cut);
                (if safe { icon::LOCK_SIMPLE } else { icon::LOCK_SIMPLE_OPEN }, if safe { p.secondary } else { p.danger }, h.to_owned(), if tail == "/" { String::new() } else { tail.to_owned() })
            }
        };
        draw::glyph(&clip, pos2(r.left() + 19.0, c), g, 15.0, a(ink, alpha));
        let end = r.right() - if liked || d.address_hover > 0.01 { 36.0 } else { 12.0 };
        let left = r.left() + 34.0;
        let g = draw::line(&clip, &words, draw::semi(14.0), a(p.content, alpha * shown), end - left);
        let w = g.size().x;
        let clip = clip.with_clip_rect(Rect::from_min_max(pos2(left - 3.0, r.top()), pos2(end, r.bottom())).intersect(clip.clip_rect()));
        draw::put(&clip, g, pos2(left + dx, c), Align2::LEFT_CENTER);
        if !rest.is_empty() && end - left - w > 24.0 { let g = draw::fading(&clip, &rest, draw::text(14.0), a(p.secondary, alpha * shown * 0.9), end - left - w); draw::put(&clip, g, pos2(left + w + dx, c), Align2::LEFT_CENTER); }
        if liked || d.address_hover > 0.01 {
            let q = ui.interact(if live { heart } else { Rect::NOTHING }, ui.scope_id().with("dock heart"), Sense::click());
            if q.hovered() { painter.rect_filled(heart, draw::radius(15.0), a(p.hover, alpha * 1.7)); }
            let k = if liked { 1.0 } else { d.address_hover };
            if liked { draw::glyph_filled(painter, heart.center(), fill::HEART, 16.0, a(Color32::from_rgb(0xFF, 0x4D, 0x6D), alpha)); } else { draw::glyph(painter, heart.center(), icon::HEART, 16.0, a(p.secondary, alpha * k)); }
            if q.clicked() { self.toggle_favorite(); }
        }
        // a small light runs along the lower edge while the page loads
        if loading {
            let s = self.time * 0.85;
            let f = s.fract() as f32;
            let there = if s as i64 % 2 == 0 { f } else { 1.0 - f };
            let e = there * there * (3.0 - 2.0 * there);
            let w = (30.0 + 60.0 * (f * std::f32::consts::PI).sin()).min(r.width() * 0.5);
            let q = Rect::from_center_size(pos2(r.left() + rad + w / 2.0 + e * (r.width() - 2.0 * rad - w), r.bottom() - 2.6), vec2(w, 2.4));
            draw::halo(painter, q.center(), 2.0, 22.0, p.accent2, 0.35 * alpha);
            painter.rect_filled(q, draw::radius(1.2), a(p.accent2, alpha));
            self.moving = true;
        }
    }

    /// Something lies over the bar, so the mouse isn't meant for it.
    fn busy(&self) -> bool { self.search.is_open() || self.panels.is_open() || self.crank.is_open() || self.over.is_open() || self.popups.menu_open() }

    fn tab_row(&mut self, ui: &mut Ui, d: &mut Dock, all: Rect, alpha: f32, live: bool, hot: &mut Option<(Hot, Rect)>) {
        let p = self.p;
        let Some(cur) = self.current().map(|t| t.id) else { return };
        let deck = self.deck(self.private());
        let n = deck.len();
        let h = (all.height() - 14.0).min(40.0);
        let y = all.center().y;
        let pointer = ui.input(|i| i.pointer.hover_pos()).filter(|q| all.contains(*q) && !self.busy());
        if pointer.is_none() || n > d.count { d.frozen = None; }
        let fit = ((all.width() + GAP) / n as f32 - GAP).clamp(NARROWEST, WIDEST).min(all.width());
        let each = d.frozen.map_or(fit, |f| f.min(WIDEST).max(NARROWEST.min(all.width())));

        // ---- who is there
        let fresh = d.count == 0 || !d.views.iter().any(|v| deck.contains(&v.id));
        if fresh { d.views.clear(); d.scroll.set(0.0); d.knob = None; d.chosen = None; }
        d.count = n;
        let before: Vec<TabId> = d.views.iter().filter(|v| !v.gone && deck.contains(&v.id)).map(|v| v.id).collect();
        let still: Vec<TabId> = deck.iter().copied().filter(|x| before.contains(x)).collect();
        let moved = before != still;
        let old = std::mem::take(&mut d.views);
        let (mut have, mut gone) = (vec![], vec![]);
        for (i, mut v) in old.into_iter().enumerate() {
            if deck.contains(&v.id) { have.push(v); } else { if !v.gone { v.gone = true; v.w.go(0.0); v.seen.go(0.0); } gone.push((i, v)); }
        }
        for (i, id) in deck.iter().enumerate() {
            match have.iter().position(|v| v.id == *id) {
                Some(k) => d.views.push(have.swap_remove(k)),
                None => {
                    let mut v = View { id: *id, w: Spring::new(if fresh { each } else { 0.0 }, 0.86, 330.0), shift: Spring::new(0.0, 0.80, 400.0), seen: Spring::new(0.0, 0.9, 260.0), base: 0.0, gone: false, hover: 0.0, cross: 0.0, shine: Shot::new(0.9), host: String::new(), name: String::new() };
                    v.seen.go(1.0);
                    if fresh { v.shift.x = 26.0 + 14.0 * i as f32; } else { v.shine.fire_in(0.12); }
                    d.views.push(v);
                }
            }
        }
        for (i, v) in gone { let at = i.min(d.views.len()); d.views.insert(at, v); }
        for v in &mut d.views {
            if !v.gone {
                v.w.go(each);
                if let Some(t) = self.tab(v.id) { v.host = t.host(); v.name = if t.title.trim().is_empty() { if t.url.is_empty() { tr("Nowa karta", "New tab").into() } else { t.host() } } else { t.title.clone() }; }
            }
            for s in [&mut v.w, &mut v.seen] { self.run(s); }
            if v.shine.step(self.dt) { self.moving = true; }
            if d.held.is_none_or(|x| x.0 != v.id) { self.run(&mut v.shift); }
        }
        d.views.retain(|v| !v.gone || v.w.x > 0.5 && v.seen.x > 0.004);
        // ---- where they lie: what changed places glides there
        let place = |views: &mut Vec<View>, glide: bool| {
            let mut x = 0.0;
            for v in views.iter_mut() {
                if glide { v.shift.x += v.base - x; }
                v.base = x;
                x += v.w.x + GAP * v.seen.x.clamp(0.0, 1.0);
            }
            x - GAP
        };
        place(&mut d.views, moved);

        // ---- the one under the finger
        let origin = ui.input(|i| i.pointer.press_origin());
        let finger = ui.input(|i| i.pointer.interact_pos());
        if let (Some((id, grab)), Some(q)) = (d.held, finger) {
            let most = (d.scroll.x + all.width() - each).max(0.0);
            // near the end of the row it carries on by itself
            let all_w = n as f32 * (each + GAP) - GAP;
            if all_w > all.width() { let by = if q.x < all.left() + 26.0 { -1.0 } else if q.x > all.right() - 26.0 { 1.0 } else { 0.0 }; if by != 0.0 { d.scroll.set((d.scroll.x + by * 520.0 * self.dt).clamp(0.0, all_w - all.width())); self.moving = true; } }
            let at = (q.x - grab - all.left() + d.scroll.x).clamp(d.scroll.x.min(0.0), most);
            if let Some(me) = d.views.iter().position(|v| v.id == id) {
                let c = at + d.views[me].w.x / 2.0;
                let to = d.views.iter().enumerate().filter(|(i, v)| *i != me && !v.gone && if *i < me { c > v.base + v.w.x } else { c > v.base }).count();
                if deck.iter().position(|x| *x == id) != Some(to) { self.move_tab(id, to); self.cmds.push(Cmd::Tick(0.4)); }
                let v = &mut d.views[me];
                v.shift.hold(at - v.base, self.dt);
            }
            self.moving = true;
        }

        // ---- the row can be longer than its place
        let long = n as f32 * (each + GAP) - GAP;
        let most = (long - all.width()).max(0.0);
        if let Some(i) = deck.iter().position(|x| *x == cur) && (d.chosen != Some(cur) || fresh) {
            let l = i as f32 * (each + GAP);
            let to = d.scroll.to.max(l + each - all.width() + if i + 1 < n { 30.0 } else { 0.0 }).min((l - if i > 0 { 30.0 } else { 0.0 }).max(0.0));
            if fresh { d.scroll.set(to.clamp(0.0, most)); } else { d.scroll.go(to); }
        }
        if pointer.is_some() && most > 0.0 {
            let w = ui.input(|i| i.smooth_scroll_delta());
            let w = if w.x.abs() > w.y.abs() { w.x } else { w.y };
            if w != 0.0 { d.scroll.go(d.scroll.to - w * 1.6); }
        }
        if d.held.is_none() { let to = d.scroll.to.clamp(0.0, most); d.scroll.go(to); }
        self.run(&mut d.scroll);
        let to_x = |x: f32| all.left() + x - d.scroll.x;

        // ---- the light under the chosen one: its edges run at different speeds, so it stretches like a drop
        let edges = |id: TabId| d.views.iter().find(|v| v.id == id).map(|v| { (v.base + v.shift.x, v.base + v.shift.x + v.w.x) });
        let mut knob = None;
        if let Some((l, r)) = edges(cur) {
            if d.chosen != Some(cur) {
                if let Some((ol, or)) = d.knob {
                    let fwd = l > ol;
                    d.left.tune(0.80, if fwd { 170.0 } else { 420.0 });
                    d.right.tune(0.80, if fwd { 420.0 } else { 170.0 });
                    d.left.x = ol - l; d.right.x = or - r;
                    d.left.go(0.0); d.right.go(0.0);
                }
                d.chosen = Some(cur);
            }
            self.run(&mut d.left);
            self.run(&mut d.right);
            let mut k = (l + d.left.x, r + d.right.x);
            // pages that are pushed by hand take it along
            if let Some(s) = self.slide.as_ref().filter(|s| s.held) && let Some((bl, br)) = s.b.and_then(edges) { let v = s.s.x.clamp(0.0, 1.0); k = (lerp(l, bl, v), lerp(r, br, v)); }
            if k.1 - k.0 < 30.0 { let m = (k.0 + k.1) / 2.0; k = (m - 15.0, m + 15.0); }
            d.knob = Some(k);
            knob = Some(Rect::from_min_max(pos2(to_x(k.0), y - h / 2.0), pos2(to_x(k.1), y + h / 2.0)));
        }
        let clip = ui.painter().with_clip_rect(all.expand2(vec2(if most > 0.0 { 0.0 } else { 3.0 }, 0.0)));
        let lamp = if p.dark { mix(p.pop, p.accent, 0.30) } else { mix(p.pop, p.accent, 0.13) };
        if let Some(k) = knob {
            let pace = ((d.left.x - d.right.x).abs() / 120.0).min(1.0);
            // it gets thinner the more it is drawn out
            let k = k.shrink2(vec2(0.0, 3.0 * pace));
            let rad = k.height() / 2.0;
            draw::halo(&clip, k.center(), k.height() * 0.4, k.width().min(160.0) * 0.6, p.accent2, 0.16 * alpha * pace);
            draw::shadow(&clip, k, rad, 10.0, if p.dark { 0.28 } else { 0.10 } * alpha);
            clip.rect_filled(k, draw::radius(rad), a(lamp, alpha));
            clip.rect_stroke(k, draw::radius(rad), Stroke::new(1.0, a(mix(p.accent, p.accent2, pace), alpha * (0.35 + 0.4 * pace))), StrokeKind::Inside);
        }

        // ---- the tabs themselves, the held one on top
        let mut order: Vec<usize> = (0..d.views.len()).collect();
        if let Some((id, _)) = d.held { order.sort_by_key(|i| d.views[*i].id == id); }
        let ctx = ui.ctx().clone();
        let (mut close, mut choose, mut mute, mut menu, mut let_go) = (None, None, None, None, false);
        for i in order {
            let held = d.held.is_some_and(|x| x.0 == d.views[i].id);
            let v = &mut d.views[i];
            let k = v.seen.x.clamp(0.0, 1.0) * alpha;
            let r = Rect::from_min_size(pos2(to_x(v.base + v.shift.x), y - h / 2.0), vec2(v.w.x.max(0.0), h));
            if r.right() < all.left() || r.left() > all.right() { continue; }
            let sel = v.id == cur;
            let near = knob.map_or(0.0, |q| ((q.right().min(r.right()) - q.left().max(r.left())) / r.width().max(1.0)).clamp(0.0, 1.0));
            let mut over = false;
            let t = self.tab(v.id).map(|t| (t.loading, t.audio, t.muted, t.live));
            let (busy, audio, muted, awake) = t.unwrap_or_default();
            if live && !v.gone {
                let q = ui.interact(r.intersect(all), ui.scope_id().with(("dock tab", v.id)), Sense::click_and_drag());
                over = q.hovered();
                // like in every browser of a computer: the press itself chooses
                // (a quick click can begin and end within one frame)
                if !sel && (q.is_pointer_button_down_on() && ui.input(|i| i.pointer.primary_pressed()) || q.clicked()) { choose = Some(v.id); }
                if q.drag_started() && ui.input(|i| i.pointer.primary_down()) && let Some(o) = origin { d.held = Some((v.id, o.x - r.left())); }
                if q.drag_stopped() && held { let_go = true; }
                if q.middle_clicked() { close = Some(v.id); }
                if q.secondary_clicked() { menu = Some((v.id, finger.map_or(r.left(), |f| f.x))); }
                // the page of the chosen one is in sight anyway
                if over && !sel { *hot = Some((Hot::Tab(v.id), r)); }
            }
            let rad = h / 2.0;
            if held { draw::shadow(&clip, r, rad, 18.0, if p.dark { 0.5 } else { 0.2 } * k); clip.rect_filled(r, draw::radius(rad), a(if sel { lamp } else { p.pop }, k)); clip.rect_stroke(r, draw::radius(rad), Stroke::new(1.2, a(p.accent, 0.5 * k)), StrokeKind::Inside); }
            if v.hover > 0.0 && near < 0.99 { clip.rect_filled(r, draw::radius(rad), a(p.hover, 1.6 * k * v.hover * (1.0 - near))); }
            // a thin line between tabs that have nothing else to tell them apart
            let rise = (1.0 - v.seen.x.clamp(0.0, 1.0)) * if v.gone { -4.0 } else { 14.0 };
            let c = y + rise;
            let small = v.w.to.max(if v.gone { v.w.x } else { 0.0 }) < 60.0;
            let ic = pos2(if small { r.center().x } else { r.left() + 21.0 }, c);
            let inner = clip.with_clip_rect(r.intersect(clip.clip_rect()));
            if busy { draw::spinner(&inner, ic, 7.5, self.time, a(p.ink, k)); self.moving = true; } else {
                let host = v.host.clone();
                let tex = self.icon(&ctx, &host);
                draw::favicon(&inner, Rect::from_center_size(ic, Vec2::splat(18.0)), tex.as_ref(), &host, k * if awake || sel { 1.0 } else { 0.72 });
            }
            let mut end = r.right() - 12.0;
            // the cross
            let show_cross = !v.gone && d.held.is_none() && (v.hover > 0.01 || sel && r.width() > 110.0);
            if show_cross {
                let x = Rect::from_center_size(pos2(r.right() - 18.0, c), Vec2::splat(24.0));
                let q = ui.interact(if live { x.intersect(all) } else { Rect::NOTHING }, ui.scope_id().with(("dock cross", v.id)), Sense::click());
                over |= q.hovered();
                v.cross = ease(v.cross, if q.hovered() { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
                let shown = k * if sel { 1.0 } else { v.hover };
                button(&inner, x, icon::X, 12.5, a(mix(p.secondary, p.content, v.cross), shown), a(p.content, 0.13 * v.cross * shown));
                if q.clicked() { close = Some(v.id); }
                end = x.left() - 2.0;
            }
            if (audio || muted) && r.width() > 100.0 {
                let s = Rect::from_center_size(pos2(end - 11.0, c), Vec2::splat(24.0));
                let q = ui.interact(if live && !v.gone { s.intersect(all) } else { Rect::NOTHING }, ui.scope_id().with(("dock sound", v.id)), Sense::click());
                over |= q.hovered();
                button(&inner, s, if muted { icon::SPEAKER_X } else { icon::SPEAKER_HIGH }, 14.0, a(if muted { p.secondary } else { p.ink }, k), a(p.content, if q.hovered() { 0.13 * k } else { 0.0 }));
                if q.clicked() { mute = Some(v.id); }
                end = s.left() - 2.0;
            }
            v.hover = ease(v.hover, if over && d.held.is_none() { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
            if !small {
                let left = r.left() + 37.0;
                let words = inner.with_clip_rect(Rect::from_min_max(pos2(left, r.top()), pos2(end, r.bottom())).intersect(inner.clip_rect()));
                // cut for the width it is going to have, so the words don't flicker on the way
                let room = (end - left + if v.gone { 200.0 } else { (v.w.to - v.w.x).max(0.0) }).max(10.0);
                let g = draw::fading(&words, &v.name, if sel { draw::semi(13.5) } else { draw::text(13.5) }, a(mix(p.secondary, p.content, (0.45 + near + 0.5 * v.hover).min(1.0)), k), room);
                draw::put(&words, g, pos2(left, c), Align2::LEFT_CENTER);
            }
            if v.shine.at < 1.0 { draw::sheen(&inner, r, rad, v.shine.now(), true, p.accent2, if p.dark { 0.30 } else { 0.45 } * k); }
        }
        // ---- more to be seen on either side
        if most > 0.0 {
            let floor = mix(p.bar, p.pop, 0.75).to_opaque();
            for (side, much) in [(false, d.scroll.x), (true, most - d.scroll.x)] {
                let s = ramp(much, 0.0, 24.0) * alpha;
                if s < 0.01 { continue; }
                let w = 26.0;
                let q = if side { Rect::from_min_max(pos2(all.right() - w, y - h / 2.0 - 1.0), pos2(all.right(), y + h / 2.0 + 1.0)) } else { Rect::from_min_max(pos2(all.left(), y - h / 2.0 - 1.0), pos2(all.left() + w, y + h / 2.0 + 1.0)) };
                draw::shaded(&clip, q, 0.0, |at| { let x = (at.x - q.left()) / w; a(floor, s * if side { x } else { 1.0 - x }) });
            }
        }

        if let_go || d.held.is_some() && !ui.input(|i| i.pointer.primary_down()) { if let Some((id, _)) = d.held.take() && let Some(v) = d.views.iter_mut().find(|v| v.id == id) { v.shift.go(0.0); } self.moving = true; }
        if let Some(id) = choose { self.turn_to(id); }
        if let Some(id) = mute { self.flip_sound(id); }
        if let Some(id) = close { d.frozen = Some(each); d.hot = None; *hot = None; self.close(id); }
        if let Some((id, x)) = menu { d.menu_of = id; self.tab_menu(id, x, all.top() - 8.0); }
    }

    pub(crate) fn flip_sound(&mut self, id: TabId) {
        let Some(t) = self.tab_mut(id) else { return };
        t.muted = !t.muted;
        let on = t.muted;
        self.cmds.push(Cmd::Mute { id, on });
    }
    /// Puts a tab at the given place of its deck.
    pub(crate) fn move_tab(&mut self, id: TabId, to: usize) {
        let Some(from) = self.tabs.iter().position(|t| t.id == id) else { return };
        let t = self.tabs.remove(from);
        let deck = self.deck(t.private);
        let at = match deck.get(to) { Some(x) => self.tabs.iter().position(|t| t.id == *x), None => deck.last().and_then(|x| self.tabs.iter().position(|t| t.id == *x)).map(|i| i + 1) }.unwrap_or(from);
        self.tabs.insert(at, t);
        self.remember();
        self.moving = true;
    }
    pub(crate) fn nudge_tab(&mut self, by: i32) {
        let Some(id) = self.selected else { return };
        let deck = self.deck(self.private());
        let Some(i) = deck.iter().position(|x| *x == id) else { return };
        let to = (i as i32 + by).clamp(0, deck.len() as i32 - 1) as usize;
        if to != i { self.move_tab(id, to); }
    }
    pub(crate) fn duplicate(&mut self, id: TabId) {
        let Some((url, private)) = self.tab(id).map(|t| (t.url.clone(), t.private)) else { return };
        if !url.is_empty() { self.bring(id); self.open(&url, private, false); }
    }

    // ---------------------------------------------------------------- the menu of a tab

    fn tab_menu(&mut self, id: TabId, x: f32, foot: f32) {
        let Some(t) = self.tab(id) else { return };
        let deck = self.deck(t.private);
        let i = deck.iter().position(|x| *x == id).unwrap_or(0);
        let it = |id, label: &str, enabled| MenuItem { id, label: label.into(), enabled, checked: false, line: label.is_empty(), items: vec![] };
        let items = vec![
            it(1, tr("Odśwież", "Reload"), true),
            it(2, tr("Duplikuj", "Duplicate"), true),
            it(3, if t.muted { tr("Włącz dźwięk", "Unmute") } else { tr("Wycisz", "Mute") }, true),
            it(4, tr("Kopiuj adres", "Copy address"), !t.url.is_empty()),
            it(-1, "", false),
            it(5, tr("Zamknij", "Close"), true),
            it(6, tr("Zamknij pozostałe", "Close the others"), deck.len() > 1),
            it(7, tr("Zamknij karty po prawej", "Close tabs to the right"), i + 1 < deck.len()),
            it(-1, "", false),
            it(8, tr("Przywróć zamkniętą", "Reopen closed tab"), !self.closed.is_empty()),
        ];
        self.popups.menu_up(OWN, pos2(x, foot), items, &mut self.cmds);
        self.moving = true;
    }
    pub(crate) fn tab_picked(&mut self, item: i32) {
        let id = self.dock.menu_of;
        let Some(t) = self.tab(id) else { return };
        let deck = self.deck(t.private);
        let i = deck.iter().position(|x| *x == id).unwrap_or(0);
        match item {
            1 => { if self.selected == Some(id) { self.reload(false); } else if t.live { if let Some(t) = self.tab_mut(id) { t.loading = true; t.error = None; } self.cmds.push(Cmd::Reload { id, hard: false }); } }
            2 => self.duplicate(id),
            3 => self.flip_sound(id),
            4 => { let u = urls::clean(&t.url); self.cmds.push(Cmd::CopyText(u)); self.popups.toast(icon::LINK, tr("Skopiowano adres", "Address copied")); }
            5 => self.close(id),
            6 | 7 => {
                self.turn_to(id);
                for x in deck.iter().enumerate().filter(|(k, x)| if item == 6 { **x != id } else { *k > i }).map(|x| *x.1).collect::<Vec<_>>() { self.close(x); }
            }
            8 => self.undo_close(),
            _ => {}
        }
    }

    // ---------------------------------------------------------------- what the mouse rests on

    fn tips(&mut self, ui: &Ui, d: &mut Dock, hot: Option<(Hot, Rect)>, cap: Rect) {
        let hot = hot.filter(|_| d.held.is_none() && !self.busy() && !ui.input(|i| i.pointer.any_down()));
        match (hot, d.hot) {
            (Some((h, r)), Some((was, _, at))) if h == was => d.hot = Some((h, r, at)),
            (Some((h, r)), _) => d.hot = Some((h, r, self.time)),
            (None, _) => d.hot = None,
        }
        // a press sends it away, and it has to be waited for again
        if ui.input(|i| i.pointer.any_down()) { d.card.x = d.card.x.min(0.29); }
        let up = d.card.x > 0.3;
        match d.hot {
            // from one tab to the next it doesn't wait again
            Some((h, r, at)) if up || self.time - at > 0.45 => {
                if d.card.x < 0.02 { d.card_at.set(r.center().x); }
                d.card_at.go(r.center().x);
                d.shown = Some((h, r));
                d.card.go(1.0);
            }
            Some((_, _, at)) => { ui.ctx().request_repaint_after_secs((0.46 - (self.time - at)).max(0.0) as f32); d.card.go(0.0); }
            None => d.card.go(0.0),
        }
        self.run(&mut d.card);
        self.run(&mut d.card_at);
        let Some((what, _)) = d.shown.filter(|_| d.card.x > 0.01) else { return };
        let p = self.p;
        let o = ramp(d.card.x, 0.0, 0.8);
        let painter = ui.painter().clone();
        let foot = cap.top() - 8.0 + 10.0 * (1.0 - d.card.x);
        let fit = |w: f32, h: f32| {
            let x = d.card_at.x.clamp(self.screen.left() + 8.0 + w / 2.0, (self.screen.right() - 8.0 - w / 2.0).max(self.screen.left() + 8.0 + w / 2.0));
            Rect::from_min_size(pos2(x - w / 2.0, foot - h), vec2(w, h))
        };
        match what {
            Hot::Tip(name, key) => {
                let g = draw::line(&painter, name, draw::semi(12.5), a(p.content, o), 260.0);
                let kw = keys_width(&painter, key);
                let r = fit(g.size().x + kw + 34.0, 34.0);
                draw::shadow(&painter, r, 14.0, 22.0, if p.dark { 0.45 } else { 0.16 } * o);
                draw::panel(&painter, r, 14.0, a(p.pop, o), a(p.outline, o));
                draw::put(&painter, g, pos2(r.left() + 13.0, r.center().y), Align2::LEFT_CENTER);
                keys(&painter, pos2(r.right() - 9.0, r.center().y), key, p, o);
            }
            Hot::Tab(id) => {
                let Some(t) = self.tab(id) else { return };
                let snap = t.snap.clone().filter(|_| self.selected != Some(id));
                let w = 252.0;
                let shot = if snap.is_some() { (w - 12.0) * 0.58 } else { 0.0 };
                let mut job = egui::text::LayoutJob::simple(t.name(), draw::semi(13.5), a(p.content, o), w - 28.0);
                job.wrap.max_rows = 2;
                let title = painter.layout_job(job);
                let th = title.size().y;
                let r = fit(w, if snap.is_some() { shot + 6.0 } else { 0.0 } + th + 40.0);
                draw::shadow(&painter, r, 18.0, 34.0, if p.dark { 0.5 } else { 0.2 } * o);
                draw::panel(&painter, r, 18.0, a(p.pop, o), a(p.outline, o));
                let mut y = r.top() + 11.0;
                if let Some(tex) = snap { draw::picture(&painter, &tex, Rect::from_min_size(r.min + vec2(6.0, 6.0), vec2(w - 12.0, shot)), 13.0, o, true); y += shot + 4.0; }
                painter.with_clip_rect(Rect::from_min_size(pos2(r.left(), y), vec2(w, th))).galley(pos2(r.left() + 14.0, y), title, p.content);
                draw::label(&painter, pos2(r.left() + 14.0, r.bottom() - 17.0), Align2::LEFT_CENTER, &t.host(), draw::text(12.5), a(p.secondary, o), w - 28.0);
            }
        }
    }

    pub fn address_place(&self) -> Rect { self.dock.address }
    /// Where a tab lies on the bar.
    pub fn tab_place(&self, i: usize) -> Option<Rect> {
        let v = self.dock.views.iter().filter(|v| !v.gone).nth(i)?;
        let g = self.geo();
        let x = self.dock.address.right() + 8.0 + v.base + v.shift.x - self.dock.scroll.x;
        Some(Rect::from_min_size(pos2(x, g.cap.top() + 7.0), vec2(v.w.x, g.cap.height() - 14.0)))
    }
}

/// Draws a shortcut such as "Ctrl ⇧ T" as little keys, ending at `end`.
pub(crate) fn keys(p: &Painter, end: Pos2, all: &str, pal: crate::theme::Palette, alpha: f32) {
    let mut x = end.x;
    for k in all.split(' ').filter(|k| !k.is_empty()).rev() {
        let g = draw::line(p, k, draw::semi(11.5), a(mix(pal.secondary, pal.content, 0.4), alpha), 90.0);
        let w = (g.size().x + 11.0).max(21.0);
        let r = Rect::from_min_size(pos2(x - w, end.y - 10.5), vec2(w, 21.0));
        p.rect_filled(r, draw::radius(7.0), a(pal.chip, alpha * 1.3));
        p.rect_stroke(r, draw::radius(7.0), Stroke::new(1.0, a(pal.outline, alpha)), StrokeKind::Inside);
        draw::put(p, g, r.center(), Align2::CENTER_CENTER);
        x -= w + 3.0;
    }
}
pub(crate) fn keys_width(p: &Painter, all: &str) -> f32 { all.split(' ').filter(|k| !k.is_empty()).map(|k| (draw::line(p, k, draw::semi(11.5), Color32::WHITE, 90.0).size().x + 11.0).max(21.0) + 3.0).sum() }

/// Every shortcut of the browser, as shown in the settings.
pub(crate) fn shortcuts() -> Vec<(&'static str, Vec<(&'static str, &'static str)>)> {
    vec![
        (tr("KARTY", "TABS"), vec![
            ("Ctrl T", tr("Nowa karta", "New tab")),
            ("Ctrl W", tr("Zamknij kartę", "Close the tab")),
            ("Ctrl ⇧ T", tr("Przywróć zamkniętą", "Reopen closed tab")),
            ("Ctrl Tab", tr("Następna karta", "Next tab")),
            ("Ctrl ⇧ Tab", tr("Poprzednia karta", "Previous tab")),
            ("Ctrl 1…8", tr("Karta o tym numerze", "The tab with this number")),
            ("Ctrl 9", tr("Ostatnia karta", "The last tab")),
            ("Ctrl ⇧ PgUp", tr("Przesuń kartę w lewo", "Move the tab left")),
            ("Ctrl ⇧ PgDn", tr("Przesuń kartę w prawo", "Move the tab right")),
            ("Alt K", tr("Duplikuj kartę", "Duplicate the tab")),
            ("Ctrl M", tr("Wycisz kartę", "Mute the tab")),
            ("Ctrl ⇧ A", tr("Wszystkie karty", "All tabs")),
            ("Ctrl ⇧ N", tr("Karta prywatna", "Private tab")),
        ]),
        (tr("ADRES I SZUKANIE", "ADDRESS AND SEARCH"), vec![
            ("Ctrl L", tr("Wpisz adres lub szukaj", "Type an address or search")),
            ("Alt Enter", tr("Otwórz wpisane w nowej karcie", "Open what you typed in a new tab")),
            ("Alt C", tr("Kopiuj adres strony", "Copy the address of the page")),
            ("Ctrl F", tr("Znajdź na stronie", "Find in page")),
            ("Ctrl G", tr("Następne trafienie", "Next match")),
            ("Ctrl ⇧ G", tr("Poprzednie trafienie", "Previous match")),
        ]),
        (tr("STRONA", "PAGE"), vec![
            ("Alt ←", tr("Wstecz", "Back")),
            ("Alt →", tr("Dalej", "Forward")),
            ("Ctrl R", tr("Odśwież", "Reload")),
            ("Ctrl ⇧ R", tr("Odśwież bez pamięci podręcznej", "Reload without the cache")),
            ("Ctrl +", tr("Powiększ", "Zoom in")),
            ("Ctrl -", tr("Pomniejsz", "Zoom out")),
            ("Ctrl 0", tr("Zwykła wielkość", "Normal size")),
            ("Ctrl D", tr("Dodaj do ulubionych", "Add to favourites")),
            ("Alt N", tr("Ciemna strona", "Dark page")),
            ("Alt P", tr("Obraz w obrazie", "Picture in picture")),
            ("Ctrl P", tr("Drukuj", "Print")),
            ("F12", tr("Narzędzia programisty", "Developer tools")),
        ]),
        (tr("FROST", "FROST"), vec![
            ("Alt F", tr("Menu", "Menu")),
            ("Alt B", tr("Schowaj lub pokaż pasek", "Hide or show the bar")),
            ("F11", tr("Pełny ekran", "Full screen")),
            ("Ctrl H", tr("Historia", "History")),
            ("Ctrl J", tr("Pobrane", "Downloads")),
            ("Ctrl ⇧ O", tr("Ulubione", "Favourites")),
            ("Ctrl ,", tr("Ustawienia", "Settings")),
            ("F1", tr("Ta lista", "This list")),
            ("Ctrl ⇧ W", tr("Zamknij okno", "Close the window")),
        ]),
    ]
}
