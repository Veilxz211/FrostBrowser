//! Wszystko, co dotyczy Windows: Steam w rejestrze, ikona przy zegarze, otwieranie Orbita.
use crate::app::{launcher_name, App, Os};
use crate::net::Sync;
use crate::state::{duration, vdf_values};
use std::net::Ipv4Addr;
use std::os::windows::ffi::{OsStrExt, OsStringExt};
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::ptr::{null, null_mut};
use std::sync::atomic::{AtomicIsize, Ordering};
use std::sync::{Arc, OnceLock};
use windows_sys::Win32::Foundation::*;
use windows_sys::Win32::NetworkManagement::IpHelper::*;
use windows_sys::Win32::Networking::WinSock::{AF_INET, SOCKADDR_IN};
use windows_sys::Win32::Security::Cryptography::{BCryptGenRandom, BCRYPT_USE_SYSTEM_PREFERRED_RNG};
use windows_sys::Win32::System::Diagnostics::ToolHelp::*;
use windows_sys::Win32::System::LibraryLoader::GetModuleHandleW;
use windows_sys::Win32::System::Registry::*;
use windows_sys::Win32::System::Threading::*;
use windows_sys::Win32::UI::Controls::Dialogs::*;
use windows_sys::Win32::UI::Shell::*;
use windows_sys::Win32::UI::WindowsAndMessaging::*;

const TRAY: u32 = WM_APP + 1;
const RUN: &str = r"Software\Microsoft\Windows\CurrentVersion\Run";
/// Wybór ikony klawiaturą (NINF_KEY).
const KEY_SELECT: u32 = NIN_SELECT | 1;
static WINDOW: AtomicIsize = AtomicIsize::new(0);
static APP: OnceLock<Arc<App>> = OnceLock::new();

fn w(s: &str) -> Vec<u16> {
    std::ffi::OsStr::new(s).encode_wide().chain([0]).collect()
}

fn from_w(s: &[u16]) -> String {
    let n = s.iter().position(|&c| c == 0).unwrap_or(s.len());
    std::ffi::OsString::from_wide(&s[..n]).to_string_lossy().into_owned()
}

// ---- Rejestr ---------------------------------------------------------------------------------

fn reg_text(root: HKEY, key: &str, value: &str) -> Option<String> {
    let mut b = vec![0u16; 2048];
    let mut n = (b.len() * 2) as u32;
    let r = unsafe { RegGetValueW(root, w(key).as_ptr(), w(value).as_ptr(), RRF_RT_REG_SZ | RRF_RT_REG_EXPAND_SZ, null_mut(), b.as_mut_ptr().cast(), &mut n) };
    (r == 0).then(|| from_w(&b)).filter(|s| !s.is_empty())
}

fn reg_number(root: HKEY, key: &str, value: &str) -> Option<u32> {
    let (mut v, mut n) = (0u32, 4u32);
    let r = unsafe { RegGetValueW(root, w(key).as_ptr(), w(value).as_ptr(), RRF_RT_REG_DWORD, null_mut(), (&mut v as *mut u32).cast(), &mut n) };
    (r == 0).then_some(v)
}

fn reg_set(key: &str, value: &str, text: Option<&str>) -> bool {
    unsafe {
        match text {
            Some(t) => { let t = w(t); RegSetKeyValueW(HKEY_CURRENT_USER, w(key).as_ptr(), w(value).as_ptr(), REG_SZ, t.as_ptr().cast(), (t.len() * 2) as u32) == 0 }
            None => RegDeleteKeyValueW(HKEY_CURRENT_USER, w(key).as_ptr(), w(value).as_ptr()) == 0,
        }
    }
}

