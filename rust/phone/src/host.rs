//! What Kotlin calls. Pictures are drawn on one thread, everything else comes from the main one.
use crate::gl::{Page, Pages, ground, top_colour};
use egui_glow::{Painter, glow};
use frost::{Cmd, Config, Event, Form, Frost, egui::{self, ImeEvent, Key, Modifiers, PointerButton, RawInput, Rect, pos2, vec2}};
use jni::{JNIEnv, objects::{JByteArray, JClass, JFloatArray, JObjectArray, JString}, sys::{jboolean, jfloat, jint, jstring}};
use std::{sync::{Arc, Mutex, MutexGuard}, time::Instant};

struct Brain { ctx: egui::Context, frost: Frost, events: Vec<egui::Event>, scale: f32, start: Instant, area: Rect, typing: bool }
/// `fresh` is a page whose picture changed since its top was last looked at, `looked` when that was and what was there.
struct Hand { painter: Painter, pages: Pages, fresh: Option<u32>, looked: (f64, u32, [u8; 3]), ground: (u32, Option<[u8; 3]>) }
// Brain is only touched with its lock held, Hand only on the drawing thread
struct Own<T>(T);
unsafe impl<T> Send for Own<T> {}

static BRAIN: Mutex<Option<Own<Brain>>> = Mutex::new(None);
static HAND: Mutex<Option<Own<Hand>>> = Mutex::new(None);

fn hold<T>(m: &'static Mutex<Option<Own<T>>>) -> MutexGuard<'static, Option<Own<T>>> { m.lock().unwrap_or_else(|e| e.into_inner()) }
fn brain<R>(f: impl FnOnce(&mut Brain) -> R) -> Option<R> { hold(&BRAIN).as_mut().map(|b| f(&mut b.0)) }
fn text(env: &mut JNIEnv, s: &JString) -> String { env.get_string(s).map(|s| s.into()).unwrap_or_default() }

#[link(name = "EGL")]
unsafe extern "C" { fn eglGetProcAddress(name: *const std::ffi::c_char) -> *const std::ffi::c_void; }
#[link(name = "log")]
unsafe extern "C" { fn __android_log_write(level: i32, tag: *const std::ffi::c_char, text: *const std::ffi::c_char) -> i32; }
fn log(s: &str) { if let Ok(s) = std::ffi::CString::new(s) { unsafe { __android_log_write(6, c"Frost".as_ptr(), s.as_ptr()); } } }

#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_start(mut env: JNIEnv, _: JClass, dir: JString, version: JString, polish: jboolean, clock: jint, fonts: JObjectArray) {
    let mut have = hold(&BRAIN);
    // the window may come and go; Frost stays
    if have.is_some() { return; }
    std::panic::set_hook(Box::new(|i| log(&i.to_string())));
    frost::app::CLOCK.store(clock, std::sync::atomic::Ordering::Relaxed);
    let mut files = vec![];
    for i in 0..env.get_array_length(&fonts).unwrap_or(0) { if let Ok(f) = env.get_object_array_element(&fonts, i) { let p = text(&mut env, &f.into()); files.extend(std::fs::read(p).ok()); } }
    let ctx = egui::Context::default();
    // a finger is less steady than a mouse
    ctx.options_mut(|o| { o.max_passes = std::num::NonZeroUsize::MIN; o.input_options.max_click_dist = 10.0; });
    let cfg = Config { dir: text(&mut env, &dir).into(), form: Form::Phone, version: text(&mut env, &version), system_polish: polish != 0, fonts: files };
    let mut frost = Frost::new(&ctx, cfg);
    frost.can_clear = true;
    *have = Some(Own(Brain { ctx, frost, events: vec![], scale: 3.0, start: Instant::now(), area: Rect::ZERO, typing: false }));
}

/// A new place to draw. False when the old pictures are gone, which only a fresh start mends.
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_surface(_: JNIEnv, _: JClass) -> jboolean {
    let mut hand = hold(&HAND);
    if hand.is_some() { return 0; }
    let gl = Arc::new(unsafe { glow::Context::from_loader_function_cstr(|n| eglGetProcAddress(n.as_ptr()) as *const _) });
    let made = Painter::new(gl.clone(), "", None, true).map_err(|e| e.to_string()).and_then(|painter| Ok(Hand { painter, pages: Pages::new(gl)?, fresh: None, looked: (0.0, 0, [0; 3]), ground: (0, None) }));
    match made { Ok(h) => { *hand = Some(Own(h)); 1 } Err(e) => { log(&e); 0 } }
}

