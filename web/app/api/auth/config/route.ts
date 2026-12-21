import { readAuthConfig } from "@/lib/authConfig";

export const dynamic = "force-dynamic";

export function GET() {
  const config = readAuthConfig();
  return Response.json({ passwordLogin: config.passwordLogin, oidcName: config.oidc?.name ?? null });
}