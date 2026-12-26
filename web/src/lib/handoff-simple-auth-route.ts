import { errorResponse } from "./api-response.ts";
import { loginFailure } from "./handoff-login-route.ts";
import { simpleAuthErrorMessage } from "./handoff-simple-auth.ts";

/** 간편인증 카드 라우트의 오류 응답이다. 로그인 카드와 달리 본인 정보를 저장하지 못한 까닭도 알린다. */
export function simpleAuthFailure(code: string, status: number) {
  return code === "MEMORY_ENCRYPTION_UNAVAILABLE"
    ? errorResponse(code, simpleAuthErrorMessage(code), status)
    : loginFailure(code, status);
}
