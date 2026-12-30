//! Small painting helpers: words, icons, shadows, gradients and light.
use crate::theme::{a, mix};
use egui::{epaint::{Mesh, RectShape, Shadow, Vertex, WHITE_UV}, Align2, Color32, CornerRadius, FontFamily, FontId, Galley, Painter, Pos2, Rect, Shape, Stroke, StrokeKind, Vec2, pos2, vec2};
use std::{f32::consts::TAU, sync::Arc};

pub use egui_phosphor::{fill, regular as icon};

/// Loads the fonts; `extra` are the system's own, for scripts Inter does not have.
pub fn fonts(extra: Vec<Vec<u8>>) -> egui::FontDefinitions {
    use egui::FontData;
    let mut f = egui::FontDefinitions::empty();
    let mut add = |name: &str, data: FontData| { f.font_data.insert(name.into(), Arc::new(data)); };
    add("text", FontData::from_static(include_bytes!("../assets/Inter-450.ttf")));
    add("semi", FontData::from_static(include_bytes!("../assets/Inter-600.ttf")));
    add("bold", FontData::from_static(include_bytes!("../assets/Inter-720.ttf")));
    add("icons", egui_phosphor::Variant::Regular.font_data());
    add("filled", egui_phosphor::Variant::Fill.font_data());
    let mut rest = vec!["icons".to_owned()];
    for (i, data) in extra.into_iter().enumerate() {
        let name = format!("system{i}");
        add(&name, FontData::from_owned(data));
        rest.push(name);
    }
    for (family, first) in [
        (FontFamily::Proportional, "text"), (FontFamily::Monospace, "text"),
        (FontFamily::Name("semi".into()), "semi"), (FontFamily::Name("bold".into()), "bold"), (FontFamily::Name("filled".into()), "filled"),
    ] {
        let mut v = vec![first.to_owned()];
        v.extend(rest.iter().cloned());
        f.families.insert(family, v);
    }
    f
}

pub fn text(size: f32) -> FontId { FontId::proportional(size) }
pub fn semi(size: f32) -> FontId { FontId::new(size, FontFamily::Name("semi".into())) }
pub fn bold(size: f32) -> FontId { FontId::new(size, FontFamily::Name("bold".into())) }
pub fn filled(size: f32) -> FontId { FontId::new(size, FontFamily::Name("filled".into())) }

/// One line, cut with "…" when it does not fit.
pub fn line(p: &Painter, s: &str, font: FontId, color: Color32, max: f32) -> Arc<Galley> {
    let mut job = egui::text::LayoutJob::simple_singleline(s.replace(['\n', '\r'], " "), font, color);
    job.wrap = egui::text::TextWrapping { max_width: max.max(1.0), max_rows: 1, break_anywhere: true, overflow_character: Some('…') };
    p.layout_job(job)
}
/// One line that melts away at the end when there isn't room for all of it.
pub fn fading(p: &Painter, s: &str, font: FontId, color: Color32, max: f32) -> Arc<Galley> {
    let short: String = s.chars().take(160).map(|c| if c.is_control() { ' ' } else { c }).collect();
    let all = p.layout_no_wrap(short.clone(), font.clone(), color);
    if all.size().x <= max { return all; }
    const MELT: f32 = 26.0;
    let mut job = egui::text::LayoutJob::default();
    let glyphs = all.rows.first().map(|r| r.glyphs.iter().map(|g| g.pos.x).collect::<Vec<_>>()).unwrap_or_default();
    for (c, x) in short.chars().zip(glyphs) {
        let k = ((max - x) / MELT).clamp(0.0, 1.0);
        if k <= 0.02 { break; }
        job.append(c.encode_utf8(&mut [0; 4]), 0.0, egui::TextFormat::simple(font.clone(), color.gamma_multiply(k)));
    }
    job.wrap.max_width = f32::INFINITY;
    p.layout_job(job)
}
pub fn put(p: &Painter, g: Arc<Galley>, at: Pos2, anchor: Align2) -> Rect {
    let r = anchor.anchor_size(at, g.size());
    p.galley(r.min, g, Color32::PLACEHOLDER);
    r
}
pub fn label(p: &Painter, at: Pos2, anchor: Align2, s: &str, font: FontId, color: Color32, max: f32) -> Rect {
    put(p, line(p, s, font, color, max), at, anchor)
}
pub fn glyph(p: &Painter, c: Pos2, s: &str, size: f32, color: Color32) { p.text(c, Align2::CENTER_CENTER, s, text(size), color); }
pub fn glyph_filled(p: &Painter, c: Pos2, s: &str, size: f32, color: Color32) { p.text(c, Align2::CENTER_CENTER, s, filled(size), color); }

