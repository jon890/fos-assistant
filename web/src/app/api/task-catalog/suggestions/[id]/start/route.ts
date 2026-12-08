import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { badSuggestionId } from "@/lib/task-suggestion-route";

type Context = { params: Promise<{ id: string }> };

/** 제안을 시작했다고 적고 보낼 목표 글과 단계를 받는다(task-catalog design 「숨기기와 시작 기록(PR3)」) */
export async function POST(_request: Request, { params }: Context) {
  const { id } = await params;
  const bad = badSuggestionId(id);
  if (bad) return bad;
  const result = await callContract(
    "post",
    "/api/v1/task-catalog/suggestions/{id}/start",
    { params: { id } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
