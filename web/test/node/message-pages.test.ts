import assert from "node:assert/strict";
import test from "node:test";
import {
  EMPTY_PAGES,
  executionIdChunks,
  mergeRanges,
  mergeTurns,
  pageEdges,
  rangeOf,
  splitByRanges,
  tailTurns,
  type MessagePage,
} from "../../src/lib/message-pages.ts";
import { pagedVisibleTurns } from "../../src/components/chat/visible-turns.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";

function line(
  id: number | string,
  role: Turn["role"],
  extra: Partial<Turn> = {},
): Turn {
  return { id, role, content: `${role}-${id}`, ...extra } as Turn;
}

function page(
  messages: Turn[],
  hasOlder = false,
  hasNewer = false,
): MessagePage {
  return { messages, hasOlder, hasNewer };
}

test("단위는 다른 줄이 대신하지 않은 줄이고 앞 버전은 범위를 넓히지 않는다", () => {
  const messages = [
    line(10, "USER"),
    line(11, "ASSISTANT"),
    line(12, "ASSISTANT", { replacesMessageId: 11 }),
  ];
  assert.deepEqual(rangeOf(messages), { low: 10, high: 12 });
  assert.deepEqual(
    rangeOf([
      line(5, "ASSISTANT"),
      line(9, "ASSISTANT", { replacesMessageId: 5 }),
    ]),
    { low: 9, high: 9 },
  );
});

test("최근 30개는 응답 범위 안 줄과 임시 줄을 바꾸고 SSE 로 먼저 받은 더 큰 줄을 남긴다", () => {
  const previous = [
    line(1, "USER"),
    line(5, "USER"),
    line(6, "ASSISTANT", { content: "옛 답" }),
    line(9, "SYSTEM"),
    line("user-1", "USER"),
  ];
  const merged = mergeTurns(
    previous,
    page([line(5, "USER"), line(6, "ASSISTANT"), line(7, "ASSISTANT")]),
    true,
  );
  assert.deepEqual(
    merged.map((turn) => turn.id),
    [1, 5, 6, 7, 9],
  );
  assert.equal(merged.find((turn) => turn.id === 6)?.content, "ASSISTANT-6");
  // 내용이 같은 줄은 이전 객체를 둔다
  assert.equal(merged[1], previous[1]);
});

test("앞선 기록은 덮어쓰기만 하고 임시 줄을 지우지 않는다", () => {
  const previous = [line(20, "USER"), line("user-1", "USER")];
  const merged = mergeTurns(
    previous,
    page([line(18, "USER"), line(19, "ASSISTANT")]),
    false,
  );
  assert.deepEqual(
    merged.map((turn) => turn.id),
    [18, 19, 20, "user-1"],
  );
});

test("처음 받은 최근 범위가 맨 위 범위가 되고 앞에 더 있는지를 둔다", () => {
  const state = mergeRanges(
    EMPTY_PAGES,
    page([line(31, "USER"), line(60, "ASSISTANT")], true),
    null,
    null,
  );
  assert.deepEqual(state, { ranges: [{ low: 31, high: 60 }], hasOlder: true });
  assert.deepEqual(pageEdges(state).top, { before: 31 });
});

test("앞선 기록을 붙이면 맨 위 범위가 넓어지고 처음까지 받으면 더 묻지 않는다", () => {
  const start = { ranges: [{ low: 31, high: 60 }], hasOlder: true };
  const next = mergeRanges(
    start,
    page([line(1, "USER"), line(30, "ASSISTANT")], false),
    { before: 31 },
    60,
  );
  assert.deepEqual(next, { ranges: [{ low: 1, high: 60 }], hasOlder: false });
  assert.equal(pageEdges(next).top, null);
  const empty = mergeRanges(start, page([], false), { before: 31 }, 60);
  assert.equal(empty.hasOlder, false);
});

test("끝부분이 마지막 범위와 겹치지 않으면 빈 구간이 생기고 SSE 로 받은 줄까지는 겹친 것으로 본다", () => {
  const start = { ranges: [{ low: 31, high: 60 }], hasOlder: true };
  const gap = mergeRanges(
    start,
    page([line(100, "USER"), line(130, "ASSISTANT")], true),
    null,
    60,
  );
  assert.deepEqual(gap.ranges, [
    { low: 31, high: 60 },
    { low: 100, high: 130 },
  ]);
  assert.deepEqual(pageEdges(gap).gaps, [{ after: 60, before: 100 }]);
  const joined = mergeRanges(
    start,
    page([line(70, "USER"), line(99, "ASSISTANT")], true),
    null,
    75,
  );
  assert.deepEqual(joined.ranges, [{ low: 31, high: 99 }]);
});

