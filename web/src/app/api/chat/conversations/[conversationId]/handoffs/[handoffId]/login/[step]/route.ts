import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { isActionId } from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import {
  LOGIN_ACTION_BODY_LIMIT,
  LOGIN_ACTION_ID_PATTERN,
  LOGIN_STEPS,
  safeLoginCardState,
} from "@/lib/handoff-login";
import {
  loginFailure,
  loginPath,
  readLimited,
} from "@/lib/handoff-login-route";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = {
  params: Promise<{ conversationId: string; handoffId: string; step: string }>;
};

/** 승인 카드 단추 본문에서 정한 모양의 번호만 꺼낸다. 아니면 `null` 이다. */
async function actionId(request: Request): Promise<string | null> {
  const body = await readLimited(request, LOGIN_ACTION_BODY_LIMIT).catch(
    () => null,
  );
  if (body === null) return null;
  try {
    const parsed: unknown = JSON.parse(
      await new Response(body.buffer as ArrayBuffer).text(),
    );
    const action =
      typeof parsed === "object" && parsed !== null && "action" in parsed
        ? (parsed as { action: unknown }).action
        : null;
    return typeof action === "string" && LOGIN_ACTION_ID_PATTERN.test(action)
      ? action
      : null;
  } catch {
    return null;
  }
}

/**
 * 로그인 카드 자리에 원격 화면을 열거나(`screen`), 원격 화면에서 로그인을 마쳤다고 알리거나(`done`), 승인 카드의 단추를 누르거나(`action`),
 * 시간이 지난 승인을 다시 요청한다(`retry`). `action` 만 본문을 받고 정한 모양의 번호 하나만 `{action}` 으로 다시 만들어 넘긴다. 계약은
 * `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」, 「PR2 저장」, 「PR6 카드 단추와 누르기」, 「PR6 다시 요청」 이 갖는다.
 * 모양이 틀린 답은 502 다.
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
  const action = step === "action" ? await actionId(request) : null;
  if (step === "action" && action === null)
    return loginFailure("VALIDATION_FAILED", 400);
  try {
    const result = await callControlPlane<unknown>(
      loginPath(conversationId, handoffId, step),
      action === null
        ? { method: "POST" }
        : { method: "POST", body: { action } },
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
