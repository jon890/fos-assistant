"use client";

import { useState } from "react";
import { readAccountCards, type AccountCard } from "@/lib/account-card";
import { cardList } from "@/lib/card-list";
import { AccountCardView } from "./account-card";
import { CardDock, CardSlot, DockedCard } from "./card-dock";
import { useDeadlineClock } from "./use-ask-expired";
import { useCardRead } from "./use-card-read";

const REREAD_ON = ["visible"] as const;
/** 처리하는 카드의 결과를 다시 읽는 간격(ms)이다. */
const WORKING_REREAD_MS = 5_000;

const working = (cards: AccountCard[] | null) =>
  cards?.some(({ state }) => state === "WORKING") ?? false;

/**
 * 대화의 저장한 계좌 카드다(docs/features/memory/account-numbers/design.md 의 「대화 카드의 화면」). 답 아래에는 모든 상태를, 띄운 답이 화면에 없으면 이
 * 화면에서 답을 기다리던 카드만 대화 맨 아래에 그린다.
 *
 * <p>적던 번호는 입력칸에만 있어 카드가 새로 만들어지면 사라진다. 그래서 카드는 대화 화면의 한 곳(`docked`)에서 그리고 자리만 옮긴다.
 */
export function useAccountCards(
  conversationId: string | null,
  refreshKey: number,
  shown: ReadonlySet<number>,
) {
  /** 이 화면에서 답을 기다리는 것을 본 카드다. 답하거나 기한이 지나도 결과를 알리려고 맨 아래에 남긴다 */
  const [waited, setWaited] = useState<ReadonlySet<string>>(new Set());
  const [answers, setAnswers] = useState({ count: 0, ok: false });
  const [dock] = useState(() => new CardDock());
  const { data, reload, update } = useCardRead({
    conversationId,
    refreshKey,
    read: readAccountCards,
    rereadOn: REREAD_ON,
    onRead: (cards) => {
      setWaited((before) => {
        const added = cards.filter(
          ({ cardId, state }) => state === "OPEN" && !before.has(cardId),
        );
        return added.length === 0
          ? before
          : new Set([...before, ...added.map(({ cardId }) => cardId)]);
      });
    },
    // 실패한 답까지 알려 주는 자리는 여기뿐이라 답을 받은 것도 여기서 센다
    nextReadIn: (received, before) => {
      setAnswers(({ count }) => ({ count: count + 1, ok: received !== null }));
      return working(received ?? before) ? WORKING_REREAD_MS : null;
    },
  });
  const cards = useExpired(data ?? []);
  const newest = cards.findLast(({ state }) => state === "OPEN");

  function answered(next: AccountCard | null) {
    if (next)
      update((current) =>
        current.map((card) => (card.cardId === next.cardId ? next : card)),
      );
    // 누르기 전에 떠난 읽기의 옛 상태가 이 결과를 덮지 않게 한다. 결과를 받지 못했으면 서버의 상태를 확인한다
    reload();
  }

  return {
    /** 알림 진입이 카드를 찾을지 정하는 데 쓴다 */
    entry: {
      answers: answers.count,
      open: answers.ok && newest !== undefined,
      reload,
    },
    list: cardList(cards, shown, {
      answerOf: (card) => card.answerExecutionId,
      looseWhen: (card) =>
        card.state === "OPEN" ||
        card.state === "WORKING" ||
        waited.has(card.cardId),
      needs: waitsForPerson,
      versionOf: (card) => `${card.cardId}:${card.state}`,
      render: (card) => (
        <CardSlot key={card.cardId} dock={dock} id={card.cardId} />
      ),
    }),
    /** 카드 자체다. 대화 화면이 늘 같은 곳에 둔다 */
    docked:
      conversationId === null
        ? []
        : cards.map((card) => (
            <DockedCard key={card.cardId} dock={dock} id={card.cardId}>
              <AccountCardView
                conversationId={conversationId}
                card={card}
                todo={waitsForPerson(card)}
                newest={card === newest}
                onAnswered={answered}
              />
            </DockedCard>
          )),
  };
}

/** 사람이 답해야 하는 카드다. 번호 보기는 보지 않아도 되어 「확인할 일」 로 세지 않는다. */
function waitsForPerson({ kind, state }: AccountCard) {
  return state === "OPEN" && kind !== "SHOW";
}

/** 화면을 열어 둔 채 기한이 지난 카드를 닫는다. */
function useExpired(cards: AccountCard[]): AccountCard[] {
  const deadline = ({ state, expiresAt }: AccountCard) =>
    state === "OPEN" && expiresAt !== null ? Date.parse(expiresAt) : Infinity;
  const now = useDeadlineClock(cards.map(deadline));
  return cards.map((card) =>
    deadline(card) <= now ? { ...card, state: "EXPIRED" } : card,
  );
}
