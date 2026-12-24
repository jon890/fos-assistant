/**
 * 맡긴 일 카드의 「다시 맡기기」 가 쓰는 원래 요청 찾기다. `task-card.ts` 가 다시 내보낸다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */

import { sentBubbles } from "../components/chat/queued-bubbles.ts";
import type { Turn } from "../components/chat/message-types.ts";

/**
 * 「다시 맡기기」 가 입력창에 채울 원래 요청이다. 카드를 그린 답의 바로 앞 사람 메시지다. 카드 단추가 만든 글은 뺀다. 찾지 못하면 null 이다.
 */
export function originalRequest(
  turns: readonly {
    role: string;
    content: string;
    executionId?: number | null;
    parts?: Turn["parts"];
  }[],
  answerExecutionId: number | null,
): string | null {
  if (answerExecutionId === null) return null;
  const index = turns.findIndex(
    (turn) =>
      turn.role === "ASSISTANT" && turn.executionId === answerExecutionId,
  );
  for (let at = index - 1; at >= 0; at -= 1) {
    if (turns[at].role !== "USER") continue;
    // 카드 단추가 만든 글은 화면에 보인 적 없는 글이라 뺀다. 그 글만 담긴 행이면 그 앞의 사람 메시지를 찾는다
    const written = sentBubbles(turns[at] as Turn)
      .filter((bubble) => !bubble.card)
      .map((bubble) => bubble.text);
    if (written.length > 0) return written.join("\n\n");
  }
  return null;
}
