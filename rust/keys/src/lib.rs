//! Passwords, e-mail addresses and postal addresses: where they are kept, which page they belong to, and how they come over from Zen or Firefox.
pub mod csv;
mod nss;
pub mod sqlite;
pub mod vault;
pub mod zen;

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Login {
    pub id: u64,
    /// `https://example.com`, with the port when it isn't the usual one.
    pub origin: String,
    pub name: String,
    pub password: String,
    /// When it was used and changed last, in seconds.
    pub used: u64,
    pub changed: u64,
}

/// Somebody's details, under the names pages use for them (`given-name`, `postal-code` and so on).
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Person { pub id: u64, pub fields: BTreeMap<String, String> }

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Page { pub url: String, pub title: String, pub at: u64, pub times: u32 }

/// `https://Example.com:443/a?b` is `https://example.com`. Only what pages are made of has one.
pub fn origin(url: &str) -> Option<String> {
    let u = url::Url::parse(url.trim()).ok()?;
    if !matches!(u.scheme(), "http" | "https") { return None; }
    let host = u.host_str().filter(|h| !h.is_empty())?;
    Some(match u.port() { Some(p) => format!("{}://{host}:{p}", u.scheme()), None => format!("{}://{host}", u.scheme()) })
}
pub fn is_mail(s: &str) -> bool {
    let Some((name, host)) = s.split_once('@') else { return false };
    s.len() < 255 && !name.is_empty() && !s.chars().any(|c| c.is_whitespace() || c.is_control() || "<>(),;:\"\\".contains(c)) && !host.contains('@')
        && host.split('.').count() > 1 && host.split('.').all(|p| !p.is_empty()) && host.rsplit('.').next().is_some_and(|t| t.len() > 1 && t.chars().all(char::is_alphanumeric))
}