fn reg_children(root: HKEY, key: &str) -> Vec<String> {
    let mut h: HKEY = null_mut();
    let mut out = vec![];
    unsafe {
        if RegOpenKeyExW(root, w(key).as_ptr(), 0, KEY_READ, &mut h) != 0 { return out }
        for i in 0.. {
            let mut b = [0u16; 260];
            let mut n = 260u32;
            if RegEnumKeyExW(h, i, b.as_mut_ptr(), &mut n, null(), null_mut(), null_mut(), null_mut()) != 0 { break }
            out.push(from_w(&b));
        }
        RegCloseKey(h);
    }
    out
}

fn reg_values(root: HKEY, key: &str) -> Vec<String> {
    let mut h: HKEY = null_mut();
    let mut out = vec![];
    unsafe {
        if RegOpenKeyExW(root, w(key).as_ptr(), 0, KEY_READ, &mut h) != 0 { return out }
        for i in 0.. {
            let mut b = [0u16; 512];
            let mut n = 512u32;
            if RegEnumValueW(h, i, b.as_mut_ptr(), &mut n, null(), null_mut(), null_mut(), null_mut()) != 0 { break }
            if let Some(t) = reg_text(root, key, &from_w(&b)) { out.push(t) }
        }
        RegCloseKey(h);
    }
    out
}

// ---- Steam -----------------------------------------------------------------------------------

fn steam_dir() -> Option<PathBuf> {
    reg_text(HKEY_CURRENT_USER, r"Software\Valve\Steam", "SteamPath").map(PathBuf::from)
}

fn steam_name(id: &str) -> Option<String> {
    if let Some(n) = reg_text(HKEY_CURRENT_USER, &format!(r"Software\Valve\Steam\Apps\{id}"), "Name") { return Some(n) }
    let steam = steam_dir()?;
    let list = std::fs::read_to_string(steam.join("steamapps/libraryfolders.vdf")).unwrap_or_default();
    let mut libs: Vec<PathBuf> = vdf_values(&list, "path").into_iter().map(PathBuf::from).collect();
    libs.push(steam);
    libs.iter().find_map(|l| {
        let t = std::fs::read_to_string(l.join(format!("steamapps/appmanifest_{id}.acf"))).ok()?;
        vdf_values(&t, "name").into_iter().next()
    })
}

/// Okładka z pamięci podręcznej Steama. Starsze wersje trzymają ją jako `<id>_…`, nowsze w katalogach.
fn steam_cover(id: &str) -> Option<Vec<u8>> {
    let cache = steam_dir()?.join("appcache/librarycache");
    let mut files = vec![];
    for name in ["library_600x900.jpg", "header.jpg"] {
        files.push(cache.join(format!("{id}_{name}")));
        files.push(cache.join(id).join(name));
    }
    for dir in std::fs::read_dir(cache.join(id)).into_iter().flatten().flatten().filter(|d| d.path().is_dir()) {
        for f in std::fs::read_dir(dir.path()).into_iter().flatten().flatten() {
            let n = f.file_name().to_string_lossy().to_lowercase();
            if n.starts_with("library_600x900") || n.starts_with("library_capsule") { files.insert(0, f.path()) } else if n.starts_with("header") || n.starts_with("library_header") { files.push(f.path()) }
        }
    }
    files.iter().filter(|p| std::fs::metadata(p).is_ok_and(|m| m.len() < 280_000)).find_map(|p| std::fs::read(p).ok())
}

// ---- Launcher --------------------------------------------------------------------------------

/// Pełne ścieżki działających programów o tej nazwie.
fn running(name: &str) -> Vec<(u32, String)> {
    let mut out = vec![];
    unsafe {
        let snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
        if snap == INVALID_HANDLE_VALUE { return out }
        let mut e: PROCESSENTRY32W = std::mem::zeroed();
        e.dwSize = size_of::<PROCESSENTRY32W>() as u32;
        let mut more = Process32FirstW(snap, &mut e);
        while more != 0 {
            if from_w(&e.szExeFile).eq_ignore_ascii_case(name) {
                let p = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, e.th32ProcessID);
                if !p.is_null() {
                    let mut b = [0u16; 1024];
                    let mut n = 1024u32;
                    if QueryFullProcessImageNameW(p, 0, b.as_mut_ptr(), &mut n) != 0 { out.push((e.th32ProcessID, from_w(&b))) }
                    CloseHandle(p);
                }
            }
            more = Process32NextW(snap, &mut e);
        }
        CloseHandle(snap);
    }
    out
}

