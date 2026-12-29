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

/** 「다 했어요」 로 닫은 넘기기 하나다. `key` 는 넘기기 번호이고 `origin` 은 그 넘기기를 띄운 실행이다. */
export type ResumeEvent = { key: string; origin: number };

/**
 * `follows` 는 이어 간 실행에서 그 실행을 이어 가게 한 앞 실행으로 가는 연결이다. 아래 셋은 닫은 넘기기(`ResumeEvent.key`)마다 둔다.
 * `after` 는 처음 본 때 이미 보이던 가장 큰 실행 번호다. 그보다 큰 실행만 이어 간 실행으로 본다.
 * `asked` 는 처음 본 때 그 답 뒤에 이미 있던, 사람이 직접 쓴 메시지 수다. 그보다 늘면 사람이 새 요청을 보낸 것이다.
 * `used` 는 그 넘기기 뒤에 묶은 실행이다. 같은 실행의 넘기기를 차례로 닫아도 닫을 때마다 하나씩 묶는다.
 */
export type RequestLinks = {
  follows: ReadonlyMap<number, number>;
  after: ReadonlyMap<string, number>;
  asked: ReadonlyMap<string, number>;
  used: ReadonlyMap<string, number>;
};

export const NO_LINKS: RequestLinks = {
  follows: new Map(),
  after: new Map(),
  asked: new Map(),
  used: new Map(),
};

/**
 * 연결을 새로 판정한다. 서버가 적은 앞 답이 있으면 그 답의 실행에 묶는다. 닫은 넘기기마다 그 뒤 처음 보이는 더 큰 실행을 그 넘기기를 띄운 실행에 묶는다.
 * 닫은 뒤 사람이 직접 쓴 메시지가 오면 그 뒤 실행은 새 요청이라 묶지 않고 기다림도 끝낸다. 이어 가는 글은 서버가 `HANDOFF_OTHERS_KEPT` 로 끝낸다.
 * `waiting` 은 아직 이어 간 실행을 보지 못했고 기다리는 시간(`expired`)이 지나지 않은 넘기기다. 기록이 늘었으면 `changed` 가 참이다.
 */
export function linkRequests(
  links: RequestLinks,
  turns: readonly LinkTurn[],
  live: number | null,
  resumes: readonly ResumeEvent[],
  expired: ReadonlySet<string>,
): { links: RequestLinks; changed: boolean; waiting: ResumeEvent[] } {
  const follows = new Map(links.follows);
  const after = new Map(links.after);
  const asked = new Map(links.asked);
  const used = new Map(links.used);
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
  for (const { key, origin } of resumes) {
    if (!after.has(key)) after.set(key, latest);
    if (!asked.has(key)) asked.set(key, askedAfter(turns, origin));
  }
  const open = ({ key, origin }: ResumeEvent) =>
    !used.has(key) &&
    !expired.has(key) &&
    askedAfter(turns, origin) <= (asked.get(key) ?? 0);
  for (const event of resumes)
    if (
      open(event) &&
      latest > (after.get(event.key) ?? latest) &&
      latest !== event.origin &&
      // 서버가 적은 앞 답으로 먼저 묶인 실행도 그 넘기기가 이어 간 실행이다. 한 실행은 한 번만 쓴다.
      (!follows.has(latest) ||
        (follows.get(latest) === event.origin &&
          ![...used.values()].includes(latest)))
    ) {
      follows.set(latest, event.origin);
      used.set(event.key, latest);
    }
  return {
    links: { follows, after, asked, used },
    changed:
      follows.size !== links.follows.size ||
      after.size !== links.after.size ||
      asked.size !== links.asked.size ||
      used.size !== links.used.size,
    waiting: resumes.filter(open),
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
