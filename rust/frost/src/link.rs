//! A computer and a phone in one network talking to each other, with nobody in between.
//!
//! The phone listens while Frost is on its screen; the computer looks for it and calls. Everything after the
//! first meeting is sealed with a key only the two have. At that meeting both show the same six digits, made of
//! both sides' keys: somebody sitting in the middle would make them differ. `docs/link.md` has the details.
use aes_gcm::{Aes256Gcm, KeyInit, aead::Aead};
use hmac::{Hmac, Mac};
use p256::{EncodedPoint, PublicKey, ecdh::EphemeralSecret, elliptic_curve::sec1::ToEncodedPoint};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::{
    io::{Read, Write}, net::{IpAddr, Ipv4Addr, Shutdown, SocketAddr, TcpListener, TcpStream, UdpSocket},
    sync::{Arc, Mutex, atomic::{AtomicBool, Ordering}, mpsc::{Receiver, RecvTimeoutError, Sender, channel}}, thread, time::{Duration, Instant},
};

pub const PORT: u16 = 47815;
/// Nothing that is said is longer.
const MOST: usize = 4 << 20;
const SOON: Duration = Duration::from_secs(5);

/// The other device, once the two have met.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Peer { pub id: String, pub name: String, pub key: String, #[serde(default)] pub addr: Option<SocketAddr> }
/// A device that waits to be met.
#[derive(Clone, Debug, PartialEq)]
pub struct Found { pub id: String, pub name: String, pub addr: SocketAddr }
#[derive(Clone, Debug)]
pub struct Me { pub id: String, pub name: String }

#[derive(Debug)]
pub enum Order {
    /// Whom to keep in touch with.
    Peer(Option<Peer>),
    /// A computer looks for phones that wait; a phone waits.
    Look(bool),
    Pair(Found),
    /// Whether the digits are the same.
    Answer(bool),
    Send(Value),
}
#[derive(Debug, PartialEq)]
pub enum News { Found(Vec<Found>), Code { name: String, code: String }, Paired(Peer), NotPaired, Up { addr: SocketAddr }, Down, Msg(Value) }

pub struct Line { tx: Sender<In>, rx: Receiver<News>, stop: Arc<AtomicBool> }
impl Line {
    pub fn order(&self, o: Order) { let _ = self.tx.send(In::Order(o)); }
    pub fn news(&self) -> Option<News> { self.rx.try_recv().ok() }
}
impl Drop for Line { fn drop(&mut self) { self.stop.store(true, Ordering::Relaxed); let _ = self.tx.send(In::Stop); } }

enum In { Order(Order), Frame(u64, Vec<u8>), Gone(u64), Guest(TcpStream), Stop }
pub type Wake = Arc<dyn Fn() + Send + Sync>;

// -------------------------------------------------------------------- secrets

fn mac(key: &[u8], parts: &[&[u8]]) -> [u8; 32] {
    let mut m = <Hmac<Sha256> as Mac>::new_from_slice(key).expect("any length will do");
    for p in parts { m.update(p); }
    m.finalize().into_bytes().into()
}
fn same(a: &[u8], b: &[u8]) -> bool { a.len() == b.len() && a.iter().zip(b).fold(0, |s, (x, y)| s | (x ^ y)) == 0 }
pub fn hex(b: &[u8]) -> String { b.iter().map(|x| format!("{x:02x}")).collect() }
pub fn unhex(s: &str) -> Option<Vec<u8>> {
    if !s.len().is_multiple_of(2) || !s.is_ascii() { return None; }
    (0..s.len() / 2).map(|i| u8::from_str_radix(&s[2 * i..2 * i + 2], 16).ok()).collect()
}
pub fn random<const N: usize>() -> [u8; N] { let mut b = [0; N]; getrandom::fill(&mut b).expect("the system gives random numbers"); b }
/// What a stranger calls itself, fit to be shown.
fn tidy(s: &str) -> String { let s: String = s.chars().filter(|c| !c.is_control()).take(40).collect(); if s.trim().is_empty() { "?".into() } else { s } }

