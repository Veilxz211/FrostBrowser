//! What a computer and a phone tell each other, and where it is seen. How they talk is in `link.rs`.
use crate::{app::{Cmd, Form, Frost}, draw::{self, icon}, i18n::{count, tr}, link::{self, Found, Line, Me, News, Order, PORT, Peer, Wake}, panels::{List, Which}, store::{Link, Visit, now}, theme::a, urls};
use egui::{Align2, Color32, Rect, Vec2, pos2, vec2};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::HashMap;

/// A tab that is open over there.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Far { pub url: String, pub title: String, pub at: u64 }

/// What is remembered about the other one, in `link.json`.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Book {
    id: String,
    pub peer: Option<Peer>,
    /// The newest visit it told of.
    have: u64,
    /// The favourites both had when they last agreed: what is missing since then was taken out on purpose.
    base: Vec<String>,
    pub tabs: Vec<Far>,
    pub seen: u64,
    /// Waits until it is around.
    out: Vec<Value>,
    /// What came lately, so that nothing comes twice.
    took: Vec<String>,
}

#[derive(Default)]
pub(crate) struct Linked {
    pub book: Book,
    line: Option<Line>,
    start: Option<(String, Wake)>,
    pub up: bool,
    looking: bool,
    found: Vec<Found>,
    /// Name, digits, and whether they were already confirmed here.
    code: Option<(String, String, bool)>,
    asked: Option<String>,
    failed: bool,
    tabs_due: Option<f64>,
    visits_due: Option<f64>,
    /// Visits up to here were told.
    told: Option<u64>,
    likes: Vec<Link>,
    rev: u64,
    /// The other one's favourites, and what was sent to it as the new truth.
    theirs: Option<(u64, Vec<Link>)>,
    pending: Option<(u64, Vec<Link>)>,
}
impl Linked { pub fn read(book: Book) -> Self { Linked { book, ..Default::default() } } }

/// The same page, however its address is written.
fn key(url: &str) -> String { let u = url.split_once("://").map_or(url, |x| x.1); u.strip_prefix("www.").unwrap_or(u).trim_end_matches('/').to_owned() }
fn web(url: &str) -> bool { (url.starts_with("https://") || url.starts_with("http://")) && url.len() < 8000 }

/// Both lists together, without what one of them took out since `base`.
fn merge(mine: &[Link], theirs: &[Link], base: &[String]) -> Vec<Link> {
    let has = |l: &[Link], k: &str| l.iter().any(|x| key(&x.url) == k);
    let mut out: Vec<Link> = mine.iter().filter(|m| { let k = key(&m.url); has(theirs, &k) || !base.contains(&k) }).cloned().collect();
    for t in theirs { let k = key(&t.url); if !has(&out, &k) && !base.contains(&k) && web(&t.url) { out.push(t.clone()); } }
    out
}

impl Frost {
    /// Lets Frost talk to the other device. `wake` is called from another thread when there is something new.
    pub fn link_start(&mut self, name: String, wake: Wake) {
        self.linked.start = Some((name, wake));
        if self.linked.book.peer.is_some() { self.link_line(); }
    }
    /// A phone listens only while it is looked at.
    pub fn link_stop(&mut self) { self.linked.line = None; self.linked.up = false; self.linked.looking = false; }

    fn link_line(&mut self) {
        let l = &mut self.linked;
        if l.line.is_some() { return; }
        let Some((name, wake)) = l.start.clone() else { return };
        if l.book.id.is_empty() { l.book.id = link::hex(&link::random::<8>()); }
        let me = Me { id: l.book.id.clone(), name };
        let line = if self.form == Form::Desktop { link::call(me, PORT, wake) } else { link::serve(me, PORT, wake) };
        line.order(Order::Peer(l.book.peer.clone()));
        l.line = Some(line);
        self.link_keep();
    }
    fn link_order(&mut self, o: Order) { self.link_line(); if let Some(l) = &self.linked.line { l.order(o); } }
    fn link_say(&self, v: Value) { if let Some(l) = self.linked.line.as_ref().filter(|_| self.linked.up) { l.order(Order::Send(v)); } }
    fn link_keep(&mut self) { self.store.save_as("link.json", &self.linked.book); }
    pub(crate) fn has_peer(&self) -> bool { self.linked.book.peer.is_some() }

    // ---------------------------------------------------------------- what is told

    /// Something about the tabs changed.
    pub(crate) fn link_tabs(&mut self) { if self.linked.up { self.linked.tabs_due.get_or_insert(self.time + 0.8); } }
    pub(crate) fn link_visit(&mut self) { if self.linked.up { self.linked.visits_due.get_or_insert(self.time + 2.5); } }

