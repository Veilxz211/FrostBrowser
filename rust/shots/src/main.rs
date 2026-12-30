//! Draws the interface without a screen or a GPU: `shots <folder> [scene...]`.
//! Pages are stand-ins; the blur under the bar is a plain box blur.
use frost::{Cmd, Config, Event, Form, Frame, Frost, egui, store::{Link, Side, Style, TabLook}};
use egui::{Color32, Context, Key, Modifiers, PointerButton, Pos2, RawInput, Rect, TextureId, epaint::{ImageData, Primitive}, pos2, vec2};
use std::{collections::HashMap, path::PathBuf};

struct Tex { w: usize, h: usize, px: Vec<Color32> }
impl Tex {
    fn at(&self, u: f32, v: f32) -> [f32; 4] {
        let (x, y) = ((u * self.w as f32 - 0.5).clamp(0.0, (self.w - 1) as f32), (v * self.h as f32 - 0.5).clamp(0.0, (self.h - 1) as f32));
        let (x0, y0) = (x as usize, y as usize);
        let (x1, y1) = ((x0 + 1).min(self.w - 1), (y0 + 1).min(self.h - 1));
        let (fx, fy) = (x.fract(), y.fract());
        let g = |x: usize, y: usize| self.px[y * self.w + x].to_array().map(|c| c as f32);
        let (a, b, c, d) = (g(x0, y0), g(x1, y0), g(x0, y1), g(x1, y1));
        std::array::from_fn(|i| (a[i] * (1.0 - fx) + b[i] * fx) * (1.0 - fy) + (c[i] * (1.0 - fx) + d[i] * fx) * fy)
    }
}

struct Canvas { w: usize, h: usize, px: Vec<[f32; 3]>, scale: f32 }
impl Canvas {
    fn triangle(&mut self, v: [&egui::epaint::Vertex; 3], tex: &Tex, clip: Rect) {
        let p = v.map(|v| (v.pos.x * self.scale, v.pos.y * self.scale));
        let area = (p[1].0 - p[0].0) * (p[2].1 - p[0].1) - (p[2].0 - p[0].0) * (p[1].1 - p[0].1);
        if area.abs() < 1e-6 { return; }
        let c = v.map(|v| v.color.to_array().map(|c| c as f32));
        let f = |a: [f32; 3], lo: bool| if lo { a[0].min(a[1]).min(a[2]) } else { a[0].max(a[1]).max(a[2]) };
        let (xs, ys) = (p.map(|p| p.0), p.map(|p| p.1));
        let x0 = f(xs, true).max(clip.left() * self.scale).max(0.0).floor() as usize;
        let x1 = f(xs, false).min(clip.right() * self.scale).min(self.w as f32).ceil() as usize;
        let y0 = f(ys, true).max(clip.top() * self.scale).max(0.0).floor() as usize;
        let y1 = f(ys, false).min(clip.bottom() * self.scale).min(self.h as f32).ceil() as usize;
        let edge = |a: (f32, f32), b: (f32, f32), q: (f32, f32)| ((b.0 - a.0) * (q.1 - a.1) - (b.1 - a.1) * (q.0 - a.0)) / area;
        // shared edges belong to one side only
        let own = |a: (f32, f32), b: (f32, f32)| { let (dx, dy) = if area > 0.0 { (b.0 - a.0, b.1 - a.1) } else { (a.0 - b.0, a.1 - b.1) }; dy < 0.0 || (dy == 0.0 && dx > 0.0) };
        let o = [own(p[1], p[2]), own(p[2], p[0]), own(p[0], p[1])];
        for y in y0..y1.min(self.h) {
            for x in x0..x1.min(self.w) {
                let q = (x as f32 + 0.5, y as f32 + 0.5);
                if q.0 < clip.left() * self.scale || q.0 >= clip.right() * self.scale || q.1 < clip.top() * self.scale || q.1 >= clip.bottom() * self.scale { continue; }
                let w = [edge(p[1], p[2], q), edge(p[2], p[0], q), edge(p[0], p[1], q)];
                if (0..3).any(|i| w[i] < 0.0 || (w[i] == 0.0 && !o[i])) { continue; }
                let mix = |k: usize| w[0] * c[0][k] + w[1] * c[1][k] + w[2] * c[2][k];
                let u = w[0] * v[0].uv.x + w[1] * v[1].uv.x + w[2] * v[2].uv.x;
                let t = w[0] * v[0].uv.y + w[1] * v[1].uv.y + w[2] * v[2].uv.y;
                let t = tex.at(u, t);
                let a = mix(3) * t[3] / 255.0;
                let d = &mut self.px[y * self.w + x];
                for k in 0..3 { d[k] = mix(k) * t[k] / 255.0 + d[k] * (1.0 - a / 255.0); }
            }
        }
    }
    fn inside(r: Rect, rad: f32, q: Pos2) -> f32 {
        let d = (q - r.center()).abs() - r.size() / 2.0 + vec2(rad, rad);
        let out = vec2(d.x.max(0.0), d.y.max(0.0)).length() + d.x.max(d.y).min(0.0) - rad;
        (0.5 - out).clamp(0.0, 1.0)
    }
    fn blur(&mut self, r: Rect, rad: f32, alpha: f32) {
        let s = self.scale;
        let big = r.expand(4.0);
        let (x0, y0) = ((big.left() * s).max(0.0) as usize, (big.top() * s).max(0.0) as usize);
        let (x1, y1) = (((big.right() * s) as usize).min(self.w), ((big.bottom() * s) as usize).min(self.h));
        let k = (18.0 * s) as i64;
        let mut from: Vec<[f32; 3]> = self.px.clone();
        for _ in 0..2 {
            for side in [true, false] {
                let src = from.clone();
                for y in y0..y1 { for x in x0..x1 {
                    let (mut sum, mut n) = ([0.0; 3], 0.0);
                    let mut i = -k;
                    while i <= k {
                        let (xx, yy) = if side { ((x as i64 + i).clamp(0, self.w as i64 - 1), y as i64) } else { (x as i64, (y as i64 + i).clamp(0, self.h as i64 - 1)) };
                        let c = src[yy as usize * self.w + xx as usize];
                        for j in 0..3 { sum[j] += c[j]; }
                        n += 1.0;
                        i += 4;
                    }
                    from[y * self.w + x] = sum.map(|v| v / n);
                } }
            }
        }
        for y in y0..y1 { for x in x0..x1 {
            let a = Self::inside(r, rad, pos2((x as f32 + 0.5) / s, (y as f32 + 0.5) / s)) * alpha;
            let i = y * self.w + x;
            for j in 0..3 { self.px[i][j] += (from[i][j] - self.px[i][j]) * a; }
        } }
    }
    fn save(&self, path: PathBuf) {
        let f = std::io::BufWriter::new(std::fs::File::create(path).unwrap());
        let mut e = png::Encoder::new(f, self.w as u32, self.h as u32);
        e.set_color(png::ColorType::Rgb);
        e.set_depth(png::BitDepth::Eight);
        let px: Vec<u8> = self.px.iter().flat_map(|c| c.map(|v| v.clamp(0.0, 255.0) as u8)).collect();
        e.write_header().unwrap().write_image_data(&px).unwrap();
    }
}

