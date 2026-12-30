//! Wspólne serce: pilnuje Steama, rozmawia z telefonem i otwiera launcher.
use crate::net::{self, Sync};
use crate::state::{duration, Change, State};
use std::net::Ipv4Addr;
use std::path::PathBuf;
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

/// To, co zależy od systemu. W testach jest atrapa.
pub trait Os: Send + std::marker::Sync {
    fn name(&self) -> String;
    fn mac(&self, ip: Option<Ipv4Addr>) -> String;
    /// Uruchomiona gra: numer w Steamie i nazwa.
    fn game(&self) -> Option<(String, String)>;
    fn cover(&self, id: &str) -> Option<Vec<u8>>;
    /// Otwiera launcher i zwraca jego nazwę.
    fn open(&self, path: &str) -> Option<String>;
    /// Ścieżka Orbita, jeśli da się go gdzieś znaleźć.
    fn find_launcher(&self) -> Option<String>;
    fn notify(&self, title: &str, text: &str);
    fn random(&self) -> u64;
}

#[derive(Default)]
struct Live {
    dirty: bool,
    call: Option<Ipv4Addr>,
    link: Option<Sync>,
    opened: Option<Instant>,
    opened_for_wait: bool,
}

pub struct App {
    pub os: Box<dyn Os>,
    file: PathBuf,
    state: Mutex<State>,
    live: Mutex<Live>,
    wake: Condvar,
}

impl App {
    pub fn new(os: Box<dyn Os>, file: PathBuf) -> Arc<App> {
        let mut s: State = std::fs::read(&file).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
        let fresh = s.device.is_empty();
        if fresh { s.device = format!("pc-{:016x}", os.random()) }
        let app = Arc::new(App { os, file, state: Mutex::new(s), live: Mutex::new(Live { dirty: true, ..Default::default() }), wake: Condvar::new() });
        if fresh { app.save(&app.state()) }
        app
    }

    pub fn now(&self) -> i64 {
        SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs() as i64)
    }

    pub fn state(&self) -> State {
        self.state.lock().unwrap().clone()
    }

    pub fn change<R>(&self, f: impl FnOnce(&mut State) -> R) -> R {
        let mut s = self.state.lock().unwrap();
        let before = s.clone();
        let r = f(&mut s);
        if *s != before { self.save(&s) }
        r
    }

    fn save(&self, s: &State) {
        let tmp = self.file.with_extension("tmp");
        let _ = serde_json::to_vec_pretty(s).map(|b| std::fs::write(&tmp, b).and_then(|_| std::fs::rename(&tmp, &self.file)));
    }

    #[cfg_attr(not(windows), allow(dead_code))]
    pub fn link(&self) -> Option<Sync> {
        self.live.lock().unwrap().link
    }

    pub fn poke(&self) {
        self.live.lock().unwrap().dirty = true;
        self.wake.notify_all();
    }

    /// Telefon woła w sieci: na coś czeka, więc odzywamy się od razu.
    pub fn phone_calls(&self, ip: Ipv4Addr) {
        let known = self.state().phone_ip == ip.to_string();
        if known { self.change(|s| s.heard = true) }
        self.live.lock().unwrap().call = Some(ip);
        self.wake.notify_all();
    }

    pub fn open_launcher(&self) -> Option<String> {
        {
            let mut l = self.live.lock().unwrap();
            l.opened_for_wait = true;
            if l.opened.is_some_and(|t| t.elapsed() < Duration::from_secs(8)) {
                return Some(launcher_name(&self.state().launcher));
            }
            l.opened = Some(Instant::now());
        }
        let mut path = self.state().launcher;
        if path.is_empty() || !std::path::Path::new(&path).exists() {
            path = self.os.find_launcher().unwrap_or_default();
            if !path.is_empty() { self.change(|s| s.launcher = path.clone()) }
        }
        let r = self.os.open(&path);
        if r.is_none() { self.live.lock().unwrap().opened = None }
        r
    }

    /// Zagląda do Steama co kilka sekund.
    pub fn watch(self: Arc<Self>) {
        let mut last = self.now();
        let mut saved = 0;
        let mut looked = 0;
        loop {
            let game = self.os.game();
            let now = self.now();
            let since = now - last;
            last = now;
            let id = || format!("{:016x}{:08x}", self.os.random(), now as u32);
            let what = {
                let mut s = self.state.lock().unwrap();
                let what = s.tick(now, since, game.as_ref().map(|(a, b)| (a.as_str(), b.as_str())), id);
                // Postęp zapisuje się co minutę, reszta od razu.
                if what != Change::None && (what != Change::Progress || now - saved >= 60) {
                    self.save(&s);
                    saved = now;
                }
                what
            };
            match &what {
                Change::Started | Change::Dropped => self.poke(),
                Change::Ended(x) => {
                    let names: Vec<_> = x.games.iter().map(|g| g.name.as_str()).collect();
                    self.os.notify(&format!("Zagrane {}", duration(x.seconds())), &names.join(", "));
                    self.poke();
                }
                _ => {}
            }
            if self.state().launcher.is_empty() && now - looked > 60 {
                looked = now;
                if let Some(p) = self.os.find_launcher() { self.change(|s| s.launcher = p) }
            }
            std::thread::sleep(Duration::from_secs(5));
        }
    }

    pub fn talk(self: Arc<Self>) {
        let mut next = Instant::now();
        let mut misses = 0u32;
        loop {
            let call = {
                let mut l = self.live.lock().unwrap();
                while !l.dirty && l.call.is_none() && Instant::now() < next {
                    let left = next.saturating_duration_since(Instant::now());
                    l = self.wake.wait_timeout(l, left).unwrap().0;
                }
                l.dirty = false;
                l.call.take()
            };
            let known: Option<Ipv4Addr> = self.state().phone_ip.parse().ok();
            let mut result = (Sync::Lost, false);
            for ip in [call, known].into_iter().flatten() {
                result = net::sync(&self, ip, net::PORT);
                if result.0 == Sync::Done { break }
            }
            // Pełne szukanie jest głośne w sieci, więc coraz rzadziej, gdy telefonu nie ma w domu.
            if result.0 == Sync::Lost && (misses < 3 || misses % 10 == 0) {
                for ip in net::find_phone() {
                    result = net::sync(&self, ip, net::PORT);
                    if result.0 == Sync::Done { break }
                }
            }
            misses = if result.0 == Sync::Done { 0 } else { misses.saturating_add(1) };
            let open = {
                let mut l = self.live.lock().unwrap();
                l.link = Some(result.0);
                if result.0 == Sync::Done && !result.1 { l.opened_for_wait = false }
                result.1 && !l.opened_for_wait
            };
            if open { self.open_launcher(); }
            // Bez wołania (zapora) trzeba pytać częściej; po pierwszym wołaniu wystarczy rzadko.
            let s = self.state();
            next = Instant::now() + Duration::from_secs(match (result.0, s.pending(), s.heard) {
                (Sync::Done, false, true) => 600,
                (Sync::Done, false, false) => 20,
                (Sync::Done, true, _) => 2,
                (_, true, _) => 20,
                _ => 45,
            });
            // Wołanie idzie co 2 s; odpowiadamy na nie najwyżej co 8.
            std::thread::sleep(Duration::from_secs(if call.is_some() { 8 } else { 1 }));
        }
    }
}

pub fn launcher_name(path: &str) -> String {
    let n = std::path::Path::new(path).file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
    if n.is_empty() { "Steam".into() } else { n }
}
