//! Where Frost keeps passwords and addresses: one file, sealed by the system for the person who is signed in.
use crate::{Login, Person, is_mail, origin};
use serde::{Deserialize, Serialize};
use std::{fs, path::PathBuf, time::{SystemTime, UNIX_EPOCH}};

/// Seals and opens again; nothing when the system refuses.
#[derive(Clone, Copy)]
pub struct Lock { pub seal: fn(&[u8]) -> Option<Vec<u8>>, pub open: fn(&[u8]) -> Option<Vec<u8>> }

#[derive(Default, Serialize, Deserialize)]
#[serde(default)]
struct Kept { logins: Vec<Login>, mails: Vec<String>, people: Vec<Person>, never: Vec<String>, next: u64 }

pub struct Vault { kept: Kept, path: PathBuf, lock: Lock, /// The file is there but doesn't open; it stays as it is.
    pub shut: bool }

/// What a field on a page is for.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Field { Name, Password, Mail, Person }

/// Something that can be put into a page. Never the password itself.
#[derive(Clone, Debug, PartialEq)]
pub enum Offer { Login { id: u64, name: String, host: String }, Mail(String), Person { id: u64, name: String, about: String } }

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Known { Same, New, Changed(u64), Never }

/// What was new and what has changed.
#[derive(Clone, Copy, Default, PartialEq, Eq, Debug)]
pub struct Added { pub new: usize, pub changed: usize, pub same: usize }

fn now() -> u64 { SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs()) }
fn host(origin: &str) -> &str { let h = origin.split_once("://").map_or(origin, |o| o.1); match h.rsplit_once(':') { Some((a, p)) if p.chars().all(|c| c.is_ascii_digit()) && !p.is_empty() => a, _ => h } }
fn shown(origin: &str) -> String { let h = host(origin); h.strip_prefix("www.").unwrap_or(h).into() }

/// 2: made on this very site. 1: the same owner. 0: somebody else's.
fn near(kept: &str, page: &str) -> u8 {
    if kept == page { return 2; }
    // from here on only pages nobody can have changed on the way
    if !page.starts_with("https://") { return 0; }
    if kept.strip_prefix("http://").is_some_and(|k| k == &page[8..]) { return 2; }
    let (a, b) = (host(kept), host(page));
    // a port is somebody else's program on the same computer
    let bare = |o: &str, h: &str| o.ends_with(h);
    if !bare(kept, a) || !bare(page, b) { return 0; }
    if a.strip_prefix("www.").unwrap_or(a) == b.strip_prefix("www.").unwrap_or(b) { return 2; }
    let own = |h: &str| h.parse::<std::net::IpAddr>().is_err().then(|| psl::domain(h.as_bytes()).filter(|d| d.suffix().is_known()).map(|d| d.as_bytes().to_vec())).flatten();
    match (own(a), own(b)) { (Some(a), Some(b)) if a == b => 1, _ => 0 }
}

impl Vault {
    pub fn load(path: PathBuf, lock: Lock) -> Vault {
        let (mut kept, mut shut) = (Kept::default(), false);
        if let Ok(b) = fs::read(&path) { match (lock.open)(&b).and_then(|b| serde_json::from_slice(&b).ok()) { Some(k) => kept = k, None => shut = true } }
        Vault { kept, path, lock, shut }
    }
    fn save(&mut self) -> bool {
        let done = (|| {
            // sealed on another computer or for somebody else: it isn't ours to throw away
            if self.shut { fs::rename(&self.path, self.path.with_extension("old")).ok()?; self.shut = false; }
            let b = (self.lock.seal)(&serde_json::to_vec(&self.kept).ok()?)?;
            let fresh = self.path.with_extension("new");
            fs::write(&fresh, b).ok()?;
            fs::rename(&fresh, &self.path).ok()
        })();
        done.is_some()
    }
    fn id(&mut self) -> u64 { self.kept.next += 1; self.kept.next }