pub fn radius(r: f32) -> CornerRadius { CornerRadius::same(r.clamp(0.0, 255.0) as u8) }

pub fn shadow(p: &Painter, r: Rect, rad: f32, size: f32, alpha: f32) {
    if alpha <= 0.004 { return; }
    let s = Shadow { offset: [0, (size * 0.32) as i8], blur: size as u8, spread: 0, color: Color32::from_black_alpha((255.0 * alpha) as u8) };
    p.add(s.as_shape(r, radius(rad)));
}

/// What lies above everything: a wide soft shadow and a tight one close to the edge.
pub fn lift(p: &Painter, r: Rect, rad: f32, dark: bool, alpha: f32) {
    shadow(p, r, rad, 44.0, if dark { 0.44 } else { 0.17 } * alpha);
    shadow(p, r, rad, 10.0, if dark { 0.22 } else { 0.05 } * alpha);
}

/// A soft-cornered surface with a thin even edge.
pub fn panel(p: &Painter, r: Rect, rad: f32, fill: Color32, edge: Color32) {
    p.add(RectShape::new(r, radius(rad), fill, Stroke::new(1.0, edge), StrokeKind::Inside));
}

/// A line a little thinner than a pixel is folded over at its bends and leaves bright dots there. Made a touch
/// thinner still, it is drawn another way and stays even.
pub fn even(s: &mut egui::Shape, scale: f32) {
    let px = 1.0 / scale;
    let thin = |w: &mut f32| if *w > 0.89 * px && *w < 1.01 * px { *w = 0.89 * px; };
    match s {
        egui::Shape::Vec(v) => v.iter_mut().for_each(|s| even(s, scale)),
        egui::Shape::Rect(r) => thin(&mut r.stroke.width),
        egui::Shape::Circle(c) => thin(&mut c.stroke.width),
        egui::Shape::Ellipse(c) => thin(&mut c.stroke.width),
        egui::Shape::Path(p) => thin(&mut p.stroke.width),
        egui::Shape::LineSegment { stroke, .. } => thin(&mut stroke.width),
        _ => {}
    }
}

fn vert(pos: Pos2, color: Color32) -> Vertex { Vertex { pos, uv: WHITE_UV, color } }

/// The outline of a rounded rectangle, clockwise, each corner in `n` steps.
fn outline(r: Rect, rad: f32, n: usize) -> Vec<Pos2> {
    let rad = rad.min(r.width() / 2.0).min(r.height() / 2.0).max(0.0);
    let mut v = Vec::with_capacity(4 * (n + 1));
    for (c, from) in [
        (pos2(r.right() - rad, r.top() + rad), -0.25), (pos2(r.right() - rad, r.bottom() - rad), 0.0),
        (pos2(r.left() + rad, r.bottom() - rad), 0.25), (pos2(r.left() + rad, r.top() + rad), 0.5),
    ] {
        for i in 0..=n { v.push(c + Vec2::angled(TAU * (from + 0.25 * i as f32 / n as f32)) * rad); }
    }
    v
}

