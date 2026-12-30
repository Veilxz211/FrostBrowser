//! The buttons people put on the bar themselves, and the place in the settings where they are dragged about.
use crate::{app::{Cmd, Frost}, draw::{self, icon}, i18n::tr, menu::Act, panels::List, store::{Prefs, Tool}, theme::{a, mix}};
use egui::{Align2, Rect, Sense, Stroke, StrokeKind, Vec2, pos2, vec2};

/// The picture, the name, what it does (with a name for its button) and the shortcut.
pub(crate) fn about(t: Tool) -> (&'static str, &'static str, (&'static str, Act), &'static str) {
    match t {
        Tool::Settings => (icon::GEAR_SIX, tr("Ustawienia", "Settings"), ("settings", Act::Settings), "Ctrl ,"),
        Tool::Downloads => (icon::DOWNLOAD_SIMPLE, tr("Pobrane", "Downloads"), ("files", Act::Downloads), "Ctrl J"),
        Tool::History => (icon::CLOCK_COUNTER_CLOCKWISE, tr("Historia", "History"), ("history", Act::History), "Ctrl H"),
        Tool::Favorites => (icon::HEART, tr("Ulubione", "Favourites"), ("favorites", Act::Favorites), "Ctrl ⇧ O"),
        Tool::Phone => (icon::DEVICE_MOBILE, tr("Telefon", "Phone"), ("phone", Act::Phone), "Alt T"),
        Tool::Private => (icon::DETECTIVE, tr("Karta prywatna", "Private tab"), ("private", Act::Private), "Ctrl ⇧ N"),
        Tool::Safe => (icon::KEY, tr("Hasła", "Passwords"), ("safe", Act::Safe), "Alt U"),
        Tool::Undo => (icon::ARROW_U_UP_LEFT, tr("Przywróć zamkniętą", "Reopen closed tab"), ("undo", Act::Undo), "Ctrl ⇧ T"),
        Tool::Dark => (icon::MOON, tr("Ciemna strona", "Dark page"), ("dark", Act::Dark), "Alt N"),
        Tool::Copy => (icon::LINK, tr("Kopiuj adres", "Copy address"), ("copy", Act::Copy), "Alt C"),
        Tool::Send => (icon::PAPER_PLANE_TILT, tr("Wyślij na telefon", "Send to the phone"), ("send", Act::Send), "Alt W"),
    }
}
/// A name short enough to stand under the picture.
fn short(t: Tool) -> &'static str {
    match t { Tool::Private => tr("Prywatna", "Private"), Tool::Undo => tr("Przywróć", "Reopen"), Tool::Dark => tr("Ciemna", "Dark"), Tool::Copy => tr("Kopiuj", "Copy"), Tool::Send => tr("Wyślij", "Send"), _ => about(t).1 }
}

#[derive(Clone, Copy, PartialEq, Debug)]
enum Zone { Foot, Top, Off }

const W: f32 = 68.0;
const H: f32 = 62.0;

