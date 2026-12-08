import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { isActionId } from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import {
  LOGIN_ACTION_BODY_LIMIT,
  LOGIN_ACTION_ID_PATTERN,
  LOGIN_STEPS,
  safeLoginCardState,
  type LoginStepCall,
} from "@/lib/handoff-login";
import { loginFailure, readLimited } from "@/lib/handoff-login-route";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = {
  params: Promise<{ conversationId: string; handoffId: string; step: string }>;
};

/** 상한 안의 본문을 JSON 으로 읽는다. 넘치거나 읽지 못하면 `null` 이다. */
async function readBody(
  request: Request,
): Promise<Record<string, unknown> | null> {
  const body = await readLimited(request, LOGIN_ACTION_BODY_LIMIT).catch(
    () => null,
  );
  if (body === null) return null;
  try {
    const parsed: unknown = JSON.parse(
      await new Response(body.buffer as ArrayBuffer).text(),
    );
    return typeof parsed === "object" && parsed !== null
      ? (parsed as Record<string, unknown>)
      : null;
  } catch {
    return null;
  }
}

/**
 * 본문을 받는 동작이면 정한 모양의 칸만 다시 만들어 돌려준다. 카드 단추(`action`)는 번호 하나, 간편 로그인(`method`)은 고른 선택지의 번호 하나다.
 * 본문이 없는 동작은 `undefined`, 모양이 틀리면 `null` 이다.
 */
async function stepBody(
  request: Request,
  step: string,
): Promise<Record<string, string> | null | undefined> {
  if (step !== "action" && step !== "method") return undefined;
  const parsed = await readBody(request);
  if (parsed === null) return null;
  const key = step === "action" ? "action" : "id";
  const value = parsed[key];
  return typeof value === "string" && LOGIN_ACTION_ID_PATTERN.test(value)
    ? { [key]: value }
    : null;
}

/**
 * 로그인 카드 자리에 원격 화면을 열거나(`screen`), 원격 화면에서 로그인을 마쳤다고 알리거나(`done`), 승인 카드의 단추를 누르거나(`action`),
 * 시간이 지난 승인을 다시 요청하거나(`retry`), 간편 로그인을 고른다(`method`). `action` 과 `method` 만 본문을 받고 정한 모양의 칸만
 * 다시 만들어 넘긴다. 계약은 `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」, 「PR2 저장」, 「PR6 카드 단추와 누르기」,
 * 「PR6 다시 요청」, 「PR7 고른 단추와 새 탭, 팝업」 이 갖는다.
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
  const body = await stepBody(request, step);
  if (body === null) return loginFailure("VALIDATION_FAILED", 400);
  try {
    const template =
      `/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login/${step as LoginStepCall}` as const;
    const result = await callContract("post", template, {
      params: { conversationId, handoffId },
      ...(body === undefined ? {} : { body }),
    });
    if (!result.ok) return loginFailure(result.code, result.status);
    const state = safeLoginCardState(result.data);
    return state === null
      ? loginFailure("INTERNAL_ERROR", 502)
      : NextResponse.json(state);
  } catch {
    return loginFailure("INTERNAL_ERROR", 502);
  }
}
