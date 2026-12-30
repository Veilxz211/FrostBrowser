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

  // ---- a page with a place of its own stays there: a link to another site opens beside it ----
  let own = false;
  w.addEventListener("message", (e) => { if (e.data && e.data.frost === "own") own = !!e.data.on; });
  send({ k: "own" });
  const bare_host = (h) => h.replace(/^(www|m)\./, "");
  addEventListener("click", (e) => {
    if (!own || e.defaultPrevented || !e.isTrusted || e.button || e.ctrlKey || e.shiftKey || e.altKey || e.metaKey) return;
    const l = e.composedPath().find((x) => x.matches && x.matches("a[href],area[href]"));
    if (!l || typeof l.href !== "string" || l.hasAttribute("download") || !/^(_self|_top|_parent)?$/i.test(l.target)) return;
    let u; try { u = new URL(l.href); } catch (x) { return; }
    // signing in comes back to where it began
    if (!/^https?:$/.test(u.protocol) || bare_host(u.hostname) === bare_host(location.hostname) || /^(accounts?|login|logowanie|auth\d*|signin|sso|id|konto|oauth)\./.test(u.hostname)) return;
    const was = l.getAttribute("target");
    l.target = "_blank";
    setTimeout(() => { if (was === null) l.removeAttribute("target"); else l.setAttribute("target", was); }, 0);
  });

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

  // ---- passwords, e-mails and addresses: Frost offers them under a field, and asks to keep new ones ----
  const setter = (c) => Object.getOwnPropertyDescriptor(c.prototype, "value").set;
  const setText = setter(HTMLInputElement), setArea = setter(HTMLTextAreaElement), setPick = setter(HTMLSelectElement);
  const PERSON = /^(name|given-name|additional-name|family-name|organization|street-address|address-line[12]|address-level[12]|postal-code|country|country-name|tel|tel-national)$/;
  const WORDS = [
    ["given-name", /first.?name|given.?name|\bfname|imi[eę](?!.*nazw)/i], ["family-name", /last.?name|family.?name|surname|\blname|^(?!.*imi[eę]).*nazwisk/i], ["name", /full.?name|your.?name|^name$|imi[eę].*nazwisk|nazwisk.*imi[eę]/i],
    ["organization", /company|organi[sz]ation|\bfirm/i], ["postal-code", /\bzip|post(al)?.?code|kod.?poczt/i], ["address-line2", /address.?(line)?.?2|apartment|nr.?lokalu|mieszkani/i], ["street-address", /street|address.?(line)?.?1|^address$|ulic|^adres$/i],
    ["address-level2", /\bcity|\btown|miast|miejscowo/i], ["address-level1", /\bstate\b|province|wojew/i], ["country", /country|\bkraj/i], ["tel", /phone|mobile|telefon|\btel\b/i],
  ];
  const TEXTY = /^(text|email|tel|url|search|number|)$/;
  const isPass = (el) => el instanceof HTMLInputElement && (el.type === "password" || once.has(el));
  const isText = (el) => el instanceof HTMLInputElement && !isPass(el) && TEXTY.test(el.type);
  // a password that was made visible is still one
  const once = new WeakSet();
  const seen_ = (el) => { const r = el.getBoundingClientRect(); return r.width > 8 && r.height > 6 && getComputedStyle(el).visibility !== "hidden" && +getComputedStyle(el).opacity > 0.05; };
  const token = (el) => (el.getAttribute("autocomplete") || "").toLowerCase().trim().split(/\s+/).filter((t) => t !== "webauthn").pop() || "";
  const named = (el) => `${el.name || ""} ${el.id || ""}`.trim();
  const told_ = (el) => [el.getAttribute("aria-label"), el.placeholder, el.labels && el.labels[0] && el.labels[0].textContent].map((t) => (t || "").trim().slice(0, 80)).filter(Boolean);
  const MAIL = /e-?mail/i, USER = /user.?(name|id)|^user$|log[io]n|\bnick|identifier|account.?name/i;
  // all fields of a form, or of the whole page when there is none, also inside of components
  const fields = (el) => {
    if (el && el.form) return [...el.form.elements].filter((x) => x.matches("input,textarea,select"));
    const out = [];
    let left = 6000;
    const walk = (root) => { for (const x of root.querySelectorAll("*")) { if (left-- <= 0) return; if (/^(INPUT|TEXTAREA|SELECT)$/.test(x.tagName)) out.push(x); if (x.shadowRoot) walk(x.shadowRoot); } };
    walk(document);
    return out;
  };
  const passwords = (all) => all.filter((x) => isPass(x) && seen_(x) && !/one-time-code|cc-/.test(token(x)));
  const detail = (el) => {
    if (isPass(el) || !(el instanceof HTMLSelectElement || el instanceof HTMLTextAreaElement || isText(el))) return "";
    const t = token(el);
    if (t === "email" || el.type === "email") return "email";
    if (PERSON.test(t)) return t;
    if (/^(cc-|one-time|username|new-|current-|bday|url|photo)/.test(t) || el.type === "search") return "";
    for (const s of [named(el), ...told_(el)]) { if (MAIL.test(s)) return "email"; for (const [k, r] of WORDS) if (r.test(s)) return k; }
    return "";
  };
  const kindOf = (el) => {
    const t = token(el);
    if (isPass(el)) {
      if (/new-password|one-time-code|cc-/.test(t)) return "";
      return t === "current-password" || passwords(fields(el)).length < 2 ? "password" : "";
    }
    const text = isText(el);
    if (!text && !(el instanceof HTMLTextAreaElement) || el.readOnly || el.disabled || /one-time-code|^cc-/.test(t)) return "";
    if (text && t === "username") return "name";
    const all = fields(el), pass = passwords(all);
    // the last one to write in before a password is who signs in
    if (text && pass.length === 1 && token(pass[0]) !== "new-password") { const before = all.slice(0, all.indexOf(pass[0])).filter((x) => isText(x) && seen_(x)); if (before.length < 3 && before[before.length - 1] === el) return "name"; }
    const d = detail(el);
    const kinds = new Set(all.filter(seen_).map(detail).filter((k) => k && k !== "email"));
    if (d && kinds.size > 1) return "person";
    if (d === "email") return "mail";
    return text && el.type !== "search" && (USER.test(named(el)) || told_(el).some((s) => USER.test(s))) ? "name" : "";
  };
  let served = null, filling = false, away = null, moved = false, spoken = "";
  const quiet = () => { if (spoken) { spoken = ""; send({ k: "blur" }); } };
  const serve = (el) => {
    if (filling || !el || !el.isConnected) return;
    const f = kindOf(el), v = el.value || "";
    if (!f || (f === "password" && v)) { quiet(); return; }
    served = el;
    const r = el.getBoundingClientRect(), vv = window.visualViewport, s = (vv ? vv.scale : 1), d = devicePixelRatio * s, ox = vv ? vv.offsetLeft : 0, oy = vv ? vv.offsetTop : 0;
    if (r.bottom < 0 || r.top > innerHeight) { quiet(); return; }
    const m = { k: "field", f, v: f === "password" ? "" : v.slice(0, 200), r: [(r.left - ox) * d, (r.top - oy) * d, r.width * d, r.height * d] };
    const t = JSON.stringify(m);
    if (t !== spoken) { spoken = t; send(m); }
  };
  const field = (e) => { const t = (e.composedPath && e.composedPath()[0]) || e.target; return t instanceof HTMLInputElement || t instanceof HTMLTextAreaElement ? t : null; };
  // a field that the page itself puts the cursor in says nothing until somebody shows interest
  addEventListener("focusin", (e) => { const t = field(e); if (t && t.type === "password") once.add(t); if (away && away === t) { away = null; return; } away = null; if (t && navigator.userActivation && navigator.userActivation.isActive) serve(t); }, true);
  addEventListener("click", (e) => { const t = field(e); if (t && e.isTrusted) serve(t); }, true);
  addEventListener("input", (e) => { const t = field(e); if (t && e.isTrusted) serve(t); }, true);
  addEventListener("focusout", (e) => { if (field(e)) quiet(); }, true);
  addEventListener("blur", (e) => { if (e.target === window) { let a = document.activeElement; while (a && a.shadowRoot && a.shadowRoot.activeElement) a = a.shadowRoot.activeElement; away = a; } });
  for (const n of ["scroll", "resize"]) addEventListener(n, () => { if (spoken && !moved) { moved = true; requestAnimationFrame(() => { moved = false; if (spoken) serve(served); }); } }, { capture: true, passive: true });

  const write = (el, v) => {
    if (!el || v == null || v === "" || el.disabled || el.readOnly) return;
    if (el instanceof HTMLSelectElement) {
      const low = v.toLowerCase(), o = [...el.options].find((o) => o.value.toLowerCase() === low || o.text.trim().toLowerCase() === low);
      if (!o) return;
      setPick.call(el, o.value);
    } else {
      if (el.value === v) return;
      if (el.maxLength > 0 && v.length > el.maxLength) return;
      (el instanceof HTMLTextAreaElement ? setArea : setText).call(el, v);
    }
    el.dispatchEvent(new InputEvent("input", { bubbles: true, composed: true, inputType: "insertReplacementText" }));
    el.dispatchEvent(new Event("change", { bubbles: true, composed: true }));
  };
  const fill = (d) => {
    const el = served;
    if (!el || !el.isConnected) return;
    filling = true;
    spoken = "";
    try {
      if (d.mail) write(el, d.mail);
      else if (d.person) {
        const p = Object.assign({}, d.person), lines = (p["street-address"] || "").split("\n");
        p["address-line1"] = lines[0]; p["address-line2"] = lines.slice(1).join(", "); p["tel-national"] = p.tel;
        if (p.country && !p["country-name"]) try { p["country-name"] = new Intl.DisplayNames([document.documentElement.lang || navigator.language], { type: "region" }).of(p.country); } catch (e) {}
        for (const x of fields(el)) {
          const k = detail(x);
          if (!k || !seen_(x) || (x.value && x !== el && !(x instanceof HTMLSelectElement))) continue;
          let v = p[k];
          if (k === "street-address" && !(x instanceof HTMLTextAreaElement)) v = lines.join(", ");
          if (k === "country" && x instanceof HTMLInputElement) v = p["country-name"] || v;
          if (k === "country" && x instanceof HTMLSelectElement) { write(x, v); v = p["country-name"]; if (x.value.toLowerCase() === (p.country || "").toLowerCase()) continue; }
          write(x, v);
        }
      } else {
        const all = fields(el), pass = isPass(el) ? el : passwords(all).find((x) => all.indexOf(x) > all.indexOf(el));
        const name = isPass(el) ? all.slice(0, all.indexOf(el)).filter((x) => isText(x) && seen_(x)).pop() : el;
        write(name, d.name);
        write(pass, d.password);
        if (pass) { once.add(pass); pass.focus(); }
      }
    } finally { setTimeout(() => { filling = false; }, 0); }
  };
  w.addEventListener("message", (e) => { if (e.data && e.data.frost === "fill") fill(e.data); });

  // what was typed goes to Frost when it is sent, and Frost asks once the page has let its owner in
  let watch = 0;
  const grab = (from) => {
    const all = fields(from), pass = all.filter((x) => isPass(x) && x.value && !/one-time-code|cc-/.test(token(x)));
    if (!pass.length) {
      const u = all.filter((x) => isText(x) && x.value && seen_(x) && /^(name|mail)$/.test(kindOf(x)));
      if (u.length === 1 && !passwords(all).length) send({ k: "user", name: u[0].value });
      return false;
    }
    // an old one, a new one, and the new one again
    const p = pass[pass.length - 1], first = pass[0];
    const before = all.slice(0, all.indexOf(first)).filter((x) => isText(x) && x.value);
    const n = before.find((x) => token(x) === "username") || before.filter((x) => seen_(x) && /^(name|mail)$/.test(kindOf(x))).pop() || before.filter((x) => detail(x) === "email" || USER.test(named(x))).pop() || before.filter(seen_).pop();
    send({ k: "login", name: n ? n.value.trim() : "", password: p.value });
    clearInterval(watch);
    let left = 60;
    watch = setInterval(() => { if (--left <= 0) clearInterval(watch); else if (!passwords(fields(null)).length) { clearInterval(watch); send({ k: "in" }); } }, 500);
    return true;
  };
  addEventListener("submit", (e) => { const f = e.composedPath()[0]; if (f && f.elements) grab([...f.elements].find((x) => isPass(x)) || f.elements[0]); }, true);
  addEventListener("keydown", (e) => { const t = field(e); if (!t || !e.isTrusted) return; if (e.key === "Enter") grab(t); if (e.key === "ArrowDown" && !e.altKey && !e.ctrlKey) serve(t); }, true);
  addEventListener("click", (e) => { if (!e.isTrusted) return; const b = e.composedPath().find((x) => x.matches && x.matches("button,input[type=submit],input[type=button],input[type=image],[role=button],a")); if (b) grab(b.form ? [...b.form.elements].find((x) => isPass(x)) || b.form.elements[0] : null); }, true);
  // after a whole new page: the password is still being asked for, or it isn't
  const settle = () => setTimeout(() => send({ k: passwords(fields(null)).length ? "out" : "in" }), 900);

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

  // ---- a picture of the site that is sharp on a large tile: the smallest that is large enough ----
  const portrait = () => {
    const all = [];
    for (const l of document.querySelectorAll("link[rel][href]")) {
      const r = l.rel.toLowerCase(), touch = r.startsWith("apple-touch-icon");
      if (!touch && !/(^| )icon( |$)/.test(r) || /svg/.test(l.type) || /\.svg([?#]|$)/i.test(l.href) || !/^https?:/.test(l.href)) continue;
      const n = Math.max(0, ...(l.getAttribute("sizes") || "").split(/\s+/).map((s) => parseInt(s) || 0)) || (touch ? 180 : 0);
      all.push({ u: l.href, n, touch });
    }
    const big = all.filter((i) => i.n >= 48).sort((a, b) => a.touch - b.touch || (a.n < 96) - (b.n < 96) || a.n - b.n)[0];
    send({ k: "icon", u: big ? big.u : all.length && /\.ico([?#]|$)/i.test(all[0].u) ? all[0].u : location.origin + "/favicon.ico" });
  };
  const begin = () => {
    portrait();
    settle();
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
