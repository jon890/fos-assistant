/**
 * 맡긴 일 카드의 「다시 맡기기」 가 쓰는 원래 요청 찾기다. `task-card.ts` 가 다시 내보낸다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */

/**
 * 「다시 맡기기」 가 입력창에 채울 원래 요청이다. 카드를 그린 답의 바로 앞 사람 메시지다. 카드 단추가 만든 글은 건너뛴다. 찾지 못하면 null 이다.
 */
export function originalRequest(
  turns: readonly {
    role: string;
    content: string;
    executionId?: number | null;
    parts?: readonly { card?: boolean | null }[] | null;
  }[],
  answerExecutionId: number | null,
): string | null {
  if (answerExecutionId === null) return null;
  const index = turns.findIndex(
    (turn) =>
      turn.role === "ASSISTANT" && turn.executionId === answerExecutionId,
  );
  for (let at = index - 1; at >= 0; at -= 1) {
    const { role, content, parts } = turns[at];
    // 카드 단추가 만든 글은 화면에 보인 적 없는 글이라 그 앞의 사람 메시지를 찾는다
    if (role === "USER" && !(parts?.length && parts.every((part) => part.card)))
      return content;
  }
  return null;
}
