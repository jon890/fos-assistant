import type { ReactNode } from "react";

/** 로그인이나 연결 카드 하나와 그 넘기기 번호, 띄운 답의 실행 번호다. */
export type LoginSlot = {
  handoffId: string;
  executionId?: number | null;
  card: ReactNode;
};

/**
 * 로그인과 연결 카드를 그릴 자리로 나눈다. 맡긴 일 카드에 묶인(`attached`) 카드는 그 일 카드 안에만 그리고,
 * 나머지는 띄운 답의 요청 카드 자리나, 그 답이 화면에 없으면 대화 맨 아래에 그린다(chat-service-connection spec DECISION98, DECISION100).
 */
export function loginCardSlots(
  cards: readonly LoginSlot[],
  attached: ReadonlySet<string>,
  shownAnswers: ReadonlySet<number>,
) {
  const where = (keep: (slot: LoginSlot) => boolean, inTask = false) =>
    cards.flatMap((slot) =>
      attached.has(slot.handoffId) === inTask && keep(slot) ? [slot.card] : [],
    );
  return {
    /** 띄운 답이 화면에 없는 카드다. 대화 맨 아래에 그린다 */
    looseLogins: where(
      (slot) => slot.executionId == null || !shownAnswers.has(slot.executionId),
    ),
    /** 그 답의 요청 카드 자리에 그릴 카드다 */
    loginCardsFor: (executionId: number | null | undefined) =>
      where((slot) => executionId != null && slot.executionId === executionId),
    /** 맡긴 일 카드 안에 그릴 카드다 */
    attachedLoginCards: (handoffIds: readonly string[]) =>
      where((slot) => handoffIds.includes(slot.handoffId), true),
  };
}
