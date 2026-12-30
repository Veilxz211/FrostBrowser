//! Colours and motion, the same as in the Android app.
use egui::Color32;
use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum ThemeMode { #[default] System, Light, Dark }

#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum Accent { #[default] Frost, Ocean, Violet, Mint, Sunset, Mono, Rose, Gold, Forest, Own }

impl Accent {
    pub const ALL: [Accent; 10] = [Accent::Frost, Accent::Ocean, Accent::Violet, Accent::Mint, Accent::Sunset, Accent::Mono, Accent::Rose, Accent::Gold, Accent::Forest, Accent::Own];
    /// `hue` is for the one that is mixed by hand.
    pub fn colors(self, hue: f32) -> (Color32, Color32) {
        let c = Color32::from_rgb;
        match self {
            Accent::Frost => (c(0x2F, 0x6B, 0xFF), c(0x38, 0xBD, 0xF8)),
            Accent::Ocean => (c(0x2F, 0x80, 0xED), c(0x56, 0xCC, 0xF2)),
            Accent::Violet => (c(0x7C, 0x6C, 0xFF), c(0xFF, 0x7E, 0xB3)),
            Accent::Mint => (c(0x11, 0x99, 0x8E), c(0x38, 0xEF, 0x7D)),
            Accent::Sunset => (c(0xFF, 0x6A, 0x3D), c(0xFF, 0xC2, 0x3D)),
            Accent::Mono => (c(0x5B, 0x5B, 0x66), c(0x9A, 0x9A, 0xA6)),
            Accent::Rose => (c(0xE6, 0x3E, 0x7B), c(0xFF, 0x8F, 0xB1)),
            Accent::Gold => (c(0xC9, 0x8A, 0x12), c(0xF6, 0xC9, 0x4C)),
            Accent::Forest => (c(0x2E, 0x7D, 0x4F), c(0x7F, 0xC4, 0x6B)),
            Accent::Own => { let h = |x: f32, s, v| egui::ecolor::Hsva::new((x / 360.0).rem_euclid(1.0), s, v, 1.0).into(); (h(hue, 0.78, 0.86), h(hue + 24.0, 0.58, 0.98)) }
        }
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug, Default, Serialize, Deserialize)]
pub enum BarSize { Small, #[default] Normal, Large }
impl BarSize {
    pub fn height(self) -> f32 { match self { BarSize::Small => 50.0, BarSize::Normal => 58.0, BarSize::Large => 66.0 } }
}

#[derive(Clone, Copy)]
pub struct Palette {
    pub dark: bool,
    pub content: Color32,
    pub secondary: Color32,
    /// Behind everything: the start screen, the cards.
    pub base: Color32,
    /// Lies over the blur of the bar.
    pub bar: Color32,
    /// Menus and questions: solid.
    pub pop: Color32,
    /// The panels in the middle, a side of theirs, and the cards on them.
    pub sheet: Color32,
    pub side: Color32,
    pub card: Color32,
    /// The panel with the tabs.
    pub dock: Color32,
    /// What is chosen lies a little higher than the rest.
    pub raised: Color32,
    /// Fill of buttons and fields on a surface.
    pub chip: Color32,
    pub hover: Color32,
    pub outline: Color32,
    pub accent: Color32,
    pub accent2: Color32,
    /// The accent for icons and words, readable on this theme.
    pub ink: Color32,
    pub danger: Color32,
    pub good: Color32,
}

pub fn a(c: Color32, alpha: f32) -> Color32 { c.gamma_multiply(alpha.clamp(0.0, 1.0)) }
pub fn mix(x: Color32, y: Color32, t: f32) -> Color32 { x.lerp_to_gamma(y, t.clamp(0.0, 1.0)) }

impl Palette {
    pub fn new(dark: bool, accent: Accent, hue: f32) -> Self {
        let (a1, a2) = accent.colors(hue);
        let navy = Color32::from_rgb(0x10, 0x20, 0x4A);
        let w = Color32::WHITE;
        let c = Color32::from_rgb;
        // greys with a breath of the chosen colour, so that everything belongs together
        let grey = |r, g, b, k| mix(c(r, g, b), a1, k);
        let pop = if dark { grey(0x20, 0x21, 0x25, 0.035) } else { w };
        Palette {
            dark,
            content: if dark { grey(0xEE, 0xEF, 0xF2, 0.02) } else { grey(0x18, 0x19, 0x1D, 0.03) },
            secondary: if dark { grey(0xA0, 0xA2, 0xAA, 0.05) } else { grey(0x65, 0x68, 0x71, 0.05) },
            base: if dark { grey(0x0E, 0x0F, 0x12, 0.03) } else { grey(0xF4, 0xF4, 0xF6, 0.025) },
            bar: if dark { a(grey(0x1B, 0x1C, 0x20, 0.035), 0.76) } else { a(w, 0.78) },
            pop,
            sheet: if dark { grey(0x1B, 0x1C, 0x20, 0.03) } else { grey(0xF6, 0xF6, 0xF8, 0.018) },
            side: if dark { a(Color32::BLACK, 0.20) } else { a(navy, 0.028) },
            card: if dark { a(w, 0.038) } else { w },
            dock: if dark { pop } else { grey(0xF3, 0xF4, 0xF6, 0.02) },
            raised: if dark { grey(0x3A, 0x3B, 0x41, 0.05) } else { w },
            chip: if dark { a(w, 0.075) } else { a(navy, 0.055) },
            hover: if dark { a(w, 0.055) } else { a(navy, 0.045) },
            outline: if dark { a(w, 0.085) } else { a(navy, 0.085) },
            accent: a1,
            accent2: a2,
            ink: if dark { mix(a1, w, 0.42) } else { a1 },
            danger: c(0xFF, 0x5A, 0x5F),
            good: c(0x22, 0xB8, 0x6B),
        }
    }
    /// The private deck: always dark, always violet.
    pub fn private() -> Self {
        let mut p = Palette::new(true, Accent::Violet, 0.0);
        p.accent = Color32::from_rgb(0x7A, 0x4D, 0xFF);
        p.accent2 = Color32::from_rgb(0xB3, 0x8B, 0xFF);
        p.base = Color32::from_rgb(0x12, 0x0D, 0x1F);
        p.pop = Color32::from_rgb(0x2A, 0x23, 0x3D);
        p.dock = p.pop;
        p.sheet = Color32::from_rgb(0x21, 0x1A, 0x32);
        p.raised = Color32::from_rgb(0x45, 0x39, 0x63);
        p.bar = a(Color32::from_rgb(0x2A, 0x20, 0x45), 0.78);
        p.ink = Color32::from_rgb(0xC9, 0xB3, 0xFF);
        p
    }
}