/// What both sides saw at the meeting, in one number.
fn transcript(parts: &[&[u8]]) -> [u8; 32] {
    let mut h = Sha256::new();
    for p in parts { h.update((p.len() as u32).to_be_bytes()); h.update(p); }
    h.finalize().into()
}
fn digits(t: &[u8]) -> String { let m = mac(t, &[b"code"]); format!("{:06}", u32::from_be_bytes([m[0], m[1], m[2], m[3]]) % 1_000_000) }

/// Seals what goes out and opens what comes in; every frame has its own number, so none can be left out or repeated.
struct Seal { out: Aes256Gcm, inn: Aes256Gcm, sent: u64, got: u64 }
impl Seal {
    fn new(key: &[u8], pc: bool, na: &[u8], nb: &[u8]) -> Seal {
        let k = |who: &[u8]| Aes256Gcm::new(&mac(key, &[who, na, nb]).into());
        let (a, b) = (k(b"pc"), k(b"phone"));
        if pc { Seal { out: a, inn: b, sent: 0, got: 0 } } else { Seal { out: b, inn: a, sent: 0, got: 0 } }
    }
    fn nonce(n: u64) -> [u8; 12] { let mut b = [0; 12]; b[4..].copy_from_slice(&n.to_be_bytes()); b }
    fn close(&mut self, m: &[u8]) -> Option<Vec<u8>> { self.sent += 1; self.out.encrypt(&Self::nonce(self.sent - 1).into(), m).ok() }
    fn open(&mut self, m: &[u8]) -> Option<Vec<u8>> { let v = self.inn.decrypt(&Self::nonce(self.got).into(), m).ok()?; self.got += 1; Some(v) }
}

// -------------------------------------------------------------------- frames

fn put(s: &mut TcpStream, m: &[u8]) -> Option<()> { let mut b = (m.len() as u32).to_be_bytes().to_vec(); b.extend_from_slice(m); s.write_all(&b).ok() }
fn take(s: &mut TcpStream, most: usize) -> Option<Vec<u8>> {
    let mut n = [0; 4];
    s.read_exact(&mut n).ok()?;
    let n = u32::from_be_bytes(n) as usize;
    if n == 0 || n > most { return None; }
    let mut b = vec![0; n];
    s.read_exact(&mut b).ok()?;
    Some(b)
}
fn say(s: &mut TcpStream, v: Value) -> Option<()> { put(s, v.to_string().as_bytes()) }
fn hear(s: &mut TcpStream) -> Option<Value> { serde_json::from_slice(&take(s, 4096)?).ok() }
fn field<'a>(v: &'a Value, k: &str) -> Option<&'a str> { v.get(k)?.as_str() }
fn bytes(v: &Value, k: &str) -> Option<Vec<u8>> { unhex(field(v, k)?) }

// -------------------------------------------------------------------- the one who works

struct Talk { no: u64, s: TcpStream, seal: Seal, heard: Instant, said: Instant, live: bool }
struct Meeting { talk: Talk, peer: Peer, mine: bool, theirs: bool, until: Instant }
/// What the part that answers strangers' questions needs to know.
#[derive(Default)]
struct Door { open: bool, key: Option<Vec<u8>>, port: u16 }

struct Work {
    pc: bool, port: u16, me: Me, tx: Sender<In>, news: Sender<News>, wake: Wake, door: Arc<Mutex<Door>>,
    peer: Option<Peer>, look: bool, talk: Option<Talk>, /// Called, but hasn't shown yet that it is the right one.
    caller: Option<Talk>, meeting: Option<Meeting>, no: u64, next: Instant, tries: u32, found: Vec<(Found, Instant)>,
}

/// The computer's side.
pub fn call(me: Me, port: u16, wake: Wake) -> Line { begin(true, me, port, wake) }
/// The phone's side.
pub fn serve(me: Me, port: u16, wake: Wake) -> Line { begin(false, me, port, wake) }

