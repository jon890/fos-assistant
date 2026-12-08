import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

export async function GET(request: Request) {
  const site = new URL(request.url).searchParams.get("site");
  const result = await callContract(
    "get",
    "/api/v1/admin/task-knowledge/proposals",
    { query: { site: site || undefined } },
  );
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
