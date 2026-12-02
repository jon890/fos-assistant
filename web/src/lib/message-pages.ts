/** 나눠 받기가 보는 메시지 줄의 칸이다. 화면의 `Turn` 이 이 꼴을 갖는다. 임시 줄은 문자열 번호다 */
type Turn = {
  id: number | string;
  role: string;
  content: string;
  replacesMessageId?: number | null;
  steer?: unknown;
  executionId?: number | null;
};

/**
 * 대화 기록을 30개 단위로 나눠 받은 결과를 받은 줄과 받은 범위에 합친다(chat-paging 설계 「웹 상태」).
 *
 * <p>단위는 응답 안에서 다른 줄이 대신하지 않은 줄이고, 범위의 `low`, `high` 는 단위 번호다. 마지막 범위는 위쪽이
 * 열려 있다. 대화 단위 SSE 로 받은 저장 줄은 번호가 그 범위의 끝보다 커도 그 범위에 든다.
 */
export type MessagePage<T extends Turn = Turn> = {
  messages: T[];
  hasOlder: boolean;
  hasNewer: boolean;
};

export type PageRange = { low: number; high: number };

/** 받은 범위(오름차순)와 맨 위 범위 앞에 단위가 더 있는지다. */
export type PageState = { ranges: PageRange[]; hasOlder: boolean };

export const EMPTY_PAGES: PageState = { ranges: [], hasOlder: false };

/** 새 조회의 인자다. `null` 은 최근 30개다. 서버는 인자를 많아야 하나 받는다. */
export type PageCursor =
  | { before: number }
  | { after: number }
  | { around: number }
  | { aroundExecution: number }
  | null;

/** 받은 범위의 끝에서 이어 받는 인자다. 맨 위와 빈 구간의 위아래 끝이 이것을 쓴다. */
export type EdgeCursor = { before: number } | { after: number };

export function edgeKey(cursor: EdgeCursor): string {
  return "before" in cursor
    ? `before:${cursor.before}`
    : `after:${cursor.after}`;
}

/** 쿼리 문자열이다. 최근 30개면 빈 문자열이다. */
export function cursorQuery(cursor: PageCursor): string {
  if (cursor === null) return "";
  const [name, value] = Object.entries(cursor)[0];
  return `?${name}=${value}`;
}

function savedOf<T extends Turn>(turns: T[]): (T & { id: number })[] {
  return turns.filter(
    (turn): turn is T & { id: number } => typeof turn.id === "number",
  );
}

/** 응답 안에서 다른 줄이 대신하지 않은 줄의 번호다. 앞 버전은 단위를 세지 않는다. */
export function unitIdsOf(messages: Turn[]): number[] {
  const saved = savedOf(messages);
  const replaced = new Set(saved.map((turn) => turn.replacesMessageId));
  return saved.map((turn) => turn.id).filter((id) => !replaced.has(id));
}

export function rangeOf(messages: Turn[]): PageRange | null {
  const units = unitIdsOf(messages);
  if (units.length === 0) return null;
  return { low: Math.min(...units), high: Math.max(...units) };
}

/**
 * 받은 줄에 응답을 합친다. 응답에 든 줄은 같은 번호의 줄을 덮는다. 내용이 같으면 이전 객체를 둔다.
 *
 * <p>최근 30개(`latest`)는 응답의 가장 작은 번호부터 가장 큰 번호 사이의 저장 줄과 임시 줄(문자열 번호)을 응답으로
 * 바꾼다. 응답보다 큰 저장 줄은 조회하는 동안 SSE 로 먼저 받은 줄이라 남긴다.
 */
export function mergeTurns<T extends Turn>(
  previous: T[],
  page: MessagePage<T>,
  latest: boolean,
): T[] {
  const incoming = savedOf(page.messages);
  const ids = incoming.map((turn) => turn.id);
  const min = Math.min(...ids);
  const max = Math.max(...ids);
  const before = new Map(savedOf(previous).map((turn) => [turn.id, turn]));
  const kept = savedOf(previous).filter(
    (turn) =>
      !ids.includes(turn.id) && !(latest && turn.id >= min && turn.id <= max),
  );
  const merged = [
    ...kept,
    ...incoming.map((turn) => {
      const old = before.get(turn.id);
      return old && JSON.stringify(old) === JSON.stringify(turn) ? old : turn;
    }),
  ].sort((left, right) => left.id - right.id);
  const unsaved = latest
    ? []
    : previous.filter((turn) => typeof turn.id === "string");
  return [...merged, ...unsaved];
}

function coalesce(ranges: PageRange[]): PageRange[] {
  const sorted = [...ranges].sort((left, right) => left.low - right.low);
  const out: PageRange[] = [];
  for (const range of sorted) {
    const last = out.at(-1);
    if (last && range.low <= last.high)
      out[out.length - 1] = {
        low: last.low,
        high: Math.max(last.high, range.high),
      };
    else out.push({ ...range });
  }
  return out;
}

/** 두 이웃 범위 `index` 와 `index + 1` 을 하나로 합친다. 사이에 단위가 없다는 것을 안 때 쓴다. */
function join(ranges: PageRange[], index: number): PageRange[] {
  if (index < 0 || index + 1 >= ranges.length) return ranges;
  return [
    ...ranges.slice(0, index),
    { low: ranges[index].low, high: ranges[index + 1].high },
    ...ranges.slice(index + 2),
  ];
}

/**
 * 받은 범위에 응답을 합친다. 맞닿거나 겹치면 합치고, 아니면 사이가 빈 구간으로 남는다.
 *
 * @param topSavedId 지금 받은 저장 줄 가운데 가장 큰 번호다. 마지막 범위는 SSE 로 받은 줄까지 이어진 것으로 본다
 */