    /// Once in every picture.
    pub(crate) fn link_poll(&mut self, ctx: &egui::Context) {
        let mut news = vec![];
        if let Some(l) = &self.linked.line { while let Some(n) = l.news() { news.push(n); } }
        for n in news { self.link_news(n); }
        // looks for a phone only while somebody waits for it
        let want = self.panels.is_open() && self.panels.which() == Which::Phone && !self.has_peer() && self.linked.start.is_some();
        if want != self.linked.looking {
            self.linked.looking = want;
            (self.linked.found, self.linked.code, self.linked.asked, self.linked.failed) = (vec![], None, None, false);
            self.link_order(Order::Look(want));
        }
        if !self.linked.up { return; }
        let t = self.time;
        if self.linked.tabs_due.is_some_and(|d| d <= t) { self.linked.tabs_due = None; self.send_tabs(); }
        if self.linked.visits_due.is_some_and(|d| d <= t) { self.linked.visits_due = None; self.send_visits(); }
        if self.store.prefs.share_favorites && self.linked.likes != self.store.favorites { self.linked.likes = self.store.favorites.clone(); self.liked_here(); }
        if let Some(d) = [self.linked.tabs_due, self.linked.visits_due].into_iter().flatten().reduce(f64::min) { ctx.request_repaint_after_secs((d - t).max(0.0) as f32 + 0.02); }
    }

    fn send_tabs(&self) {
        let on = self.store.prefs.share_tabs;
        let all: Vec<_> = self.tabs.iter().filter(|t| on && !t.private && web(&t.url)).take(300).map(|t| json!({ "url": t.url, "title": t.name(), "at": if self.selected == Some(t.id) { now() } else { 0 } })).collect();
        self.link_say(json!({ "k": "tabs", "tabs": all }));
    }
    fn send_visits(&mut self) {
        let Some(told) = self.linked.told.filter(|_| self.store.prefs.share_history) else { return };
        // the second that is still running may bring more
        let end = now();
        let all: Vec<&Visit> = self.store.history.iter().filter(|v| v.at > told && v.at < end && web(&v.url)).collect();
        let Some(last) = all.last().map(|v| v.at) else { return };
        let all = &all[all.len().saturating_sub(3000)..];
        for some in all.chunks(300) { self.link_say(json!({ "k": "visits", "list": some })); }
        self.linked.told = Some(last);
    }
    /// A phone tells its list, and the computer answers with what both should have.
    fn liked_here(&mut self) {
        if self.form == Form::Desktop { self.agree_on_likes(); return; }
        self.linked.rev += 1;
        self.link_say(json!({ "k": "favs", "rev": self.linked.rev, "list": self.store.favorites }));
    }
    fn agree_on_likes(&mut self) {
        if self.linked.pending.is_some() || !self.store.prefs.share_favorites { return; }
        let Some((rev, theirs)) = self.linked.theirs.clone() else { return };
        let all = merge(&self.store.favorites, &theirs, &self.linked.book.base);
        if all != self.store.favorites { self.store.set_favorites(all.clone()); }
        self.linked.likes = all.clone();
        let keys = |l: &[Link]| l.iter().map(|x| key(&x.url)).collect::<Vec<_>>();
        if keys(&all) == keys(&theirs) { self.linked.book.base = keys(&all); self.link_keep(); }
        else { self.link_say(json!({ "k": "favs_set", "rev": rev, "list": all })); self.linked.pending = Some((rev, all)); }
    }

    /// Something for the other one, kept until it says that it has it.
    fn link_give(&mut self, mut v: Value, word: &str) {
        v["id"] = json!(link::hex(&link::random::<8>()));
        self.link_say(v.clone());
        self.linked.book.out.push(v);
        let n = self.linked.book.out.len();
        if n > 50 { self.linked.book.out.remove(0); }
        self.link_keep();
        let text = if self.linked.up { word.to_owned() } else { tr("Zostanie wysłane, gdy telefon będzie w zasięgu", "It will be sent when the phone is around").to_owned() };
        self.popups.toast(icon::PAPER_PLANE_TILT, &text);
    }
    pub(crate) fn send_page(&mut self) {
        if !self.has_peer() { self.panels.open(Which::Phone); return; }
        let Some(t) = self.current().filter(|t| web(&t.url)) else { return };
        let v = json!({ "k": "open", "url": urls::clean(&t.url), "title": t.name() });
        self.link_give(v, tr("Wysłano na telefon", "Sent to the phone"));
    }
    pub(crate) fn send_text(&mut self, text: &str) {
        if text.trim().is_empty() { self.popups.toast(icon::CLIPBOARD_TEXT, tr("W schowku nie ma tekstu", "There is no text in the clipboard")); return; }
        if !self.has_peer() { return; }
        if text.len() > 1_000_000 { self.popups.toast(icon::WARNING_CIRCLE, tr("Ten tekst jest za długi", "This text is too long")); return; }
        self.link_give(json!({ "k": "text", "text": text }), tr("Schowek wysłany na telefon", "Clipboard sent to the phone"));
    }
    fn unlink(&mut self, tell: bool) {
        if tell { self.link_say(json!({ "k": "forget" })); }
        let id = std::mem::take(&mut self.linked.book.id);
        self.linked.book = Book { id, ..Default::default() };
        self.linked.up = false;
        (self.linked.theirs, self.linked.pending, self.linked.told) = (None, None, None);
        self.link_order(Order::Peer(None));
        self.link_keep();
    }