    pub fn logins(&self) -> &[Login] { &self.kept.logins }
    pub fn mails(&self) -> &[String] { &self.kept.mails }
    pub fn people(&self) -> &[Person] { &self.kept.people }
    pub fn login(&self, id: u64) -> Option<&Login> { self.kept.logins.iter().find(|l| l.id == id) }
    pub fn person(&self, id: u64) -> Option<&Person> { self.kept.people.iter().find(|p| p.id == id) }

    /// Everything at once, written down once. `None` when it couldn't be written.
    pub fn add(&mut self, logins: Vec<Login>, mails: Vec<String>, people: Vec<Person>) -> Option<(Added, usize)> {
        let mut a = Added::default();
        for mut l in logins {
            match self.kept.logins.iter_mut().find(|k| k.origin == l.origin && k.name == l.name) {
                Some(k) if k.password == l.password => { k.used = k.used.max(l.used); a.same += 1; }
                Some(k) if l.changed >= k.changed => { k.password = l.password; k.changed = l.changed; k.used = k.used.max(l.used); a.changed += 1; }
                // the one here is newer
                Some(_) => a.same += 1,
                None => { l.id = self.id(); self.kept.logins.push(l); a.new += 1; }
            }
        }
        let mut fresh = 0;
        for m in mails { if is_mail(&m) && !self.kept.mails.iter().any(|k| k.eq_ignore_ascii_case(&m)) { self.kept.mails.push(m); fresh += 1; } }
        for mut p in people { if !self.kept.people.iter().any(|k| k.fields == p.fields) { p.id = self.id(); self.kept.people.push(p); fresh += 1; } }
        self.save().then_some((a, fresh))
    }
    pub fn remove(&mut self, id: u64) -> bool { self.kept.logins.retain(|l| l.id != id); self.kept.people.retain(|p| p.id != id); self.save() }
    pub fn remove_mail(&mut self, mail: &str) -> bool { self.kept.mails.retain(|m| m != mail); self.save() }
    pub fn clear(&mut self) -> bool { let never = std::mem::take(&mut self.kept.never); let next = self.kept.next; self.kept = Kept { never, next, ..Kept::default() }; self.save() }

