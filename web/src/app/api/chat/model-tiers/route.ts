import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";

/** 현재 에이전트에 적용되는 단계와 기본값을 읽는다. 대화를 주면 그 대화의 범주도 함께 읽는다. */
export async function GET(request: Request) {
  const params = new URL(request.url).searchParams;
  const agentCode = params.get("agentCode");
  if (!agentCode) {
    return errorResponse("VALIDATION_FAILED", "에이전트를 골라 주세요.", 400);
  }
  const conversationId = params.get("conversationId");
  if (conversationId !== null && !isConversationId(conversationId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "대화 주소가 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract("get", "/api/v1/chat/model-tiers", {
    query: { agentCode, conversationId: conversationId ?? undefined },
  });
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
