"use client";

import { useMemo, useRef } from "react";
import { askDeadline, askQuoteOf } from "@/lib/ask-state";
import type { VersionSlot } from "@/lib/message-versions";
import { askReplies, type ReplyQuote } from "./ask-replies";
import type { Turn } from "./message-types";
import {
  rowPendingIds,
  visibleQueued,
  type QueuedItem,
} from "./queued-bubbles";
import type { VisibleTurn } from "./visible-turns";
import { useStableHandler } from "./row-memo";

/**
 * 메시지 목록이 줄마다 넘길 선택 카드 값이다(open-ask-cards 설계 「화면」).
 *
 * <p>답함을 찾을 글과 인용 상자는 줄과 대기 글이 그대로면 같은 값을 넘겨 줄을 다시 그리지 않는다. 마지막 카드는 맨 끝 정규 줄인 답의
 * 카드이고, 그 뒤에 대기 말풍선이나 도는 turn 이 있으면 지난 카드다(스펙 「범위」). 이전 버전을 보는 중이면 모든 카드가 읽기만 된다
 * (설계 DECISION5).
 */
export function useListAskCards({
  visible,
  turns,
  queued,
  sending,
  latestView,
  onAnswer,
}: {
  visible: VisibleTurn[];
  turns: Turn[];
  queued: QueuedItem[] | undefined;
  sending: boolean;
  latestView: boolean;
  onAnswer?(
    text: string,
    replyTo: number | null,
    askMessageId: number | null,
  ): void;
}) {
  const answerCard = useStableHandler(onAnswer);
  /** 누른 카드 인용 상자다. 옮길 때 원래 답 안의 몇 번째 카드로 갈지 정한다(스펙 REQ8) */
  const jumpAsk = useRef<ReplyQuote | null>(null);
  /**
   * 원래 답을 그린 뒤 부른다. 누를 때 원래 답이 아직 없어 순번을 몰랐으면 받은 원래 답과 보낸 답 글로 다시 찾는다.
   */
  const takeJumpAsk = useStableHandler(
    (messageId: number, loaded: readonly Turn[]) => {
      const card = jumpAsk.current;
      jumpAsk.current = null;
      if (!card || card.view.messageId !== messageId) return null;
      if (card.askIndex !== null) return card.askIndex;
      const original = loaded.find((turn) => turn.id === messageId);
      return original
        ? (askQuoteOf(original.content, card.text)?.askIndex ?? null)
        : null;
    },
  );
  const setJumpAsk = useStableHandler((card: ReplyQuote | null) => {
    jumpAsk.current = card;
  });
  const replies = useMemo(
    () =>
      askReplies(visible, visibleQueued(queued ?? [], rowPendingIds(turns))),
    [visible, queued, turns],
  );
  const queuedCount = visibleQueued(queued ?? [], rowPendingIds(turns)).length;
  const lastCardOpen = !sending && queuedCount === 0;

  /** 그 줄의 `MessageBubble` 에 넘길 카드 값이다 */
  function rowProps(
    turn: Turn,
    isLastRegular: boolean,
    answerVersion: VersionSlot | undefined,
  ) {
    const last = isLastRegular && lastCardOpen;
    const answerable =
      turn.role === "ASSISTANT" &&
      latestView &&
      (answerVersion === undefined ||
        answerVersion.index === answerVersion.count - 1) &&
      (last || typeof turn.id === "number");
    return {
      onAnswer: answerable ? answerCard : undefined,
      answerReplyTo: !last && typeof turn.id === "number" ? turn.id : null,
      askReplies: replies.texts.get(turn.id),
      askOpenUntil:
        turn.role === "ASSISTANT" ? askDeadline(turn.createdAt) : undefined,
      replyQuote: replies.rowQuotes.get(turn.id),
      bubbleQuotes: replies.bubbleQuotes.get(turn.id),
    };
  }

  return {
    rowProps,
    queuedQuotes: replies.queuedQuotes,
    takeJumpAsk,
    setJumpAsk: setJumpAsk!,
  };
}