    /// What suits a field on the page at `url`, the best first.
    pub fn offers(&self, url: &str, field: Field, typed: &str) -> Vec<Offer> {
        let Some(page) = origin(url) else { return vec![] };
        let typed = typed.trim().to_lowercase();
        let starts = |s: &str| typed.is_empty() || s.to_lowercase().starts_with(&typed);
        let mut all = vec![];
        if field != Field::Person {
            let mut l: Vec<(u8, &Login)> = self.kept.logins.iter().map(|l| (near(&l.origin, &page), l)).filter(|l| l.0 > 0).collect();
            l.sort_by_key(|(n, l)| std::cmp::Reverse((*n, l.used.max(l.changed))));
            let mut seen = std::collections::HashSet::new();
            // the same name and password on two addresses of one site is one login
            l.retain(|(_, l)| seen.insert((&l.name, &l.password)));
            all.extend(l.into_iter().filter(|(_, l)| field == Field::Password || starts(&l.name)).map(|(_, l)| Offer::Login { id: l.id, name: l.name.clone(), host: shown(&l.origin) }));
        }
        let knows = !all.is_empty();
        if field == Field::Mail && !knows || field == Field::Name && !knows && typed.contains('@') {
            all.extend(self.kept.mails.iter().filter(|m| starts(m) && m.to_lowercase() != typed).take(5).map(|m| Offer::Mail(m.clone())));
        }
        if field == Field::Person {
            all.extend(self.kept.people.iter().map(|p| {
                let f = |k: &str| p.fields.get(k).map(|v| v.replace('\n', ", ")).filter(|v| !v.is_empty());
                let name = f("name").or_else(|| f("organization")).or_else(|| f("email")).or_else(|| f("street-address")).unwrap_or_default();
                Offer::Person { id: p.id, about: ["street-address", "address-level2", "email"].iter().filter_map(|k| f(k)).filter(|v| *v != name).take(2).collect::<Vec<_>>().join(", "), name }
            }).filter(|o| matches!(o, Offer::Person { name, .. } if starts(name))));
        }
        all.truncate(8);
        all
    }
    /// The login behind an offer, only for a page that may have it.
    pub fn hand(&mut self, id: u64, url: &str) -> Option<(String, String)> {
        let page = origin(url)?;
        let l = self.kept.logins.iter_mut().find(|l| l.id == id && near(&l.origin, &page) > 0)?;
        l.used = now();
        let r = (l.name.clone(), l.password.clone());
        self.save();
        Some(r)
    }
    /// Whether what was just typed is worth asking about.
    pub fn know(&self, url: &str, name: &str, password: &str) -> Known {
        let Some(page) = origin(url) else { return Known::Never };
        if password.is_empty() || self.kept.never.contains(&page) { return Known::Never; }
        let mut l: Vec<(u8, &Login)> = self.kept.logins.iter().map(|l| (near(&l.origin, &page), l)).filter(|(n, l)| *n > 0 && (l.name == name || name.is_empty())).collect();
        l.sort_by_key(|x| std::cmp::Reverse(x.0));
        if l.iter().any(|(_, l)| l.password == password) { return Known::Same; }
        // a password alone could belong to any of several names
        match l.as_slice() { [] => Known::New, [(_, one)] => Known::Changed(one.id), [(_, one), ..] if !name.is_empty() => Known::Changed(one.id), _ => Known::New }
    }
    pub fn keep(&mut self, url: &str, name: &str, password: &str) -> bool {
        let Some(page) = origin(url) else { return false };
        match self.know(url, name, password) {
            Known::Same => return true,
            Known::Changed(id) => { let l = self.kept.logins.iter_mut().find(|l| l.id == id).expect("just found"); l.password = password.into(); l.changed = now(); l.used = l.changed; }
            _ => { let id = self.id(); self.kept.logins.push(Login { id, origin: page, name: name.into(), password: password.into(), used: now(), changed: now() }); if is_mail(name) && !self.kept.mails.iter().any(|m| m.eq_ignore_ascii_case(name)) { self.kept.mails.push(name.into()); } }
        }
        self.save()
    }
    pub fn never(&mut self, url: &str) -> bool { let Some(o) = origin(url) else { return false }; if !self.kept.never.contains(&o) { self.kept.never.push(o); } self.save() }
    pub fn ask_again(&mut self) -> bool { self.kept.never.clear(); self.save() }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn turn(b: &[u8]) -> Option<Vec<u8>> { Some(b.iter().map(|x| x ^ 0x5a).collect()) }
    fn no(_: &[u8]) -> Option<Vec<u8>> { None }
    const LOCK: Lock = Lock { seal: turn, open: turn };
    fn place(n: &str) -> PathBuf { let d = std::env::temp_dir().join(format!("frost-vault-{}-{n}", std::process::id())); let _ = fs::remove_dir_all(&d); fs::create_dir_all(&d).unwrap(); d.join("keys") }
    fn l(o: &str, n: &str, p: &str, changed: u64) -> Login { Login { origin: o.into(), name: n.into(), password: p.into(), changed, used: changed, id: 0 } }

