import assert from "node:assert/strict";
import test from "node:test";
import {
  activityLabel,
  fromTree,
} from "../../src/components/chat/activity/activity-state.ts";
import { memoryLines } from "../../src/components/chat/activity/activity-memory.ts";
import type {
  ExecutionEventView,
  ExecutionTreeResponse,
} from "../../packages/shared/src/components/execution/execution-tree.tsx";
import type { MemoryUse } from "../../src/lib/memory-use-api.ts";

const MEMORY_READ = "mcp__fos_assistant__memory_read";

function tool(
  sequence: number,
  eventType: "TOOL_STARTED" | "TOOL_COMPLETED",
  toolName: string,
  extra: Partial<ExecutionEventView> = {},
): ExecutionEventView {
  return {
    sequence,
    eventType,
    toolName,
    subagentName: null,
    hermesSessionId: null,
    durationMs: null,
    failed: eventType === "TOOL_COMPLETED" ? false : null,
    detail: null,
    model: null,
    inputTokens: null,
    outputTokens: null,
    occurredAt: "2026-12-01T00:00:01Z",
    ...extra,
  };
}

/** 도구 호출 id 를 단 시작과 끝 사건 한 쌍이다. */
function call(
  sequence: number,
  toolName: string,
  toolCallId: string,
  completed: Partial<ExecutionEventView> = {},
) {
  return [
    tool(sequence, "TOOL_STARTED", toolName, { toolCallId }),
    tool(sequence + 1, "TOOL_COMPLETED", toolName, {
      toolCallId,
      ...completed,
    }),
  ];
}

function tree(events: ExecutionEventView[]): ExecutionTreeResponse {
  return {
    truncated: false,
    root: {
      truncated: false,
      executionId: 1,
      agentCode: null,
      agentName: "에이전트",
      status: "SUCCEEDED",
      model: null,
      inputTokens: null,
      outputTokens: null,
      estimatedCostMicros: null,
      latencyMs: null,
      startedAt: "2026-12-01T00:00:00Z",
      events,
      children: [],
    },
  };
}

function use(
  memoryId: number,
  title: string,
  toolCallIds?: string[],
): MemoryUse {
  return { executionId: 1, memoryId, title, scope: "USER", toolCallIds };
}

/** 줄의 문장마다 붙은 기억 제목이다. */
function titles(items: ReturnType<typeof fromTree>, uses: MemoryUse[]) {
  const { byItem } = memoryLines(items, uses);
  return items.map((item) => [
    activityLabel(item),
    (byItem.get(item.key) ?? []).map((entry) => entry.title),
  ]);
}

test("기억 줄마다 그 호출이 읽은 기억의 제목이 붙는다", () => {
  const items = fromTree(
    tree([
      ...call(1, MEMORY_READ, "call-a"),
      ...call(3, "web_search", "call-b"),
      ...call(5, MEMORY_READ, "call-c"),
    ]),
  );

  assert.deepEqual(
    titles(items, [
      use(40, "우리 집 규칙", ["call-c"]),
      use(12, "딸 이름", ["call-a"]),
    ]),
    [
      ["기억을 떠올렸어요", ["딸 이름"]],
      ["검색했어요", []],
      ["기억을 떠올렸어요", ["우리 집 규칙"]],
    ],
  );
});

test("같은 기억을 두 번 읽으면 두 줄 모두에 붙는다", () => {
  const items = fromTree(
    tree([
      ...call(1, MEMORY_READ, "call-a"),
      ...call(3, MEMORY_READ, "call-b"),
    ]),
  );

  assert.deepEqual(titles(items, [use(12, "딸 이름", ["call-a", "call-b"])]), [
    ["기억을 떠올렸어요", ["딸 이름"]],
    ["기억을 떠올렸어요", ["딸 이름"]],
  ]);
});

test("목록에 없는 기억을 읽은 줄에는 제목이 붙지 않는다", () => {
  // 남의 기억이나 지운 기억은 Control Plane 이 목록에서 뺀다. 줄은 남고 제목은 없다.
  const items = fromTree(tree(call(1, MEMORY_READ, "call-a")));

  const lines = memoryLines(items, []);
  assert.equal(lines.byItem.size, 0);
  assert.deepEqual(lines.orphans, []);
  assert.equal(activityLabel(items[0]!), "기억을 떠올렸어요");
});

test("호출 id 가 없는 옛 기록은 성공한 기억 줄에 읽은 순서로 붙고, 남으면 마지막 줄에 붙는다", () => {
  const items = fromTree(
    tree([
      ...call(1, MEMORY_READ, "call-a"),
      ...call(3, MEMORY_READ, "call-b", { failed: true }),
      ...call(5, MEMORY_READ, "call-c"),
    ]),
  );

  assert.deepEqual(
    titles(items, [use(1, "하나"), use(2, "둘"), use(3, "셋")]),
    [
      ["기억을 떠올렸어요", ["하나"]],
      ["기억을 떠올렸어요", []],
      ["기억을 떠올렸어요", ["둘", "셋"]],
    ],
  );
});

test("호출 id 가 맞지 않는 기억은 제목 없는 다른 기억 줄에 붙지 않고 맨 끝에 모인다", () => {
  // 첫 줄은 남의 기억을 읽어 목록에 없다. 둘째 기억은 id 가 어느 줄과도 맞지 않는다.
  const items = fromTree(
    tree([
      ...call(1, MEMORY_READ, "call-foreign"),
      ...call(3, MEMORY_READ, "call-own"),
    ]),
  );

  const lines = memoryLines(items, [use(12, "내 기억", ["other-id"])]);
  assert.equal(lines.byItem.size, 0);
  assert.deepEqual(
    lines.orphans.map((entry) => entry.title),
    ["내 기억"],
  );
});