/// Light or lines along a rounded rectangle. `bands` are how far from the edge (outwards) and how strong;
/// the colour depends on the place along the edge, from 0 to 1 clockwise from the top left.
pub fn rim(p: &Painter, r: Rect, rad: f32, bands: &[(f32, f32)], color: impl Fn(f32) -> Color32) {
    let rad = rad.min(r.width() / 2.0).min(r.height() / 2.0).max(0.0);
    let mut at: Vec<(Pos2, Vec2)> = vec![];
    let corners = [(pos2(r.left() + rad, r.top() + rad), 0.5), (pos2(r.right() - rad, r.top() + rad), 0.75), (pos2(r.right() - rad, r.bottom() - rad), 0.0), (pos2(r.left() + rad, r.bottom() - rad), 0.25)];
    let n = (rad * 0.8).clamp(4.0, 18.0) as usize;
    for (i, (c, from)) in corners.into_iter().enumerate() {
        for k in 0..=n { let v = Vec2::angled(TAU * (from + 0.25 * k as f32 / n as f32)); at.push((c + v * rad, v)); }
        // the colour changes along the straight parts too
        let (a, out) = *at.last().expect("just put there");
        let (next, from) = corners[(i + 1) % 4];
        let b = next + Vec2::angled(TAU * from) * rad;
        let steps = ((b - a).length() / 14.0).clamp(1.0, 90.0) as usize;
        for k in 1..steps { at.push((a + (b - a) * (k as f32 / steps as f32), out)); }
    }
    let mut far = vec![0.0];
    for i in 0..at.len() { far.push(far[i] + (at[(i + 1) % at.len()].0 - at[i].0).length()); }
    let long = far[at.len()].max(1.0);
    let mut m = Mesh::default();
    let (n, w) = (at.len() as u32, bands.len() as u32);
    for (i, (q, v)) in at.iter().enumerate() {
        let c = color(far[i] / long);
        for (d, k) in bands { m.vertices.push(vert(*q + *v * *d, a(c, *k))); }
    }
    for i in 0..n {
        let j = (i + 1) % n;
        for b in 0..w - 1 { m.add_triangle(i * w + b, i * w + b + 1, j * w + b + 1); m.add_triangle(i * w + b, j * w + b + 1, j * w + b); }
    }
    p.add(Shape::mesh(m));
}

/// A round-cornered shape with a gradient from `c1` (top left) to `c2` (bottom right).
pub fn gradient(p: &Painter, r: Rect, rad: f32, c1: Color32, c2: Color32) {
    shaded(p, r, rad, |q| mix(c1, c2, ((q.x - r.left()) / r.width() + (q.y - r.top()) / r.height()) / 2.0));
}

/// The button that is meant to be pressed.
pub fn main_button(p: &Painter, r: Rect, rad: f32, pal: crate::theme::Palette, hovered: bool, alpha: f32) {
    let k = p.ctx().animate_bool_with_time(egui::Id::unique(("main button", r.left() as i32, r.top() as i32)), hovered, 0.10);
    shadow(p, r, rad, 10.0, 0.14 * alpha);
    let c = mix(pal.accent, Color32::WHITE, 0.10 * k);
    shaded(p, r, rad, |q| a(mix(mix(c, Color32::WHITE, 0.10), c, (q.y - r.top()) / r.height()), alpha));
}

