//! The bar of a computer: a panel that is always there, on any side of the window. It holds the address,
//! the buttons, the favourites and every open tab.
use crate::{app::{Cmd, Form, Frost, MenuItem, STRIP, TabId}, bar::{button, ease}, draw::{self, fill, icon}, i18n::tr, math::{Spring, ramp}, menu::Act, store::{Glow, Plus, Side, Style, TabLook, Tool}, theme::{a, mix}, urls};
use egui::{Align2, Color32, Painter, Pos2, Rect, Sense, Stroke, StrokeKind, Ui, Vec2, pos2, vec2};

/// What the menu of a tab is known by; the platform's menus never have this number.
pub(crate) const OWN: u64 = u64::MAX;
const GAP: f32 = 4.0;
const WIDEST: f32 = 224.0;
const NARROWEST: f32 = 104.0;
/// Air inside the panel.
const PAD: f32 = 10.0;
const SLIM: f32 = 62.0;
/// How high the bar along the top is.
const TOP: f32 = 50.0;
const WHITE: Color32 = Color32::WHITE;

/// One tab as it is seen, also for a moment after it was closed. Lengths run along the row of tabs.
struct View { id: TabId, w: Spring, shift: Spring, seen: Spring, base: f32, gone: bool, hover: f32, cross: f32, host: String, name: String }

#[derive(Clone, Copy, PartialEq)]
pub(crate) enum Hot { Tab(TabId), Tip(&'static str, &'static str), Pin(u32) }

/// The things about the layout that make the panel glide to a new place when they change.
type Shape = (Side, Style, bool, bool, bool, bool, [i32; 2]);

pub(crate) struct Dock {
    /// Where the panel is right now.
    pub rect: Rect,
    /// Where it belongs.
    pub home: Rect,
    from: Rect,
    glide: Spring,
    shape: Option<Shape>,
    views: Vec<View>,
    scroll: Spring,
    /// How far the edges of the light under the chosen tab are from where they belong.
    left: Spring,
    right: Spring,
    chosen: Option<TabId>,
    knob: Option<(f32, f32)>,
    /// Tabs keep their length while they are being closed with the mouse, so the next cross comes under it.
    frozen: Option<f32>,
    count: usize,
    pub held: Option<(TabId, f32)>,
    row: Rect,
    /// The pages with a place of their own: where they are, how they lie and which one is in the hand.
    pub pins: Rect,
    pub pin_size: (f32, f32),
    pub pin_views: Vec<crate::pins::PinView>,
    pub pin_scroll: Spring,
    pub pin_held: Option<(u32, Vec2)>,
    pub hot: Option<(Hot, Rect, f64)>,
    pub now: Option<(Hot, Rect)>,
    card: Spring,
    card_at: Spring,
    shown: Option<Hot>,
    /// The button the note belongs to, when that is on the bar along the top.
    under: Option<Rect>,
    pub menu_of: TabId,
    address: Rect,
    address_hover: f32,
    /// Where the search for a new tab and the menu grow from.
    pub plus: Rect,
    pub more: Rect,
    max: Rect,
    pulling: Option<f32>,
}

impl Dock {
    pub fn new() -> Self {
        let r = Rect::from_min_size(Pos2::ZERO, Vec2::ZERO);
        Dock {
            rect: r, home: r, from: r, glide: Spring::new(1.0, 1.0, 420.0), shape: None, views: vec![], scroll: Spring::new(0.0, 1.0, 260.0), left: Spring::new(0.0, 1.0, 800.0), right: Spring::new(0.0, 1.0, 800.0),
            chosen: None, knob: None, frozen: None, count: 0, held: None, row: r, pins: r, pin_size: (0.0, 0.0), pin_views: vec![], pin_scroll: Spring::new(0.0, 1.0, 260.0), pin_held: None, hot: None, now: None, card: Spring::new(0.0, 1.0, 900.0), card_at: Spring::new(0.0, 1.0, 800.0), shown: None, under: None, menu_of: 0,
            address: Rect::NOTHING, address_hover: 0.0, plus: r, more: r, max: Rect::NOTHING, pulling: None,
        }
    }
    /// The button that makes the window fill the screen.
    pub fn max_button(&self) -> Rect { self.max }
}

/// One button of the panel.
struct Key { name: &'static str, on: bool, says: (&'static str, &'static str) }

impl Frost {
    pub(crate) fn bar_height(&self) -> f32 { self.store.prefs.bar.height() }
    fn slim(&self) -> bool { self.store.prefs.narrow() }
    /// The address and the buttons have a bar of their own along the top.
    pub(crate) fn topped(&self) -> bool { self.form == Form::Desktop && self.store.prefs.top_bar && !self.fullscreen }
    /// The window's buttons have a strip of their own along the top.
    pub(crate) fn strip_height(&self) -> f32 {
        let p = &self.store.prefs;
        if self.fullscreen { 0.0 } else if self.topped() { TOP } else if p.corner || p.side == Side::Bottom || self.slim() { STRIP } else { 0.0 }
    }

    /// Decides where the panel and the page are.
    pub(crate) fn plan(&mut self) {
        let s = self.screen;
        if self.fullscreen { self.area = s; return; }
        let p = self.store.prefs.clone();
        let (g, strip) = (p.gap, self.strip_height());
        let body = Rect::from_min_max(s.min + vec2(0.0, strip), s.max);
        let top = body.top() + if strip > 0.0 { 0.0 } else { g };
        let w = if self.slim() { SLIM } else { p.width.min((s.width() * 0.45).max(200.0)) };
        let h = self.bar_height();
        let home = match p.side {
            Side::Left => Rect::from_min_max(pos2(s.left() + g, top), pos2(s.left() + g + w, s.bottom() - g)),
            Side::Right => Rect::from_min_max(pos2(s.right() - g - w, top), pos2(s.right() - g, s.bottom() - g)),
            Side::Top => Rect::from_min_size(pos2(s.left() + g, top), vec2(s.width() - 2.0 * g, h)),
            Side::Bottom => Rect::from_min_size(pos2(s.left() + g, s.bottom() - g - h), vec2(s.width() - 2.0 * g, h)),
        };
        let shape = (p.side, p.style, self.slim(), p.corner, p.brand, p.top_bar, [p.gap as i32, p.bar.height() as i32]);
        if self.dock.shape.is_some_and(|x| x != shape) { self.dock.from = self.dock.rect; self.dock.glide.x = 0.0; self.dock.glide.v = 0.0; self.dock.glide.go(1.0); self.dock.views.clear(); self.dock.knob = None; }
        self.dock.shape = Some(shape);
        let mut k = self.dock.glide;
        self.run(&mut k);
        self.dock.glide = k;
        self.dock.home = home;
        self.dock.rect = if k.moving() { crate::math::lerp_rect(self.dock.from, home, k.x) } else { home };

        // the page lies next to the panel; with `Over` its colour goes on underneath
        let card = p.style != Style::Over;
        let (out, low) = if card { (g, g) } else { (0.0, 0.0) };
        let mut r = Rect::from_min_max(pos2(body.left() + out, if strip > 0.0 { body.top() } else { body.top() + out }), pos2(body.right() - out, body.bottom() - low));
        match p.side { Side::Left => r.min.x = home.right() + g, Side::Right => r.max.x = home.left() - g, Side::Top => r.min.y = home.bottom() + g, Side::Bottom => r.max.y = home.top() - g }
        if r.width() < 40.0 { r.max.x = r.min.x + 40.0; }
        if r.height() < 40.0 { r.max.y = r.min.y + 40.0; }
        self.area = r;
    }

    /// The whole panel.
    pub(crate) fn dock(&mut self, ui: &mut Ui) {
        let mut d = std::mem::replace(&mut self.dock, Dock::new());
        self.dock.home = d.home;
        let (sx, _, name) = self.bar.beat(self.dt, self.store.prefs.reduce_motion, &mut self.moving);
        d.now = None;
        d.max = Rect::NOTHING;
        if self.selected.is_none() { d.views.clear(); d.chosen = None; d.knob = None; d.count = 0; d.held = None; }
        let (p, pr) = (self.p, self.store.prefs.clone());
        let r = d.rect;
        let up = pr.side.upright();
        let painter = ui.painter().clone();
        let rad = pr.round.min(r.width() / 2.0).min(r.height() / 2.0);
        self.surface(&painter, r, rad);
        ui.interact(r, ui.scope_id().with("dock body"), Sense::click());
        let clip = painter.with_clip_rect(r.intersect(painter.clip_rect()));
        if self.topped() { self.top_bar(ui, &painter, &mut d, sx, name); }
        if up { self.upright(ui, &clip, &mut d, sx, name); } else { self.level(ui, &clip, &mut d, sx, name); }
        if up && !self.slim() { self.edge(ui, &mut d); }
        let _ = p;
        self.tips(ui, &mut d);
        // what was asked of the panel while it was drawn
        let asked = std::mem::replace(&mut self.dock, d);
        if asked.menu_of != 0 { self.dock.menu_of = asked.menu_of; }
    }

