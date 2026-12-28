/*
 * A dark look for pages that have none. Colours are worked out element by element: light
 * backgrounds go dark, text is lightened only where it would be hard to read, and pictures and
 * brand colours stay as they are. (Turning the whole page inside out with a CSS filter is shorter,
 * but it ruins colours and some phones' graphics choke on it.)
 */
var frostDark = (() => {
  const PROPS = ["background-color", "background-image", "color", "border-top-color", "border-right-color", "border-bottom-color", "border-left-color", "fill"];
  const SKIP = /^(script|style|link|meta|head|title|noscript|template|br|wbr|img|picture|source|video|audio|canvas|iframe|embed|object|option|track|param)$/i;
  const NIGHT = [19, 20, 23], WHITE = [255, 255, 255];
  const BATCH = 700, LIMIT = 25000;

  let on = false, base = null, watcher = null, running = false, count = 0;
  let info = new WeakMap();   // element -> { bg: what is behind its text (null = a picture), ink: its own colour, wrote }
  const touched = new Set();  // elements whose inline style we changed
  let queue = [];

  // ---- colours ----
  const parse = (s) => {
    const m = /^rgba?\(([^)]+)\)$/.exec(s || "");
    if (!m) return null;
    const v = m[1].split(/[\s,\/]+/).map(parseFloat);
    return [v[0], v[1], v[2], v.length > 3 ? v[3] : 1];
  };
  const text = (c) => `rgba(${Math.round(c[0])},${Math.round(c[1])},${Math.round(c[2])},${c[3] === undefined ? 1 : c[3]})`;
  const hsl = ([r, g, b]) => {
    r /= 255; g /= 255; b /= 255;
    const hi = Math.max(r, g, b), lo = Math.min(r, g, b), l = (hi + lo) / 2, d = hi - lo;
    if (!d) return [0, 0, l];
    const s = d / (1 - Math.abs(2 * l - 1));
    const h = hi === r ? ((g - b) / d + 6) % 6 : hi === g ? (b - r) / d + 2 : (r - g) / d + 4;
    return [h * 60, s, l];
  };
  const rgb = (h, s, l) => {
    const a = s * Math.min(l, 1 - l);
    const f = (n) => { const k = (n + h / 30) % 12; return 255 * (l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1))); };
    return [f(0), f(8), f(4)];
  };
  const lum = (c) => {
    const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
    return 0.2126 * f(c[0]) + 0.7152 * f(c[1]) + 0.0722 * f(c[2]);
  };
  const contrast = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
  const over = (c, under) => [0, 1, 2].map((i) => c[i] * c[3] + under[i] * (1 - c[3]));

  const darkGround = (c) => {
    const [h, s, l] = hsl(c);
    // chroma, not saturation: near-white greys can have a high saturation and still be grey
    const chroma = (Math.max(c[0], c[1], c[2]) - Math.min(c[0], c[1], c[2])) / 255;
    if (l <= 0.4) return c;
    if (chroma < 0.12) return [...rgb(h, Math.min(s, 0.1), 0.082 + (1 - l) * 0.45), c[3]];
    if (l > 0.8) return [...rgb(h, Math.min(s, 0.45), 0.13 + (1 - l) * 0.5), c[3]];
    return c;   // a strong colour: a button, a banner; it is fine in the dark
  };
  const readable = (c, ground) => {
    const [h, s, l] = hsl(c);
    const chroma = (Math.max(c[0], c[1], c[2]) - Math.min(c[0], c[1], c[2])) / 255;
    const up = lum(ground) < 0.18;
    // keep the hue, walk the lightness until it reads
    for (let i = 1; i <= 10; i++) {
      const goal = up ? Math.max(l, 0.55) + (0.93 - Math.max(l, 0.55)) * (i / 10) : Math.min(l, 0.4) * (1 - i / 10);
      const t = rgb(h, Math.min(s, 0.9), goal);
      if (contrast(t, ground) >= (chroma < 0.2 ? 10 : 5)) return [...t, c[3]];
    }
    return up ? [236, 237, 240, c[3]] : [16, 17, 20, c[3]];
  };
  // only what our new ground made hard to read; a page's own faint text stays its own choice
  const ink4 = (c, now, was) => contrast(c, now) >= Math.min(4.2, (was ? contrast(c, was) : 21) * 0.9) ? c : readable(c, now);
  const edge = (c) => {
    const [h, s, l] = hsl(c);
    return s < 0.35 || l > 0.8 ? [...rgb(h, Math.min(s, 0.2), l > 0.5 ? 0.16 + (1 - l) * 0.5 : 0.32), c[3]] : c;
  };

  // ---- one element ----
  const parentOf = (el) => el.parentElement || (el.getRootNode() instanceof ShadowRoot ? el.getRootNode().host : null);
  const ground = (el) => { for (let e = parentOf(el); e; e = parentOf(e)) { const i = info.get(e); if (i) return i; } return { bg: NIGHT, was: WHITE }; };

  const plan = (el) => {
    const cs = getComputedStyle(el);
    const up = parentOf(el), upInfo = up && info.get(up);
    const set = {};
    // a colour that only came down from a parent we have already repainted: go by the original one
    let ink = parse(cs.color) || [0, 0, 0, 1];
    if (upInfo && upInfo.wrote && upInfo.wrote === text(ink)) ink = upInfo.ink;
    const behind = upInfo || ground(el);
    let bg = behind.bg, was = behind.was;   // what is behind the text now, and what the page had there

    const own = parse(cs.backgroundColor);
    if (own && own[3] > 0.03) {
      // a bar a few pixels thin is a line of a drawing (a menu icon), not a ground
      const thin = parseFloat(cs.height) <= 6 || parseFloat(cs.width) <= 6;
      const d = thin ? (bg ? ink4(own, bg, was) : own) : darkGround(own);
      if (d !== own) set["background-color"] = text(d);
      was = own[3] > 0.95 ? own.slice(0, 3) : was ? over(own, was) : null;
      bg = d[3] > 0.95 ? d.slice(0, 3) : bg ? over(d, bg) : d[3] > 0.6 ? d.slice(0, 3) : null;
    }
    const pic = cs.backgroundImage;
    if (pic && pic !== "none") {
      if (/url\(|element\(|image-set\(/.test(pic)) {
        // a picture that fills the element; a small icon does not count
        if (/cover|100%/.test(cs.backgroundSize) && !(own && own[3] > 0.9)) bg = was = null;
      } else if (/gradient\(/.test(pic)) {
        // a gradient can also be the filling of the letters
        const letters = (cs.backgroundClip || cs.webkitBackgroundClip) === "text";
        let first = null, had = null;
        const dark = pic.replace(/rgba?\([^)]+\)/g, (m) => {
          const c = parse(m);
          if (!c) return m;
          const d = letters ? (bg ? ink4(c, bg, was) : c) : darkGround(c);
          if (!first && d[3] > 0.6) { first = d; had = c; }
          return text(d);
        });
        if (dark !== pic) set["background-image"] = dark;
        if (first && !letters) { bg = first.slice(0, 3); was = had.slice(0, 3); }
      }
    }
    const inSvg = el instanceof SVGElement;
    const want = bg ? ink4(ink, bg, was) : ink;
    // the colour it will have if we leave it: its own, or the one its repainted parent hands down
    const handed = upInfo && upInfo.wrote && text(ink) === text(upInfo.ink) ? upInfo.wrote : null;
    // (said outright whenever it changes: an equal colour may also be the element's own)
    if (text(want) !== text(ink) || (handed && handed !== text(want))) set.color = text(want);
    if (inSvg) {
      const f = parse(cs.fill), svg = el.ownerSVGElement || el;
      if (f && bg && hsl(f)[1] < 0.2 && contrast(f, bg) < 3 && f[3] > 0 && svg.getElementsByTagName("*").length <= 14) set.fill = text(readable(f, bg));
    } else {
      for (const side of ["Top", "Right", "Bottom", "Left"]) {
        if (cs["border" + side + "Style"] === "none" || parseFloat(cs["border" + side + "Width"]) === 0) continue;
        const c = parse(cs["border" + side + "Color"]);
        if (c && c[3] > 0) { const d = edge(c); if (d !== c) set["border-" + side.toLowerCase() + "-color"] = text(d); }
      }
    }
    info.set(el, { bg, was, ink, wrote: set.color || handed });
    return set;
  };

  const undo = (el) => {
    const old = info.get(el) && info.get(el).old;
    if (old) for (const k of Object.keys(old)) { if (old[k][0]) el.style.setProperty(k, old[k][0], old[k][1]); else el.style.removeProperty(k); }
    if (el.getAttribute && el.getAttribute("style") === "") el.removeAttribute("style");
    info.delete(el); touched.delete(el);
  };

  // ---- the whole page, a slice at a time ----
  const work = () => {
    running = false;
    if (!on) return;
    const end = performance.now() + 14;
    while (queue.length && performance.now() < end) {
      const part = queue.splice(0, 120).filter((el) => el.isConnected && !SKIP.test(el.localName));
      // read everything first, write afterwards: the browser then lays the page out only once.
      // Parents come before children, so what stands behind a child is already known.
      const sets = part.map((el) => { if (touched.has(el)) undo(el); return null; });
      for (let i = 0; i < part.length; i++) sets[i] = plan(part[i]);
      for (let i = 0; i < part.length; i++) {
        const keys = Object.keys(sets[i]);
        if (!keys.length || !part[i].style) continue;
        const old = {};
        for (const k of keys) { old[k] = [part[i].style.getPropertyValue(k), part[i].style.getPropertyPriority(k)]; part[i].style.setProperty(k, sets[i][k], "important"); }
        info.get(part[i]).old = old;
        touched.add(part[i]);
      }
    }
    if (queue.length) go();
  };
  const go = () => { if (!running) { running = true; (count < BATCH * 4 ? requestAnimationFrame : (f) => setTimeout(f, 30))(work); } };
  const add = (root) => {
    if (!root || root.nodeType !== 1 || count > LIMIT) return;
    const walk = (el) => {
      queue.push(el); count++;
      const shadow = el.openOrClosedShadowRoot || el.shadowRoot;
      if (shadow) { if (watcher) watcher.observe(shadow, WATCH); for (const c of shadow.children) walk(c); }
      if (/^(svg)$/i.test(el.localName) && el.getElementsByTagName("*").length > 14) return;
      for (const c of el.children) walk(c);
    };
    walk(root);
    go();
  };
  const WATCH = { childList: true, subtree: true, attributes: true, attributeFilter: ["class"] };
  const seen = (list) => {
    const again = new Set();
    for (const m of list) {
      if (m.type === "childList") m.addedNodes.forEach((n) => { if (n.nodeType === 1) again.add(n); });
      else if (m.target.getElementsByTagName && m.target.getElementsByTagName("*").length < 400) again.add(m.target);
    }
    again.forEach((el) => { if (el.isConnected) add(el); });
  };

  // is the page light by itself? (asked without our own ground under it)
  const light = () => {
    if (base) base.disabled = true;
    let answer = null;
    for (const el of [document.body, document.documentElement]) {
      if (!el || answer !== null) continue;
      const i = info.get(el);
      const c = i && i.old && i.old["background-color"] ? null : parse(getComputedStyle(el).backgroundColor);
      if (i && i.old && i.old["background-color"]) answer = true;
      else if (c && c[3] >= 0.5) answer = lum(c) > 0.2;
    }
    if (answer === null) answer = !/dark/.test(getComputedStyle(document.documentElement).colorScheme);
    if (base) base.disabled = false;
    return answer;
  };
  const ground0 = () => {
    if (base || !document.documentElement) return;
    base = document.createElement("style");
    base.textContent = `:root{color-scheme:dark!important;background-color:rgb(${NIGHT})!important}::placeholder{color:rgb(150,153,163)!important}`;
    document.documentElement.appendChild(base);
  };
  const clear = () => {
    if (watcher) { watcher.disconnect(); watcher = null; }
    [...touched].forEach(undo);
    queue = []; count = 0; info = new WeakMap(); touched.clear();
    if (base) { base.remove(); base = null; }
  };
  const start = () => {
    if (!on || !document.body) return;
    if (!light()) { clear(); return; }
    ground0();
    if (!watcher) { watcher = new MutationObserver(seen); watcher.observe(document.documentElement, WATCH); }
    count = 0; queue = [];
    add(document.body);
  };

  document.addEventListener("DOMContentLoaded", () => start(), { once: true });
  // styles that came late: have another look at everything
  window.addEventListener("load", () => start(), { once: true });

  return {
    set(want) {
      if (want === on) return;
      on = want;
      if (!on) { clear(); return; }
      // straight away, so the page does not flash white while it loads
      if (document.readyState === "loading") ground0(); else start();
    },
  };
})();
