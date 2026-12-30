//! Passwords from a file any browser can write. Firefox, Zen and Chrome name the columns a little differently.
use crate::{Login, origin};

fn table(text: &str) -> Vec<Vec<String>> {
    let (mut all, mut row, mut cell, mut inside) = (vec![], vec![], String::new(), false);
    let mut it = text.trim_start_matches('\u{feff}').chars().peekable();
    while let Some(c) = it.next() {
        match c {
            '"' if inside && it.peek() == Some(&'"') => { it.next(); cell.push('"'); }
            '"' => inside = !inside,
            ',' if !inside => row.push(std::mem::take(&mut cell)),
            '\n' | '\r' if !inside => { if !row.is_empty() || !cell.is_empty() { row.push(std::mem::take(&mut cell)); all.push(std::mem::take(&mut row)); } }
            c => cell.push(c),
        }
    }
    if !row.is_empty() || !cell.is_empty() { row.push(cell); all.push(row); }
    all
}
/// What could be read and how many lines couldn't. Nothing at all when it isn't such a file.
pub fn logins(text: &str) -> Option<(Vec<Login>, usize)> {
    let mut t = table(text).into_iter();
    let head: Vec<String> = t.next()?.iter().map(|h| h.trim().to_lowercase()).collect();
    let col = |names: &[&str]| head.iter().position(|h| names.contains(&h.as_str()));
    let (url, password) = (col(&["url", "login_uri", "website", "origin"])?, col(&["password", "login_password"])?);
    let (name, used, changed) = (col(&["username", "login_username", "user", "login", "email"]), col(&["timelastused"]), col(&["timepasswordchanged"]));
    let (mut all, mut failed) = (vec![], 0);
    for r in t {
        let at = |i: Option<usize>| i.and_then(|i| r.get(i)).cloned().unwrap_or_default();
        let time = |i| at(i).parse::<u64>().unwrap_or(0) / 1000;
        match (origin(&at(Some(url))), at(Some(password))) {
            (Some(origin), p) if !p.is_empty() => all.push(Login { origin, name: at(name), password: p, used: time(used), changed: time(changed), id: 0 }),
            // what belongs to the browser itself is not a loss
            _ if at(Some(url)).starts_with("chrome:") => {}
            _ => failed += 1,
        }
    }
    Some((all, failed))
}
