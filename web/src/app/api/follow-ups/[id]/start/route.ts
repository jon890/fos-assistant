import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { errorResponse } from "@/lib/api-response";
import { isPublicId } from "@/lib/conversation-id";

/** 시작 글이 있는 할 일의 「지금 하기」 다. 보낼 글은 서버가 저장한 것이고 요청은 제안으로 보고 눌렀는지만 알린다(card-statement 설계 「할 일에서 시작하기」). */
export async function POST(
  request: Request,
  context: { params: Promise<{ id: string }> },
) {
  const { id } = await context.params;
  if (!isPublicId(id))
    return errorResponse(
      "VALIDATION_FAILED",
      "할 일 식별자가 올바르지 않아요.",
      400,
    );
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract("post", "/api/v1/follow-ups/{id}/start", {
    params: { id },
    body: parsed.body,
  });
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