fn begin(pc: bool, me: Me, port: u16, wake: Wake) -> Line {
    let ((tx, orders), (news, rx)) = (channel(), channel());
    let stop = Arc::new(AtomicBool::new(false));
    let door = Arc::new(Mutex::new(Door::default()));
    if !pc { listen(&me, port, &tx, &door, &stop); }
    let mut w = Work { pc, port, me, tx: tx.clone(), news, wake, door, peer: None, look: false, talk: None, caller: None, meeting: None, no: 0, next: Instant::now(), tries: 0, found: vec![] };
    thread::spawn(move || w.run(orders));
    Line { tx, rx, stop }
}

fn listen(me: &Me, port: u16, tx: &Sender<In>, door: &Arc<Mutex<Door>>, stop: &Arc<AtomicBool>) {
    let Ok(l) = TcpListener::bind((Ipv4Addr::UNSPECIFIED, port)).or_else(|_| TcpListener::bind((Ipv4Addr::UNSPECIFIED, 0))) else { return };
    if let (Ok(mut d), Ok(a)) = (door.lock(), l.local_addr()) { d.port = a.port(); }
    let _ = l.set_nonblocking(true);
    let (t, st) = (tx.clone(), stop.clone());
    thread::spawn(move || while !st.load(Ordering::Relaxed) {
        match l.accept() { Ok((s, _)) => { let _ = s.set_nonblocking(false); if t.send(In::Guest(s)).is_err() { return; } } Err(_) => thread::sleep(Duration::from_millis(120)) }
    });
    let (me, door, st) = (me.clone(), door.clone(), stop.clone());
    thread::spawn(move || {
        // the one from a moment ago may not have let go of the port yet
        let u = loop {
            if st.load(Ordering::Relaxed) { return; }
            match UdpSocket::bind((Ipv4Addr::UNSPECIFIED, port)) { Ok(u) => break u, Err(_) => thread::sleep(Duration::from_millis(200)) }
        };
        let _ = u.set_read_timeout(Some(Duration::from_millis(500)));
        let mut b = [0; 1024];
        while !st.load(Ordering::Relaxed) {
            let Ok((n, from)) = u.recv_from(&mut b) else { continue };
            let Ok(v) = serde_json::from_slice::<Value>(&b[..n]) else { continue };
            let d = door.lock().unwrap_or_else(|e| e.into_inner());
            if let Some(a) = answer(&v, &me, &d) { let _ = u.send_to(a.to_string().as_bytes(), from); }
        }
    });
}
/// Strangers hear nothing, unless the phone was just told to wait for a computer.
fn answer(v: &Value, me: &Me, d: &Door) -> Option<Value> {
    if v.get("frost")? != 1 { return None; }
    match field(v, "ask")? {
        "pair" if d.open => Some(json!({ "frost": 1, "id": me.id, "name": me.name, "port": d.port })),
        "hello" => {
            let (key, n) = (d.key.as_ref()?, field(v, "n")?);
            if !same(&mac(key, &[b"find", n.as_bytes()])[..16], &bytes(v, "tag")?) { return None; }
            Some(json!({ "frost": 1, "n": n, "port": d.port, "tag": hex(&mac(key, &[b"here", n.as_bytes(), d.port.to_string().as_bytes()])[..16]) }))
        }
        _ => None,
    }
}

impl Work {
    fn tell(&self, n: News) { let _ = self.news.send(n); (self.wake)(); }

    fn run(&mut self, rx: Receiver<In>) {
        loop {
            let now = Instant::now();
            let mut until = now + Duration::from_secs(600);
            if self.pc && self.meeting.is_none() && (self.look || self.peer.is_some() && self.talk.is_none()) { until = self.next; }
            if self.talk.is_some() { until = until.min(now + SOON); }
            if let Some(m) = &self.meeting { until = until.min(m.until); }
            match rx.recv_timeout(until.saturating_duration_since(now)) {
                Ok(In::Stop) | Err(RecvTimeoutError::Disconnected) => { self.hang_up(false); if let Some(m) = self.meeting.take() { let _ = m.talk.s.shutdown(Shutdown::Both); } return; }
                Ok(In::Order(o)) => self.order(o),
                Ok(In::Frame(no, m)) => self.frame(no, &m),
                Ok(In::Gone(no)) => {
                    if self.talk.as_ref().is_some_and(|t| t.no == no) { self.hang_up(true); }
                    if self.meeting.as_ref().is_some_and(|m| m.talk.no == no) { self.part(); }
                }
                Ok(In::Guest(s)) => if self.guest(s).is_none() { continue },
                Err(RecvTimeoutError::Timeout) => {}
            }
            self.time();
        }
    }

