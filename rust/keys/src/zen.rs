//! What Zen keeps in its profile. Firefox keeps the same things in the same way.
use crate::{Login, Page, Person, is_mail, nss::{Keys, Refused}, origin, sqlite::Db};
use serde_json::Value;
use std::{collections::{BTreeMap, HashMap, HashSet}, fs, io, path::{Path, PathBuf}, time::UNIX_EPOCH};

#[derive(Clone, Debug, PartialEq)]
pub struct Source { pub browser: &'static str, pub name: String, pub path: PathBuf, /// When something was last written there.
    pub at: u64 }

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Want { pub passwords: bool, pub people: bool, pub favorites: bool, pub history: bool }

#[derive(Debug, Default)]
pub struct Haul { pub logins: Vec<Login>, pub mails: Vec<String>, pub people: Vec<Person>, pub favorites: Vec<Page>, /// Those Zen keeps at the top of its panel; they are among the favourites too.
    pub essentials: Vec<Page>, pub history: Vec<Page>, /// Passwords that couldn't be read.
    pub failed: usize, /// There are cards there, and those only Zen itself can open.
    pub cards: usize }

#[derive(Debug, PartialEq)]
pub enum Trouble {
    /// There is a primary password, and it wasn't given or isn't this one.
    Word,
    /// Zen holds on to its files.
    Busy,
    Broken(String),
}
impl From<Refused> for Trouble { fn from(r: Refused) -> Trouble { match r { Refused::Word => Trouble::Word, Refused::Broken(s) => Trouble::Broken(s) } } }

const MOST_PAGES: usize = 8000;

fn written(p: &Path) -> u64 { fs::metadata(p).and_then(|m| m.modified()).ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_secs()) }

/// Looks in the folder where programs keep things (`%APPDATA%`). Zen first, and of its profiles the one used last.
pub fn find(roaming: &Path) -> Vec<Source> {
    let mut all: Vec<Source> = vec![];
    for (browser, dir) in [("Zen", roaming.join("zen")), ("Firefox", roaming.join("Mozilla").join("Firefox"))] {
        let mut some: Vec<(String, PathBuf)> = vec![];
        let mut put = |name: String, path: PathBuf| if !some.iter().any(|s| s.1 == path) { some.push((name, path)); };
        let ini = fs::read_to_string(dir.join("profiles.ini")).unwrap_or_default();
        let (mut name, mut path, mut near) = (String::new(), String::new(), true);
        for l in ini.lines().map(str::trim).chain(["[end]"]) {
            if l.starts_with('[') {
                if !path.is_empty() { put(std::mem::take(&mut name), if near { path.split('/').fold(dir.clone(), |d, p| d.join(p)) } else { PathBuf::from(&path) }); }
                (name, path, near) = (String::new(), String::new(), true);
            } else if let Some((k, v)) = l.split_once('=') { match k { "Name" => name = v.into(), "Path" => path = v.into(), "IsRelative" => near = v != "0", _ => {} } }
        }
        // one that is no longer on the list may be the one that is looked for
        for e in fs::read_dir(dir.join("Profiles")).into_iter().flatten().flatten() {
            let n = e.file_name().to_string_lossy().into_owned();
            put(n.split_once('.').map_or(n.clone(), |x| x.1.into()), e.path());
        }
        let mut some: Vec<Source> = some.into_iter().filter_map(|(name, path)| {
            let at = ["places.sqlite-wal", "places.sqlite", "logins.json", "logins.db", "formhistory.sqlite"].iter().map(|f| written(&path.join(f))).max().unwrap_or(0);
            (at > 0).then_some(Source { browser, name, path, at })
        }).collect();
        some.sort_by_key(|s| std::cmp::Reverse(s.at));
        all.extend(some);
    }
    all
}

/// A folder of ours with copies in it, gone as soon as it isn't needed. The originals are never opened by SQLite.
struct Copies<'a> { from: &'a Path, to: PathBuf }
impl Copies<'_> {
    fn db(&self, name: &str) -> Result<Option<Db>, Trouble> {
        let trouble = |e: io::Error| if e.kind() == io::ErrorKind::NotFound { Trouble::Broken(name.into()) } else { Trouble::Busy };
        if !self.from.join(name).exists() { return Ok(None); }
        fs::copy(self.from.join(name), self.to.join(name)).map_err(trouble)?;
        // what was written lately is still in there
        let wal = format!("{name}-wal");
        match fs::copy(self.from.join(&wal), self.to.join(&wal)) { Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(trouble(e)), _ => {} }
        Db::open(&self.to.join(name)).map(Some).map_err(Trouble::Broken)
    }
}
impl Drop for Copies<'_> { fn drop(&mut self) { let _ = fs::remove_dir_all(&self.to); } }

