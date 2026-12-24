import { taskActive, type DeliveryRef, type TaskCard } from "./task-card.ts";
/**
 * 맡긴 일 카드를 대화 어디에 그릴지 고른다(docs/features/agent/multi-task-card/design.md 의 「카드 응답」, spec.md 의 DECISION31).
 * 맡긴 답이 있는 카드는 그 답 아래, `/` 스킬로 맡긴 일처럼 맡긴 답이 없는 카드는 그 질문 메시지 아래에 붙는다.
 * 그 답이나 질문이 화면에 없으면 진행 중인 카드만 대화 끝에 둔다. 답도 질문도 없는 카드는 대화 끝에 있다가 끝나면 결과 답 아래로 간다.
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
 * 답도 질문도 없는 카드는 붙을 곳이 없어 대화 끝에 둔다. 끝나서 자리를 정한 카드(`endedTaskPlaces` 의 `settled`)는 뺀다.
 */
export function looseTaskCards<T extends SlotCard>(
  cards: readonly T[],
  shownAnswers: ReadonlySet<number>,
  shownQuestions: ReadonlySet<number>,
  active: (card: T) => boolean,
  settled: ReadonlySet<T>,
): T[] {
  return cards.filter((card) => {
    if (settled.has(card)) return false;
    if (card.answerExecutionId !== null)
      return active(card) && !shownAnswers.has(card.answerExecutionId);
    if (card.anchorMessageId === null) return true;
    return active(card) && !shownQuestions.has(card.anchorMessageId);
  });
}

/**
 * 대화 끝에 둔 카드를 다른 종류의 카드와 섞어 놓을 차례다(`looseInOrder`). 맡긴 답이 없으면 맡긴 실행 번호를 쓴다. `/` 스킬로 맡긴 일은
 * 서버가 준 순서 번호의 실행 바로 뒤에 놓고, 그 앞에 실행이 없었으면 맨 앞(0)이다. 답도 질문도 없는 예약 작업의 일은 도는 동안 맨 뒤(null),
 * 끝났거나 시간이 지났으면 맨 앞이다.
 */
export function looseTaskOrder(
  card: Pick<
    TaskCard,
    | "answerExecutionId"
    | "taskId"
    | "anchorMessageId"
    | "orderExecutionId"
    | "state"
  >,
): number | null {
  const own = card.answerExecutionId ?? card.taskId;
  if (own !== null) return own;
  if (card.anchorMessageId !== null) {
    // 그 실행의 답이 띄운 카드보다는 나중에, 다음 실행의 카드보다는 먼저 맡겼다.
    return card.orderExecutionId === null ? 0 : card.orderExecutionId + 0.5;
  }
  return taskActive(card) ? null : 0;
}

/** 끝난 카드의 자리를 고르는 데 쓰는 카드 칸이다. */
export type EndedCard = SlotCard & {
  resultMessageId: number | null;
  resultExecutionId: number | null;
  movedAfterMessageId: number | null;
};

/** 끝난 카드의 자리다. `settled` 는 대화 끝에 두지 않을 카드이고, 그 가운데 지금 그리는 카드가 `placed` 다. */
export type EndedPlaces<T> = {
  byAnswer: Map<number, T[]>;
  byMessage: Map<number, T[]>;
  placed: Set<T>;
  settled: Set<T>;
};

/**
 * 답도 질문도 없는 카드(예약 작업과 아침 브리핑의 일)가 끝난 뒤의 자리다. 끝난 카드가 새 대화 아래에 계속 남지 않게 한다
 * (docs/features/agent/work-in-view/design.md 의 "옮길 자리 계산").
 *
 * - 결과 답이 있으면 그 답 아래다. 그 답이 화면에 없으면 그리지 않는다.
 * - 결과 답이 없으면(실패, 그만둠, 전하지 못한 결과) 마지막으로 사람 차례가 된 메시지 아래다. 그 메시지가 접혔으면 바로 앞의 보이는
 *   메시지 아래이고, 아직 받지 않은 앞 기록이면 그리지 않는다.
 * - 가리키는 메시지가 없거나 아직 받지 않은 새 메시지면 자리를 정하지 않아 대화 끝에 남는다.
 */
