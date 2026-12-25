import type { Handoff } from "@/lib/handoff";
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered, SameValues } from "@/lib/contract-fields";

const loginExpiredText = "로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.";

/** 시간이 지나 닫힌 로그인 카드의 다시 열기 상태다. 서버의 `LoginReopen` 과 같다. 웹은 이 값으로만 단추와 글을 정한다. */
export const LOGIN_REOPENS = [
  "AVAILABLE",
  "OPENING",
  "REOPENED",
  "BLOCKED",
] as const;
export type LoginReopen = (typeof LOGIN_REOPENS)[number];

/** 로그인 만료로 끝난 맡긴 일 줄의 로그인 카드다. 서버의 `ExpiredLoginView` 다. */
export type ExpiredLogin = {
  handoffId: string;
  siteName: string | null;
  reopen: LoginReopen | null;
};

/** 다시 열기 상태를 읽는다. 없거나 모르는 값이면 null 이고, 지금 글만 보인다. */
export function safeLoginReopen(value: unknown): LoginReopen | null {
  return LOGIN_REOPENS.includes(value as LoginReopen)
    ? (value as LoginReopen)
    : null;
}

/** 맡긴 일 줄의 만료된 로그인을 계약대로 읽는다. 모양이 틀리면 null 이다. */
export function safeExpiredLogin(value: unknown): ExpiredLogin | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { handoffId, siteName, reopen } = value as Record<string, unknown>;
  if (typeof handoffId !== "string" || !handoffId) return null;
  return {
    handoffId,
    siteName: typeof siteName === "string" && siteName ? siteName : null,
    reopen: safeLoginReopen(reopen),
  };
}

/** 시간이 지나 닫힌 로그인 카드 자리의 글이다. 답 아래의 줄과 맡긴 일 카드의 단계가 함께 쓴다. 사이트 이름을 모르면 이름 없이 쓴다. */
export function expiredLoginText(
  name: string | null | undefined,
  reopen: LoginReopen | null | undefined,
): string {
  const site = name ? `${name} ` : "";
  switch (reopen) {
    case "AVAILABLE":
      return `${site}로그인 시간이 지났어요.`;
    case "OPENING":
      return `${site}로그인을 다시 여는 중이에요.`;
    case "REOPENED":
      return `${site}로그인을 다시 열었어요.`;
    case "BLOCKED":
      return `${site}사이트가 로그인을 막아 다시 열지 않아요.`;
    default:
      return `${site}${loginExpiredText}`;
  }
}

/** Control Plane 이 낸 넘기기의 플러그인 번호다. 이름이 사이트를 가리키지 않아 결과 줄에 쓰지 않는다. `ControlPlaneActions.CONNECTOR_ID` 와 같다. */
const CONTROL_PLANE_CONNECTOR = "fos-assistant";

/** 결과 줄 앞에 붙일 이름이다. 서버가 준 사이트 이름이 없으면 플러그인 이름을 쓰고, 비서가 띄운 로그인이면 null 이다. */
export function closedLoginName(handoff: Handoff): string | null {
  return (
    handoff.siteName ||
    (handoff.connectorId === CONTROL_PLANE_CONNECTOR
      ? null
      : handoff.connectorTitle)
  );
}

/**
 * 닫힌 로그인 카드 자리에 남는 한 줄이다. 어떻게 끝났는지는 서버가 저장한 닫은 까닭이고, 사이트 이름은 서버의 이름표(`LoginSites`)가 준다.
 * 이름을 모르면 이름 없이 쓴다. 열린 카드와 마친 카드(`DONE`)면 null 이다. 마친 것은 비서가 다음 일을 이어 가는 것으로 안다. 동작은 `docs/features/browser/in-chat-login/flow.md` 의 "끝난 카드의 결과 한 줄" 이 갖는다.
 */
export function closedLoginText(handoff: Handoff): string | null {
  const name = closedLoginName(handoff);
  const login = name ? `${name} 로그인` : "로그인";
  switch (handoff.closedReason) {
    case "STOPPED":
      return `${login}을 그만뒀어요.`;
    case "LOGIN_EXPIRED":
      return expiredLoginText(name, handoff.reopen);
    case "INVALID":
      return `이미 끝난 일이라 ${login} 카드를 닫았어요.`;
    case "REPLACED":
      return `새 로그인 요청이 있어 앞선 ${login} 카드를 닫았어요.`;
    case "SITE_CHANGED":
      return `다른 사이트로 바꿔 ${login} 카드를 닫았어요.`;
    default:
      return null;
  }
}

/**
 * 그 답이 띄운 닫힌 로그인 가운데 줄로 남길 것이다. 같은 로그인을 기다리던 하위 작업들이 함께 닫히면 같은 글이 되풀이되므로 글마다 하나만 남긴다.
 * 다시 열 수 있는 카드는 카드마다 이어 갈 일이 달라 글이 같아도 모두 남긴다.
 * 서버는 최신 것부터 주므로 오래된 것부터 보이게 뒤집는다.
 */
export function closedLoginLines(
  handoffs: readonly Handoff[],
  executionId: number,
): Handoff[] {
  const seen = new Set<string>();
  return handoffs
    .filter((handoff) => {
      const text = closedLoginText(handoff);
      if (
        text === null ||
        handoff.originExecutionId !== executionId ||
        (handoff.reopen !== "AVAILABLE" && seen.has(text))
      )
        return false;
      seen.add(text);
      return true;
    })
    .reverse();
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 다시 열기 상태와 만료된 로그인 칸을 모두 받는지 타입 검사가 본다 */
export const EXPIRED_LOGIN_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["ExpiredLoginView"], ExpiredLogin>,
  SameValues<S["LoginReopenView"], LoginReopen>,
] = [{}, true];
