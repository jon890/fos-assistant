import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";

type RouteContext = {
  params: Promise<{ conversationId: string }>;
};

/** 대화에 지금 도는 turn 이 있는지 묻는다. 같은 대화를 연 다른 창이 쓴다. */
export async function GET(_request: Request, context: RouteContext) {
  const { conversationId } = await context.params;
  if (!isConversationId(conversationId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "대화 주소가 올바르지 않아요.",
      400,
    );
  }

  const result = await callContract(
    "get",
    "/api/v1/chat/conversations/{conversationId}/running",
    { params: { conversationId } },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
