import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";

type Context = { params: Promise<{ conversationId: string }> };

/** 기본 대화가 그릴 할 일과 제안이다. 기본 대화가 아니면 빈 목록이다(single-chat-ui design 「할 일과 알림의 새 자리(PR1)」). */
export async function GET(_: Request, { params }: Context) {
  const { conversationId } = await params;
  if (!isConversationId(conversationId))
    return errorResponse("VALIDATION_FAILED", "", 400);
  const result = await callContract(
    "get",
    "/api/v1/chat/conversations/{conversationId}/follow-ups",
    { params: { conversationId } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