fn env(name: &str) -> PathBuf {
    std::env::var_os(name).map(PathBuf::from).unwrap_or_default()
}

/// `"C:\…\Orbit.exe" --cicho` albo `C:\…\Orbit.exe,0` → sama ścieżka.
fn exe_in(text: &str) -> Option<String> {
    let t = text.trim().trim_start_matches('"');
    let end = t.to_lowercase().find("orbit.exe")? + "orbit.exe".len();
    Path::new(&t[..end]).exists().then(|| t[..end].to_string())
}

fn find_orbit() -> Option<String> {
    if let Some((_, p)) = running("Orbit.exe").into_iter().next() { return Some(p) }
    for root in [HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE] {
        if let Some(p) = reg_values(root, RUN).iter().find_map(|v| exe_in(v)) { return Some(p) }
        let base = r"Software\Microsoft\Windows\CurrentVersion\Uninstall";
        for k in reg_children(root, base) {
            let key = format!(r"{base}\{k}");
            if !reg_text(root, &key, "DisplayName").is_some_and(|n| n.to_lowercase().starts_with("orbit")) { continue }
            if let Some(p) = reg_text(root, &key, "DisplayIcon").and_then(|v| exe_in(&v)) { return Some(p) }
            if let Some(d) = reg_text(root, &key, "InstallLocation") {
                let p = Path::new(d.trim_matches('"')).join("Orbit.exe");
                if p.exists() { return Some(p.to_string_lossy().into()) }
            }
        }
    }
    let (local, home) = (env("LOCALAPPDATA"), env("USERPROFILE"));
    let desk = [home.join("Desktop"), home.join("Pulpit"), home.join("OneDrive/Desktop"), home.join("OneDrive/Pulpit"), env("PUBLIC").join("Desktop")];
    let mut exe = vec![local.join("Orbit"), local.join("Programs/Orbit"), env("ProgramFiles").join("Orbit"), home.join("Orbit"), home.join("Downloads"), home.join("Downloads/Orbit")];
    exe.extend(desk.iter().cloned());
    if let Some(p) = exe.iter().map(|d| d.join("Orbit.exe")).find(|p| p.exists()) { return Some(p.to_string_lossy().into()) }
    let menus = [env("APPDATA").join("Microsoft/Windows/Start Menu/Programs"), env("ProgramData").join("Microsoft/Windows/Start Menu/Programs")];
    menus.iter().chain(&desk).flat_map(|d| [d.join("Orbit.lnk"), d.join("Orbit/Orbit.lnk")]).find(|p| p.exists()).map(|p| p.to_string_lossy().into())
}

struct Find { pid: u32, hwnd: HWND }

unsafe extern "system" fn of_process(h: HWND, p: LPARAM) -> i32 {
    let f = &mut *(p as *mut Find);
    let mut pid = 0;
    GetWindowThreadProcessId(h, &mut pid);
    if pid == f.pid && GetWindow(h, GW_OWNER).is_null() && GetWindowTextLengthW(h) > 0 && IsWindowVisible(h) != 0 {
        f.hwnd = h;
        return 0;
    }
    1
}

fn raise(pid: u32) -> bool {
    let mut f = Find { pid, hwnd: null_mut() };
    unsafe {
        EnumWindows(Some(of_process), &mut f as *mut Find as LPARAM);
        if f.hwnd.is_null() { return false }
        if IsIconic(f.hwnd) != 0 { ShowWindow(f.hwnd, SW_RESTORE); }
        // Windows pozwala wysunąć cudze okno temu, kto właśnie dostał klawisz; Alt wystarcza.
        let alt = |up: u32| windows_sys::Win32::UI::Input::KeyboardAndMouse::keybd_event(0x12, 0, up, 0);
        alt(0);
        alt(windows_sys::Win32::UI::Input::KeyboardAndMouse::KEYEVENTF_KEYUP);
        SetForegroundWindow(f.hwnd) != 0
    }
}

