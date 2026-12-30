//! Pictures of sites, larger than the ones the engine hands out: what a page itself offers, made fit for a tile.

pub type Picture = (usize, usize, Vec<u8>);

/// How large they are kept: enough for a tile on a dense screen.
const SIDE: usize = 96;

pub fn png(b: &[u8]) -> Option<Picture> {
    let mut d = png::Decoder::new(std::io::Cursor::new(b));
    d.set_transformations(png::Transformations::normalize_to_color8() | png::Transformations::ALPHA);
    let mut r = d.read_info().ok()?;
    if r.info().width > 4096 || r.info().height > 4096 { return None; }
    let mut px = vec![0; r.output_buffer_size()?];
    let i = r.next_frame(&mut px).ok()?;
    px.truncate(i.buffer_size());
    let rgba = match i.color_type { png::ColorType::Rgba => px, png::ColorType::GrayscaleAlpha => px.chunks_exact(2).flat_map(|c| [c[0], c[0], c[0], c[1]]).collect(), _ => return None };
    Some((i.width as usize, i.height as usize, rgba))
}

/// The largest picture of an .ico file.
fn ico(b: &[u8]) -> Option<Picture> {
    let u16_at = |i: usize| Some(u16::from_le_bytes(b.get(i..i + 2)?.try_into().ok()?) as usize);
    let u32_at = |i: usize| Some(u32::from_le_bytes(b.get(i..i + 4)?.try_into().ok()?) as usize);
    if u32_at(0)? != 0x0001_0000 { return None; }
    let mut all: Vec<(usize, usize, usize, usize)> = (0..u16_at(4)?.min(40)).filter_map(|i| {
        let at = 6 + 16 * i;
        let side = match b.get(at)? { 0 => 256, n => *n as usize };
        Some((side, u16_at(at + 6)?, u32_at(at + 8)?, u32_at(at + 12)?))
    }).collect();
    all.sort_by(|a, b| b.cmp(a));
    all.into_iter().find_map(|(_, _, len, from)| {
        let d = b.get(from..from.checked_add(len)?)?;
        if d.starts_with(b"\x89PNG") { return png(d); }
        let at = |i: usize| Some(u32::from_le_bytes(d.get(i..i + 4)?.try_into().ok()?) as usize);
        let (head, w, h) = (at(0)?, at(4)?, at(8)? / 2);
        // only the kind that carries its own see-through edge
        if u16::from_le_bytes(d.get(14..16)?.try_into().ok()?) != 32 || at(16)? != 0 || w == 0 || h == 0 || w > 256 || h > 256 { return None; }
        let px = d.get(head..head.checked_add(w * h * 4)?)?;
        let mut o = Vec::with_capacity(w * h * 4);
        for y in (0..h).rev() { for c in px[y * w * 4..(y + 1) * w * 4].chunks_exact(4) { o.extend([c[2], c[1], c[0], c[3]]); } }
        // old ones leave the fourth number empty
        o.chunks_exact(4).any(|c| c[3] > 0).then_some((w, h, o))
    })
}

/// Any of the kinds a site may send, no larger than it needs to be.
pub fn read(b: &[u8]) -> Option<Picture> {
    let (w, h, px) = if b.starts_with(b"\x89PNG") { png(b)? } else { ico(b)? };
    // something long and thin is a banner, not a picture of a site
    if w < 16 || h < 16 || w > h * 2 || h > w * 2 { return None; }
    Some(fit(w, h, px))
}

/// Makes it smaller by weighing every pixel that falls into a new one.
fn fit(w: usize, h: usize, px: Vec<u8>) -> Picture {
    let k = w.max(h) as f32 / SIDE as f32;
    if k <= 1.0 { return (w, h, px); }
    let (nw, nh) = (((w as f32 / k).round() as usize).max(1), ((h as f32 / k).round() as usize).max(1));
    let (kx, ky) = (w as f32 / nw as f32, h as f32 / nh as f32);
    let span = |i: usize, k: f32, n: usize| {
        let (a, b) = (i as f32 * k, (i + 1) as f32 * k);
        (a as usize..(b.ceil() as usize).min(n)).map(move |j| (j, ((j + 1) as f32).min(b) - (j as f32).max(a)))
    };
    let mut o = Vec::with_capacity(nw * nh * 4);
    for y in 0..nh { for x in 0..nw {
        let (mut c, mut all) = ([0.0f32; 4], 0.0);
        for (j, v) in span(y, ky, h) { for (i, u) in span(x, kx, w) {
            let q = &px[(j * w + i) * 4..][..4];
            let (m, t) = (u * v, u * v * q[3] as f32 / 255.0);
            for n in 0..3 { c[n] += q[n] as f32 * t; }
            c[3] += t;
            all += m;
        } }
        let a = c[3].max(1e-6);
        o.extend([(c[0] / a).round() as u8, (c[1] / a).round() as u8, (c[2] / a).round() as u8, (c[3] / all.max(1e-6) * 255.0).round() as u8]);
    } }
    (nw, nh, o)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn bmp(side: u32, c: [u8; 4]) -> Vec<u8> {
        let mut d = 40u32.to_le_bytes().to_vec();
        for v in [side, side * 2] { d.extend(v.to_le_bytes()); }
        d.extend([1, 0, 32, 0]);
        d.extend([0; 24]);
        for y in 0..side { for _ in 0..side { d.extend(if y == side - 1 { [9, 9, 9, 255] } else { c }); } }
        d
    }
    #[test]
    fn the_largest_in_an_ico() {
        let (a, b) = (bmp(16, [1, 2, 3, 255]), bmp(48, [30, 20, 10, 200]));
        let mut f = vec![0, 0, 1, 0, 2, 0];
        let mut at = 6 + 32;
        for (s, d) in [(16u8, &a), (48, &b)] { f.extend([s, s, 0, 0, 1, 0, 32, 0]); f.extend((d.len() as u32).to_le_bytes()); f.extend((at as u32).to_le_bytes()); at += d.len(); }
        f.extend(&a); f.extend(&b);
        let (w, h, px) = read(&f).unwrap();
        // its rows lie upside down in the file
        assert_eq!((w, h, &px[..4], &px[48 * 4 * 10..][..4]), (48, 48, &[9, 9, 9, 255][..], &[10, 20, 30, 200][..]));
        for n in 0..f.len().min(400) { read(&f[..n]); }
        assert!(read(b"<html>").is_none());
    }
    #[test]
    fn smaller_without_dark_edges() {
        // white next to nothing stays white, only thinner
        let px: Vec<u8> = (0..200 * 200).flat_map(|i| if i % 2 == 0 { [255, 255, 255, 255] } else { [0, 0, 0, 0] }).collect();
        let (w, h, o) = fit(200, 200, px);
        assert_eq!((w, h), (96, 96));
        assert!(o.chunks_exact(4).all(|c| c[0] == 255 && (90..165).contains(&c[3])));
    }
}
