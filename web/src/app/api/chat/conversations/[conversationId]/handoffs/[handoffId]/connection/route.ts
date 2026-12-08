import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { isActionId } from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { safeConnectionCard } from "@/lib/handoff-connection";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = {
  params: Promise<{ conversationId: string; handoffId: string }>;
};

/** 브라우저에 그대로 넘기는 오류 코드다. 그 밖의 코드는 502 의 `INTERNAL_ERROR` 다. */
const PASSED_CODES = new Set([
  "CONVERSATION_NOT_FOUND",
  "VALIDATION_FAILED",
  "UNAUTHENTICATED",
]);

function failure(code: string, status: number) {
  const passed = PASSED_CODES.has(code) ? code : "INTERNAL_ERROR";
  return errorResponse(
    passed,
    "연결 카드를 읽지 못했어요.",
    passed === "INTERNAL_ERROR" ? 502 : status,
  );
}

/**
 * 연결 카드가 그릴 플러그인 선언과 연결 상태다. 연결 값은 없다. 계약은 `docs/features/browser/in-chat-login/design.md` 의
 * 「PR5 연결 칸을 대화에서 받기」 가 갖는다. 모양이 틀린 답은 502 다.
 */
export async function GET(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, handoffId } = await params;
  if (!isConversationId(conversationId) || !isActionId(handoffId))
    return failure("VALIDATION_FAILED", 400);
  try {
    const result = await callContract(
      "get",
      "/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/connection",
      { params: { conversationId, handoffId } },
    );
    if (!result.ok) return failure(result.code, result.status);
    const card = safeConnectionCard(result.data);
    return card === null
      ? failure("INTERNAL_ERROR", 502)
      : NextResponse.json(card, { headers: { "Cache-Control": "no-store" } });
  } catch {
    return failure("INTERNAL_ERROR", 502);
  }
}