impl Frost {
    /// Trays with the buttons: on the bar, along the top, and put away. A button is dragged from one to another.
    pub(crate) fn trays(&mut self, l: &mut List, pr: &mut Prefs) {
        let p = self.p;
        self.note(l, tr("Przeciągnij ikonkę tam, gdzie ma być, albo ustaw ją w innej kolejności. Kliknięcie chowa ją lub przywraca.", "Drag an icon to where it should be, or into another order. A click puts it away or brings it back."));
        let (foot, top) = (pr.foot(), pr.top_tools.clone());
        let off: Vec<Tool> = Tool::ALL.into_iter().filter(|t| !foot.contains(t) && !(pr.top_bar && top.contains(t))).collect();
        let mut zones = vec![(Zone::Foot, if pr.narrow() { tr("Na dole wąskiego paska", "At the end of the narrow bar") } else if pr.side.upright() { tr("Na dole paska", "At the end of the bar") } else { tr("Na pasku, po prawej", "On the bar, on the right") }, foot)];
        if pr.top_bar { zones.push((Zone::Top, tr("Na górze, obok menu", "Along the top, next to the menu"), top)); }
        zones.push((Zone::Off, tr("Schowane", "Put away"), off));

        let (at, down) = l.ui.input(|i| (i.pointer.interact_pos(), i.pointer.primary_down()));
        let carry = self.panels.carry;
        let cols = (((l.view.width() - 20.0) / W) as usize).max(1);
        self.panels.tools.clear();
        let mut target: Option<(Zone, usize)> = None;
        let mut click = None;
        for (z, name, all) in &zones {
            if let Some(r) = l.row(34.0) { draw::label(&l.p, pos2(r.left() + 12.0, r.bottom() - 13.0), Align2::LEFT_CENTER, name, draw::semi(14.5), a(p.content, l.alpha), r.width() - 24.0); }
            // without the one in the hand; what is under it makes room
            let mut shown: Vec<Option<Tool>> = all.iter().copied().filter(|t| carry.is_none_or(|c| c.0 != *t)).map(Some).collect();
            let origin = pos2(l.view.left() + 10.0, l.y + 4.0);
            let rows = |n: usize| n.max(1).div_ceil(cols) as f32;
            // the tray doesn't change its height while something is carried over it
            let n = if carry.is_some() { all.len().max(shown.len() + 1) } else { all.len() };
            let tray = Rect::from_min_size(origin, vec2(l.view.width() - 20.0, rows(n) * H + 8.0));
            let mut hot = false;
            if carry.is_some() && let Some(q) = at && tray.expand2(vec2(10.0, 16.0)).contains(q) && target.is_none() {
                let v = q - tray.min - vec2(4.0, 4.0);
                let i = ((v.y / H).max(0.0) as usize).min(rows(n) as usize - 1) * cols + ((v.x / W).max(0.0) as usize).min(cols - 1);
                let i = i.min(shown.len());
                target = Some((*z, i));
                shown.insert(i, None);
                hot = true;
            }
            l.row(tray.height() + 8.0);
            l.p.rect_filled(tray, draw::radius(18.0), a(p.chip, if *z == Zone::Off { 0.6 } else { 1.0 } * l.alpha));
            l.p.rect_stroke(tray, draw::radius(18.0), Stroke::new(if hot { 1.8 } else { 1.0 }, a(if hot { p.accent } else { p.outline }, l.alpha)), StrokeKind::Inside);
            if shown.is_empty() { draw::label(&l.p, tray.center(), Align2::CENTER_CENTER, tr("Upuść tu ikonkę", "Drop an icon here"), draw::text(13.0), a(p.secondary, l.alpha), tray.width()); }
            for (i, t) in shown.iter().enumerate() {
                let place = Rect::from_min_size(tray.min + vec2(4.0 + (i % cols) as f32 * W, 4.0 + (i / cols) as f32 * H), vec2(W, H)).shrink(2.0);
                let Some(t) = t else { l.p.rect_stroke(place, draw::radius(14.0), Stroke::new(1.4, a(p.accent, 0.5 * l.alpha)), StrokeKind::Inside); continue };
                // they glide aside; from one tray to another they are simply there
                let id = l.ui.scope_id().with(("tool", *t, *z as u8));
                let x = l.ui.ctx().animate_value_with_time(id.with("x"), place.left(), 0.12);
                let r = Rect::from_min_size(pos2(if (x - place.left()).abs() < 3.0 * W { x } else { place.left() }, place.top()), place.size());
                let q = l.ui.interact(if l.live() { r.intersect(l.view) } else { Rect::NOTHING }, id, Sense::click_and_drag());
                if q.hovered() && carry.is_none() { l.ui.ctx().set_cursor_icon(egui::CursorIcon::Grab); }
                self.panels.tools.push((*t, r));
                let hov = l.ui.ctx().animate_bool_with_time(id, q.hovered() && carry.is_none(), 0.10);
                if q.drag_started() && down && let Some(o) = l.ui.input(|i| i.pointer.press_origin()) { self.panels.carry = Some((*t, o - r.min)); self.moving = true; }
                if q.clicked() { click = Some((*t, *z)); }
                self.tool_chip(&l.p, r, *t, hov, l.alpha * if *z == Zone::Off { 0.75 + 0.25 * hov } else { 1.0 });
            }
        }
        if let Some((t, z)) = click {
            if z == Zone::Off { put(pr, t, Zone::Foot, usize::MAX); } else { put(pr, t, Zone::Off, 0); }
            self.cmds.push(Cmd::Tick(0.5));
        }
        if let Some((t, grab)) = carry {
            self.moving = true;
            if down {
                l.ui.ctx().set_cursor_icon(egui::CursorIcon::Grabbing);
                if let Some(q) = at {
                    let r = Rect::from_min_size(q - grab, vec2(W, H) - Vec2::splat(4.0));
                    draw::shadow(&l.p, r, 14.0, 22.0, if p.dark { 0.5 } else { 0.2 } * l.alpha);
                    draw::panel(&l.p, r, 14.0, a(p.pop, l.alpha), a(p.accent, 0.6 * l.alpha));
                    self.tool_chip(&l.p, r, t, 1.0, l.alpha);
                }
            } else {
                self.panels.carry = None;
                if let Some((z, i)) = target { put(pr, t, z, i); self.cmds.push(Cmd::Tick(0.5)); }
            }
        }
        l.y += 6.0;
    }
    fn tool_chip(&self, p: &egui::Painter, r: Rect, t: Tool, hov: f32, al: f32) {
        if hov > 0.0 { p.rect_filled(r, draw::radius(14.0), a(self.p.hover, 1.5 * hov * al)); }
        draw::glyph(p, pos2(r.center().x, r.top() + 22.0), about(t).0, 20.0, a(mix(self.p.content, self.p.ink, hov), al));
        draw::label(p, pos2(r.center().x, r.bottom() - 12.0), Align2::CENTER_CENTER, short(t), draw::text(11.5), a(self.p.secondary, al), r.width() - 6.0);
    }
}

pub(crate) fn away(pr: &mut Prefs, t: Tool) { put(pr, t, Zone::Off, 0); }
/// Takes a button from where it is and puts it somewhere else.
fn put(pr: &mut Prefs, t: Tool, z: Zone, at: usize) {
    let mut foot = pr.foot();
    foot.retain(|x| *x != t);
    pr.top_tools.retain(|x| *x != t);
    match z { Zone::Foot => foot.insert(at.min(foot.len()), t), Zone::Top => pr.top_tools.insert(at.min(pr.top_tools.len()), t), Zone::Off => {} }
    pr.set_foot(foot);
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn a_button_is_only_in_one_place() {
        let mut p = Prefs::default();
        put(&mut p, Tool::Phone, Zone::Top, 9);
        assert!(p.top_tools == [Tool::Phone] && !p.foot().contains(&Tool::Phone));
        put(&mut p, Tool::Phone, Zone::Foot, 0);
        assert!(p.top_tools.is_empty() && p.foot()[0] == Tool::Phone);
        put(&mut p, Tool::Phone, Zone::Foot, 2);
        assert_eq!(p.foot().iter().filter(|t| **t == Tool::Phone).count(), 1);
        assert_eq!(p.foot()[2], Tool::Phone);
        put(&mut p, Tool::Phone, Zone::Off, 0);
        assert!(!p.foot().contains(&Tool::Phone));
    }
}