fn shell_open(what: &str) -> bool {
    let dir = Path::new(what).parent().map(|p| p.to_string_lossy().into_owned()).unwrap_or_default();
    let dir = if what.contains("://") { String::new() } else { dir };
    unsafe { ShellExecuteW(null_mut(), w("open").as_ptr(), w(what).as_ptr(), null(), if dir.is_empty() { null() } else { w(&dir).as_ptr() }, SW_SHOWNORMAL) as isize > 32 }
}

pub struct Windows;

impl Os for Windows {
    fn name(&self) -> String {
        std::env::var("COMPUTERNAME").ok().filter(|s| !s.is_empty()).unwrap_or_else(|| "Komputer".into())
    }

    fn mac(&self, ip: Option<Ipv4Addr>) -> String {
        let Some(ip) = ip else { return String::new() };
        let mut size = 32 * 1024u32;
        let mut b = vec![0u64; size as usize / 8];
        unsafe {
            if GetAdaptersAddresses(AF_INET as u32, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST | GAA_FLAG_SKIP_DNS_SERVER, null(), b.as_mut_ptr().cast(), &mut size) != 0 { return String::new() }
            let mut a = b.as_ptr() as *const IP_ADAPTER_ADDRESSES_LH;
            while !a.is_null() {
                let mut u = (*a).FirstUnicastAddress;
                while !u.is_null() {
                    let s = (*u).Address.lpSockaddr as *const SOCKADDR_IN;
                    if !s.is_null() && (*s).sin_family == AF_INET && (*s).sin_addr.S_un.S_addr == u32::from_ne_bytes(ip.octets()) && (*a).PhysicalAddressLength == 6 {
                        return (&(*a).PhysicalAddress)[..6].iter().map(|x| format!("{x:02x}")).collect::<Vec<_>>().join(":");
                    }
                    u = (*u).Next;
                }
                a = (*a).Next;
            }
        }
        String::new()
    }

    fn game(&self) -> Option<(String, String)> {
        let id = reg_number(HKEY_CURRENT_USER, r"Software\Valve\Steam", "RunningAppID").filter(|&x| x != 0)?;
        // Po awarii Steama numer potrafi zostać w rejestrze.
        if running("steam.exe").is_empty() && std::env::var_os("ZAWIAS_TEST").is_none() { return None }
        let id = id.to_string();
        let name = steam_name(&id).unwrap_or_else(|| "Gra ze Steama".into());
        Some((id, name))
    }

    fn cover(&self, id: &str) -> Option<Vec<u8>> { steam_cover(id) }

    fn open(&self, path: &str) -> Option<String> {
        if path.is_empty() {
            return (steam_dir().is_some() && shell_open("steam://open/games")).then(|| "Steam".into());
        }
        let file = Path::new(path).file_name()?.to_string_lossy().into_owned();
        let exe = if file.to_lowercase().ends_with(".lnk") { "Orbit.exe".to_string() } else { file };
        for (pid, _) in running(&exe) { if raise(pid) { return Some(launcher_name(path)) } }
        shell_open(path).then(|| launcher_name(path))
    }

    fn find_launcher(&self) -> Option<String> { find_orbit() }

    fn notify(&self, title: &str, text: &str) { balloon(title, text) }

    fn random(&self) -> u64 {
        let mut b = [0u8; 8];
        unsafe { BCryptGenRandom(null_mut(), b.as_mut_ptr(), 8, BCRYPT_USE_SYSTEM_PREFERRED_RNG) };
        u64::from_ne_bytes(b)
    }
}

// ---- Instalacja ------------------------------------------------------------------------------

