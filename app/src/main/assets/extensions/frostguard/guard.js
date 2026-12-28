/*
 * Tells Frost which link or button the user really tapped. A page that opens a
 * new window on some other site right after a tap that wasn't on that link is
 * the classic "pop-under" ad, and Frost can block it without breaking links
 * and sign-in buttons people meant to use. Nothing else is read or sent.
 */
(() => {
  const send = (m) => {
    try {
      const r = browser.runtime.sendNativeMessage("frostGuard", m);
      if (r && r.catch) r.catch(() => {});
    } catch (e) {}
  };

  const onClick = (e) => {
    if (!e.isTrusted) return;
    const path = e.composedPath ? e.composedPath() : [];
    for (const el of path) {
      if (!el || !el.tagName) continue;
      const tag = el.tagName.toLowerCase();
      if ((tag === "a" || tag === "area") && el.href) {
        send({ k: "link", url: el.href });
        return;
      }
      if (
        tag === "button" ||
        (tag === "input" && /^(submit|button|image)$/i.test(el.type || "")) ||
        (el.getAttribute && el.getAttribute("role") === "button")
      ) {
        send({ k: "button" });
        return;
      }
      if (tag === "body" || tag === "html") break;
    }
    send({ k: "other" });
  };

  window.addEventListener("click", onClick, true);
})();

/*
 * Page helpers, top-level page only: the site's icon for tabs and favourites, and – only when the
 * user opens the reader, a summary or read-aloud – the page's readable text.
 */
