//! Pages, the blur over them and small pictures of them, drawn with OpenGL ES 3.
use egui_glow::glow::{self, HasContext};
use frost::{Frame, PageLayer, TabId, egui::{Color32, Rect}};
use std::{collections::HashMap, sync::Arc};

/// A page's latest picture, which Gecko draws into a texture of its own kind.
pub struct Page { pub tex: u32, pub turn: [f32; 16] }

struct Target { tex: glow::Texture, fbo: glow::Framebuffer, w: i32, h: i32 }

pub struct Pages {
    gl: Arc<glow::Context>,
    page: glow::Program,
    frost: glow::Program,
    down: glow::Program,
    up: glow::Program,
    vao: glow::VertexArray,
    scene: Option<Target>,
    steps: Vec<Target>,
    small: Option<Target>,
    pub all: HashMap<TabId, Page>,
}

const EXTERNAL: u32 = 0x8D65;

/// A rectangle in pixels, counted from the top left corner.
const VERTEX: &str = "#version 300 es
uniform vec2 screen; uniform vec4 rect; out vec2 at; out vec2 uv;
void main(){ uv = vec2(gl_VertexID & 1, gl_VertexID >> 1); at = rect.xy + uv * rect.zw; vec2 p = at / screen * 2.0 - 1.0; gl_Position = vec4(p.x, -p.y, 0.0, 1.0); }";
const ROUND: &str = "
uniform vec4 rect; uniform float radius; uniform float alpha; in vec2 at; in vec2 uv; out vec4 c;
float inside(){ vec2 d = abs(at - rect.xy - rect.zw * 0.5) - rect.zw * 0.5 + radius; return clamp(0.5 - (length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - radius), 0.0, 1.0); }";
// what has the colour the page is painted on lets through what lies behind; words keep their soft edges
const PAGE: &str = "uniform samplerExternalOES pic; uniform mat4 turn; uniform float part; uniform vec3 ground; uniform float keep; uniform float reach;
vec3 look(vec2 u){ return texture(pic, (turn * vec4(u.x, 1.0 - u.y * part, 0.0, 1.0)).xy).rgb; }
float bare(vec2 d){ return 1.0 - smoothstep(0.03, 0.12, distance(look(uv + d / rect.zw), ground)); }
float around(float n){ float r = reach * n; return bare(vec2(r, 0.0)) + bare(vec2(-r, 0.0)) + bare(vec2(0.0, r)) + bare(vec2(0.0, -r)); }
float side(vec2 d){ return bare(d) * bare(d * 0.5); }
void main(){ vec3 p = look(uv); float gone = 0.0;
if (keep < 1.0) {
  // the least ink on this ground that gives such a colour: the soft edge of a letter is part ink, part ground
  vec3 ink = max((p - ground) / max(1.0 - ground, 0.004), (ground - p) / max(ground, 0.004));
  gone = (1.0 - keep) * (1.0 - clamp(max(ink.r, max(ink.g, ink.b)), 0.0, 1.0));
  if (gone > 0.004) {
    // ink next to bare ground is the edge of a letter; further in it is a button or a picture, which stay whole
    if (bare(vec2(0.0)) < 1.0) gone *= max(max(bare(vec2(1.6, 0.0)), bare(vec2(-1.6, 0.0))), max(bare(vec2(0.0, 1.6)), bare(vec2(0.0, -1.6))));
    // white words on a coloured button have the ground's colour as well, but little ground about them
    float near = gone > 0.004 ? around(2.0) + around(4.0) : 8.0;
    if (near < 6.0) {
      float share = smoothstep(7.0, 9.6, near + around(1.0) + around(3.0) + around(5.0) + around(6.0));
      // right by the edge of something: a whole side of it is bare
      if (share < 1.0) {
        float r = reach, d = r * 0.7;
        float e = side(vec2(r, 0.0)), w = side(vec2(-r, 0.0)), n = side(vec2(0.0, -r)), s = side(vec2(0.0, r));
        float ne = side(vec2(d, -d)), nw = side(vec2(-d, -d)), se = side(vec2(d, d)), sw = side(vec2(-d, d));
        share = max(share, max(max(max(nw * n * ne, ne * e * se), max(se * s * sw, sw * w * nw)), max(max(n * ne * e, e * se * s), max(s * sw * w, w * nw * n))));
      }
      gone *= share;
    }
  }
}
float a = alpha * inside(); c = vec4(clamp(p - ground * gone, 0.0, 1.0 - gone), 1.0 - gone) * a; }";
// the blur gets a touch more colour, so that what is behind stays alive
const FROST: &str = "uniform sampler2D pic; uniform vec2 screen; uniform vec3 ground;
void main(){ vec2 t = at / screen; vec4 q = texture(pic, vec2(t.x, 1.0 - t.y)); vec3 k = q.rgb + ground * (1.0 - q.a); float l = dot(k, vec3(0.2126, 0.7152, 0.0722)); k = clamp(mix(vec3(l), k, 1.25), 0.0, 1.0); float a = alpha * inside(); c = vec4(k * a, a); }";
const DOWN: &str = "uniform sampler2D pic; uniform vec2 px; in vec2 at; in vec2 uv; out vec4 c;
void main(){ vec2 t = vec2(uv.x, 1.0 - uv.y); c = (texture(pic, t) * 4.0 + texture(pic, t - px) + texture(pic, t + px) + texture(pic, t + vec2(px.x, -px.y)) + texture(pic, t + vec2(-px.x, px.y))) / 8.0; }";
const UP: &str = "uniform sampler2D pic; uniform vec2 px; in vec2 at; in vec2 uv; out vec4 c;
void main(){ vec2 t = vec2(uv.x, 1.0 - uv.y); vec4 s = texture(pic, t + vec2(-px.x * 2.0, 0.0)) + texture(pic, t + vec2(px.x * 2.0, 0.0)) + texture(pic, t + vec2(0.0, px.y * 2.0)) + texture(pic, t + vec2(0.0, -px.y * 2.0));
s += (texture(pic, t + vec2(-px.x, px.y)) + texture(pic, t + px) + texture(pic, t - px) + texture(pic, t + vec2(px.x, -px.y))) * 2.0; c = s / 12.0; }";

