import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { badSuggestionId } from "@/lib/task-suggestion-route";

type Context = { params: Promise<{ id: string }> };

/** 숨긴 제안을 되돌린다. 성공하면 본문 없이 204 다 */
export async function POST(_request: Request, { params }: Context) {
  const { id } = await params;
  const bad = badSuggestionId(id);
  if (bad) return bad;
  const result = await callContract(
    "post",
    "/api/v1/task-catalog/suggestions/{id}/restore",
    { params: { id } },
  );
  return result.ok
    ? new NextResponse(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
