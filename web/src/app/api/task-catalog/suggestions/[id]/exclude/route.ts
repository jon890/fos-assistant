import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { badSuggestionId } from "@/lib/task-suggestion-route";

type Context = { params: Promise<{ id: string }> };

/** 제안을 그날 목록에서 빼고 빼 달라고 했다고 적는다. 성공하면 본문 없이 204 다 */
export async function POST(_request: Request, { params }: Context) {
  const { id } = await params;
  const bad = badSuggestionId(id);
  if (bad) return bad;
  const result = await callContract(
    "post",
    "/api/v1/task-catalog/suggestions/{id}/exclude",
    { params: { id } },
  );
  return result.ok
    ? new NextResponse(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
