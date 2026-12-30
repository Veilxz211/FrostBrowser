//! Passwords and addresses as they are seen: what lies in the safe, what can be put into a field of a page, and how
//! everything moves in from Zen. The secrets themselves stay with the platform; none of them ever comes here.
use crate::{app::{Cmd, Form, Frost, TabId}, draw::{self, icon}, i18n::{count, tr}, linked::ago, math::Spring, panels::{List, Which}, store::{Link, Visit}, theme::a, urls};
use egui::{Align2, Color32, Id, Key, Rect, Sense, Ui, Vec2, pos2, vec2};
use serde::{Deserialize, Serialize};

/// A browser on this computer that something can be taken from.
#[derive(Clone, Debug, PartialEq, Deserialize)]
pub struct Source { pub browser: String, pub name: String, pub path: String, pub at: u64 }

#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct Move { pub path: String, pub word: String, pub passwords: bool, pub people: bool, pub favorites: bool, pub history: bool }

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize)]
pub enum Trouble { /// It has a primary password, and this isn't it.
    Word, Busy, Broken, /// Nothing could be written down.
    Unsaved, NotPasswords }

/// What came over.
#[derive(Clone, Debug, Default, Deserialize)]
#[serde(default)]
pub struct Brought { pub trouble: Option<Trouble>, /// Out of a file, where the passwords lie open.
    pub file: bool, pub new: usize, pub changed: usize, pub same: usize, pub failed: usize, pub contacts: usize, pub cards: usize, pub favorites: Vec<Link>, pub pins: Vec<Link>, pub visits: Vec<Visit> }

/// A login or somebody's address, without anything secret.
#[derive(Clone, Debug, PartialEq, Deserialize)]
pub struct Item { pub id: u64, pub title: String, pub sub: String, #[serde(default)] pub url: String }

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize)]
pub enum Kind { Login, Mail, Person }
#[derive(Clone, Debug, PartialEq, Deserialize)]
pub struct Offer { pub id: u64, pub kind: Kind, pub title: String, pub sub: String }

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum Keep { Yes, No, Never }

struct Offers { tab: TabId, field: Rect, list: Vec<Offer>, s: Spring, pick: Option<usize>, by_keys: bool, place: Rect, since: f64, gone: bool }

pub(crate) struct Safe {
    pub logins: Vec<Item>, pub mails: Vec<String>, pub people: Vec<Item>,
    sources: Option<Vec<Source>>, asked: bool, from: usize, want: [bool; 4], word: String, needs_word: bool, running: bool, done: Option<Vec<(bool, String)>>,
    offers: Option<Offers>,
    sure: Option<(u64, f64)>,
}
impl Safe {
    pub fn new() -> Self { Safe { logins: vec![], mails: vec![], people: vec![], sources: None, asked: false, from: 0, want: [true; 4], word: String::new(), needs_word: false, running: false, done: None, offers: None, sure: None } }
    /// Looks around again the next time somebody comes.
    pub fn forget_sources(&mut self) { self.asked = false; }
}