    // ---------------------------------------------------------------- what is heard

    pub fn link_news(&mut self, n: News) {
        self.moving = true;
        match n {
            News::Found(f) => self.linked.found = f,
            News::Code { name, code } => { self.linked.failed = false; self.linked.code = Some((name, code, false)); }
            News::NotPaired => { self.linked.code = None; self.linked.asked = None; self.linked.failed = true; }
            News::Paired(p) => {
                self.popups.toast(icon::CHECK_CIRCLE, &format!("{} {}", tr("Połączono:", "Connected:"), p.name));
                let id = std::mem::take(&mut self.linked.book.id);
                self.linked.book = Book { id, peer: Some(p), ..Default::default() };
                (self.linked.code, self.linked.asked, self.linked.looking) = (None, None, false);
                self.link_keep();
            }
            News::Up { addr } => {
                let l = &mut self.linked;
                (l.up, l.told, l.theirs, l.pending) = (true, None, None, None);
                (l.tabs_due, l.visits_due) = (Some(0.0), None);
                l.book.seen = now();
                l.likes.clear();
                if let Some(p) = &mut l.book.peer { p.addr = Some(addr); }
                let (have, out) = (l.book.have, l.book.out.clone());
                self.link_say(json!({ "k": "me", "have": have }));
                for v in out { self.link_say(v); }
                if self.form == Form::Phone && self.store.prefs.share_favorites { self.linked.likes = self.store.favorites.clone(); self.liked_here(); }
                self.link_keep();
            }
            News::Down => { self.linked.up = false; self.linked.book.seen = now(); self.link_keep(); }
            News::Msg(v) => self.link_heard(&v),
        }
    }

    fn link_heard(&mut self, v: &Value) {
        let text = |k: &str| v[k].as_str().unwrap_or_default();
        let links = |k: &str| -> Vec<Link> { v[k].as_array().into_iter().flatten().take(500).filter_map(|x| Some(Link { url: x["url"].as_str().filter(|u| web(u))?.into(), title: x["title"].as_str().unwrap_or_default().chars().take(300).collect() })).collect() };
        match text("k") {
            "me" => { self.linked.told = Some(v["have"].as_u64().unwrap_or(0)); self.send_visits(); }
            "tabs" => {
                self.linked.book.tabs = serde_json::from_value::<Vec<Far>>(v["tabs"].clone()).unwrap_or_default().into_iter().filter(|t| web(&t.url)).take(300).collect();
                self.linked.book.tabs.sort_by_key(|t| std::cmp::Reverse(t.at));
                self.link_keep();
            }
            "visits" => {
                let all: Vec<Visit> = v["list"].as_array().into_iter().flatten().filter_map(|x| serde_json::from_value(x.clone()).ok()).filter(|x: &Visit| web(&x.url)).collect();
                // nobody comes from tomorrow
                if let Some(at) = all.iter().map(|x| x.at).filter(|t| *t < now() + 86400).max() { self.linked.book.have = self.linked.book.have.max(at); }
                if self.store.prefs.share_history { self.store.take_visits(all); }
                self.link_keep();
            }
            "favs" if self.form == Form::Desktop => {
                self.linked.theirs = Some((v["rev"].as_u64().unwrap_or(0), links("list")));
                self.linked.pending = None;
                self.agree_on_likes();
            }
            "favs_ok" => if let Some((rev, all)) = self.linked.pending.take_if(|p| Some(p.0) == v["rev"].as_u64()) {
                self.linked.book.base = all.iter().map(|x| key(&x.url)).collect();
                self.linked.theirs = Some((rev, all));
                self.link_keep();
                self.agree_on_likes();
            },
            // (a list from before the last change here would undo it)
            "favs_set" if self.form == Form::Phone && v["rev"].as_u64() == Some(self.linked.rev) && self.store.prefs.share_favorites => {
                let all = links("list");
                self.linked.likes = all.clone();
                self.store.set_favorites(all);
                self.link_say(json!({ "k": "favs_ok", "rev": self.linked.rev }));
            }
            "ack" => { let id = &v["id"]; self.linked.book.out.retain(|o| &o["id"] != id); self.link_keep(); }
            k @ ("open" | "text") => {
                let id = text("id").to_owned();
                self.link_say(json!({ "k": "ack", "id": id }));
                if id.is_empty() || self.linked.book.took.contains(&id) { return; }
                self.linked.book.took.push(id);
                if self.linked.book.took.len() > 60 { self.linked.book.took.remove(0); }
                self.link_keep();
                let from = self.linked.book.peer.as_ref().map(|p| p.name.clone()).unwrap_or_default();
                if k == "open" {
                    if !web(text("url")) { return; }
                    self.open(text("url"), false, false);
                    self.popups.toast(icon::DEVICE_MOBILE, &format!("{} {from}", tr("Karta z:", "A tab from")));
                } else {
                    self.cmds.push(Cmd::CopyText(text("text").to_owned()));
                    self.popups.toast(icon::CLIPBOARD_TEXT, &format!("{} {from}", tr("W schowku jest tekst z:", "The clipboard has text from")));
                }
            }
            "forget" => { self.unlink(false); self.popups.toast(icon::DEVICE_MOBILE_SLASH, tr("Telefon rozłączył się z tym komputerem", "The phone parted with this computer")); }
            _ => {}
        }
    }