    /// What the panel is made of.
    fn surface(&mut self, painter: &Painter, r: Rect, rad: f32) {
        let (p, pr) = (self.p, &self.store.prefs);
        if pr.style == Style::Plain { return; }
        let k = pr.fill / 100.0;
        if pr.shadow {
            draw::shadow(painter, r, rad, 34.0, if p.dark { 0.34 } else { 0.13 } * (0.35 + 0.65 * k));
            draw::shadow(painter, r, rad, 8.0, if p.dark { 0.20 } else { 0.05 } * (0.35 + 0.65 * k));
        }
        let c = mix(p.dock, p.accent, pr.tint / 100.0 * 0.42);
        draw::panel(painter, r, rad, a(c, k), a(p.outline, 0.5 + 0.5 * k));
    }

    /// The inner edge can be taken and pulled, which makes the panel wider or narrower.
    fn edge(&mut self, ui: &Ui, d: &mut Dock) {
        let left = self.store.prefs.side == Side::Left;
        let x = if left { d.rect.right() } else { d.rect.left() };
        let r = Rect::from_center_size(pos2(x + if left { 3.0 } else { -3.0 }, d.rect.center().y), vec2(9.0, d.rect.height() - 40.0));
        if self.busy() { return; }
        self.hits.push(r);
        let q = ui.interact(r, ui.scope_id().with("dock edge"), Sense::click_and_drag());
        if q.hovered() || d.pulling.is_some() {
            ui.ctx().set_cursor_icon(egui::CursorIcon::ResizeHorizontal);
            let l = Rect::from_center_size(pos2(x + if left { 3.5 } else { -3.5 }, d.rect.center().y), vec2(3.0, 44.0));
            ui.painter().rect_filled(l, draw::radius(1.5), a(self.p.ink, if d.pulling.is_some() { 0.9 } else { 0.5 }));
        }
        let at = ui.input(|i| i.pointer.interact_pos());
        if q.drag_started() && let Some(o) = ui.input(|i| i.pointer.press_origin()) { d.pulling = Some(o.x - x); }
        if let (Some(grab), Some(at)) = (d.pulling, at) {
            let to = at.x - grab;
            self.store.prefs.width = (if left { to - d.rect.left() } else { d.rect.right() - to }).clamp(200.0, 380.0).round();
            self.moving = true;
            if !ui.input(|i| i.pointer.primary_down()) { d.pulling = None; self.prefs_changed(); }
        }
        if q.double_clicked() { self.store.prefs.width = crate::store::Prefs::default().width; self.prefs_changed(); }
    }

    /// Something lies over the panel, so the mouse isn't meant for it.
    pub(crate) fn busy(&self) -> bool { self.search.is_open() || self.panels.is_open() || self.crank.is_open() || self.popups.menu_open() }

    /// A round button without any words.
    fn tap(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect, k: Key) -> bool {
        self.grips.push(r);
        let q = ui.interact(r, ui.scope_id().with(("dock", k.name)), Sense::click());
        let v = ui.ctx().animate_bool_with_time(q.id, q.hovered() && k.on, 0.10);
        let down = q.is_pointer_button_down_on() && k.on;
        let rad = self.store.prefs.tab_round.min(r.height() / 2.0);
        if v > 0.0 { painter.rect_filled(if down { r.shrink(1.5) } else { r }, draw::radius(rad), a(self.p.hover, v * if down { 2.4 } else { 1.7 })); }
        if q.hovered() && !k.says.0.is_empty() { d.now = Some((Hot::Tip(k.says.0, k.says.1), r)); }
        q.clicked() && k.on
    }
    fn lit(&self, on: bool) -> Color32 { a(self.p.content, if on { 1.0 } else { 0.28 }) }

    fn back_key(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect) {
        let (id, on) = self.current().map_or((0, false), |t| (t.id, t.back));
        let go = self.tap(ui, painter, d, r, Key { name: "back", on, says: (tr("Wstecz", "Back"), "Alt ←") });
        draw::glyph(painter, r.center(), icon::ARROW_LEFT, 18.0, self.lit(on));
        if go { self.cmds.push(Cmd::Back { id }); }
    }
    fn forward_key(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect) {
        let (id, on) = self.current().map_or((0, false), |t| (t.id, t.forward));
        let go = self.tap(ui, painter, d, r, Key { name: "forward", on, says: (tr("Dalej", "Forward"), "Alt →") });
        draw::glyph(painter, r.center(), icon::ARROW_RIGHT, 18.0, self.lit(on));
        if go { self.cmds.push(Cmd::Forward { id }); }
    }
    fn reload_key(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect, spin: f32) {
        let (id, loading, on) = self.current().map_or((0, false, false), |t| (t.id, t.loading, true));
        let go = self.tap(ui, painter, d, r, Key { name: "reload", on, says: if loading { (tr("Zatrzymaj", "Stop"), "Esc") } else { (tr("Odśwież", "Reload"), "Ctrl R") } });
        if loading && spin >= 1.0 { draw::glyph(painter, r.center(), icon::X, 16.0, self.lit(true)); } else {
            let turn = std::f32::consts::TAU * if spin < 1.0 { 1.0 - (1.0 - spin).powi(3) } else { 0.0 };
            let g = draw::line(painter, icon::ARROW_CLOCKWISE, draw::text(18.0), self.lit(on), 40.0);
            let at = Align2::CENTER_CENTER.anchor_size(r.center(), g.size());
            painter.add(egui::epaint::TextShape::new(at.min, g, self.lit(on)).with_angle_and_anchor(turn, Align2::CENTER_CENTER));
        }
        if go { if loading { self.cmds.push(Cmd::Stop { id }); if let Some(t) = self.tab_mut(id) { t.loading = false; } } else { self.reload(false); } }
    }
    fn more_key(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect) {
        d.more = r;
        let go = self.tap(ui, painter, d, r, Key { name: "more", on: true, says: (tr("Menu", "Menu"), "Alt F") });
        draw::glyph(painter, r.center(), icon::DOTS_THREE, 22.0, self.lit(true));
        if go { self.crank.toggle(); }
    }
    fn files_key(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect) {
        let go = self.tap(ui, painter, d, r, Key { name: "files", on: true, says: (tr("Pobrane", "Downloads"), "Ctrl J") });
        let landed = self.bar.landed_now();
        let (g, c) = if landed > 0.0 { (icon::CHECK, mix(self.lit(true), self.p.good, landed)) } else { (icon::DOWNLOAD_SIMPLE, self.lit(true)) };
        match self.downloading() {
            Some(done) => { draw::glyph(painter, r.center(), icon::ARROW_DOWN, 13.0, self.p.ink); crate::bar::ring(painter, r.center(), 11.0, done, self.time, self.p.accent); self.moving = true; }
            None => draw::glyph(painter, r.center(), g, 18.0, c),
        }
        if go { self.act(Act::Downloads); }
    }
    /// One of the buttons people choose for themselves.
    fn tool_key(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect, t: Tool) {
        if !self.busy() && let Some(q) = ui.input(|i| if i.pointer.secondary_clicked() { i.pointer.interact_pos() } else { None }) && r.contains(q) {
            d.menu_of = Tool::ALL.iter().position(|x| *x == t).unwrap_or(0) as u32;
            let it = |id: i32, label: &str| MenuItem { id: crate::pins::MENU + id, label: label.into(), enabled: true, checked: false, line: false, items: vec![] };
            self.tell_menu(q, vec![it(50, tr("Ułóż ikonki…", "Arrange the icons…")), it(51, tr("Schowaj tę ikonkę", "Put this icon away"))]);
        }
        if t == Tool::Downloads { self.files_key(ui, painter, d, r); return; }
        let (g, name, act, key) = crate::tools::about(t);
        let on = match t { Tool::Undo => !self.closed.is_empty(), Tool::Dark | Tool::Copy | Tool::Send => self.selected.is_some(), _ => true };
        let go = self.tap(ui, painter, d, r, Key { name: act.0, on, says: (name, key) });
        let lit = t == Tool::Dark && self.current().is_some_and(|t| t.dark);
        draw::glyph(painter, r.center(), g, 18.0, if lit { self.p.ink } else { self.lit(on) });
        // a small light while the phone is around
        if t == Tool::Phone && self.linked.up { painter.circle_filled(r.center() + vec2(7.0, -8.0), 3.0, self.p.good); }
        if go { self.act(act.1); }
    }
    /// Those at the end of the bar; the one for downloads comes by itself while something is on its way.
    fn foot_tools(&self) -> Vec<Tool> {
        let mut all = self.store.prefs.foot();
        if !all.contains(&Tool::Downloads) && !self.store.prefs.top_tools.contains(&Tool::Downloads) && (self.downloading().is_some() || self.bar.landed_now() > 0.0) { all.push(Tool::Downloads); }
        all
    }
    fn window_keys(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, right: f32, y: f32) {
        for (i, (g, cmd, name)) in [(icon::MINUS, Cmd::Minimize, "min"), (if self.maximized { icon::COPY_SIMPLE } else { icon::SQUARE }, Cmd::Maximize, "max"), (icon::X, Cmd::CloseWindow, "close")].into_iter().enumerate() {
            let r = Rect::from_center_size(pos2(right - 15.0 - 32.0 * (2 - i) as f32, y), Vec2::splat(30.0));
            if i == 1 { d.max = r; }
            self.grips.push(r);
            let q = ui.interact(r, ui.scope_id().with(("dock", name)), Sense::click());
            let v = ui.ctx().animate_bool_with_time(q.id, q.hovered(), 0.10);
            if v > 0.0 { painter.circle_filled(r.center(), 15.0, if i == 2 { a(Color32::from_rgb(0xE8, 0x3B, 0x41), v) } else { a(self.p.hover, 1.8 * v) }); }
            draw::glyph(painter, r.center(), g, 12.5, if i == 2 { mix(self.p.secondary, WHITE, v) } else { mix(self.p.secondary, self.p.content, v) });
            if q.clicked() { self.cmds.push(cmd); }
        }
    }
    fn mark(&self, painter: &Painter, at: Pos2, size: f32) {
        crate::panels::logo(painter, Rect::from_center_size(at, Vec2::splat(size)), 1.0);
    }