fn home() -> PathBuf { env("LOCALAPPDATA").join("Zawias") }

fn ask(text: &str, kind: MESSAGEBOX_STYLE) -> bool {
    unsafe { MessageBoxW(null_mut(), w(text).as_ptr(), w("Zawias").as_ptr(), kind | MB_SETFOREGROUND) == IDYES }
}

fn autostart() -> bool { reg_text(HKEY_CURRENT_USER, RUN, "Zawias").is_some() }

fn set_autostart(on: bool) {
    let exe = home().join("Zawias.exe");
    let exe = if exe.exists() { exe } else { std::env::current_exe().unwrap_or_default() };
    reg_set(RUN, "Zawias", on.then(|| format!("\"{}\"", exe.display())).as_deref());
}

/// Za pierwszym razem pyta i kopiuje się do własnego katalogu. Zwraca false, gdy ma się skończyć ten proces.
fn install() -> bool {
    let Ok(me) = std::env::current_exe() else { return true };
    let to = home().join("Zawias.exe");
    if std::env::var_os("ZAWIAS_TEST").is_some() || me.canonicalize().ok() == to.canonicalize().ok() { return true }
    let fresh = !to.exists();
    let q = if fresh { "Zainstalować Zawiasa?\n\nBędzie czekał przy zegarze: otworzy Orbita, gdy poprosi o to telefon, i zapisze, w co grasz na Steamie. Uruchomi się sam razem z Windows." }
        else { "Zawias jest już na tym komputerze. Zastąpić go tą wersją?" };
    if !ask(q, MB_YESNO | MB_ICONQUESTION) { return false }
    let _ = std::fs::create_dir_all(home());
    // Działająca kopia trzyma plik, więc najpierw prosimy ją o zamknięcie.
    unsafe {
        let old = FindWindowW(w("ZawiasOkno").as_ptr(), null());
        if !old.is_null() { PostMessageW(old, WM_CLOSE, 0, 0); }
    }
    let done = (0..20).any(|_| { std::thread::sleep(std::time::Duration::from_millis(200)); std::fs::copy(&me, &to).is_ok() });
    if !done { ask("Nie udało się skopiować pliku. Zamknij Zawiasa przy zegarze i spróbuj jeszcze raz.", MB_OK | MB_ICONWARNING); return false }
    if fresh { set_autostart(true) }
    let _ = std::process::Command::new(&to).arg("--nowy").spawn();
    false
}

fn uninstall() {
    if !ask("Usunąć Zawiasa z tego komputera?\n\nHistoria grania zostanie w telefonie.", MB_YESNO | MB_ICONQUESTION) { return }
    set_autostart(false);
    // Program nie może usunąć sam siebie, dopóki działa: zrobi to wiersz poleceń za chwilę.
    let d = home().display().to_string();
    let line = format!("/C \"ping -n 3 127.0.0.1 >nul & del /q \"{d}\\Zawias.exe\" \"{d}\\stan.json\" & rmdir \"{d}\"\"");
    let _ = std::process::Command::new("cmd").raw_arg(line).creation_flags(CREATE_NO_WINDOW).spawn();
    unsafe { DestroyWindow(WINDOW.load(Ordering::Relaxed) as HWND) };
}

// ---- Ikona przy zegarze ----------------------------------------------------------------------

fn tray() -> NOTIFYICONDATAW {
    let mut n: NOTIFYICONDATAW = unsafe { std::mem::zeroed() };
    n.cbSize = size_of::<NOTIFYICONDATAW>() as u32;
    n.hWnd = WINDOW.load(Ordering::Relaxed) as HWND;
    n.uID = 1;
    n
}

fn put(to: &mut [u16], text: &str) {
    let mut t = w(text);
    t.truncate(to.len());
    to[..t.len()].copy_from_slice(&t);
    to[to.len() - 1] = 0;
}

