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
  const connect = () => {
    if (port) return;
    try {
      port = browser.runtime.connectNative("frostPage");
      port.onDisconnect.addListener(() => { port = null; });
      port.onMessage.addListener((m) => {
        if (m && m.cmd === "read" && port) port.postMessage(Object.assign({ k: "read", id: m.id }, read()));
      });
      port.postMessage({ k: "icon", page: location.href, url: bestIcon() });
    } catch (e) { port = null; }
  };
  // an open port would keep the page out of the back/forward cache
  window.addEventListener("pagehide", () => { if (port) { port.disconnect(); port = null; } });
  window.addEventListener("pageshow", connect);
  if (document.readyState !== "loading") connect();
  else document.addEventListener("DOMContentLoaded", connect, { once: true });
})();
