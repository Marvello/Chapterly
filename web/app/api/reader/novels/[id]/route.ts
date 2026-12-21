import { currentUserId } from "@/lib/auth";
import { getDb } from "@/lib/db";
import { appOrigin, csrfRefusal, json } from "@/lib/reader/api";
import { deleteNovel, novelAction, problems } from "@/lib/reader/manage";
import { readCapped } from "@/lib/validate";

type Ctx = { params: Promise<{ id: string }> };
const unauthorized = () => json({ status: 401, body: { error: "unauthorized" } });

/** Failing chapters for the manage screen. */
export async function GET(_req: Request, { params }: Ctx) {
  if (!(await currentUserId())) return unauthorized();
  return json(problems(getDb(), (await params).id, Number(process.env.CHAPTERLY_MAX_ATTEMPTS || 5)));
}

/** `{ action, value? }`: the manage page's buttons (lib/reader/manage.ts novelAction). */
export async function POST(req: Request, { params }: Ctx) {
  const uid = await currentUserId();
  if (!uid) return unauthorized();
  const refused = csrfRefusal(req.headers, appOrigin());
  if (refused) return json(refused);
  const body = await readCapped(req, 1024);
  if (body === null) return json({ status: 413, body: { error: "too large" } });
  return json(novelAction(getDb(), uid, (await params).id, body));
}

export async function DELETE(req: Request, { params }: Ctx) {
  if (!(await currentUserId())) return unauthorized();
  const refused = csrfRefusal(req.headers, appOrigin());
  if (refused) return json(refused);
  return json(deleteNovel(getDb(), (await params).id));
}
