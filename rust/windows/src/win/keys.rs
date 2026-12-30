//! Passwords and addresses: the safe on the disk, moving in from Zen, and what fits a field of a page.
use super::{Line, sys};
use frost::{Event, i18n::tr, safe::{Brought, Item, Kind, Move, Source, Trouble}, store::{Link, Visit}};
use frost_keys::{Person, csv, vault::{Lock, Offer, Vault}, zen};
use std::{path::{Path, PathBuf}, sync::{Arc, Mutex, MutexGuard, PoisonError}};
use windows::{Win32::{Foundation::{HLOCAL, LocalFree}, Security::Cryptography::{CRYPT_INTEGER_BLOB, CRYPTPROTECT_UI_FORBIDDEN, CryptProtectData, CryptUnprotectData}}, core::w};

/// Windows opens it only for the person who was signed in when it was sealed.
fn seal(b: &[u8]) -> Option<Vec<u8>> { turn(b, |i, o| unsafe { CryptProtectData(i, w!("Frost"), None, None, None, CRYPTPROTECT_UI_FORBIDDEN, o) }) }
fn open(b: &[u8]) -> Option<Vec<u8>> { turn(b, |i, o| unsafe { CryptUnprotectData(i, None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, o) }) }
fn turn(b: &[u8], f: impl FnOnce(*const CRYPT_INTEGER_BLOB, *mut CRYPT_INTEGER_BLOB) -> windows::core::Result<()>) -> Option<Vec<u8>> {
    let from = CRYPT_INTEGER_BLOB { cbData: u32::try_from(b.len()).ok()?, pbData: b.as_ptr() as *mut u8 };
    let mut to = CRYPT_INTEGER_BLOB::default();
    f(&from, &mut to).ok()?;
    if to.pbData.is_null() { return None; }
    unsafe {
        let s = std::slice::from_raw_parts_mut(to.pbData, to.cbData as usize);
        let r = s.to_vec();
        s.fill(0);
        let _ = LocalFree(Some(HLOCAL(to.pbData as _)));
        Some(r)
    }
}

#[derive(Clone)]
pub struct Safe { vault: Arc<Mutex<Vault>>, dir: PathBuf }
impl Safe {
    pub fn open(dir: &Path) -> Safe { Safe { vault: Arc::new(Mutex::new(Vault::load(dir.join("Passwords"), Lock { seal, open }))), dir: dir.into() } }
    pub fn get(&self) -> MutexGuard<'_, Vault> { self.vault.lock().unwrap_or_else(PoisonError::into_inner) }

    /// Everything there is, without a single password.
    pub fn list(&self) -> Event {
        let v = self.get();
        let mut logins: Vec<Item> = v.logins().iter().map(|l| Item { id: l.id, title: shown(&l.origin), sub: l.name.clone(), url: l.origin.clone() }).collect();
        logins.sort_by_cached_key(|i| (i.title.to_lowercase(), i.sub.to_lowercase()));
        Event::Keys { logins, mails: v.mails().to_vec(), people: v.people().iter().map(person).collect() }
    }

