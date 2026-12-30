//! Small dealings with Windows: clipboard, registry, files, the network.
use std::{path::{Path, PathBuf}, sync::OnceLock, time::Duration};
use windows::{
    Win32::{
        Graphics::Dwm::{DWMWA_USE_HOSTBACKDROPBRUSH, DwmSetWindowAttribute},
        Foundation::{GlobalFree, HANDLE, HGLOBAL, HWND},
        Globalization::GetUserDefaultUILanguage,
        System::{
            Com::{CLSCTX_INPROC_SERVER, CoCreateInstance, CoTaskMemFree, IPersistFile},
            DataExchange::{CloseClipboard, EmptyClipboard, GetClipboardData, OpenClipboard, SetClipboardData, GetClipboardSequenceNumber, RegisterClipboardFormatW},
            Memory::{GMEM_MOVEABLE, GlobalAlloc, GlobalLock, GlobalUnlock},
            Ole::CF_UNICODETEXT,
            Registry::*,
            Time::GetTimeZoneInformation,
        },
        UI::{Shell::{*, Common::COMDLG_FILTERSPEC}, WindowsAndMessaging::{MB_ICONERROR, MB_OK, MessageBoxW, SW_SHOWNORMAL}},
    },
    core::{HSTRING, Interface, PCWSTR, Result, w},
};

pub fn wide(s: &str) -> Vec<u16> { s.encode_utf16().chain([0]).collect() }

pub fn copy(hwnd: HWND, text: &str) {
    unsafe {
        if OpenClipboard(Some(hwnd)).is_err() { return; }
        let _ = EmptyClipboard();
        let t = wide(text);
        if let Ok(m) = GlobalAlloc(GMEM_MOVEABLE, t.len() * 2) {
            let p = GlobalLock(m) as *mut u16;
            if !p.is_null() { std::ptr::copy_nonoverlapping(t.as_ptr(), p, t.len()); let _ = GlobalUnlock(m); }
            if SetClipboardData(CF_UNICODETEXT.0 as u32, Some(HANDLE(m.0))).is_err() { let _ = GlobalFree(Some(m)); }
        }
        let _ = CloseClipboard();
    }
}
/// The same for a password: Windows is asked to keep it out of its history and away from other devices.
/// Gives the number the clipboard has now.
pub fn copy_secret(hwnd: HWND, text: &str) -> Option<u32> {
    unsafe {
        OpenClipboard(Some(hwnd)).ok()?;
        let _ = EmptyClipboard();
        let put = |format: u32, b: &[u8]| {
            let Ok(m) = GlobalAlloc(GMEM_MOVEABLE, b.len()) else { return };
            let p = GlobalLock(m) as *mut u8;
            if !p.is_null() { std::ptr::copy_nonoverlapping(b.as_ptr(), p, b.len()); let _ = GlobalUnlock(m); }
            if SetClipboardData(format, Some(HANDLE(m.0))).is_err() { let _ = GlobalFree(Some(m)); }
        };
        for n in [w!("ExcludeClipboardContentFromMonitorProcessing"), w!("CanIncludeInClipboardHistory"), w!("CanUploadToCloudClipboard")] { put(RegisterClipboardFormatW(n), &0u32.to_le_bytes()); }
        put(CF_UNICODETEXT.0 as u32, &wide(text).iter().flat_map(|c| c.to_le_bytes()).collect::<Vec<_>>());
        let _ = CloseClipboard();
        Some(GetClipboardSequenceNumber())
    }
}
/// Empties the clipboard if nothing else was put there since.
pub fn clear_clipboard(number: u32) { unsafe { if GetClipboardSequenceNumber() == number && OpenClipboard(None).is_ok() { let _ = EmptyClipboard(); let _ = CloseClipboard(); } } }
pub fn paste(hwnd: HWND) -> Option<String> {
    unsafe {
        OpenClipboard(Some(hwnd)).ok()?;
        let s = GetClipboardData(CF_UNICODETEXT.0 as u32).ok().and_then(|h| {
            let m = HGLOBAL(h.0);
            let p = GlobalLock(m) as *const u16;
            if p.is_null() { return None; }
            let s = PCWSTR(p).to_string().ok();
            let _ = GlobalUnlock(m);
            s
        });
        let _ = CloseClipboard();
        s
    }
}

