import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { badSuggestionId } from "@/lib/task-suggestion-route";

type Context = { params: Promise<{ id: string }> };

/** 제안을 숨긴다. 본문의 `requestKey` 만 넘기고 성공하면 본문 없이 204 다 */
export async function POST(request: Request, { params }: Context) {
  const { id } = await params;
  const bad = badSuggestionId(id);
  if (bad) return bad;
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract(
    "post",
    "/api/v1/task-catalog/suggestions/{id}/hide",
    { params: { id }, body: { requestKey: parsed.body.requestKey } },
  );
  return result.ok
    ? new NextResponse(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
