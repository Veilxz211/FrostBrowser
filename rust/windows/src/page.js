// What Frost needs to know from a page, and the little it does to it. Runs before the page's own scripts.
(() => {
  const w = window.chrome && window.chrome.webview;
  if (!w || window !== window.top || !/^(https?|file):$/.test(location.protocol)) return;
  const post = w.postMessage.bind(w);
  const send = (m) => { try { post(m); } catch (e) {} };

  // ---- how far it was scrolled ----
  const last = new WeakMap();
  let due = false, sum = 0, y = 0;
  addEventListener("scroll", (e) => {
    const t = e.target === document || !e.target ? document.scrollingElement : e.target;
    if (!t || t.scrollTop === undefined || (t !== document.scrollingElement && t.clientHeight < innerHeight * 0.5)) return;
    const was = last.has(t) ? last.get(t) : t.scrollTop;
    last.set(t, t.scrollTop);
    sum += t.scrollTop - was; y = t.scrollTop;
    if (!due) { due = true; requestAnimationFrame(() => { due = false; if (sum) send({ k: "scroll", by: sum, y }); sum = 0; soon(); }); }
  }, { capture: true, passive: true });
  addEventListener("wheel", () => { const t = document.scrollingElement; if (t && !last.has(t)) last.set(t, t.scrollTop); }, { capture: true, passive: true, once: true });

  // ---- the colour along its top ----
  const parse = (s) => { const m = /^rgba?\(([\d.]+)[, ]+([\d.]+)[, ]+([\d.]+)(?:[,/ ]+([\d.]+))?/.exec(s || ""); return m && (m[4] === undefined || +m[4] > 0.9) ? [m[1], m[2], m[3]].map((v) => Math.round(+v)) : null; };
  let told = "", timer = 0;
  const top = () => {
    timer = 0;
    if (!document.body) return;
    let c = clear ? base : null;
    for (const x of c ? [] : [innerWidth / 2, 12]) {
      for (let el = document.elementFromPoint(x, 1); el && !c; el = el.parentElement) {
        // a card in the middle says nothing about the page
        if (el.getBoundingClientRect().width < innerWidth * 0.9) continue;
        const s = getComputedStyle(el);
        if (s.backgroundImage.includes("gradient")) c = parse((/rgba?\([^)]*\)/.exec(s.backgroundImage) || [])[0]);
        c = c || parse(s.backgroundColor);
      }
      if (c) break;
    }
    c = c || [255, 255, 255];
    if (told !== c.join()) { told = c.join(); send({ k: "top", c }); }
  };
  const soon = () => { if (!timer) timer = setTimeout(top, 120); };

  // ---- see-through pages: Frost puts the page's own colour underneath, as thin as it was asked to ----
  let clear = FROST_CLEAR, base = null, ground = "", scanning = 0, marked = [];
  let sheet = null, bare = null, still = null;
  if (window.CSSStyleSheet && "adoptedStyleSheets" in document) {
    const made = (t) => { const x = new CSSStyleSheet(); x.replaceSync(t); return x; };
    try {
      bare = made("@media screen{html,body{background-color:transparent!important}}");
      sheet = made("@media screen{[data-frost=clear]{background-color:transparent!important}[data-frost=veil]{background-color:color-mix(in srgb,var(--frost-c) var(--frost-k),transparent)!important}}");
      still = made("*{transition:none!important}");
    } catch (e) { sheet = null; }
  }
  const wear = (root, x, on) => { const has = root.adoptedStyleSheets.includes(x); if (on && !has) root.adoptedStyleSheets = [...root.adoptedStyleSheets, x]; else if (!on && has) root.adoptedStyleSheets = [...root.adoptedStyleSheets].filter((y) => y !== x); };
  // any way of writing a colour, told by painting a dot with it
  const seen = new Map();
  let pen = null;
  const solid = (t) => {
    if (!t || t === "transparent" || t === "rgba(0, 0, 0, 0)") return null;
    if (/^rgb/.test(t)) return parse(t);
    if (!seen.has(t)) {
      let c = null;
      try {
        pen = pen || Object.assign(document.createElement("canvas"), { width: 1, height: 1 }).getContext("2d", { willReadFrequently: true });
        pen.clearRect(0, 0, 1, 1); pen.fillStyle = "#0000"; pen.fillStyle = t; pen.fillRect(0, 0, 1, 1);
        const d = pen.getImageData(0, 0, 1, 1).data;
        if (d[3] > 230) c = [d[0], d[1], d[2]];
      } catch (e) {}
      seen.set(t, c);
    }
    return seen.get(t);
  };
  const near = (a, b) => Math.abs(a[0] - b[0]) + Math.abs(a[1] - b[1]) + Math.abs(a[2] - b[2]) < 14;
  const undo = () => { for (const el of marked) { el.removeAttribute("data-frost"); el.style.removeProperty("--frost-c"); el.style.removeProperty("--frost-k"); } marked = []; };
  // what the page is written on
  const measure = () => {
    const h = document.documentElement, b = document.body;
    if (!b || !sheet) return;
    wear(document, still, true); wear(document, bare, false);
    let c = solid(getComputedStyle(h).backgroundColor) || solid(getComputedStyle(b).backgroundColor);
    if (!c) {
      const d = document.createElement("div");
      d.style.cssText = "display:none!important;background-color:Canvas!important";
      h.appendChild(d); c = solid(getComputedStyle(d).backgroundColor); d.remove();
    }
    if (clear) wear(document, bare, true);
    void getComputedStyle(h).backgroundColor; void getComputedStyle(b).backgroundColor;
    wear(document, still, false);
    c = c || [255, 255, 255];
    if (base && !near(base, c)) { undo(); }
    base = c;
    if (ground !== c.join()) { ground = c.join(); send({ k: "ground", c }); soon(); }
  };
  const SKIP = /^(IMG|VIDEO|CANVAS|IFRAME|SVG|INPUT|TEXTAREA|SELECT|BUTTON|SCRIPT|STYLE|LINK|TEMPLATE|NOSCRIPT|OBJECT|EMBED|PICTURE|AUDIO)$/i;
  // the big things a page is laid out with hide what is underneath just as its own colour did
  const scan = () => {
    scanning = 0;
    if (!clear || !base || !document.body) return;
    const W = innerWidth, H = innerHeight;
    let queue = [...document.body.children].map((el) => [el, false]), left = 1500;
    while (queue.length && left > 0) {
      const next = [];
      for (const [el, over] of queue) {
        if (left-- <= 0) break;
        if (SKIP.test(el.tagName)) continue;
        const r = el.getBoundingClientRect();
        const big = r.width >= W * 0.3 && r.height >= 40;
        if (!big && (r.width > 0 && r.height > 0)) continue;
        const s = getComputedStyle(el);
        if (s.display === "none") continue;
        // what floats over the rest has to stay readable; a frame around the whole page doesn't float
        const float = over || ((s.position === "fixed" || s.position === "sticky" || (s.position === "absolute" && +s.zIndex > 0)) && !(r.width >= W * 0.95 && r.height >= H * 0.95 && !(+s.zIndex > 0)));
        if (big && !el.hasAttribute("data-frost") && s.webkitBackgroundClip !== "text") {
          const c = solid(s.backgroundColor);
          if (c) {
            const same = near(c, base), much = r.width * Math.min(r.height, H) >= W * H * 0.22;
            const how = float ? (r.width >= W * 0.6 && r.height < H * 0.4 ? "88%" : "") : same ? "clear" : much ? "64%" : "";
            if (how) {
              if (how !== "clear") { el.style.setProperty("--frost-c", s.backgroundColor); el.style.setProperty("--frost-k", how); }
              el.setAttribute("data-frost", how === "clear" ? "clear" : "veil");
              marked.push(el);
            }
          }
        }
        if (el.shadowRoot) { wear(el.shadowRoot, sheet, true); for (const k of el.shadowRoot.children) next.push([k, float]); }
        for (const k of el.children) next.push([k, float]);
      }
      queue = next;
    }
    if (marked.length > 4000) marked = marked.filter((el) => el.isConnected);
  };
  const look = () => { if (clear && sheet && !scanning) scanning = setTimeout(scan, 180); };
  const show = (on) => {
    if (!sheet) return;
    clear = on;
    wear(document, sheet, on); wear(document, bare, on);
    if (!on) undo();
    ground = ""; measure(); scan(); top();
  };
  w.addEventListener("message", (e) => { const d = e.data; if (d && d.frost === "clear" && document.body && (d.on !== clear || d.again)) show(!!d.on); });

  // ---- cookie notices: press their own "reject" button ----
  const REJECT = [
    "#onetrust-reject-all-handler", ".ot-pc-refuse-all-handler", "#CybotCookiebotDialogBodyButtonDecline",
    "#CybotCookiebotDialogBodyLevelButtonLevelOptinDeclineAll", "#didomi-notice-disagree-button", ".didomi-continue-without-agreeing",
    ".cky-btn-reject", ".cmplz-deny", ".iubenda-cs-reject-btn", ".osano-cm-denyAll", ".osano-cm-deny", "#truste-consent-required",
    ".klaro .cn-decline", "#tarteaucitronAllDenied2", ".cmpboxbtnno", "#cookiescript_reject", ".cc-deny", ".cc_btn_reject_all",
    ".moove-gdpr-infobar-reject-btn", "#wt-cli-reject-btn", ".cookie_action_close_header_reject", "[data-cky-tag=reject-button]",
    "[data-testid=uc-deny-all-button]", "#ccc-notify-reject", "button.js-cookie-consent-reject", ".fc-cta-do-not-consent",
    "[data-borlabs-cookie-unlock] .brlbs-btn-refuse", "#shopify-pc__banner__btn-decline", "button[data-cookiefirst-action=reject]",
    ".t_declineAllCookies", "#axeptio_btn_dismiss",
  ].join(",");
  const refuse = () => {
    const roots = [document];
    const uc = document.querySelector("#usercentrics-root,#usercentrics-cmp-ui");
    if (uc && uc.shadowRoot) roots.push(uc.shadowRoot);
    for (const r of roots) for (const b of r.querySelectorAll(REJECT)) {
      const box = b.getBoundingClientRect();
      if (box.width < 1 || box.height < 1 || b.disabled) continue;
      b.click();
      return true;
    }
    return false;
  };

  // ---- the narrow strip Google puts along the left of its results: it only repeats what Frost has ----
  let rail = FROST_RAIL && /^www\.google\.[a-z.]+$/.test(location.hostname) && location.pathname === "/search", railing = 0;
  const put = (el, k, v) => el.style.setProperty(k, v, "important");
  const unrail = () => {
    railing = 0;
    if (!rail || !document.body) return;
    const H = innerHeight;
    let found = null, wide = 0;
    for (const y of [0.35, 0.6, 0.8]) {
      for (let el = document.elementFromPoint(6, H * y); el && el !== document.body && el !== document.documentElement; el = el.parentElement) {
        const r = el.getBoundingClientRect();
        if (r.width > 100) break;
        if (r.left <= 12 && r.width >= 40 && r.height >= H * 0.7 && el.querySelector("svg,img") && el.querySelector("a,button,[role=button]")) { found = el; wide = r.right; }
      }
      if (found) break;
    }
    if (!found) return;
    const home = found.parentElement;
    put(found, "display", "none");
    // the rest moves over to where the strip was
    if (home && /grid/.test(getComputedStyle(home).display)) for (const k of home.children) if (k !== found && getComputedStyle(k).position !== "fixed") put(k, "grid-column", "1 / -1");
    const near = (v) => Math.abs(parseFloat(v) - wide) <= 10;
    let queue = [document.documentElement], left = 600;
    while (queue.length && left > 0) {
      const next = [];
      for (const el of queue) {
        if (left-- <= 0) break;
        const r = el.getBoundingClientRect();
        if (r.left > wide + 10 || r.width < innerWidth * 0.5) continue;
        const s = getComputedStyle(el);
        for (const k of ["margin-left", "padding-left"]) if (near(s.getPropertyValue(k))) put(el, k, "0");
        if (/fixed|absolute|sticky/.test(s.position) && near(s.left)) put(el, "left", "0");
        if (near(s.borderLeftWidth)) put(el, "border-left-width", "0");
        next.push(...el.children);
      }
      queue = next;
    }
  };
  if (rail) {
    const look = () => { if (!railing) railing = requestAnimationFrame(unrail); };
    new MutationObserver(look).observe(document, { childList: true, subtree: true });
    addEventListener("load", () => { for (const t of [0, 300, 1200]) setTimeout(unrail, t); });
    addEventListener("resize", look);
  }

  // ---- class names and ids, for the rules that hide by them ----
  const known = new Set();
  let names = 0;
  const gather = () => {
    names = 0;
    const c = [], i = [];
    for (const el of document.querySelectorAll("[class],[id]")) {
      if (el.id && !known.has("#" + el.id)) { known.add("#" + el.id); i.push(el.id); }
      for (const n of el.classList) if (!known.has(n)) { known.add(n); c.push(n); }
      if (c.length + i.length > 4000) break;
    }
    if (c.length || i.length) send({ k: "names", c, i });
  };
  const more = () => { if (!names) names = setTimeout(gather, known.size ? 700 : 60); };

  const begin = () => {
    if (clear) show(true); else measure();
    top();
    for (const t of [400, 1500, 4000]) setTimeout(() => { measure(); look(); top(); }, t);
    // a page can turn dark or light at any moment
    const turned = new MutationObserver(() => setTimeout(() => { measure(); look(); }, 60));
    for (const el of [document.documentElement, document.body]) if (el) turned.observe(el, { attributes: true, attributeFilter: ["class", "style", "data-theme", "data-color-mode", "theme", "dark"] });
    matchMedia("(prefers-color-scheme: dark)").addEventListener("change", () => setTimeout(() => { undo(); measure(); look(); }, 120));
    more();
    new MutationObserver(() => { more(); look(); }).observe(document.documentElement, { childList: true, subtree: true });
    if (FROST_REFUSE) { let left = 30; const t = setInterval(() => { if (refuse() || --left <= 0) clearInterval(t); }, 400); }
  };
  if (document.readyState === "loading") addEventListener("DOMContentLoaded", begin, { once: true }); else begin();
})();