impl Pages {
    pub fn new(gl: Arc<glow::Context>) -> Result<Self, String> {
        let head = "#version 300 es\nprecision highp float;\n";
        unsafe {
            Ok(Pages {
                page: program(&gl, &format!("#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\nprecision highp float;\nprecision mediump samplerExternalOES;\n{ROUND}{PAGE}"))?,
                frost: program(&gl, &format!("{head}{ROUND}{FROST}"))?,
                down: program(&gl, &format!("{head}{DOWN}"))?,
                up: program(&gl, &format!("{head}{UP}"))?,
                vao: gl.create_vertex_array()?,
                scene: None, steps: vec![], small: None, all: HashMap::new(), gl,
            })
        }
    }

    /// The colour under everything, the pages, and the blur; the interface goes on top.
    pub fn draw(&mut self, f: &Frame, w: i32, h: i32, scale: f32) {
        unsafe {
            let gl = self.gl.clone();
            gl.disable(glow::SCISSOR_TEST); gl.disable(glow::DEPTH_TEST); gl.disable(glow::CULL_FACE);
            gl.color_mask(true, true, true, true);
            gl.bind_vertex_array(Some(self.vao));
            gl.active_texture(glow::TEXTURE0);
            let blurred = !f.frosts.is_empty() && f.pages.iter().any(|p| self.all.contains_key(&p.id));
            if blurred {
                size(&gl, &mut self.scene, w, h);
                gl.bind_framebuffer(glow::FRAMEBUFFER, self.scene.as_ref().map(|t| t.fbo));
            } else { gl.bind_framebuffer(glow::FRAMEBUFFER, None); }
            gl.viewport(0, 0, w, h);
            let [r, g, b, _] = f.base.to_normalized_gamma_f32();
            let v = f.veil;
            gl.clear_color(r * v, g * v, b * v, v);
            gl.clear(glow::COLOR_BUFFER_BIT);
            gl.enable(glow::BLEND);
            gl.blend_equation(glow::FUNC_ADD);
            gl.blend_func(glow::ONE, glow::ONE_MINUS_SRC_ALPHA);
            for p in &f.pages { self.page(p, f.clear, f.area, w, h, scale); }
            if !blurred { return; }

            let scene = self.scene.as_ref().unwrap();
            gl.bind_framebuffer(glow::READ_FRAMEBUFFER, Some(scene.fbo));
            gl.bind_framebuffer(glow::DRAW_FRAMEBUFFER, None);
            gl.blit_framebuffer(0, 0, w, h, 0, 0, w, h, glow::COLOR_BUFFER_BIT, glow::NEAREST);
            gl.disable(glow::BLEND);
            // half the size again and again, then back up: a wide, even blur for little work
            const STEPS: usize = 4;
            let mut steps: Vec<Option<Target>> = std::mem::take(&mut self.steps).into_iter().map(Some).collect();
            steps.resize_with(STEPS, || None);
            for (i, s) in steps.iter_mut().enumerate() { size(&gl, s, (w >> (i + 1)).max(1), (h >> (i + 1)).max(1)); }
            self.steps = steps.into_iter().flatten().collect();
            let spread = (scale / 3.0).clamp(0.6, 1.4);
            for i in 0..STEPS { let from = if i == 0 { scene } else { &self.steps[i - 1] }; self.pass(self.down, from, &self.steps[i], 0.5 * spread); }
            for i in (1..STEPS).rev() { self.pass(self.up, &self.steps[i], &self.steps[i - 1], 0.5 * spread); }

            gl.bind_framebuffer(glow::FRAMEBUFFER, None);
            gl.viewport(0, 0, w, h);
            gl.enable(glow::BLEND);
            gl.use_program(Some(self.frost));
            gl.bind_texture(glow::TEXTURE_2D, Some(self.steps[0].tex));
            gl.uniform_3_f32(gl.get_uniform_location(self.frost, "ground").as_ref(), r, g, b);
            for q in &f.frosts { self.place(self.frost, q.rect, q.radius, q.alpha, w, h, scale); gl.draw_arrays(glow::TRIANGLE_STRIP, 0, 4); }
        }
    }

