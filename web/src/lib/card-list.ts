import type { ReactNode } from "react";

/**
 * 대화에 놓는 카드 목록의 공통 규칙이다. 대화별 읽기의 상태, 늦은 응답 버리기, 답 아래와 대화 맨 아래의 자리, 위 막대의 셈과 변경 표시를 갖는다.
 * React 상태와 다시 읽는 때는 `components/chat/use-card-read.ts` 가 갖고, 카드 종류는 읽는 방법과 자리 조건, 그리기만 준다.
 */

/** 카드 목록 읽기의 답이다. 실패의 까닭은 쓰지 않는다. */
export type ReadResult<T> = { ok: true; data: T } | { ok: false };

/** 마지막으로 성공한 읽기와, 답(실패 포함)을 받은 대화 번호다. */
export type CardReads<T> = {
  loaded: { conversationId: string; data: T } | null;
  answered: string | null;
};

export const NO_READS: CardReads<never> = { loaded: null, answered: null };

/** 응답을 기다린다. 돌려준 함수를 부른 뒤에 온 응답은 버린다. 대화가 바뀌거나 다시 읽을 때 앞 읽기가 새 목록을 덮지 않게 한다. */
export function awaitRead<R>(
  answer: Promise<R>,
  onAnswer: (result: R) => void,
): () => void {
  let stale = false;
  void answer.then((result) => {
    if (!stale) onAnswer(result);
  });
  return () => {
    stale = true;
  };
}

/** 받은 답을 적는다. 읽지 못했으면 떠 있던 카드를 치우지 않게 앞 목록을 그대로 둔다. */
export function afterRead<T>(
  reads: CardReads<T>,
  conversationId: string,
  result: ReadResult<T>,
): CardReads<T> {
  return {
    loaded: result.ok ? { conversationId, data: result.data } : reads.loaded,
    answered: conversationId,
  };
}

/** 지금 대화의 목록만 고친다. 다른 대화에서 읽은 목록은 건드리지 않는다. */
export function updateRead<T>(
  reads: CardReads<T>,
  conversationId: string | null,
  change: (data: T) => T,
): CardReads<T> {
  const { loaded } = reads;
  return loaded === null || loaded.conversationId !== conversationId
    ? reads
    : { ...reads, loaded: { conversationId, data: change(loaded.data) } };
}

/** 지금 대화에서 읽은 것이다. 앞선 대화에서 읽은 카드를 다른 대화에 그리지 않게 `data` 는 null 이 된다. */
export function readFor<T>(reads: CardReads<T>, conversationId: string | null) {
  const mine =
    reads.loaded !== null && reads.loaded.conversationId === conversationId
      ? reads.loaded
      : null;
  return {
    data: mine === null ? null : mine.data,
    /** 한 번이라도 성공해 읽었는지다 */
    ready: mine !== null,
    /** 답을 받았는지다(실패 포함) */
    answered: conversationId !== null && reads.answered === conversationId,
  };
}

/** 카드 종류가 정하는 자리 조건이다. */
export type CardPlacing<T> = {
  /** 카드를 띄운 답의 실행 번호다. 그 답이 화면에 보이면 그 아래에 그린다 */
  answerOf: (card: T) => number | null | undefined;
  /** 띄운 답이 없거나 화면에 없는 카드를 대화 맨 아래에 그릴지다. 주지 않으면 모두 그린다 */
  looseWhen?: (card: T) => boolean;
  /** 맨 아래 카드의 차례다. 주지 않으면 읽은 차례다 */
  looseOrder?: (a: T, b: T) => number;
  /** 위 막대의 「확인할 일」 로 셀지다. 주지 않으면 세지 않는다 */
  needs?: (card: T) => boolean;
  /** 바뀌면 맨 아래 따라가기가 카드의 높이를 다시 보는 값이다. `answer` 는 카드가 놓인 보이는 답이다. null 이면 뺀다 */
  versionOf: (card: T, answer: number | null) => string | null;
  /** 화면에 없는 답을 물어도 카드를 낸다. 이어 간 실행의 카드를 처음 요청 카드 자리에 그리는 종류만 켠다 */
  underHidden?: boolean;
};

