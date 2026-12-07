import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callControlPlane } from "@/lib/control-plane";

export async function GET(request: Request) {
  const query = new URLSearchParams();
  const site = new URL(request.url).searchParams.get("site");
  if (site) query.set("site", site);
  const result = await callControlPlane(
    `/api/v1/admin/task-knowledge/proposals?${query}`,
  );
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
