// JSON versions of the library/manage server actions (app/actions.ts) for clients that can't call server
// actions (the Android app). Same validation and db.js calls; kept free of Next/auth like api.ts.
import type { Db } from "@/lib/db";
import { checkSupportedSite, parseId, parseInterval, parseNovelUrl, parseSeriesStatus } from "@/lib/validate";
import type { ApiResult } from "./api";

export type ManageDb = Pick<Db, "getNovel" | "isSupportedHost" | "findNovelByUrl" | "addNovel" | "requestCheck" |
  "requestCheckAll" | "resetChapterRetries" | "setStatus" | "setCheckInterval" | "setSeriesStatus" | "setEpubEnabled" |
  "deleteNovel" | "hideFromShelf" | "failingChapters">;

const err = (status: number, error: string): ApiResult => ({ status, body: { error } });
const OK: ApiResult = { status: 200, body: { ok: true } };

function parseBody(text: string): Record<string, unknown> | null {
  try {
    const b = JSON.parse(text);
    return b && typeof b === "object" && !Array.isArray(b) ? b : null;
  } catch { return null; }
}

/** `{ url }` → 201 `{ id }`, or 200 `{ id, existing: true }` when the novel is already in the library. */
export function addNovel(db: ManageDb, text: string): ApiResult {
  const parsed = parseNovelUrl(parseBody(text)?.url);
  if (!parsed.ok) return err(400, parsed.error);
  const unsupported = checkSupportedSite(parsed.url, host => db.isSupportedHost(host));
  if (unsupported) return err(400, unsupported);
  const existing = db.findNovelByUrl(parsed.url);
  if (existing) return { status: 200, body: { id: existing.id, existing: true } };
  return { status: 201, body: { id: db.addNovel(parsed.url).id } };
}

export function checkAll(db: ManageDb): ApiResult {
  db.requestCheckAll();
  return OK;
}

/** `{ action, value? }` on one novel: check, retry, pause, resume, interval (minutes), series (status), epub (bool), hide. */
export function novelAction(db: ManageDb, userId: number, rawId: string, text: string): ApiResult {
  const id = parseId(rawId);
  if (!id || !db.getNovel(id)) return err(404, "not found");
  const b = parseBody(text);
  if (!b) return err(400, "bad body");
  switch (b.action) {
    case "check": db.requestCheck(id); return OK;
    case "retry": db.resetChapterRetries(id); db.requestCheck(id); return OK;
    case "pause": db.setStatus(id, "paused"); return OK;
    case "resume": db.setStatus(id, "active"); return OK;
    case "hide": db.hideFromShelf(userId, id); return OK;
    case "interval": {
      const minutes = parseInterval(b.value);
      if (!minutes) return err(400, "bad interval");
      db.setCheckInterval(id, minutes);
      return OK;
    }
    case "series": {
      const status = parseSeriesStatus(b.value);
      if (!status) return err(400, "bad series status");
      db.setSeriesStatus(id, status);
      return OK;
    }
    case "epub":
      if (typeof b.value !== "boolean") return err(400, "bad epub value");
      db.setEpubEnabled(id, b.value);
      return OK;
    default: return err(400, "unknown action");
  }
}

export function deleteNovel(db: ManageDb, rawId: string): ApiResult {
  const id = parseId(rawId);
  if (!id || !db.getNovel(id)) return err(404, "not found");
  db.deleteNovel(id);
  return OK;
}

/** The manage page's "Problems" list: failing chapters and the attempt cap. */
export function problems(db: ManageDb, rawId: string, maxAttempts: number): ApiResult {
  const id = parseId(rawId);
  if (!id || !db.getNovel(id)) return err(404, "not found");
  const failing = db.failingChapters(id).map(c => ({ id: c.id, idx: c.idx, title: c.title, url: c.url, error: c.error,
    attempts: c.attempts, retry_at: c.retry_at }));
  return { status: 200, body: { failing, maxAttempts } };
}
