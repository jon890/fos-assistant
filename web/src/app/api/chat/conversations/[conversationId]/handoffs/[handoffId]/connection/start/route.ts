import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { connectionResponse } from "@/lib/connection-route";
import { isActionId } from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";

type Context = {
  params: Promise<{ conversationId: string; handoffId: string }>;
};

/**
 * 칸이 없는 플러그인의 연결 카드에서 「연결하기」 를 누른다. 확인이 통과하면 `CONNECTED`, 확인 도구가 로그인 화면에서 멈춰 카드가 로그인 카드로
 * 바뀌면 `LOGIN` 이다. 계약은 `docs/features/connectors/chat-service-connection/design.md` 가 갖는다. 모양이 틀린 답은 502 다.
 */
export async function POST(_: Request, { params }: Context) {
  const { conversationId, handoffId } = await params;
  if (!isConversationId(conversationId) || !isActionId(handoffId))
    return errorResponse("VALIDATION_FAILED", "요청이 올바르지 않아요.", 400);
  try {
    const result = await callContract(
      "post",
      "/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/connection/start",
      { params: { conversationId, handoffId } },
    );
    if (!result.ok) return connectionResponse(result);
    const state =
      result.data !== null && typeof result.data === "object"
        ? (result.data as { result?: unknown }).result
        : null;
    return state === "CONNECTED" || state === "LOGIN"
      ? NextResponse.json({ result: state })
      : errorResponse("INTERNAL_ERROR", "연결을 시작하지 못했어요.", 502);
  } catch {
    return errorResponse("INTERNAL_ERROR", "연결을 시작하지 못했어요.", 502);
  }
}
