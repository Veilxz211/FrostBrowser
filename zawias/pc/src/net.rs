//! Rozmowa z telefonem według PROTOKOL.md.
use crate::app::App;
use crate::state::State;
use base64::Engine;
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpListener, TcpStream, UdpSocket};
use std::sync::Arc;
use std::time::Duration;

pub const PORT: u16 = 48653;
pub const PC_PORT: u16 = 48654;

/// Własny adres w sieci domowej. Nic nie wysyła, system tylko wybiera kartę.
pub fn own_ip() -> Option<Ipv4Addr> {
    let u = UdpSocket::bind("0.0.0.0:0").ok()?;
    u.connect("192.0.2.1:9").ok()?;
    match u.local_addr().ok()?.ip() {
        IpAddr::V4(a) if !a.is_unspecified() => Some(a),
        _ => None,
    }
}

pub fn local(ip: IpAddr) -> bool {
    matches!(ip, IpAddr::V4(a) if a.is_private() || a.is_loopback() || a.is_link_local())
}

struct Phone {
    out: TcpStream,
    input: BufReader<TcpStream>,
}

impl Phone {
    fn open(ip: Ipv4Addr, port: u16, ms: u64) -> Option<Phone> {
        let out = TcpStream::connect_timeout(&SocketAddr::from((ip, port)), Duration::from_millis(ms)).ok()?;
        out.set_read_timeout(Some(Duration::from_secs(8))).ok()?;
        out.set_write_timeout(Some(Duration::from_secs(8))).ok()?;
        let input = BufReader::new(out.try_clone().ok()?);
        Some(Phone { out, input })
    }

    fn ask(&mut self, m: Value) -> Option<Value> {
        self.out.write_all(format!("{m}\n").as_bytes()).ok()?;
        let mut line = String::new();
        (&mut self.input).take(64 * 1024).read_line(&mut line).ok()?;
        serde_json::from_str(&line).ok()
    }

    fn ok(&mut self, m: Value) -> bool {
        self.ask(m).is_some_and(|a| a["ok"] == true)
    }
}

#[derive(Debug, PartialEq, Clone, Copy)]
pub enum Sync {
    Done,
    Lost,
    Unpaired,
}

/// Jedno połączenie: przedstawia się i oddaje wszystko, co czeka. Druga wartość: telefon czeka na komputer.
pub fn sync(app: &App, ip: Ipv4Addr, port: u16) -> (Sync, bool) {
    let s: State = app.state();
    let Some(mut p) = Phone::open(ip, port, 1500) else { return (Sync::Lost, false) };
    let hello = json!({"v":1,"type":"hello","device":s.device,"kind":"pc","name":app.os.name(),"token":s.token,"now":app.now(),"mac":app.os.mac(own_ip())});
    let Some(a) = p.ask(hello) else { return (Sync::Lost, false) };
    if a["ok"] != true {
        return (if a["error"] == "unpaired" { Sync::Unpaired } else { Sync::Lost }, false);
    }
    let waiting = a["waiting"] == "pc";
    app.change(|s| {
        s.token = a["token"].as_str().unwrap_or_default().into();
        s.phone_name = a["phone"].as_str().unwrap_or("telefon").into();
        s.phone_ip = ip.to_string();
    });
    for id in &s.cancelled {
        if !p.ok(json!({"type":"cancel","session":id})) {
            return (Sync::Lost, waiting);
        }
        app.change(|s| s.cancelled.retain(|x| x != id));
    }
    for q in &s.queue {
        let games: Vec<Value> = q.games.iter().map(|g| {
            let mut v = json!({"id":format!("steam-{}", g.id),"name":g.name,"seconds":g.seconds});
            if let Some(b) = app.os.cover(&g.id) {
                v["iconType"] = "image".into();
                v["icon"] = base64::engine::general_purpose::STANDARD.encode(b).into();
            }
            v
        }).collect();
        if !p.ok(json!({"type":"end","session":q.id,"started":q.started,"ended":q.ended,"exact":true,"games":games})) {
            return (Sync::Lost, waiting);
        }
        app.change(|s| s.queue.retain(|x| x.id != q.id));
    }
    if let Some(c) = s.current.as_ref().filter(|_| !s.current_sent) {
        if !p.ok(json!({"type":"start","session":c.id,"started":c.started})) {
            return (Sync::Lost, waiting);
        }
        app.change(|s| s.current_sent = s.current.as_ref().is_some_and(|x| x.id == c.id));
    }
    (Sync::Done, waiting)
}

