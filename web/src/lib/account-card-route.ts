import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import type { ControlPlaneResult } from "@/lib/control-plane-result";
import { isConversationId, isPublicId } from "@/lib/conversation-id";
import { rejectCrossOrigin } from "@/lib/same-origin";

export type AccountCardContext = {
  params: Promise<{ conversationId: string; cardId: string }>;
};

/** 카드의 답을 받는 요청이 이 화면에서 왔는지와 두 번호의 모양을 본다. 모양이 틀리면 없는 카드와 같은 답이다. */
export async function accountCardTarget(
  request: Request,
  { params }: AccountCardContext,
): Promise<Response | { conversationId: string; cardId: string }> {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, cardId } = await params;
  return isConversationId(conversationId) && isPublicId(cardId)
    ? { conversationId, cardId }
    : errorResponse(
        "CONNECTOR_ACTION_NOT_FOUND",
        "카드를 찾지 못했어요. 화면을 다시 열어 주세요.",
        404,
      );
}

/** 거절된 까닭이 여럿이라 서버가 준 글을 그대로 보인다. 그 글에는 받은 값이 없다. 어느 답도 저장하지 말라고 알린다. */
export function accountCardResponse(result: ControlPlaneResult<unknown>) {
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