impl Frost {
    pub(crate) fn brought(&mut self, b: Brought) {
        self.safe.running = false;
        self.safe.needs_word = b.trouble == Some(Trouble::Word);
        let mut said: Vec<(bool, String)> = vec![];
        if let Some(t) = b.trouble {
            let again = !self.safe.word.is_empty();
            said.push((false, match t {
                Trouble::Word if again => tr("To nie jest to hasło główne. Spróbuj jeszcze raz.", "That isn't the primary password. Try again."),
                Trouble::Word => tr("Hasła są tam zamknięte hasłem głównym. Wpisz je i spróbuj jeszcze raz.", "The passwords there are locked with a primary password. Type it in and try again."),
                Trouble::Busy => tr("Ta przeglądarka trzyma teraz swoje pliki. Zamknij ją i spróbuj jeszcze raz.", "That browser is holding on to its files. Close it and try again."),
                Trouble::Broken => tr("Nie udało się odczytać tego profilu. Możesz wyeksportować hasła do pliku CSV i wczytać je niżej.", "This profile couldn't be read. You can export the passwords to a CSV file and load it below."),
                Trouble::Unsaved => tr("Windows nie pozwolił zapisać haseł. Nic nie zostało zmienione w tamtej przeglądarce.", "Windows didn't let the passwords be saved. Nothing was changed in the other browser."),
                Trouble::NotPasswords => tr("W tym pliku nie ma haseł w układzie, który Frost zna.", "This file has no passwords in a layout Frost knows."),
            }.into()));
            self.safe.word.clear();
            self.safe.done = Some(said);
            return;
        }
        self.safe.word.clear();
        let mut have: std::collections::HashSet<String> = self.store.favorites.iter().map(|f| f.url.trim_end_matches('/').to_owned()).collect();
        let fresh: Vec<Link> = b.favorites.into_iter().filter(|f| have.insert(f.url.trim_end_matches('/').to_owned())).collect();
        let (likes, was) = (fresh.len(), self.store.history.len());
        if likes > 0 { let mut all = self.store.favorites.clone(); all.extend(fresh); self.store.set_favorites(all); }
        // what lay at the top of the other browser lies at the top here
        let mut kept = 0;
        for l in b.pins {
            if self.store.pins.iter().any(|p| p.url.trim_end_matches('/') == l.url.trim_end_matches('/')) { continue; }
            self.store.keep(&l.url, &l.title, usize::MAX);
            kept += 1;
        }
        self.store.take_visits(b.visits);
        let visits = self.store.history.len().saturating_sub(was);
        let mut line = |n: usize, one, few, many| if n > 0 { said.push((true, format!("{n} {}", count(n, one, few, many)))); };
        line(b.new, tr("hasło przeniesione", "password moved in"), tr("hasła przeniesione", "passwords moved in"), tr("haseł przeniesionych", "passwords moved in"));
        line(b.changed, tr("hasło zmienione na nowsze", "password brought up to date"), tr("hasła zmienione na nowsze", "passwords brought up to date"), tr("haseł zmienionych na nowsze", "passwords brought up to date"));
        line(b.same, tr("hasło już tu było", "password was here already"), tr("hasła już tu były", "passwords were here already"), tr("haseł już tu było", "passwords were here already"));
        line(b.contacts, tr("adres (e-mail lub pocztowy)", "address (e-mail or postal)"), tr("adresy (e-mail i pocztowe)", "addresses (e-mail and postal)"), tr("adresów (e-mail i pocztowych)", "addresses (e-mail and postal)"));
        line(likes, tr("nowa strona w ulubionych", "new favourite"), tr("nowe strony w ulubionych", "new favourites"), tr("nowych stron w ulubionych", "new favourites"));
        line(kept, tr("stała karta na górze paska", "keeper at the top of the bar"), tr("stałe karty na górze paska", "keepers at the top of the bar"), tr("stałych kart na górze paska", "keepers at the top of the bar"));
        line(visits, tr("strona w historii", "page of history"), tr("strony w historii", "pages of history"), tr("stron w historii", "pages of history"));
        if said.is_empty() { said.push((true, tr("Wszystko, co tam było, jest już we Froście", "Everything that was there is in Frost already").into())); }
        if b.failed > 0 { said.push((false, format!("{} {}", b.failed, count(b.failed, tr("hasła nie dało się odczytać", "password couldn't be read"), tr("haseł nie dało się odczytać", "passwords couldn't be read"), tr("haseł nie dało się odczytać", "passwords couldn't be read"))))); }
        if b.cards > 0 { said.push((false, tr("Karty płatnicze zostały: tylko tamta przeglądarka może je otworzyć", "Payment cards stayed behind: only that browser can open them").into())); }
        if b.file { said.push((false, tr("W pliku CSV hasła są zapisane otwartym tekstem. Usuń go, gdy już wszystko działa", "The passwords in the CSV file can be read by anyone. Delete it once everything works").into())); }
        self.safe.done = Some(said);
        self.popups.toast(icon::CHECK_CIRCLE, tr("Przeniesiono", "Moved in"));
    }
    pub(crate) fn found_sources(&mut self, all: Vec<Source>) { self.safe.from = self.safe.from.min(all.len().saturating_sub(1)); self.safe.sources = Some(all); }

    // ---------------------------------------------------------------- the page of the settings