/// A made-up news page: some boxes of colour and lines of grey.
fn page(id: u32, w: usize, h: usize, dark: bool) -> Vec<u8> {
    let bg = if dark { [24, 26, 32] } else { [255, 255, 255] };
    let ink = if dark { [120, 126, 140] } else { [168, 174, 186] };
    let hue = |i: u32| { let c: Color32 = egui::ecolor::Hsva::new(((id * 97 + i * 53) % 360) as f32 / 360.0, 0.62, 0.86, 1.0).into(); [c.r(), c.g(), c.b()] };
    let mut v = Vec::with_capacity(w * h * 4);
    let (cw, rh) = (w / 4, w / 5);
    for y in 0..h { for x in 0..w {
        let (fx, fy) = (x as f32 / w as f32, y as f32 / w as f32);
        let c = if fy < 0.045 { hue(0) } else {
            let (i, j) = (x / cw, ((fy - 0.06).max(0.0) * w as f32) as usize / rh);
            let (u, t) = ((x % cw) as f32 / cw as f32, (((fy - 0.06).max(0.0) * w as f32) as usize % rh) as f32 / rh as f32);
            if fy < 0.06 || !(0.05..0.95).contains(&u) { bg }
            else if t < 0.60 { let c = hue((i + 4 * j) as u32 + 1); let k = 1.0 - 0.35 * (u + t) / 2.0; c.map(|v| (v as f32 * k) as u8) }
            else if (0.66..0.71).contains(&t) || (0.76..0.81).contains(&t) && u < 0.7 { ink } else { bg }
        };
        let _ = fx;
        v.extend_from_slice(&[c[0], c[1], c[2], 255]);
    } }
    v
}

struct Stage { ctx: Context, frost: Frost, tex: HashMap<TextureId, Tex>, pages: HashMap<u32, Tex>, time: f64, events: Vec<egui::Event>, size: egui::Vec2, scale: f32, out: PathBuf, last: Option<(Frame, Vec<egui::ClippedPrimitive>)>, grounds: HashMap<u32, [u8; 3]>, log: Vec<Cmd>, pointer: Pos2, slow: bool }