    fn time(&mut self) {
        let now = Instant::now();
        if let Some(t) = &self.talk {
            if now - t.heard > Duration::from_secs(50) { self.hang_up(true); }
            else if now - t.said > Duration::from_secs(18) { self.send(&json!({ "k": "ping" })); }
        }
        if self.meeting.as_ref().is_some_and(|m| m.until <= now) { self.part(); }
        if !self.pc || self.meeting.is_some() || now < self.next { return; }
        if self.look { self.look_around(); self.next = Instant::now() + Duration::from_millis(900); }
        else if self.peer.is_some() && self.talk.is_none() {
            self.tries += 1;
            if let Some(a) = self.find() { let _ = self.hello(a); }
            self.next = Instant::now() + Duration::from_secs(if self.tries < 30 { 4 } else { 8 });
        }
    }

    fn order(&mut self, o: Order) {
        match o {
            Order::Peer(p) => {
                self.hang_up(false);
                if let Ok(mut d) = self.door.lock() { d.key = p.as_ref().and_then(|p| unhex(&p.key)); }
                self.peer = p;
                (self.tries, self.next) = (0, Instant::now());
            }
            Order::Look(on) => {
                self.look = on;
                self.found.clear();
                if let Ok(mut d) = self.door.lock() { d.open = on; }
                (self.tries, self.next) = (0, Instant::now());
                if !on && self.meeting.is_some() { self.part(); }
            }
            Order::Pair(f) => if self.meet(&f).is_none() { self.tell(News::NotPaired); },
            Order::Answer(yes) => {
                let Some(m) = &mut self.meeting else { return };
                m.talk.say(&json!({ "k": if yes { "yes" } else { "no" } }));
                if !yes { self.part(); return; }
                m.mine = true;
                self.agreed();
            }
            Order::Send(v) => self.send(&v),
        }
    }
    fn send(&mut self, v: &Value) { if self.talk.as_mut().is_some_and(|t| t.live && t.say(v).is_none()) { self.hang_up(true); } }
    fn hang_up(&mut self, tell: bool) {
        let Some(t) = self.talk.take() else { return };
        let _ = t.s.shutdown(Shutdown::Both);
        (self.tries, self.next) = (0, Instant::now() + Duration::from_secs(1));
        if tell && t.live { self.tell(News::Down); }
    }
    /// The meeting came to nothing.
    fn part(&mut self) { if let Some(m) = self.meeting.take() { let _ = m.talk.s.shutdown(Shutdown::Both); self.tell(News::NotPaired); } }
    fn agreed(&mut self) {
        if !self.meeting.as_ref().is_some_and(|m| m.mine && m.theirs) { return; }
        let m = self.meeting.take().unwrap();
        // the computer calls anew; the phone lets its last word get there first
        if self.pc { let _ = m.talk.s.shutdown(Shutdown::Both); }
        self.look = false;
        if let Ok(mut d) = self.door.lock() { d.open = false; }
        self.order(Order::Peer(Some(m.peer.clone())));
        self.next = Instant::now() + Duration::from_millis(600);
        self.tell(News::Paired(m.peer));
    }

    fn frame(&mut self, no: u64, m: &[u8]) {
        if let Some(x) = self.meeting.as_mut().filter(|x| x.talk.no == no) {
            match x.talk.seal.open(m).and_then(|b| serde_json::from_slice::<Value>(&b).ok()).as_ref().and_then(|v| field(v, "k")) {
                Some("yes") => { x.theirs = true; self.agreed(); }
                _ => self.part(),
            }
            return;
        }
        if let Some(c) = self.caller.as_mut().filter(|c| c.no == no) {
            // only the right one can say something that opens
            let Some(_) = c.seal.open(m) else { let _ = c.s.shutdown(Shutdown::Both); self.caller = None; return };
            self.hang_up(true);
            self.talk = self.caller.take();
            self.alive();
            return;
        }
        let Some(t) = self.talk.as_mut().filter(|t| t.no == no) else { return };
        let Some(v) = t.seal.open(m).and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else { self.hang_up(true); return };
        t.heard = Instant::now();
        self.alive();
        if !matches!(field(&v, "k"), None | Some("ping")) { self.tell(News::Msg(v)); }
    }

