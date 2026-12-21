// Seeds a fresh Chapterly DB for android E2eTest: node android/e2e/seed.js (CHAPTERLY_DB set; user t@x.io created by the CLI first).
// See android/README.md "E2E against a local server".
const { openDb } = require("../../shared/db.js");
const db = openDb();
db.replaceSupportedSites(["site.io"]);
const mk = (url, title, n, failing = 0) => {
  const nv = db.addNovel(url);
  db.updateNovelMeta(nv.id, { parser: "TestParser", title, author: "Ann Author", language: "en", subjects: null,
    description: `${title}: a test novel.`, cover: null });
  db.markCheckStarted(nv.id); db.markCheckDone(nv.id, null);
  db.addChapters(nv.id, Array.from({ length: n }, (_, i) => ({ index: i, url: `${url}/c${i}`, title: i % 7 === 3 ? "" : `Chapter ${i + 1}: Part ${i}` })));
  for (const c of db.chapters(nv.id)) {
    if (c.idx >= n - failing) { db.failChapter(c.id, "timeout", null); continue; }
    const paras = Array.from({ length: 12 }, (_, p) => `<p>Para ${p} of ${c.idx}. <em>italic</em> text.</p>`).join("");
    db.saveChapter(c.id, `<h1>${c.title || "Chapter " + (c.idx + 1)}</h1>${paras}<span style="display:none">WATERMARK</span>`, 3);
  }
  return nv.id;
};
console.log(mk("https://site.io/long", "Long Road", 30, 2), mk("https://site.io/short", "Short Story", 5));
db.heartbeat();
