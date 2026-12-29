//! What was typed, and where it leads.
use serde::{Deserialize, Serialize};
use std::net::Ipv6Addr;
use url::Url;

#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum Engine { #[default] Google, DuckDuckGo, Bing, Brave, Startpage, Ecosia }

impl Engine {
    pub const ALL: [Engine; 6] = [Engine::Google, Engine::DuckDuckGo, Engine::Bing, Engine::Brave, Engine::Startpage, Engine::Ecosia];
    pub fn label(self) -> &'static str {
        match self { Engine::Google => "Google", Engine::DuckDuckGo => "DuckDuckGo", Engine::Bing => "Bing", Engine::Brave => "Brave", Engine::Startpage => "Startpage", Engine::Ecosia => "Ecosia" }
    }
    fn base(self) -> &'static str {
        match self {
            Engine::Google => "https://www.google.com/search?q=",
            Engine::DuckDuckGo => "https://duckduckgo.com/?q=",
            Engine::Bing => "https://www.bing.com/search?q=",
            Engine::Brave => "https://search.brave.com/search?q=",
            Engine::Startpage => "https://www.startpage.com/do/search?query=",
            Engine::Ecosia => "https://www.ecosia.org/search?q=",
        }
    }
    pub fn url(self, q: &str) -> String { format!("{}{}", self.base(), encode(q)) }
    /// Where suggestions come from. Startpage has no public service, so it gets DuckDuckGo's.
    pub fn suggest_url(self, q: &str) -> String {
        let e = encode(q);
        match self {
            Engine::Google => format!("https://suggestqueries.google.com/complete/search?client=firefox&ie=utf8&oe=utf8&q={e}"),
            Engine::Bing => format!("https://api.bing.com/osjson.aspx?query={e}"),
            Engine::Brave => format!("https://search.brave.com/api/suggest?q={e}"),
            Engine::Ecosia => format!("https://ac.ecosia.org/autocomplete?type=list&q={e}"),
            Engine::DuckDuckGo | Engine::Startpage => format!("https://duckduckgo.com/ac/?type=list&q={e}"),
        }
    }
}

pub fn encode(q: &str) -> String { url::form_urlencoded::byte_serialize(q.as_bytes()).collect() }

fn good_name(host: &str) -> bool {
    let host = host.strip_suffix('.').unwrap_or(host);
    !host.is_empty() && host.split('.').all(|l| {
        let ok = |c: char| c.is_alphanumeric() || c == '_';
        !l.is_empty() && l.chars().all(|c| ok(c) || c == '-') && l.starts_with(ok) && l.ends_with(ok)
    })
}

/// The address behind what was typed, or nothing when it reads like a search.
pub fn address_of(input: &str) -> Option<String> {
    let t = input.trim();
    if t.is_empty() || t.chars().any(char::is_whitespace) { return None; }
    if let Some((scheme, _)) = t.split_once("://") {
        let mut c = scheme.chars();
        if c.next().is_some_and(|c| c.is_ascii_alphabetic()) && c.all(|c| c.is_ascii_alphanumeric() || "+.-".contains(c)) { return Some(t.into()); }
    }
    // a path on this computer
    let b = t.as_bytes();
    if b.len() > 2 && b[0].is_ascii_alphabetic() && b[1] == b':' && (b[2] == b'\\' || b[2] == b'/') {
        return Url::parse(&format!("file:///{}", t.replace('\\', "/"))).ok().map(Into::into);
    }
    let scheme = t.split_once(':').map(|x| x.0.to_lowercase()).unwrap_or_default();
    if ["about", "mailto", "tel", "data", "blob", "view-source", "magnet"].contains(&scheme.as_str()) && t.len() > scheme.len() + 1 { return Some(t.into()); }
    let authority = &t[..t.find(['/', '?', '#']).unwrap_or(t.len())];
    if authority.is_empty() || authority.contains('@') { return None; } // an e-mail address is looked up, not visited
    let (host, port) = match authority.rsplit_once(':') {
        Some((h, p)) if (1..=5).contains(&p.len()) && p.bytes().all(|c| c.is_ascii_digit()) => (h, true),
        _ => (authority, false),
    };
    // this network and this machine rarely speak https
    if let Some(v6) = host.strip_prefix('[').and_then(|h| h.strip_suffix(']')) { return v6.parse::<Ipv6Addr>().ok().map(|_| format!("http://{t}")); }
    let quads: Vec<&str> = host.split('.').collect();
    if quads.len() == 4 && quads.iter().all(|q| !q.is_empty() && q.bytes().all(|c| c.is_ascii_digit())) {
        return quads.iter().all(|q| q.parse::<u8>().is_ok()).then(|| format!("http://{t}"));
    }
    if !good_name(host) { return None; }
    let low = host.to_lowercase();
    if low == "localhost" || low.ends_with(".local") || low.ends_with(".lan") { return Some(format!("http://{t}")); }
    if !host.contains('.') { return port.then(|| format!("http://{t}")); }
    // "3.14", "v1.2": an ending is letters only (or punycode)
    let tld = low.trim_end_matches('.').rsplit('.').next().unwrap_or("");
    (tld.chars().count() >= 2 && (tld.chars().all(char::is_alphabetic) || tld.starts_with("xn--"))).then(|| format!("https://{t}"))
}

