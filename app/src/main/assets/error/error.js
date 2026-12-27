/* Frost's error page. Texts come in the address, already translated; they are only ever set as text. */
const q = new URLSearchParams(document.documentURI.split("?").slice(1).join("?"));
const $ = (id) => document.getElementById(id);
document.title = q.get("title") || "Frost";
for (const id of ["title", "text", "host", "retry"]) $(id).textContent = q.get(id) || "";
$("retry").onclick = () => location.reload();

const how = q.get("proceed");
if (how) {
  const b = $("proceed");
  b.textContent = q.get("proceedLabel") || "";
  b.hidden = false;
  b.onclick = async () => {
    try {
      // both are offered by Gecko to error pages only
      if (how === "cert") { await document.addCertException(true); location.reload(); }
      else if (how === "http") document.reloadWithHttpsOnlyException();
    } catch (e) { console.error(e); }
  };
}
if (q.get("kind") === "offline") window.addEventListener("online", () => location.reload());