export function mergeRanges(
  previous: PageState,
  page: MessagePage,
  cursor: PageCursor,
  topSavedId: number | null,
): PageState {
  const ranges = previous.ranges.map((range, index, all) =>
    index === all.length - 1 && topSavedId !== null
      ? { low: range.low, high: Math.max(range.high, topSavedId) }
      : { ...range },
  );
  const range = rangeOf(page.messages);
  if (cursor !== null && "before" in cursor) {
    const index = ranges.findIndex((item) => item.low === cursor.before);
    if (index === -1) return previous;
    if (range === null) {
      return index === 0
        ? { ranges, hasOlder: false }
        : { ranges: join(ranges, index - 1), hasOlder: previous.hasOlder };
    }
    ranges[index] = { low: range.low, high: ranges[index].high };
    if (index === 0) return { ranges, hasOlder: page.hasOlder };
    const touches = range.low <= ranges[index - 1].high || !page.hasOlder;
    return {
      ranges: touches ? join(ranges, index - 1) : ranges,
      hasOlder: previous.hasOlder,
    };
  }
  if (cursor !== null && "after" in cursor) {
    const index = ranges.findIndex((item) => item.high === cursor.after);
    if (index === -1) return previous;
    if (range === null || !page.hasNewer)
      return { ranges: join(ranges, index), hasOlder: previous.hasOlder };
    ranges[index] = {
      low: ranges[index].low,
      high: Math.max(ranges[index].high, range.high),
    };
    const next = ranges[index + 1];
    return {
      ranges: next && range.high >= next.low ? join(ranges, index) : ranges,
      hasOlder: previous.hasOlder,
    };
  }
  if (range === null) return { ranges, hasOlder: previous.hasOlder };
  // 최근 30개와 주변 조회다. 응답이 처음까지 닿으면 그 앞 범위와, 끝까지 닿으면 그 뒤 범위와 합친다.
  let merged = coalesce([...ranges, range]);
  const at = merged.findIndex(
    (item) => item.low <= range.low && range.high <= item.high,
  );
  if (!page.hasNewer)
    merged = [...merged.slice(0, at), merged.slice(at).reduce(span)];
  if (!page.hasOlder) {
    merged = [merged.slice(0, at + 1).reduce(span), ...merged.slice(at + 1)];
  }
  const hasOlder = !page.hasOlder
    ? false
    : merged[0].low === range.low
      ? true
      : previous.hasOlder;
  return { ranges: merged, hasOlder };
}

function span(left: PageRange, right: PageRange): PageRange {
  return {
    low: Math.min(left.low, right.low),
    high: Math.max(left.high, right.high),
  };
}

/** 받은 범위의 끝 가운데 이어 받을 곳이다. 맨 위와 빈 구간마다 위아래 끝이 있다. */
export function pageEdges(state: PageState): {
  top: { before: number } | null;
  gaps: { after: number; before: number }[];
} {
  const { ranges } = state;
  return {
    top: state.hasOlder && ranges[0] ? { before: ranges[0].low } : null,
    gaps: ranges.slice(1).map((range, index) => ({
      after: ranges[index].high,
      before: range.low,
    })),
  };
}

/**
 * 받은 줄을 범위마다 나눈다. 앞 버전은 그 사슬의 마지막 버전이 든 범위로, 임시 줄은 마지막 범위로 간다.
 * 범위가 없으면 하나로 둔다.
 */
export function splitByRanges<T extends Turn>(
  turns: T[],
  ranges: PageRange[],
): T[][] {
  if (ranges.length <= 1) return [turns];
  const replacedBy = new Map<number, number>();
  for (const turn of savedOf(turns))
    if (typeof turn.replacesMessageId === "number")
      replacedBy.set(turn.replacesMessageId, turn.id);
  const unitOf = (id: number) => {
    let current = id;
    for (let next = replacedBy.get(current); next !== undefined;) {
      current = next;
      next = replacedBy.get(current);
    }
    return current;
  };
  const segments: T[][] = ranges.map(() => []);
  for (const turn of turns) {
    if (typeof turn.id !== "number") {
      segments[segments.length - 1].push(turn);
      continue;
    }
    const unit = unitOf(turn.id);
    const index = ranges.findLastIndex((range) => range.low <= unit);
    segments[Math.max(index, 0)].push(turn);
  }
  return segments;
}

/** 답 줄의 실행 번호를 한 요청에 물을 만큼씩 나눈다. 서버는 한 번에 100개까지 받는다. */
export function executionIdChunks(ids: number[], size = 100): number[][] {
  const unique = [...new Set(ids)];
  const chunks: number[][] = [];
  for (let index = 0; index < unique.length; index += size)
    chunks.push(unique.slice(index, index + size));
  return chunks;
}

/**
 * 받은 줄의 끝부분이다. 마지막 최근 30개 조회가 받은 가장 작은 단위 번호(`tailStart`) 이상의 저장 줄과 임시 줄이다.
 * 「새 메시지」 단추와 기억 다시 읽기의 기준이 이 줄만 보므로, 앞선 기록을 붙이거나 구간을 채워도 바뀌지 않는다.
 * 질문 없이 알림 줄만 쌓인 기본 대화에서도 같다. 아직 최근 조회를 받지 않았으면 받은 줄 전체다.
 */
export function tailTurns<T extends Turn>(
  turns: T[],
  tailStart: number | null,
): T[] {
  if (tailStart === null) return turns;
  return turns.filter(
    (turn) => typeof turn.id !== "number" || turn.id >= tailStart,
  );
}
