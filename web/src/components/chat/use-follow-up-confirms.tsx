"use client";

import { useEffect, useState, type ReactNode } from "react";
import {
  ATTENTION_CHANGED_EVENT,
  readFollowUpConfirms,
  type FollowUpConfirm,
} from "@/lib/follow-up-api";
import { FollowUpConfirmCard } from "./follow-up-confirm-card";

type Loaded = { conversationId: string; cards: FollowUpConfirm[] };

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
}) {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [changes, setChanges] = useState(0);

  useEffect(() => {
    const bump = () => setChanges((count) => count + 1);
    window.addEventListener(ATTENTION_CHANGED_EVENT, bump);
    return () => window.removeEventListener(ATTENTION_CHANGED_EVENT, bump);
  }, []);

  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    void readFollowUpConfirms(conversationId).then((result) => {
      if (stale || !result.ok) return;
      setLoaded({ conversationId, cards: result.data ?? [] });
    });
    return () => {
      stale = true;
    };
  }, [conversationId, refreshKey, changes]);

  const cards =
    loaded !== null && loaded.conversationId === conversationId
      ? loaded.cards
      : [];
  const view = (card: FollowUpConfirm) => (
    <FollowUpConfirmCard key={keyOf(card)} card={card} />
  );

  /** 그 답 아래에 그릴 확인 카드다. */
  const forAnswer = (executionId: number | null | undefined): ReactNode[] =>
    typeof executionId === "number" && shownAnswers.has(executionId)
      ? cards.filter((card) => card.answerExecutionId === executionId).map(view)
      : [];

  /** 낸 답이 화면에 없는 물음 카드다. 대화 맨 아래에 만든 순으로 그린다 */
  const loose = cards
    .filter(
      (card) =>
        card.state === "ASK" && !shownAnswers.has(card.answerExecutionId),
    )
    .map(view);

  return {
    forAnswer,
    loose,
    version: cards
      .map(
        (card) =>
          `${keyOf(card)}:${card.state}:${card.title ?? ""}:${card.dueAt ?? ""}`,
      )
      .join(","),
  };
}
