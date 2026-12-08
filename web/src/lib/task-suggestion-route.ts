import { errorResponse } from "./api-response";

/** 제안 번호는 근거 열쇠의 해시(소문자 16진수 32자)다. 다른 모양은 Control Plane 경로에 넣지 않는다 */
export function badSuggestionId(id: string) {
  return /^[0-9a-f]{32}$/.test(id)
    ? null
    : errorResponse("VALIDATION_FAILED", "제안 번호가 올바르지 않아요.", 400);
}
