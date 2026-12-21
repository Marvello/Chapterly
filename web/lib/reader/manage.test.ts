import { describe, expect, it, vi } from "vitest";
import { addNovel, checkAll, deleteNovel, novelAction, problems, type ManageDb } from "./manage";

function fakeDb(over: Partial<Record<keyof ManageDb, unknown>> = {}) {
  return {
    getNovel: vi.fn((id: number) => (id === 3 ? { id: 3 } : undefined)),
    isSupportedHost: vi.fn(() => true),
    findNovelByUrl: vi.fn(() => undefined),
    addNovel: vi.fn(() => ({ id: 9 })),
    requestCheck: vi.fn(), requestCheckAll: vi.fn(), resetChapterRetries: vi.fn(), setStatus: vi.fn(),
    setCheckInterval: vi.fn(), setSeriesStatus: vi.fn(), setEpubEnabled: vi.fn(), deleteNovel: vi.fn(),
    hideFromShelf: vi.fn(),
    failingChapters: vi.fn(() => [{ id: 5, idx: 4, title: null, url: "https://s/5", error: "timeout", attempts: 2,
      retry_at: "2026-12-21T00:00:00Z", fetched: 0, fetched_at: null }]),
    ...over,
  } as unknown as ManageDb & Record<string, ReturnType<typeof vi.fn>>;
}
const body = (o: unknown) => JSON.stringify(o);

describe("addNovel", () => {
  it("adds a supported URL (201) and reports an existing one (200)", () => {
    const db = fakeDb();
    expect(addNovel(db, body({ url: "https://site.io/n/1" }))).toEqual({ status: 201, body: { id: 9 } });
    const dup = fakeDb({ findNovelByUrl: vi.fn(() => ({ id: 3 })) });
    expect(addNovel(dup, body({ url: "https://site.io/n/1" }))).toEqual({ status: 200, body: { id: 3, existing: true } });
    expect(dup.addNovel).not.toHaveBeenCalled();
  });
  it("400 on a bad body, a bad URL or an unsupported site", () => {
    expect(addNovel(fakeDb(), "nope").status).toBe(400);
    expect(addNovel(fakeDb(), body({ url: "ftp://x" })).status).toBe(400);
    const db = fakeDb({ isSupportedHost: vi.fn(() => false) });
    expect(addNovel(db, body({ url: "https://evil.io/" }))).toEqual({ status: 400, body: { error: "evil.io isn't a supported site (no WebToEpub parser)." } });
    expect(db.addNovel).not.toHaveBeenCalled();
  });
});

describe("novelAction", () => {
  it("404 for an unknown novel, 400 for unknown actions or bad values", () => {
    expect(novelAction(fakeDb(), 1, "4", body({ action: "check" })).status).toBe(404);
    expect(novelAction(fakeDb(), 1, "3", body({ action: "drop table" })).status).toBe(400);
    expect(novelAction(fakeDb(), 1, "3", body({ action: "interval", value: 5 })).status).toBe(400);
    expect(novelAction(fakeDb(), 1, "3", body({ action: "series", value: "gone" })).status).toBe(400);
    expect(novelAction(fakeDb(), 1, "3", body({ action: "epub", value: "on" })).status).toBe(400);
    expect(novelAction(fakeDb(), 1, "3", "[]").status).toBe(400);
  });
  it("runs each action against the db", () => {
    const db = fakeDb();
    const run = (o: unknown) => expect(novelAction(db, 7, "3", body(o))).toEqual({ status: 200, body: { ok: true } });
    run({ action: "check" }); expect(db.requestCheck).toHaveBeenCalledWith(3);
    run({ action: "retry" }); expect(db.resetChapterRetries).toHaveBeenCalledWith(3);
    run({ action: "pause" }); expect(db.setStatus).toHaveBeenCalledWith(3, "paused");
    run({ action: "resume" }); expect(db.setStatus).toHaveBeenCalledWith(3, "active");
    run({ action: "interval", value: 720 }); expect(db.setCheckInterval).toHaveBeenCalledWith(3, 720);
    run({ action: "series", value: "dropped" }); expect(db.setSeriesStatus).toHaveBeenCalledWith(3, "dropped");
    run({ action: "epub", value: false }); expect(db.setEpubEnabled).toHaveBeenCalledWith(3, false);
    run({ action: "hide" }); expect(db.hideFromShelf).toHaveBeenCalledWith(7, 3);   // this user's shelf only
  });
});

it("deleteNovel, checkAll, problems", () => {
  const db = fakeDb();
  expect(deleteNovel(db, "4").status).toBe(404);
  expect(deleteNovel(db, "3").status).toBe(200);
  expect(db.deleteNovel).toHaveBeenCalledWith(3);
  expect(checkAll(db).status).toBe(200);
  expect(db.requestCheckAll).toHaveBeenCalled();
  expect(problems(db, "3", 5)).toEqual({ status: 200, body: { maxAttempts: 5, failing: [
    { id: 5, idx: 4, title: null, url: "https://s/5", error: "timeout", attempts: 2, retry_at: "2026-12-21T00:00:00Z" }] } });
});