pub const SHORTCUTS: [(&str, &str, &str); 9] = [
    ("yt", "YouTube", "https://www.youtube.com/results?search_query="),
    ("w", "Wikipedia", "https://%s.wikipedia.org/w/index.php?search="),
    ("m", "Google Maps", "https://www.google.com/maps/search/"),
    ("i", "Google Images", "https://www.google.com/search?udm=2&q="),
    ("t", "Google Translate", "https://translate.google.com/?sl=auto&op=translate&tl=%s&text="),
    ("gh", "GitHub", "https://github.com/search?q="),
    ("r", "Reddit", "https://www.reddit.com/search/?q="),
    ("a", "Allegro", "https://allegro.pl/listing?string="),
    ("s", "Spotify", "https://open.spotify.com/search/"),
];

/// "!yt cats" searches YouTube straight away.
pub fn shortcut_of(text: &str) -> Option<(&'static str, String)> {
    let (key, rest) = text.trim().strip_prefix('!')?.split_once(char::is_whitespace)?;
    let rest = rest.trim();
    if rest.is_empty() { return None; }
    let (_, name, base) = SHORTCUTS.iter().find(|s| s.0 == key.to_lowercase())?;
    let lang = if crate::i18n::polish() { "pl" } else { "en" };
    Some((name, base.replace("%s", lang) + &encode(rest).replace('+', "%20")))
}

/// Turns whatever was typed into an address to load.
pub fn from_input(input: &str, engine: Engine) -> String {
    let t = input.trim();
    shortcut_of(t).map(|s| s.1).or_else(|| address_of(t)).unwrap_or_else(|| engine.url(t))
}

/// Parameters added only to follow people from site to site.
pub const TRACKING: [&str; 38] = [
    "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "twclid", "ttclid", "yclid", "igshid", "igsh", "mc_eid", "mc_cid",
    "oly_enc_id", "oly_anon_id", "_openstat", "vero_id", "wickedid", "__s", "_hsenc", "_hsmi", "__hssc", "__hstc", "__hsfp", "hsCtaTracking", "mkt_tok",
    "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id", "srsltid", "utm_name", "utm_cid", "utm_reader", "utm_social",
];

/// The address without what only follows people; everything else stays exactly as it was.
pub fn clean(url: &str) -> String {
    let Some(q) = url.find('?').filter(|_| url.starts_with("http")) else { return url.into() };
    let end = url[q..].find('#').map_or(url.len(), |i| q + i);
    let parts: Vec<&str> = url[q + 1..end].split('&').collect();
    let kept: Vec<&str> = parts.iter().copied().filter(|p| !TRACKING.contains(&p.split('=').next().unwrap_or(""))).collect();
    if kept.len() == parts.len() { return url.into(); }
    format!("{}{}{}{}", &url[..q], if kept.is_empty() { "" } else { "?" }, kept.join("&"), &url[end..])
}

/// "www.example.com/foo" -> "example.com"
pub fn host(url: &str) -> String {
    let Ok(u) = Url::parse(url) else { return url.into() };
    match u.host_str() {
        Some(h) => h.trim_start_matches("www.").to_owned(),
        None if u.scheme() == "file" => u.path().rsplit('/').next().unwrap_or("").to_owned(),
        None => u.scheme().to_owned(),
    }
}

/// On a results page: what was searched for.
pub fn search_query(url: &str) -> Option<String> {
    let u = Url::parse(url).ok()?;
    let h = u.host_str()?;
    let (key, ok) = if h.starts_with("www.google.") { ("q", u.path() == "/search") }
        else if h == "www.startpage.com" { ("query", true) }
        else { ("q", ["duckduckgo.com", "www.bing.com", "search.brave.com", "www.ecosia.org"].contains(&h)) };
    if !ok { return None; }
    u.query_pairs().find(|(k, _)| k == key).map(|(_, v)| v.into_owned()).filter(|v| !v.trim().is_empty())
}