    // ---------------------------------------------------------------- where it is seen

    /// Whether the phone is around, in words.
    fn link_state(&self) -> String {
        if self.linked.up { return tr("Połączony", "Connected").into(); }
        if self.linked.book.seen == 0 { return tr("Czekam na telefon", "Waiting for the phone").into(); }
        format!("{} {}", tr("Ostatnio", "Last seen"), ago(self.linked.book.seen))
    }

    pub(crate) fn phone_list(&mut self, l: &mut List) -> Option<String> {
        if !self.has_peer() { self.meeting(l); return None; }
        let p = self.p;
        let name = self.linked.book.peer.as_ref().map(|p| p.name.clone()).unwrap_or_default();
        if let Some(r) = l.row(64.0) {
            let c = pos2(r.left() + 34.0, r.center().y);
            l.p.circle_filled(c, 22.0, a(p.accent, 0.14 * l.alpha));
            draw::glyph(&l.p, c, icon::DEVICE_MOBILE, 23.0, a(p.ink, l.alpha));
            draw::label(&l.p, pos2(r.left() + 68.0, c.y - 10.0), Align2::LEFT_CENTER, &name, draw::semi(16.0), a(p.content, l.alpha), r.width() - 90.0);
            l.p.circle_filled(pos2(r.left() + 72.0, c.y + 11.0), 4.0, a(if self.linked.up { p.good } else { p.secondary }, l.alpha));
            draw::label(&l.p, pos2(r.left() + 83.0, c.y + 11.0), Align2::LEFT_CENTER, &self.link_state(), draw::text(13.0), a(p.secondary, l.alpha), r.width() - 110.0);
        }
        if let Some(r) = l.row(50.0) {
            let page = self.current().is_some_and(|t| web(&t.url));
            let mut x = r.left() + 10.0;
            for (i, (on, g, name)) in [(page, icon::PAPER_PLANE_TILT, tr("Wyślij tę stronę", "Send this page")), (true, icon::CLIPBOARD_TEXT, tr("Wyślij schowek", "Send the clipboard"))].into_iter().enumerate() {
                let t = draw::line(&l.p, name, draw::semi(13.5), a(p.ink, l.alpha * if on { 1.0 } else { 0.4 }), 220.0);
                let b = Rect::from_min_size(pos2(x, r.top() + 6.0), vec2(t.size().x + 54.0, 36.0));
                let q = l.click(b, ("give", i));
                l.p.rect_filled(b, draw::radius(18.0), a(p.accent, if on && q.hovered() { 0.24 } else { 0.14 } * l.alpha));
                draw::glyph(&l.p, pos2(b.left() + 22.0, b.center().y), g, 17.0, a(p.ink, l.alpha * if on { 1.0 } else { 0.4 }));
                draw::put(&l.p, t, pos2(b.left() + 38.0, b.center().y), Align2::LEFT_CENTER);
                if q.clicked() && on { if i == 0 { self.send_page(); } else { self.cmds.push(Cmd::ReadClipboard); } }
                x = b.right() + 8.0;
            }
        }
        let n = self.linked.book.out.len();
        if n > 0 && !self.linked.up { self.note(l, &format!("{n} {}", count(n, tr("rzecz czeka, aż telefon będzie w zasięgu", "thing waits until the phone is around"), tr("rzeczy czekają, aż telefon będzie w zasięgu", "things wait until the phone is around"), tr("rzeczy czeka, aż telefon będzie w zasięgu", "things wait until the phone is around")))); }
        let mut go = None;
        let tabs = self.linked.book.tabs.clone();
        self.section(l, tr("OTWARTE NA TELEFONIE", "OPEN ON THE PHONE"));
        for (i, t) in tabs.iter().enumerate() {
            let Some(r) = l.row(54.0) else { continue };
            let q = l.click(r, ("far", i));
            if q.hovered() { l.p.rect_filled(r.shrink2(vec2(0.0, 1.0)), draw::radius(16.0), a(p.hover, l.alpha)); }
            let host = urls::host(&t.url);
            let tex = self.icon(&l.ui.ctx().clone(), &host);
            draw::favicon(&l.p, Rect::from_center_size(pos2(r.left() + 28.0, r.center().y), Vec2::splat(26.0)), tex.as_ref(), &host, l.alpha);
            draw::label(&l.p, pos2(r.left() + 54.0, r.center().y - 9.0), Align2::LEFT_CENTER, if t.title.is_empty() { &host } else { &t.title }, draw::semi(14.5), a(p.content, l.alpha), r.width() - 180.0);
            draw::label(&l.p, pos2(r.left() + 54.0, r.center().y + 10.0), Align2::LEFT_CENTER, &host, draw::text(12.5), a(p.secondary, l.alpha), r.width() - 180.0);
            if t.at > 0 { draw::label(&l.p, pos2(r.right() - 16.0, r.center().y), Align2::RIGHT_CENTER, &ago(t.at), draw::text(12.5), a(p.secondary, l.alpha), 120.0); }
            if q.clicked() { go = Some(t.url.clone()); }
        }
        if tabs.is_empty() { self.note(l, tr("Nic tu jeszcze nie ma. Karty pojawią się, gdy otworzysz Frosta na telefonie.", "Nothing yet. Tabs will show up once you open Frost on the phone.")); }
        self.note(l, tr("Urządzenia widzą się w tej samej sieci Wi-Fi, gdy Frost na telefonie jest na ekranie. Reszta poczeka.", "The two see each other in one Wi-Fi network while Frost is on the phone's screen. Everything else waits."));
        go
    }

