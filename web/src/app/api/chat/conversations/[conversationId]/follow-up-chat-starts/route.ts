import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";

type Context = { params: Promise<{ conversationId: string }> };

/** 대화에서 시작해 답이 내린 제안이다(attention flow 「대화에서 시작한 제안」). 남의 대화는 Control Plane 이 거절한다. */
export async function GET(_: Request, { params }: Context) {
  const { conversationId } = await params;
  if (!isConversationId(conversationId))
    return errorResponse("VALIDATION_FAILED", "", 400);
  const result = await callContract(
    "get",
    "/api/v1/chat/conversations/{conversationId}/follow-up-chat-starts",
    { params: { conversationId } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
