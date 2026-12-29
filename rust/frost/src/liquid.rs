//! The bar as a liquid that is poured into the "+" bubble.
use crate::{draw::halo, math::{lerp, ramp}, theme::{a, mix}};
use egui::{epaint::{Mesh, Vertex, WHITE_UV}, Color32, Painter, Pos2, Shape, Stroke, Vec2, pos2};
use std::f32::consts::PI;

/// How much each bead thins out on the way: a thread with two swells in it and a heavy last drop.
const THIN: [f32; 9] = [0.30, 0.42, 0.60, 0.66, 0.44, 0.62, 0.70, 0.56, 0.30];
const BEADS: usize = THIN.len();

/// At rest it fills the capsule from `left` to `right`; with `t` going to 1 its near end runs into the
/// bubble at `c` first, the rest is drawn after it, gets thinner and tears, and the tail arrives last.
///
/// In a hand (`held`) it is stretched between the bubble and the finger instead: the tail is exactly
/// where the finger has taken it, `sag` points above or below, and the rest in between.
pub struct Stream { pub left: f32, pub right: f32, pub r: f32, pub c: Pos2, pub held: bool, pub sag: f32 }

#[derive(Clone, Copy)]
struct Bead { x: f32, y: f32, r: f32 }

impl Stream {
    fn rest(&self) -> f32 { (self.right - self.left - 2.0 * self.r) / (BEADS - 1) as f32 }
    fn u(&self, i: usize, t: f32) -> f32 { if self.held { t } else { ramp(t, i as f32 * 0.052, 0.52 + i as f32 * 0.058) } }
    fn soft(&self, t: f32) -> f32 { if self.held { ramp(t, 0.08, 0.38) } else { 1.0 } }
    fn bead(&self, i: usize, t: f32) -> Bead {
        let from = self.right - self.r - self.rest() * i as f32;
        let v = self.u(i, t);
        let mid = (PI * v).sin().max(0.0);
        let hand = if self.held { self.sag.clamp(-self.r, self.r) * 0.6 * mid * i as f32 / (BEADS - 1) as f32 } else { 0.0 };
        Bead {
            x: lerp(from, self.c.x, v),
            y: self.c.y + self.r * 0.30 * mid * self.soft(t) * (v * 5.2 - i as f32 * 0.62).sin() + hand,
            r: self.r * (1.0 - THIN[i] * self.soft(t) * mid.powf(0.8)),
        }
    }
    /// Where the end of the bar is: right under the finger while it is held.
    pub fn tail(&self, t: f32) -> Pos2 { let b = self.bead(BEADS - 1, t); pos2(b.x, b.y) }

    /// The middle line and half the height of the liquid at `x`.
    fn body_at(&self, x: f32, b: &[Bead], rest: f32) -> (f32, f32) {
        let circle = |b: &Bead| (b.r * b.r - (x - b.x) * (x - b.x)).max(0.0).sqrt();
        let tail = &b[0];
        if x <= tail.x { return (tail.y, circle(tail)); }
        for w in b.windows(2) {
            let (p, q) = (&w[0], &w[1]);
            if x > q.x { continue; }
            let gap = (q.x - p.x).max(0.001);
            let k = (x - p.x) / gap;
            let s = k * k * (3.0 - 2.0 * k);
            let y = lerp(p.y, q.y, s);
            // pulled apart it gets a waist, thins to a thread, and tears into round drops
            let stretch = gap / rest;
            let waist = 1.0 - 0.75 * ramp(stretch, 1.05, 2.1) * (PI * k).sin();
            let torn = ramp(stretch, 1.9, 2.4);
            let bridge = lerp(p.r, q.r, s) * waist;
            let apart = circle(p).max(circle(q));
            return (y, lerp(bridge, apart, torn).max(apart));
        }
        let last = b[b.len() - 1];
        (last.y, circle(&last))
    }

