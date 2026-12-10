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
