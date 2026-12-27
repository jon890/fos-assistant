import { accountCardResponse } from "@/lib/account-card-route";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";
import { rejectCrossOrigin } from "@/lib/same-origin";

/** 대화에 뜬 저장한 계좌 카드를 읽는다. 번호는 뒤 네 자리만 온다. */
export async function GET(
  request: Request,
  { params }: { params: Promise<{ conversationId: string }> },
) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId } = await params;
  if (!isConversationId(conversationId))
    return errorResponse(
      "CONVERSATION_NOT_FOUND",
      "대화를 찾지 못했어요. 화면을 다시 열어 주세요.",
      404,
    );
  return accountCardResponse(
    await callContract(
      "get",
      "/api/v1/chat/conversations/{conversationId}/account-cards",
      { params: { conversationId } },
    ),
  );
}
