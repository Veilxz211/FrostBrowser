//! A computer without a window, to try the phone app against: `cargo run -p frost --example pc [seconds] [file]`.
//! With a file it remembers the phone there and comes back to it the next time.
//! It meets the first phone it finds, says yes to the digits, and tells what it hears.
use frost::link::{Me, News, Order, PORT, Peer, call};
use serde_json::json;
use std::{sync::Arc, thread::sleep, time::{Duration, Instant, SystemTime, UNIX_EPOCH}};

fn main() {
    let secs = std::env::args().nth(1).and_then(|s| s.parse().ok()).unwrap_or(60);
    let line = call(Me { id: "example".into(), name: "KOMPUTER".into() }, PORT, Arc::new(|| {}));
    let keep = std::env::args().nth(2);
    let known: Option<Peer> = keep.as_ref().and_then(|p| serde_json::from_str(&std::fs::read_to_string(p).ok()?).ok());
    let (end, mut asked) = (Instant::now() + Duration::from_secs(secs), known.is_some());
    line.order(if known.is_some() { Order::Peer(known) } else { Order::Look(true) });
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs();
    while Instant::now() < end {
        let Some(n) = line.news() else { sleep(Duration::from_millis(20)); continue };
        match n {
            News::Found(f) => { println!("found {f:?}"); if let Some(f) = f.first().filter(|_| !asked) { asked = true; line.order(Order::Pair(f.clone())); } }
            News::Code { name, code } => { println!("digits {code} with {name}"); line.order(Order::Answer(true)); }
            News::Paired(p) => { println!("paired with {}", p.name); if let Some(k) = &keep { std::fs::write(k, serde_json::to_string(&p).unwrap()).unwrap(); } }
            News::Up { .. } => {
                println!("up");
                line.order(Order::Send(json!({ "k": "me", "have": 0 })));
                line.order(Order::Send(json!({ "k": "tabs", "tabs": [{ "url": "https://pl.wikipedia.org/wiki/Szron", "title": "Szron – Wikipedia", "at": now }, { "url": "https://github.com/", "title": "GitHub", "at": 0 }] })));
                line.order(Order::Send(json!({ "k": "visits", "list": [{ "url": "https://example.org/z-komputera", "title": "Odwiedzone na komputerze", "at": now - 7200, "times": 2 }] })));
                line.order(Order::Send(json!({ "k": "open", "id": format!("o{now}"), "url": "https://example.com/wyslana", "title": "Strona z komputera" })));
                line.order(Order::Send(json!({ "k": "text", "id": format!("t{now}"), "text": "zażółć gęślą jaźń" })));
            }
            News::Msg(v) => {
                println!("heard {v}");
                if v["k"] == "favs" && v["list"].as_array().is_some_and(|l| l.iter().all(|x| x["title"] != "Z komputera")) {
                    let mut l = v["list"].as_array().unwrap().clone();
                    l.push(json!({ "url": "https://www.rust-lang.org/", "title": "Z komputera" }));
                    line.order(Order::Send(json!({ "k": "favs_set", "rev": v["rev"], "list": l })));
                }
                if matches!(v["k"].as_str(), Some("open" | "text")) { line.order(Order::Send(json!({ "k": "ack", "id": v["id"] }))); }
            }
            n => println!("{n:?}"),
        }
    }
}
