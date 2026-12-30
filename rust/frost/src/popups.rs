//! What pops up over everything: the page's own menu, questions, the find bar and short messages.
use crate::{app::{Cmd, Form, Frost, MenuItem, TabId}, draw::{self, icon}, i18n::tr, math::{Spring, lerp, ramp}, safe::Keep, store::Download, theme::a};
use egui::{Align2, Color32, Id, Key, Pos2, Rect, Sense, Ui, Vec2, pos2, vec2};

struct Menu { token: u64, at: Pos2, items: Vec<MenuItem>, s: Spring, sub: Option<usize>, done: bool, up: bool }
enum What { Permit { origin: String, kind: String, private: bool }, Login { host: String, name: String, password: String }, Keep { host: String, name: String, again: bool } }
struct Ask { tab: TabId, token: u64, what: What, s: Spring, fresh: bool }
enum Then { Nothing, Popup(u64), Files, Undo }
struct Toast { icon: &'static str, text: String, button: String, then: Then, s: Spring, until: f64 }

pub(crate) struct Popups {
    menu: Option<Menu>,
    asks: Vec<Ask>,
    toast: Option<Toast>,
    pub find_open: bool,
    pub find_fresh: bool,
    pub find_text: String,
    pub found: Option<(u32, u32)>,
    find: Spring,
}

impl Popups {
    pub fn new() -> Self { Popups { menu: None, asks: vec![], toast: None, find_open: false, find_fresh: false, find_text: String::new(), found: None, find: Spring::new(0.0, 0.8, 340.0) } }
    pub fn menu(&mut self, token: u64, at: Pos2, items: Vec<MenuItem>, cmds: &mut Vec<Cmd>) {
        if let Some(m) = self.menu.take().filter(|m| !m.done) { dismiss(m.token, cmds); }
        let mut s = Spring::new(0.0, 0.8, 520.0);
        s.go(1.0);
        self.menu = Some(Menu { token, at, items, s, sub: None, done: false, up: false });
    }
    /// Stands on `at` instead of hanging from it.
    pub fn menu_up(&mut self, token: u64, at: Pos2, items: Vec<MenuItem>, cmds: &mut Vec<Cmd>) { self.menu(token, at, items, cmds); if let Some(m) = &mut self.menu { m.up = true; } }
    pub fn menu_open(&self) -> bool { self.menu.as_ref().is_some_and(|m| !m.done) }
    pub fn toast(&mut self, icon: &'static str, text: &str) { self.say(icon, text, "", Then::Nothing, 2.4); }
    fn say(&mut self, icon: &'static str, text: &str, button: &str, then: Then, secs: f64) {
        let mut s = Spring::new(self.toast.as_ref().map_or(0.0, |t| t.s.x.min(0.6)), 0.68, 360.0);
        s.go(1.0);
        self.toast = Some(Toast { icon, text: text.into(), button: button.into(), then, s, until: -secs });
    }
    pub fn downloaded(&mut self, d: &Download) { self.say(icon::CHECK_CIRCLE, &d.name, tr("Pokaż", "Show"), Then::Files, 5.0); }
    pub fn can_undo(&mut self, icon: &'static str, text: &str) { self.say(icon, text, tr("Cofnij", "Undo"), Then::Undo, 5.0); }
    pub fn blocked(&mut self, _from: TabId, token: u64, url: &str, cmds: &mut Vec<Cmd>) {
        if let Some(Toast { then: Then::Popup(t), .. }) = &self.toast { cmds.push(Cmd::PopupDrop { token: *t }); }
        self.say(icon::SHIELD_CHECK, &format!("{} {}", tr("Zablokowano okno", "Blocked a window:"), crate::urls::host(url)), tr("Otwórz", "Open"), Then::Popup(token), 6.0);
    }
    pub fn ask_permit(&mut self, tab: TabId, token: u64, origin: String, kind: String, private: bool) { self.ask(tab, token, What::Permit { origin, kind, private }); }
    pub fn ask_login(&mut self, tab: TabId, token: u64, host: String) { self.ask(tab, token, What::Login { host, name: String::new(), password: String::new() }); }
    pub fn ask_save(&mut self, tab: TabId, token: u64, host: String, name: String, again: bool, cmds: &mut Vec<Cmd>) {
        // only what was typed last counts
        self.asks.retain(|q| { let old = q.tab == tab && matches!(q.what, What::Keep { .. }); if old { cmds.push(refuse(q)); } !old });
        self.ask(tab, token, What::Keep { host, name, again });
    }
    fn ask(&mut self, tab: TabId, token: u64, what: What) { let mut s = Spring::new(0.0, 0.72, 340.0); s.go(1.0); self.asks.push(Ask { tab, token, what, s, fresh: true }); }
    /// Nobody is left to hear the answers.
    pub fn forget_tab(&mut self, id: TabId, cmds: &mut Vec<Cmd>) {
        self.asks.retain(|q| { if q.tab == id { cmds.push(refuse(q)); } q.tab != id });
        if let Some(m) = self.menu.take().filter(|m| !m.done) { dismiss(m.token, cmds); }
    }
    pub fn step_back(&mut self, cmds: &mut Vec<Cmd>) -> bool {
        if let Some(m) = self.menu.as_mut().filter(|m| !m.done) { m.done = true; m.s.go(0.0); dismiss(m.token, cmds); return true; }
        if !self.asks.is_empty() { cmds.push(refuse(&self.asks.remove(0))); return true; }
        false
    }
}
/// The menu of a tab is Frost's own; the platform knows nothing of it.
fn dismiss(token: u64, cmds: &mut Vec<Cmd>) { if token != crate::dock::OWN { cmds.push(Cmd::MenuDismiss { token }); } }
fn refuse(q: &Ask) -> Cmd { match q.what { What::Permit { .. } => Cmd::Permit { token: q.token, allow: false }, What::Login { .. } => Cmd::LoginCancel { token: q.token }, What::Keep { .. } => Cmd::SaveKey { token: q.token, keep: Keep::No } } }

impl Frost {
    pub(crate) fn popups_ui(&mut self, ui: &mut Ui) {
        self.crank_ui(ui);
        ui.set_opacity(1.0);
        self.question(ui);
        ui.set_opacity(1.0);
        self.page_menu(ui);
        ui.set_opacity(1.0);
        self.toast_ui(ui);
        ui.set_opacity(1.0);
    }

    // ---------------------------------------------------------------- the page's menu

    fn page_menu(&mut self, ui: &mut Ui) {
        let Some(mut m) = self.popups.menu.take() else { return };
        let o = self.appear(ui, &mut m.s).clamp(0.0, 1.0);
        if m.done && m.s.x < 0.01 { return; }
        let ready = m.s.x > 0.3;
        let p = self.p;
        let painter = ui.painter().clone();
        const ROW: f32 = 36.0;
        let mut picked = None;
        let mut out = false;
        if !m.done {
            self.hits.push(self.screen);
            out = ui.interact(self.screen, ui.scope_id().with("menu scrim"), Sense::click_and_drag()).is_pointer_button_down_on();
        }
        let mut draw_list = |ui: &Ui, items: &[MenuItem], near: Pos2, side: Option<Rect>, o: f32, sub: Option<usize>, tag: u32| -> (Rect, Option<(usize, Rect)>) {
            let tall: f32 = items.iter().map(|i| if i.line { 9.0 } else { ROW }).sum::<f32>() + 12.0;
            let wide = items.iter().map(|i| draw::line(&painter, &i.label, draw::text(14.0), Color32::WHITE, 320.0).size().x).fold(150.0, f32::max) + 62.0;
            let s = self.screen.shrink(8.0);
            let x = match side { Some(r) if r.right() + wide > s.right() => r.left() - wide + 4.0, Some(r) => r.right() - 4.0, None => if near.x + wide > s.right() { near.x - wide } else { near.x } };
            let y = if m.up { near.y - tall } else { near.y.min(s.bottom() - tall) }.max(s.top());
            let full = Rect::from_min_size(pos2(x.max(s.left()), y), vec2(wide, tall));
            // it opens out of the place that was pressed
            let from = near.clamp(full.min, full.max);
            let r = Rect::from_min_max(from + (full.min - from) * lerp(0.55, 1.0, o), from + (full.max - from) * lerp(0.55, 1.0, o));
            let al = ramp(o, 0.0, 0.6);
            draw::shadow(&painter, r, 18.0, 36.0, if p.dark { 0.5 } else { 0.2 } * al);
            draw::panel(&painter, r, 18.0, a(p.pop, al), a(p.outline, al));
            // presses on the menu stay with it, and don't count as presses beside it
            ui.interact(full, ui.scope_id().with(("menu body", tag)), Sense::click_and_drag());
            let clip = painter.with_clip_rect(r);
            let mut y = full.top() + 6.0;
            let mut hot = None;
            for (i, it) in items.iter().enumerate() {
                if it.line { clip.hline(full.left() + 16.0..=full.right() - 16.0, y + 4.5, egui::Stroke::new(1.0, a(p.outline, al))); y += 9.0; continue; }
                let row = Rect::from_min_size(pos2(full.left() + 6.0, y), vec2(wide - 12.0, ROW));
                y += ROW;
                let q = ui.interact(row, ui.scope_id().with(("menu item", tag, i)), Sense::click());
                let on = (q.hovered() || sub == Some(i)) && it.enabled;
                if on { clip.rect_filled(row, draw::radius(12.0), a(p.accent, 0.15 * al)); }
                if q.hovered() { hot = Some((i, row)); }
                draw::label(&clip, pos2(row.left() + 14.0, row.center().y), Align2::LEFT_CENTER, &it.label, draw::text(14.0), a(if it.enabled { p.content } else { p.secondary }, al * if it.enabled { 1.0 } else { 0.55 }), wide - 60.0);
                if it.checked { draw::glyph(&clip, pos2(row.right() - 16.0, row.center().y), icon::CHECK, 15.0, a(p.ink, al)); }
                if !it.items.is_empty() { draw::glyph(&clip, pos2(row.right() - 16.0, row.center().y), icon::CARET_RIGHT, 13.0, a(p.secondary, al)); }
                if q.clicked() && it.enabled && it.items.is_empty() && ready { picked = Some(it.id); }
            }
            (full, hot)
        };
        let (_, hot) = draw_list(ui, &m.items, m.at, None, o, m.sub, 0);
        if let Some((i, _)) = hot { m.sub = (!m.items[i].items.is_empty() && m.items[i].enabled).then_some(i); }
        if let Some(i) = m.sub {
            let lines: f32 = m.items[..i].iter().map(|x| if x.line { 9.0 } else { ROW }).sum();
            let tall: f32 = m.items.iter().map(|x| if x.line { 9.0 } else { ROW }).sum::<f32>() + 12.0;
            let wide = m.items.iter().map(|x| draw::line(ui.painter(), &x.label, draw::text(14.0), Color32::WHITE, 320.0).size().x).fold(150.0, f32::max) + 62.0;
            let s = self.screen.shrink(8.0);
            let left = if m.at.x + wide > s.right() { m.at.x - wide } else { m.at.x }.max(s.left());
            let top = m.at.y.min(s.bottom() - tall).max(s.top());
            let side = Rect::from_min_size(pos2(left, top + lines), vec2(wide, ROW));
            draw_list(ui, &m.items[i].items, side.left_top(), Some(side), o, None, 1);
        }
        if let Some(item) = picked { if m.token == crate::dock::OWN { self.tab_picked(item); } else { self.cmds.push(Cmd::MenuPick { token: m.token, item }); } m.done = true; m.s.go(0.0); }
        else if out && !m.done { dismiss(m.token, &mut self.cmds); m.done = true; m.s.go(0.0); }
        self.popups.menu = Some(m);
    }

    // ---------------------------------------------------------------- questions

    fn question(&mut self, ui: &mut Ui) {
        // only questions of the page that is in sight
        let Some(i) = self.popups.asks.iter().position(|q| Some(q.tab) == self.selected) else { return };
        let mut q = self.popups.asks.remove(i);
        let o = self.appear(ui, &mut q.s);
        let ready = q.s.x > 0.9;
        let p = self.p;
        let painter = ui.painter().clone();
        let login = matches!(q.what, What::Login { .. });
        let w = 400.0f32.min(self.screen.width() - 32.0);
        let h = if login { 282.0 } else if matches!(q.what, What::Keep { .. }) { 226.0 } else { 196.0 };
        let foot = self.foot() - 14.0;
        let r = Rect::from_center_size(pos2(self.middle(), foot - h / 2.0 + 60.0 * (1.0 - o)), vec2(w, h) * lerp(0.9, 1.0, o));
        let al = ramp(o, 0.0, 0.5);
        self.hits.push(r);
        ui.interact(r, ui.scope_id().with("ask body"), Sense::click());
        draw::shadow(&painter, r, 26.0, 50.0, if p.dark { 0.55 } else { 0.22 } * al);
        draw::panel(&painter, r, 26.0, a(p.pop, al), a(p.outline, al));
        let (g, title, yes, no) = match &q.what {
            What::Permit { origin, kind, .. } => {
                let h = crate::urls::host(origin);
                let (g, what) = match kind.as_str() {
                    "camera" => (icon::VIDEO_CAMERA, tr("chce używać kamery", "wants to use the camera")),
                    "microphone" => (icon::MICROPHONE, tr("chce używać mikrofonu", "wants to use the microphone")),
                    "location" => (icon::MAP_PIN, tr("chce znać Twoją lokalizację", "wants to know your location")),
                    "notifications" => (icon::BELL, tr("chce wysyłać powiadomienia", "wants to send notifications")),
                    "clipboard" => (icon::CLIPBOARD_TEXT, tr("chce czytać schowek", "wants to read the clipboard")),
                    "downloads" => (icon::DOWNLOAD_SIMPLE, tr("chce pobrać kilka plików", "wants to download several files")),
                    "files" => (icon::FOLDER_OPEN, tr("chce zmieniać pliki", "wants to change files")),
                    "app" => (icon::ARROW_SQUARE_OUT, tr("chce otworzyć inny program", "wants to open another program")),
                    _ => (icon::QUESTION, tr("prosi o dodatkowy dostęp", "asks for more access")),
                };
                (g, format!("{h} {what}"), tr("Pozwól", "Allow"), tr("Nie pozwalaj", "Don't allow"))
            }
            What::Login { host, .. } => (icon::KEY, format!("{host} {}", tr("prosi o logowanie", "asks you to sign in")), tr("Zaloguj", "Sign in"), tr("Anuluj", "Cancel")),
            What::Keep { host, again, .. } => (icon::KEY, format!("{} {host}?", if *again { tr("Zmienić zapisane hasło do", "Change the saved password for") } else { tr("Zapisać hasło do", "Save the password for") }), if *again { tr("Zmień", "Change") } else { tr("Zapisz", "Save") }, tr("Nie teraz", "Not now")),
        };
        let c = pos2(r.left() + 46.0, r.top() + 46.0);
        painter.circle_filled(c, 24.0, a(p.accent, 0.15 * al));
        draw::glyph(&painter, c, g, 24.0, a(p.ink, al));
        let t = painter.layout(title, draw::semi(16.0), a(p.content, al), w - 108.0);
        painter.galley(pos2(r.left() + 84.0, (c.y - t.size().y / 2.0).max(r.top() + 16.0)), t, p.content);
        let (mut answer, mut never) = (None, false);
        match &mut q.what {
            What::Keep { name, .. } => { draw::label(&painter, pos2(r.left() + 84.0, r.top() + 98.0), Align2::LEFT_CENTER, if name.is_empty() { tr("Bez nazwy użytkownika", "Without a user name") } else { name }, draw::text(13.5), a(p.secondary, al), w - 100.0); }
            What::Permit { private, .. } => { draw::label(&painter, pos2(r.left() + 84.0, r.top() + 98.0), Align2::LEFT_CENTER, if *private { tr("Tylko do zamknięcia tej karty", "Only until this tab is closed") } else { tr("Frost zapamięta odpowiedź dla tej strony", "Frost will remember the answer for this site") }, draw::text(12.5), a(p.secondary, al), w - 100.0); }
            What::Login { name, password, .. } => {
                self.keyboard = true;
                for (i, (v, hint)) in [(name, tr("Nazwa użytkownika", "User name")), (password, tr("Hasło", "Password"))].into_iter().enumerate() {
                    let f = Rect::from_min_size(pos2(r.left() + 22.0, r.top() + 88.0 + i as f32 * 54.0), vec2(w - 44.0, 44.0));
                    painter.rect_filled(f, draw::radius(16.0), a(p.chip, al));
                    let e = ui.put(f.shrink2(vec2(16.0, 0.0)), egui::TextEdit::singleline(v).id(Id::unique(("login", i))).password(i == 1).frame(egui::Frame::NONE).font(draw::text(15.0)).hint_text(hint).desired_width(f32::INFINITY).align(Align2::LEFT_CENTER));
                    if q.fresh && i == 0 { e.request_focus(); }
                }
                if ui.input(|i| i.key_pressed(Key::Enter)) { answer = Some(true); }
            }
        }
        q.fresh = false;
        let mut foot = r.bottom();
        if matches!(q.what, What::Keep { .. }) {
            foot -= 30.0;
            let b = Rect::from_center_size(pos2(r.center().x, r.bottom() - 27.0), vec2(180.0, 28.0));
            let resp = ui.interact(b, ui.scope_id().with("never"), Sense::click());
            draw::label(&painter, b.center(), Align2::CENTER_CENTER, tr("Nigdy na tej stronie", "Never for this site"), draw::semi(13.0), a(if resp.hovered() { p.content } else { p.secondary }, al), 176.0);
            if resp.clicked() && ready { answer = Some(false); never = true; }
        }
        let half = (w - 44.0 - 10.0) / 2.0;
        for (i, name) in [no, yes].into_iter().enumerate() {
            let b = Rect::from_min_size(pos2(r.left() + 22.0 + i as f32 * (half + 10.0), foot - 62.0), vec2(half, 42.0));
            let resp = ui.interact(b, ui.scope_id().with(("answer", i)), Sense::click());
            if i == 1 { draw::gradient(&painter, if resp.hovered() { b.expand(1.0) } else { b }, 21.0, a(p.accent2, al), a(p.accent, al)); } else { painter.rect_filled(b, draw::radius(21.0), a(p.chip, if resp.hovered() { al * 1.3 } else { al })); }
            draw::label(&painter, b.center(), Align2::CENTER_CENTER, name, draw::semi(14.5), a(if i == 1 { Color32::WHITE } else { p.content }, al), half - 16.0);
            // a question that has only just come up can't be answered by a click meant for the page
            if resp.clicked() && ready { answer = Some(i == 1); }
        }
        match answer {
            None => self.popups.asks.insert(i, q),
            Some(false) if never => self.cmds.push(Cmd::SaveKey { token: q.token, keep: Keep::Never }),
            Some(false) => { if let What::Permit { origin, kind, private: false } = &q.what { self.store.set_permit(origin, kind, false); } self.cmds.push(refuse(&q)); }
            Some(true) => match q.what {
                What::Permit { origin, kind, private } => { if !private && kind != "app" { self.store.set_permit(&origin, &kind, true); } self.cmds.push(Cmd::Permit { token: q.token, allow: true }); }
                What::Login { name, password, .. } => self.cmds.push(Cmd::Login { token: q.token, name, password }),
                What::Keep { .. } => { self.cmds.push(Cmd::SaveKey { token: q.token, keep: Keep::Yes }); self.popups.toast(icon::CHECK_CIRCLE, tr("Zapisano hasło", "Password saved")); }
            },
        }
    }

    // ---------------------------------------------------------------- find in page

    pub(crate) fn find_bar(&mut self, ui: &mut Ui) {
        let mut s = self.popups.find;
        s.go(if self.popups.find_open { 1.0 } else { 0.0 });
        let o = self.appear(ui, &mut s);
        self.popups.find = s;
        if s.x < 0.01 { return; }
        let p = self.p;
        let painter = ui.painter().clone();
        let low = self.foot();
        let w = 420.0f32.min(self.screen.width() - 24.0);
        let r = Rect::from_center_size(pos2(self.middle(), low - 36.0 + 40.0 * (1.0 - o)), vec2(w * lerp(0.8, 1.0, o), 50.0));
        let al = ramp(o.clamp(0.0, 1.0), 0.0, 0.7);
        draw::shadow(&painter, r, 25.0, 36.0, if p.dark { 0.5 } else { 0.18 } * al);
        draw::panel(&painter, r, 25.0, a(p.pop, al), a(p.outline, al));
        if !self.popups.find_open { return; }
        self.hits.push(r);
        self.keyboard = true;
        draw::glyph(&painter, pos2(r.left() + 25.0, r.center().y), icon::MAGNIFYING_GLASS, 18.0, a(p.ink, al));
        let before = self.popups.find_text.clone();
        let (enter, back) = ui.input(|i| (i.key_pressed(Key::Enter), i.modifiers.shift));
        let mut t = std::mem::take(&mut self.popups.find_text);
        let e = ui.put(Rect::from_min_max(r.min + vec2(46.0, 0.0), r.max - vec2(186.0, 0.0)), egui::TextEdit::singleline(&mut t).id(Id::unique("find")).frame(egui::Frame::NONE).font(draw::text(15.0)).hint_text(tr("Znajdź na stronie", "Find in page")).desired_width(f32::INFINITY).align(Align2::LEFT_CENTER).lock_focus(true));
        self.popups.find_text = t.clone();
        if self.popups.find_fresh { self.popups.find_fresh = false; e.request_focus(); if !t.is_empty() { let text = t.clone(); self.on_current(|id| Cmd::Find { id, text, step: 0 }); } }
        if t != before { self.popups.found = None; if t.is_empty() { self.on_current(|id| Cmd::FindEnd { id }); } else { let text = t.clone(); self.on_current(|id| Cmd::Find { id, text, step: 0 }); } }
        if enter { e.request_focus(); self.find_step(if back { -1 } else { 1 }); }
        if let Some((at, of)) = self.popups.found.filter(|_| !t.is_empty()) {
            draw::label(&painter, pos2(r.right() - 124.0, r.center().y), Align2::RIGHT_CENTER, &format!("{at}/{of}"), draw::semi(13.0), a(if of == 0 { p.danger } else { p.secondary }, al), 70.0);
        }
        for (i, g) in [icon::CARET_UP, icon::CARET_DOWN, icon::X].into_iter().enumerate() {
            let b = Rect::from_center_size(pos2(r.right() - 96.0 + i as f32 * 36.0, r.center().y), Vec2::splat(34.0));
            let q = ui.interact(b, ui.scope_id().with(("find", i)), Sense::click());
            crate::bar::button(&painter, b, g, 16.0, a(p.content, al), if q.hovered() { a(p.hover, al) } else { Color32::TRANSPARENT });
            if q.clicked() { match i { 0 => self.find_step(-1), 1 => self.find_step(1), _ => self.find_end() } }
        }
    }

    // ---------------------------------------------------------------- short messages

    fn toast_ui(&mut self, ui: &mut Ui) {
        let Some(mut t) = self.popups.toast.take() else { return };
        if t.until < 0.0 { t.until = self.time - t.until; }
        if self.time > t.until { t.s.go(0.0); }
        let o = self.appear(ui, &mut t.s);
        if t.s.to == 0.0 && t.s.x < 0.01 { if let Then::Popup(token) = t.then { self.cmds.push(Cmd::PopupDrop { token }); } return; }
        let p = self.p;
        let painter = ui.painter().clone();
        let al = ramp(o, 0.0, 0.5);
        let phone = self.form == Form::Phone;
        let g = draw::line(&painter, &t.text, draw::semi(14.0), a(p.content, al), (self.screen.width() - 180.0).min(420.0));
        let b = draw::line(&painter, &t.button, draw::semi(13.5), a(p.ink, al), 100.0);
        let bw = if t.button.is_empty() { 18.0 } else { b.size().x + 42.0 };
        let w = 46.0 + g.size().x + bw;
        // on a phone it drops out of the strip at the top
        let c = pos2(self.middle(), self.area.top() + if phone { 38.0 } else { 34.0 } - 70.0 * (1.0 - o));
        let r = Rect::from_center_size(c, vec2(w * lerp(0.7, 1.0, o), 44.0));
        draw::shadow(&painter, r, 22.0, 34.0, if p.dark { 0.5 } else { 0.18 } * al);
        draw::panel(&painter, r, 22.0, a(p.pop, al), a(p.outline, al));
        draw::glyph(&painter, pos2(r.left() + 25.0, c.y), t.icon, 19.0, a(p.ink, al));
        let clip = painter.with_clip_rect(r);
        draw::put(&clip, g, pos2(r.left() + 44.0, c.y), Align2::LEFT_CENTER);
        self.hits.push(r);
        let body = ui.interact(r, ui.scope_id().with("toast"), Sense::click());
        if body.hovered() && t.s.to > 0.0 { t.until = t.until.max(self.time + 1.0); }
        if !t.button.is_empty() {
            let q = Rect::from_min_size(pos2(r.right() - bw + 10.0, c.y - 16.0), vec2(bw - 16.0, 32.0));
            let resp = ui.interact(q, ui.scope_id().with("toast button"), Sense::click());
            clip.rect_filled(q, draw::radius(16.0), a(p.accent, if resp.hovered() { 0.26 } else { 0.15 } * al));
            draw::put(&clip, b, q.center(), Align2::CENTER_CENTER);
            if resp.clicked() {
                match std::mem::replace(&mut t.then, Then::Nothing) { Then::Popup(token) => self.cmds.push(Cmd::PopupAllow { token }), Then::Files => self.panels.open(crate::panels::Which::Downloads), Then::Undo => self.undo_close(), Then::Nothing => {} }
                t.until = self.time;
            }
        } else if body.clicked() { t.until = self.time; }
        if self.time < t.until { ui.ctx().request_repaint_after_secs((t.until - self.time) as f32 + 0.01); }
        self.popups.toast = Some(t);
    }
}
