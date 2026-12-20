import type { Handoff } from "@/lib/handoff";

export const loginExpiredText =
  "로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.";

/** Control Plane 이 낸 넘기기의 플러그인 번호다. 이름이 사이트를 가리키지 않아 결과 줄에 쓰지 않는다. `ControlPlaneActions.CONNECTOR_ID` 와 같다. */
const CONTROL_PLANE_CONNECTOR = "fos-assistant";

/**
 * 닫힌 로그인 카드 자리에 남는 한 줄이다. 어떻게 끝났는지는 서버가 저장한 닫은 까닭이고, 사이트 이름은 서버의 이름표(`LoginSites`)가 준다.
 * 이름을 모르면 이름 없이 쓴다. 열린 카드면 null 이다. 동작은 `docs/features/browser/in-chat-login/flow.md` 의 "끝난 카드의 결과 한 줄" 이 갖는다.
 */
export function closedLoginText(handoff: Handoff): string | null {
  const name =
    handoff.siteName ||
    (handoff.connectorId === CONTROL_PLANE_CONNECTOR
      ? ""
      : handoff.connectorTitle);
  const login = name ? `${name} 로그인` : "로그인";
  switch (handoff.closedReason) {
    case "DONE":
      return `${login}을 마쳤어요.`;
    case "STOPPED":
      return `${login}을 그만뒀어요.`;
    case "LOGIN_EXPIRED":
      return name ? `${name} ${loginExpiredText}` : loginExpiredText;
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
        seen.has(text)
      )
        return false;
      seen.add(text);
      return true;
    })
    .reverse();
}