    /// Two devices that don't know each other yet.
    fn meeting(&mut self, l: &mut List) {
        let p = self.p;
        let mid = l.view.center().x;
        let al = l.alpha;
        if let Some(r) = l.row(116.0) {
            let c = pos2(mid, r.top() + 58.0);
            l.p.circle_filled(c, 38.0, a(p.accent, 0.13 * al));
            draw::glyph(&l.p, c, icon::DEVICE_MOBILE, 38.0, a(p.ink, al));
        }
        let line = |l: &mut List, h: f32, s: &str, font, color| { if let Some(r) = l.row(h) { draw::label(&l.p, r.center(), Align2::CENTER_CENTER, s, font, a(color, al), l.view.width() - 20.0); } };
        if let Some((name, code, said)) = self.linked.code.clone() {
            line(l, 34.0, &name, draw::bold(20.0), p.content);
            line(l, 30.0, tr("Czy telefon pokazuje te same cyfry?", "Does the phone show the same digits?"), draw::text(15.0), p.secondary);
            line(l, 84.0, &format!("{} {}", &code[..3], &code[3..]), draw::bold(46.0), p.content);
            if said { line(l, 52.0, tr("Potwierdź jeszcze na telefonie", "Now confirm it on the phone"), draw::semi(15.0), p.ink); return; }
            let Some(r) = l.row(56.0) else { return };
            for (i, (name, x)) in [(tr("Nie", "No"), mid - 82.0), (tr("Tak, te same", "Yes, the same"), mid + 82.0)].into_iter().enumerate() {
                let b = Rect::from_center_size(pos2(x, r.center().y), vec2(152.0, 42.0));
                let q = l.click(b, ("same", i));
                if i == 1 { draw::gradient(&l.p, if q.hovered() { b.expand(1.0) } else { b }, 21.0, a(p.accent2, al), a(p.accent, al)); } else { l.p.rect_filled(b, draw::radius(21.0), a(p.chip, if q.hovered() { 1.0 } else { 0.8 } * al)); }
                draw::label(&l.p, b.center(), Align2::CENTER_CENTER, name, draw::semi(15.0), a(if i == 1 { Color32::WHITE } else { p.content }, al), 140.0);
                if q.clicked() {
                    self.link_order(Order::Answer(i == 1));
                    if i == 1 { if let Some(c) = &mut self.linked.code { c.2 = true; } } else { self.linked.code = None; self.linked.asked = None; }
                }
            }
            return;
        }
        line(l, 36.0, tr("Połącz Frosta z telefonem", "Connect Frost with your phone"), draw::bold(21.0), p.content);
        line(l, 26.0, tr("Karty, historia, ulubione i schowek po obu stronach. Bez konta, prosto przez Wi-Fi.", "Tabs, history, favourites and the clipboard on both. No account, straight over Wi-Fi."), draw::text(14.0), p.secondary);
        l.y += 12.0;
        for (i, s) in [tr("Połącz oba urządzenia z tą samą siecią Wi-Fi", "Put both devices on the same Wi-Fi"), tr("Na telefonie otwórz we Froście: Ustawienia, Komputer, Połącz", "On the phone, in Frost, open: Settings, Computer, Connect"), tr("Wybierz telefon, gdy pojawi się poniżej", "Pick the phone when it shows up below")].into_iter().enumerate() {
            let Some(r) = l.row(38.0) else { continue };
            let left = mid - 230.0f32.min(l.view.width() / 2.0 - 10.0);
            let c = pos2(left + 13.0, r.center().y);
            l.p.circle_filled(c, 13.0, a(p.chip, al));
            draw::label(&l.p, c, Align2::CENTER_CENTER, &(i + 1).to_string(), draw::bold(13.0), a(p.ink, al), 20.0);
            draw::label(&l.p, pos2(left + 38.0, r.center().y), Align2::LEFT_CENTER, s, draw::text(14.5), a(p.content, al), l.view.right() - left - 50.0);
        }
        l.y += 14.0;
        let found = self.linked.found.clone();
        for f in &found {
            let Some(r) = l.row(62.0) else { continue };
            let b = Rect::from_center_size(r.center(), vec2(r.width().min(460.0), 54.0));
            let q = l.click(b, ("found", &f.id));
            l.p.rect_filled(b, draw::radius(18.0), a(p.accent, if q.hovered() { 0.24 } else { 0.14 } * al));
            draw::glyph(&l.p, pos2(b.left() + 30.0, b.center().y), icon::DEVICE_MOBILE, 22.0, a(p.ink, al));
            draw::label(&l.p, pos2(b.left() + 54.0, b.center().y), Align2::LEFT_CENTER, &f.name, draw::semi(15.5), a(p.content, al), b.width() - 160.0);
            let busy = self.linked.asked.as_ref() == Some(&f.id);
            draw::label(&l.p, pos2(b.right() - 20.0, b.center().y), Align2::RIGHT_CENTER, if busy { tr("Łączę…", "Connecting…") } else { tr("Połącz", "Connect") }, draw::semi(14.0), a(p.ink, al), 100.0);
            if q.clicked() && !busy { self.linked.asked = Some(f.id.clone()); self.linked.failed = false; self.link_order(Order::Pair(f.clone())); }
        }
        if self.linked.failed { line(l, 34.0, tr("Nie połączono. Spróbuj jeszcze raz.", "Not connected. Try again."), draw::semi(14.0), p.danger); }
        else if found.is_empty() { line(l, 40.0, tr("Szukam telefonu w tej sieci…", "Looking for a phone in this network…"), draw::semi(14.0), p.secondary); }
    }