#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_page(env: JNIEnv, _: JClass, id: jint, tex: jint, turn: JFloatArray) {
    let mut m = [0f32; 16];
    let _ = env.get_float_array_region(&turn, 0, &mut m);
    if let Some(h) = hold(&HAND).as_mut() { if tex == 0 { h.0.pages.all.remove(&(id as u32)); } else { h.0.pages.all.insert(id as u32, Page { tex: tex as u32, turn: m }); h.0.fresh = Some(id as u32); } }
}

/// Draws one picture. Answers with what Kotlin has to do: `{cmds, pages, typing, dark, clear, blur, foot, base, next, area}`.
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_frame(env: JNIEnv, _: JClass, w: jint, h: jint, scale: jfloat, top: jfloat, bottom: jfloat, dark: jboolean) -> jstring {
    let mut hand = hold(&HAND);
    let Some(hand) = hand.as_mut().map(|h| &mut h.0) else { return std::ptr::null_mut() };
    let mut held = hold(&BRAIN);
    let Some(b) = held.as_mut().map(|b| &mut b.0) else { return std::ptr::null_mut() };
    b.scale = scale;
    b.frost.insets = (top / scale, bottom / scale);
    // nothing but a keyboard is this tall
    b.frost.page_keys = b.frost.insets.1 > 120.0 && !b.typing && b.frost.current().is_some();
    b.frost.system_dark = dark != 0;
    let input = RawInput {
        screen_rect: Some(Rect::from_min_size(Default::default(), vec2(w as f32, h as f32) / scale)), time: Some(b.start.elapsed().as_secs_f64()), events: std::mem::take(&mut b.events), focused: true, max_texture_side: Some(4096),
        viewports: std::iter::once((egui::ViewportId::ROOT, egui::ViewportInfo { native_pixels_per_point: Some(scale), ..Default::default() })).collect(), ..Default::default()
    };
    let mut frame = None;
    let (ctx, frost) = (b.ctx.clone(), &mut b.frost);
    let mut out = ctx.run_ui(input, |ui| frame = Some(frost.frame(ui)));
    let frame = frame.unwrap();
    b.area = frame.area;
    let typing = out.platform_output.ime.is_some();
    b.typing = typing;
    let next = out.viewport_output.get(&egui::ViewportId::ROOT).map_or(f64::MAX, |v| v.repaint_delay.as_secs_f64());
    let prims = ctx.tessellate(std::mem::take(&mut out.shapes), out.pixels_per_point);
    // pictures of pages are taken here, where the pages are
    let (snaps, cmds): (Vec<Cmd>, Vec<Cmd>) = frame.cmds.iter().cloned().partition(|c| matches!(c, Cmd::Snap { .. }));
    let now = b.start.elapsed().as_secs_f64();
    drop(held);

    let mut news = vec![];
    for c in snaps { if let Cmd::Snap { id } = c && let Some((w, h, rgba)) = hand.pages.snap(id, frame.area, 540) {
        news.push(Event::Snapshot { id, w, h, rgba });
    } }
    // the strip above the page follows the colour of its top
    let mut soon = f64::MAX;
    // (one that isn't drawn yet is seen through, and has no colour of its own)
    if let Some(id) = hand.fresh && frame.pages.iter().any(|p| p.id == id && p.alpha > 0.0) {
        if now - hand.looked.0 > 0.4 {
            hand.fresh = None;
            hand.looked.0 = now;
            if let Some((w, _, rgba)) = hand.pages.snap(id, frame.area, 48) {
                let c = top_colour(w, &rgba[..w * 4]);
                let rgb = [c.r(), c.g(), c.b()];
                if (hand.looked.1, hand.looked.2) != (id, rgb) { hand.looked = (now, id, rgb); news.push(Event::TopColor { id, rgb }); }
                let was = hand.ground;
                hand.ground = (id, ground(&rgba, was.1.filter(|_| was.0 == id)));
                if hand.ground != was && let Some(rgb) = hand.ground.1 { news.push(Event::Ground { id, rgb }); }
            }
        } else { soon = 0.41 - (now - hand.looked.0); }
    }
    let again = !news.is_empty();
    if again { brain(|b| for e in news { b.frost.event(&b.ctx, e); }); }
    hand.pages.draw(&frame, w, h, scale);
    hand.painter.paint_and_update_textures([w as u32, h as u32], out.pixels_per_point, &prims, &mut out.textures_delta);

    let copied: Vec<&String> = out.platform_output.commands.iter().filter_map(|c| if let egui::OutputCommand::CopyText(t) = c { Some(t) } else { None }).collect();
    let a = frame.area;
    let v = serde_json::json!({
        "cmds": cmds, "copied": copied, "pages": frame.pages.iter().map(|p| p.id).collect::<Vec<_>>(), "typing": typing, "dark": frame.dark, "clear": frame.clear, "blur": (frame.blur * scale) as i32,
        "foot": 0.299 * frame.base.r() as f32 + 0.587 * frame.base.g() as f32 + 0.114 * frame.base.b() as f32 > 150.0,
        "base": u32::from_be_bytes([255, frame.brow.r(), frame.brow.g(), frame.brow.b()]) as i32,
        "next": if again { 0.0 } else if next.min(soon) < 3600.0 { next.min(soon) } else { -1.0 },
        "area": [(a.left() * scale).round() as i32, (a.top() * scale).round() as i32, (a.width() * scale).round() as i32, (a.height() * scale).round() as i32],
    });
    env.new_string(v.to_string()).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// Whether a touch that starts here is for the interface; if not, it is for the page.
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_takes(_: JNIEnv, _: JClass, x: jfloat, y: jfloat) -> jboolean { brain(|b| b.frost.takes(pos2(x, y) / b.scale)).unwrap_or(true) as jboolean }

/// 0 down, 1 up, 2 move, 3 taken away.
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_touch(_: JNIEnv, _: JClass, what: jint, x: jfloat, y: jfloat) {
    brain(|b| {
        let pos = pos2(x, y) / b.scale;
        let press = |pressed| egui::Event::PointerButton { pos, button: PointerButton::Primary, pressed, modifiers: Modifiers::NONE };
        match what {
            0 => b.events.extend([egui::Event::PointerMoved(pos), press(true)]),
            1 => b.events.extend([egui::Event::PointerMoved(pos), press(false), egui::Event::PointerGone]),
            2 => b.events.push(egui::Event::PointerMoved(pos)),
            _ => b.events.push(egui::Event::PointerGone),
        }
    });
}

#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_event(mut env: JNIEnv, _: JClass, json: JString) {
    let s = text(&mut env, &json);
    match serde_json::from_str::<Event>(&s) { Ok(e) => { brain(|b| b.frost.event(&b.ctx, e)); } Err(e) => log(&format!("{e}: {s}")) }
}
/// A site's icon.
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_icon(mut env: JNIEnv, _: JClass, id: jint, url: JString, w: jint, h: jint, rgba: JByteArray) {
    let url = text(&mut env, &url);
    if let Ok(rgba) = env.convert_byte_array(&rgba) && rgba.len() == (w * h * 4) as usize { brain(|b| b.frost.event(&b.ctx, Event::Icon { id: id as u32, url, w: w as usize, h: h as usize, rgba })); }
}

