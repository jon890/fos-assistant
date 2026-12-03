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

/**
 * 대화 흐름에서 사람이 확인할 카드 가운데 맨 위의 것으로 간다. 승인, 넘기기, 진행 중인 맡긴 일, 열린 질문 카드, 다른 대화에서 기다리는 것 줄이 해당한다
 * (chat-flow-only spec REQ5). 없으면 거짓이다.
 */
export function scrollToFlowTodo(): boolean {
  const found = document.querySelector<HTMLElement>(
    '[data-testid="message-scroll"] :is([data-approvals-in-flow], [data-flow-todo])',
  );
  found?.scrollIntoView({ block: "nearest" });
  return found !== null;
}

/**
 * 알림 진입 뒤 대화 흐름의 카드로 간다. 메시지, 맡긴 일 카드, 승인과 넘기기 줄을 다 읽어 카드가 제자리에 그려진 뒤(`settled`) 찾고,
 * 아직 없으면 `version` 이 바뀔 때마다 다시 찾는다. 찾으면 멈춰 사람이 스크롤한 자리를 다시 옮기지 않는다.
 */
export function useFlowTodoSeek(settled: boolean, version: string) {
  const [seeking, setSeeking] = useState(false);
  useEffect(() => {
    if (!seeking || !settled) return;
    let second = 0;
    // 목록이 맨 아래로 붙인 다음 그림에서 찾는다.
    const first = window.requestAnimationFrame(() => {
      second = window.requestAnimationFrame(() => {
        if (scrollToFlowTodo()) setSeeking(false);
      });
    });
    return () => {
      window.cancelAnimationFrame(first);
      window.cancelAnimationFrame(second);
    };
  }, [seeking, settled, version]);
  return useCallback(() => setSeeking(true), []);
}