test("같은 호출 id 가 두 줄에 있으면 어느 줄인지 몰라 붙이지 않고 맨 끝에 모은다", () => {
  const items = fromTree(
    tree([...call(1, MEMORY_READ, "0"), ...call(3, MEMORY_READ, "0")]),
  );

  const lines = memoryLines(items, [
    use(1, "하나", ["0"]),
    use(2, "둘", ["0"]),
  ]);
  assert.equal(lines.byItem.size, 0);
  assert.deepEqual(
    lines.orphans.map((entry) => entry.title),
    ["하나", "둘"],
  );
});

test("병렬로 돈 같은 이름의 중계 도구는 호출 id 로 짝지어 실제 도구 이름이 바뀌지 않는다", () => {
  // 검색(A)과 기억 읽기(B)가 함께 시작하고 B 가 먼저 끝난다.
  const items = fromTree(
    tree([
      tool(1, "TOOL_STARTED", "tool_call", { toolCallId: "call-a" }),
      tool(2, "TOOL_STARTED", "tool_call", { toolCallId: "call-b" }),
      tool(3, "TOOL_COMPLETED", "tool_call", {
        toolCallId: "call-b",
        calledToolName: MEMORY_READ,
      }),
      tool(4, "TOOL_COMPLETED", "tool_call", {
        toolCallId: "call-a",
        calledToolName: "web_search",
      }),
    ]),
  );

  assert.deepEqual(titles(items, [use(12, "딸 이름", ["call-b"])]), [
    ["검색했어요", []],
    ["기억을 떠올렸어요", ["딸 이름"]],
  ]);
});

test("호출 id 를 다시 쓰는 서버에서도 다른 도구의 시작과 끝은 서로 짝이 바뀌지 않는다", () => {
  // llama.cpp 처럼 모든 호출 id 가 0 이다. 기억 읽기가 먼저 실패하고 검색이 성공한다.
  const items = fromTree(
    tree([
      tool(1, "TOOL_STARTED", "web_search", { toolCallId: "0" }),
      tool(2, "TOOL_STARTED", MEMORY_READ, { toolCallId: "0" }),
      tool(3, "TOOL_COMPLETED", MEMORY_READ, { toolCallId: "0", failed: true }),
      tool(4, "TOOL_COMPLETED", "web_search", { toolCallId: "0" }),
    ]),
  );

  assert.deepEqual(
    items.map((item) => `${activityLabel(item)}:${item.state}`),
    ["검색했어요:done", "기억을 떠올렸어요:failed"],
  );
});

test("맡긴 도우미가 병렬로 부른 중계 도구도 호출 id 로 짝지어 결과가 다른 줄에 붙지 않는다", () => {
  const root = tree([]).root;
  const helper: ExecutionTreeResponse = {
    truncated: false,
    root: {
      ...root,
      children: [
        {
          ...root,
          executionId: 2,
          delegated: true,
          events: [
            tool(1, "TOOL_STARTED", "tool_call", { toolCallId: "call-a" }),
            tool(2, "TOOL_STARTED", "tool_call", { toolCallId: "call-b" }),
            tool(3, "TOOL_COMPLETED", "tool_call", {
              toolCallId: "call-b",
              calledToolName: MEMORY_READ,
              failed: true,
            }),
            tool(4, "TOOL_COMPLETED", "tool_call", {
              toolCallId: "call-a",
              calledToolName: "web_search",
            }),
          ],
        },
      ],
    },
  };

  const lines = fromTree(helper).filter((item) => item.kind === "tool");
  assert.deepEqual(
    lines.map(
      (item) => `${activityLabel(item)}:${item.state}:${item.toolCallId}`,
    ),
    ["검색했어요:done:call-a", "기억을 떠올렸어요:failed:call-b"],
  );
});

test("같은 호출 id 를 이름 모를 중계 줄과 기억 줄이 함께 쓰면 그 id 로 붙이지 않는다", () => {
  // id 를 다시 쓰는 서버에서는 중계 줄의 실제 이름이 버려져 기억 줄로 세지 않는다.
  const items = fromTree(
    tree([...call(1, MEMORY_READ, "0"), ...call(3, "tool_call", "0")]),
  );

  const lines = memoryLines(items, [use(1, "직접 읽은 기억", ["0"])]);
  assert.equal(lines.byItem.size, 0);
  assert.deepEqual(
    lines.orphans.map((entry) => entry.title),
    ["직접 읽은 기억"],
  );
});

test("기억 줄이 하나도 없으면 붙일 곳 없는 기억으로 남긴다", () => {
  const items = fromTree(tree(call(1, "web_search", "call-a")));

  const lines = memoryLines(items, [use(12, "딸 이름", ["call-z"])]);
  assert.equal(lines.byItem.size, 0);
  assert.deepEqual(
    lines.orphans.map((entry) => entry.title),
    ["딸 이름"],
  );
});

test("중계 도구 줄은 실제로 부른 도구의 문장과 플러그인 이름으로 보인다", () => {
  const items = fromTree(
    tree([
      ...call(1, "tool_call", "call-a", {
        calledToolName: "mcp__mail__read_message",
        connector: { service: "메일", title: "메일 읽기" },
      }),
      ...call(3, "tool_call", "call-b", { calledToolName: MEMORY_READ }),
      ...call(5, "tool_call", "call-c"),
    ]),
  );

  assert.deepEqual(titles(items, [use(12, "딸 이름", ["call-b"])]), [
    ["메일 · 메일 읽기", []],
    ["기억을 떠올렸어요", ["딸 이름"]],
    // plugin 기록이 오지 않은 줄은 예전 문장이다
    ["찾은 도구를 썼어요", []],
  ]);
});
