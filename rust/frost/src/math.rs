//! Springs and ramps.

/// 0 before `from`, 1 after `to`, a soft step in between.
pub fn ramp(x: f32, from: f32, to: f32) -> f32 {
    let t = ((x - from) / (to - from)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}
pub fn lerp(a: f32, b: f32, t: f32) -> f32 { a + (b - a) * t }

/// Shoots a little past 1 and comes back: things that pop into place.
pub fn pop_ease(x: f32) -> f32 {
    let u = x.clamp(0.0, 1.0) - 1.0;
    1.0 + 2.7 * u * u * u + 1.7 * u * u
}

pub fn lerp_rect(a: egui::Rect, b: egui::Rect, t: f32) -> egui::Rect {
    egui::Rect::from_min_max(a.min + (b.min - a.min) * t, a.max + (b.max - a.max) * t)
}

/// A value on a spring: it can be sent somewhere else at any time and never jumps.
#[derive(Clone, Copy, Debug)]
pub struct Spring { pub x: f32, pub v: f32, pub to: f32, stiffness: f32, damping: f32 }

impl Spring {
    pub fn new(x: f32, ratio: f32, stiffness: f32) -> Self {
        Spring { x, v: 0.0, to: x, stiffness, damping: 2.0 * ratio * stiffness.sqrt() }
    }
    /// Quick and settled.
    pub fn snappy(x: f32) -> Self { Spring::new(x, 0.92, 420.0) }
    /// Lively, a little bounce.
    pub fn bouncy(x: f32) -> Self { Spring::new(x, 0.70, 380.0) }
    /// Big moves.
    pub fn glide(x: f32) -> Self { Spring::new(x, 0.88, 210.0) }
    /// The same place and speed, another temper.
    pub fn tune(&mut self, ratio: f32, stiffness: f32) { self.stiffness = stiffness; self.damping = 2.0 * ratio * stiffness.sqrt(); }
    pub fn go(&mut self, to: f32) { self.to = to; }
    pub fn set(&mut self, x: f32) { self.x = x; self.to = x; self.v = 0.0; }
    /// Held by a finger: exactly here, and still able to take over the speed it had.
    pub fn hold(&mut self, x: f32, dt: f32) {
        if dt > 0.0 { self.v = lerp(self.v, (x - self.x) / dt, 0.5).clamp(-40.0, 40.0); }
        self.x = x;
        self.to = x;
    }
    pub fn moving(&self) -> bool { (self.x - self.to).abs() > 0.0008 || self.v.abs() > 0.01 }
    /// One step in time. Says whether there is still a way to go.
    pub fn step(&mut self, dt: f32) -> bool {
        if !self.moving() { self.x = self.to; self.v = 0.0; return false; }
        let n = (dt / 0.004).ceil().clamp(1.0, 24.0);
        let h = dt / n;
        for _ in 0..n as usize {
            self.v += (self.stiffness * (self.to - self.x) - self.damping * self.v) * h;
            self.x += self.v * h;
        }
        if !self.moving() { self.x = self.to; self.v = 0.0; }
        true
    }
}

/// Runs once from 0 to 1 in a set time: splashes, sheens.
#[derive(Clone, Copy, Debug)]
pub struct Shot { pub at: f32, secs: f32 }
impl Shot {
    pub fn new(secs: f32) -> Self { Shot { at: 1.0, secs } }
    pub fn fire(&mut self) { self.at = 0.0; }
    /// Fires after a wait.
    pub fn fire_in(&mut self, wait: f32) { self.at = -wait / self.secs; }
    pub fn step(&mut self, dt: f32) -> bool {
        if self.at >= 1.0 { return false; }
        self.at = (self.at + dt / self.secs).min(1.0);
        true
    }
    pub fn now(&self) -> f32 { self.at.clamp(0.0, 1.0) }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn a_spring_arrives_and_rests() {
        for mut s in [Spring::snappy(0.0), Spring::bouncy(0.0), Spring::glide(0.0)] {
            s.go(1.0);
            let mut n = 0;
            while s.step(1.0 / 60.0) { n += 1; assert!(n < 200, "never rests"); assert!(s.x < 1.2); }
            assert_eq!(s.x, 1.0);
        }
    }
    #[test]
    fn a_long_frame_does_not_blow_it_up() {
        let mut s = Spring::snappy(0.0);
        s.go(1.0);
        for _ in 0..50 { s.step(0.1); assert!(s.x.abs() < 1.5); }
        assert_eq!(s.x, 1.0);
    }
}