    fn alive(&mut self) {
        let Some(t) = self.talk.as_mut().filter(|t| !t.live) else { return };
        (t.live, t.heard) = (true, Instant::now());
        if let Ok(addr) = t.s.peer_addr() { self.tell(News::Up { addr }); }
    }

    /// From here on a thread of its own reads what comes.
    fn talk(&mut self, s: TcpStream, seal: Seal) -> Option<Talk> {
        self.no += 1;
        let (no, tx, mut r) = (self.no, self.tx.clone(), s.try_clone().ok()?);
        s.set_read_timeout(None).ok()?;
        thread::spawn(move || { while let Some(m) = take(&mut r, MOST) { if tx.send(In::Frame(no, m)).is_err() { return; } } let _ = tx.send(In::Gone(no)); });
        Some(Talk { no, s, seal, heard: Instant::now(), said: Instant::now(), live: false })
    }

    // ---------------------------------------------------------------- the computer

    fn dial(a: SocketAddr) -> Option<TcpStream> {
        let s = TcpStream::connect_timeout(&a, Duration::from_secs(3)).ok()?;
        patience(&s)?;
        Some(s)
    }
    fn hello(&mut self, a: SocketAddr) -> Option<()> {
        let key = unhex(&self.peer.as_ref()?.key)?;
        let mut s = Self::dial(a)?;
        let na = random::<16>();
        say(&mut s, json!({ "k": "hello", "n": hex(&na) }))?;
        let nb = bytes(&hear(&mut s)?, "n")?;
        let mut t = self.talk(s, Seal::new(&key, true, &na, &nb))?;
        t.say(&json!({ "k": "ping" }))?;
        self.talk = Some(t);
        Some(())
    }
    fn meet(&mut self, f: &Found) -> Option<()> {
        let mut s = Self::dial(f.addr)?;
        let secret = EphemeralSecret::random(&mut Dice);
        let (pa, na) = (secret.public_key().to_encoded_point(false).as_bytes().to_vec(), random::<16>());
        say(&mut s, json!({ "k": "pair", "commit": hex(&Sha256::new().chain_update(&pa).chain_update(na).finalize()), "id": self.me.id, "name": self.me.name }))?;
        let b = hear(&mut s)?;
        let (pb, nb, id, name) = (bytes(&b, "pk")?, bytes(&b, "n")?, field(&b, "id")?, field(&b, "name")?);
        say(&mut s, json!({ "pk": hex(&pa), "n": hex(&na) }))?;
        let t = transcript(&[b"frost link 1", &pa, &pb, &na, &nb, self.me.id.as_bytes(), self.me.name.as_bytes(), id.as_bytes(), name.as_bytes()]);
        self.shown(s, &secret, &pb, &t, &na, &nb, id, name)
    }
    #[allow(clippy::too_many_arguments)]
    fn shown(&mut self, s: TcpStream, secret: &EphemeralSecret, theirs: &[u8], t: &[u8], na: &[u8], nb: &[u8], id: &str, name: &str) -> Option<()> {
        let public = PublicKey::from_sec1_bytes(EncodedPoint::from_bytes(theirs).ok()?.as_bytes()).ok()?;
        let key = mac(t, &[secret.diffie_hellman(&public).raw_secret_bytes(), b"key"]);
        let peer = Peer { id: id.into(), name: tidy(name), key: hex(&key), addr: None };
        let talk = self.talk(s, Seal::new(&key, self.pc, na, nb))?;
        self.tell(News::Code { name: peer.name.clone(), code: digits(t) });
        self.meeting = Some(Meeting { talk, peer, mine: false, theirs: false, until: Instant::now() + Duration::from_secs(90) });
        Some(())
    }

