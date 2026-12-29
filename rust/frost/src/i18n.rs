//! Two languages for now. The words stand next to each other where they are used.
use std::sync::atomic::{AtomicBool, Ordering};

static POLISH: AtomicBool = AtomicBool::new(true);

pub fn set_polish(yes: bool) { POLISH.store(yes, Ordering::Relaxed); }
pub fn polish() -> bool { POLISH.load(Ordering::Relaxed) }

/// The Polish words, or the English ones.
pub fn tr<'a>(pl: &'a str, en: &'a str) -> &'a str { if polish() { pl } else { en } }

/// "1 karta", "3 karty", "5 kart".
pub fn count<'a>(n: usize, one: &'a str, few: &'a str, many: &'a str) -> &'a str {
    if n == 1 { one } else if (2..=4).contains(&(n % 10)) && !(12..=14).contains(&(n % 100)) { few } else { many }
}