    unsafe fn pass(&self, prog: glow::Program, from: &Target, to: &Target, spread: f32) {
        let gl = &self.gl;
        unsafe {
            gl.bind_framebuffer(glow::FRAMEBUFFER, Some(to.fbo));
            gl.viewport(0, 0, to.w, to.h);
            gl.use_program(Some(prog));
            gl.bind_texture(glow::TEXTURE_2D, Some(from.tex));
            gl.uniform_2_f32(gl.get_uniform_location(prog, "screen").as_ref(), 1.0, 1.0);
            gl.uniform_4_f32(gl.get_uniform_location(prog, "rect").as_ref(), 0.0, 0.0, 1.0, 1.0);
            gl.uniform_2_f32(gl.get_uniform_location(prog, "px").as_ref(), spread / from.w as f32, spread / from.h as f32);
            gl.draw_arrays(glow::TRIANGLE_STRIP, 0, 4);
        }
    }
    unsafe fn place(&self, prog: glow::Program, r: Rect, radius: f32, alpha: f32, w: i32, h: i32, scale: f32) {
        let gl = &self.gl;
        unsafe {
            gl.uniform_2_f32(gl.get_uniform_location(prog, "screen").as_ref(), w as f32, h as f32);
            gl.uniform_4_f32(gl.get_uniform_location(prog, "rect").as_ref(), r.left() * scale, r.top() * scale, r.width() * scale, r.height() * scale);
            gl.uniform_1_f32(gl.get_uniform_location(prog, "radius").as_ref(), radius * scale);
            gl.uniform_1_f32(gl.get_uniform_location(prog, "alpha").as_ref(), alpha);
        }
    }
    unsafe fn page(&self, l: &PageLayer, clear: bool, area: Rect, w: i32, h: i32, scale: f32) {
        let (Some(p), gl) = (self.all.get(&l.id), &self.gl) else { return };
        let Some(tex) = std::num::NonZeroU32::new(p.tex) else { return };
        unsafe {
            gl.use_program(Some(self.page));
            gl.bind_texture(EXTERNAL, Some(glow::NativeTexture(tex)));
            self.place(self.page, l.rect, l.radius, l.alpha, w, h, scale);
            gl.uniform_matrix_4_f32_slice(gl.get_uniform_location(self.page, "turn").as_ref(), false, &p.turn);
            // what doesn't fit the height is cut off, not squeezed
            let part = l.rect.height() * area.width() / (l.rect.width() * area.height()).max(1.0);
            let [r, g, b, _] = l.ground.to_normalized_gamma_f32();
            gl.uniform_3_f32(gl.get_uniform_location(self.page, "ground").as_ref(), r, g, b);
            gl.uniform_1_f32(gl.get_uniform_location(self.page, "keep").as_ref(), if clear { l.solid } else { 1.0 });
            gl.uniform_1_f32(gl.get_uniform_location(self.page, "reach").as_ref(), 6.0 * scale * l.rect.width() / area.width().max(1.0));
            gl.uniform_1_f32(gl.get_uniform_location(self.page, "part").as_ref(), part);
            gl.draw_arrays(glow::TRIANGLE_STRIP, 0, 4);
            gl.bind_texture(EXTERNAL, None);
        }
    }

