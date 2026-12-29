//! Ads and trackers: public filter lists, fetched at run time, and the engine that reads them.
use adblock::{Engine, FilterSet, lists::ParseOptions, request::Request, resources::{PermissionMask, Resource}};
use std::{collections::HashSet, fs, path::{Path, PathBuf}, time::{Duration, SystemTime}};

const RAW: &str = "https://raw.githubusercontent.com/";
/// Where a list lives, and whether its authors may use the stronger scriptlets.
const LISTS: &[(&str, bool)] = &[
    ("uBlockOrigin/uAssets/master/filters/filters.txt", true),
    ("uBlockOrigin/uAssets/master/filters/quick-fixes.txt", true),
    ("uBlockOrigin/uAssets/master/filters/unbreak.txt", true),
    ("uBlockOrigin/uAssets/master/filters/privacy.txt", true),
    ("uBlockOrigin/uAssets/master/filters/badware.txt", true),
    ("uBlockOrigin/uAssets/master/thirdparties/easylist/easylist.txt", false),
    ("uBlockOrigin/uAssets/master/thirdparties/easylist/easyprivacy.txt", false),
    ("MajkiIT/polish-ads-filter/master/polish-adblock-filters/adblock.txt", false),
];
const RESOURCES: &str = "brave/adblock-resources/master/dist/resources.json";
const FRESH: Duration = Duration::from_secs(2 * 86400);
/// Goes up when the way lists are read changes, so an old compiled file isn't used.
const SHAPE: &str = "engine-1.bin";

pub struct Loaded { pub engine: Vec<u8>, pub resources: Vec<u8> }

/// What a page should have done to it.
#[derive(Default)]
pub struct Look { pub css: String, pub script: String, pub generic: bool, pub exceptions: HashSet<String> }

#[derive(Default)]
pub struct Guard { engine: Option<Engine> }

impl Guard {
    pub fn take(&mut self, l: &Loaded) -> bool {
        let mut e = Engine::default();
        if e.deserialize(&l.engine).is_err() { return false; }
        if let Ok(r) = serde_json::from_slice::<Vec<Resource>>(&l.resources) { e.use_resources(r); }
        self.engine = Some(e);
        true
    }
    pub fn ready(&self) -> bool { self.engine.is_some() }

    pub fn blocks(&self, url: &str, page: &str, kind: &str) -> Verdict {
        let Some(e) = &self.engine else { return Verdict::Pass };
        // pages themselves are for the person to choose; only http is anyone's business
        if !url.starts_with("http") && !url.starts_with("ws") { return Verdict::Pass; }
        let Ok(r) = Request::new(url, page, kind, "get") else { return Verdict::Pass };
        let v = e.check_network_request(&r);
        if !v.should_block() { return Verdict::Pass; }
        match v.redirect { Some(r) if r.starts_with("data:") => Verdict::Instead(r), _ => Verdict::Block }
    }

    pub fn look(&self, url: &str) -> Look {
        let Some(e) = &self.engine else { return Look::default() };
        let r = e.url_cosmetic_resources(url);
        let mut hide: Vec<&str> = r.hide_selectors.iter().map(String::as_str).collect();
        hide.sort_unstable();
        Look { css: rules(&hide), script: if r.injected_script.trim().is_empty() { String::new() } else { format!("(()=>{{const scriptletGlobals={{}};\n{}\n}})();", r.injected_script) }, generic: !r.generichide, exceptions: r.exceptions }
    }
    /// Rules that only matter to pages which use these names.
    pub fn named(&self, classes: &[String], ids: &[String], exceptions: &HashSet<String>) -> String {
        let Some(e) = &self.engine else { return String::new() };
        let s = e.hidden_class_id_selectors(classes, ids, exceptions);
        rules(&s.iter().map(String::as_str).collect::<Vec<_>>())
    }
}

/// One rule for each selector: a selector the browser doesn't know must not take the others with it.
fn rules(s: &[&str]) -> String { s.iter().map(|s| format!("{s}{{display:none!important}}\n")).collect() }