/// Takes what was asked for. `room` is a folder that doesn't exist yet; copies lie there for a moment.
pub fn take(profile: &Path, want: Want, word: &str, room: &Path) -> Result<Haul, Trouble> {
    let mut last = Trouble::Busy;
    // a file copied in the middle of being written is broken; a moment later it isn't
    for turn in 0..3 {
        if turn > 0 { std::thread::sleep(std::time::Duration::from_millis(400)); }
        match once(profile, want, word, room) { Err(e @ (Trouble::Broken(_) | Trouble::Busy)) => last = e, r => return r }
    }
    Err(last)
}
fn once(profile: &Path, want: Want, word: &str, room: &Path) -> Result<Haul, Trouble> {
    fs::create_dir_all(room).map_err(|e| Trouble::Broken(e.to_string()))?;
    let c = Copies { from: profile, to: room.into() };
    let mut h = Haul::default();
    if want.passwords { passwords(&c, word, &mut h)?; }
    if want.people { people(&c, &mut h)?; }
    if want.favorites || want.history { pages(&c, want, &mut h)?; }
    Ok(h)
}
fn json(p: &Path) -> Option<Value> { serde_json::from_slice(&fs::read(p).ok()?).ok() }

fn passwords(c: &Copies, word: &str, h: &mut Haul) -> Result<(), Trouble> {
    let list = json(&c.from.join("logins.json"));
    let has_list = list.as_ref().and_then(|l| l["logins"].as_array()).is_some_and(|l| !l.is_empty());
    let has_db = c.from.join("logins.db").exists();
    if !has_list && !has_db { return Ok(()); }
    let Some(db) = c.db("key4.db")? else { return if has_list { Err(Trouble::Broken("key4.db".into())) } else { Ok(()) } };
    let keys = Keys::open(&db, word)?;
    // which of the two stores is in use is written among the settings; the other one may be long out of date
    let newer = fs::read_to_string(c.from.join("prefs.js")).is_ok_and(|p| p.lines().any(|l| l.contains("\"signon.storage.rust.active\"") && l.contains("true")));
    let mut put = |site: &str, name: Option<String>, password: Option<String>, used: u64, changed: u64| {
        // two that would have been the same were told apart by the first part of the address
        let site = match site.split_once("://") { Some((s, rest)) if s.starts_with("moz-pwmngr-fixed") => format!("https://{rest}"), _ => site.to_string() };
        // the browser keeps the way into its own account here too; that isn't anybody's password
        let Some(origin) = origin(&site) else { return };
        match (name, password) { (Some(name), Some(password)) if !password.is_empty() => h.logins.push(Login { origin, name, password, used: used / 1000, changed: changed / 1000, id: 0 }), _ => h.failed += 1 }
    };
    if has_db && (newer || !has_list) {
        let db = c.db("logins.db")?.ok_or(Trouble::Busy)?;
        db.rows("SELECT origin, secFields, timeLastUsed, timePasswordChanged FROM loginsL WHERE is_deleted = 0 UNION ALL SELECT origin, secFields, timeLastUsed, timePasswordChanged FROM loginsM WHERE is_overridden = 0", |r| {
            let v: Option<Value> = keys.row(&r.text(1)).and_then(|b| serde_json::from_slice(&b).ok());
            let s = |k: &str| v.as_ref().and_then(|v| v[k].as_str()).map(String::from);
            put(&r.text(0), s("u"), s("p"), r.int(2).max(0) as u64, r.int(3).max(0) as u64);
        }).map_err(Trouble::Broken)?;
    } else {
        for l in list.as_ref().and_then(|l| l["logins"].as_array()).into_iter().flatten() {
            let s = |k: &str| l[k].as_str().unwrap_or("");
            put(s("hostname"), keys.field(s("encryptedUsername")), keys.field(s("encryptedPassword")), l["timeLastUsed"].as_u64().unwrap_or(0), l["timePasswordChanged"].as_u64().unwrap_or(0));
        }
    }
    Ok(())
}

const FIELDS: [&str; 12] = ["name", "given-name", "additional-name", "family-name", "organization", "street-address", "address-level2", "address-level1", "postal-code", "country", "tel", "email"];

fn people(c: &Copies, h: &mut Haul) -> Result<(), Trouble> {
    if let Some(v) = json(&c.from.join("autofill-profiles.json")) {
        for a in v["addresses"].as_array().into_iter().flatten().filter(|a| a["deleted"].as_bool() != Some(true)) {
            let mut f: BTreeMap<String, String> = FIELDS.iter().filter_map(|k| Some((k.to_string(), a[*k].as_str()?.trim().to_string()))).filter(|x| !x.1.is_empty()).collect();
            // pages ask for either
            if let Some(n) = f.get("name").cloned() {
                let (first, last) = n.rsplit_once(' ').unwrap_or((&n, ""));
                f.entry("given-name".into()).or_insert(first.trim().into());
                if !last.is_empty() { f.entry("family-name".into()).or_insert(last.into()); }
            } else {
                let n = ["given-name", "additional-name", "family-name"].iter().filter_map(|k| f.get(*k).cloned()).collect::<Vec<_>>().join(" ");
                if !n.is_empty() { f.insert("name".into(), n); }
            }
            if !f.is_empty() { h.people.push(Person { id: 0, fields: f }); }
        }
        h.cards = v["creditCards"].as_array().map_or(0, |c| c.iter().filter(|c| c["deleted"].as_bool() != Some(true)).count());
    }
    let mut seen: HashMap<String, (String, i64)> = HashMap::new();
    if let Some(db) = c.db("formhistory.sqlite")? {
        db.rows("SELECT value, timesUsed FROM moz_formhistory WHERE value LIKE '%_@_%.%' ORDER BY lastUsed DESC", |r| {
            let v = r.text(0).trim().to_string();
            if is_mail(&v) { seen.entry(v.to_lowercase()).or_insert((v, 0)).1 += r.int(1).max(1); }
        }).map_err(Trouble::Broken)?;
    }
    let mut all: Vec<_> = seen.into_values().collect();
    all.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    h.mails = all.into_iter().map(|m| m.0).collect();
    Ok(())
}

