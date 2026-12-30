#![windows_subsystem = "windows"]
mod app;
mod net;
mod state;
#[cfg(windows)]
mod win;

use std::sync::Arc;
use std::thread::spawn;

fn start(app: Arc<app::App>) {
    let (a, b, c) = (app.clone(), app.clone(), app.clone());
    spawn(move || a.watch());
    spawn(move || net::listen_udp(b));
    spawn(move || net::listen_tcp(c, net::PC_PORT));
    spawn(move || app.talk());
}

#[cfg(windows)]
fn main() {
    win::main()
}

/// Poza Windows działa atrapa: gra to pierwsza linia pliku podanego jako argument, reszta jest prawdziwa.
#[cfg(not(windows))]
fn main() {
    let dir = std::env::args().nth(1).expect("katalog testowy");
    start(app::App::new(Box::new(fake::Fake(dir.clone())), format!("{dir}/stan.json").into()));
    loop {
        std::thread::sleep(std::time::Duration::from_secs(60));
    }
}

#[cfg(not(windows))]
mod fake {
    use std::net::Ipv4Addr;
    pub struct Fake(pub String);
    impl crate::app::Os for Fake {
        fn name(&self) -> String { "Atrapa PC".into() }
        fn mac(&self, _: Option<Ipv4Addr>) -> String { "02:00:00:00:00:01".into() }
        fn game(&self) -> Option<(String, String)> {
            let t = std::fs::read_to_string(format!("{}/gra", self.0)).ok()?;
            let (id, name) = t.trim().split_once(' ')?;
            Some((id.into(), name.into()))
        }
        fn cover(&self, _: &str) -> Option<Vec<u8>> { std::fs::read(format!("{}/okladka.jpg", self.0)).ok() }
        fn open(&self, path: &str) -> Option<String> { eprintln!("OTWIERAM {path}"); Some("Orbit".into()) }
        fn find_launcher(&self) -> Option<String> { None }
        fn notify(&self, title: &str, text: &str) { eprintln!("DYMEK {title} | {text}") }
        fn random(&self) -> u64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos() as u64 }
    }
}