    /// Asks everybody around at once; `each` says whether to go on listening.
    fn ask(&self, q: &Value, sweep: bool, wait: u64, mut each: impl FnMut(&Value, SocketAddr) -> bool) {
        let Ok(u) = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, 0)) else { return };
        let _ = u.set_broadcast(true);
        let q = q.to_string();
        let mut to = vec![Ipv4Addr::BROADCAST, Ipv4Addr::LOCALHOST];
        if let Some(IpAddr::V4(a)) = self.peer.as_ref().and_then(|p| p.addr).map(|a| a.ip()) { to.insert(0, a); }
        for i in if_addrs::get_if_addrs().unwrap_or_default() {
            let if_addrs::IfAddr::V4(v) = i.addr else { continue };
            if !v.ip.is_private() { continue; }
            if let Some(b) = v.broadcast { to.push(b); }
            let [a, b, c, me] = v.ip.octets();
            to.push(Ipv4Addr::new(a, b, c, 255));
            // some networks swallow what is said to all
            if sweep { to.extend((1..255).filter(|d| *d != me).map(|d| Ipv4Addr::new(a, b, c, d))); }
        }
        to.dedup();
        for a in to { let _ = u.send_to(q.as_bytes(), (a, self.port)); }
        let end = Instant::now() + Duration::from_millis(wait);
        let mut b = [0; 1024];
        while let Some(left) = end.checked_duration_since(Instant::now()).filter(|d| !d.is_zero()) {
            let _ = u.set_read_timeout(Some(left));
            // (Windows tells here that nobody lives at some address)
            let Ok((n, from)) = u.recv_from(&mut b) else { thread::sleep(Duration::from_millis(1)); continue };
            let Ok(v) = serde_json::from_slice::<Value>(&b[..n]) else { continue };
            let Some(port) = v.get("port").and_then(Value::as_u64).and_then(|p| u16::try_from(p).ok()) else { continue };
            if !each(&v, SocketAddr::new(from.ip(), port)) { return; }
        }
    }
    fn find(&self) -> Option<SocketAddr> {
        let key = unhex(&self.peer.as_ref()?.key)?;
        let n = hex(&random::<16>());
        let q = json!({ "frost": 1, "ask": "hello", "n": n, "tag": hex(&mac(&key, &[b"find", n.as_bytes()])[..16]) });
        let mut at = None;
        self.ask(&q, self.tries == 2 || self.tries.is_multiple_of(30), 600, |v, a| {
            let ok = field(v, "n") == Some(&n) && bytes(v, "tag").is_some_and(|t| same(&t, &mac(&key, &[b"here", n.as_bytes(), a.port().to_string().as_bytes()])[..16]));
            if ok { at = Some(a); }
            !ok
        });
        at
    }
    fn look_around(&mut self) {
        self.tries += 1;
        let mut seen = vec![];
        self.ask(&json!({ "frost": 1, "ask": "pair" }), self.tries % 5 == 2, 500, |v, addr| {
            if let (Some(id), Some(name)) = (field(v, "id"), field(v, "name")) { seen.push(Found { id: id.chars().take(64).collect(), name: tidy(name), addr }); }
            seen.len() < 20
        });
        let was: Vec<Found> = self.found.iter().map(|f| f.0.clone()).collect();
        let now = Instant::now();
        for f in seen { match self.found.iter_mut().find(|x| x.0.id == f.id) { Some(x) => { x.1 = now; if !x.0.addr.ip().is_loopback() && f.addr.ip().is_loopback() { continue; } x.0 = f; } None => self.found.push((f, now)) } }
        self.found.retain(|f| now - f.1 < Duration::from_secs(5));
        let is: Vec<Found> = self.found.iter().map(|f| f.0.clone()).collect();
        if is != was { self.tell(News::Found(is)); }
    }

    // ---------------------------------------------------------------- the phone

    fn guest(&mut self, mut s: TcpStream) -> Option<()> {
        patience(&s)?;
        let v = hear(&mut s)?;
        match field(&v, "k")? {
            "hello" => {
                let key = unhex(&self.peer.as_ref()?.key)?;
                let (na, nb) = (bytes(&v, "n")?, random::<16>());
                say(&mut s, json!({ "n": hex(&nb) }))?;
                let mut t = self.talk(s, Seal::new(&key, false, &na, &nb))?;
                t.say(&json!({ "k": "ping" }))?;
                if let Some(c) = self.caller.replace(t) { let _ = c.s.shutdown(Shutdown::Both); }
            }
            "pair" if self.look && self.meeting.is_none() => {
                let (commit, id, name) = (bytes(&v, "commit")?, field(&v, "id")?, field(&v, "name")?);
                let secret = EphemeralSecret::random(&mut Dice);
                let (pb, nb) = (secret.public_key().to_encoded_point(false).as_bytes().to_vec(), random::<16>());
                say(&mut s, json!({ "pk": hex(&pb), "n": hex(&nb), "id": self.me.id, "name": self.me.name }))?;
                let r = hear(&mut s)?;
                let (pa, na) = (bytes(&r, "pk")?, bytes(&r, "n")?);
                // it had to choose its key before it saw ours
                if !same(&commit, &Sha256::new().chain_update(&pa).chain_update(&na).finalize()) { return None; }
                let t = transcript(&[b"frost link 1", &pa, &pb, &na, &nb, id.as_bytes(), name.as_bytes(), self.me.id.as_bytes(), self.me.name.as_bytes()]);
                self.shown(s, &secret, &pa, &t, &na, &nb, id, name)?;
            }
            _ => return None,
        }
        Some(())
    }
}
impl Talk {
    fn say(&mut self, v: &Value) -> Option<()> { self.said = Instant::now(); let m = self.seal.close(v.to_string().as_bytes())?; put(&mut self.s, &m) }
}
fn patience(s: &TcpStream) -> Option<()> { let _ = s.set_nodelay(true); s.set_read_timeout(Some(SOON)).ok()?; s.set_write_timeout(Some(Duration::from_secs(8))).ok() }

