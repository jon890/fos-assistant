/**
 * 넘기기를 마친 뒤 이어 간 실행을 처음 요청 카드에 묶는 판정이다(chat-service-connection spec DECISION97, DECISION98).
 * 동작은 `docs/features/connectors/chat-service-connection/design.md` 의 「요청 카드」 가 갖는다.
 */

import { HANDOFF_OTHERS_KEPT } from "./handoff.ts";

/** 판정에 쓰는 대화 줄의 칸이다. */
export type LinkTurn = {
  id: number | string;
  role: string;
  content?: string | null;
  executionId?: number | null;
  /** 서버가 이어 간 답에 적은 앞 답의 메시지 번호다 */
  continuesMessageId?: number | null;
};

/**
 * `follows` 는 이어 간 실행에서 그 실행을 이어 가게 한 앞 실행으로 가는 연결이다.
 * `after` 는 이어 가게 닫은 실행마다, 닫았을 때 이미 보이던 가장 큰 실행 번호다. 그보다 큰 실행만 이어 간 실행으로 본다.
 * `asked` 는 닫았을 때 그 답 뒤에 이미 있던, 사람이 직접 쓴 메시지 수다. 그보다 늘면 사람이 새 요청을 보낸 것이다.
 */
export type RequestLinks = {
  follows: ReadonlyMap<number, number>;
  after: ReadonlyMap<number, number>;
  asked: ReadonlyMap<number, number>;
};

export const NO_LINKS: RequestLinks = {
  follows: new Map(),
  after: new Map(),
  asked: new Map(),
};

/**
 * 연결을 새로 판정한다. 서버가 적은 앞 답이 있으면 그 답의 실행에 묶는다. 이어 가게 닫은 실행(`resumedFrom`)은 그 뒤 처음 보이는 더 큰 실행에 묶는다.
 * 닫은 뒤 사람이 직접 쓴 메시지가 오면 그 뒤 실행은 새 요청이라 묶지 않고 기다림도 끝낸다. 이어 가는 글은 웹과 서버가 모두 `HANDOFF_OTHERS_KEPT` 로 끝낸다.
 * `waiting` 은 아직 이어 간 실행을 보지 못했고 기다리는 시간이 지나지 않은 실행이다. 연결이 늘었으면 `changed` 가 참이다.
 */
export function linkRequests(
  links: RequestLinks,
  turns: readonly LinkTurn[],
  live: number | null,
  resumedFrom: readonly number[],
  expired: ReadonlySet<number>,
): { links: RequestLinks; changed: boolean; waiting: number[] } {
  const follows = new Map(links.follows);
  const after = new Map(links.after);
  const asked = new Map(links.asked);
  const latest = Math.max(
    live ?? 0,
    ...turns.map((turn) =>
      turn.role === "ASSISTANT" && typeof turn.executionId === "number"
        ? turn.executionId
        : 0,
    ),
  );
  for (const turn of turns) {
    const previous =
      typeof turn.continuesMessageId === "number"
        ? turns.find((row) => row.id === turn.continuesMessageId)
        : undefined;
    if (
      typeof turn.executionId === "number" &&
      typeof previous?.executionId === "number" &&
      previous.executionId !== turn.executionId
    )
      follows.set(turn.executionId, previous.executionId);
  }
  for (const origin of resumedFrom) {
    if (!after.has(origin)) after.set(origin, latest);
    if (!asked.has(origin)) asked.set(origin, askedAfter(turns, origin));
  }
  const askedSince = (origin: number) =>
    askedAfter(turns, origin) > (asked.get(origin) ?? 0);
  const followed = () => new Set(follows.values());
  for (const origin of resumedFrom)
    if (
      !followed().has(origin) &&
      !askedSince(origin) &&
      !expired.has(origin) &&
      latest > (after.get(origin) ?? latest) &&
      !follows.has(latest)
    )
      follows.set(latest, origin);
  const done = followed();
  return {
    links: { follows, after, asked },
    changed:
      follows.size !== links.follows.size ||
      after.size !== links.after.size ||
      asked.size !== links.asked.size,
    waiting: resumedFrom.filter(
      (origin) =>
        !done.has(origin) && !expired.has(origin) && !askedSince(origin),
    ),
  };
}

/** 그 실행의 답 뒤에 사람이 직접 쓴 메시지(이어 가는 글이 아닌 것) 수다. */
function askedAfter(turns: readonly LinkTurn[], executionId: number): number {
  const from = turns.findLastIndex(
    (turn) => turn.role === "ASSISTANT" && turn.executionId === executionId,
  );
  return turns.filter(
    (turn, index) =>
      index > from &&
      turn.role === "USER" &&
      !(turn.content ?? "").trim().endsWith(HANDOFF_OTHERS_KEPT),
  ).length;
}

/** 그 실행이 묶인 처음 요청의 실행이다. 묶이지 않았으면 자기 자신이다. */
export function requestRoot(
  follows: ReadonlyMap<number, number>,
  executionId: number,
): number {
  let current = executionId;
  const seen = new Set<number>();
  for (
    let next = follows.get(current);
    next !== undefined && !seen.has(next);
    next = follows.get(current)
  ) {
    seen.add(current);
    current = next;
  }
  return current;
}

/** 처음 요청의 실행과 그 요청에 묶인 실행을 번호 순서로 돌려준다. */
export function requestChain(
  follows: ReadonlyMap<number, number>,
  root: number,
): number[] {
  return [
    root,
    ...[...follows.keys()]
      .filter((id) => id !== root && requestRoot(follows, id) === root)
      .sort((a, b) => a - b),
  ];
}