(() => {
  if (window !== window.top || !/^https?:$/.test(location.protocol)) return;

  const bestIcon = () => {
    let best = null;
    for (const l of document.querySelectorAll('link[rel~="icon" i], link[rel~="apple-touch-icon" i], link[rel~="apple-touch-icon-precomposed" i]')) {
      if (!l.href || /\.svg(\?|$)/i.test(l.href) || /svg/i.test(l.type) || !/^https?:/.test(l.href)) continue;
      const size = parseInt((l.getAttribute("sizes") || "").split("x")[0], 10) || (/apple/i.test(l.rel) ? 180 : 32);
      // 96-192 px is plenty; a 512 px one only costs data
      const score = size > 256 ? 90 : size;
      if (!best || score > best.score) best = { url: l.href, score };
    }
    return best ? best.url : new URL("/favicon.ico", location.href).href;
  };

  const SKIP = "nav,footer,aside,form,script,style,noscript,template,button,svg,iframe,[hidden],[aria-hidden=true],[role=navigation],[role=complementary],[role=dialog]";
  const BLOCKS = "h1,h2,h3,h4,p,li,blockquote,pre,figcaption";

  const textOf = (root) => {
    let n = 0;
    for (const p of root.querySelectorAll("p")) if (!p.closest(SKIP)) n += Math.min(p.textContent.trim().length, 2000);
    return n;
  };

  const pickRoot = () => {
    const known = [...document.querySelectorAll("article, [itemprop=articleBody], [role=main], main")];
    let best = null, score = 0;
    for (const el of known) { const n = textOf(el); if (n > score) { score = n; best = el; } }
    if (best && score > 400) return best;
    // no article markup: the element whose own paragraphs hold the most text
    const sums = new Map();
    for (const p of document.querySelectorAll("p")) {
      if (p.closest(SKIP)) continue;
      const len = p.textContent.trim().length;
      if (len < 40 || !p.parentElement) continue;
      sums.set(p.parentElement, (sums.get(p.parentElement) || 0) + len);
    }
    for (const [el, n] of sums) if (n > score) { score = n; best = el; }
    return best || document.body;
  };

  const read = () => {
    const root = pickRoot();
    const blocks = [];
    let total = 0;
    for (const el of root.querySelectorAll(BLOCKS)) {
      if (total > 200000) break;
      if (el.closest(SKIP)) continue;
      // a paragraph inside a list item or a quote is already part of it
      const outer = el.parentElement && el.parentElement.closest("li,blockquote,pre");
      if (outer && root.contains(outer)) continue;
      const pre = el.tagName === "PRE";
      const text = pre ? el.textContent.trimEnd() : el.textContent.replace(/\s+/g, " ").trim();
      if (!text) continue;
      total += text.length;
      blocks.push({ t: el.tagName.toLowerCase(), x: text });
    }
    const meta = (q) => { const m = document.querySelector(q); return m ? m.content || "" : ""; };
    return {
      title: meta('meta[property="og:title"]') || document.title,
      byline: meta('meta[name="author"]'),
      lang: document.documentElement.lang || "",
      blocks,
      text: total > 200 ? "" : (document.body ? document.body.innerText.slice(0, 150000) : ""),
    };
  };

  let port = null;
  // ---- a dark look for pages that have none ----
  const DARK = `html{filter:invert(.92) hue-rotate(180deg)!important;background:#fff!important}
img,picture,video,canvas,iframe,embed,object,svg image,[style*="background-image"],[style*="url("]{filter:invert(1) hue-rotate(180deg) contrast(1.1)!important}
picture img,[style*="background-image"] img,[style*="url("] img{filter:none!important}
:fullscreen,:fullscreen *{filter:none!important}`;
  let wantDark = false, darkStyle = null;
  // what the reader sees behind the text: the first colour that is not see-through
  const isLight = () => {
    for (const el of [document.body, document.documentElement]) {
      if (!el) continue;
      const m = getComputedStyle(el).backgroundColor.match(/[\d.]+/g);
      if (!m || (m.length > 3 && +m[3] < 0.5)) continue;
      return (0.299 * m[0] + 0.587 * m[1] + 0.114 * m[2]) > 140;
    }
    // nothing painted: the browser's own canvas, white unless the page says it can be dark
    return !/dark/.test(getComputedStyle(document.documentElement).colorScheme);
  };
  const applyDark = () => {
    if (!document.documentElement) return;
    if (darkStyle) { darkStyle.remove(); darkStyle = null; }
    if (!wantDark || !isLight()) return;
    darkStyle = document.createElement("style");
    darkStyle.textContent = DARK;
    document.documentElement.appendChild(darkStyle);
  };

  // ---- cookie notices: press their own "reject" button ----
  const REJECT = [
    "#onetrust-reject-all-handler", ".ot-pc-refuse-all-handler", "#CybotCookiebotDialogBodyButtonDecline",
    "#CybotCookiebotDialogBodyLevelButtonLevelOptinDeclineAll", "#didomi-notice-disagree-button", ".didomi-continue-without-agreeing",
    ".cky-btn-reject", ".cmplz-deny", ".iubenda-cs-reject-btn", ".osano-cm-denyAll", ".osano-cm-deny", "#truste-consent-required",
    ".klaro .cn-decline", "#tarteaucitronAllDenied2", ".cmpboxbtnno", "#cookiescript_reject", ".cc-deny", ".cc_btn_reject_all",
    ".moove-gdpr-infobar-reject-btn", "#wt-cli-reject-btn", ".cookie_action_close_header_reject", "[data-cky-tag=reject-button]",
    "[data-testid=uc-deny-all-button]", "#ccc-notify-reject", "button.js-cookie-consent-reject", ".fc-cta-do-not-consent",
    "[data-borlabs-cookie-unlock] .brlbs-btn-refuse", "#shopify-pc__banner__btn-decline", "button[data-cookiefirst-action=reject]",
    ".t_declineAllCookies", "#axeptio_btn_dismiss", ".qc-cmp2-summary-buttons button[mode=secondary]:first-child:not(:last-child)[aria-label*=reject i]",
  ].join(",");
  let refuse = false, watching = null;
  const pressReject = () => {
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
  const watchCookies = () => {
    if (watching || !refuse) return;
    // Notices come early, often long in the page and only made visible later: look a few times,
    // then leave the page alone.
    let left = 30;
    const look = () => { if (!refuse || pressReject() || --left <= 0) clearInterval(watching); };
    watching = setInterval(look, 400);
    look();
  };

  const connect = () => {
    if (port) return;
    try {
      port = browser.runtime.connectNative("frostPage");
      port.onDisconnect.addListener(() => { port = null; });
      port.onMessage.addListener((m) => {
        if (m && m.cmd === "look") {
          refuse = !!m.refuse;
          if (wantDark !== !!m.dark || (m.dark && !darkStyle)) { wantDark = !!m.dark; applyDark(); }
          if (document.readyState !== "loading") watchCookies();
          return;
        }
        if (m && m.cmd === "read" && port) port.postMessage(Object.assign({ k: "read", id: m.id }, read()));
      });
      if (document.readyState !== "loading") tellIcon();
    } catch (e) { port = null; }
  };
  const tellIcon = () => { if (port) port.postMessage({ k: "icon", page: location.href, url: bestIcon() }); };
  // an open port would keep the page out of the back/forward cache
  window.addEventListener("pagehide", () => { if (port) { port.disconnect(); port = null; } });
  window.addEventListener("pageshow", connect);
  // straight away, so a page is dark before it is painted; what needs the finished page waits for it
  connect();
  document.addEventListener("DOMContentLoaded", () => { tellIcon(); if (wantDark) applyDark(); watchCookies(); }, { once: true });
  // styles that came late may have made the page dark by themselves
  window.addEventListener("load", () => { if (wantDark) applyDark(); }, { once: true });
})();
