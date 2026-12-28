import { useCallback, useEffect, useState } from "react";
import { showCard } from "./card-hold";

/**
 * 알림 진입이 찾아갈 카드다. `elsewhere` 는 다른 대화 줄의 대화 공개 번호, `handoff` 는 넘기기 카드(로그인과 연결 카드 포함)의 넘기기 번호,
 * `account` 는 답을 기다리는 계좌 카드의 카드 번호, `approval` 은 승인 카드의 판정 줄 번호, `question` 은 맡은 에이전트 질문 카드의 물은 실행 번호, `askIndex` 는 그 답(`message`) 안 선택 카드의 순번이다. 승인과 선택 카드 대상은 아침 브리핑의
 * [이어 하기] 가 쓴다(resume-yesterday 설계 「화면(PR2)」)
 */
export type FlowTarget =
  | { elsewhere: string }
  | { handoff: string }
  | { account: string }
  | { approval: string }
  | { question: string }
  | { message: number; askIndex: number };

function flowSelector(target?: FlowTarget): string {
  if (!target)
    return ':is([data-approvals-in-flow], [data-flow-todo], [data-testid="login-card"], [data-testid="connection-card"])';
  if ("handoff" in target)
    return `:is([data-handoff-open="${target.handoff}"], [data-handoff-card="${target.handoff}"])`;
  if ("account" in target) return `[data-account-open="${target.account}"]`;
  if ("approval" in target) return `[data-approval-open="${target.approval}"]`;
  if ("question" in target)
    return `[data-testid="delegated-ask"][data-ask-id="${target.question}"]`;
  if ("askIndex" in target)
    return `[data-message-id="${target.message}"] [data-testid="ask-card"][data-ask-index="${target.askIndex}"]`;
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
  showCard(found);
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
