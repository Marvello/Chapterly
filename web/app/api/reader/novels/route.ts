import { currentUserId } from "@/lib/auth";
import { getDb } from "@/lib/db";
import { appOrigin, csrfRefusal, json } from "@/lib/reader/api";
import { addNovel } from "@/lib/reader/manage";
import { readCapped } from "@/lib/validate";

/** Add a novel by URL (the library's "+", app/actions.ts addNovelAction). */
export async function POST(req: Request) {
  if (!(await currentUserId())) return json({ status: 401, body: { error: "unauthorized" } });
  const refused = csrfRefusal(req.headers, appOrigin());
  if (refused) return json(refused);
  const body = await readCapped(req, 4096);
  if (body === null) return json({ status: 413, body: { error: "too large" } });
  return json(addNovel(getDb(), body));
}