    // ---------------------------------------------------------------- along the top

    /// The buttons, the address in the middle, and the menu next to the window's own buttons.
    fn top_bar(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, spin: f32, name: f32) {
        let pr = self.store.prefs.clone();
        let was = self.p;
        // it lies on the colour of the page, which may be light in a dark Frost and the other way round
        let dark = self.floor_dark();
        if dark != was.dark {
            self.p = crate::theme::Palette::new(dark, pr.accent, pr.hue);
            self.p.secondary = mix(self.p.secondary, self.p.content, 0.4);
        }
        let s = self.screen;
        let y = s.top() + TOP / 2.0;
        let tight = s.width() < 620.0;
        let b = |x: f32| Rect::from_center_size(pos2(x, y), Vec2::splat(36.0));
        // the first button stands over the pictures of the tabs
        let mut x = s.left() + if pr.side == Side::Left { pr.gap + SLIM / 2.0 } else { pr.gap.max(4.0) + 18.0 };
        if pr.side.upright() && !tight {
            let r = b(x);
            let says = (if pr.slim { tr("Rozwiń pasek", "Widen the bar") } else { tr("Zwiń do ikon", "Only icons") }, "Alt S");
            let go = self.tap(ui, painter, d, r, Key { name: "slim", on: true, says });
            draw::glyph(painter, r.center(), icon::SIDEBAR_SIMPLE, 18.0, self.lit(true));
            if go { self.flip_slim(); }
            x += 38.0;
        }
        self.back_key(ui, painter, d, b(x)); x += 38.0;
        if !tight { self.forward_key(ui, painter, d, b(x)); x += 38.0; }
        self.reload_key(ui, painter, d, b(x), spin); x += 18.0;

        // the strip draws the window's buttons, three of 46 points
        let mut right = s.right() - 138.0 - 6.0 - 18.0;
        self.more_key(ui, painter, d, b(right)); right -= 38.0;
        if !tight {
            // the address keeps its room
            let most = (((s.width() - 760.0) / 38.0).max(0.0) as usize).min(pr.top_tools.len());
            for t in pr.top_tools[..most].iter().rev() { self.tool_key(ui, painter, d, b(right), *t); right -= 38.0; }
        }
        right += 18.0;

        let (from, to) = (x + 12.0, right - 12.0);
        let w = pr.address.min(to - from).max(40.0);
        let mid = s.center().x.min(to - w / 2.0).max(from + w / 2.0);
        let ad = Rect::from_center_size(pos2(mid, y), vec2(w, 36.0));
        d.address = ad;
        self.address(ui, painter, d, ad, name);
        self.p = was;
    }
    pub(crate) fn flip_slim(&mut self) {
        if !self.store.prefs.side.upright() { return; }
        self.store.prefs.slim = !self.store.prefs.slim;
        self.crank.shut();
        self.prefs_changed();
    }

    // ---------------------------------------------------------------- standing on a side

    fn upright(&mut self, ui: &mut Ui, painter: &Painter, d: &mut Dock, spin: f32, name: f32) {
        let pr = self.store.prefs.clone();
        let p = self.p;
        let slim = self.slim();
        let pad = if slim { 8.0 } else { PAD };
        let r = d.rect.shrink(pad);
        let mid = r.center().x;
        let mut y = r.top();
        let own_buttons = self.strip_height() == 0.0;

        // ---- the head moves the window
        if pr.brand || own_buttons {
            let head = Rect::from_min_max(pos2(d.rect.left(), d.rect.top()), pos2(d.rect.right(), y + 34.0));
            self.holds.push(head);
            let c = y + 17.0;
            if pr.brand {
                if slim { self.mark(painter, pos2(mid, c), 30.0); } else {
                    self.mark(painter, pos2(r.left() + 17.0, c), 26.0);
                    let private = self.private();
                    let room = r.width() - 40.0 - if own_buttons { 100.0 } else { 0.0 };
                    draw::label(painter, pos2(r.left() + 38.0, c), Align2::LEFT_CENTER, if private { tr("Prywatnie", "Private") } else { "Frost" }, draw::bold(15.5), p.content, room);
                }
            }
            if own_buttons { self.window_keys(ui, painter, d, r.right(), c); }
            y += 42.0;
        } else { self.holds.push(Rect::from_min_max(d.rect.min, pos2(d.rect.right(), r.top()))); }

        // ---- the address
        let topped = self.topped();
        if !topped {
            let ad = Rect::from_min_size(pos2(r.left(), y), vec2(r.width(), 42.0));
            d.address = ad;
            self.address(ui, painter, d, ad, name);
            y = ad.bottom() + 6.0;
        }

        // ---- back, forward, reload, all tabs, the menu
        if topped {} else if slim {
            for i in 0..3 {
                let b = Rect::from_center_size(pos2(mid, y + 17.0), vec2(r.width(), 34.0));
                match i { 0 => self.back_key(ui, painter, d, b), 1 => self.reload_key(ui, painter, d, b, spin), _ => self.more_key(ui, painter, d, b) }
                y += 36.0;
            }
        } else {
            let n = 4;
            let w = r.width() / n as f32;
            let b = |i: usize| Rect::from_center_size(pos2(r.left() + w * (i as f32 + 0.5), y + 17.0), vec2((w - 4.0).min(46.0), 34.0));
            self.back_key(ui, painter, d, b(0));
            self.forward_key(ui, painter, d, b(1));
            self.reload_key(ui, painter, d, b(2), spin);
            self.more_key(ui, painter, d, b(n - 1));
            y += 34.0;
        }
        if !topped { y += 8.0; }

        // ---- the foot
        let mut foot = r.bottom();
        let mut keys = self.foot_tools();
        // the tabs come first
        keys.truncate(if slim { ((r.height() * 0.42 / 36.0) as usize).max(1) } else { (r.width() / 32.0) as usize });
        let n = keys.len();
        for (i, t) in keys.into_iter().enumerate() {
            let b = if slim { Rect::from_center_size(pos2(mid, r.bottom() - 17.0 - 36.0 * (n - 1 - i) as f32), vec2(r.width(), 34.0)) } else { let w = r.width() / n as f32; Rect::from_center_size(pos2(r.left() + w * (i as f32 + 0.5), r.bottom() - 17.0), vec2((w - 4.0).min(46.0), 34.0)) };
            self.tool_key(ui, painter, d, b, t);
        }
        if n > 0 {
        foot -= if slim { 36.0 * n as f32 } else { 34.0 } + 6.0;
        painter.hline(r.left() + 4.0..=r.right() - 4.0, foot, Stroke::new(1.0, p.outline));
        foot -= 6.0;
        }

        // ---- the pages with a place of their own; the tabs keep what they need, up to half of what is left
        let space = foot - y;
        let want = (self.deck(self.private()).len() as f32 * (pr.tab_height + GAP) + pr.tab_height + 40.0).min(space * 0.5);
        if space > 150.0 { y = self.pins(ui, painter, d, Rect::from_min_max(pos2(r.left(), y), pos2(r.right(), y + (space - want).max(48.0))), if slim { 1 } else { pr.pin_cols as usize }, true); } else { d.pins = Rect::NOTHING; }

        // ---- ordinary and private tabs side by side, once there are both
        let (n, m) = (self.deck(false).len(), self.deck(true).len());
        if n > 0 && m > 0 && !slim {
            let b = Rect::from_min_size(pos2(r.left(), y), vec2(r.width(), 34.0));
            self.decks(ui, painter, b, [n, m], self.private(), "dock decks");
            y += 40.0;
        }

        // ---- a new tab, and the tabs
        let fresh = |y: f32| Rect::from_min_size(pos2(r.left(), y), vec2(r.width(), pr.tab_height.min(42.0)));
        d.plus = Rect::NOTHING;
        match pr.plus {
            Plus::First => { let b = fresh(y); self.new_row(ui, painter, d, b); y = b.bottom() + GAP; }
            Plus::End => { let b = fresh(foot - fresh(0.0).height()); self.new_row(ui, painter, d, b); foot = b.top() - GAP; }
            _ => {}
        }
        let low = if pr.plus == Plus::Last { foot - fresh(0.0).height() - GAP } else { foot };
        let all = Rect::from_min_max(pos2(r.left(), y), pos2(r.right(), low.max(y + 1.0)));
        let mut end = y;
        if self.selected.is_some() { self.tab_row(ui, painter, d, all, true); end = (y + d.views.iter().map(|v| v.w.x + GAP * v.seen.x.clamp(0.0, 1.0)).sum::<f32>()).min(all.bottom()); }
        if pr.plus == Plus::Last { let b = fresh(end); self.new_row(ui, painter, d, b); end = b.bottom(); }
        // the empty place under the tabs moves the window too
        if foot - end > 12.0 {
            self.holds.push(Rect::from_min_max(pos2(d.rect.left(), end), pos2(d.rect.right(), foot)));
            if self.selected.is_none() && !slim && foot - end > 120.0 {
                let c = pos2(mid, (end + foot) / 2.0);
                draw::glyph(painter, c - vec2(0.0, 14.0), icon::SNOWFLAKE, 30.0, a(p.secondary, 0.45));
                draw::label(painter, c + vec2(0.0, 16.0), Align2::CENTER_CENTER, tr("Brak kart", "No tabs"), draw::text(13.0), a(p.secondary, 0.8), r.width());
            }
        }
    }

