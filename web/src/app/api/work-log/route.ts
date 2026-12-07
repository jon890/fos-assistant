import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

export async function GET(request: Request) {
  const asked = new URL(request.url).searchParams;
  const query: Record<string, string> = {};
  for (const name of ["agentId", "kind", "cursor", "limit"]) {
    const value = asked.get(name);
    if (value !== null) query[name] = value;
  }

  const result = await callContract("get", "/api/v1/work-log", { query });
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return NextResponse.json(result.data, {
    headers: { "Cache-Control": "no-store" },
  });
}