test("원문 주변을 받으면 새 범위가 생기고 양쪽에서 채우면 구간이 사라진다", () => {
  const start = { ranges: [{ low: 300, high: 330 }], hasOlder: true };
  const around = mergeRanges(
    start,
    page([line(10, "USER"), line(40, "ASSISTANT")], true, true),
    { around: 25 },
    330,
  );
  assert.deepEqual(around.ranges, [
    { low: 10, high: 40 },
    { low: 300, high: 330 },
  ]);
  assert.equal(around.hasOlder, true);
  const down = mergeRanges(
    around,
    page([line(41, "USER"), line(70, "ASSISTANT")], true, true),
    { after: 40 },
    330,
  );
  assert.deepEqual(down.ranges, [
    { low: 10, high: 70 },
    { low: 300, high: 330 },
  ]);
  const up = mergeRanges(
    down,
    page([line(250, "USER"), line(299, "ASSISTANT")], true),
    { before: 300 },
    330,
  );
  assert.deepEqual(up.ranges, [
    { low: 10, high: 70 },
    { low: 250, high: 330 },
  ]);
  const met = mergeRanges(
    up,
    page([line(71, "USER"), line(260, "ASSISTANT")], true, true),
    { after: 70 },
    330,
  );
  assert.deepEqual(met.ranges, [{ low: 10, high: 330 }]);
  assert.deepEqual(pageEdges(met).gaps, []);
});

test("주변 조회가 처음까지 닿으면 맨 위에 더 없다", () => {
  const start = { ranges: [{ low: 300, high: 330 }], hasOlder: true };
  const around = mergeRanges(
    start,
    page([line(1, "USER"), line(30, "ASSISTANT")], false, true),
    { around: 2 },
    330,
  );
  assert.equal(around.hasOlder, false);
});

test("범위마다 따로 접어 빈 구간 아래 첫 답이 위 범위 질문에 붙지 않는다", () => {
  const turns = [
    line(1, "USER"),
    line(2, "ASSISTANT"),
    line(50, "ASSISTANT"),
    line(51, "USER"),
  ];
  const ranges = [
    { low: 1, high: 2 },
    { low: 50, high: 51 },
  ];
  const segments = splitByRanges(turns, ranges);
  assert.deepEqual(
    segments.map((segment) => segment.map((turn) => turn.id)),
    [
      [1, 2],
      [50, 51],
    ],
  );
  const { visible, gapAfter } = pagedVisibleTurns(turns, ranges, {});
  // 위 범위의 질문 1 은 답 2 만 갖고, 50 은 그 범위에 질문이 없어 그려지지 않는다
  assert.deepEqual(
    visible.map((item) => item.turn.id),
    [1, 2, 51],
  );
  assert.deepEqual(gapAfter.get(1), [{ after: 2, before: 50 }]);
});

test("버전 사슬의 앞 버전은 마지막 버전이 든 범위로 가서 한 자리에 접힌다", () => {
  const turns = [
    line(5, "USER"),
    line(6, "ASSISTANT"),
    line(60, "USER"),
    line(61, "ASSISTANT", { replacesMessageId: 6 }),
  ];
  // 61 이 6 을 대신하지만 다른 범위에 있는 경우는 없다. 앞 버전은 같은 응답에 오므로 같은 범위로 간다
  const segments = splitByRanges(turns, [
    { low: 5, high: 5 },
    { low: 60, high: 61 },
  ]);
  assert.deepEqual(
    segments.map((segment) => segment.map((turn) => turn.id)),
    [[5], [6, 60, 61]],
  );
});

test("기억 사용은 실행 번호를 100개씩 나눠 묻는다", () => {
  const ids = Array.from({ length: 230 }, (_, index) => index + 1);
  const chunks = executionIdChunks([...ids, 1, 2]);
  assert.deepEqual(
    chunks.map((chunk) => chunk.length),
    [100, 100, 30],
  );
});

test("끝부분은 최근 조회의 하한부터라 앞선 기록을 붙여도 바뀌지 않는다", () => {
  const recent = [
    line(40, "USER"),
    line(41, "ASSISTANT"),
    line(42, "SYSTEM"),
    line("user-1", "USER"),
  ];
  const older = [line(1, "USER"), line(2, "ASSISTANT"), ...recent];
  assert.deepEqual(tailTurns(recent, 40), tailTurns(older, 40));
  assert.deepEqual(
    tailTurns(older, 40).map((turn) => turn.id),
    [40, 41, 42, "user-1"],
  );
});

test("질문 없이 알림 줄만 있는 끝부분도 앞선 기록을 붙여도 바뀌지 않는다", () => {
  const recent = [line(61, "SYSTEM"), line(62, "SYSTEM"), line(63, "SYSTEM")];
  const older = [
    line(40, "USER"),
    line(41, "ASSISTANT"),
    line(42, "SYSTEM"),
    ...recent,
  ];
  assert.deepEqual(tailTurns(older, 61), recent);
  assert.deepEqual(tailTurns(older, null), older);
});