    /// The page of the settings.
    pub(crate) fn phone_page(&mut self, l: &mut List, pr: &mut crate::store::Prefs) {
        let name = self.linked.book.peer.as_ref().map(|p| p.name.clone());
        let (title, sub) = match &name { Some(n) => (n.as_str(), self.link_state()), None => (tr("Telefon", "Phone"), tr("Jeszcze nie połączony", "Not connected yet").to_owned()) };
        if self.button_row(l, title, &sub, if name.is_some() { tr("Pokaż", "Show") } else { tr("Połącz", "Connect") }) { self.panels.swap(Which::Phone); return; }
        self.section(l, tr("CO JEST WSPÓLNE", "WHAT IS SHARED"));
        self.flip(l, tr("Otwarte karty", "Open tabs"), tr("Prywatne nigdy", "Never private ones"), &mut pr.share_tabs);
        self.flip(l, tr("Historia", "History"), tr("Strony odwiedzone tu i tam trafiają do obu historii", "Pages visited here and there go into both histories"), &mut pr.share_history);
        self.flip(l, tr("Ulubione", "Favourites"), tr("Dodane lub usunięte na jednym zmienią się też na drugim", "What is added or removed on one changes on the other"), &mut pr.share_favorites);
        self.section(l, tr("NA KOMPUTERZE", "ON THE COMPUTER"));
        self.flip(l, tr("Telefon na pasku", "Phone on the bar"), "", &mut pr.show_phone);
        self.flip(l, tr("Karty z telefonu na ekranie startowym", "Tabs of the phone on the start screen"), "", &mut pr.start_phone);
        self.note(l, tr("Wszystko idzie prosto między urządzeniami w Twojej sieci i jest zaszyfrowane kluczem, który znają tylko one.", "Everything goes straight between the devices in your network, sealed with a key only they know."));
        if name.is_some() && self.twice(l, "unlink", tr("Rozłącz telefon", "Disconnect the phone")) { self.unlink(true); }
    }