    pub(crate) fn move_page(&mut self, l: &mut List) {
        let p = self.p;
        if !self.safe.asked { self.safe.asked = true; self.cmds.push(Cmd::FindSources); }
        let all = self.safe.sources.clone();
        self.section(l, tr("SKĄD", "FROM"));
        match &all {
            None => self.note(l, tr("Szukam przeglądarek…", "Looking for browsers…")),
            Some(v) if v.is_empty() => self.note(l, tr("Nie widzę tu Zen ani Firefoksa. Hasła możesz wczytać z pliku CSV, niżej.", "There is no Zen or Firefox here. Passwords can be loaded from a CSV file, below.")),
            Some(v) => for (i, s) in v.iter().enumerate() {
                let Some(r) = l.row(58.0) else { continue };
                let q = l.click(r, ("source", i));
                let on = i == self.safe.from;
                let b = r.shrink2(vec2(0.0, 2.0));
                if on || q.hovered() { l.p.rect_filled(b, draw::radius(16.0), a(if on { a(p.accent, 0.13) } else { p.hover }, l.alpha)); }
                let c = pos2(r.left() + 30.0, r.center().y);
                l.p.circle_filled(c, 17.0, a(p.accent, 0.16 * l.alpha));
                draw::label(&l.p, c, Align2::CENTER_CENTER, &s.browser[..1], draw::bold(16.0), a(p.ink, l.alpha), 30.0);
                draw::label(&l.p, pos2(r.left() + 58.0, c.y - 9.0), Align2::LEFT_CENTER, &s.browser, draw::semi(14.5), a(p.content, l.alpha), 200.0);
                draw::label(&l.p, pos2(r.left() + 58.0, c.y + 10.0), Align2::LEFT_CENTER, &format!("{} · {} {}", s.name, tr("używany", "used"), ago(s.at)), draw::text(12.5), a(p.secondary, l.alpha), r.width() - 110.0);
                if v.len() > 1 {
                    let o = pos2(r.right() - 26.0, c.y);
                    l.p.circle_stroke(o, 9.0, egui::Stroke::new(1.6, a(if on { p.accent } else { p.secondary }, l.alpha)));
                    if on { l.p.circle_filled(o, 5.0, a(p.accent, l.alpha)); }
                }
                if q.clicked() && !on { self.safe.from = i; self.safe.needs_word = false; self.safe.done = None; }
            },
        }
        let source = all.as_ref().and_then(|v| v.get(self.safe.from)).cloned();
        if let Some(s) = source {
            self.section(l, tr("CO", "WHAT"));
            let mut w = self.safe.want;
            self.flip(l, tr("Hasła", "Passwords"), tr("Loginy i hasła do wszystkich stron", "Names and passwords for every site"), &mut w[0]);
            self.flip(l, tr("Maile i adresy", "E-mails and addresses"), tr("Frost podpowie je w formularzach", "Frost will offer them in forms"), &mut w[1]);
            self.flip(l, tr("Zakładki i przypięte karty", "Bookmarks and pinned tabs"), tr("Trafią do ulubionych, a „essentials” z Zen na górę paska", "They go to the favourites, and the essentials of Zen to the top of the bar"), &mut w[2]);
            self.flip(l, tr("Historia", "History"), "", &mut w[3]);
            self.safe.want = w;
            let mut enter = false;
            if self.safe.needs_word && let Some(r) = l.row(58.0) {
                let f = Rect::from_min_size(r.min + vec2(8.0, 7.0), vec2(r.width() - 16.0, 44.0));
                l.p.rect_filled(f, draw::radius(16.0), a(p.chip, l.alpha));
                draw::glyph(&l.p, pos2(f.left() + 22.0, f.center().y), icon::KEY, 17.0, a(p.secondary, l.alpha));
                let id = Id::unique("primary password");
                let e = l.field(f.shrink2(vec2(42.0, 0.0)), egui::TextEdit::singleline(&mut self.safe.word).id(id).password(true).frame(egui::Frame::NONE).font(draw::text(15.0)).hint_text(tr("Hasło główne", "Primary password")).desired_width(f32::INFINITY).align(Align2::LEFT_CENTER));
                enter = e.lost_focus() && l.ui.input(|i| i.key_pressed(Key::Enter));
            }
            if let Some(r) = l.row(66.0) {
                let any = w.iter().any(|x| *x) && !self.safe.running;
                let name = if self.safe.running { tr("Przenoszę…", "Moving…").to_owned() } else { format!("{} {}", tr("Przenieś z", "Move from"), s.browser) };
                let g = draw::line(&l.p, &name, draw::semi(15.0), a(Color32::WHITE, l.alpha), 260.0);
                let b = Rect::from_min_size(pos2(r.left() + 10.0, r.top() + 14.0), vec2(g.size().x + 52.0, 42.0));
                let q = l.click(b, "move in");
                let k = l.alpha * if any { 1.0 } else { 0.55 };
                draw::gradient(&l.p, if q.hovered() && any { b.expand(1.0) } else { b }, 21.0, a(p.accent2, k), a(p.accent, k));
                draw::put(&l.p, g, b.center(), Align2::CENTER_CENTER);
                if self.safe.running { draw::spinner(&l.p, pos2(b.right() + 26.0, b.center().y), 9.0, self.time, a(p.ink, l.alpha)); self.moving = true; }
                if (q.clicked() || enter) && any {
                    self.safe.running = true;
                    self.safe.done = None;
                    self.cmds.push(Cmd::Bring(Move { path: s.path, word: self.safe.word.clone(), passwords: w[0], people: w[1], favorites: w[2], history: w[3] }));
                }
            }
        }
        for (good, text) in self.safe.done.clone().into_iter().flatten() {
            let g = l.p.layout(text, draw::semi(14.0), a(if good { p.content } else { p.secondary }, l.alpha), l.view.width() - 60.0);
            let Some(r) = l.row(g.size().y + 14.0) else { continue };
            draw::glyph(&l.p, pos2(r.left() + 24.0, r.center().y), if good { icon::CHECK_CIRCLE } else { icon::INFO }, 18.0, a(if good { p.ink } else { p.secondary }, l.alpha));
            l.p.galley(pos2(r.left() + 44.0, r.center().y - g.size().y / 2.0), g, p.content);
        }
        self.section(l, tr("INACZEJ", "ANOTHER WAY"));
        if self.button_row(l, tr("Hasła z pliku CSV", "Passwords from a CSV file"), tr("Taki plik zrobi każda przeglądarka", "Any browser can make one"), tr("Wybierz", "Choose")) && !self.safe.running { self.cmds.push(Cmd::BringFile); }
        if self.button_row(l, tr("Co już tu jest", "What is here already"), &self.safe_size(), tr("Pokaż", "Show")) { self.panels.swap(Which::Keys); }
        self.note(l, tr("W tamtej przeglądarce nic się nie zmienia. Zalogowania, karty płatnicze i klucze dostępu nie dają się przenieść.", "Nothing changes in the other browser. Sign-ins, payment cards and passkeys can't be moved."));
    }
    fn safe_size(&self) -> String {
        let (n, m) = (self.safe.logins.len(), self.safe.mails.len() + self.safe.people.len());
        format!("{n} {}, {m} {}", count(n, tr("hasło", "password"), tr("hasła", "passwords"), tr("haseł", "passwords")), count(m, tr("adres", "address"), tr("adresy", "addresses"), tr("adresów", "addresses")))
    }
    pub(crate) fn open_move(&mut self) { self.safe.forget_sources(); self.panels.open_at(Which::Settings, crate::panels::MOVE); }