    /// A small picture of a page for the overview, and its colour along the top.
    pub fn snap(&mut self, id: TabId, area: Rect, most: i32) -> Option<(usize, usize, Vec<u8>)> {
        if !self.all.contains_key(&id) || area.width() < 1.0 { return None; }
        let (w, h) = (most, (most as f32 * area.height() / area.width()) as i32);
        unsafe {
            let gl = self.gl.clone();
            size(&gl, &mut self.small, w, h);
            gl.bind_framebuffer(glow::FRAMEBUFFER, self.small.as_ref().map(|t| t.fbo));
            gl.viewport(0, 0, w, h);
            gl.disable(glow::SCISSOR_TEST); gl.disable(glow::BLEND);
            gl.bind_vertex_array(Some(self.vao));
            gl.active_texture(glow::TEXTURE0);
            let all = Rect::from_min_size(Default::default(), frost::egui::vec2(w as f32, h as f32));
            self.page(&PageLayer { id, rect: all, radius: 0.0, alpha: 1.0, ground: Color32::BLACK, solid: 1.0 }, false, all, w, h, 1.0);
            let mut px = vec![0u8; (w * h * 4) as usize];
            gl.pixel_store_i32(glow::PACK_ALIGNMENT, 1);
            gl.read_pixels(0, 0, w, h, glow::RGBA, glow::UNSIGNED_BYTE, glow::PixelPackData::Slice(Some(&mut px)));
            gl.bind_framebuffer(glow::FRAMEBUFFER, None);
            // OpenGL counts lines from the bottom
            let line = (w * 4) as usize;
            let px: Vec<u8> = px.chunks_exact(line).rev().flatten().copied().collect();
            // nothing was drawn there yet
            if px.chunks_exact(4).all(|c| c[..3] == [0, 0, 0]) { return None; }
            Some((w as usize, h as usize, px))
        }
    }
}

