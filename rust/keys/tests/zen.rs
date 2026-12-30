//! Reads profiles made with Mozilla's own library (see `make.py`), the way a browser would have left them.
use frost_keys::{csv, origin, zen::{Trouble, Want, find, take}};
use std::{path::{Path, PathBuf}, process::Command};

fn profile(name: &str, args: &[&str]) -> (PathBuf, PathBuf) {
    let dir = std::env::temp_dir().join(format!("frost-zen-{}-{name}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    let make = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/make.py");
    let o = Command::new("python3").arg(make).arg(&dir).args(args).output().expect("python3");
    assert!(o.status.success(), "{}", String::from_utf8_lossy(&o.stderr));
    let s = find(&dir);
    assert_eq!(s.iter().map(|s| (s.browser, s.name.as_str())).collect::<Vec<_>>(), [("Zen", "Default (release)")]);
    (dir.clone(), s[0].path.clone())
}
const ALL: Want = Want { passwords: true, people: true, favorites: true, history: true };

fn check(name: &str, args: &[&str], word: &str) {
    let (dir, p) = profile(name, args);
    let room = dir.join("room");
    if !word.is_empty() { for w in ["", "nie to"] { assert_eq!(take(&p, ALL, w, &room).unwrap_err(), Trouble::Word); } }
    let mut h = take(&p, ALL, word, &room).unwrap();
    assert!(!room.exists(), "copies stay behind");
    h.logins.sort_by(|a, b| (&a.origin, &a.name).cmp(&(&b.origin, &b.name)));
    assert_eq!(h.logins.iter().map(|l| (l.origin.as_str(), l.name.as_str(), l.password.as_str(), l.changed)).collect::<Vec<_>>(), [
        ("http://127.0.0.1:8765", "ola", "Zażółć gęślą jaźń 🐝", 1_700_000_000), ("https://accounts.google.com", "ola@example.com", "tajne-1", 1_700_000_001), ("https://github.com", "", "sam klucz", 1_700_000_002), ("https://github.com", "ola", "x".repeat(40).as_str(), 1_700_000_003),
    ]);
    assert_eq!(h.failed, 1);
    assert_eq!(h.mails, ["ola@example.com", "druga@example.org"]);
    let f = |i: usize, k: &str| h.people[i].fields.get(k).map(String::as_str);
    assert_eq!((h.people.len(), f(0, "given-name"), f(0, "family-name"), f(0, "postal-code"), f(1, "name")), (2, Some("Ola Maria"), Some("Kos"), Some("90-001"), Some("Jan Kos")));
    assert_eq!(h.cards, 1);
    assert_eq!(h.favorites.iter().map(|f| (f.url.as_str(), f.title.as_str())).collect::<Vec<_>>(), [
        ("https://music.example/", "Muzyka"), ("https://mail.example/", "Poczta"), ("https://pl.wikipedia.org/wiki/Szron", "Szron"), ("https://kot.example/", "Kot"),
    ]);
    // the last visit was still in the journal
    assert_eq!(h.history.iter().map(|v| (v.url.as_str(), v.times, v.at)).collect::<Vec<_>>(), [("https://kot.example/", 7, 1_700_000_500), ("https://pl.wikipedia.org/wiki/Szron", 3, 1_700_000_400)]);
    assert_eq!(h.essentials.len(), h.essentials.iter().filter(|e| h.favorites.iter().any(|f| f.url == e.url)).count());
    assert_eq!(h.essentials.iter().map(|e| e.url.as_str()).collect::<Vec<_>>(), [h.favorites[0].url.as_str()]);
    let only = take(&p, Want { passwords: false, people: false, favorites: false, history: true }, "", &room).unwrap();
    assert!(only.logins.is_empty() && only.favorites.is_empty() && only.history.len() == 2);
    let _ = std::fs::remove_dir_all(dir);
}
#[test] fn des() { check("des", &["--key", "des"], ""); }
#[test] fn aes() { check("aes", &["--key", "aes"], ""); }
#[test] fn aes_with_a_word() { check("aesword", &["--key", "aes", "--word", "klucz"], "klucz"); }
#[test] fn des_with_a_word() { check("desword", &["--key", "des", "--word", "Hasło główne"], "Hasło główne"); }
/// The store Firefox is moving to.
#[test] fn newer() { check("newer", &["--key", "aes", "--newer"], ""); }
#[test] fn newer_with_a_word() { check("newerword", &["--key", "aes", "--newer", "--word", "klucz"], "klucz"); }

#[test]
fn nothing_there() {
    let d = std::env::temp_dir().join(format!("frost-zen-{}-none", std::process::id()));
    assert!(find(&d).is_empty());
    std::fs::create_dir_all(d.join("p")).unwrap();
    let h = take(&d.join("p"), ALL, "", &d.join("room")).unwrap();
    assert!(h.logins.is_empty() && h.history.is_empty());
    std::fs::write(d.join("p/logins.json"), r#"{"logins":[{"hostname":"https://a.com"}]}"#).unwrap();
    assert!(matches!(take(&d.join("p"), ALL, "", &d.join("room")), Err(Trouble::Broken(_))));
    let _ = std::fs::remove_dir_all(d);
}
#[test]
fn files_of_passwords() {
    let (l, bad) = csv::logins("\u{feff}\"url\",\"username\",\"password\",\"httpRealm\",\"timePasswordChanged\"\r\n\"https://a.com\",\"ja\",\"a\"\"b,\nc\",,\"1700000000000\"\r\n\"chrome://FirefoxAccounts\",\"x\",\"y\",,\r\n\"źle\",\"x\",\"y\",,\r\n").unwrap();
    assert_eq!((l.len(), bad, l[0].password.as_str(), l[0].changed), (1, 1, "a\"b,\nc", 1_700_000_000));
    let (l, _) = csv::logins("name,url,username,password,note\nA,https://www.a.com/login?x=1,ja,tajne,\n").unwrap();
    assert_eq!((l[0].origin.as_str(), l[0].name.as_str()), ("https://www.a.com", "ja"));
    assert!(csv::logins("a,b\n1,2").is_none() && csv::logins("").is_none());
    assert_eq!(origin("https://A.com:443/x"), Some("https://a.com".into()));
    assert_eq!(origin("about:blank"), None);
}