/// Szuka telefonu: pytanie do wszystkich, a gdy router je zjada, każdy adres po kolei.
pub fn find_phone() -> Vec<Ipv4Addr> {
    let Some(own) = own_ip() else { return vec![] };
    let mut found = vec![];
    if let Ok(u) = UdpSocket::bind((own, 0)) {
        let _ = u.set_broadcast(true);
        let _ = u.set_read_timeout(Some(Duration::from_millis(900)));
        let o = own.octets();
        for a in [Ipv4Addr::BROADCAST, Ipv4Addr::new(o[0], o[1], o[2], 255)] {
            let _ = u.send_to(b"ZAWIAS1 ?phone", (a, PORT));
        }
        let mut b = [0u8; 256];
        while let Ok((n, from)) = u.recv_from(&mut b) {
            if let (true, IpAddr::V4(a)) = (b[..n].starts_with(b"ZAWIAS1 phone"), from.ip()) {
                if !found.contains(&a) { found.push(a) }
                break;
            }
        }
    }
    if !found.is_empty() || !own.is_private() {
        return found;
    }
    let o = own.octets();
    let hosts: Vec<u8> = (1..255).filter(|&n| n != o[3]).collect();
    std::thread::scope(|t| {
        let jobs: Vec<_> = hosts.chunks(8).map(|part| t.spawn(move || {
            part.iter().map(|&n| Ipv4Addr::new(o[0], o[1], o[2], n))
                .filter(|&a| TcpStream::connect_timeout(&SocketAddr::from((a, PORT)), Duration::from_millis(350)).is_ok()).collect::<Vec<_>>()
        })).collect();
        jobs.into_iter().flat_map(|j| j.join().unwrap_or_default()).collect()
    })
}

/// Odpowiada na szukanie i łapie wołanie telefonu, który właśnie na coś czeka.
pub fn listen_udp(app: Arc<App>) {
    loop {
        if let Ok(u) = bind_udp() {
            let mut b = [0u8; 256];
            while let Ok((n, from)) = u.recv_from(&mut b) {
                if !local(from.ip()) { continue }
                let text = String::from_utf8_lossy(&b[..n]);
                if text.trim() == "ZAWIAS1 ?pc" {
                    let _ = u.send_to(format!("ZAWIAS1 pc {}", app.os.name()).as_bytes(), from);
                } else if text.starts_with("ZAWIAS1 phone") {
                    if let IpAddr::V4(a) = from.ip() { app.phone_calls(a) }
                }
            }
        }
        std::thread::sleep(Duration::from_secs(5));
    }
}

fn bind_udp() -> std::io::Result<UdpSocket> {
    let s = socket2::Socket::new(socket2::Domain::IPV4, socket2::Type::DGRAM, None)?;
    s.set_reuse_address(true)?;
    s.bind(&SocketAddr::from((Ipv4Addr::UNSPECIFIED, PORT)).into())?;
    Ok(s.into())
}

/// Polecenie „otwórz launcher” z telefonu.
pub fn listen_tcp(app: Arc<App>, port: u16) {
    loop {
        if let Ok(l) = TcpListener::bind((Ipv4Addr::UNSPECIFIED, port)) {
            for c in l.incoming().flatten() {
                let app = app.clone();
                std::thread::spawn(move || serve(&app, c));
            }
        }
        std::thread::sleep(Duration::from_secs(5));
    }
}

fn serve(app: &App, mut c: TcpStream) -> Option<()> {
    if !local(c.peer_addr().ok()?.ip()) { return None }
    c.set_read_timeout(Some(Duration::from_secs(5))).ok()?;
    let mut line = String::new();
    BufReader::new(c.try_clone().ok()?).take(4096).read_line(&mut line).ok()?;
    let m: Value = serde_json::from_str(&line).unwrap_or_default();
    let token = app.state().token;
    let reply = if token.is_empty() || m["token"] != token.as_str() {
        json!({"ok":false,"error":"unpaired"})
    } else if m["type"] == "play" {
        app.change(|s| s.heard = true);
        match app.open_launcher() {
            Some(name) => json!({"ok":true,"launcher":name}),
            None => json!({"ok":false,"error":"launcher"}),
        }
    } else {
        json!({"ok":false,"error":"type"})
    };
    c.write_all(format!("{reply}\n").as_bytes()).ok()
}