/// The colour most of a page is painted on, if there is one to speak of. `was` stays while a fair part still has it.
pub fn ground(px: &[u8], was: Option<[u8; 3]>) -> Option<[u8; 3]> {
    let share = |g: [u8; 3]| px.chunks_exact(4).filter(|c| (0..3).map(|i| c[i].abs_diff(g[i]) as u32).sum::<u32>() < 18).count() as f32 / (px.len() / 4).max(1) as f32;
    if let Some(w) = was && share(w) > 0.3 { return was; }
    let mut n: HashMap<[u8; 3], u32> = HashMap::new();
    for c in px.chunks_exact(4) { *n.entry([c[0], c[1], c[2]]).or_default() += 1; }
    let mut n: Vec<_> = n.into_iter().collect();
    n.sort_by_key(|(_, n)| std::cmp::Reverse(*n));
    n.into_iter().take(6).map(|(c, _)| (c, share(c))).filter(|(_, s)| *s > 0.22).max_by(|a, b| a.1.total_cmp(&b.1)).map(|(c, _)| c)
}

/// The colour that fills most of the first lines of a picture.
pub fn top_colour(w: usize, px: &[u8]) -> Color32 {
    let mut n: HashMap<[u8; 3], u32> = HashMap::new();
    for c in px[..(w * 4 * 3).min(px.len())].chunks_exact(4) { *n.entry([c[0] & !3, c[1] & !3, c[2] & !3]).or_default() += 1; }
    let [r, g, b] = n.into_iter().max_by_key(|(_, n)| *n).map_or([255; 3], |(c, _)| c);
    Color32::from_rgb(r | r >> 6, g | g >> 6, b | b >> 6)
}

unsafe fn size(gl: &glow::Context, t: &mut Option<Target>, w: i32, h: i32) {
    if t.as_ref().is_some_and(|t| (t.w, t.h) == (w, h)) { return; }
    unsafe {
        if let Some(t) = t.take() { gl.delete_framebuffer(t.fbo); gl.delete_texture(t.tex); }
        let (Ok(tex), Ok(fbo)) = (gl.create_texture(), gl.create_framebuffer()) else { return };
        gl.bind_texture(glow::TEXTURE_2D, Some(tex));
        gl.tex_image_2d(glow::TEXTURE_2D, 0, glow::RGBA8 as i32, w, h, 0, glow::RGBA, glow::UNSIGNED_BYTE, glow::PixelUnpackData::Slice(None));
        for (k, v) in [(glow::TEXTURE_MIN_FILTER, glow::LINEAR), (glow::TEXTURE_MAG_FILTER, glow::LINEAR), (glow::TEXTURE_WRAP_S, glow::CLAMP_TO_EDGE), (glow::TEXTURE_WRAP_T, glow::CLAMP_TO_EDGE)] { gl.tex_parameter_i32(glow::TEXTURE_2D, k, v as i32); }
        gl.bind_framebuffer(glow::FRAMEBUFFER, Some(fbo));
        gl.framebuffer_texture_2d(glow::FRAMEBUFFER, glow::COLOR_ATTACHMENT0, glow::TEXTURE_2D, Some(tex), 0);
        *t = Some(Target { tex, fbo, w, h });
    }
}

unsafe fn program(gl: &glow::Context, fragment: &str) -> Result<glow::Program, String> {
    unsafe {
        let p = gl.create_program()?;
        for (kind, src) in [(glow::VERTEX_SHADER, VERTEX), (glow::FRAGMENT_SHADER, fragment)] {
            let s = gl.create_shader(kind)?;
            gl.shader_source(s, src);
            gl.compile_shader(s);
            if !gl.get_shader_compile_status(s) { return Err(gl.get_shader_info_log(s)); }
            gl.attach_shader(p, s);
            gl.delete_shader(s);
        }
        gl.link_program(p);
        if !gl.get_program_link_status(p) { return Err(gl.get_program_info_log(p)); }
        Ok(p)
    }
}