export function endedTaskPlaces<T extends EndedCard>(
  cards: readonly T[],
  turns: readonly { id: number | string }[],
  visible: readonly { turn: { id?: unknown } }[],
  shownAnswers: ReadonlySet<number>,
  ended: (card: T) => boolean,
): EndedPlaces<T> {
  const saved = turns
    .map(({ id }) => id)
    .filter((id) => typeof id === "number");
  const loaded = new Set(saved);
  const newest = Math.max(...saved);
  const shown = visible
    .map(({ turn }) => turn.id)
    .filter((id) => typeof id === "number");
  const places: EndedPlaces<T> = {
    byAnswer: new Map(),
    byMessage: new Map(),
    placed: new Set(),
    settled: new Set(),
  };
  const put = (byPlace: Map<number, T[]>, place: number, card: T) => {
    byPlace.set(place, [...(byPlace.get(place) ?? []), card]);
    places.placed.add(card);
    places.settled.add(card);
  };
  for (const card of cards) {
    if (card.answerExecutionId !== null || card.anchorMessageId !== null)
      continue;
    if (!ended(card)) continue;
    if (card.resultMessageId !== null) {
      places.settled.add(card);
      if (shown.includes(card.resultMessageId))
        put(places.byMessage, card.resultMessageId, card);
    } else if (card.resultExecutionId !== null) {
      places.settled.add(card);
      if (shownAnswers.has(card.resultExecutionId))
        put(places.byAnswer, card.resultExecutionId, card);
    } else if (
      card.movedAfterMessageId !== null &&
      card.movedAfterMessageId <= newest
    ) {
      const target = card.movedAfterMessageId;
      const place = Math.max(...shown.filter((id) => id <= target));
      if (!loaded.has(target)) places.settled.add(card);
      else if (Number.isFinite(place)) put(places.byMessage, place, card);
    }
  }
  return places;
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

/** 대화 흐름(답이나 질문 아래)에 그릴 카드다. 붙을 자리가 화면에 있거나 진행 중인 카드다. 결과 답 아래에 둔 끝난 카드(`placed`)도 든다. */
export function flowTaskCards<T extends SlotCard>(
  cards: readonly T[],
  shownAnswers: ReadonlySet<number>,
  shownQuestions: ReadonlySet<number>,
  active: (card: T) => boolean,
  placed: ReadonlySet<T>,
): T[] {
  return cards.filter((card) => {
    if (placed.has(card)) return true;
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

/**
 * 대화 끝에 실제로 그릴 카드다. 붙을 답이나 질문이 화면에 없는 진행 중 카드는 대화 끝에 따로 그리지 않고 입력창 위 진행 띠가 알린다
 * (docs/features/agent/work-in-view/spec.md 의 DECISION18). 답도 질문도 없는 카드(예약 작업과 아침 브리핑의 일)는 붙을 곳이 없어 끝날 때까지 그대로 둔다.
 */
export function drawnLooseCards<T extends SlotCard & { state: string }>(
  loose: readonly T[],
): T[] {
  return loose.filter(
    (card) =>
      card.state !== "RUNNING" ||
      (card.answerExecutionId === null && card.anchorMessageId === null),
  );
}

/** 대화 흐름(답이나 질문 아래)에 그릴 카드와 대화 끝에 둘 카드다. */
export function taskCardPlaces<T extends SlotCard>(
  cards: readonly T[],
  shownAnswers: ReadonlySet<number>,
  shownQuestions: ReadonlySet<number>,
  active: (card: T) => boolean,
  ended: Pick<EndedPlaces<T>, "placed" | "settled">,
): { flow: T[]; loose: T[] } {
  const { placed, settled } = ended;
  return {
    flow: flowTaskCards(cards, shownAnswers, shownQuestions, active, placed),
    loose: looseTaskCards(cards, shownAnswers, shownQuestions, active, settled),
  };
}

/** 옮길 자리를 고르는 데 쓰는 카드 칸이다. */
export type MoveCard = SlotCard & {
  movedAt: string | null;
  movedAfterMessageId: number | null;
};

/** 보이는 메시지 한 줄의 자리 계산에 쓰는 칸이다. */
type PlaceTurn = { role: string; id?: unknown; executionId?: unknown };

/**
 * 사람 차례가 된 일 카드를 옮겨 그릴 메시지를 고른다(docs/features/agent/work-in-view/design.md 의 "옮길 자리 계산").
 * 서버가 준 메시지(`movedAfterMessageId`)가 보이는 메시지 가운데 있고 카드의 원래 자리(맡긴 답이나 `/` 질문)보다 뒤면 그 메시지 아래로 옮긴다.
 * 원래 자리가 화면에 없으면 앞 기록에 있는 것이라 뒤로 본다. 원래 자리가 아직 흐르는 답이면 대화 끝이라 옮기지 않는다.
 * 답도 질문도 없는 카드(예약 작업과 아침 브리핑의 일)는 대화 끝이라 옮기지 않고, 끝난 뒤의 자리는 `endedTaskPlaces` 가 정한다. 같은 메시지 아래의 카드는 `movedAt` 순이다.
 */
export function movedTaskPlaces<T extends MoveCard>(
  cards: readonly T[],
  visible: readonly { turn: PlaceTurn }[],
  liveExecutionId: number | null,
): { byMessage: Map<number, T[]>; moved: Set<T> } {
  const messageIndex = new Map<number, number>();
  const answerIndex = new Map<number, number>();
  visible.forEach(({ turn }, index) => {
    if (typeof turn.id === "number") messageIndex.set(turn.id, index);
    if (turn.role === "ASSISTANT" && typeof turn.executionId === "number")
      answerIndex.set(turn.executionId, index);
  });
  const byMessage = new Map<number, T[]>();
  const moved = new Set<T>();
  for (const card of cards) {
    const target = card.movedAfterMessageId;
    if (target === null || card.movedAt === null) continue;
    if (card.answerExecutionId === null && card.anchorMessageId === null)
      continue;
    if (
      card.answerExecutionId !== null &&
      card.answerExecutionId === liveExecutionId
    )
      continue;
    const targetIndex = messageIndex.get(target);
    if (targetIndex === undefined) continue;
    const anchorIndex =
      (card.answerExecutionId !== null
        ? answerIndex.get(card.answerExecutionId)
        : messageIndex.get(card.anchorMessageId as number)) ?? -1;
    if (targetIndex <= anchorIndex) continue;
    moved.add(card);
    byMessage.set(target, [...(byMessage.get(target) ?? []), card]);
  }
  for (const list of byMessage.values())
    list.sort((a, b) =>
      (a.movedAt as string).localeCompare(b.movedAt as string),
    );
  return { byMessage, moved };
}

/**
 * 실패한 결과 전달을 그릴 메시지별로 나눈다. 실패한 뒤 사용자 메시지나 비서 답이 더 있으면 대화가 이어진 것이라 그리지 않는다.
 * 가리키는 메시지를 불러오지 않았으면 그 뒤가 이어졌다는 뜻이라 역시 그리지 않는다. 가리키는 메시지가 접혀 있으면 그보다 번호가 작은
 * 가장 가까운 보이는 줄에 두고, 둘 곳이 없으면 `tail` 이다.
 * `conversed` 는 대화가 이어졌는지 셀 줄이다. 화면은 조용히 접히는 예약 묶음을 뺀 줄을 준다.
 */
export function failedDeliveryPlaces(
  deliveries: readonly DeliveryRef[],
  turns: readonly { id: number | string; role: string }[],
  visible: readonly { turn: { id: number | string } }[],
  conversed: readonly { id: number | string; role: string }[] = turns,
): { byMessage: Map<number, DeliveryRef[]>; tail: DeliveryRef[] } {
  const loaded = new Set(turns.map((turn) => turn.id));
  const shown = visible
    .map(({ turn }) => turn.id)
    .filter((id): id is number => typeof id === "number");
  // 아직 저장 번호가 없는 줄은 지금 보내거나 받는 중이라 어느 실패보다 뒤다.
  const spoken = conversed
    .filter((turn) => turn.role === "USER" || turn.role === "ASSISTANT")
    .map(({ id }) => (typeof id === "number" ? id : Infinity));
  const lastSpoken = Math.max(0, ...spoken);
  const byMessage = new Map<number, DeliveryRef[]>();
  const tail: DeliveryRef[] = [];
  for (const delivery of deliveries) {
    const target = delivery.afterMessageId;
    if (lastSpoken > (target ?? 0)) continue;
    if (typeof target === "number" && !loaded.has(target)) continue;
    const place =
      typeof target === "number"
        ? Math.max(...shown.filter((id) => id <= target))
        : -Infinity;
    if (Number.isFinite(place))
      byMessage.set(place, [...(byMessage.get(place) ?? []), delivery]);
    else tail.push(delivery);
  }
  return { byMessage, tail };
}
