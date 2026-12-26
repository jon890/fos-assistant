import assert from "node:assert/strict";
import { test } from "node:test";
import {
  placeCalls,
  summarizeCalls,
  type ModelCallView,
} from "../../packages/shared/src/lib/model-calls.ts";

function call(endedAt: string, durationMs: number | null): ModelCallView {
  return {
    sessionId: "session",
    child: false,
    subagentName: null,
    endedAt,
    durationMs,
    inputTokens: null,
    cacheReadTokens: null,
    outputTokens: null,
  };
}

const at = (second: number) =>
  new Date(Date.UTC(2026, 0, 1, 0, 0, second)).toISOString();

test("모델 호출을 도구가 시작한 시각과 견줘 모델, 도구, 모델 차례로 끼운다", () => {
  const first = call(at(2), 2_000);
  const second = call(at(9), 3_000);

  const placed = placeCalls([{ at: at(2) }], [first, second], (row) => row.at);

  assert.deepEqual(placed, [
    { kind: "call", call: first },
    { kind: "row", row: { at: at(2) } },
    { kind: "call", call: second },
  ]);
});

test("시각을 모르는 줄과 시각이 어긋난 줄이 있어도 작업 줄의 차례를 바꾸지 않는다", () => {
  const only = call(at(4), 1_000);
  const rows = [at(5), undefined, at(1)];

  const placed = placeCalls(rows, [only], (row) => row);

  assert.deepEqual(placed, [
    { kind: "call", call: only },
    ...rows.map((row) => ({ kind: "row", row })),
  ]);
});

test("요약은 시간을 단순히 더하고 모르는 시간은 빼고 센다", () => {
  assert.deepEqual(
    summarizeCalls(
      [call(at(1), 2_000), call(at(2), null), call(at(3), 5_000)],
      [1_200, null, 300],
    ),
    {
      calls: 3,
      modelMs: 7_000,
      modelUnknown: 1,
      toolMs: 1_500,
      toolUnknown: 1,
      slowestMs: 5_000,
    },
  );
});

test("시간을 아는 호출이 하나도 없으면 가장 느린 호출을 비운다", () => {
  assert.equal(summarizeCalls([call(at(1), null)], []).slowestMs, null);
});
