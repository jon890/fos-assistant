import { errorResponse } from "./api-response.ts";
import { loginErrorMessage } from "./handoff-login.ts";

/** 로그인 카드의 서버 라우트가 브라우저에 그대로 넘기는 오류 코드다. 그 밖의 코드는 `INTERNAL_ERROR` 다. */
const PASSED_CODES = new Set([
  "BROWSER_LOGIN_BUSY",
  "BROWSER_HUMAN_HELD",
  "CONVERSATION_NOT_FOUND",
  "VALIDATION_FAILED",
  "UNAUTHENTICATED",
]);

/** 로그인 카드 라우트의 오류 응답이다. 넘기지 않는 코드는 502 의 `INTERNAL_ERROR` 다. */
export function loginFailure(code: string, status: number) {
  const passed = PASSED_CODES.has(code) ? code : "INTERNAL_ERROR";
  return errorResponse(
    passed,
    loginErrorMessage(passed),
    passed === "INTERNAL_ERROR" ? 502 : status,
  );
}

/** Control Plane 의 로그인 카드 경로다. `step` 이 있으면 그 아래 경로다. */
export function loginPath(
  conversationId: string,
  handoffId: string,
  step?: string,
) {
  const base = `/api/v1/chat/conversations/${conversationId}/handoffs/${handoffId}/login`;
  return step ? `${base}/${step}` : base;
}