/// The system's random numbers, for the curve.
struct Dice;
impl p256::elliptic_curve::rand_core::RngCore for Dice {
    fn next_u32(&mut self) -> u32 { u32::from_le_bytes(random()) }
    fn next_u64(&mut self) -> u64 { u64::from_le_bytes(random()) }
    fn fill_bytes(&mut self, b: &mut [u8]) { getrandom::fill(b).expect("the system gives random numbers"); }
    fn try_fill_bytes(&mut self, b: &mut [u8]) -> Result<(), p256::elliptic_curve::rand_core::Error> { self.fill_bytes(b); Ok(()) }
}
impl p256::elliptic_curve::rand_core::CryptoRng for Dice {}

#[cfg(test)]
mod tests {
    use super::*;
    fn wait(l: &Line, want: impl Fn(&News) -> bool) -> News {
        let end = Instant::now() + Duration::from_secs(25);
        while Instant::now() < end { match l.news() { Some(n) if want(&n) => return n, Some(_) => {} None => thread::sleep(Duration::from_millis(5)) } }
        panic!("no news");
    }
    fn two(port: u16) -> (Line, Line) {
        let w: Wake = Arc::new(|| {});
        (call(Me { id: "a1".into(), name: "PC".into() }, port, w.clone()), serve(Me { id: "b2".into(), name: "Telefon".into() }, port, w))
    }
    fn code(l: &Line) -> String { match wait(l, |n| matches!(n, News::Code { .. })) { News::Code { code, .. } => code, _ => unreachable!() } }
    fn meet(pc: &Line, phone: &Line) -> (Peer, Peer) {
        phone.order(Order::Look(true)); pc.order(Order::Look(true));
        let News::Found(f) = wait(pc, |n| matches!(n, News::Found(f) if !f.is_empty())) else { unreachable!() };
        assert_eq!(f[0].name, "Telefon");
        pc.order(Order::Pair(f[0].clone()));
        let (a, b) = (code(pc), code(phone));
        assert_eq!(a, b); assert_eq!(a.len(), 6);
        phone.order(Order::Answer(true)); pc.order(Order::Answer(true));
        let p = |l| match wait(l, |n| matches!(n, News::Paired(_))) { News::Paired(p) => p, _ => unreachable!() };
        (p(pc), p(phone))
    }

