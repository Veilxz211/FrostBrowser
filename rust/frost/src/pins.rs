//! Pages with a place of their own at the top of the panel. Each of them is a tab already: a press shows
//! its page, and nothing new comes up in the row of tabs below.
use crate::{app::{Cmd, Frost, Gone, MenuItem, Tab, TabId, new_tab}, bar::ease, dock::{Dock, Hot, OWN}, draw::{self, icon}, i18n::tr, math::{Spring, ramp}, store::Link, theme::{a, mix}, urls};
use egui::{Color32, Painter, Pos2, Rect, Sense, Stroke, StrokeKind, Ui, Vec2, pos2, vec2};

/// What is seen of one of them.
pub(crate) struct PinView { id: u32, base: Pos2, dx: Spring, dy: Spring, hover: f32 }

/// The first number of their menu; smaller ones belong to the menu of a tab.
pub(crate) const MENU: i32 = 100;
const GAP: f32 = 6.0;

impl Frost {
    /// The open page of one of them.
    pub(crate) fn pin_page(&self, pin: u32) -> Option<TabId> { self.tabs.iter().find(|t| t.pin == Some(pin)).map(|t| t.id) }

    pub(crate) fn open_pin(&mut self, pin: u32) {
        self.over.shut();
        let Some(p) = self.store.pin(pin).cloned() else { return };
        match self.pin_page(pin) {
            // the one in sight stays as it is; the way back to its first page is in its menu
            Some(id) => if self.selected != Some(id) { self.turn_to(id); },
            None => {
                let id = self.id();
                self.tabs.insert(0, Tab { pin: Some(pin), ..new_tab(id, p.url, p.title, false) });
                self.arrive(id);
            }
        }
        self.moving = true;
    }
    /// A tab gets a place at the top.
    pub(crate) fn pin_tab(&mut self, id: TabId, at: usize) {
        let Some((url, name)) = self.tab(id).filter(|t| !t.private && t.pin.is_none() && t.url.starts_with("http")).map(|t| (t.url.clone(), t.name())) else { return };
        let pin = self.store.keep(&url, &name, at);
        if let Some(t) = self.tab_mut(id) { t.pin = Some(pin); }
        self.remember();
        self.moving = true;
    }
    /// It goes back to the row of tabs, open.
    pub(crate) fn unpin(&mut self, pin: u32) {
        if self.pin_page(pin).is_none() { self.open_pin(pin); }
        self.store.pins.retain(|p| p.id != pin);
        self.store.touch_pins();
        // to the top of the row
        if let Some(i) = self.tabs.iter().position(|t| t.pin == Some(pin)) {
            let mut t = self.tabs.remove(i);
            t.pin = None;
            let at = self.tabs.iter().position(|t| t.pin.is_none() && !t.private).unwrap_or(self.tabs.len());
            self.tabs.insert(at, t);
        }
        self.remember();
        self.moving = true;
    }
    /// It goes away, and its page with it. Ctrl+Shift+T brings it back.
    pub(crate) fn drop_pin(&mut self, pin: u32) {
        let Some(i) = self.store.pins.iter().position(|p| p.id == pin) else { return };
        if let Some(id) = self.pin_page(pin) { self.close(id); }
        let p = self.store.pins.remove(i);
        self.store.touch_pins();
        self.closed.push(Gone { link: Link { url: p.url, title: p.title }, place: Some(i) });
        self.popups.can_undo(icon::PUSH_PIN_SLASH, tr("Usunięto ze stałych", "Removed from the keepers"));
        self.moving = true;
    }
    fn move_pin(&mut self, pin: u32, to: usize) {
        let Some(i) = self.store.pins.iter().position(|p| p.id == pin) else { return };
        let to = to.min(self.store.pins.len() - 1);
        if i == to { return; }
        let p = self.store.pins.remove(i);
        self.store.pins.insert(to, p);
        self.store.touch_pins();
        self.cmds.push(Cmd::Tick(0.4));
    }

    // ---------------------------------------------------------------- how they look