    fn new_row(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect) {
        d.plus = r;
        self.grips.push(r);
        let q = ui.interact(r, ui.scope_id().with("dock new"), Sense::click());
        let v = ui.ctx().animate_bool_with_time(q.id, q.hovered(), 0.10);
        let rad = self.store.prefs.tab_round.min(r.height() / 2.0);
        if v > 0.0 { painter.rect_filled(r, draw::radius(rad), a(self.p.hover, 1.5 * v)); }
        let c = mix(self.p.secondary, self.p.content, v);
        let slim = r.width() < 100.0;
        draw::glyph(painter, if slim { r.center() } else { pos2(r.left() + 21.0, r.center().y) }, icon::PLUS, 16.0, c);
        if !slim { draw::label(painter, pos2(r.left() + 39.0, r.center().y), Align2::LEFT_CENTER, tr("Nowa karta", "New tab"), draw::text(13.5), c, r.width() - 50.0); }
        if q.hovered() && slim { d.now = Some((Hot::Tip(tr("Nowa karta", "New tab"), "Ctrl T"), r)); }
        if q.clicked() { let private = self.private(); self.search.open(true, private, ""); }
        if q.middle_clicked() { self.undo_close(); }
    }

    /// Two halves of one capsule: the ordinary tabs and the private ones.
    pub(crate) fn decks(&mut self, ui: &Ui, painter: &Painter, r: Rect, n: [usize; 2], private: bool, id: &'static str) {
        let p = self.p;
        self.grips.push(r);
        let rad = self.store.prefs.tab_round.min(r.height() / 2.0);
        painter.rect_filled(r, draw::radius(rad), p.chip);
        let k = ui.ctx().animate_bool_with_time(ui.scope_id().with(id), private, 0.18);
        let half = r.width() / 2.0;
        let knob = Rect::from_min_size(r.min + vec2(half * k, 0.0), vec2(half, r.height())).shrink(3.0);
        painter.rect_filled(knob, draw::radius((rad - 3.0).max(0.0)), if p.dark { a(WHITE, 0.13) } else { a(WHITE, 0.95) });
        for (i, (g, name)) in [(icon::CARDS_THREE, tr("Karty", "Tabs")), (icon::DETECTIVE, tr("Prywatne", "Private"))].into_iter().enumerate() {
            let b = Rect::from_min_size(r.min + vec2(half * i as f32, 0.0), vec2(half, r.height()));
            let on = private == (i == 1);
            let c = if on { p.content } else { p.secondary };
            let text = draw::line(painter, &format!("{name} {}", n[i]), draw::semi(12.5), c, half - 34.0);
            let w = text.size().x + 22.0;
            draw::glyph(painter, pos2(b.center().x - w / 2.0 + 8.0, b.center().y), g, 15.0, c);
            draw::put(painter, text, pos2(b.center().x - w / 2.0 + 22.0, b.center().y), Align2::LEFT_CENTER);
            if ui.interact(b, ui.scope_id().with((id, i)), Sense::click()).clicked() && !on {
                if self.over.is_open() { self.over.deck(i == 1); } else if let Some(t) = self.deck(i == 1).last().copied() { self.bring(t); }
            }
        }
    }

    // ---------------------------------------------------------------- lying along the top or the bottom

    fn level(&mut self, ui: &mut Ui, painter: &Painter, d: &mut Dock, spin: f32, name: f32) {
        let pr = self.store.prefs.clone();
        let cap = d.rect;
        let y = cap.center().y;
        let size = (cap.height() - 14.0).min(38.0);
        let b = |x: f32| Rect::from_center_size(pos2(x, y), Vec2::splat(size));
        let own_buttons = self.strip_height() == 0.0;
        let tight = cap.width() < 760.0;
        self.holds.push(cap);
        let mut x = cap.left() + (cap.height() - size) / 2.0;
        if pr.brand { self.mark(painter, pos2(x + 3.0 + size * 0.36, y), size * 0.72); x += size * 0.72 + 12.0; }
        let topped = self.topped();
        if !topped {
            x += size / 2.0;
            self.back_key(ui, painter, d, b(x)); x += size + 2.0;
            if !tight { self.forward_key(ui, painter, d, b(x)); x += size + 2.0; }
            self.reload_key(ui, painter, d, b(x), spin); x += size / 2.0 + 6.0;
        }

        let mut right = cap.right() - (cap.height() - size) / 2.0;
        if own_buttons { self.window_keys(ui, painter, d, right, y); right -= 104.0; }
        right -= size / 2.0;
        if !topped { self.more_key(ui, painter, d, b(right)); right -= size + 2.0; }
        let keys = self.foot_tools();
        let most = ((cap.width() - if topped { 560.0 } else { 980.0 }) / (size + 2.0)).max(0.0) as usize;
        for t in keys.into_iter().take(most).rev() { self.tool_key(ui, painter, d, b(right), t); right -= size + 2.0; }
        right += size / 2.0;

        // ---- the address
        if !topped {
            let n = self.deck(self.private()).len();
            let room = right - x;
            let want = (cap.width() * 0.20).clamp(120.0, 360.0);
            let want = (want - 16.0 * (n as f32 - 4.0).clamp(0.0, 8.0)).max(want.min(180.0)).min(room * 0.55);
            let ad = Rect::from_min_max(pos2(x, y - size / 2.0), pos2(x + want, y + size / 2.0));
            d.address = ad;
            self.address(ui, painter, d, ad, name);
            x = ad.right() + 8.0;
        }

        // ---- the pages with a place of their own
        if right - x > 200.0 { x = self.pins(ui, painter, d, Rect::from_min_max(pos2(x, y - size / 2.0), pos2(x + (right - x) * 0.4, y + size / 2.0)), 1, false); } else { d.pins = Rect::NOTHING; }

        // ---- the tabs, and the plus
        let plus = |x: f32| Rect::from_min_size(pos2(x, y - size / 2.0), Vec2::splat(size));
        d.plus = Rect::NOTHING;
        if pr.plus == Plus::First { self.new_key(ui, painter, d, plus(x)); x += size + GAP; }
        let all = Rect::from_min_max(pos2(x, y - size / 2.0), pos2(right - 8.0 - if matches!(pr.plus, Plus::Last | Plus::End) { size } else { 0.0 }, y + size / 2.0));
        let mut end = x;
        if self.selected.is_some() && all.width() > 24.0 { self.tab_row(ui, painter, d, all, false); end = (x + d.views.iter().map(|v| v.w.x + GAP * v.seen.x.clamp(0.0, 1.0)).sum::<f32>()).min(all.right() + GAP); }
        match pr.plus { Plus::Last => self.new_key(ui, painter, d, plus(end)), Plus::End => self.new_key(ui, painter, d, plus(all.right())), _ => {} }
    }
    fn new_key(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, q: Rect) {
        d.plus = q;
        let go = self.tap(ui, painter, d, q, Key { name: "new", on: true, says: (tr("Nowa karta", "New tab"), "Ctrl T") });
        draw::glyph(painter, q.center(), icon::PLUS, 17.0, self.lit(true));
        if go { let private = self.private(); self.search.open(true, private, ""); }
    }