    /// The pages looked at last on the phone, for the start screen.
    pub(crate) fn far_pages(&self, most: usize) -> Vec<Far> {
        if !self.has_peer() || !self.store.prefs.start_phone { return vec![]; }
        self.linked.book.tabs.iter().filter(|t| t.at > 0).take(most).cloned().collect()
    }
}

pub(crate) fn ago(at: u64) -> String {
    let m = now().saturating_sub(at) / 60;
    match m {
        0 => tr("przed chwilą", "just now").into(),
        1..60 => format!("{m} {}", tr("min temu", "min ago")),
        60..1440 => format!("{} {}", m / 60, tr("godz. temu", "h ago")),
        _ => { let d = (m / 1440) as usize; format!("{d} {}", count(d, tr("dzień temu", "day ago"), tr("dni temu", "days ago"), tr("dni temu", "days ago"))) }
    }
}

impl crate::store::Store {
    /// Visits made somewhere else.
    pub fn take_visits(&mut self, all: Vec<Visit>) {
        if !self.prefs.keep_history || all.is_empty() { return; }
        let mut at: HashMap<String, usize> = self.history.iter().enumerate().map(|(i, v)| (v.url.clone(), i)).collect();
        let latest = now() + 60;
        for mut v in all {
            v.at = v.at.min(latest);
            v.title = v.title.chars().take(300).collect();
            match at.get(&v.url) {
                Some(&i) => { let h = &mut self.history[i]; if v.at > h.at { h.at = v.at; h.times += 1; if !v.title.is_empty() { h.title = v.title; } } }
                None => { v.times = v.times.clamp(1, 1000); at.insert(v.url.clone(), self.history.len()); self.history.push(v); }
            }
        }
        self.history.sort_by_key(|v| v.at);
        self.history_changed();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{app::Config, store::Store};
    fn l(u: &str) -> Link { Link { url: format!("https://{u}"), title: u.into() } }
    fn names(v: &[Link]) -> Vec<&str> { v.iter().map(|x| x.title.as_str()).collect() }

    #[test]
    fn favourites_of_both() {
        let base = vec!["a.pl".to_owned(), "b.pl".into()];
        // here b went and c came; over there a went and d came
        assert_eq!(names(&merge(&[l("a.pl"), l("c.pl")], &[l("b.pl"), l("d.pl")], &base)), ["c.pl", "d.pl"]);
        assert_eq!(names(&merge(&[l("a.pl")], &[l("www.a.pl/"), l("e.pl")], &[])), ["a.pl", "e.pl"]);
    }
    #[test]
    fn visits_of_both() {
        let d = std::env::temp_dir().join(format!("frost-visits-{}", std::process::id()));
        let mut s = Store::open(&d);
        s.visit("https://a.pl/", "A");
        let v = |u: &str, at| Visit { url: u.into(), title: "x".into(), at, times: 2 };
        s.take_visits(vec![v("https://b.pl/", 100), v("https://a.pl/", 50), v("https://b.pl/", 100)]);
        assert_eq!(s.history.iter().map(|v| (v.url.as_str(), v.times)).collect::<Vec<_>>(), [("https://b.pl/", 2), ("https://a.pl/", 1)]);
        let _ = std::fs::remove_dir_all(d);
    }

    struct Side { f: Frost, ctx: egui::Context, t: f64, cmds: Vec<Cmd> }
    impl Side {
        fn new(form: Form) -> Side {
            let dir = std::env::temp_dir().join(format!("frost-linked-{form:?}-{}", std::process::id()));
            let _ = std::fs::remove_dir_all(&dir);
            let ctx = egui::Context::default();
            let f = Frost::new(&ctx, Config { dir, form, version: "0".into(), system_polish: true, fonts: vec![] });
            Side { f, ctx, t: 0.0, cmds: vec![] }
        }
        fn step(&mut self) {
            self.t += 0.05;
            let input = egui::RawInput { screen_rect: Some(Rect::from_min_size(pos2(0.0, 0.0), vec2(1280.0, 800.0))), time: Some(self.t), ..Default::default() };
            let mut out = self.ctx.run_ui(input, |ui| { let f = self.f.frame(ui); self.cmds.extend(f.cmds); });
            out.textures_delta.clear();
        }
    }
    fn until(a: &mut Side, b: &mut Side, what: &str, ok: impl Fn(&Side, &Side) -> bool) {
        for _ in 0..1200 { a.step(); b.step(); if ok(a, b) { return; } std::thread::sleep(std::time::Duration::from_millis(5)); }
        panic!("never: {what}");
    }

    /// Two whole Frosts, over the real network of this machine.
    #[test]
    fn a_computer_and_a_phone() {
        let (mut pc, mut ph) = (Side::new(Form::Desktop), Side::new(Form::Phone));
        pc.f.store.toggle_favorite("https://pc.pl/", "pc"); ph.f.store.toggle_favorite("https://tel.pl/", "tel");
        ph.f.store.take_visits(vec![Visit { url: "https://dawno.pl/".into(), title: "Dawno".into(), at: 1000, times: 3 }]);
        ph.f.open("https://tel.pl/karta", false, false); ph.f.open("https://sekret.pl/", true, true);
        pc.f.link_start("PC".into(), std::sync::Arc::new(|| {})); ph.f.link_start("Telefon".into(), std::sync::Arc::new(|| {}));
        pc.f.panels.open(Which::Phone); ph.f.panels.open(Which::Phone);
        until(&mut pc, &mut ph, "found", |a, _| !a.f.linked.found.is_empty());
        let f = pc.f.linked.found[0].clone();
        pc.f.link_order(Order::Pair(f));
        until(&mut pc, &mut ph, "digits", |a, b| a.f.linked.code.is_some() && b.f.linked.code.is_some());
        assert_eq!(pc.f.linked.code.as_ref().unwrap().1, ph.f.linked.code.as_ref().unwrap().1);
        pc.f.link_order(Order::Answer(true)); ph.f.link_order(Order::Answer(true));
        until(&mut pc, &mut ph, "up", |a, b| a.f.linked.up && b.f.linked.up);
        until(&mut pc, &mut ph, "tabs", |a, _| a.f.linked.book.tabs.len() == 1);
        assert_eq!(pc.f.linked.book.tabs[0].url, "https://tel.pl/karta");
        until(&mut pc, &mut ph, "favourites", |a, b| a.f.store.favorites.len() == 2 && b.f.store.favorites.len() == 2);
        until(&mut pc, &mut ph, "history", |a, _| a.f.store.history.iter().any(|v| v.url == "https://dawno.pl/" && v.at == 1000));
        until(&mut pc, &mut ph, "agreed", |a, _| a.f.linked.book.base.len() == 2);
        // gone on one, gone on both
        ph.f.store.toggle_favorite("https://pc.pl/", "");
        until(&mut pc, &mut ph, "unliked", |a, b| names(&a.f.store.favorites) == ["tel"] && b.f.store.favorites.len() == 1);
        pc.f.open("https://wyslij.pl/", false, false);
        pc.f.send_page();
        until(&mut pc, &mut ph, "page", |a, b| b.f.current().is_some_and(|t| t.url == "https://wyslij.pl/") && a.f.linked.book.out.is_empty());
        ph.f.send_text("zażółć");
        until(&mut pc, &mut ph, "text", |a, _| a.cmds.iter().any(|c| matches!(c, Cmd::CopyText(t) if t == "zażółć")));
        // what is sent to a phone that is away waits for it
        ph.f.link_stop();
        until(&mut pc, &mut ph, "down", |a, _| !a.f.linked.up);
        pc.f.send_text("później");
        assert_eq!(pc.f.linked.book.out.len(), 1);
        ph.f.link_start("Telefon".into(), std::sync::Arc::new(|| {}));
        until(&mut pc, &mut ph, "later", |a, b| b.cmds.iter().any(|c| matches!(c, Cmd::CopyText(t) if t == "później")) && a.f.linked.book.out.is_empty());
        ph.f.unlink(true);
        until(&mut pc, &mut ph, "parted", |a, b| !a.f.has_peer() && !b.f.has_peer());
        for s in [&pc, &ph] { let _ = std::fs::remove_dir_all(s.f.store.dir()); }
    }
}