    pub fn sources(&self, line: Line) {
        std::thread::spawn(move || {
            let all = std::env::var_os("APPDATA").map(|d| zen::find(Path::new(&d))).unwrap_or_default();
            line.send(Event::Sources(all.into_iter().map(|s| Source { browser: s.browser.into(), name: s.name, path: s.path.display().to_string(), at: s.at }).collect()));
        });
    }
    pub fn bring(&self, m: Move, line: Line) {
        let me = self.clone();
        std::thread::spawn(move || {
            let want = zen::Want { passwords: m.passwords, people: m.people, favorites: m.favorites, history: m.history };
            let room = me.dir.join(format!("moving-{}", std::process::id()));
            let b = match zen::take(Path::new(&m.path), want, &m.word, &room) {
                Err(t) => trouble(match t { zen::Trouble::Word => Trouble::Word, zen::Trouble::Busy => Trouble::Busy, zen::Trouble::Broken(why) => { eprintln!("couldn't move in: {why}"); Trouble::Broken } }),
                Ok(h) => {
                    let link = |p: frost_keys::Page| Link { url: p.url, title: p.title };
                    let rest = Brought { failed: h.failed, cards: h.cards, favorites: h.favorites.into_iter().map(link).collect(), pins: h.essentials.into_iter().map(link).collect(), visits: h.history.into_iter().map(|p| Visit { url: p.url, title: p.title, at: p.at, times: p.times }).collect(), ..Brought::default() };
                    me.put(h.logins, h.mails, h.people, rest)
                }
            };
            line.send(me.list());
            line.send(Event::Brought(b));
        });
    }
    pub fn bring_file(&self, path: PathBuf, line: Line) {
        let me = self.clone();
        std::thread::spawn(move || {
            // nobody has this many passwords
            let small = std::fs::metadata(&path).is_ok_and(|m| m.len() < 50_000_000);
            let text = small.then(|| std::fs::read(&path).ok()).flatten().map(|b| String::from_utf8_lossy(&b).into_owned());
            let b = match text.and_then(|t| csv::logins(&t)) { Some((l, failed)) => me.put(l, vec![], vec![], Brought { failed, file: true, ..Brought::default() }), None => trouble(Trouble::NotPasswords) };
            line.send(me.list());
            line.send(Event::Brought(b));
        });
    }
    fn put(&self, logins: Vec<frost_keys::Login>, mails: Vec<String>, people: Vec<Person>, rest: Brought) -> Brought {
        if logins.is_empty() && mails.is_empty() && people.is_empty() { return rest; }
        match self.get().add(logins, mails, people) {
            Some((a, contacts)) => Brought { new: a.new, changed: a.changed, same: a.same, contacts, ..rest },
            None => trouble(Trouble::Unsaved),
        }
    }
}
fn trouble(t: Trouble) -> Brought { Brought { trouble: Some(t), ..Brought::default() } }
fn shown(origin: &str) -> String { let h = origin.split_once("://").map_or(origin, |o| o.1); h.strip_prefix("www.").unwrap_or(h).into() }
fn person(p: &Person) -> Item {
    let f = |k: &str| p.fields.get(k).map(|v| v.replace('\n', ", ")).filter(|v| !v.is_empty());
    let title = f("name").or_else(|| f("organization")).or_else(|| f("email")).or_else(|| f("street-address")).unwrap_or_default();
    let sub = ["street-address", "postal-code", "address-level2", "tel", "email"].iter().filter_map(|k| f(k)).filter(|v| *v != title).collect::<Vec<_>>().join(", ");
    Item { id: p.id, title, sub, url: String::new() }
}
/// Its number is its place on the list.
pub fn offers(all: &[Offer]) -> Vec<frost::safe::Offer> {
    all.iter().enumerate().map(|(i, o)| {
        let (kind, title, sub) = match o { Offer::Login { name, host, .. } => (Kind::Login, name.clone(), host.clone()), Offer::Mail(m) => (Kind::Mail, m.clone(), String::new()), Offer::Person { name, about, .. } => (Kind::Person, name.clone(), about.clone()) };
        frost::safe::Offer { id: i as u64, kind, title, sub }
    }).collect()
}
pub fn unsaved() -> Event { Event::Toast { text: tr("Windows nie pozwolił zapisać haseł", "Windows didn't let the passwords be saved").into() } }

/// Copies a password so that Windows doesn't keep it in the clipboard's history or send it to other devices, and takes it back after a minute.
pub fn copy(hwnd: windows::Win32::Foundation::HWND, text: &str) {
    let Some(n) = sys::copy_secret(hwnd, text) else { return };
    std::thread::spawn(move || { std::thread::sleep(std::time::Duration::from_secs(60)); sys::clear_clipboard(n); });
}