pub fn polish() -> bool { unsafe { GetUserDefaultUILanguage() & 0x3FF == 0x15 } }
/// Minutes between the clock here and UTC.
pub fn clock() -> i32 {
    let mut z = Default::default();
    let id = unsafe { GetTimeZoneInformation(&mut z) };
    -(z.Bias + if id == 2 { z.DaylightBias } else { z.StandardBias })
}

fn read(root: HKEY, path: &str, name: PCWSTR) -> Option<u32> {
    let (mut v, mut n) = (0u32, 4u32);
    unsafe { RegGetValueW(root, &HSTRING::from(path), name, RRF_RT_REG_DWORD, None, Some(&mut v as *mut u32 as _), Some(&mut n)) }.is_ok().then_some(v)
}
pub fn dark() -> bool { read(HKEY_CURRENT_USER, r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", w!("AppsUseLightTheme")) == Some(0) }

/// Whether Windows lets the desktop show through this window: from Windows 11 on, unless its owner turned such effects off,
/// the battery is being saved, or there is no graphics chip to do it; the place would be black then.
/// Needs a compositor on this thread.
pub fn clear(hwnd: HWND) -> bool {
    use windows::UI::{Composition::CompositionCapabilities, ViewManagement::UISettings};
    let on = windows::core::BOOL(1);
    let can = unsafe { DwmSetWindowAttribute(hwnd, DWMWA_USE_HOSTBACKDROPBRUSH, &on as *const _ as _, 4) }.is_ok();
    let wanted = UISettings::new().and_then(|s| s.AdvancedEffectsEnabled()).unwrap_or(false);
    let fast = CompositionCapabilities::GetForCurrentView().and_then(|c| c.AreEffectsFast());
    if std::env::var_os("FROST_TRACE").is_some() { eprintln!("see-through: possible {can}, wanted {wanted}, fast {fast:?}"); }
    // for tests on a computer without a graphics chip
    if std::env::var_os("FROST_CLEAR").is_some_and(|v| v == "1") { return true; }
    can && wanted && fast.unwrap_or(false)
}

fn write(path: &str, name: Option<&str>, value: &str) -> Result<()> {
    let (v, name) = (wide(value), name.map(HSTRING::from));
    let name = name.as_ref().map_or(PCWSTR::null(), |n| PCWSTR(n.as_ptr()));
    unsafe { RegSetKeyValueW(HKEY_CURRENT_USER, &HSTRING::from(path), name, REG_SZ.0, Some(v.as_ptr() as _), v.len() as u32 * 2) }.ok()
}

/// Tells Windows that Frost can open pages. Only for this person, so no administrator is needed.
pub fn register(exe: &Path) -> Result<()> {
    let exe = exe.display();
    let open = format!("\"{exe}\" \"%1\"");
    let app = r"Software\Clients\StartMenuInternet\Frost";
    let c = format!(r"{app}\Capabilities");
    write(app, None, "Frost")?;
    write(&format!(r"{app}\shell\open\command"), None, &format!("\"{exe}\""))?;
    write(&format!(r"{app}\DefaultIcon"), None, &format!("{exe},0"))?;
    write(&c, Some("ApplicationName"), "Frost")?;
    write(&c, Some("ApplicationDescription"), "Frost")?;
    write(&c, Some("ApplicationIcon"), &format!("{exe},0"))?;
    for s in ["http", "https"] { write(&format!(r"{c}\URLAssociations"), Some(s), "FrostHTML")?; }
    for s in [".htm", ".html", ".pdf", ".svg", ".xhtml"] { write(&format!(r"{c}\FileAssociations"), Some(s), "FrostHTML")?; }
    write(r"Software\RegisteredApplications", Some("Frost"), &c)?;
    write(r"Software\Classes\FrostHTML", None, "Frost")?;
    write(r"Software\Classes\FrostHTML\DefaultIcon", None, &format!("{exe},0"))?;
    write(r"Software\Classes\FrostHTML\shell\open\command", None, &open)?;
    unsafe { SHChangeNotify(SHCNE_ASSOCCHANGED, SHCNF_IDLIST, None, None); }
    Ok(())
}
fn unregister() {
    unsafe {
        for k in [w!(r"Software\Clients\StartMenuInternet\Frost"), w!(r"Software\Classes\FrostHTML"), w!(r"Software\Microsoft\Windows\CurrentVersion\Uninstall\Frost")] { let _ = RegDeleteTreeW(HKEY_CURRENT_USER, k); }
        let _ = RegDeleteKeyValueW(HKEY_CURRENT_USER, w!(r"Software\RegisteredApplications"), w!("Frost"));
        SHChangeNotify(SHCNE_ASSOCCHANGED, SHCNF_IDLIST, None, None);
    }
}

pub fn folder(id: &windows::core::GUID) -> Option<PathBuf> {
    unsafe {
        let p = SHGetKnownFolderPath(id, KNOWN_FOLDER_FLAG(0), None).ok()?;
        let s = p.to_string().ok();
        CoTaskMemFree(Some(p.0 as _));
        s.map(PathBuf::from)
    }
}
pub fn data_dir() -> PathBuf { std::env::var_os("FROST_DATA").map(PathBuf::from).unwrap_or_else(|| folder(&FOLDERID_LocalAppData).unwrap_or_else(std::env::temp_dir).join("Frost")) }

pub fn launch(what: &str) { unsafe { ShellExecuteW(None, w!("open"), &HSTRING::from(what), None, None, SW_SHOWNORMAL); } }
pub fn show_in_folder(path: &str) { unsafe { ShellExecuteW(None, w!("open"), w!("explorer.exe"), &HSTRING::from(format!("/select,\"{path}\"")), None, SW_SHOWNORMAL); } }
pub fn complain(text: &str) { unsafe { MessageBoxW(None, &HSTRING::from(text), w!("Frost"), MB_OK | MB_ICONERROR); } }

/// Asks where a file should go.
pub fn save_as(hwnd: HWND, path: &str) -> Option<String> {
    let p = Path::new(path);
    unsafe {
        let d: IFileSaveDialog = CoCreateInstance(&FileSaveDialog, None, CLSCTX_INPROC_SERVER).ok()?;
        if let Some(n) = p.file_name() { let _ = d.SetFileName(&HSTRING::from(n)); }
        if let Some(dir) = p.parent() && let Ok(i) = SHCreateItemFromParsingName::<_, _, IShellItem>(&HSTRING::from(dir), None) { let _ = d.SetDefaultFolder(&i); }
        if let Some(x) = p.extension().and_then(|x| x.to_str()) {
            let (n, s) = (HSTRING::from(x.to_uppercase()), HSTRING::from(format!("*.{x}")));
            let _ = d.SetFileTypes(&[COMDLG_FILTERSPEC { pszName: PCWSTR(n.as_ptr()), pszSpec: PCWSTR(s.as_ptr()) }, COMDLG_FILTERSPEC { pszName: w!("*.*"), pszSpec: w!("*.*") }]);
            let _ = d.SetDefaultExtension(&HSTRING::from(x));
        }
        d.Show(Some(hwnd)).ok()?;
        let s = d.GetResult().ok()?.GetDisplayName(SIGDN_FILESYSPATH).ok()?;
        let r = s.to_string().ok();
        CoTaskMemFree(Some(s.0 as _));
        r
    }
}

/// Asks for a file with passwords.
pub fn open_csv(hwnd: HWND) -> Option<PathBuf> {
    unsafe {
        let d: IFileOpenDialog = CoCreateInstance(&FileOpenDialog, None, CLSCTX_INPROC_SERVER).ok()?;
        let _ = d.SetFileTypes(&[COMDLG_FILTERSPEC { pszName: w!("CSV"), pszSpec: w!("*.csv") }, COMDLG_FILTERSPEC { pszName: w!("*.*"), pszSpec: w!("*.*") }]);
        d.Show(Some(hwnd)).ok()?;
        let s = d.GetResult().ok()?.GetDisplayName(SIGDN_FILESYSPATH).ok()?;
        let r = s.to_string().ok();
        CoTaskMemFree(Some(s.0 as _));
        r.map(PathBuf::from)
    }
}

/// A file name in `dir` that nothing has yet.
pub fn free_name(dir: &Path, stem: &str, ext: &str) -> PathBuf {
    let stem: String = stem.chars().map(|c| if c.is_control() || r#"<>:"/\|?*"#.contains(c) { ' ' } else { c }).take(120).collect();
    let stem = stem.trim().trim_end_matches('.');
    let stem = if stem.is_empty() { "Frost" } else { stem };
    (0..).map(|i| dir.join(if i == 0 { format!("{stem}.{ext}") } else { format!("{stem} ({i}).{ext}") })).find(|p| !p.exists()).unwrap()
}

/// Fetches a small file, with no cookies and no name but a plain one.
pub fn get(url: &str) -> Option<Vec<u8>> {
    static AGENT: OnceLock<ureq::Agent> = OnceLock::new();
    let a = AGENT.get_or_init(|| ureq::Agent::config_builder()
        .timeout_global(Some(Duration::from_secs(40)))
        .user_agent("Mozilla/5.0")
        .tls_config(ureq::tls::TlsConfig::builder().provider(ureq::tls::TlsProvider::NativeTls).root_certs(ureq::tls::RootCerts::PlatformVerifier).build())
        .build().into());
    a.get(url).call().ok()?.body_mut().with_config().limit(40 << 20).read_to_vec().ok()
}

// ---------------------------------------------------------------- setting up

fn shortcut(at: &Path, exe: &Path) -> Result<()> {
    unsafe {
        let l: IShellLinkW = CoCreateInstance(&ShellLink, None, CLSCTX_INPROC_SERVER)?;
        l.SetPath(&HSTRING::from(exe))?;
        if let Some(d) = exe.parent() { l.SetWorkingDirectory(&HSTRING::from(d))?; }
        l.cast::<IPersistFile>()?.Save(&HSTRING::from(at), true)
    }
}
fn shortcuts() -> Vec<PathBuf> { [&FOLDERID_Programs, &FOLDERID_Desktop].into_iter().filter_map(folder).map(|d| d.join("Frost.lnk")).collect() }
pub fn home() -> Option<PathBuf> { Some(folder(&FOLDERID_LocalAppData)?.join("Programs").join("Frost")) }

/// Copies this program to where it will live and tells Windows about it.
pub fn install(version: &str) -> std::result::Result<PathBuf, String> {
    let fail = |e: &dyn std::fmt::Display| e.to_string();
    let me = std::env::current_exe().map_err(|e| fail(&e))?;
    let dir = home().ok_or("no folder")?;
    std::fs::create_dir_all(&dir).map_err(|e| fail(&e))?;
    let exe = dir.join("Frost.exe");
    if me != exe {
        // one that is just closing may hold the file for a moment
        let mut left = 40;
        while let Err(e) = std::fs::copy(&me, &exe) { left -= 1; if left == 0 { return Err(fail(&e)); } std::thread::sleep(Duration::from_millis(250)); }
    }
    for s in shortcuts() { let _ = shortcut(&s, &exe); }
    register(&exe).map_err(|e| fail(&e))?;
    let u = r"Software\Microsoft\Windows\CurrentVersion\Uninstall\Frost";
    for (k, v) in [("DisplayName", "Frost".into()), ("DisplayVersion", version.into()), ("Publisher", "Frost".into()), ("DisplayIcon", exe.display().to_string()), ("InstallLocation", dir.display().to_string()), ("UninstallString", format!("\"{}\" --uninstall", exe.display()))] { let v: String = v; let _ = write(u, Some(k), &v); }
    Ok(exe)
}
/// Takes away the program; what was browsed stays unless asked otherwise.
pub fn uninstall() {
    for s in shortcuts() { let _ = std::fs::remove_file(s); }
    unregister();
    // a running program can't delete itself, so something else does it a moment later
    if let Some(exe) = home().map(|d| d.join("Frost.exe")) {
        use std::os::windows::process::CommandExt;
        let _ = std::process::Command::new("cmd.exe").raw_arg(format!("/c ping -n 3 127.0.0.1 >nul & del /q \"{0}\" & rmdir \"{1}\"", exe.display(), exe.parent().unwrap().display())).creation_flags(0x0800_0000).spawn();
    }
}