impl Stage {
    fn new(name: &str, out: PathBuf, form: Form, dark: bool, fill: impl FnOnce(&mut frost::store::Store)) -> Self {
        let dir = std::env::temp_dir().join(format!("frost-shots-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        { let mut s = frost::store::Store::open(&dir); fill(&mut s); s.prefs.reduce_motion = false; s.touch_prefs(); s.save(); }
        let ctx = Context::default();
        let mut frost = Frost::new(&ctx, Config { dir, form, version: "0.1.0".into(), system_polish: true, fonts: vec![] });
        frost.system_dark = dark;
        if form == Form::Phone { frost.insets = (30.0, 16.0); }
        let size = if form == Form::Phone { vec2(400.0, 860.0) } else { vec2(1280.0, 800.0) };
        Stage { ctx, frost, tex: HashMap::new(), pages: HashMap::new(), time: 0.0, events: vec![], size, scale: if form == Form::Phone { 1.5 } else { 1.0 }, out, last: None, grounds: HashMap::new(), slow: false, log: vec![], pointer: pos2(0.0, 0.0) }
    }
    fn step(&mut self, n: usize) { for _ in 0..n { self.one(); } }
    fn one(&mut self) {
        self.time += 1.0 / 60.0;
        let input = RawInput { screen_rect: Some(Rect::from_min_size(Pos2::ZERO, self.size)), time: Some(self.time), events: std::mem::take(&mut self.events), focused: true, viewports: std::iter::once((egui::ViewportId::ROOT, egui::ViewportInfo { native_pixels_per_point: Some(self.scale), ..Default::default() })).collect(), ..Default::default() };
        let mut f = None;
        let frost = &mut self.frost;
        let mut out = self.ctx.run_ui(input, |ui| f = Some(frost.frame(ui)));
        let f = f.unwrap();
        for (id, d) in std::mem::take(&mut out.textures_delta.set) {
            for d in &d { self.upload(id, d); }
        }
        for id in std::mem::take(&mut out.textures_delta.free) { self.tex.remove(&id); }
        for c in &f.cmds { self.answer(c.clone()); }
        self.log.extend(f.cmds.iter().cloned());
        for s in &mut out.shapes { frost::draw::even(&mut s.shape, out.pixels_per_point); }
        let prims = self.ctx.tessellate(out.shapes, out.pixels_per_point);
        self.last = Some((f, prims));
    }
    fn upload(&mut self, id: TextureId, d: &egui::epaint::ImageDelta) {
        let ImageData::Color(i) = &d.image;
        match d.pos {
            None => { self.tex.insert(id, Tex { w: i.resolution()[0], h: i.resolution()[1], px: i.pixels().to_vec() }); }
            Some([x, y]) => { let t = self.tex.get_mut(&id).unwrap(); for r in 0..i.resolution()[1] { let at = (y + r) * t.w + x; t.px[at..at + i.resolution()[0]].copy_from_slice(&i.pixels()[r * i.resolution()[0]..(r + 1) * i.resolution()[0]]); } }
        }
    }
    /// A platform that does what it is asked at once.
    fn answer(&mut self, c: Cmd) {
        let ctx = self.ctx.clone();
        let (w, h) = (640usize, 383usize);
        let h = if self.size.x < 500.0 { 1300 } else { h };
        match c {
            Cmd::Open { id, url, .. } => {
                let dark = self.frost.system_dark && id % 2 == 0;
                let px = page(id, w, h, dark);
                let bg = if dark { [24, 26, 32] } else { [255, 255, 255] };
                self.frost.event(&ctx, Event::Ground { id, rgb: bg });
                self.grounds.insert(id, bg);
                self.pages.insert(id, Tex { w, h, px: px.chunks(4).map(|c| Color32::from_rgb(c[0], c[1], c[2])).collect() });
                self.frost.event(&ctx, Event::Url { id, url: url.clone() });
                self.frost.event(&ctx, Event::TopColor { id, rgb: [px[0], px[1], px[2]] });
                self.frost.event(&ctx, Event::History { id, back: true, forward: false });
                self.frost.event(&ctx, Event::Painted { id });
                if !self.slow { self.frost.event(&ctx, Event::Finished { id, error: None }); }
            }
            Cmd::Snap { id } => if let Some(t) = self.pages.get(&id) { let rgba = t.px.iter().flat_map(|c| c.to_array()).collect(); let (w, h) = (t.w, t.h); self.frost.event(&ctx, Event::Snapshot { id, w, h, rgba }); },
            Cmd::Suggest { turn, .. } => self.frost.event(&ctx, Event::Suggestions { turn, words: vec!["kotlet schabowy".into(), "kot brytyjski".into(), "koty do adopcji".into()] }),
            Cmd::Find { id, .. } => self.frost.event(&ctx, Event::Found { id, at: 3, of: 14 }),
            _ => {}
        }
    }
    fn shot(&mut self, name: &str) {
        let (w, h) = ((self.size.x * self.scale) as usize, (self.size.y * self.scale) as usize);
        let (f, prims) = self.last.as_ref().unwrap();
        let b = f.base;
        // a made-up desktop, already blurred
        let wall = |i: usize| {
            let (x, y) = ((i % w) as f32 / w as f32, (i / w) as f32 / h as f32);
            let s = ((x * 5.0 + y * 3.0).sin() + (y * 6.0 - x * 2.0).cos() + 2.0) / 4.0;
            [20.0 + 220.0 * s * x, 70.0 + 110.0 * s, 210.0 - 130.0 * x * s]
        };
        let own = [b.r() as f32, b.g() as f32, b.b() as f32];
        let mut c = Canvas { w, h, px: (0..w * h).map(|i| if f.veil < 1.0 { let v = wall(i); [0, 1, 2].map(|k| v[k] + (own[k] - v[k]) * f.veil) } else { own }).collect(), scale: self.scale };
        for l in &f.pages {
            let Some(t) = self.pages.get(&l.id) else { continue };
            for y in 0..h { for x in 0..w {
                let q = pos2((x as f32 + 0.5) / self.scale, (y as f32 + 0.5) / self.scale);
                let a = Canvas::inside(l.rect, l.radius, q) * l.alpha;
                if a <= 0.0 { continue; }
                let u = (q.x - l.rect.left()) / l.rect.width();
                let v = (q.y - l.rect.top()) / l.rect.width() * t.w as f32 / t.h as f32;
                let s = t.at(u, v.min(1.0));
                let d = &mut c.px[y * w + x];
                let g = l.ground.to_array();
                if l.solid > 0.0 { for k in 0..3 { d[k] += (g[k] as f32 - d[k]) * a * l.solid; } }
                // a see-through page has no ground of its own
                let bg = self.grounds[&l.id];
                let a = if f.clear { a * ((0..3).map(|k| (s[k] - bg[k] as f32).abs()).sum::<f32>() / 60.0).min(1.0) } else { a };
                for k in 0..3 { d[k] += (s[k] - d[k]) * a; }
            } }
        }
        for r in &f.frosts { if r.alpha > 0.02 { c.blur(r.rect, r.radius, r.alpha); } }
        for p in prims {
            let Primitive::Mesh(m) = &p.primitive else { continue };
            let Some(t) = self.tex.get(&m.texture_id) else { panic!("{name}: a picture is missing") };
            for i in m.indices.chunks(3) { c.triangle([&m.vertices[i[0] as usize], &m.vertices[i[1] as usize], &m.vertices[i[2] as usize]], t, p.clip_rect); }
        }
        // where the finger is
        if self.ctx.input(|i| i.pointer.primary_down()) {
            for k in 0..260 { let q = self.pointer + egui::Vec2::angled(k as f32 / 260.0 * std::f32::consts::TAU) * 11.0; let (x, y) = ((q.x * self.scale) as usize, (q.y * self.scale) as usize); if x < w && y < h { c.px[y * w + x] = [255.0, 40.0, 160.0]; } }
        }
        c.save(self.out.join(format!("{name}.png")));
    }
    fn to(&mut self, p: Pos2) { self.pointer = p; self.events.push(egui::Event::PointerMoved(p)); }
    fn button(&mut self, down: bool, b: PointerButton) { self.events.push(egui::Event::PointerButton { pos: self.pointer, button: b, pressed: down, modifiers: Modifiers::NONE }); }
    fn click(&mut self, p: Pos2) { self.to(p); self.one(); self.button(true, PointerButton::Primary); self.one(); self.button(false, PointerButton::Primary); self.one(); }
    /// A click as a person makes it: the button stays down for a moment.
    fn slow_click(&mut self, p: Pos2) { self.to(p); self.step(3); self.button(true, PointerButton::Primary); self.step(9); self.button(false, PointerButton::Primary); self.step(2); }
    fn drag(&mut self, from: Pos2, to: Pos2, n: usize, name: Option<&str>) {
        self.to(from); self.one(); self.button(true, PointerButton::Primary); self.one();
        for i in 1..=n { self.to(from + (to - from) * i as f32 / n as f32); self.one(); if let Some(s) = name && i % 5 == 0 { self.shot(&format!("{s}_{i:02}")); } }
    }
    fn drop(&mut self) { self.button(false, PointerButton::Primary); self.one(); }
    fn type_in(&mut self, t: &str) { for c in t.chars() { self.events.push(egui::Event::Text(c.into())); self.one(); } }
    fn key(&mut self, k: Key, m: Modifiers) -> bool { self.frost.key(k, m) }
    fn enter(&mut self) { self.events.push(egui::Event::Key { key: Key::Enter, physical_key: None, pressed: true, repeat: false, modifiers: Modifiers::NONE }); }
    fn bar(&self) -> (Rect, Pos2) { self.frost.bar_place() }
}

fn some(s: &mut frost::store::Store) {
    for (u, t) in [("https://www.youtube.com/", "YouTube"), ("https://github.com/", "GitHub"), ("https://onet.pl/", "Onet"), ("https://allegro.pl/", "Allegro"), ("https://pl.wikipedia.org/", "Wikipedia")] { s.toggle_favorite(u, t); }
    for (u, t, n) in [("https://www.filmweb.pl/", "Filmweb – filmy takie jak Ty!", 6), ("https://kotlinlang.org/", "Kotlin Programming Language", 4), ("https://pl.wikipedia.org/wiki/Kot_domowy", "Kot domowy – Wikipedia", 2), ("https://www.rust-lang.org/", "Rust Programming Language", 9)] { for _ in 0..n { s.visit(u, t); } }
}
fn tabs(s: &mut frost::store::Store) {
    some(s);
    let l = |u: &str, t: &str| Link { url: u.into(), title: t.into() };
    s.set_session(frost::store::Session { tabs: vec![l("https://onet.pl/", "Onet – Jesteś na bieżąco"), l("https://github.com/Veilxz211/FrostBrowser", "Veilxz211/FrostBrowser"), l("https://www.youtube.com/watch?v=1", "Lofi do nauki – YouTube"), l("https://pl.wikipedia.org/wiki/Szron", "Szron – Wikipedia"), l("https://allegro.pl/", "Allegro – atrakcyjne ceny")], pin: None, selected: 0 });
}

fn main() {
    let mut args = std::env::args().skip(1);
    let out = PathBuf::from(args.next().unwrap_or("shots-out".into()));
    std::fs::create_dir_all(&out).unwrap();
    let only: Vec<String> = args.collect();
    let scenes: [(&str, fn(PathBuf)); 18] = [("pins", s_pins), ("glow", s_glow), ("trays", s_trays), ("safe", s_safe), ("link", s_link), ("calm", s_calm), ("top", s_top), ("tabs", s_tabs), ("clear", s_clear), ("page", s_page), ("looks", s_looks), ("start", s_start), ("menu", s_menu), ("cards", s_cards), ("search", s_search), ("panels", s_panels), ("popups", s_popups), ("phone", s_phone)];
    std::thread::scope(|t| for (name, f) in scenes { if only.is_empty() || only.iter().any(|o| o == name) { let out = out.clone(); t.spawn(move || f(out)); } });
}

fn s_page(out: PathBuf) {
    for dark in [false, true] {
        let n = |s: &str| format!("page_{s}{}", if dark { "_dark" } else { "" });
        let mut s = Stage::new(if dark { "pd" } else { "pl" }, out.clone(), Form::Desktop, dark, tabs);
        s.step(90); s.shot(&n("over"));
        if dark { continue; }
        s.key(Key::Tab, Modifiers::CTRL); s.step(6); s.shot("page_turn"); s.step(80);
        // the panel goes round the window
        for i in 0..4 { s.key(Key::B, Modifiers::ALT); if i == 0 { s.step(10); s.shot("page_moving"); } s.step(90); s.shot(&format!("page_side{i}")); }
    }
}
/// Every kind of bar on every side.
fn s_looks(out: PathBuf) {
    for (i, side) in [Side::Left, Side::Right, Side::Top, Side::Bottom].into_iter().enumerate() { for (j, style) in [Style::Over, Style::Cards, Style::Plain].into_iter().enumerate() {
        let look = [TabLook::Soft, TabLook::Color, TabLook::Line, TabLook::Outline][(i + j) % 4];
        let mut s = Stage::new(&format!("lk{i}{j}"), out.clone(), Form::Desktop, (i + j) % 2 == 1, |st| { tabs(st); st.prefs.side = side; st.prefs.style = style; st.prefs.tab_look = look; });
        s.frost.can_clear = j != 0 || i == 1;
        s.step(100); s.shot(&format!("looks_{i}{j}"));
    } }
    for dark in [false, true] {
        let mut s = Stage::new(if dark { "ld" } else { "ll" }, out.clone(), Form::Desktop, dark, |st| { tabs(st); st.prefs.slim = true; if dark { st.prefs.side = Side::Right; } });
        s.step(100); s.to(s.frost.tab_place(1).unwrap().center()); s.step(60); s.shot(if dark { "looks_slim_dark" } else { "looks_slim" });
    }
}
/// Passwords and addresses: moving in from Zen, the list, what comes up under a field and the question afterwards.
fn s_safe(out: PathBuf) {
    use frost::safe::{Brought, Item, Kind, Offer, Source};
    for (dark, n) in [(true, "safe"), (false, "safe_light")] {
        let mut s = Stage::new(n, out.clone(), Form::Desktop, dark, tabs);
        s.step(90); s.key(Key::U, Modifiers::ALT); s.step(60); s.shot(&format!("{n}_empty"));
        s.click(pos2(774.0, 484.0)); s.step(30);
        let zen = |name: &str, d: u64| Source { browser: if d > 9 { "Firefox" } else { "Zen" }.into(), name: name.into(), path: "p".into(), at: std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_secs() - 86400 * d };
        assert!(s.log.iter().any(|c| matches!(c, Cmd::FindSources)), "the button of the empty list");
        let c = s.ctx.clone();
        s.frost.event(&c, Event::Sources(vec![zen("Default (release)", 0), zen("default-release", 40)])); s.step(20); s.shot(&format!("{n}_move"));
        s.frost.event(&c, Event::Brought(Brought { trouble: Some(frost::safe::Trouble::Word), ..Default::default() })); s.step(20); s.shot(&format!("{n}_word"));
        let item = |id, t: &str, sub: &str| Item { id, title: t.into(), sub: sub.into(), url: format!("https://{t}") };
        s.frost.event(&c, Event::Keys { logins: vec![item(1, "accounts.google.com", "ola@example.com"), item(2, "allegro.pl", "ola_k"), item(3, "github.com", "ola"), item(4, "router.lan", ""), item(5, "youtube.com", "ola@example.com")], mails: vec!["ola@example.com".into(), "druga@example.org".into()], people: vec![Item { id: 9, title: "Ola Kos".into(), sub: "Długa 1, m. 2, 90-001, Łódź".into(), url: String::new() }] });
        s.frost.event(&c, Event::Brought(Brought { new: 184, same: 3, failed: 1, cards: 1, contacts: 4, favorites: vec![Link { url: "https://music.example/".into(), title: "Muzyka".into() }], pins: vec![Link { url: "https://music.example/".into(), title: "Muzyka".into() }], ..Default::default() })); s.step(20); s.shot(&format!("{n}_done"));
        s.to(pos2(774.0, 500.0)); s.events.push(egui::Event::MouseWheel { unit: egui::MouseWheelUnit::Point, delta: vec2(0.0, -900.0), modifiers: Modifiers::NONE, phase: egui::TouchPhase::Move, source: egui::MouseWheelSource::Wheel }); s.step(60); s.shot(&format!("{n}_done2"));
        s.key(Key::Escape, Modifiers::NONE); s.step(40); s.key(Key::U, Modifiers::ALT); s.step(60);
        s.to(pos2(1050.0, 292.0)); s.step(20); s.shot(&format!("{n}_list"));
        s.key(Key::Escape, Modifiers::NONE); s.step(40);
        let id = s.frost.current().unwrap().id;
        let list = vec![Offer { id: 0, kind: Kind::Login, title: "ola@example.com".into(), sub: "accounts.google.com".into() }, Offer { id: 1, kind: Kind::Login, title: "ola_k".into(), sub: "google.com".into() }];
        s.frost.event(&c, Event::Offers { id, at: [560.0, 300.0, 330.0, 44.0], list }); s.step(40);
        s.key(Key::ArrowDown, Modifiers::NONE); s.step(10); s.shot(&format!("{n}_offers"));
        s.enter(); s.step(3);
        assert!(s.log.iter().any(|c| matches!(c, Cmd::Fill { offer: 0, .. })), "chosen with the keyboard");
        s.step(30);
        s.frost.event(&c, Event::AskSave { id, token: 7, host: "allegro.pl".into(), name: "ola_k".into(), again: false }); s.step(60); s.shot(&format!("{n}_ask"));
        s.key(Key::Escape, Modifiers::NONE); s.step(40);
        s.key(Key::F, Modifiers::ALT); s.step(50); s.shot(&format!("{n}_menu"));
    }
}
fn s_link(out: PathBuf) {
    use frost::link::{Found, News, Peer};
    let (alt, none) = (Modifiers::ALT, Modifiers::NONE);
    for (dark, n) in [(true, "link"), (false, "link_light")] {
        let mut s = Stage::new(n, out.clone(), Form::Desktop, dark, tabs);
        let id = "ab".to_owned();
        s.step(90); s.key(Key::T, alt); s.step(60); s.shot(&format!("{n}_none"));
        s.frost.link_news(News::Found(vec![Found { id: id.clone(), name: "Samsung Galaxy S25".into(), addr: "10.0.0.2:47815".parse().unwrap() }]));
        s.step(20); s.shot(&format!("{n}_found"));
        s.frost.link_news(News::Code { name: "Samsung Galaxy S25".into(), code: "482913".into() });
        s.step(20); s.shot(&format!("{n}_code"));
        s.frost.link_news(News::Paired(Peer { id, name: "Samsung Galaxy S25".into(), key: "00".repeat(32), addr: None }));
        s.frost.link_news(News::Up { addr: "10.0.0.2:47815".parse().unwrap() });
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_secs();
        let far = |u: &str, t: &str, m: u64| serde_json::json!({ "url": u, "title": t, "at": now - m * 60 });
        s.frost.link_news(News::Msg(serde_json::json!({ "k": "tabs", "tabs": [far("https://store.steampowered.com/app/753640", "Outer Wilds na Steam", 2), far("https://pl.wikipedia.org/wiki/Szron", "Szron – Wikipedia, wolna encyklopedia", 14), far("https://www.youtube.com/watch?v=1", "Lofi do nauki – YouTube", 75), far("https://allegro.pl/", "Allegro – atrakcyjne ceny", 1600)] })));
        s.step(200); s.shot(&format!("{n}_tabs"));
        s.key(Key::Escape, none); s.step(40); s.shot(&format!("{n}_bar"));
        for _ in 0..8 { s.key(Key::W, Modifiers::CTRL); s.step(30); }
        s.step(60); s.shot(&format!("{n}_start"));
        s.key(Key::Comma, Modifiers::CTRL); s.step(60); s.click(frost::egui::pos2(436.0, 171.0 + 36.0 * 9.0 + 27.0)); s.step(30); s.shot(&format!("{n}_settings"));
    }
}
/// How things appear, picture after picture: they fade where they are.
fn s_calm(out: PathBuf) {
    let (ctrl, none) = (Modifiers::CTRL, Modifiers::NONE);
    let mut s = Stage::new("calm", out, Form::Desktop, true, tabs);
    s.step(90);
    for (name, k, m) in [("search", Key::T, ctrl), ("settings", Key::Comma, ctrl), ("menu", Key::F, Modifiers::ALT), ("find", Key::F, ctrl), ("turn", Key::Tab, ctrl)] {
        s.key(k, m);
        for i in 0..3 { s.step(if i == 0 { 2 } else { 3 }); s.shot(&format!("calm_{name}{i}")); }
        s.step(60); s.key(Key::Escape, none); s.step(4); s.shot(&format!("calm_{name}3")); s.step(60);
    }
}
/// The bar along the top, and the window without it.
fn s_top(out: PathBuf) {
    let mut s = Stage::new("top", out.clone(), Form::Desktop, true, |st| { tabs(st); st.prefs.slim = true; });
    s.frost.can_clear = true;
    s.step(100); s.shot("top_slim");
    let (ad, menu) = (s.frost.address_place(), s.frost.menu_place());
    assert!(ad.bottom() < 50.0 && menu.bottom() < 50.0 && (ad.center().x - 640.0).abs() < 1.0);
    assert!(s.frost.drags(pos2(ad.left() - 20.0, ad.center().y)) && !s.frost.drags(ad.center()) && !s.frost.drags(menu.center()) && !s.frost.takes(pos2(700.0, 300.0)));
    s.to(pos2(41.0 + 38.0, 25.0)); s.step(60); s.shot("top_tip");
    s.slow_click(pos2(41.0, 25.0)); s.step(6); s.shot("top_widening"); s.step(80); s.to(ad.center()); s.step(30); s.shot("top_wide");
    assert!(s.frost.dock_place().width() > 200.0);
    s.slow_click(ad.center()); s.step(7); s.shot("top_search_mid"); s.step(60); s.shot("top_search"); s.key(Key::Escape, Modifiers::NONE); s.step(60);
    s.key(Key::S, Modifiers::ALT); s.step(80);
    assert!(s.frost.dock_place().width() < 100.0);
    s.size = vec2(560.0, 560.0); s.step(60); s.shot("top_small");
    for (i, side) in [Side::Left, Side::Top].into_iter().enumerate() {
        let mut s = Stage::new(&format!("notop{i}"), out.clone(), Form::Desktop, false, |st| { tabs(st); st.prefs.side = side; st.prefs.top_bar = false; });
        s.step(100); s.shot(&format!("top_without{i}"));
    }
}
fn s_tabs(out: PathBuf) {
    let ctrl = Modifiers::CTRL;
    for side in [false, true] {
        let up = !side;
        let n = |s: &str| format!("tabs_{s}{}", if side { "_top" } else { "" });
        let mut s = Stage::new(if side { "tt" } else { "tl" }, out.clone(), Form::Desktop, side, |st| { tabs(st); if side { st.prefs.side = Side::Top; } });
        s.step(90);
        s.key(Key::Num3, ctrl); for i in 0..3 { s.step(4); s.shot(&n(&format!("switch{i}"))); } s.step(80);
        // resting on a tab shows its page
        s.to(s.frost.tab_place(0).unwrap().center()); s.step(60); s.shot(&n("hover"));
        s.to(s.frost.menu_place().center()); s.step(60); s.shot(&n("tip"));
        // a press chooses at once
        s.click(s.frost.tab_place(1).unwrap().center()); s.step(60);
        assert_eq!(s.frost.current().unwrap().host(), "github.com");
        // press and release at once
        let q = s.frost.tab_place(3).unwrap().center(); s.to(q); s.one(); s.button(true, PointerButton::Primary); s.button(false, PointerButton::Primary); s.step(60);
        assert_eq!(s.frost.current().unwrap().host(), "pl.wikipedia.org");
        s.click(s.frost.tab_place(1).unwrap().center()); s.step(60);
        // carried by hand to another place
        let r = s.frost.tab_place(1).unwrap();
        s.drag(r.center(), r.center() + if up { vec2(4.0, r.height() * 2.2) } else { vec2(r.width() * 2.0, 4.0) }, 24, None); s.shot(&n("carry")); s.drop(); s.step(60); s.shot(&n("carried"));
        let q = s.frost.tab_place(3).unwrap();
        s.click(q.center()); s.step(60);
        assert_eq!(s.frost.current().unwrap().host(), "github.com");
        // the cross closes, the others keep their size until the mouse goes away
        let r = s.frost.tab_place(1).unwrap(); s.to(r.center()); s.step(20);
        s.click(pos2(r.right() - 18.0, r.center().y)); s.step(5); s.shot(&n("closing")); s.step(60);
        assert_eq!(s.frost.tab_count(), 4);
        // its menu
        let r = s.frost.tab_place(2).unwrap(); s.to(r.center()); s.one(); s.button(true, PointerButton::Secondary); s.one(); s.button(false, PointerButton::Secondary); s.step(50); s.shot(&n("menu"));
        s.key(Key::Escape, Modifiers::NONE); s.step(30);
        s.key(Key::T, ctrl | Modifiers::SHIFT); s.step(60);
        assert_eq!(s.frost.tab_count(), 5);
        s.key(Key::W, ctrl); s.step(60);
        s.key(Key::K, Modifiers::ALT); s.step(6); s.shot(&n("opening")); s.step(80);
        assert_eq!(s.frost.tab_count(), 5);
        s.key(Key::PageUp, ctrl | Modifiers::SHIFT); s.step(60);
        for _ in 0..12 { s.key(Key::K, Modifiers::ALT); s.step(30); }
        s.to(pos2(700.0, 400.0)); s.step(60); s.shot(&n("many"));
        s.key(Key::Num1, ctrl); s.step(60); s.shot(&n("many_first"));
        // the empty head moves the window, the buttons don't
        let d = s.frost.dock_place();
        assert!(s.frost.drags(pos2(d.left() + 90.0, d.top() + if up { 24.0 } else { 3.0 })));
        assert!(!s.frost.drags(s.frost.address_place().center()) && !s.frost.drags(s.frost.max_button().center()) && !s.frost.drags(s.frost.new_place().center()));
        if up {
            // pulled wider
            let q = pos2(d.right() + 3.0, d.center().y);
            s.drag(q, q + vec2(60.0, 0.0), 12, None); s.drop(); s.step(60); s.shot(&n("wider"));
            assert!((s.frost.dock_place().width() - d.width() - 60.0).abs() < 2.0);
        }
        s.size = vec2(620.0, 560.0); s.step(60); s.shot(&n("small"));
        s.size = vec2(1920.0, 1040.0); s.step(60); s.shot(&n("large"));
        s.log.clear();
        s.key(Key::W, ctrl | Modifiers::SHIFT); s.step(2);
        assert!(s.log.contains(&Cmd::CloseWindow));
    }
}
fn s_clear(out: PathBuf) {
    for dark in [false, true] {
        let n = |s: &str| format!("clear_{s}{}", if dark { "_dark" } else { "" });
        let mut s = Stage::new(if dark { "cd" } else { "cl" }, out.clone(), Form::Desktop, dark, tabs);
        s.frost.can_clear = true;
        s.step(90); s.shot(&n("page"));
        s.key(Key::Tab, Modifiers::CTRL); s.step(6); s.shot(&n("turn")); s.step(80);
        let mut s = Stage::new(if dark { "ed" } else { "el" }, out.clone(), Form::Desktop, dark, |_| {});
        s.frost.can_clear = true;
        s.step(120); s.shot(&n("start"));
    }
}
fn s_start(out: PathBuf) {
    for dark in [false, true] {
        let mut s = Stage::new(if dark { "sd" } else { "sl" }, out.clone(), Form::Desktop, dark, some);
        s.step(120);
        s.shot(if dark { "start_dark" } else { "start_light" });
        // the field opens the search
        s.click(pos2(s.frost.area.center().x, s.frost.area.center().y - 60.0)); s.step(8); s.shot(if dark { "start_field_dark" } else { "start_field" }); s.step(60);
    }
}
fn s_menu(out: PathBuf) {
    for (i, side) in [Side::Left, Side::Right, Side::Top, Side::Bottom].into_iter().enumerate() {
        let mut s = Stage::new(&format!("menu{i}"), out.clone(), Form::Desktop, i % 2 == 0, |st| { tabs(st); st.prefs.side = side; });
        s.step(90);
        s.click(s.frost.menu_place().center()); s.step(5); s.shot(&format!("menu_{i}_mid")); s.step(60); s.shot(&format!("menu_{i}"));
    }
}
/// The last page goes away and the start screen comes.
fn s_cards(out: PathBuf) {
    let mut s = Stage::new("cards", out, Form::Desktop, false, tabs);
    s.step(90);
    s.key(Key::A, Modifiers::CTRL | Modifiers::SHIFT); s.step(30);
    assert!(!s.frost.overview_open(), "a computer has no such view");
    s.key(Key::N, Modifiers::CTRL | Modifiers::SHIFT); s.step(60); s.type_in("szron.pl"); s.enter(); s.step(100); s.shot("cards_private");
    for _ in 0..6 { s.key(Key::W, Modifiers::CTRL); s.step(12); }
    s.shot("cards_last"); s.step(100);
    assert_eq!(s.frost.tab_count(), 0);
    s.shot("cards_none");
}
/// Pages with a place of their own at the top of the panel.
fn s_pins(out: PathBuf) {
    let ctrl = Modifiers::CTRL;
    for (n, dark, slim, side) in [("slim", true, true, Side::Left), ("wide", false, false, Side::Left), ("top", true, false, Side::Top)] {
        let n = |s: &str| format!("pins_{n}_{s}");
        let up = side.upright();
        let mut s = Stage::new(&n("x"), out.clone(), Form::Desktop, dark, |st| { tabs(st); st.prefs.slim = slim; st.prefs.side = side; });
        s.step(100); s.shot(&n("rest"));
        let (row, all) = (s.frost.row_count(), s.frost.tab_count());
        // pressed, it is the page itself, and the row stays as it was
        s.click(s.frost.pin_place(0).unwrap().center()); s.step(60);
        { let t = s.frost.current().unwrap(); assert!(t.pin.is_some() && t.host() == "youtube.com", "{:?} {} {:?}", t.pin, t.url, s.frost.store.pins); }
        assert_eq!((s.frost.row_count(), s.frost.tab_count()), (row, all + 1));
        s.to(pos2(700.0, 500.0)); s.step(30); s.shot(&n("open"));
        // away and back again: still the same page
        let id = s.frost.current().unwrap().id;
        s.click(s.frost.tab_place(1).unwrap().center()); s.step(60);
        assert!(s.frost.current().unwrap().pin.is_none());
        s.click(s.frost.pin_place(0).unwrap().center()); s.step(60);
        assert_eq!(s.frost.current().unwrap().id, id);
        s.key(Key::Num2, Modifiers::ALT); s.step(60);
        assert_eq!(s.frost.current().unwrap().host(), "github.com");
        // the page is closed, its place stays
        s.key(Key::W, ctrl); s.step(60);
        assert_eq!((s.frost.current().unwrap().id, s.frost.row_count()), (id, row));
        // a tab is added from its menu
        let r = s.frost.tab_place(2).unwrap(); s.to(r.center()); s.step(30); s.shot(&n("cross"));
        s.button(true, PointerButton::Secondary); s.one(); s.button(false, PointerButton::Secondary); s.step(50); s.shot(&n("tab_menu"));
        s.key(Key::Escape, Modifiers::NONE); s.step(30);
        let kept = s.frost.store.pins.len();
        // and by hand
        let (a, b) = (s.frost.tab_place(0).unwrap().center(), s.frost.pin_place(1).unwrap().center());
        s.drag(a, b, 20, None); s.step(3); s.shot(&n("carry_in")); s.drop(); s.step(60);
        assert_eq!((s.frost.store.pins.len(), s.frost.row_count()), (kept + 1, row - 1)); assert_eq!(s.frost.store.pins[1].url, "https://onet.pl/");
        // another order
        let (a, b) = (s.frost.pin_place(1).unwrap().center(), s.frost.pin_place(0).unwrap().center());
        s.drag(a, b, 14, None); s.step(3); s.shot(&n("order")); s.drop(); s.step(60);
        assert_eq!(s.frost.store.pins[0].url, "https://onet.pl/");
        // back into the row
        let a = s.frost.pin_place(0).unwrap().center();
        s.drag(a, s.frost.tab_place(2).unwrap().center(), 20, None); s.step(3); s.shot(&n("carry_out")); s.drop(); s.step(60);
        assert_eq!((s.frost.store.pins.len(), s.frost.row_count()), (kept, row));
        // its menu
        let r = s.frost.pin_place(1).unwrap(); s.to(r.center()); s.step(30); s.shot(&n("hover")); s.button(true, PointerButton::Secondary); s.one(); s.button(false, PointerButton::Secondary); s.step(50); s.shot(&n("menu"));
        s.key(Key::Escape, Modifiers::NONE); s.step(30);
        // pressed again it changes nothing, not even in its corner
        let r = s.frost.pin_place(1).unwrap(); s.click(r.center()); s.step(30);
        let id = s.frost.current().unwrap().id;
        s.click(r.right_top() + vec2(-7.0, 7.0)); s.step(40);
        assert!(s.frost.current().unwrap().id == id && s.frost.store.pins.len() == kept);
        // the plus lies away from them
        assert!(!up || s.frost.new_place().top() > s.frost.pin_place(kept - 1).unwrap().bottom() + 200.0);
        // its menu takes it away, and it can come back
        let id = s.frost.store.pins[1].id;
        s.frost.pick_pin(id, 9); s.step(40); s.shot(&n("gone"));
        assert_eq!(s.frost.store.pins.len(), kept - 1);
        s.key(Key::T, ctrl | Modifiers::SHIFT); s.step(60);
        assert_eq!((s.frost.store.pins.len(), s.frost.store.pins[1].url.as_str()), (kept, "https://github.com/"));
        // the cross of a tab
        let r = s.frost.tab_place(1).unwrap(); s.to(r.center()); s.step(20);
        s.click(if slim { r.right_top() + vec2(-7.0, 7.0) } else { pos2(r.right() - 18.0, r.center().y) }); s.step(60);
        assert_eq!(s.frost.row_count(), row - 1);
        // no tab left in the row: the start screen, unless one of these is in sight
        while s.frost.row_count() > 0 { s.click(s.frost.tab_place(0).unwrap().center()); s.step(20); s.key(Key::W, ctrl); s.step(40); }
        s.step(60); s.shot(&n("only"));
        s.click(s.frost.pin_place(0).unwrap().center()); s.step(60); s.shot(&n("alone"));
        assert!(s.frost.current().is_some_and(|t| t.pin.is_some()));
        for i in 0..14 { s.frost.store.keep(&format!("https://strona{i}.example/"), "Strona", usize::MAX); }
        s.to(pos2(700.0, 500.0)); s.step(60); s.shot(&n("many"));
        if up { s.size = vec2(700.0, 480.0); s.step(60); s.shot(&n("small")); }
    }
    // the first of them: a tab is carried to the top of a panel that has none yet
    for slim in [true, false] {
        let mut s = Stage::new(&format!("pins_first_{slim}"), out.clone(), Form::Desktop, true, |st| { tabs(st); st.pins.clear(); st.touch_pins(); st.prefs.slim = slim; });
        s.step(60); let row = s.frost.row_count();
        let a = s.frost.tab_place(1).unwrap(); let top = s.frost.tab_place(0).unwrap().top();
        s.drag(a.center(), pos2(a.center().x, top - 24.0), 20, None); s.step(3); s.shot(&format!("pins_first_{slim}")); s.drop(); s.step(60);
        assert_eq!((s.frost.store.pins.len(), s.frost.row_count()), (1, row - 1));
        s.shot(&format!("pins_first_{slim}_in"));
    }
    // everything is there after a restart
}
/// The light while a page loads, round the address and round the page.
fn s_glow(out: PathBuf) {
    use frost::store::Glow;
    for (n, dark, g) in [("address", true, Glow::Address), ("address_light", false, Glow::Address), ("page", true, Glow::Page), ("page_light", false, Glow::Page), ("line", false, Glow::Line), ("off", true, Glow::Off)] {
        let mut s = Stage::new(&format!("glow{n}"), out.clone(), Form::Desktop, dark, |st| { tabs(st); st.prefs.slim = true; st.prefs.glow = g; });
        s.step(90);
        s.slow = true;
        s.key(Key::L, Modifiers::CTRL); s.step(40); s.type_in("szron.pl"); s.enter(); s.step(4); s.shot(&format!("glow_{n}_from")); s.step(36);
        for i in 0..3 { s.step(18); s.shot(&format!("glow_{n}{i}")); }
        let id = s.frost.current().unwrap().id; let c = s.ctx.clone();
        s.frost.event(&c, Event::Finished { id, error: None }); s.step(60); s.shot(&format!("glow_{n}_done"));
    }
}
/// The buttons of the bar are dragged about in the settings.
fn s_trays(out: PathBuf) {
    use frost::store::Tool;
    for (n, dark, slim) in [("slim", true, true), ("wide", false, false)] {
        let mut s = Stage::new(&format!("trays{n}"), out.clone(), Form::Desktop, dark, |st| { tabs(st); st.prefs.slim = slim; });
        s.step(60); s.frost.show_trays(); s.step(80); s.shot(&format!("trays_{n}"));
        let place = |s: &Stage, t: Tool| s.frost.tool_place(t).unwrap_or_else(|| panic!("{t:?} isn't in sight")).center();
        let was = s.frost.store.prefs.foot();
        // from the bar to the top
        let (a, b) = (place(&s, Tool::Phone), place(&s, Tool::Downloads));
        s.drag(a, b, 16, None); s.step(8); s.shot(&format!("trays_{n}_drag")); s.drop(); s.step(40);
        let now = s.frost.store.prefs.foot();
        assert!(now.len() == was.len() && now.iter().position(|t| *t == Tool::Phone) == was.iter().position(|t| *t == Tool::Downloads), "{was:?} {now:?}");
        let a = place(&s, Tool::Phone); s.drag(a, a + vec2(0.0, 112.0), 16, None); s.step(8); s.shot(&format!("trays_{n}_top")); s.drop(); s.step(40);
        assert_eq!(s.frost.store.prefs.top_tools, [Tool::Phone]);
        // a click puts away and brings back
        let a = place(&s, Tool::Downloads); s.click(a); s.step(40);
        assert!(!s.frost.store.prefs.foot().contains(&Tool::Downloads));
        let a = place(&s, Tool::Dark); s.click(a); s.step(40);
        assert!(s.frost.store.prefs.foot().contains(&Tool::Dark));
        s.shot(&format!("trays_{n}_after"));
        s.key(Key::Escape, Modifiers::NONE); s.step(60); s.shot(&format!("trays_{n}_bar"));
    }
}
fn s_search(out: PathBuf) {
    let mut s = Stage::new("search", out, Form::Desktop, false, tabs);
    s.step(90);
    s.key(Key::L, Modifiers::CTRL); s.step(6); s.shot("search_edit_mid"); s.step(80); s.shot("search_edit"); s.key(Key::Escape, Modifiers::NONE); s.step(60);
    s.key(Key::T, Modifiers::CTRL); s.step(9); s.shot("search_mid"); s.step(80); s.shot("search_empty");
    s.type_in("kot"); s.step(60); s.shot("search_typed");
    // the end of a well-known address is there at once, and goes away with the next letter that doesn't fit
    s.key(Key::Escape, Modifiers::NONE); s.step(40); s.key(Key::T, Modifiers::CTRL); s.step(30); s.type_in("yo"); s.step(20); s.shot("search_rest");
    s.type_in("ga"); s.step(20); s.shot("search_rest_not"); s.key(Key::Escape, Modifiers::NONE); s.step(40);
    s.key(Key::T, Modifiers::CTRL); s.step(30); s.type_in("yo"); s.step(4); s.enter(); s.step(60);
    assert_eq!(s.frost.current().unwrap().host(), "youtube.com");
    s.key(Key::W, Modifiers::CTRL); s.step(60);
    s.key(Key::T, Modifiers::CTRL); s.step(30); s.type_in("kot"); s.step(40);
    s.enter();
    s.step(8); s.shot("search_rise"); s.step(90);
    assert_eq!(s.frost.current().unwrap().url, "https://www.google.com/search?q=kot");
    s.shot("search_done");
    s.key(Key::N, Modifiers::CTRL | Modifiers::SHIFT); s.step(60); s.type_in("12*(3+4)"); s.step(40); s.shot("search_private");
    for (i, side) in [Side::Left, Side::Bottom, Side::Top].into_iter().enumerate() {
        let mut s = Stage::new(&format!("search{i}"), s.out.clone(), Form::Desktop, true, |st| { tabs(st); st.prefs.side = side; st.prefs.top_bar = false; });
        s.step(90); s.key(Key::T, Modifiers::CTRL); s.step(5); s.shot(&format!("search_side{i}_mid")); s.step(60); s.type_in("kot"); s.step(30); s.shot(&format!("search_side{i}"));
    }
}
fn s_panels(out: PathBuf) {
    for (i, k) in [Key::H, Key::Comma].into_iter().enumerate() {
        let mut s = Stage::new(&format!("panel{i}"), out.clone(), Form::Desktop, i == 1, tabs);
        s.frost.can_clear = true;
        s.step(60); s.key(k, Modifiers::CTRL); s.step(80); s.shot(&format!("panel_{i}"));
        if i == 1 {
            let w = |s: &mut Stage, by: f32| { s.to(pos2(800.0, 450.0)); s.one(); s.events.push(egui::Event::MouseWheel { unit: egui::MouseWheelUnit::Line, delta: vec2(0.0, by), phase: egui::TouchPhase::Move, source: egui::MouseWheelSource::Wheel, modifiers: Modifiers::NONE }); s.step(60); };
            for k in 1..4 { w(&mut s, -9.0); s.shot(&format!("panel_10{k}")); }
            for p in 1..12 { s.click(pos2(s.frost.area.center().x - 340.0, 171.0 + 36.0 * p as f32 + 9.0 * [3, 5, 8, 11].iter().filter(|g| p >= **g).count() as f32)); s.step(14); s.shot(&format!("panel_1{p}")); if p == 2 { w(&mut s, -9.0); s.shot("panel_12b"); } }
            for (n, t) in ["cie", "tel", "zzz"].into_iter().enumerate() {
                s.click(pos2(s.frost.area.center().x - 340.0, 124.0)); s.step(4); s.key(Key::A, Modifiers::COMMAND); s.type_in(t); s.step(20); s.shot(&format!("panel_find{n}"));
            }
        }
    }
}
fn s_popups(out: PathBuf) {
    let mut s = Stage::new("pop", out, Form::Desktop, false, tabs);
    s.step(90);
    let id = s.frost.current().unwrap().id;
    let ctx = s.ctx.clone();
    let it = |id, l: &str| frost::app::MenuItem { id, label: l.into(), enabled: id != 3, checked: false, line: l.is_empty(), items: vec![] };
    let mut more = it(9, "Więcej"); more.items = vec![it(10, "Zbadaj"), it(11, "Czytaj na głos")];
    s.frost.event(&ctx, Event::Menu { id, token: 1, at: pos2(500.0, 200.0), items: vec![it(1, "Otwórz w nowej karcie"), it(2, "Kopiuj adres linku"), it(-1, ""), it(3, "Wklej"), more] });
    s.step(40); s.to(pos2(560.0, 200.0 + 6.0 + 36.0 * 3.5 + 9.0)); s.step(20); s.shot("pop_menu");
    s.slow_click(pos2(560.0, 225.0));
    assert!(s.log.contains(&Cmd::MenuPick { token: 1, item: 1 }));
    assert!(!s.log.contains(&Cmd::MenuDismiss { token: 1 }));
    s.step(40);
    s.frost.event(&ctx, Event::AskPermit { id, token: 5, origin: "https://meet.google.com".into(), kind: "camera".into() });
    s.frost.event(&ctx, Event::PopupBlocked { from: id, token: 6, url: "https://reklama.example/x".into() });
    s.step(60); s.shot("pop_ask"); s.key(Key::Escape, Modifiers::NONE);
    s.step(5); assert!(s.log.contains(&Cmd::Permit { token: 5, allow: false }));
    s.key(Key::F, Modifiers::CTRL); s.step(20); s.type_in("szron"); s.step(40); s.shot("pop_find");
    s.key(Key::Escape, Modifiers::NONE); s.step(40);
    s.frost.event(&ctx, Event::Finished { id, error: Some(frost::app::PageError::NotFound) }); s.step(20); s.shot("pop_error");
}
fn s_phone(out: PathBuf) {
    let mut s = Stage::new("phone", out, Form::Phone, true, tabs);
    s.step(90); s.shot("phone_page");
    let (cap, plus) = s.bar();
    s.drag(pos2(cap.left() + 40.0, cap.center().y), pos2(cap.center().x + 40.0, cap.center().y), 15, None); s.shot("phone_fold"); s.to(pos2(cap.left() + 40.0, cap.center().y)); s.step(5); s.drop(); s.step(60);
    s.drag(plus, plus - vec2(0.0, 420.0), 20, None); s.drop(); s.step(60); s.shot("phone_menu"); s.key(Key::Escape, Modifiers::NONE); s.step(60);
    s.drag(cap.center(), cap.center() - vec2(0.0, 330.0), 20, None); s.drop(); s.step(90); s.shot("phone_cards");
    s.key(Key::Escape, Modifiers::NONE); s.step(60); s.click(cap.center()); s.step(60); s.shot("phone_search");
}
