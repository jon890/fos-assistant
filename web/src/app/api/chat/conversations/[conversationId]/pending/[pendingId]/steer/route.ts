import { isConversationId } from "@/lib/conversation-id";
import { forwardPending, invalidPendingRequest } from "@/lib/pending-route";

type RouteContext = {
  params: Promise<{ conversationId: string; pendingId: string }>;
};

/** 「답이 끝나면 할게요」 로 둔 대기 글 하나를 도는 답에 넣는다(mid-turn-message 스펙 DECISION3). 본문은 없다. */
export async function POST(_request: Request, context: RouteContext) {
  const { conversationId, pendingId } = await context.params;
  if (!isConversationId(conversationId) || !/^[1-9]\d*$/.test(pendingId)) {
    return invalidPendingRequest();
  }
  return forwardPending(
    `/api/v1/chat/conversations/${conversationId}/pending/${pendingId}/steer`,
    { method: "POST" },
  );
}