fn balloon(title: &str, text: &str) {
    let mut n = tray();
    n.uFlags = NIF_INFO;
    n.dwInfoFlags = NIIF_USER | NIIF_LARGE_ICON;
    put(&mut n.szInfoTitle, title);
    put(&mut n.szInfo, if text.is_empty() { " " } else { text });
    unsafe { Shell_NotifyIconW(NIM_MODIFY, &n) };
}

fn add_icon() {
    let mut n = tray();
    n.uFlags = NIF_ICON | NIF_MESSAGE | NIF_TIP | NIF_SHOWTIP;
    n.uCallbackMessage = TRAY;
    unsafe {
        n.hIcon = LoadImageW(GetModuleHandleW(null()), 1 as *const u16, IMAGE_ICON, GetSystemMetrics(SM_CXSMICON), GetSystemMetrics(SM_CYSMICON), 0) as HICON;
        put(&mut n.szTip, "Zawias");
        Shell_NotifyIconW(NIM_ADD, &n);
        n.Anonymous.uVersion = NOTIFYICON_VERSION_4;
        Shell_NotifyIconW(NIM_SETVERSION, &n);
    }
}

const OPEN: u32 = 10;
const PICK: u32 = 11;
const AUTO: u32 = 12;
const LOOK: u32 = 13;
const REMOVE: u32 = 14;
const QUIT: u32 = 15;

fn menu(h: HWND) {
    let app = APP.get().unwrap();
    let s = app.state();
    let phone = if s.phone_name.is_empty() { "telefon".into() } else { s.phone_name.clone() };
    let link = match app.link() {
        Some(Sync::Done) => format!("Połączono: {phone}"),
        Some(Sync::Unpaired) => "Telefon nie zna tego komputera (Ustawienia → Połącz nowe urządzenie)".into(),
        Some(Sync::Lost) if s.token.is_empty() => "Nie znalazłem telefonu w tej sieci".into(),
        Some(Sync::Lost) => format!("{phone} poza zasięgiem"),
        None => "Szukam telefonu".into(),
    };
    let play = s.current.as_ref().and_then(|c| c.games.last().map(|g| format!("Teraz: {}, {}", g.name, duration(g.seconds))));
    let name = launcher_name(&s.launcher);
    unsafe {
        let m = CreatePopupMenu();
        let add = |f: u32, id: u32, t: &str| AppendMenuW(m, f | MF_STRING, id as usize, w(&t.replace('&', "&&")).as_ptr());
        add(MF_GRAYED, 0, &link);
        if let Some(p) = &play { add(MF_GRAYED, 0, p); }
        if !s.queue.is_empty() { add(MF_GRAYED, 0, &format!("Sesje do wysłania: {}", s.queue.len())); }
        AppendMenuW(m, MF_SEPARATOR, 0, null());
        add(0, OPEN, &format!("Otwórz {}", if name == "Orbit" { "Orbita".into() } else { name }));
        add(0, PICK, "Wybierz inny launcher…");
        add(0, LOOK, "Szukaj telefonu teraz");
        AppendMenuW(m, MF_SEPARATOR, 0, null());
        add(if autostart() { MF_CHECKED } else { 0 }, AUTO, "Uruchamiaj razem z Windows");
        add(0, REMOVE, "Usuń z komputera…");
        add(0, QUIT, "Zamknij");
        let mut p = POINT { x: 0, y: 0 };
        GetCursorPos(&mut p);
        SetForegroundWindow(h);
        let id = TrackPopupMenu(m, TPM_RETURNCMD | TPM_RIGHTBUTTON | TPM_BOTTOMALIGN, p.x, p.y, 0, h, null()) as u32;
        DestroyMenu(m);
        match id {
            OPEN => { std::thread::spawn(|| { if APP.get().unwrap().open_launcher().is_none() { balloon("Nie znalazłem Orbita", "Kliknij Zawiasa przy zegarze i wskaż plik Orbit.exe.") } }); }
            PICK => { if let Some(p) = pick(h) { app.change(|s| s.launcher = p) } }
            LOOK => app.poke(),
            AUTO => set_autostart(!autostart()),
            REMOVE => uninstall(),
            QUIT => { DestroyWindow(h); }
            _ => {}
        }
    }
}