    /// `body` is the colour of the bar; it turns into `ink` from the bubble's side on.
    pub fn draw(&self, p: &Painter, t: f32, body: Color32, ink: Color32, deep: Color32) {
        let rest = self.rest().max(1.0);
        // from the tail to the bubble
        let mut b: Vec<Bead> = (0..BEADS).rev().map(|i| self.bead(i, t)).collect();
        let hold = ramp(t, 0.0, 0.16);
        let from = b[0].x - b[0].r;
        let to = if hold > 0.02 {
            b.push(Bead { x: self.c.x.max(b[BEADS - 1].x + 0.01), y: self.c.y, r: self.r * 0.86 * hold });
            self.c.x
        } else { b[BEADS - 1].x + b[BEADS - 1].r };
        if to - from < 1.0 { return; }
        let px = 1.0 / p.pixels_per_point();
        let n = (((to - from) / 2.0) as usize).clamp(8, 420);
        let lit = ramp(t, 0.05, 0.4);
        // rows of one column: soft edge, light, body, shade, soft edge
        const ROWS: [f32; 7] = [-1.0, -1.0, -0.5, 0.05, 0.55, 1.0, 1.0];
        let k = ROWS.len() as u32;
        let mut m = Mesh::default();
        for i in 0..=n {
            // closer together at the round tail
            let e = i as f32 / n as f32;
            let x = from + (to - from) * (e * e * 0.35 + e * 0.65);
            let (y, h) = self.body_at(x, &b, rest);
            let at = ((x - self.left) / (self.right - self.left)).clamp(0.0, 1.0);
            let base = mix(body, ink, ramp(t + 0.30 * at, 0.18, 0.50));
            for (row, f) in ROWS.iter().enumerate() {
                let edge = if row == 0 { -px } else if row == 6 { px } else { 0.0 };
                let light = if row <= 2 { mix(base, Color32::WHITE, [0.34, 0.34, 0.16][row] * lit) } else if row >= 4 { mix(base, deep, [0.28, 0.62, 0.62][row - 4] * lit) } else { base };
                let c = if row == 0 || row == 6 || h < px { Color32::TRANSPARENT } else { light };
                m.vertices.push(Vertex { pos: pos2(x, y + h * f + edge), uv: WHITE_UV, color: c });
            }
        }
        for i in 0..n as u32 {
            for r in 0..k - 1 {
                let (q, w) = (i * k + r, (i + 1) * k + r);
                m.add_triangle(q, w, w + 1);
                m.add_triangle(q, w + 1, q + 1);
            }
        }
        p.add(Shape::mesh(m));
    }

    /// The light the stream gives off while it runs.
    pub fn glow(&self, p: &Painter, t: f32, ink: Color32) {
        let k = 0.30 * (PI * ramp(t, 0.02, 0.98)).sin();
        for i in (0..BEADS).step_by(2) {
            let b = self.bead(i, t);
            halo(p, pos2(b.x, b.y), b.r, 22.0, ink, k * (PI * self.u(i, t)).sin().max(0.0));
        }
    }
}

/// Drops thrown out of a round thing that fall back into it, with a neck while they are close.
pub fn drops(p: &Painter, c: Pos2, r: f32, b: f32, n: usize, ink: Color32) {
    if n == 0 || b <= 0.001 || b >= 0.999 { return; }
    for i in 0..n {
        let at = (172.0 + i as f32 * 106.0 / (n - 1).max(1) as f32).to_radians();
        let v = (b * (1.0 + 0.35 * ((i * 3) % 4) as f32 / 3.0)).min(1.0);
        let far = r * 0.7 + (28.0 + 18.0 * ((i * 5) % 3) as f32 / 2.0) * (PI * v).sin();
        let size = (8.5 - 1.6 * ((i * 2) % 3) as f32) * (1.0 - 0.35 * v);
        let d = Vec2::angled(at);
        let gap = far - size - r;
        if (-size..14.0).contains(&gap) {
            let side = d.rot90();
            let hold = 1.0 - ramp(gap, 0.0, 14.0);
            let (w0, w1) = (size * 1.7 * hold, size * 0.75 * hold);
            let (q0, q1) = (c + d * (r - 3.0), c + d * far);
            p.add(Shape::convex_polygon(vec![q0 + side * w0, q1 + side * w1, q1 - side * w1, q0 - side * w0], ink, Stroke::NONE));
        }
        p.circle_filled(c + d * far, size, ink);
    }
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
    fn stream(held: bool) -> Stream { Stream { left: 0.0, right: 400.0, r: 29.0, c: pos2(437.0, 0.0), held, sag: 0.0 } }

    #[test]
    fn the_tail_is_where_the_finger_is() {
        let s = stream(true);
        for k in 0..=20 {
            let t = k as f32 / 20.0;
            let want = lerp(29.0, 437.0, t);
            assert!((s.tail(t).x - want).abs() < 0.01, "at {t}: {} not {want}", s.tail(t).x);
        }
    }
    #[test]
    fn beads_never_overtake_each_other() {
        for held in [true, false] {
            let s = stream(held);
            for k in 0..=100 {
                let t = k as f32 / 100.0;
                for i in 1..BEADS { assert!(s.bead(i, t).x <= s.bead(i - 1, t).x + 0.01); }
            }
        }
    }
    #[test]
    fn all_of_it_ends_in_the_bubble() {
        let s = stream(false);
        for i in 0..BEADS { let b = s.bead(i, 1.0); assert!((b.x - 437.0).abs() < 0.01 && b.y.abs() < 0.01); }
    }
}