/// A round-cornered shape whose colour depends on the place, with a soft edge one pixel wide.
pub fn shaded(p: &Painter, r: Rect, rad: f32, color: impl Fn(Pos2) -> Color32) {
    let px = 1.0 / p.pixels_per_point();
    let steps = (rad / px * 0.8).clamp(4.0, 24.0) as usize;
    let inner = outline(r.shrink(px / 2.0), rad - px / 2.0, steps);
    let outer = outline(r.expand(px / 2.0), rad + px / 2.0, steps);
    let n = inner.len().min(outer.len()) as u32;
    let mut m = Mesh::default();
    m.vertices.push(vert(r.center(), color(r.center())));
    for i in 0..n as usize {
        let c = color(inner[i]);
        m.vertices.push(vert(inner[i], c));
        m.vertices.push(vert(outer[i], Color32::TRANSPARENT));
    }
    for i in 0..n {
        let j = (i + 1) % n;
        let (a0, b0, a1, b1) = (1 + 2 * i, 2 + 2 * i, 1 + 2 * j, 2 + 2 * j);
        m.add_triangle(0, a0, a1);
        m.add_triangle(a0, b0, b1);
        m.add_triangle(a0, b1, a1);
    }
    p.add(Shape::mesh(m));
}

/// A picture filling `r` (cut, never squeezed), with round corners.
pub fn picture(p: &Painter, tex: &egui::TextureHandle, r: Rect, rad: f32, alpha: f32, from_top: bool) {
    let s = tex.resolution_vec2();
    let k = (r.width() / s.x).max(r.height() / s.y);
    let (w, h) = (r.width() / k / s.x, r.height() / k / s.y);
    let y = if from_top { 0.0 } else { (1.0 - h) / 2.0 };
    let uv = Rect::from_min_size(pos2((1.0 - w) / 2.0, y), vec2(w, h));
    p.add(RectShape::filled(r, radius(rad), a(Color32::WHITE, alpha)).with_texture(tex.id(), uv));
}

/// Soft light around a round thing.
pub fn halo(p: &Painter, c: Pos2, inner: f32, reach: f32, color: Color32, alpha: f32) {
    if alpha <= 0.005 { return; }
    let rings = [(0.0, 1.0), (inner * 0.85, 1.0), (inner + reach * 0.2, 0.55), (inner + reach * 0.5, 0.2), (inner + reach, 0.0)];
    const N: u32 = 40;
    let mut m = Mesh::default();
    for (r, k) in rings {
        let col = a(color, alpha * k);
        for i in 0..N { m.vertices.push(vert(c + Vec2::angled(TAU * i as f32 / N as f32) * r, col)); }
    }
    for k in 0..rings.len() as u32 - 1 {
        for i in 0..N {
            let j = (i + 1) % N;
            m.add_triangle(k * N + i, (k + 1) * N + i, (k + 1) * N + j);
            m.add_triangle(k * N + i, (k + 1) * N + j, k * N + j);
        }
    }
    p.add(Shape::mesh(m));
}

/// A band of light crossing a surface; `s` from 0 to 1.
pub fn sheen(p: &Painter, r: Rect, rad: f32, s: f32, to_right: bool, tint: Color32, strength: f32) {
    if s <= 0.001 || s >= 0.999 { return; }
    let half = (r.width() * 0.28).max(40.0);
    let run = r.width() + 2.0 * half;
    let x = r.left() - half + run * if to_right { s } else { 1.0 - s };
    let top = strength * (std::f32::consts::PI * s).sin();
    let core = mix(tint, Color32::WHITE, 0.6);
    // a strip mesh keeps the band soft; the round ends are kept free of it
    let mut m = Mesh::default();
    const N: u32 = 24;
    for i in 0..=N {
        let px = lerp_x(x - half, x + half, i as f32 / N as f32).clamp(r.left(), r.right());
        let k = (1.0 - ((px - x) / half).abs()).clamp(0.0, 1.0);
        let col = a(mix(tint, core, k), top * k * k);
        let edge = (px - r.left()).min(r.right() - px);
        let dy = if edge < rad { rad - (rad * rad - (rad - edge) * (rad - edge)).max(0.0).sqrt() } else { 0.0 };
        m.vertices.push(vert(pos2(px, r.top() + dy), col));
        m.vertices.push(vert(pos2(px, r.bottom() - dy), col));
    }
    for i in 0..N {
        m.add_triangle(2 * i, 2 * i + 1, 2 * i + 3);
        m.add_triangle(2 * i, 2 * i + 3, 2 * i + 2);
    }
    p.add(Shape::mesh(m));
}
fn lerp_x(a: f32, b: f32, t: f32) -> f32 { a + (b - a) * t }