fn pages(c: &Copies, want: Want, h: &mut Haul) -> Result<(), Trouble> {
    let mut seen = HashSet::new();
    let mut put = |all: &mut Vec<Page>, url: String, title: String| if origin(&url).is_some() && seen.insert(url.clone()) { all.push(Page { title: if title.trim().is_empty() { url.clone() } else { title }, url, at: 0, times: 0 }); };
    // what is pinned in Zen comes first, as it does there
    if want.favorites { for (top, url, title) in pinned(c.from) { let n = h.favorites.len(); put(&mut h.favorites, url, title); if top { h.essentials.extend(h.favorites.get(n).cloned()); } } }
    let Some(db) = c.db("places.sqlite")? else { return Ok(()) };
    if want.favorites {
        // in the order they have in their folders; without the links the browser came with
        db.rows("SELECT p.url, b.title, p.title, IFNULL(f.title, ''), f.guid FROM moz_bookmarks b JOIN moz_places p ON p.id = b.fk JOIN moz_bookmarks f ON f.id = b.parent LEFT JOIN moz_bookmarks g ON g.id = f.parent
                 WHERE b.type = 1 AND IFNULL(g.guid, '') <> 'tags________' ORDER BY CASE f.guid WHEN 'toolbar_____' THEN 0 WHEN 'menu________' THEN 1 WHEN 'unfiled_____' THEN 3 ELSE 2 END, f.id, b.position", |r| {
            let (url, a, b, folder) = (r.text(0), r.text(1), r.text(2), r.text(3));
            let own = |d: &str| origin(&url).is_some_and(|o| o.ends_with(d));
            if folder == "Mozilla Firefox" && own("mozilla.org") || url.contains("mozilla.org/") && url.contains("firefox") && url.contains("getting-started") { return; }
            put(&mut h.favorites, url, if a.is_empty() { b } else { a });
        }).map_err(Trouble::Broken)?;
    }
    if want.history {
        db.rows(&format!("SELECT url, title, visit_count, last_visit_date FROM moz_places WHERE hidden = 0 AND visit_count > 0 AND last_visit_date IS NOT NULL AND url LIKE 'http%' ORDER BY last_visit_date DESC LIMIT {MOST_PAGES}"), |r| {
            let (url, title) = (r.text(0), r.text(1));
            if origin(&url).is_some() { h.history.push(Page { url, title, times: r.int(2).clamp(1, u32::MAX as i64) as u32, at: (r.int(3).max(0) / 1_000_000) as u64 }); }
        }).map_err(Trouble::Broken)?;
    }
    Ok(())
}
/// Zen's "essentials" and pinned tabs.
fn pinned(profile: &Path) -> Vec<(bool, String, String)> {
    let mut all = vec![];
    for name in ["zen-sessions.jsonlz4", "sessionstore.jsonlz4", "sessionstore-backups/recovery.jsonlz4"] {
        let Some(v) = fs::read(profile.join(name)).ok().and_then(|b| unpack(&b)).and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else { continue };
        let lists = [&v["tabs"]].into_iter().chain(v["windows"].as_array().into_iter().flatten().map(|w| &w["tabs"]));
        for t in lists.filter_map(Value::as_array).flatten().filter(|t| t["zenEssential"] == true || t["pinned"] == true) {
            // where it was pinned, or else where it is now
            let first = &t["_zenPinnedInitialState"]["entry"];
            let now = t["index"].as_u64().and_then(|i| t["entries"].get((i as usize).checked_sub(1)?)).or_else(|| t["entries"].as_array()?.last());
            let e = if first["url"].is_string() { Some(first) } else { now };
            let Some(url) = e.and_then(|e| e["url"].as_str()) else { continue };
            let title = t["zenStaticLabel"].as_str().filter(|s| !s.is_empty()).or_else(|| e?["title"].as_str()).unwrap_or("");
            all.push((t["zenEssential"] == true, url.to_string(), title.to_string()));
        }
        if !all.is_empty() { break; }
    }
    all.sort_by_key(|a| !a.0);
    all
}
fn unpack(b: &[u8]) -> Option<Vec<u8>> {
    let b = b.strip_prefix(b"mozLz40\0")?;
    let (n, data) = b.split_at_checked(4)?;
    let n = u32::from_le_bytes(n.try_into().ok()?) as usize;
    if n > 256 << 20 { return None; }
    lz4_flex::block::decompress(data, n).ok()
}
