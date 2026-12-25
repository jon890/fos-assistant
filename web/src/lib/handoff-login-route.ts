import { errorResponse } from "./api-response.ts";
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered, SameValues } from "@/lib/contract-fields";
import {
  loginErrorMessage,
  type LoginApproval,
  type LoginApprovalAction,
  type LoginButtonUse,
  type LoginCardState,
  type LoginProvider,
} from "./handoff-login.ts";

/** 로그인 카드의 서버 라우트가 브라우저에 그대로 넘기는 오류 코드다. 그 밖의 코드는 `INTERNAL_ERROR` 다. */
const PASSED_CODES = new Set([
  "BROWSER_LOGIN_BUSY",
  "BROWSER_HUMAN_HELD",
  "CONVERSATION_NOT_FOUND",
  "VALIDATION_FAILED",
  "BROWSER_LOGIN_NOT_DONE",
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

/** 본문을 상한(`limit` 바이트)까지만 읽는다. 넘으면 더 읽지 않고 `null` 이다. 읽은 조각은 합친 뒤 비운다. */
export async function readLimited(
  request: Request,
  limit: number,
): Promise<Uint8Array | null> {
  const reader = request.body?.getReader();
  if (!reader) return new Uint8Array();
  const chunks: Uint8Array[] = [];
  let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > limit) {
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

type S = components["schemas"];

/** 로그인 카드의 화면 타입이 계약의 로그인 카드 칸을 모두 받는지, 좁혀 읽는 단추 무게와 단추 쓰임이 계약 값과 같은지 타입 검사가 본다. publicSiteName 은 지금 웹이 그리지 않아 화면 타입에 없고, 칸 이름만 여기 둔다. valueSaving 도 저장 안내를 바꾸는 웹 PR 이 화면 타입에 넣을 때까지 여기 둔다. */
export const LOGIN_CARD_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["LoginCardState"], LoginCardState>,
  ContractFieldsCovered<NonNullable<S["LoginApproval"]>, LoginApproval>,
  ContractFieldsCovered<S["Action"], LoginApprovalAction>,
  ContractFieldsCovered<NonNullable<S["Provider"]>, LoginProvider>,
  SameValues<S["LoginScreenWeight"], LoginCardState["screen"]>,
  SameValues<S["LoginButtonUse"], LoginButtonUse>,
  SameValues<S["Action"]["use"], LoginApprovalAction["use"]>,
] = [
  { publicSiteName: undefined as never, valueSaving: undefined as never },
  {},
  {},
  { publicSiteName: undefined as never },
  true,
  true,
  true,
];
