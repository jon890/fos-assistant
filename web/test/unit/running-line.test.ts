import assert from "node:assert/strict";
import { test } from "node:test";
import type {
  ActivityItem,
  ActivityState,
} from "../../src/components/chat/activity/activity-state.ts";
import { runningLine } from "../../src/components/chat/activity/activity-summary.ts";

// 알약과 위 막대 이름 아래 한 줄이 함께 쓰는 지금 하는 일의 글(docs/features/chat/assistant-presence/spec.md 의 REQ2, DECISION16)을 본다.

function item(name: string, extra: Partial<ActivityItem> = {}): ActivityItem {
  return {
    key: `${name}-${Math.random()}`,
    kind: "tool",
    name,
    connector: null,
    detail: null,
    model: null,
    inputTokens: null,
    outputTokens: null,
    durationMs: null,
    state: "running",
    pairKey: null,
    ...extra,
  };
}

function state(
  items: ActivityItem[],
  endedAt: number | null = null,
): ActivityState {
  return { items, startedAt: 0, endedAt };
}

test("검색 도구가 도는 동안은 도는 문장과 검색어가 나오고 걸린 시간은 없다", () => {
  const line = runningLine(
    state([item("web_search", { detail: "내일 날씨" })]),
  );
  assert.deepEqual(line, { label: "검색하고 있어요", target: "내일 날씨" });
});

test("도구가 바뀌면 마지막으로 도는 도구의 문장이 나온다", () => {
  const line = runningLine(
    state([
      item("web_search", { state: "done", detail: "내일 날씨" }),
      item("terminal", { detail: "ls -al" }),
    ]),
  );
  assert.notEqual(line.label, "검색하고 있어요");
  // 사람 말로 쓰이지 않은 도구 인자는 대상으로 보이지 않는다(ADR-038).
  assert.equal(line.target, null);
});

test("비서 안내가 마지막이면 비서 안내 머리말을 붙인다", () => {
  const line = runningLine(
    state([
      item("web_search", { state: "done" }),
      item("날씨를 찾아볼게요", { kind: "interim", state: "done" }),
    ]),
  );
  assert.deepEqual(line, {
    label: "비서 안내: 날씨를 찾아볼게요",
    target: null,
  });
});

test("첫 사건 전에는 준비하고 있어요 다", () => {
  assert.deepEqual(runningLine(state([])), {
    label: "준비하고 있어요",
    target: null,
  });
});

test("끝난 작업 과정에서는 도는 항목을 고르지 않는다", () => {
  assert.deepEqual(
    runningLine(state([item("web_search", { detail: "내일 날씨" })], 10)),
    {
      label: "준비하고 있어요",
      target: null,
    },
  );
});