/// Slowly moving colours for the start screen.
pub fn aurora(p: &Painter, r: Rect, colors: &[Color32], time: f64, strength: f32) {
    let p = p.with_clip_rect(r);
    let t = (time * 0.05 * std::f64::consts::TAU % (std::f64::consts::TAU * 100.0)) as f32;
    let (w, h) = (r.width(), r.height());
    let big = w.max(h);
    for (i, c) in colors.iter().enumerate() {
        let (k, phase) = (i as f32, i as f32 * 1.7);
        let at = r.min + vec2(w * (0.5 + 0.42 * (t * (0.4 + k * 0.09) + phase).cos()), h * (0.55 + 0.45 * (t * (0.5 - k * 0.06) + phase * 1.3).sin()));
        blob(&p, at, big * (0.42 + 0.08 * (t * 0.6 + k).sin()), *c, strength);
    }
}

/// A round cloud of colour that fades evenly to nothing.
pub fn blob(p: &Painter, c: Pos2, r: f32, color: Color32, alpha: f32) {
    const N: u32 = 48;
    const K: u32 = 12;
    let mut m = Mesh::default();
    for k in 0..=K {
        let d = k as f32 / K as f32;
        let f = (1.0 - d * d).powi(2);
        let col = a(color, alpha * f);
        for i in 0..N { m.vertices.push(vert(c + Vec2::angled(TAU * i as f32 / N as f32) * r * d, col)); }
    }
    for k in 0..K {
        for i in 0..N {
            let j = (i + 1) % N;
            m.add_triangle(k * N + i, (k + 1) * N + i, (k + 1) * N + j);
            m.add_triangle(k * N + i, (k + 1) * N + j, k * N + j);
        }
    }
    p.add(Shape::mesh(m));
}

/// Three dots chasing each other while something loads.
pub fn spinner(p: &Painter, c: Pos2, r: f32, time: f64, color: Color32) {
    for i in 0..3 {
        let at = (time * 5.2) as f32 - i as f32 * 0.55;
        p.circle_filled(c + Vec2::angled(at) * r, r * (0.34 - 0.07 * i as f32), a(color, 1.0 - 0.28 * i as f32));
    }
}

/// The site's icon, or its first letter on a colour of its own.
pub fn favicon(p: &Painter, r: Rect, tex: Option<&egui::TextureHandle>, host: &str, alpha: f32) {
    let rad = r.width() * 0.24;
    if let Some(t) = tex { picture(p, t, r, rad, alpha, false); return; }
    let h = host.bytes().fold(7u32, |h, b| h.wrapping_mul(31).wrapping_add(b as u32));
    let base = Color32::from(egui::ecolor::Hsva::new((h % 360) as f32 / 360.0, 0.55, 0.78, 1.0));
    gradient(p, r, rad, a(mix(base, Color32::WHITE, 0.18), alpha), a(mix(base, Color32::BLACK, 0.12), alpha));
    let l = host.chars().next().unwrap_or('•').to_uppercase().to_string();
    p.text(r.center(), Align2::CENTER_CENTER, l, bold(r.width() * 0.56), a(Color32::WHITE, alpha));
}

/// The same picture in white, if it is nothing but a dark mark on nothing.
pub fn inverse(px: &[u8]) -> Option<Vec<u8>> {
    let (mut seen, mut dark, mut gaps) = (0u32, 0u32, 0u32);
    for c in px.chunks_exact(4) {
        if c[3] < 40 { gaps += 1; continue; }
        if c[3] < 160 { continue; }
        seen += 1;
        let (hi, lo) = (c[0].max(c[1]).max(c[2]), c[0].min(c[1]).min(c[2]));
        dark += (hi < 80 && hi - lo < 28) as u32;
    }
    let all = px.len() as u32 / 4;
    if seen * 50 < all || gaps * 10 < all || dark * 100 < seen * 97 { return None; }
    Some(px.chunks_exact(4).flat_map(|c| { let v = 255 - c[0].max(c[1]).max(c[2]) / 3; [v, v, v, c[3]] }).collect())
}

