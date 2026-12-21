import { currentUserId } from "@/lib/auth";
import { getDb } from "@/lib/db";
import { appOrigin, csrfRefusal, json } from "@/lib/reader/api";
import { checkAll } from "@/lib/reader/manage";

/** The library's "Check all" (app/actions.ts checkAllAction). */
export async function POST(req: Request) {
  if (!(await currentUserId())) return json({ status: 401, body: { error: "unauthorized" } });
  const refused = csrfRefusal(req.headers, appOrigin());
  return json(refused ?? checkAll(getDb()));
}
