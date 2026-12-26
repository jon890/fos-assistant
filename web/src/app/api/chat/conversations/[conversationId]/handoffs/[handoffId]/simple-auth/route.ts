import { NextResponse } from "next/server";
import { callContract, forwardControlPlane } from "@/lib/control-plane";
import { isActionId } from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { readLimited } from "@/lib/handoff-login-route";
import { simpleAuthFailure } from "@/lib/handoff-simple-auth-route";
import {
  SIMPLE_AUTH_BODY_LIMIT,
  safeSimpleAuthCardState,
} from "@/lib/handoff-simple-auth";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = {
  params: Promise<{ conversationId: string; handoffId: string }>;
};

function invalid() {
  return simpleAuthFailure("VALIDATION_FAILED", 400);
}

/**
 * 간편인증 카드의 지금 상태다. 값은 없다. 계약은 `docs/features/connectors/chat-service-connection/design.md` 의 「PR8 간편인증 카드」
 * 가 갖는다. 모양이 틀린 답은 502 다.
 */
export async function GET(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, handoffId } = await params;
  if (!isConversationId(conversationId) || !isActionId(handoffId))
    return invalid();
  try {
    const result = await callContract(
      "get",
      "/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/simple-auth",
      { params: { conversationId, handoffId } },
    );
    if (!result.ok) return simpleAuthFailure(result.code, result.status);
    const state = safeSimpleAuthCardState(result.data);
    return state === null
      ? simpleAuthFailure("INTERNAL_ERROR", 502)
      : NextResponse.json(state);
  } catch {
    return simpleAuthFailure("INTERNAL_ERROR", 502);
  }
}

/**
 * 카드에 넣은 본인 정보와 고른 앱을 Control Plane 에 넘긴다. 출처를 보고 본문을 상한까지 바이트로 읽어 해석하지 않고 그대로 넘기고 비운다.
 * 본문 조각은 로그와 오류 응답에 넣지 않는다(스펙 REQ16).
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, handoffId } = await params;
  if (!isConversationId(conversationId) || !isActionId(handoffId))
    return invalid();
  const body = await readLimited(request, SIMPLE_AUTH_BODY_LIMIT).catch(
    () => null,
  );
  if (body === null || body.byteLength === 0) return invalid();
  try {
    const forwarded = await forwardControlPlane(
      `/api/v1/chat/conversations/${conversationId}/handoffs/${handoffId}/simple-auth`,
      {
        method: "POST",
        contentType: "application/json",
        body: new ReadableStream<Uint8Array>({
          start(controller) {
            controller.enqueue(body);
            controller.close();
          },
        }),
      },
    );
    if (!forwarded.ok)
      return simpleAuthFailure(forwarded.code, forwarded.status);
    const response = forwarded.response;
    const data: unknown = await response.json().catch(() => null);
    if (!response.ok) {
      const code =
        typeof data === "object" && data !== null && "code" in data
          ? String((data as { code: unknown }).code)
          : "INTERNAL_ERROR";
      return simpleAuthFailure(code, response.status);
    }
    const state = safeSimpleAuthCardState(data);
    return state === null
      ? simpleAuthFailure("INTERNAL_ERROR", 502)
      : NextResponse.json(state);
  } catch {
    return simpleAuthFailure("INTERNAL_ERROR", 502);
  } finally {
    body.fill(0);
  }
}