/// Sums typed into the bar: "12*(3+4)" gives 84.
pub fn sum(text: &str) -> Option<String> {
    let t: Vec<char> = text.trim().trim_end_matches('=').replace(',', ".").replace(['×', '·'], "*").replace(['÷', ':'], "/").replace('−', "-").chars().filter(|c| !c.is_whitespace()).collect();
    if t.len() < 3 || !t.iter().any(char::is_ascii_digit) || !t.iter().all(|c| c.is_ascii_digit() || "+-*/^().%".contains(*c)) { return None; }
    if !t.iter().skip(1).any(|c| "+-*/^%".contains(*c)) { return None; }
    struct P { t: Vec<char>, i: usize, depth: u32 }
    impl P {
        fn peek(&self) -> Option<char> { self.t.get(self.i).copied() }
        fn sum(&mut self) -> Option<f64> {
            let mut v = self.product()?;
            while let Some(c @ ('+' | '-')) = self.peek() { self.i += 1; let r = self.product()?; if c == '+' { v += r } else { v -= r } }
            Some(v)
        }
        fn product(&mut self) -> Option<f64> {
            let mut v = self.power()?;
            while let Some(c @ ('*' | '/')) = self.peek() { self.i += 1; let r = self.power()?; if c == '*' { v *= r } else { v /= r } }
            Some(v)
        }
        fn power(&mut self) -> Option<f64> {
            if self.peek() == Some('-') { self.i += 1; self.depth += 1; if self.depth > 60 { return None; } return self.power().map(|v| -v); }
            let v = self.atom()?;
            if self.peek() == Some('^') { self.i += 1; self.depth += 1; if self.depth > 60 { return None; } return Some(v.powf(self.power()?)); }
            Some(v)
        }
        fn atom(&mut self) -> Option<f64> {
            let v = if self.peek() == Some('(') {
                self.i += 1; self.depth += 1;
                if self.depth > 60 { return None; }
                let v = self.sum()?;
                if self.peek() != Some(')') { return None; }
                self.i += 1; v
            } else {
                let from = self.i;
                while self.peek().is_some_and(|c| c.is_ascii_digit() || c == '.') { self.i += 1; }
                self.t[from..self.i].iter().collect::<String>().parse().ok()?
            };
            if self.peek() == Some('%') { self.i += 1; return Some(v / 100.0); }
            Some(v)
        }
    }
    let n = t.len();
    let mut p = P { t, i: 0, depth: 0 };
    let v = p.sum().filter(|v| v.is_finite())?;
    if p.i != n { return None; }
    let s = format!("{:.8}", v);
    let s = s.trim_end_matches('0').trim_end_matches('.');
    let s = if s == "-0" { "0" } else { s };
    Some(if crate::i18n::polish() { s.replace('.', ",") } else { s.into() })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn addresses() {
        for (t, want) in [
            ("onet.pl", Some("https://onet.pl")), ("onet.pl/a?b=c", Some("https://onet.pl/a?b=c")), ("192.168.1.1", Some("http://192.168.1.1")),
            ("localhost:3000", Some("http://localhost:3000")), ("router:8080", Some("http://router:8080")), ("[::1]:80", Some("http://[::1]:80")),
            ("3.14", None), ("kot", None), ("co to jest", None), ("ja@onet.pl", None), ("999.1.1.1", None), ("żółw.pl", Some("https://żółw.pl")),
            ("http://a", Some("http://a")), ("about:blank", Some("about:blank")), ("javascript:alert(1)", None), ("C:\\a b.txt", None), ("C:\\a.txt", Some("file:///C:/a.txt")),
        ] { assert_eq!(address_of(t).as_deref(), want, "{t}"); }
    }
    #[test]
    fn typing() {
        assert_eq!(from_input("kot i pies", Engine::Google), "https://www.google.com/search?q=kot+i+pies");
        assert_eq!(from_input("!yt kot i", Engine::Google), "https://www.youtube.com/results?search_query=kot%20i");
        assert_eq!(search_query("https://www.google.com/search?q=kot+i"), Some("kot i".into()));
        assert_eq!(search_query("https://www.google.com/maps?q=kot"), None);
    }
    #[test]
    fn cleaning() {
        assert_eq!(clean("https://a.pl/?utm_source=x&id=3&fbclid=9#t"), "https://a.pl/?id=3#t");
        assert_eq!(clean("https://a.pl/?fbclid=9"), "https://a.pl/");
        assert_eq!(clean("https://a.pl/?q=a%20b&&x"), "https://a.pl/?q=a%20b&&x");
    }
    #[test]
    fn sums() {
        crate::i18n::set_polish(true);
        for (t, want) in [("2+2", Some("4")), ("12*(3+4)", Some("84")), ("1/4", Some("0,25")), ("200*15%", Some("30")), ("2^10", Some("1024")), ("-3+1", Some("-2")), ("1/0", None), ("2024", None), ("2+", None), ("0,1+0,2", Some("0,3")), ("10-10", Some("0"))] {
            assert_eq!(sum(t).as_deref(), want, "{t}");
        }
        assert_eq!(sum(&"(".repeat(9000)), None);
        assert_eq!(sum(&("1".to_owned() + &"-".repeat(9000) + "1")), None);
    }
}
