//! Which way of showing the desktop through a window works here. One window for each way.
#[cfg(not(windows))]
fn main() {}
#[cfg(windows)]
fn main() -> windows::core::Result<()> {
    use windows::{UI::{Color, Composition::{Compositor, Desktop::DesktopWindowTarget}, ViewManagement::UISettings}, Win32::{Foundation::*, Graphics::Dwm::*, System::{LibraryLoader::*, WinRT::{Composition::ICompositorDesktopInterop, *}}, UI::{Controls::MARGINS, WindowsAndMessaging::*}}, core::*};
    use windows_numerics::Vector2;
    #[repr(C)] struct Accent { state: i32, flags: i32, color: u32, anim: i32 }
    #[repr(C)] struct Data { attr: i32, data: *mut Accent, size: usize }
    unsafe extern "system" fn proc(h: HWND, m: u32, w: WPARAM, l: LPARAM) -> LRESULT { unsafe { DefWindowProcW(h, m, w, l) } }
    unsafe {
        let _ = RoInitialize(RO_INIT_SINGLETHREADED);
        let _q = CreateDispatcherQueueController(DispatcherQueueOptions { dwSize: size_of::<DispatcherQueueOptions>() as u32, threadType: DQTYPE_THREAD_CURRENT, apartmentType: DQTAT_COM_NONE })?;
        let inst: HINSTANCE = GetModuleHandleW(None)?.into();
        RegisterClassExW(&WNDCLASSEXW { cbSize: size_of::<WNDCLASSEXW>() as u32, lpfnWndProc: Some(proc), hInstance: inst, lpszClassName: w!("Behind"), ..Default::default() });
        println!("effects wanted {:?}", UISettings::new()?.AdvancedEffectsEnabled());
        let caps = windows::UI::Composition::CompositionCapabilities::GetForCurrentView();
        println!("capabilities: supported {:?} fast {:?}", caps.as_ref().map(|c| c.AreEffectsSupported()), caps.as_ref().map(|c| c.AreEffectsFast()));
        let c = Compositor::new()?;
        let set: Option<unsafe extern "system" fn(HWND, *mut Data) -> BOOL> = std::mem::transmute(GetProcAddress(GetModuleHandleW(w!("user32.dll"))?, s!("SetWindowCompositionAttribute")));
        let mut keep: Vec<DesktopWindowTarget> = vec![];
        // attribute, accent, system backdrop, host brush, no redirection
        let ways = [(true, 0, 0, true, true), (true, 5, 0, true, true), (false, 5, 0, true, true), (true, 0, 0, true, false), (true, 0, 3, false, true), (true, 0, 2, false, true), (false, 4, 0, false, true), (false, 3, 0, false, true)];
        for (i, (attr, accent, system, host, plain)) in ways.into_iter().enumerate() {
            let h = CreateWindowExW(if plain { WS_EX_NOREDIRECTIONBITMAP } else { Default::default() }, w!("Behind"), &HSTRING::from(format!("{i}")), WS_OVERLAPPEDWINDOW, 20 + 390 * (i as i32 % 4), 20 + 410 * (i as i32 / 4), 380, 400, None, None, Some(inst), None)?;
            let on = BOOL(1);
            let a = attr.then(|| DwmSetWindowAttribute(h, DWMWA_USE_HOSTBACKDROPBRUSH, &on as *const _ as _, 4));
            let s = (system > 0).then(|| { let _ = DwmExtendFrameIntoClientArea(h, &MARGINS { cxLeftWidth: -1, cxRightWidth: -1, cyTopHeight: -1, cyBottomHeight: -1 }); DwmSetWindowAttribute(h, DWMWA_SYSTEMBACKDROP_TYPE, &system as *const i32 as _, 4) });
            let p = (accent > 0).then(|| { let mut d = Accent { state: accent, flags: 2, color: 0x40FF_FFFF, anim: 0 }; set.map(|f| f(h, &mut Data { attr: 19, data: &mut d, size: size_of::<Accent>() }).as_bool()) });
            let t = c.cast::<ICompositorDesktopInterop>()?.CreateDesktopWindowTarget(h, false)?;
            let root = c.CreateContainerVisual()?; root.SetRelativeSizeAdjustment(Vector2::new(1.0, 1.0))?;
            if host { let v = c.CreateSpriteVisual()?; v.SetRelativeSizeAdjustment(Vector2::new(1.0, 1.0))?; v.SetBrush(&c.CreateHostBackdropBrush()?)?; root.Children()?.InsertAtTop(&v)?; }
            let dot = c.CreateSpriteVisual()?; dot.SetSize(Vector2::new(60.0, 60.0))?; dot.SetBrush(&c.CreateColorBrushWithColor(Color { A: 255, R: 255, G: 90, B: 0 })?)?; root.Children()?.InsertAtTop(&dot)?;
            t.SetRoot(&root)?; keep.push(t);
            let _ = ShowWindow(h, SW_SHOWNOACTIVATE);
            println!("{i}: attribute {a:?} accent {accent} {p:?} system {system} {s:?} host {host} no redirection {plain}");
        }
        SetTimer(None, 0, 9000, None);
        let mut m = MSG::default();
        while GetMessageW(&mut m, None, 0, 0).as_bool() { if m.message == WM_TIMER && m.hwnd.0.is_null() { break; } DispatchMessageW(&m); }
    }
    Ok(())
}
