import { useCallback, useEffect, useState } from "react";

/**
 * 같은 단추가 휴대폰 위 막대와 넓은 화면의 머리 줄에 함께 그려지고 CSS 가 한쪽을 숨긴다. 그 가운데 보이는 것에 초점을 준다.
 */
export function focusVisible(testId: string): void {
  const found = [
    ...document.querySelectorAll<HTMLElement>(`[data-testid="${testId}"]`),
  ].find((node) => node.getClientRects().length > 0);
  found?.focus();
}

/** 알림 진입이 찾아갈 카드다. `elsewhere` 는 다른 대화 줄의 대화 공개 번호, `handoff` 는 넘기기 카드의 넘기기 번호다 */
export type FlowTarget = { elsewhere: string } | { handoff: string };

function flowSelector(target?: FlowTarget): string {
  if (!target)
    return ':is([data-approvals-in-flow], [data-flow-todo], [data-testid="login-card"], [data-testid="connection-card"])';
  if ("handoff" in target) return `[data-handoff-open="${target.handoff}"]`;
  return `[data-testid="elsewhere-conversation"][data-conversation-id="${target.elsewhere}"]`;
}

/**
 * 대화 흐름에서 사람이 확인할 카드 가운데 맨 위의 것으로 간다. 승인, 넘기기(로그인과 연결 포함), 진행 중인 맡긴 일, 열린 질문 카드, 다른 대화에서 기다리는 것 줄이 해당한다
 * (chat-flow-only spec REQ5). `target` 을 주면 그 줄이나 넘기기 카드로 간다. 없으면 거짓이다.
 */
export function scrollToFlowTodo(
  conversationId: string | null,
  target?: FlowTarget,
): boolean {
  const scroll = document.querySelector<HTMLElement>(
    conversationId === null
      ? '[data-testid="message-scroll"]'
      : `[data-testid="message-scroll"][data-conversation-id="${conversationId}"]`,
  );
  const found = scroll?.querySelector<HTMLElement>(flowSelector(target));
  if (!scroll || !found) return false;
  // 메시지 목록이 맨 아래 따라가기를 멈춰, 뒤에 그려지는 카드가 이 자리를 맨 아래로 밀어내지 않게 한다.
  scroll.dispatchEvent(new Event(FLOW_SEEK_EVENT));
  found.scrollIntoView({ block: "nearest" });
  return true;
}

/** 대화 흐름의 카드로 갔다는 메시지 목록 사건이다. `usePageAnchors` 가 맨 아래 따라가기를 멈춘다 */
export const FLOW_SEEK_EVENT = "chat-flow-seek";

/**
 * 알림 진입 뒤 대화 흐름의 카드로 간다. 메시지, 맡긴 일 카드, 승인과 넘기기 줄을 다 읽어 카드가 제자리에 그려진 뒤(`settled`) 찾고,
 * 아직 없으면 `version` 이 바뀔 때마다 다시 찾는다. 찾으면 멈춰 사람이 스크롤한 자리를 다시 옮기지 않는다.
 */
export function useFlowTodoSeek(
  conversationId: string | null,
  settled: boolean,
  version: string,
) {
  const [seeking, setSeeking] = useState<FlowTarget | null>();
  useEffect(() => {
    if (seeking === undefined || !settled) return;
    let second = 0;
    // 목록이 맨 아래로 붙인 다음 그림에서 찾는다.
    const first = window.requestAnimationFrame(() => {
      second = window.requestAnimationFrame(() => {
        if (scrollToFlowTodo(conversationId, seeking ?? undefined))
          setSeeking(undefined);
      });
    });
    return () => {
      window.cancelAnimationFrame(first);
      window.cancelAnimationFrame(second);
    };
  }, [seeking, settled, version, conversationId]);
  return useCallback((target?: FlowTarget) => setSeeking(target ?? null), []);
}
