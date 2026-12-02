import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callControlPlane, forwardControlPlane } from "@/lib/control-plane";
import { isActionId } from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import {
  LOGIN_BODY_LIMIT,
  loginErrorMessage,
  safeLoginCardState,
} from "@/lib/handoff-login";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = {
  params: Promise<{ conversationId: string; handoffId: string }>;
};

/** 브라우저에 그대로 넘기는 오류 코드다. */
const PASSED_CODES = new Set([
  "BROWSER_LOGIN_BUSY",
  "BROWSER_HUMAN_HELD",
  "CONVERSATION_NOT_FOUND",
  "VALIDATION_FAILED",
  "UNAUTHENTICATED",
]);

function failed(code: string, status: number) {
  const passed = PASSED_CODES.has(code) ? code : "INTERNAL_ERROR";
  return errorResponse(
    passed,
    loginErrorMessage(passed),
    passed === "INTERNAL_ERROR" ? 502 : status,
  );
}

function invalid() {
  return failed("VALIDATION_FAILED", 400);
}

function path(conversationId: string, handoffId: string) {
  return `/api/v1/chat/conversations/${conversationId}/handoffs/${handoffId}/login`;
}

/**
 * 로그인 카드의 지금 상태다. 계약은 `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 가 갖는다. 모양이 틀린 답은 502 다.
 */
export async function GET(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, handoffId } = await params;
  if (!isConversationId(conversationId) || !isActionId(handoffId))
    return invalid();
  try {
    const result = await callControlPlane<unknown>(
      path(conversationId, handoffId),
    );
    if (!result.ok) return failed(result.code, result.status);
    const state = safeLoginCardState(result.data);
    return state === null
      ? failed("INTERNAL_ERROR", 502)
      : NextResponse.json(state);
  } catch {
    return failed("INTERNAL_ERROR", 502);
  }
}

/** 본문을 상한까지만 읽는다. 넘으면 더 읽지 않고 `null` 이다. */
async function readLimited(request: Request): Promise<Uint8Array | null> {
  const reader = request.body?.getReader();
  if (!reader) return new Uint8Array();
  const chunks: Uint8Array[] = [];
  let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > LOGIN_BODY_LIMIT) {
      chunks.forEach((chunk) => chunk.fill(0));
      value.fill(0);
      await reader.cancel();
      return null;
    }
    chunks.push(value);
  }
  const body = new Uint8Array(size);
  let offset = 0;
  for (const chunk of chunks) {
    body.set(chunk, offset);
    offset += chunk.byteLength;
    chunk.fill(0);
  }
  return body;
}

/**
 * 카드에 넣은 아이디·비밀번호·인증번호를 Control Plane 에 넘긴다. 출처를 보고 본문을 상한까지 바이트로 읽어 해석하지 않고 그대로 넘긴다.
 * 본문 조각은 로그와 오류 응답에 넣지 않는다(스펙 REQ7).
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, handoffId } = await params;
  if (!isConversationId(conversationId) || !isActionId(handoffId))
    return invalid();
  const body = await readLimited(request).catch(() => null);
  if (body === null || body.byteLength === 0) return invalid();
  try {
    const forwarded = await forwardControlPlane(
      path(conversationId, handoffId),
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
    if (!forwarded.ok) return failed(forwarded.code, forwarded.status);
    const response = forwarded.response;
    const data: unknown = await response.json().catch(() => null);
    if (!response.ok) {
      const code =
        typeof data === "object" && data !== null && "code" in data
          ? String((data as { code: unknown }).code)
          : "INTERNAL_ERROR";
      return failed(code, response.status);
    }
    const state = safeLoginCardState(data);
    return state === null
      ? failed("INTERNAL_ERROR", 502)
      : NextResponse.json(state);
  } catch {
    return failed("INTERNAL_ERROR", 502);
  } finally {
    body.fill(0);
  }
}