    // ---------------------------------------------------------------- the list

    /// Gives the address of a site that is to be opened.
    pub(crate) fn key_list(&mut self, l: &mut List, words: &str) -> Option<String> {
        let words = words.to_lowercase();
        let fits = |s: &[&str]| words.split_whitespace().all(|w| s.iter().any(|x| x.to_lowercase().contains(w)));
        let logins: Vec<Item> = self.safe.logins.iter().filter(|i| fits(&[&i.title, &i.sub])).cloned().collect();
        let mails: Vec<String> = self.safe.mails.iter().filter(|m| fits(&[m])).cloned().collect();
        let people: Vec<Item> = self.safe.people.iter().filter(|i| fits(&[&i.title, &i.sub])).cloned().collect();
        let p = self.p;
        if logins.is_empty() && mails.is_empty() && people.is_empty() {
            if !words.trim().is_empty() { self.nothing(l, icon::KEY, tr("Nic nie pasuje", "Nothing matches")); return None; }
            let c = l.view.center() - vec2(0.0, 70.0);
            draw::glyph(&l.p, c, icon::KEY, 46.0, a(p.secondary, 0.6 * l.alpha));
            draw::label(&l.p, c + vec2(0.0, 48.0), Align2::CENTER_CENTER, tr("Nie ma tu jeszcze żadnych haseł", "No passwords here yet"), draw::semi(16.0), a(p.content, l.alpha), l.view.width());
            draw::label(&l.p, c + vec2(0.0, 74.0), Align2::CENTER_CENTER, tr("Przenieś je z Zen albo zaloguj się gdzieś, a Frost zapyta, czy zapisać", "Move them in from Zen, or sign in somewhere and Frost will ask to save"), draw::text(13.5), a(p.secondary, l.alpha), l.view.width());
            let g = draw::line(&l.p, tr("Przenieś z Zen", "Move from Zen"), draw::semi(14.5), a(Color32::WHITE, l.alpha), 260.0);
            let b = Rect::from_center_size(c + vec2(0.0, 120.0), vec2(g.size().x + 48.0, 42.0));
            let q = l.click(b, "to move");
            draw::gradient(&l.p, if q.hovered() { b.expand(1.0) } else { b }, 21.0, a(p.accent2, l.alpha), a(p.accent, l.alpha));
            draw::put(&l.p, g, b.center(), Align2::CENTER_CENTER);
            if q.clicked() { self.open_move(); }
            return None;
        }
        let mut out = None;
        let ink = p.ink;
        if !logins.is_empty() { self.section(l, tr("HASŁA", "PASSWORDS")); }
        for i in logins {
            let Some(r) = l.row(54.0) else { continue };
            let host = urls::host(&i.url);
            let tex = self.icon(&l.ui.ctx().clone(), &host);
            if self.key_row(l, r, i.id, &i.title, if i.sub.is_empty() { tr("bez nazwy użytkownika", "no user name") } else { &i.sub }, true, !i.sub.is_empty(), |p, c, al| draw::favicon(p, Rect::from_center_size(c, Vec2::splat(26.0)), tex.as_ref(), &host, al)) { out = Some(i.url); }
        }
        if !mails.is_empty() { self.section(l, tr("MAILE", "E-MAILS")); }
        for m in mails {
            let Some(r) = l.row(46.0) else { continue };
            let id = mail_id(&m);
            self.key_row(l, r, id, &m, "", false, true, |p, c, al| draw::glyph(p, c, icon::ENVELOPE_SIMPLE, 20.0, a(ink, al)));
        }
        if !people.is_empty() { self.section(l, tr("ADRESY", "ADDRESSES")); }
        for i in people {
            let Some(r) = l.row(54.0) else { continue };
            self.key_row(l, r, i.id, &i.title, &i.sub, false, false, |p, c, al| draw::glyph(p, c, icon::USER_CIRCLE, 24.0, a(ink, al)));
        }
        out
    }
    /// Says whether the row itself was pressed.
    #[allow(clippy::too_many_arguments)]
    fn key_row(&mut self, l: &mut List, r: Rect, id: u64, title: &str, sub: &str, secret: bool, named: bool, badge: impl FnOnce(&egui::Painter, egui::Pos2, f32)) -> bool {
        let p = self.p;
        let q = l.click(r, ("key", id));
        if q.hovered() { l.p.rect_filled(r.shrink2(vec2(0.0, 1.0)), draw::radius(16.0), a(p.hover, l.alpha)); }
        badge(&l.p, pos2(r.left() + 28.0, r.center().y), l.alpha);
        let y = if sub.is_empty() { 0.0 } else { 9.0 };
        draw::label(&l.p, pos2(r.left() + 54.0, r.center().y - y), Align2::LEFT_CENTER, title, draw::semi(14.5), a(p.content, l.alpha), r.width() - 190.0);
        if !sub.is_empty() { draw::label(&l.p, pos2(r.left() + 54.0, r.center().y + 10.0), Align2::LEFT_CENTER, sub, draw::text(12.5), a(p.secondary, l.alpha), r.width() - 190.0); }
        let armed = self.safe.sure.is_some_and(|(i, t)| i == id && self.time - t < 4.0);
        let mut say = None;
        let mut x = r.right() - 26.0;
        let mut small = |x: &mut f32, name: &'static str, g: &str, hot: bool, tip: &'static str| {
            let b = Rect::from_center_size(pos2(*x, r.center().y), Vec2::splat(34.0));
            *x -= 37.0;
            let q = l.click(b, (name, id));
            crate::bar::button(&l.p, b, g, 17.0, a(if hot { Color32::WHITE } else { p.secondary }, l.alpha), if hot { a(p.danger, l.alpha) } else if q.hovered() { a(p.chip, l.alpha) } else { Color32::TRANSPARENT });
            if q.hovered() { say = Some((b, tip)); }
            q.clicked()
        };
        let mail = !secret && named;
        if small(&mut x, "drop", if armed { icon::CHECK } else { icon::TRASH }, armed, if armed { tr("Kliknij jeszcze raz, żeby usunąć", "Press again to delete") } else { tr("Usuń", "Delete") }) {
            if armed { self.safe.sure = None; self.cmds.push(if mail { Cmd::DropMail(title.into()) } else { Cmd::DropKey { id } }); } else { self.safe.sure = Some((id, self.time)); }
        }
        if secret && small(&mut x, "secret", icon::PASSWORD, false, tr("Kopiuj hasło", "Copy the password")) {
            self.cmds.push(Cmd::CopyKey { id });
            self.popups.toast(icon::KEY, tr("Skopiowano hasło. Za minutę zniknie ze schowka", "Password copied. It leaves the clipboard in a minute"));
        }
        if named && small(&mut x, "name", icon::COPY, false, if mail { tr("Kopiuj", "Copy") } else { tr("Kopiuj nazwę użytkownika", "Copy the user name") }) {
            self.cmds.push(Cmd::CopyText(if mail { title } else { sub }.into()));
            self.popups.toast(icon::COPY, tr("Skopiowano", "Copied"));
        }
        if let Some((b, tip)) = say {
            let g = draw::line(&l.p, tip, draw::semi(12.5), a(p.content, l.alpha), 300.0);
            let t = Rect::from_min_size(pos2((b.center().x - g.size().x / 2.0 - 12.0).min(r.right() - g.size().x - 24.0), if b.top() - 30.0 < l.view.top() { b.bottom() + 2.0 } else { b.top() - 30.0 }), vec2(g.size().x + 24.0, 28.0));
            let top = l.ui.ctx().layer_painter(egui::LayerId::new(egui::Order::Tooltip, Id::unique("key tip"))).with_clip_rect(l.view.expand(12.0));
            draw::shadow(&top, t, 14.0, 20.0, 0.2 * l.alpha);
            draw::panel(&top, t, 14.0, a(p.pop, l.alpha), a(p.outline, l.alpha));
            draw::put(&top, g, t.center(), Align2::CENTER_CENTER);
        }
        q.clicked()
    }