/** 카드를 띄운 답 아래와 대화 맨 아래로 나누고, 셈과 변경 표시를 함께 낸다. */
export function placeCards<T>(
  cards: readonly T[],
  shownAnswers: ReadonlySet<number>,
  placing: CardPlacing<T>,
) {
  const placeOf = (card: T): number | null => {
    const answer = placing.answerOf(card);
    return typeof answer === "number" && shownAnswers.has(answer)
      ? answer
      : null;
  };
  const loose = cards.filter(
    (card) => placeOf(card) === null && (placing.looseWhen?.(card) ?? true),
  );
  if (placing.looseOrder) loose.sort(placing.looseOrder);
  return {
    under: (executionId: number | null | undefined): T[] =>
      typeof executionId !== "number"
        ? []
        : cards.filter(
            (card) =>
              (placing.underHidden ? placing.answerOf(card) : placeOf(card)) ===
              executionId,
          ),
    loose,
    count: placing.needs ? cards.filter(placing.needs).length : 0,
    version: cards
      .flatMap((card) => placing.versionOf(card, placeOf(card)) ?? [])
      .join(","),
  };
}

/** 대화 맨 아래에 그릴 것 하나와, 그것을 띄운 답의 실행 번호다. 번호를 모르면 null 이다. */
export type LooseCard = { answer: number | null; node: ReactNode };

/**
 * 여러 종류의 맨 아래 카드를 띄운 답의 차례대로 놓는다. 오래된 답의 카드가 위다. 실행 번호는 만든 차례대로 커지므로 시각 대신 쓴다.
 * 번호를 모르는 카드는 뒤에 두고, 같은 답의 카드는 준 차례를 지킨다.
 */
export function looseInOrder(cards: readonly LooseCard[]): ReactNode[] {
  const place = (card: LooseCard) => card.answer ?? Number.MAX_SAFE_INTEGER;
  return [...cards].sort((a, b) => place(a) - place(b)).map(({ node }) => node);
}

/** 대화 화면이 카드 종류를 가리지 않고 놓는 목록이다. */
export type CardList = {
  /** 그 답 아래에 그릴 카드다 */
  forAnswer: (executionId: number | null | undefined) => ReactNode[];
  /** 대화 맨 아래에 그릴 카드다 */
  loose: LooseCard[];
  /** 위 막대의 「확인할 일」 에 더할 수다 */
  count: number;
  version: string;
  /** 목록을 성공해 읽었는지다. 알림 진입이 찾아가는 카드 종류만 준다. 진입은 이 값이 참이 될 때까지 기다린다 */
  ready?: boolean;
};

/** 카드를 놓고 한 장씩 그린다. */
export function cardList<T>(
  cards: readonly T[],
  shownAnswers: ReadonlySet<number>,
  { render, ...placing }: CardPlacing<T> & { render: (card: T) => ReactNode },
): CardList {
  const { under, loose, count, version } = placeCards(
    cards,
    shownAnswers,
    placing,
  );
  return {
    forAnswer: (executionId) => under(executionId).map(render),
    loose: loose.map((card) => ({
      answer: placing.answerOf(card) ?? null,
      node: render(card),
    })),
    count,
    version,
  };
}

/** 같은 자리에 차례로 놓는 카드 목록을 하나로 합친다. */
export function joinCardLists(
  lists: readonly CardList[],
): CardList & { ready: boolean } {
  return {
    forAnswer: (executionId) =>
      lists.flatMap((list) => list.forAnswer(executionId)),
    loose: lists.flatMap((list) => list.loose),
    count: lists.reduce((sum, list) => sum + list.count, 0),
    version: lists.map((list) => list.version).join("|"),
    ready: lists.every((list) => list.ready !== false),
  };
}
