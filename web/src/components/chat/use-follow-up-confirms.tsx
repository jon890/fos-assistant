"use client";

import { cardList, type CardList } from "@/lib/card-list";
import {
  readFollowUpConfirms,
  type FollowUpConfirm,
} from "@/lib/follow-up-api";
import { FollowUpConfirmCard } from "./follow-up-confirm-card";
import { useCardRead } from "./use-card-read";

const REREAD_ON = ["attention"] as const;

const keyOf = (card: FollowUpConfirm) =>
  `${card.answerExecutionId}:${card.followUpId}`;

/**
 * 대화의 할 일 끝내기 확인 카드를 읽어 답 아래와 대화 맨 아래에 놓는다. 자리는 `docs/features/proactive/follow-up-confirm-card/design.md` 의
 * 「화면」 이 갖는다.
 *
 * <p>카드는 turn 도중 저장되고 알리는 사건이 없어, 답 아래 할 일 카드(`useRoomFollowUps`)와 같이 `refreshKey`(답이 끝난 것이 올린다)와
 * 할 일을 바꾼 사건(`ATTENTION_CHANGED_EVENT`)에 다시 읽는다. 기본 대화만이 아니라 모든 대화에서 읽는다.
 * 그 답이 보이면 답 아래에 모든 상태를, 보이지 않으면(다시 생성으로 숨은 버전, 아직 받지 않은 앞 기록) `ASK` 만 대화 맨 아래에 그린다.
 * 끝난 카드가 지울 수 없는 기본 대화 끝에 쌓이지 않게 하려는 것이다(설계 DECISION9).
 */
export function useFollowUpConfirms({
  conversationId,
  refreshKey,
  shownAnswers,
}: {
  conversationId: string | null;
  refreshKey: string;
  shownAnswers: ReadonlySet<number>;
}): CardList {
  const { data } = useCardRead({
    conversationId,
    refreshKey,
    read: readFollowUpConfirms,
    rereadOn: REREAD_ON,
  });
  return cardList(data ?? [], shownAnswers, {
    answerOf: (card) => card.answerExecutionId,
    looseWhen: (card) => card.state === "ASK",
    versionOf: (card) =>
      `${keyOf(card)}:${card.state}:${card.title ?? ""}:${card.dueAt ?? ""}`,
    render: (card) => <FollowUpConfirmCard key={keyOf(card)} card={card} />,
  });
}