/// A ring of light running outwards, with small beads that fly off and fade.
pub fn splash(p: &Painter, c: Pos2, r: f32, b: f32, a1: Color32, a2: Color32, beads: usize, power: f32) {
    if b <= 0.001 || b >= 0.999 { return; }
    let e = 1.0 - (1.0 - b).powi(3);
    let left = 1.0 - b;
    p.circle_stroke(c, r + 24.0 * e * power, Stroke::new(3.5 * left + 0.5, a(mix(a1, a2, 0.4), left * left * 0.8 * power.min(1.0))));
    for i in 0..beads {
        let at = (165.0 + i as f32 * 120.0 / (beads - 1).max(1) as f32).to_radians();
        let far = r + (16.0 + 20.0 * ((i * 7) % 5) as f32 / 4.0) * e * power;
        let q = c + Vec2::angled(at) * far + Vec2::new(0.0, 10.0 * b * b);
        p.circle_filled(q, (3.4 - (i % 3) as f32 * 0.7) * left, a(if i % 2 == 0 { a2 } else { a1 }, left));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    /// How many triangles cover each pixel, by the rule graphics chips follow: corners on a grid of 1/256, top and left edges in.
    pub(super) fn cover(m: &Mesh, w: usize, h: usize) -> Vec<u8> {
        let mut n = vec![0u8; w * h];
        for t in m.indices.chunks(3) {
            let q = |i: u32| { let v = m.vertices[i as usize].pos; ((v.x * 256.0).round() as i64, (v.y * 256.0).round() as i64) };
            let (a, mut b, mut c) = (q(t[0]), q(t[1]), q(t[2]));
            let area = (b.0 - a.0) * (c.1 - a.1) - (b.1 - a.1) * (c.0 - a.0);
            if area == 0 { continue; }
            if area < 0 { std::mem::swap(&mut b, &mut c); }
            for y in 0..h { for x in 0..w {
                let p = (x as i64 * 256 + 128, y as i64 * 256 + 128);
                if [(a, b), (b, c), (c, a)].iter().all(|(s, e)| { let d = (e.0 - s.0, e.1 - s.1); let k = d.0 * (p.1 - s.1) - d.1 * (p.0 - s.0); k > 0 || k == 0 && (d.1 < 0 || d.1 == 0 && d.0 > 0) }) { n[y * w + x] += 1; }
            } }
        }
        n
    }
    #[test]
    fn no_pixel_is_painted_twice() {
        let twice = |even: bool, scale: f32, x: f32| {
            let r = Rect::from_min_size(pos2(5.0 + x, 5.0), vec2(58.0, 58.0));
            let mut s = egui::Shape::Rect(RectShape::new(r, radius(18.0), Color32::BLACK, Stroke::new(1.0, Color32::WHITE), StrokeKind::Inside));
            if even { super::even(&mut s, scale); }
            let mut m = Mesh::default();
            egui::epaint::Tessellator::new(scale, Default::default(), [1, 1], vec![]).tessellate_shape(s, &mut m);
            for v in &mut m.vertices { v.pos = pos2(v.pos.x * scale, v.pos.y * scale); }
            cover(&m, 90, 90).iter().filter(|c| **c > 1).count()
        };
        assert!(twice(false, 0.95, 0.0) > 0, "this is what it is about");
        for scale in [0.85, 0.9, 0.95, 0.98, 1.0, 1.05, 1.1, 1.25] { for x in 0..5 { assert_eq!(twice(true, scale, x as f32 * 0.23), 0, "{scale} {x}"); } }
    }
}