    #[test]
    fn only_its_own_pages() {
        for (kept, page, n) in [
            ("https://a.com", "https://a.com", 2), ("https://www.a.com", "https://a.com", 2), ("http://a.com", "https://a.com", 2), ("https://a.com", "https://login.a.com", 1), ("https://x.a.co.uk", "https://y.a.co.uk", 1),
            ("https://a.com", "http://a.com", 0), ("http://a.com", "http://a.com", 2), ("https://a.com", "http://login.a.com", 0), ("https://a.com", "https://a.com.evil.net", 0), ("https://a.com", "https://nota.com", 0),
            ("https://one.github.io", "https://two.github.io", 0), ("https://a.co.uk", "https://b.co.uk", 0), ("https://a.com:8443", "https://a.com", 0), ("https://a.com", "https://a.com:8443", 0), ("http://10.0.0.1", "http://10.0.0.1:81", 0), ("https://10.0.0.1", "https://11.0.0.1", 0), ("http://router", "http://router", 2), ("https://a.wewnatrz", "https://b.wewnatrz", 0),
        ] { assert_eq!(near(kept, page), n, "{kept} on {page}"); }
    }
    #[test]
    fn kept_and_found_again() {
        let p = place("kept");
        let mut v = Vault::load(p.clone(), LOCK);
        let r = v.add(vec![l("https://a.com", "ja", "stare", 5), l("https://a.com", "ja", "nowe", 9), l("https://b.com", "x@y.pl", "h", 1)], vec!["x@y.pl".into(), "X@Y.pl".into(), "nic".into()], vec![Person { id: 0, fields: [("name".to_string(), "Jan Kos".to_string()), ("street-address".into(), "Długa 1\nm. 2".into())].into() }]).unwrap();
        assert_eq!(r, (Added { new: 2, changed: 1, same: 0 }, 2));
        assert!(!String::from_utf8_lossy(&fs::read(&p).unwrap()).contains("nowe"));
        let mut v = Vault::load(p.clone(), LOCK);
        // an older one doesn't come back
        assert_eq!(v.add(vec![l("https://a.com", "ja", "stare", 5)], vec![], vec![]).unwrap().0, Added { same: 1, ..Added::default() });
        let id = match &v.offers("https://login.a.com/x", Field::Name, "J")[..] { [Offer::Login { id, name, host }] => { assert_eq!((name.as_str(), host.as_str()), ("ja", "a.com")); *id } o => panic!("{o:?}") };
        assert_eq!(v.hand(id, "https://a.com/"), Some(("ja".into(), "nowe".into())));
        assert_eq!(v.hand(id, "https://b.com/"), None);
        assert_eq!(v.offers("https://c.com", Field::Mail, "x"), vec![Offer::Mail("x@y.pl".into())]);
        assert!(v.offers("https://c.com", Field::Password, "").is_empty());
        assert_eq!(v.offers("https://c.com", Field::Person, ""), vec![Offer::Person { id: 3, name: "Jan Kos".into(), about: "Długa 1, m. 2".into() }]);
        assert_eq!(v.know("https://a.com", "ja", "nowe"), Known::Same);
        assert_eq!(v.know("https://a.com", "ja", "inne"), Known::Changed(id));
        assert_eq!(v.know("https://a.com", "ty", "inne"), Known::New);
        assert!(v.keep("https://a.com/login", "ja", "inne") && v.keep("https://n.com", "ty", "t") && v.never("https://z.com/q"));
        assert_eq!(v.know("https://z.com", "ja", "inne"), Known::Never);
        let v = Vault::load(p.clone(), LOCK);
        assert_eq!(v.logins().iter().map(|l| (l.origin.as_str(), l.password.as_str())).collect::<Vec<_>>(), [("https://a.com", "inne"), ("https://b.com", "h"), ("https://n.com", "t")]);
        let mut ids: Vec<u64> = v.logins().iter().map(|l| l.id).collect(); ids.dedup(); assert_eq!(ids.len(), 3);
        // a file that doesn't open is put aside, not written over
        let was = fs::read(&p).unwrap();
        let mut v = Vault::load(p.clone(), Lock { seal: turn, open: no });
        assert!(v.shut && v.logins().is_empty() && v.keep("https://a.com", "a", "b"));
        assert_eq!(fs::read(p.with_extension("old")).unwrap(), was);
        // when nothing can be sealed, nothing is written in the open
        let mut v = Vault::load(place("no"), Lock { seal: no, open: no });
        assert!(!v.keep("https://a.com", "a", "b") && !v.path.exists());
    }
}