    #[test]
    fn meets_and_talks() {
        let (pc, phone) = two(47901);
        let (a, b) = meet(&pc, &phone);
        assert_eq!(a.key, b.key); assert_eq!((a.name.as_str(), b.name.as_str()), ("Telefon", "PC"));
        wait(&pc, |n| matches!(n, News::Up { .. })); wait(&phone, |n| matches!(n, News::Up { .. }));
        let long = "ż".repeat(400_000);
        pc.order(Order::Send(json!({ "k": "text", "text": long })));
        assert!(matches!(wait(&phone, |n| matches!(n, News::Msg(_))), News::Msg(v) if v["text"] == long));
        phone.order(Order::Send(json!({ "k": "tabs" })));
        assert_eq!(wait(&pc, |n| matches!(n, News::Msg(_))), News::Msg(json!({ "k": "tabs" })));
        // the phone goes away and comes back
        drop(phone);
        wait(&pc, |n| *n == News::Down);
        thread::sleep(Duration::from_millis(600));
        let phone = serve(Me { id: "b2".into(), name: "Telefon".into() }, 47901, Arc::new(|| {}));
        phone.order(Order::Peer(Some(b)));
        wait(&pc, |n| matches!(n, News::Up { .. }));
    }
    #[test]
    fn a_no_is_a_no() {
        let (pc, phone) = two(47902);
        phone.order(Order::Look(true)); pc.order(Order::Look(true));
        let News::Found(f) = wait(&pc, |n| matches!(n, News::Found(f) if !f.is_empty())) else { unreachable!() };
        pc.order(Order::Pair(f[0].clone()));
        code(&pc); code(&phone);
        phone.order(Order::Answer(true)); pc.order(Order::Answer(false));
        wait(&pc, |n| *n == News::NotPaired); wait(&phone, |n| *n == News::NotPaired);
    }
    #[test]
    fn strangers_learn_nothing() {
        let me = Me { id: "b2".into(), name: "Telefon".into() };
        let d = Door { open: false, key: Some(vec![7; 32]), port: 5 };
        assert_eq!(answer(&json!({ "frost": 1, "ask": "pair" }), &me, &d), None);
        let ask = |key: &[u8]| json!({ "frost": 1, "ask": "hello", "n": "ab", "tag": hex(&mac(key, &[b"find", b"ab"])[..16]) });
        assert_eq!(answer(&ask(&[8; 32]), &me, &d), None);
        assert!(answer(&ask(&[7; 32]), &me, &d).is_some());
        // a caller with another key gets a line that never comes alive
        let (pc, phone) = two(47903);
        let p = |k: &str| Some(Peer { id: "x".into(), name: "x".into(), key: k.repeat(32), addr: None });
        phone.order(Order::Peer(p("07")));
        thread::sleep(Duration::from_millis(100));
        let mut s = TcpStream::connect(("127.0.0.1", 47903)).unwrap();
        say(&mut s, json!({ "k": "hello", "n": "00" })).unwrap();
        hear(&mut s).unwrap();
        put(&mut s, &[1; 40]).unwrap();
        thread::sleep(Duration::from_millis(200));
        assert_eq!(phone.news(), None);
        drop(pc);
    }
    #[test]
    fn a_frame_is_taken_once() {
        let (mut a, mut b) = (Seal::new(&[1; 32], true, b"x", b"y"), Seal::new(&[1; 32], false, b"x", b"y"));
        let m = a.close(b"hej").unwrap();
        assert_eq!(b.open(&m).unwrap(), b"hej");
        assert_eq!(b.open(&m), None);
        assert_eq!(a.open(&m), None);
    }
    /// The Kotlin side has the same numbers in its test.
    #[test]
    fn numbers_for_the_other_side() {
        let t = transcript(&[b"frost link 1", b"ab", "ż".as_bytes()]);
        println!("{} {} {}", hex(&t), digits(&t), hex(&Seal::new(&[1; 32], true, b"x", b"y").close(b"hej").unwrap()));
        assert_eq!(hex(&mac(&[1; 32], &[b"find", b"ab"])[..4]).len(), 8);
    }
}