    /// Lays them out in `r`: `cols` side by side when they stand on a side, all in one row otherwise.
    /// Says where they end, along the panel.
    pub(crate) fn pins(&mut self, ui: &Ui, painter: &Painter, d: &mut Dock, r: Rect, cols: usize, up: bool) -> f32 {
        let all = self.store.pins.clone();
        d.pins = Rect::from_min_size(r.min, Vec2::ZERO);
        if all.is_empty() {
            d.pin_views.clear();
            // a tab in the hand is shown where the first of them would lie
            if up && d.held.is_some() && !self.private() && r.top() - d.rect.top() > 44.0 {
                let b = Rect::from_min_max(pos2(r.left(), r.top() - 44.0), pos2(r.right(), r.top() - 4.0));
                let rad = self.store.prefs.tab_round.min(20.0);
                draw::panel(painter, b, rad, self.p.pop, self.p.accent);
                draw::glyph(painter, b.center(), icon::PUSH_PIN, 17.0, self.p.accent);
                (d.pins, d.pin_size) = (b, (if cols == 1 { b.width() } else { 60.0 }, 40.0));
            }
            return if up { r.top() } else { r.left() };
        }
        let p = self.p;
        let cols = if up { cols } else { all.len() };
        let (w, h) = if up { ((r.width() - GAP * (cols - 1) as f32) / cols as f32, if cols == 1 { 40.0 } else { 42.0 }) } else { (r.height(), r.height()) };
        let rows = all.len().div_ceil(cols);
        let long = if up { rows as f32 * (h + GAP) - GAP } else { cols as f32 * (w + GAP) - GAP };
        let room = if up { r.height() } else { r.width() };
        let see = long.min(room);
        let most = long - see;
        let view = Rect::from_min_size(r.min, if up { vec2(r.width(), see) } else { vec2(see, r.height()) });
        d.pins = view;

        let mouse = ui.input(|i| i.pointer.hover_pos());
        let inside = mouse.is_some_and(|q| view.contains(q)) && !self.busy();
        if inside && most > 0.0 {
            let v = ui.input(|i| i.smooth_scroll_delta());
            let v = if v.x.abs() > v.y.abs() { v.x } else { v.y };
            if v != 0.0 { d.pin_scroll.go(d.pin_scroll.to - v * 1.4); }
        }
        let to = d.pin_scroll.to.clamp(0.0, most);
        d.pin_scroll.go(to);
        self.run(&mut d.pin_scroll);
        let off = if up { vec2(0.0, d.pin_scroll.x) } else { vec2(d.pin_scroll.x, 0.0) };
        let cell = |i: usize| view.min + vec2((i % cols) as f32 * (w + GAP), (i / cols) as f32 * (h + GAP));

        // ---- the one in the hand takes the place under it
        let finger = ui.input(|i| i.pointer.interact_pos());
        let down = ui.input(|i| i.pointer.primary_down());
        if let (Some((id, _)), Some(q)) = (d.pin_held, finger) {
            if view.expand(12.0).contains(q) {
                let v = q + off - view.min;
                let (x, y) = ((v.x / (w + GAP)).max(0.0) as usize, (v.y / (h + GAP)).max(0.0) as usize);
                self.move_pin(id, y.min(rows - 1) * cols + x.min(cols - 1));
            }
            self.moving = true;
        }
        let all = if d.pin_held.is_some() { self.store.pins.clone() } else { all };

        // ---- where they lie: what changed places glides there
        d.pin_views.retain(|v| all.iter().any(|p| p.id == v.id));
        for (i, l) in all.iter().enumerate() {
            let at = cell(i);
            match d.pin_views.iter_mut().find(|v| v.id == l.id) {
                // the whole panel may have moved; only a new place among the others is a way to go
                Some(v) => { let was = v.base; v.base = at - view.min.to_vec2(); let by = was - v.base; if by != Vec2::ZERO && d.pin_size == (w, h) { v.dx.x += by.x; v.dy.x += by.y; v.dx.go(0.0); v.dy.go(0.0); } }
                None => d.pin_views.push(PinView { id: l.id, base: at - view.min.to_vec2(), dx: Spring::new(0.0, 1.0, 700.0), dy: Spring::new(0.0, 1.0, 700.0), hover: 0.0 }),
            }
        }
        d.pin_size = (w, h);

        let clip = painter.with_clip_rect(if most > 0.0 { view } else { view.expand(2.0) }.intersect(painter.clip_rect()));
        let rad = self.store.prefs.tab_round.min(h / 2.0).min(w / 2.0);
        let (mut open, mut shut, mut menu, mut copy) = (None, None, None, None);
        // the one in the hand lies over the others
        let mut order: Vec<_> = all.iter().collect();
        if let Some((id, _)) = d.pin_held { order.sort_by_key(|p| p.id == id); }
        for l in order {
            let Some(k) = d.pin_views.iter().position(|v| v.id == l.id) else { continue };
            for s in 0..2 { let mut z = if s == 0 { d.pin_views[k].dx } else { d.pin_views[k].dy }; self.run(&mut z); if s == 0 { d.pin_views[k].dx = z; } else { d.pin_views[k].dy = z; } }
            let v = &d.pin_views[k];
            let place = Rect::from_min_size(view.min + v.base.to_vec2() + vec2(v.dx.x, v.dy.x) - off, vec2(w, h));
            let page = self.pin_page(l.id);
            let (busy, audio, muted, live) = page.and_then(|id| self.tab(id)).map(|t| (t.loading, t.audio, t.muted, true)).unwrap_or_default();
            let on = page.is_some() && page == self.selected;
            let held = d.pin_held.is_some_and(|x| x.0 == l.id);
            let seen = place.intersect(view);
            self.grips.push(seen);
            let q = ui.interact(seen, ui.scope_id().with(("dock pin", l.id)), Sense::click_and_drag());
            let over = q.hovered();
            if q.clicked() { if ui.input(|i| i.modifiers.command) { copy = Some(l.url.clone()); } else { open = Some(l.id); } }
            if q.middle_clicked() { shut = page; }
            if q.secondary_clicked() { menu = Some((l.id, finger.unwrap_or(place.center()))); }
            if q.drag_started() && down && let Some(o) = ui.input(|i| i.pointer.press_origin()) { d.pin_held = Some((l.id, o - place.min)); }
            if over { d.now = Some((match page { Some(id) if !on => Hot::Tab(id), _ => Hot::Pin(l.id) }, place)); }

            let hover = d.pin_views[k].hover;
            let host = urls::host(&l.url);
            let tex = self.icon(&ui.ctx().clone(), &host);
            let quiet = if live { 1.0 } else { 0.78 };
            let draw_one = |c: &Painter, r: Rect, alpha: f32| {
                c.rect_filled(r, draw::radius(rad), a(p.chip, (1.0 + 0.9 * hover) * alpha));
                if on { self.lamp(c, r, rad, up, alpha); }
                if busy { draw::spinner(c, r.center(), 7.5, self.time, a(p.ink, alpha)); } else { draw::favicon(c, Rect::from_center_size(r.center(), Vec2::splat(20.0)), tex.as_ref(), &host, alpha * (quiet + (1.0 - quiet) * hover)); }
            };
            if held {
                // its place stays marked while it is on its way
                clip.rect_stroke(Rect::from_min_size(view.min + d.pin_views[k].base.to_vec2() - off, vec2(w, h)), draw::radius(rad), Stroke::new(1.2, a(p.accent, 0.45)), StrokeKind::Inside);
                if let (Some((_, grab)), Some(q)) = (d.pin_held, finger) {
                    let r = Rect::from_min_size(q - grab, vec2(w, h));
                    let free = ui.painter().clone();
                    draw::shadow(&free, r, rad, 20.0, if p.dark { 0.5 } else { 0.22 });
                    free.rect_filled(r, draw::radius(rad), p.pop);
                    draw_one(&free, r, 1.0);
                }
            } else { draw_one(&clip, if q.is_pointer_button_down_on() { place.shrink(1.5) } else { place }, 1.0); }
            if busy { self.moving = true; }
            if (audio || muted) && !held { let c = place.right_bottom() + vec2(-8.0, -8.0); clip.circle_filled(c, 7.0, p.pop); draw::glyph(&clip, c, if muted { icon::SPEAKER_X } else { icon::SPEAKER_HIGH }, 10.0, p.ink); }
            let v = ease(hover, if over && d.pin_held.is_none() && !self.busy() { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
            d.pin_views[k].hover = v;
        }
        if d.pin_held.is_some() && !down {
            let (id, _) = d.pin_held.take().unwrap_or_default();
            // let go over the row of tabs it becomes one of them
            if finger.is_some_and(|q| d.rect.contains(q) && if up { q.y > view.bottom() + 24.0 } else { q.x > view.right() + 24.0 }) { self.unpin(id); }
            self.moving = true;
        }
        // a tab in the hand may be let go here
        if d.held.is_some() && inside_now(finger, view) { painter.rect_stroke(view.expand(3.0), draw::radius(rad + 3.0), Stroke::new(1.6, p.accent), StrokeKind::Inside); }
        if most > 0.0 {
            for (after, much) in [(false, d.pin_scroll.x), (true, most - d.pin_scroll.x)] {
                let s = ramp(much, 0.0, 20.0);
                if s < 0.01 { continue; }
                let q = if up { Rect::from_center_size(pos2(view.center().x, if after { view.bottom() + 2.5 } else { view.top() - 2.5 }), vec2(view.width() * 0.16, 3.0)) } else { Rect::from_center_size(pos2(if after { view.right() + 2.5 } else { view.left() - 2.5 }, view.center().y), vec2(3.0, view.height() * 0.4)) };
                painter.rect_filled(q, draw::radius(1.5), a(p.secondary, 0.4 * s));
            }
        }

        // a thin line between them and the tabs
        if up && self.selected.is_some() { painter.hline(r.left() + 4.0..=r.right() - 4.0, view.bottom() + 8.0, Stroke::new(1.0, p.outline)); return self.pin_done(d, open, shut, menu, copy, view.bottom() + 17.0); }
        self.pin_done(d, open, shut, menu, copy, if up { view.bottom() } else { view.right() } + 12.0)
    }
    #[allow(clippy::too_many_arguments)]
    fn pin_done(&mut self, d: &mut Dock, open: Option<u32>, shut: Option<TabId>, menu: Option<(u32, Pos2)>, copy: Option<String>, end: f32) -> f32 {
        if let Some(url) = copy { let back = self.selected.is_some(); self.open(&url, false, back); }
        else if let Some(id) = open { self.open_pin(id); }
        else if let Some(id) = shut { self.close(id); }
        else if let Some((id, at)) = menu { d.menu_of = id; self.dock.menu_of = id; self.pin_menu(id, at); }
        end
    }

    /// The little cross in the corner of something that has no room for more.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn corner_cross(&mut self, ui: &Ui, clip: &Painter, r: Rect, view: Rect, id: impl std::hash::Hash + std::fmt::Debug, shown: f32, over: &mut bool, v: &mut f32) -> bool {
        let p = self.p;
        let c = r.right_top() + vec2(-9.0, 9.0);
        let q = ui.interact(Rect::from_center_size(c, Vec2::splat(19.0)).intersect(view), ui.scope_id().with(("corner cross", id)), Sense::click());
        *over |= q.hovered();
        *v = ease(*v, if q.hovered() { 1.0 } else { 0.0 }, self.dt, &mut self.moving);
        clip.circle(c, 8.0, a(mix(mix(p.pop, p.content, 0.14), p.danger, *v), shown), Stroke::new(1.0, a(p.outline, shown)));
        draw::glyph(clip, c, icon::X, 9.5, a(mix(p.content, Color32::WHITE, *v), shown));
        q.clicked()
    }

    // ---------------------------------------------------------------- their menu

    fn pin_menu(&mut self, pin: u32, at: Pos2) {
        let Some(p) = self.store.pin(pin) else { return };
        let page = self.pin_page(pin).and_then(|id| self.tab(id));
        let away = page.is_some_and(|t| t.url != p.url && t.url.starts_with("http"));
        let it = |id: i32, label: &str, enabled| MenuItem { id: MENU + id, label: label.into(), enabled, checked: false, line: label.is_empty(), items: vec![] };
        let mut v = vec![it(1, tr("Odśwież", "Reload"), page.is_some()), it(2, if page.is_some_and(|t| t.muted) { tr("Włącz dźwięk", "Unmute") } else { tr("Wycisz", "Mute") }, page.is_some())];
        if away { v.push(it(3, tr("Wróć do początkowej strony", "Back to its first page"), true)); v.push(it(4, tr("Niech zaczyna od tej strony", "Let it start from this page"), true)); }
        v.extend([
            it(5, tr("Otwórz kopię w zwykłej karcie", "Open a copy in an ordinary tab"), true), it(6, tr("Kopiuj adres", "Copy address"), true), it(-1, "", false),
            it(7, tr("Uśpij stronę", "Put the page to sleep"), page.is_some()), it(8, tr("Zmień w zwykłą kartę", "Turn into an ordinary tab"), true), it(9, tr("Usuń ze stałych", "Remove from the keepers"), true),
        ]);
        self.tell_menu(at, v);
    }
    pub(crate) fn pin_picked(&mut self, item: i32) {
        if item == MENU + 50 { self.show_trays(); return; }
        if item == MENU + 51 { if let Some(t) = crate::store::Tool::ALL.get(self.dock.menu_of as usize) { crate::tools::away(&mut self.store.prefs, *t); self.store.touch_prefs(); } self.moving = true; return; }
        let pin = self.dock.menu_of;
        let Some(p) = self.store.pin(pin).cloned() else { return };
        let page = self.pin_page(pin);
        let now = page.and_then(|id| self.tab(id)).map(|t| (t.url.clone(), t.name()));
        match (item - MENU, page) {
            (1, Some(id)) => self.reload_tab(id),
            (2, Some(id)) => self.flip_sound(id),
            (3, Some(id)) => { self.turn_to(id); self.go(&p.url); }
            (4, Some(_)) => if let (Some((url, title)), Some(p)) = (now, self.store.pins.iter_mut().find(|p| p.id == pin)) { p.url = url; p.title = title; self.store.touch_pins(); },
            (5, _) => { self.open(&p.url, false, false); }
            (6, _) => { self.cmds.push(Cmd::CopyText(urls::clean(&now.map_or(p.url, |n| n.0)))); self.popups.toast(icon::LINK, tr("Skopiowano adres", "Address copied")); }
            (7, Some(id)) => self.close(id),
            (8, _) => self.unpin(pin),
            (9, _) => self.drop_pin(pin),
            _ => {}
        }
    }
    /// Opens a menu of the panel where it was asked for.
    pub(crate) fn tell_menu(&mut self, at: Pos2, items: Vec<MenuItem>) {
        if self.store.prefs.side == crate::store::Side::Bottom { let y = self.dock.home.top().min(at.y) - 4.0; self.popups.menu_up(OWN, pos2(at.x, y), items, &mut self.cmds); } else { self.popups.menu(OWN, at, items, &mut self.cmds); }
        self.moving = true;
    }

    // for tests
    pub fn pick_pin(&mut self, pin: u32, item: i32) { self.dock.menu_of = pin; self.pin_picked(MENU + item); }
    pub fn pin_place(&self, i: usize) -> Option<Rect> {
        let v = self.dock.pin_views.iter().find(|v| self.store.pins.get(i).is_some_and(|p| p.id == v.id))?;
        Some(Rect::from_min_size(self.dock.pins.min + v.base.to_vec2(), self.dock.pin_size.into()))
    }
}

fn inside_now(q: Option<Pos2>, r: Rect) -> bool { q.is_some_and(|q| r.contains(q)) }
