import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { isActionId } from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { loginFailure } from "@/lib/handoff-login-route";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = {
  params: Promise<{ conversationId: string; handoffId: string }>;
};

/**
 * 시간이 지나 닫힌 로그인 카드를 다시 연다. 본문은 받지 않는다. 다시 열었거나 이미 열었으면 204 다. 계약은
 * `docs/features/browser/login-card-reopen/design.md` 의 "계약" 이 갖는다.
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, handoffId } = await params;
  if (!isConversationId(conversationId) || !isActionId(handoffId))
    return loginFailure("VALIDATION_FAILED", 400);
  try {
    const result = await callContract(
      "post",
      "/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login/reopen",
      { params: { conversationId, handoffId } },
    );
    return result.ok
      ? new NextResponse(null, { status: 204 })
      : loginFailure(result.code, result.status);
  } catch {
    return loginFailure("INTERNAL_ERROR", 502);
  }
}
