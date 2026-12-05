/**
 * 맡긴 일 카드를 대화 어디에 그릴지 고른다(docs/features/agent/multi-task-card/design.md 의 「카드 응답」, spec.md 의 DECISION31).
 * 맡긴 답이 있는 카드는 그 답 아래, `/` 스킬로 맡긴 일처럼 맡긴 답이 없는 카드는 그 질문 메시지 아래에 붙는다.
 * 그 답이나 질문이 화면에 없으면 진행 중인 카드만 대화 끝에 둔다.
 */

/** 자리를 고르는 데 쓰는 카드 칸이다. */
export type SlotCard = {
  answerExecutionId: number | null;
  anchorMessageId: number | null;
};

/** 그 질문 메시지 아래에 붙일 카드다. 맡긴 답이 있는 카드는 답 아래에 붙으므로 빼낸다. */
export function questionTaskCards<T extends SlotCard>(
  cards: readonly T[],
  messageId: number | string,
): T[] {
  return cards.filter(
    (card) =>
      card.answerExecutionId === null && card.anchorMessageId === messageId,
  );
}

/**
 * 대화 끝에 둘 카드다. 붙을 답이나 질문이 화면에 없는 진행 중과 확인 필요 카드다.
 * 답도 질문도 없는 카드는 붙을 곳이 없어 늘 대화 끝에 둔다.
 */
export function looseTaskCards<T extends SlotCard>(
  cards: readonly T[],
  shownAnswers: ReadonlySet<number>,
  shownQuestions: ReadonlySet<number>,
  active: (card: T) => boolean,
): T[] {
  return cards.filter((card) => {
    if (card.answerExecutionId !== null)
      return active(card) && !shownAnswers.has(card.answerExecutionId);
    if (card.anchorMessageId === null) return true;
    return active(card) && !shownQuestions.has(card.anchorMessageId);
  });
}

/** 화면에 보이는 답의 실행 번호와 사람 메시지 번호다. 답을 받는 중이면 그 실행 번호도 보이는 답으로 친다. */
export function shownAnchors(
  visible: readonly {
    turn: { role: string; id?: unknown; executionId?: unknown };
  }[],
  liveExecutionId: number | null,
): { shownAnswers: Set<number>; shownQuestions: Set<number> } {
  const shownAnswers = new Set<number>();
  const shownQuestions = new Set<number>();
  for (const { turn } of visible) {
    if (turn.role === "ASSISTANT" && typeof turn.executionId === "number")
      shownAnswers.add(turn.executionId);
    if (turn.role === "USER" && typeof turn.id === "number")
      shownQuestions.add(turn.id);
  }
  if (liveExecutionId !== null) shownAnswers.add(liveExecutionId);
  return { shownAnswers, shownQuestions };
}

/** 대화 흐름(답이나 질문 아래)에 그릴 카드다. 붙을 자리가 화면에 있거나 진행 중인 카드다. */
export function flowTaskCards<T extends SlotCard>(
  cards: readonly T[],
  shownAnswers: ReadonlySet<number>,
  shownQuestions: ReadonlySet<number>,
  active: (card: T) => boolean,
): T[] {
  return cards.filter((card) => {
    if (card.answerExecutionId !== null)
      return shownAnswers.has(card.answerExecutionId) || active(card);
    if (
      card.anchorMessageId !== null &&
      shownQuestions.has(card.anchorMessageId)
    )
      return true;
    return active(card);
  });
}

/** 대화 흐름(답이나 질문 아래)에 그릴 카드와 대화 끝에 둘 카드다. */
export function taskCardPlaces<T extends SlotCard>(
  cards: readonly T[],
  shownAnswers: ReadonlySet<number>,
  shownQuestions: ReadonlySet<number>,
  active: (card: T) => boolean,
): { flow: T[]; loose: T[] } {
  return {
    flow: flowTaskCards(cards, shownAnswers, shownQuestions, active),
    loose: looseTaskCards(cards, shownAnswers, shownQuestions, active),
  };
}