    // ---------------------------------------------------------------- the address

    fn address(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect, name: f32) {
        let p = self.p;
        self.grips.push(r);
        let (url, loading, some) = self.current().map_or((String::new(), false, false), |t| (t.url.clone(), t.loading, true));
        let liked = some && self.store.is_favorite(&url);
        let q = ui.interact(r, ui.scope_id().with("dock address"), Sense::click());
        let heart = Rect::from_center_size(pos2(r.right() - 20.0, r.center().y), Vec2::splat(28.0));
        let over = ui.rect_contains_pointer(r) && !self.busy();
        d.address_hover = ease(d.address_hover, if over { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
        let rad = self.store.prefs.tab_round.max(4.0).min(r.height() / 2.0);
        painter.rect_filled(r, draw::radius(rad), a(p.chip, 1.0 + 0.5 * d.address_hover));
        painter.rect_stroke(r, draw::radius(rad), Stroke::new(1.0, a(p.outline, 0.8 + 0.8 * d.address_hover)), StrokeKind::Inside);
        let (g, ink, words, rest) = match urls::search_query(&url) {
            _ if !some => (icon::MAGNIFYING_GLASS, p.secondary, tr("Szukaj lub wpisz adres", "Search or type an address").to_owned(), String::new()),
            Some(q) => (icon::MAGNIFYING_GLASS, p.secondary, q, String::new()),
            None if url.is_empty() => (icon::GLOBE, p.secondary, tr("Nowa karta", "New tab").into(), String::new()),
            None => {
                let safe = url.starts_with("https://");
                let bare = url.split_once("://").map_or(url.as_str(), |x| x.1).trim_start_matches("www.");
                let (h, tail) = bare.split_at(bare.find('/').unwrap_or(bare.len()));
                let tail = if tail == "/" || r.height() > r.width() * 0.3 || !(self.topped() || self.store.prefs.whole_address || !self.store.prefs.side.upright()) { String::new() } else { tail.to_owned() };
                (if safe { icon::LOCK_SIMPLE } else { icon::LOCK_SIMPLE_OPEN }, if safe { p.secondary } else { p.danger }, h.to_owned(), tail)
            }
        };
        let c = r.center().y;
        if r.width() < 70.0 {
            draw::glyph(painter, r.center(), if some { g } else { icon::MAGNIFYING_GLASS }, 17.0, ink);
            if q.hovered() { d.now = Some((Hot::Tip(tr("Adres i szukanie", "Address and search"), "Ctrl L"), r)); }
        } else {
            let shown = 1.0 - name.abs().min(1.0);
            draw::glyph(painter, pos2(r.left() + 20.0, c), g, 15.0, ink);
            let hearty = some && (liked || d.address_hover > 0.01);
            let end = r.right() - if hearty { 37.0 } else { 12.0 };
            let left = r.left() + 36.0;
            let clip = painter.with_clip_rect(Rect::from_min_max(pos2(left - 3.0, r.top()), pos2(end, r.bottom())).intersect(painter.clip_rect()));
            let g = draw::line(&clip, &words, if some { draw::semi(14.0) } else { draw::text(13.5) }, a(if some { p.content } else { p.secondary }, shown), end - left);
            let w = g.size().x;
            draw::put(&clip, g, pos2(left, c), Align2::LEFT_CENTER);
            if !rest.is_empty() && end - left - w > 24.0 { let g = draw::fading(&clip, &rest, draw::text(14.0), a(p.secondary, shown * 0.9), end - left - w); draw::put(&clip, g, pos2(left + w, c), Align2::LEFT_CENTER); }
            if hearty {
                let q = ui.interact(heart, ui.scope_id().with("dock heart"), Sense::click());
                if q.hovered() { painter.rect_filled(heart, draw::radius(14.0), a(p.hover, 1.7)); }
                if liked { draw::glyph_filled(painter, heart.center(), fill::HEART, 16.0, Color32::from_rgb(0xFF, 0x4D, 0x6D)); } else { draw::glyph(painter, heart.center(), icon::HEART, 16.0, a(p.secondary, d.address_hover)); }
                if q.clicked() { self.toggle_favorite(); }
            }
        }
        self.address_glow(ui, r, rad, loading);
        if loading && self.store.prefs.glow == Glow::Line {
            let s = self.time * 0.85;
            let f = s.fract() as f32;
            let there = if s as i64 % 2 == 0 { f } else { 1.0 - f };
            let e = there * there * (3.0 - 2.0 * there);
            let run = (r.width() - 2.0 * rad).max(12.0);
            let w = (26.0 + 60.0 * (f * std::f32::consts::PI).sin()).min(run * 0.6);
            let q = Rect::from_center_size(pos2(r.center().x - run / 2.0 + w / 2.0 + e * (run - w), r.bottom() - 2.4), vec2(w, 2.2));
            painter.rect_filled(q, draw::radius(1.1), p.accent);
            self.moving = true;
        }
        if q.clicked() { self.edit_address(); }
    }

    /// The light around the address: it runs while a page is on its way, and rests while something is typed.
    fn address_glow(&mut self, ui: &Ui, r: Rect, rad: f32, loading: bool) {
        let on = ui.ctx().animate_bool_with_time(ui.scope_id().with("dock glow"), loading && self.store.prefs.glow == Glow::Address, 0.35);
        if on < 0.01 { return; }
        // it may shine a little over the edge of the bar
        let free = ui.painter().clone();
        self.shine(&free, r, rad, 15.0, on);
    }
    /// Light running around something, in the two colours of the accent.
    pub(crate) fn shine(&mut self, painter: &Painter, r: Rect, rad: f32, reach: f32, on: f32) {
        let p = self.p;
        let still = self.store.prefs.reduce_motion;
        let t = if still { 0.0 } else { (self.time % 3600.0) as f32 };
        let turn = std::f32::consts::TAU;
        let breath = if still { 0.8 } else { 0.8 + 0.2 * (t * turn / 1.8).sin() };
        // the colours chase each other around, and one brighter wave runs ahead of them
        let color = |k: f32| mix(p.accent, p.accent2, 0.5 + 0.5 * (turn * (2.0 * k - t / 3.2)).cos());
        let wave = |k: f32| if still { 0.6 } else { (0.5 + 0.5 * (turn * (k - t / 1.6)).cos()).powi(3) };
        draw::rim(painter, r, rad, &[(0.0, 1.0), (reach * 0.22, 0.5), (reach * 0.55, 0.16), (reach, 0.0)], |k| a(color(k), on * breath * (0.30 + 0.45 * wave(k))));
        let line = |k: f32| a(mix(color(k), WHITE, 0.45 * wave(k)), on * (0.65 + 0.35 * wave(k)));
        draw::rim(painter, r, rad, if reach > 0.0 { &[(-1.8, 0.0), (-1.0, 1.0), (0.2, 1.0), (1.0, 0.0)] } else { &[(-2.4, 0.0), (-1.6, 1.0), (0.0, 1.0)] }, line);
        if !still { self.moving = true; }
    }
    /// The same light along the edge of the page.
    pub(crate) fn page_glow(&mut self, ui: &Ui) {
        let loading = self.store.prefs.glow == Glow::Page && self.current().is_some_and(|t| t.loading);
        let on = ui.ctx().animate_bool_with_time(ui.scope_id().with("page glow"), loading, 0.35);
        if on < 0.01 { return; }
        let rad = if self.fullscreen || self.store.prefs.style == Style::Over { 0.0 } else { self.store.prefs.page_round };
        let painter = ui.painter().clone();
        self.shine(&painter, self.area, rad, -26.0, on);
    }

    // ---------------------------------------------------------------- the tabs

    fn lamp_color(&self) -> Color32 { if self.store.prefs.tab_look == TabLook::Soft { self.p.raised } else { mix(self.p.pop, self.p.accent, if self.p.dark { 0.34 } else { 0.13 }) } }
    /// What marks the chosen one.
    pub(crate) fn lamp(&self, c: &Painter, k: Rect, rad: f32, up: bool, o: f32) {
        let p = self.p;
        match self.store.prefs.tab_look {
            TabLook::Soft => {
                draw::shadow(c, k, rad, 7.0, if p.dark { 0.24 } else { 0.10 } * o);
                draw::panel(c, k, rad, a(p.raised, o), a(p.outline, if p.dark { 0.7 } else { 0.6 } * o));
            }
            TabLook::Color => draw::gradient(c, k, rad, a(p.accent2, o), a(p.accent, o)),
            TabLook::Line => {
                c.rect_filled(k, draw::radius(rad), a(p.hover, 1.3 * o));
                let b = if up { Rect::from_center_size(pos2(k.left() + 2.5, k.center().y), vec2(3.0, k.height() * 0.5)) } else { Rect::from_center_size(pos2(k.center().x, k.bottom() - 2.5), vec2(k.width() * 0.5, 3.0)) };
                c.rect_filled(b, draw::radius(1.5), a(p.accent, o));
            }
            TabLook::Outline => { c.rect_stroke(k, draw::radius(rad), Stroke::new(1.6, a(p.accent, o)), StrokeKind::Inside); }
        }
    }

    /// Every open tab, one under another (`up`) or side by side.
    fn tab_row(&mut self, ui: &mut Ui, painter: &Painter, d: &mut Dock, all: Rect, up: bool) {
        let p = self.p;
        let pr = self.store.prefs.clone();
        let Some(cur) = self.current().map(|t| t.id) else { return };
        let deck = self.deck(self.private());
        let n = deck.len();
        d.row = all;
        let along = |q: Pos2| if up { q.y } else { q.x };
        let (start, stop) = (along(all.min), along(all.max));
        let room = stop - start;
        let pointer = ui.input(|i| i.pointer.hover_pos()).filter(|q| all.contains(*q) && !self.busy());
        if pointer.is_none() || n > d.count { d.frozen = None; }
        let each = if up { pr.tab_height } else { let fit = ((room + GAP) / n as f32 - GAP).clamp(NARROWEST, WIDEST).min(room); d.frozen.map_or(fit, |f| f.min(WIDEST).max(NARROWEST.min(room))) };

        // ---- who is there
        let fresh = n > 0 && (d.count == 0 || !d.views.iter().any(|v| deck.contains(&v.id)));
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
        for id in &deck {
            match have.iter().position(|v| v.id == *id) {
                Some(k) => d.views.push(have.swap_remove(k)),
                None => {
                    let mut v = View { id: *id, w: Spring::new(if fresh { each } else { 0.0 }, 1.0, 700.0), shift: Spring::new(0.0, 1.0, 700.0), seen: Spring::new(0.0, 1.0, 600.0), base: 0.0, gone: false, hover: 0.0, cross: 0.0, host: String::new(), name: String::new() };
                    v.seen.go(1.0);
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
            if d.held.is_none_or(|x| x.0 != v.id) { self.run(&mut v.shift); }
        }
        d.views.retain(|v| !v.gone || v.w.x > 0.5 && v.seen.x > 0.004);
        // ---- where they lie: what changed places glides there
        let mut at = 0.0;
        for v in d.views.iter_mut() {
            if moved { v.shift.x += v.base - at; }
            v.base = at;
            at += v.w.x + GAP * v.seen.x.clamp(0.0, 1.0);
        }

        // ---- the one under the finger
        let origin = ui.input(|i| i.pointer.press_origin());
        let finger = ui.input(|i| i.pointer.interact_pos());
        let long = n as f32 * (each + GAP) - GAP;
        let most = (long - room).max(0.0);
        if let (Some((id, grab)), Some(q)) = (d.held, finger) {
            let q = along(q);
            // near the end of the row it carries on by itself
            let by = if q < start + 26.0 { -1.0 } else if q > stop - 26.0 { 1.0 } else { 0.0 };
            if most > 0.0 && by != 0.0 { d.scroll.set((d.scroll.x + by * 520.0 * self.dt).clamp(0.0, most)); }
            let at = (q - grab - start + d.scroll.x).clamp(d.scroll.x.min(0.0), (d.scroll.x + room.min(long) - each).max(0.0));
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
        if let Some(i) = deck.iter().position(|x| *x == cur) && (d.chosen != Some(cur) || fresh) {
            let l = i as f32 * (each + GAP);
            let to = d.scroll.to.max(l + each - room + if i + 1 < n { 30.0 } else { 0.0 }).min((l - if i > 0 { 30.0 } else { 0.0 }).max(0.0));
            if fresh { d.scroll.set(to.clamp(0.0, most)); } else { d.scroll.go(to); }
        }
        if pointer.is_some() {
            let w = ui.input(|i| i.smooth_scroll_delta());
            let w = if w.x.abs() > w.y.abs() { w.x } else { w.y };
            // with Ctrl the wheel goes from tab to tab
            if w != 0.0 && most > 0.0 { d.scroll.go(d.scroll.to - w * 1.6); }
        }
        if d.held.is_none() { let to = d.scroll.to.clamp(0.0, most); d.scroll.go(to); }
        self.run(&mut d.scroll);
        let shift = d.scroll.x;
        let place = |from: f32, to: f32| if up { Rect::from_min_max(pos2(all.left(), start + from - shift), pos2(all.right(), start + to - shift)) } else { Rect::from_min_max(pos2(start + from - shift, all.top()), pos2(start + to - shift, all.bottom())) };
        let round = |r: Rect| pr.tab_round.min(r.width() / 2.0).min(r.height() / 2.0);

        // ---- the light under the chosen one glides from tab to tab
        let edges = |id: TabId| d.views.iter().find(|v| v.id == id).map(|v| (v.base + v.shift.x, v.base + v.shift.x + v.w.x));
        let mut knob = None;
        if let Some((l, r)) = edges(cur) {
            if d.chosen != Some(cur) {
                if let Some((ol, or)) = d.knob {
                    d.left.x = ol - l; d.right.x = or - r;
                    d.left.go(0.0); d.right.go(0.0);
                }
                d.chosen = Some(cur);
            }
            self.run(&mut d.left);
            self.run(&mut d.right);
            let mut k = (l + d.left.x, r + d.right.x);
            if k.1 - k.0 < 24.0 { let m = (k.0 + k.1) / 2.0; k = (m - 12.0, m + 12.0); }
            d.knob = Some(k);
            knob = Some(place(k.0, k.1));
        } else { d.knob = None; d.chosen = None; }
        let clip = painter.with_clip_rect(all.expand2(if most > 0.0 { Vec2::ZERO } else { vec2(2.0, 2.0) }).intersect(painter.clip_rect()));
        let lamp = self.lamp_color();
        if let Some(k) = knob {
            self.lamp(&clip, k, round(k), up, 1.0);
        }

        // ---- the tabs themselves, the held one on top
        let mut order: Vec<usize> = (0..d.views.len()).collect();
        if let Some((id, _)) = d.held { order.sort_by_key(|i| d.views[*i].id == id); }
        let ctx = ui.ctx().clone();
        let (mut close, mut choose, mut mute, mut menu, mut let_go) = (None, None, None, None, false);
        for i in order {
            let held = d.held.is_some_and(|x| x.0 == d.views[i].id);
            let v = &mut d.views[i];
            let k = v.seen.x.clamp(0.0, 1.0);
            let from = v.base + v.shift.x;
            let r = place(from, from + v.w.x.max(0.0));
            if along(r.max) < start || along(r.min) > stop { continue; }
            let sel = v.id == cur;
            let near = knob.map_or(0.0, |q| ((along(q.max).min(along(r.max)) - along(q.min).max(along(r.min))) / (along(r.max) - along(r.min)).max(1.0)).clamp(0.0, 1.0));
            let mut over = false;
            let (busy, audio, muted, awake) = self.tab(v.id).map(|t| (t.loading, t.audio, t.muted, t.live)).unwrap_or_default();
            let slim = r.width() < 60.0;
            if !v.gone {
                let seen = r.intersect(all);
                self.grips.push(seen);
                let q = ui.interact(seen, ui.scope_id().with(("dock tab", v.id)), Sense::click_and_drag());
                over = q.hovered();
                // like in every browser of a computer: the press itself chooses
                // (a quick click can begin and end within one frame)
                if q.is_pointer_button_down_on() && ui.input(|i| i.pointer.primary_pressed()) || q.clicked() { choose = Some(v.id); }
                if q.drag_started() && ui.input(|i| i.pointer.primary_down()) && let Some(o) = origin { d.held = Some((v.id, along(o) - along(r.min))); }
                if q.drag_stopped() && held { let_go = true; }
                if q.middle_clicked() { close = Some(v.id); }
                if q.secondary_clicked() { menu = Some((v.id, finger.unwrap_or(r.center()))); }
                // the page of the chosen one is in sight anyway
                if over && (!sel || slim) { d.now = Some((Hot::Tab(v.id), r)); }
            }
            let rad = round(r);
            if held { draw::shadow(&clip, r, rad, 18.0, if p.dark { 0.5 } else { 0.2 } * k); clip.rect_filled(r, draw::radius(rad), a(if sel { lamp } else { p.pop }, k)); clip.rect_stroke(r, draw::radius(rad), Stroke::new(1.2, a(p.accent, 0.5 * k)), StrokeKind::Inside); }
            if v.hover > 0.0 && near < 0.99 { clip.rect_filled(r, draw::radius(rad), a(p.hover, 1.6 * k * v.hover * (1.0 - near))); }
            let bright = pr.tab_look == TabLook::Color && !held;
            let ink = |c: Color32| if bright { mix(c, WHITE, near) } else { c };
            let c = r.center();
            let inner = clip.with_clip_rect(r.intersect(clip.clip_rect()));
            let ic = pos2(if slim { r.center().x } else { r.left() + 21.0 }, c.y);
            if busy { draw::spinner(&inner, ic, 7.5, self.time, a(ink(p.ink), k)); self.moving = true; } else {
                let host = v.host.clone();
                let tex = self.icon(&ctx, &host);
                draw::favicon(&inner, Rect::from_center_size(ic, Vec2::splat(if slim { 20.0 } else { 18.0 })), tex.as_ref(), &host, k * if awake || sel { 1.0 } else { 0.86 });
            }
            if slim {
                if !v.gone && d.held.is_none() && r.height() > 20.0 && (v.hover > 0.01 || over || pr.cross_always) {
                    let mut c = v.cross;
                    if self.corner_cross(ui, &inner, r, all, ("tab", v.id), if pr.cross_always { k } else { k * v.hover }, &mut over, &mut c) { close = Some(v.id); }
                    v.cross = c;
                }
                if (audio || muted) && r.height() > 20.0 { let q = r.right_bottom() + vec2(-9.0, -9.0); inner.circle_filled(q, 7.0, a(p.pop, k)); draw::glyph(&inner, q, if muted { icon::SPEAKER_X } else { icon::SPEAKER_HIGH }, 10.0, a(p.ink, k)); }
                v.hover = ease(v.hover, if over && d.held.is_none() { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
                continue;
            }
            let mut end = r.right() - 12.0;
            // the cross
            if !v.gone && d.held.is_none() && r.height() > 20.0 && (v.hover > 0.01 || pr.cross_always || sel && r.width() > 110.0) {
                let x = Rect::from_center_size(pos2(r.right() - 19.0, c.y), Vec2::splat(24.0));
                let q = ui.interact(x.intersect(all), ui.scope_id().with(("dock cross", v.id)), Sense::click());
                over |= q.hovered();
                v.cross = ease(v.cross, if q.hovered() { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
                let shown = k * if sel || pr.cross_always { 1.0 } else { v.hover };
                button(&inner, x, icon::X, 12.5, a(ink(mix(p.secondary, p.content, v.cross)), shown), a(ink(p.content), 0.16 * v.cross * shown));
                if q.clicked() { close = Some(v.id); }
                // the press that closes doesn't choose first
                if q.is_pointer_button_down_on() && choose == Some(v.id) { choose = None; }
                end = x.left() - 2.0;
            }
            if (audio || muted) && r.width() > 100.0 && r.height() > 20.0 {
                let s = Rect::from_center_size(pos2(end - 11.0, c.y), Vec2::splat(24.0));
                let q = ui.interact(if v.gone { Rect::NOTHING } else { s.intersect(all) }, ui.scope_id().with(("dock sound", v.id)), Sense::click());
                over |= q.hovered();
                button(&inner, s, if muted { icon::SPEAKER_X } else { icon::SPEAKER_HIGH }, 14.0, a(ink(if muted { p.secondary } else { p.ink }), k), a(p.content, if q.hovered() { 0.13 * k } else { 0.0 }));
                if q.clicked() { mute = Some(v.id); }
                if q.is_pointer_button_down_on() && choose == Some(v.id) { choose = None; }
                end = s.left() - 2.0;
            }
            v.hover = ease(v.hover, if over && d.held.is_none() { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
            let left = r.left() + 39.0;
            let words = inner.with_clip_rect(Rect::from_min_max(pos2(left, r.top()), pos2(end, r.bottom())).intersect(inner.clip_rect()));
            // cut for the width it is going to have, so the words don't flicker on the way
            let more = if up { 0.0 } else if v.gone { 200.0 } else { (v.w.to - v.w.x).max(0.0) };
            let shade = mix(p.secondary, p.content, (0.45 + near + 0.5 * v.hover).min(1.0));
            let g = draw::fading(&words, &v.name, if sel { draw::semi(13.5) } else { draw::text(13.5) }, a(ink(shade), k), (end - left + more).max(10.0));
            draw::put(&words, g, pos2(left, c.y), Align2::LEFT_CENTER);
        }
        // ---- more to be seen on either side
        if most > 0.0 {
            for (after, much) in [(false, shift), (true, most - shift)] {
                let s = ramp(much, 0.0, 24.0);
                if s < 0.01 { continue; }
                // a thin line that fades towards its ends
                let (w, th) = (if up { all.width() * 0.16 } else { all.height() * 0.4 }, 3.0);
                let at = if after { stop - 1.0 } else { start + 1.0 };
                let q = if up { Rect::from_center_size(pos2(all.center().x, at), vec2(w, th)) } else { Rect::from_center_size(pos2(at, all.center().y), vec2(th, w)) };
                painter.rect_filled(q, draw::radius(1.5), a(p.secondary, 0.4 * s));
            }
        }

        // over the pages at the top it is shown as one of them, and let go there it stays
        let above = d.held.is_some() && !self.private() && finger.is_some_and(|q| d.pins.expand(4.0).contains(q));
        if above && let (Some((id, _)), Some(q)) = (d.held, finger) && let Some(host) = self.tab(id).map(|t| t.host()) {
            let b = Rect::from_center_size(q, d.pin_size.into());
            let free = ui.painter().clone();
            let rad = pr.tab_round.min(b.height() / 2.0);
            draw::shadow(&free, b, rad, 20.0, if p.dark { 0.5 } else { 0.22 });
            draw::panel(&free, b, rad, p.pop, a(p.accent, 0.6));
            let tex = self.icon(&ctx, &host);
            draw::favicon(&free, Rect::from_center_size(q, Vec2::splat(20.0)), tex.as_ref(), &host, 1.0);
        }
        if above && !ui.input(|i| i.pointer.primary_down()) && let (Some((id, _)), Some(q)) = (d.held, finger) {
            let (w, h) = d.pin_size;
            let v = q - d.pins.min + if up { vec2(0.0, d.pin_scroll.x) } else { vec2(d.pin_scroll.x, 0.0) };
            let cols = if !up { usize::MAX } else if self.slim() { 1 } else { pr.pin_cols as usize };
            let at = (v.y / (h + 6.0)).max(0.0) as usize * if up { cols } else { 0 } + ((v.x / (w + 6.0)).max(0.0) as usize).min(cols - 1);
            d.held = None;
            self.pin_tab(id, at);
        }
        if let_go || d.held.is_some() && !ui.input(|i| i.pointer.primary_down()) { if let Some((id, _)) = d.held.take() && let Some(v) = d.views.iter_mut().find(|v| v.id == id) { v.shift.go(0.0); } self.moving = true; }
        if let Some(id) = mute { self.flip_sound(id); }
        else if let Some(id) = close { d.frozen = Some(each); d.hot = None; d.now = None; self.close(id); }
        else if let Some(id) = choose { if self.over.is_open() { if self.selected != Some(id) { self.bring(id); } self.over.shut(); } else if id != cur { self.turn_to(id); } }
        if let Some((id, at)) = menu { d.menu_of = id; self.dock.menu_of = id; self.tab_menu(id, at); }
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
    pub(crate) fn reload_tab(&mut self, id: TabId) {
        if self.selected == Some(id) { self.reload(false); return; }
        let Some(t) = self.tab_mut(id).filter(|t| t.live) else { return };
        t.loading = true;
        t.error = None;
        self.cmds.push(Cmd::Reload { id, hard: false });
    }
    pub(crate) fn duplicate(&mut self, id: TabId) {
        let Some((url, private)) = self.tab(id).map(|t| (t.url.clone(), t.private)) else { return };
        if !url.is_empty() { self.bring(id); self.open(&url, private, false); }
    }

    // ---------------------------------------------------------------- the menu of a tab

    fn tab_menu(&mut self, id: TabId, at: Pos2) {
        let Some(t) = self.tab(id) else { return };
        let deck = self.deck(t.private);
        let i = deck.iter().position(|x| *x == id).unwrap_or(0);
        let it = |id, label: &str, enabled| MenuItem { id, label: label.into(), enabled, checked: false, line: label.is_empty(), items: vec![] };
        let up = self.store.prefs.side.upright();
        let items = vec![
            it(1, tr("Odśwież", "Reload"), true),
            it(2, tr("Duplikuj", "Duplicate"), true),
            it(3, if t.muted { tr("Włącz dźwięk", "Unmute") } else { tr("Wycisz", "Mute") }, true),
            it(4, tr("Kopiuj adres", "Copy address"), !t.url.is_empty()),
            it(-1, "", false),
            it(9, tr("Dodaj do stałych", "Add to the keepers"), !t.private && t.url.starts_with("http")),
            it(-1, "", false),
            it(5, tr("Zamknij", "Close"), true),
            it(6, tr("Zamknij pozostałe", "Close the others"), deck.len() > 1),
            it(7, if up { tr("Zamknij karty poniżej", "Close the tabs below") } else { tr("Zamknij karty po prawej", "Close tabs to the right") }, i + 1 < deck.len()),
            it(-1, "", false),
            it(8, tr("Przywróć zamkniętą", "Reopen closed tab"), !self.closed.is_empty()),
        ];
        self.tell_menu(at, items);
    }
    pub(crate) fn tab_picked(&mut self, item: i32) {
        if item >= crate::pins::MENU { self.pin_picked(item); return; }
        let id = self.dock.menu_of;
        let Some(t) = self.tab(id) else { return };
        let deck = self.deck(t.private);
        let i = deck.iter().position(|x| *x == id).unwrap_or(0);
        match item {
            1 => self.reload_tab(id),
            2 => self.duplicate(id),
            3 => self.flip_sound(id),
            4 => { let u = urls::clean(&t.url); self.cmds.push(Cmd::CopyText(u)); self.popups.toast(icon::LINK, tr("Skopiowano adres", "Address copied")); }
            5 => self.close(id),
            6 | 7 => {
                self.turn_to(id);
                for x in deck.iter().enumerate().filter(|(k, x)| if item == 6 { **x != id } else { *k > i }).map(|x| *x.1).collect::<Vec<_>>() { self.close(x); }
            }
            8 => self.undo_close(),
            9 => self.pin_tab(id, usize::MAX),
            _ => {}
        }
    }

    // ---------------------------------------------------------------- what the mouse rests on

    fn tips(&mut self, ui: &Ui, d: &mut Dock) {
        let hot = d.now.filter(|(h, _)| d.held.is_none() && d.pulling.is_none() && !self.busy() && !ui.input(|i| i.pointer.any_down()) && (self.store.prefs.previews || matches!(h, Hot::Tip(..) | Hot::Pin(_)) || self.slim()));
        match (hot, d.hot) {
            (Some((h, r)), Some((was, _, at))) if h == was => d.hot = Some((h, r, at)),
            (Some((h, r)), _) => d.hot = Some((h, r, self.time)),
            (None, _) => d.hot = None,
        }
        if let Some((_, r, _)) = d.hot {
            let under = (self.topped() && r.bottom() <= self.screen.top() + TOP).then_some(r);
            // from the panel to the bar on top it doesn't fly across the window
            if under.is_some() != d.under.is_some() { d.card.x = 0.0; d.card.v = 0.0; }
            d.under = under;
        }
        let side = if d.under.is_some() { Side::Top } else { self.store.prefs.side };
        let up = side.upright();
        // a press sends it away, and it has to be waited for again
        if ui.input(|i| i.pointer.any_down()) { d.card.x = d.card.x.min(0.29); }
        let there = d.card.x > 0.3;
        match d.hot {
            // from one tab to the next it doesn't wait again
            Some((h, r, at)) if there || self.time - at > 0.45 => {
                let to = if up { r.center().y } else { r.center().x };
                if d.card.x < 0.02 { d.card_at.set(to); }
                d.card_at.go(to);
                d.shown = Some(h);
                d.card.go(1.0);
            }
            Some((_, _, at)) => { ui.ctx().request_repaint_after_secs((0.46 - (self.time - at)).max(0.0) as f32); d.card.go(0.0); }
            None => d.card.go(0.0),
        }
        self.run(&mut d.card);
        self.run(&mut d.card_at);
        let Some(what) = d.shown.filter(|_| d.card.x > 0.01) else { return };
        let p = self.p;
        let o = ramp(d.card.x, 0.0, 0.8);
        let painter = ui.painter().clone();
        let (cap, s, at, away) = (d.under.unwrap_or(d.rect), self.screen.shrink(8.0), d.card_at.x, 10.0);
        let fit = |w: f32, h: f32| {
            let c = |x: f32, half: f32, lo: f32, hi: f32| x.clamp(lo + half, (hi - half).max(lo + half));
            match side {
                Side::Left => Rect::from_min_size(pos2(cap.right() + away, c(at, h / 2.0, s.top(), s.bottom()) - h / 2.0), vec2(w, h)),
                Side::Right => Rect::from_min_size(pos2(cap.left() - away - w, c(at, h / 2.0, s.top(), s.bottom()) - h / 2.0), vec2(w, h)),
                Side::Top => Rect::from_min_size(pos2(c(at, w / 2.0, s.left(), s.right()) - w / 2.0, cap.bottom() + away), vec2(w, h)),
                Side::Bottom => Rect::from_min_size(pos2(c(at, w / 2.0, s.left(), s.right()) - w / 2.0, cap.top() - away - h), vec2(w, h)),
            }
        };
        let tip = |name: &str, key: &str| {
            let g = draw::line(&painter, name, draw::semi(12.5), a(p.content, o), 260.0);
            let kw = keys_width(&painter, key);
            let r = fit(g.size().x + kw + if kw > 0.0 { 34.0 } else { 26.0 }, 34.0);
            draw::shadow(&painter, r, 11.0, 18.0, if p.dark { 0.40 } else { 0.14 } * o);
            draw::panel(&painter, r, 11.0, a(p.pop, o), a(p.outline, o));
            draw::put(&painter, g, pos2(r.left() + 13.0, r.center().y), Align2::LEFT_CENTER);
            keys(&painter, pos2(r.right() - 9.0, r.center().y), key, p, o);
        };
        match what {
            Hot::Tip(name, key) => tip(name, key),
            Hot::Pin(id) => if let Some(i) = self.store.pins.iter().position(|p| p.id == id) { let l = &self.store.pins[i]; let key = if i < 9 { format!("Alt {}", i + 1) } else { String::new() }; tip(if l.title.is_empty() { &l.url } else { &l.title }, &key); },
            Hot::Tab(id) => {
                let Some(t) = self.tab(id) else { return };
                let snap = t.snap.clone().filter(|_| self.selected != Some(id) && self.store.prefs.previews);
                let w = 252.0;
                let shot = if snap.is_some() { (w - 12.0) * 0.58 } else { 0.0 };
                let mut job = egui::text::LayoutJob::simple(t.name(), draw::semi(13.5), a(p.content, o), w - 28.0);
                job.wrap.max_rows = 2;
                let title = painter.layout_job(job);
                let th = title.size().y;
                let r = fit(w, if snap.is_some() { shot + 6.0 } else { 0.0 } + th + 40.0);
                draw::lift(&painter, r, 16.0, p.dark, o);
                draw::panel(&painter, r, 16.0, a(p.pop, o), a(p.outline, o));
                let mut y = r.top() + 11.0;
                if let Some(tex) = snap {
                    let q = Rect::from_min_size(r.min + vec2(6.0, 6.0), vec2(w - 12.0, shot));
                    painter.rect_filled(q, draw::radius(11.0), a(t.ground.unwrap_or(p.base), o));
                    draw::picture(&painter, &tex, q, 11.0, o, true);
                    y += shot + 4.0;
                }
                painter.with_clip_rect(Rect::from_min_size(pos2(r.left(), y), vec2(w, th))).galley(pos2(r.left() + 14.0, y), title, p.content);
                draw::label(&painter, pos2(r.left() + 14.0, r.bottom() - 17.0), Align2::LEFT_CENTER, &t.host(), draw::text(12.5), a(p.secondary, o), w - 28.0);
            }
        }
    }

    pub fn address_place(&self) -> Rect { self.dock.address }
    pub(crate) fn dock_address(&self) -> Rect { self.dock.address }
    pub fn dock_place(&self) -> Rect { self.dock.home }
    pub fn menu_place(&self) -> Rect { self.dock.more }
    pub fn new_place(&self) -> Rect { self.dock.plus }
    /// Where a tab lies on the panel.
    pub fn tab_place(&self, i: usize) -> Option<Rect> {
        let v = self.dock.views.iter().filter(|v| !v.gone).nth(i)?;
        let (all, at) = (self.dock.row, v.base + v.shift.x - self.dock.scroll.x);
        Some(if self.store.prefs.side.upright() { Rect::from_min_size(pos2(all.left(), all.top() + at), vec2(all.width(), v.w.x)) } else { Rect::from_min_size(pos2(all.left() + at, all.top()), vec2(v.w.x, all.height())) })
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
            ("Ctrl ⇧ PgUp", tr("Przesuń kartę wstecz", "Move the tab back")),
            ("Ctrl ⇧ PgDn", tr("Przesuń kartę dalej", "Move the tab forward")),
            ("Alt K", tr("Duplikuj kartę", "Duplicate the tab")),
            ("Ctrl M", tr("Wycisz kartę", "Mute the tab")),
            ("Alt 1…9", tr("Stała karta o tym numerze", "The keeper with this number")),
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
            ("Alt B", tr("Przenieś pasek na następny bok", "Move the bar to the next side")),
            ("Alt S", tr("Pasek z samymi ikonami", "A bar with only icons")),
            ("Alt U", tr("Hasła i adresy", "Passwords and addresses")),
            ("Alt T", tr("Telefon", "Phone")),
            ("Alt W", tr("Wyślij stronę na telefon", "Send the page to the phone")),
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
