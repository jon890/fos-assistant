import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { isActionId } from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { LOGIN_STEPS, safeLoginCardState } from "@/lib/handoff-login";
import { loginFailure, loginPath } from "@/lib/handoff-login-route";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = {
  params: Promise<{ conversationId: string; handoffId: string; step: string }>;
};

/**
 * 로그인 카드 자리에 원격 화면을 열거나(`screen`) 원격 화면에서 로그인을 마쳤다고 알린다(`done`). 본문은 없다. 계약은
 * `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 와 「PR2 저장」 이 갖는다. 모양이 틀린 답은 502 다.
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, handoffId, step } = await params;
  if (
    !isConversationId(conversationId) ||
    !isActionId(handoffId) ||
    !(LOGIN_STEPS as readonly string[]).includes(step)
  )
    return loginFailure("VALIDATION_FAILED", 400);
  try {
    const result = await callControlPlane<unknown>(
      loginPath(conversationId, handoffId, step),
      { method: "POST" },
    );
    if (!result.ok) return loginFailure(result.code, result.status);
    const state = safeLoginCardState(result.data);
    return state === null
      ? loginFailure("INTERNAL_ERROR", 502)
      : NextResponse.json(state);
  } catch {
    return loginFailure("INTERNAL_ERROR", 502);
  }
}
