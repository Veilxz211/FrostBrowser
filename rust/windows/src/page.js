// What Frost needs to know from a page, and the little it does to it. Runs before the page's own scripts.
(() => {
  const w = window.chrome && window.chrome.webview;
  if (!w || window !== window.top || !/^https?:$/.test(location.protocol)) return;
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
    let c = null;
    for (const x of [innerWidth / 2, 12]) {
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
    top();
    for (const t of [400, 1500, 4000]) setTimeout(top, t);
    more();
    new MutationObserver(more).observe(document.documentElement, { childList: true, subtree: true });
    if (FROST_REFUSE) { let left = 30; const t = setInterval(() => { if (refuse() || --left <= 0) clearInterval(t); }, 400); }
  };
  if (document.readyState === "loading") addEventListener("DOMContentLoaded", begin, { once: true }); else begin();
})();