#[derive(Debug, PartialEq)]
pub enum Verdict { Pass, Block, /** A harmless stand-in, as a data: address. */ Instead(String) }

/// `data:type;base64,...` into its type and bytes.
pub fn data_url(s: &str) -> Option<(String, Vec<u8>)> {
    let (head, body) = s.strip_prefix("data:")?.split_once(',')?;
    let Some(mime) = head.strip_suffix(";base64") else { return Some((head.into(), body.as_bytes().to_vec())) };
    let val = |c: u8| Some(match c { b'A'..=b'Z' => c - b'A', b'a'..=b'z' => c - b'a' + 26, b'0'..=b'9' => c - b'0' + 52, b'+' => 62, b'/' => 63, _ => return None } as u32);
    let mut out = Vec::with_capacity(body.len() * 3 / 4);
    let (mut acc, mut n) = (0u32, 0);
    for v in body.bytes().filter_map(val) {
        acc = acc << 6 | v;
        n += 6;
        if n >= 8 { n -= 8; out.push((acc >> n) as u8); }
    }
    Some((mime.into(), out))
}

/// What is on the disk already, if anything; quick, for the very start.
pub fn cached(dir: &Path) -> Option<Loaded> { Some(Loaded { engine: fs::read(dir.join(SHAPE)).ok()?, resources: fs::read(dir.join("resources.json")).ok()? }) }

pub fn stale(dir: &Path) -> bool {
    fs::metadata(dir.join(SHAPE)).and_then(|m| m.modified()).ok().and_then(|t| SystemTime::now().duration_since(t).ok()).is_none_or(|age| age > FRESH)
}

/// Fetches the lists and makes an engine out of them. Slow: not for the main thread.
pub fn build(dir: &Path, get: &dyn Fn(&str) -> Option<Vec<u8>>) -> Option<Loaded> {
    fs::create_dir_all(dir).ok()?;
    let keep = |name: &str, fresh: Option<Vec<u8>>| -> Option<Vec<u8>> {
        let f: PathBuf = dir.join(name.replace('/', "_"));
        // what didn't come through this time is taken from last time
        match fresh.filter(|b| b.len() > 200) { Some(b) => { let _ = fs::write(&f, &b); Some(b) } None => fs::read(&f).ok() }
    };
    let mut set = FilterSet::new(false);
    let mut any = false;
    for (path, trusted) in LISTS {
        let mut seen = HashSet::new();
        let mut left = vec![path.to_string()];
        while let Some(p) = left.pop() {
            if !seen.insert(p.clone()) || seen.len() > 40 { continue; }
            let Some(text) = keep(&p, get(&format!("{RAW}{p}"))) else { continue };
            let base = p.rsplit_once('/').map_or("", |b| b.0);
            let (text, more) = sift(&String::from_utf8_lossy(&text));
            left.extend(more.into_iter().filter(|m| !m.contains("..") && !m.contains(':')).map(|m| format!("{base}/{m}")));
            set.add_filter_list(text, ParseOptions { permissions: if *trusted { PermissionMask::from_bits(1) } else { PermissionMask::default() }, ..Default::default() });
            any = true;
        }
    }
    if !any { return None; }
    let mut all = crate::scriptlets::gather(&|f| { let p = format!("{}{f}", crate::scriptlets::HOME); keep(&p, get(&format!("{RAW}{p}"))) });
    // Brave's own come second: a name that is taken stays taken
    if let Some(b) = keep("brave_resources.json", get(&format!("{RAW}{RESOURCES}"))) && let Ok(more) = serde_json::from_slice::<Vec<Resource>>(&b) { all.extend(more); }
    let mut names = HashSet::new();
    all.retain(|r| names.insert(r.name.clone()));
    let resources = serde_json::to_vec(&all).ok()?;
    let _ = fs::write(dir.join("resources.json"), &resources);
    let engine = Engine::new_with_filter_set(set).serialize();
    let _ = fs::write(dir.join(SHAPE), &engine);
    Some(Loaded { engine, resources })
}