    // ---------------------------------------------------------------- under a field of a page

    pub(crate) fn offer(&mut self, tab: TabId, field: Rect, list: Vec<Offer>) {
        if list.is_empty() || self.form == Form::Phone { self.offer_gone(tab, true); return; }
        match self.safe.offers.as_mut().filter(|o| o.tab == tab && !o.gone) {
            // the same field while somebody types
            Some(o) => { if o.list != list { o.pick = o.pick.filter(|_| o.by_keys).map(|i| i.min(list.len() - 1)); o.list = list; } if o.field != field { o.since = self.time; } o.field = field; }
            None => { let mut s = Spring::new(0.0, 1.0, 620.0); s.go(1.0); self.safe.offers = Some(Offers { tab, field, list, s, pick: None, by_keys: false, place: Rect::NOTHING, since: self.time, gone: false }); }
        }
    }
    /// The field isn't being looked at any more. While the hand is on the list, it stays.
    pub(crate) fn offer_gone(&mut self, tab: TabId, sure: bool) {
        let at = self.pointer;
        if let Some(o) = self.safe.offers.as_mut().filter(|o| o.tab == tab) && (sure || !o.by_keys && !at.is_some_and(|q| o.place.contains(q))) { o.gone = true; o.by_keys = false; o.s.go(0.0); }
    }
    fn offers_shown(&self) -> bool { self.safe.offers.as_ref().is_some_and(|o| !o.gone && self.selected == Some(o.tab)) && !self.panels.is_open() && !self.search.is_open() && !self.crank.is_open() && !self.popups.menu_open() && self.over.amount() < 0.01 && self.slide.is_none() }
    /// The arrow down goes from the field into the list.
    pub(crate) fn offers_key(&mut self) -> bool {
        if !self.offers_shown() { return false; }
        let Some(o) = self.safe.offers.as_mut().filter(|o| !o.by_keys) else { return false };
        o.by_keys = true;
        o.pick = Some(0);
        true
    }
    pub(crate) fn offers_back(&mut self) -> bool {
        if !self.offers_shown() { return false; }
        let tab = self.safe.offers.as_ref().map(|o| o.tab);
        if let Some(t) = tab { self.offer_gone(t, true); }
        true
    }
    pub(crate) fn offers_ui(&mut self, ui: &mut Ui) {
        self.pointer = ui.input(|i| i.pointer.hover_pos());
        let shown = self.offers_shown();
        let Some(mut o) = self.safe.offers.take() else { return };
        if !shown && !o.gone { o.gone = true; o.by_keys = false; o.s.go(0.0); }
        let mut s = o.s;
        self.appear(ui, &mut s);
        o.s = s;
        if o.gone && o.s.x < 0.01 { return; }
        let p = self.p;
        let painter = ui.painter().clone();
        const ROW: f32 = 50.0;
        let w = o.field.width().clamp(270.0, 420.0);
        let h = ROW * o.list.len() as f32 + 12.0;
        let x = o.field.left().min(self.area.right() - w - 8.0).max(self.area.left() + 8.0);
        let y = if o.field.bottom() + 6.0 + h > self.area.bottom() - 8.0 && o.field.top() - 6.0 - h > self.area.top() { o.field.top() - 6.0 - h } else { o.field.bottom() + 6.0 };
        let r = Rect::from_min_size(pos2(x, y), vec2(w, h));
        o.place = r;
        draw::shadow(&painter, r, 18.0, 34.0, if p.dark { 0.5 } else { 0.2 });
        draw::panel(&painter, r, 18.0, p.pop, p.outline);
        let mut chosen = None;
        if !o.gone {
            self.hits.push(r);
            ui.interact(r, ui.scope_id().with("offers body"), Sense::click());
            if o.by_keys {
                self.keyboard = true;
                let n = o.list.len();
                let (down, up, enter) = ui.input(|i| (i.key_pressed(Key::ArrowDown) || i.key_pressed(Key::Tab), i.key_pressed(Key::ArrowUp), i.key_pressed(Key::Enter)));
                let at = o.pick.unwrap_or(0);
                if down { o.pick = Some((at + 1) % n); }
                if up { if at == 0 { o.by_keys = false; o.pick = None; } else { o.pick = Some(at - 1); } }
                if enter { chosen = o.pick; }
            }
        }
        // one that has only just come up can't be pressed by a click meant for the page
        let ready = self.time - o.since > 0.25;
        for (i, x) in o.list.iter().enumerate() {
            let row = Rect::from_min_size(r.min + vec2(6.0, 6.0 + ROW * i as f32), vec2(w - 12.0, ROW));
            let q = ui.interact(if o.gone { Rect::NOTHING } else { row }, ui.scope_id().with(("offer", i)), Sense::click());
            if q.hovered() || o.pick == Some(i) { painter.rect_filled(row, draw::radius(13.0), a(p.accent, 0.15)); }
            let c = pos2(row.left() + 23.0, row.center().y);
            painter.circle_filled(c, 15.0, a(p.accent, 0.14));
            draw::glyph(&painter, c, match x.kind { Kind::Login => icon::KEY, Kind::Mail => icon::ENVELOPE_SIMPLE, Kind::Person => icon::USER }, 16.0, p.ink);
            let dy = if x.sub.is_empty() { 0.0 } else { 8.5 };
            draw::label(&painter, pos2(row.left() + 48.0, c.y - dy), Align2::LEFT_CENTER, if x.title.is_empty() { tr("Hasło bez nazwy użytkownika", "Password without a user name") } else { &x.title }, draw::semi(14.0), p.content, w - 72.0);
            if !x.sub.is_empty() { draw::label(&painter, pos2(row.left() + 48.0, c.y + 9.5), Align2::LEFT_CENTER, &x.sub, draw::text(12.0), p.secondary, w - 72.0); }
            if q.clicked() && ready { chosen = Some(i); }
        }
        if let Some(i) = chosen { self.cmds.push(Cmd::Fill { id: o.tab, offer: o.list[i].id }); o.gone = true; o.by_keys = false; o.s.go(0.0); }
        self.safe.offers = Some(o);
    }
    /// Where the list under a field is.
    pub fn offers_place(&self) -> Option<Rect> { self.safe.offers.as_ref().filter(|o| !o.gone).map(|o| o.place) }
}
fn mail_id(m: &str) -> u64 { m.bytes().fold(0xcbf2_9ce4_8422_2325, |h, b| (h ^ b as u64).wrapping_mul(0x100_0000_01b3)) | 1 << 63 }