fn pick(h: HWND) -> Option<String> {
    let mut b = [0u16; 1024];
    let filter: Vec<u16> = "Programy\0*.exe;*.lnk\0\0".encode_utf16().collect();
    let title = w("Wskaż launcher, na przykład Orbit.exe");
    unsafe {
        let mut o: OPENFILENAMEW = std::mem::zeroed();
        o.lStructSize = size_of::<OPENFILENAMEW>() as u32;
        o.hwndOwner = h;
        o.lpstrFilter = filter.as_ptr();
        o.lpstrFile = b.as_mut_ptr();
        o.nMaxFile = b.len() as u32;
        o.lpstrTitle = title.as_ptr();
        o.Flags = OFN_FILEMUSTEXIST | OFN_NOCHANGEDIR | OFN_NODEREFERENCELINKS;
        (GetOpenFileNameW(&mut o) != 0).then(|| from_w(&b))
    }
}

unsafe extern "system" fn proc(h: HWND, m: u32, wp: WPARAM, lp: LPARAM) -> LRESULT {
    static RESTART: OnceLock<u32> = OnceLock::new();
    match m {
        TRAY if matches!((lp & 0xFFFF) as u32, WM_CONTEXTMENU | NIN_SELECT | KEY_SELECT) => { menu(h); 0 }
        WM_DESTROY => {
            Shell_NotifyIconW(NIM_DELETE, &tray());
            PostQuitMessage(0);
            0
        }
        // Windows się zamyka albo usypia: sesja kończy się w chwili, gdy ostatnio było widać grę.
        WM_ENDSESSION if wp != 0 => { APP.get().inspect(|a| { a.change(|s| { s.finish(); }) }); 0 }
        // Eksplorator wstał od nowa i zgubił ikony.
        _ if m == *RESTART.get_or_init(|| RegisterWindowMessageW(w("TaskbarCreated").as_ptr())) => { add_icon(); 0 }
        _ => DefWindowProcW(h, m, wp, lp),
    }
}

pub fn main() {
    unsafe {
        windows_sys::Win32::UI::HiDpi::SetProcessDpiAwarenessContext(windows_sys::Win32::UI::HiDpi::DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
        if !install() { return }
        CreateMutexW(null(), 1, w("Zawias-jeden").as_ptr());
        if GetLastError() == ERROR_ALREADY_EXISTS {
            // Świeżo podmieniona wersja daje poprzedniej chwilę na zamknięcie.
            if !std::env::args().any(|a| a == "--nowy") { return }
            std::thread::sleep(std::time::Duration::from_secs(2));
        }
        let class = w("ZawiasOkno");
        let mut c: WNDCLASSW = std::mem::zeroed();
        c.lpfnWndProc = Some(proc);
        c.hInstance = GetModuleHandleW(null());
        c.lpszClassName = class.as_ptr();
        RegisterClassW(&c);
        let h = CreateWindowExW(0, class.as_ptr(), class.as_ptr(), 0, 0, 0, 0, 0, null_mut(), null_mut(), c.hInstance, null());
        WINDOW.store(h as isize, Ordering::Relaxed);
        let _ = std::fs::create_dir_all(home());
        let app = App::new(Box::new(Windows), home().join("stan.json"));
        let _ = APP.set(app.clone());
        add_icon();
        if std::env::args().any(|a| a == "--nowy") { balloon("Zawias działa", "Znajdziesz go tutaj, przy zegarze. Telefon połączy się sam.") }
        crate::start(app);
        let mut m: MSG = std::mem::zeroed();
        while GetMessageW(&mut m, null_mut(), 0, 0) > 0 {
            TranslateMessage(&m);
            DispatchMessageW(&m);
        }
    }
}