/// Drops what is meant for other browsers and gathers the names of included files.
fn sift(text: &str) -> (String, Vec<String>) {
    let mut out = String::with_capacity(text.len());
    let mut more = vec![];
    let mut ifs: Vec<bool> = vec![];
    for l in text.lines() {
        if let Some(d) = l.strip_prefix("!#") {
            if let Some(c) = d.strip_prefix("if ") { ifs.push(holds(c)); }
            else if d.starts_with("else") { if let Some(x) = ifs.last_mut() { *x = !*x; } }
            else if d.starts_with("endif") { ifs.pop(); }
            else if let Some(f) = d.strip_prefix("include ") && ifs.iter().all(|x| *x) { more.push(f.trim().to_string()); }
        } else if ifs.iter().all(|x| *x) { out.push_str(l); out.push('\n'); }
    }
    (out, more)
}
fn holds(c: &str) -> bool {
    c.replace(['(', ')'], "").split("||").any(|part| part.split("&&").all(|t| {
        let t = t.trim();
        let (t, no) = match t.strip_prefix('!') { Some(t) => (t.trim(), true), None => (t, false) };
        matches!(t, "true" | "ext_ublock" | "env_chromium" | "cap_user_stylesheet") != no
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn other_browsers_rules_are_left_out() {
        let (t, m) = sift("a\n!#if env_firefox\nb\n!#include no.txt\n!#else\nc\n!#endif\n!#if !env_mobile\n!#include yes.txt\n!#endif\n! note\nd");
        assert_eq!(t, "a\nc\n! note\nd\n");
        assert_eq!(m, ["yes.txt"]);
    }
    #[test]
    fn data_addresses() {
        assert_eq!(data_url("data:text/plain;base64,aGVqIQ=="), Some(("text/plain".into(), b"hej!".to_vec())));
        assert_eq!(data_url("data:image/gif;base64,R0lG").unwrap().1, b"GIF");
    }
    /// Against real lists: `FROST_LISTS=<folder with files named by the last part of their path>`.
    #[test]
    fn real_lists() {
        let Ok(from) = std::env::var("FROST_LISTS") else { return };
        let dir = std::env::temp_dir().join(format!("frost-guard-{}", std::process::id()));
        let l = build(&dir, &|u| fs::read(Path::new(&from).join(u.rsplit('/').next().unwrap())).ok()).unwrap();
        let mut g = Guard::default();
        assert!(g.take(&l) && !stale(&dir));
        let t = std::time::Instant::now();
        assert_ne!(g.blocks("https://securepubads.g.doubleclick.net/tag/js/gpt.js", "https://www.onet.pl/", "script"), Verdict::Pass);
        assert_ne!(g.blocks("https://www.google-analytics.com/analytics.js", "https://example.com/", "script"), Verdict::Pass);
        assert_eq!(g.blocks("https://ocdn.eu/pulscms/app.js", "https://www.onet.pl/", "script"), Verdict::Pass);
        assert_eq!(g.blocks("https://www.youtube.com/s/player/base.js", "https://www.youtube.com/watch?v=1", "script"), Verdict::Pass);
        println!("four requests in {:?}, engine {} kB", t.elapsed(), l.engine.len() / 1024);
        let y = g.look("https://www.youtube.com/watch?v=1");
        println!("youtube: css {} script {}", y.css.len(), y.script.len());
        assert!(y.script.len() > 1000 && y.css.contains("ytd-"));
        fs::write(std::env::temp_dir().join("frost-youtube.js"), &y.script).unwrap();
        assert!(g.named(&["ad-banner-container".into(), "ad-banner-2".into(), "article".into()], &[], &HashSet::new()).contains("display:none"));
        let h = g.look("http://frost.example:8765/ads.html");
        println!("own: generic {} exceptions {} css {}", h.generic, h.exceptions.len(), h.css.len());
        assert!(h.generic && g.named(&["ad-banner-container".into()], &[], &h.exceptions).contains("display:none"));
        let _ = fs::remove_dir_all(dir);
    }
}