/// From the keyboard on the screen: 0 finished text, 1 text still being written, 2 delete `n` before, 3 enter, 4 delete `n` after.
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_write(mut env: JNIEnv, _: JClass, what: jint, s: JString, n: jint) {
    let s = text(&mut env, &s);
    brain(|b| {
        let mut key = |key, times| for _ in 0..times { for pressed in [true, false] { b.events.push(egui::Event::Key { key, physical_key: None, pressed, repeat: false, modifiers: Modifiers::NONE }); } };
        match what {
            0 => b.events.push(egui::Event::Ime(ImeEvent::Commit(s))),
            1 => b.events.push(egui::Event::Ime(ImeEvent::Preedit { text: s, active_range_chars: None })),
            2 => key(Key::Backspace, n),
            3 => key(Key::Enter, 1),
            _ => key(Key::Delete, n),
        }
    });
}
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_paste(mut env: JNIEnv, _: JClass, s: JString) { let s = text(&mut env, &s); brain(|b| b.events.push(egui::Event::Paste(s))); }

#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_back(_: JNIEnv, _: JClass) -> jboolean { brain(|b| b.frost.go_back()).unwrap_or(false) as jboolean }
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_open(mut env: JNIEnv, _: JClass, url: JString) { let u = text(&mut env, &url); brain(|b| b.frost.open(&u, false, false)); }
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_save(_: JNIEnv, _: JClass) { brain(|b| b.frost.save()); }
#[unsafe(no_mangle)]
extern "system" fn Java_app_frost_phone_Native_prefs(env: JNIEnv, _: JClass) -> jstring {
    let s = brain(|b| {
        let mut v = serde_json::to_value(&b.frost.store.prefs).unwrap_or_default();
        v["strip"] = serde_json::json!(frost::urls::TRACKING.as_slice());
        v.to_string()
    }).unwrap_or_default();
    env.new_string(s).map_or(std::ptr::null_mut(), |s| s.into_raw())
}
