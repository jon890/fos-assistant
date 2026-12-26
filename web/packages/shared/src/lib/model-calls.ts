import type { components } from "../../build/contracts/control-plane.ts";

export type ModelCallView = NonNullable<components["schemas"]["ModelCallView"]>;

/** 노드 머리의 요약이다. 시간은 겹친 구간을 빼지 않은 단순 합이다. */
export type NodeCallSummary = {
  calls: number;
  modelMs: number;
  modelUnknown: number;
  toolMs: number;
  toolUnknown: number;
  /** 가장 오래 걸린 호출의 시간. 시간을 아는 호출이 없으면 null 이다 */
  slowestMs: number | null;
};

function sumOf(durations: readonly (number | null)[]): {
  total: number;
  unknown: number;
} {
  const known = durations.filter((value) => value !== null);
  return {
    total: known.reduce((sum, value) => sum + value, 0),
    unknown: durations.length - known.length,
  };
}

/**
 * 한 노드에 붙은 기록만으로 요약을 낸다. 맡긴 자식 실행은 자기 노드에서 따로 센다(스펙 run-trace REQ9).
 *
 * @param toolDurations 그 노드의 도구 줄마다 걸린 시간. 모르거나 끝나지 않았으면 null 이다
 */
export function summarizeCalls(
  calls: readonly ModelCallView[],
  toolDurations: readonly (number | null)[],
): NodeCallSummary {
  const model = sumOf(calls.map((call) => call.durationMs));
  const tool = sumOf(toolDurations);
  const known = calls
    .map((call) => call.durationMs)
    .filter((value) => value !== null);
  return {
    calls: calls.length,
    modelMs: model.total,
    modelUnknown: model.unknown,
    toolMs: tool.total,
    toolUnknown: tool.unknown,
    slowestMs: known.length === 0 ? null : Math.max(...known),
  };
}

export type PlacedRow<Row> =
  | { kind: "row"; row: Row }
  | { kind: "call"; call: ModelCallView };

/**
 * 모델 호출을 작업 줄 사이에 시각 순서로 끼운다.
 *
 * <p>호출은 끝난 시각, 작업 줄은 시작한 시각으로 견준다. 모델이 답을 끝낸 뒤 그 답이 부른 도구가 시작하므로 이 둘을 견줘야 부른 차례가 된다.
 * 작업 줄끼리의 차례는 바꾸지 않는다. 시각을 모르는 줄은 앞 줄 바로 뒤에 둔다.
 *
 * @param calls 끝난 시각 순의 호출
 * @param startedAt 작업 줄이 시작한 시각
 */
export function placeCalls<Row>(
  rows: readonly Row[],
  calls: readonly ModelCallView[],
  startedAt: (row: Row) => string | undefined,
): PlacedRow<Row>[] {
  const placed: PlacedRow<Row>[] = [];
  let next = 0;
  for (const row of rows) {
    const at = Date.parse(startedAt(row) ?? "");
    while (next < calls.length && Date.parse(calls[next].endedAt) <= at) {
      placed.push({ kind: "call", call: calls[next] });
      next += 1;
    }
    placed.push({ kind: "row", row });
  }
  for (const call of calls.slice(next)) placed.push({ kind: "call", call });
  return placed;
}
