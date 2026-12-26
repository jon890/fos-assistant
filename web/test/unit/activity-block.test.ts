import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import type {
  ActivityItem,
  ActivityState,
} from "../../src/components/chat/activity/activity-state.ts";
import type { ActivitySummary, ChatEvent } from "../../src/lib/chat-event.ts";
import { loadScreenModule } from "../node/avatar-sheet.ts";

/**
 * 작업 과정 블록의 글을 실제 부품으로 그려 본다(docs/features/chat/single-chat-ui/README.md).
 * 자리와 높이, 펼치기와 다시 읽기는 flow-progress.spec.ts 가 본다.
 */

const ACTIVITY = join(
  import.meta.dirname,
  "../../src/components/chat/activity",
);
const { ActivityBlock } = loadScreenModule<{
  ActivityBlock: ComponentType<Record<string, unknown>>;
}>(join(ACTIVITY, "activity-block.tsx"));
const { ActivityTimeline } = loadScreenModule<{
  ActivityTimeline: ComponentType<{ items: ActivityItem[] }>;
}>(join(ACTIVITY, "activity-timeline.tsx"));
const { ActivityTimelineItem } = loadScreenModule<{
  ActivityTimelineItem: ComponentType<Record<string, unknown>>;
}>(join(ACTIVITY, "activity-timeline-item.tsx"));
const { applyChatEvent, emptyActivity, failActivity, fromTree } =
  loadScreenModule<{
    applyChatEvent: (state: ActivityState, event: ChatEvent) => ActivityState;
    emptyActivity: (startedAt: number) => ActivityState;
    failActivity: (state: ActivityState, endedAt: number) => ActivityState;
    fromTree: (tree: unknown) => ActivityItem[];
  }>(join(ACTIVITY, "activity-state.ts"));
const { finishedActivityTitle } = loadScreenModule<{
  finishedActivityTitle: (input: Record<string, unknown>) => string;
}>(join(ACTIVITY, "activity-group.ts"));

/** 화면에 보이는 글이다 */
function textOf(html: string): string {
  return html
    .replace(/<[^>]*>/g, " ")
    .replace(/\s+/g, " ")
    .trim();
}

/** 저장된 답의 요약이다. 도구 둘과 도우미 하나를 썼다 */
function saved(durationMs: number) {
  const summary = {
    durationMs,
    uses: [
      { kind: "TOOL", toolName: "fake-tool" },
      { kind: "TOOL", toolName: "fake-reader" },
      { kind: "SUBAGENT" },
    ],
  } as unknown as ActivitySummary;
  const html = renderToStaticMarkup(
    createElement(ActivityBlock, {
      mode: "saved",
      summary,
      executionId: 7,
      onOpenPanel() {},
    }),
  );
  return { html, text: textOf(html) };
}

function event(sequence: number, fields: Record<string, unknown>) {
  return {
    sequence,
    toolName: null,
    subagentName: null,
    hermesSessionId: null,
    detail: null,
    model: null,
    inputTokens: null,
    outputTokens: null,
    durationMs: null,
    failed: null,
    occurredAt: "2026-12-26T00:00:01Z",
    delegatedAgentName: null,
    ...fields,
  };
}

function root(events: unknown[], children: unknown[] = []) {
  return {
    truncated: false,
    executionId: 7,
    agentCode: "browser",
    agentName: "비서",
    status: "SUCCEEDED",
    model: "example-model",
    inputTokens: 10,
    outputTokens: 20,
    estimatedCostMicros: null,
    latencyMs: 500,
    startedAt: "2026-12-26T00:00:00Z",
    events,
    children,
  };
}

const TOOLS = [
  event(1, { eventType: "TOOL_STARTED", toolName: "fake-tool" }),
  event(2, {
    eventType: "TOOL_COMPLETED",
    toolName: "fake-tool",
    durationMs: 100,
    failed: true,
  }),
  event(3, { eventType: "TOOL_STARTED", toolName: "fake-reader" }),
  event(4, {
    eventType: "TOOL_COMPLETED",
    toolName: "fake-reader",
    durationMs: 250,
    failed: false,
  }),
];

function helper(
  sequence: number,
  eventType: string,
  name: "first" | "second",
  durationMs: number | null = null,
) {
  return event(sequence, {
    eventType,
    hermesSessionId: `child-${name}`,
    detail: name === "first" ? "첫째 조사" : "둘째 조사",
    model: `model-${name}`,
    inputTokens: durationMs === null ? null : name === "first" ? 100 : 200,
    outputTokens: durationMs === null ? null : 10,
    durationMs,
    failed: durationMs === null ? null : false,
  });
}

test("접힌 저장된 블록은 걸린 시간과 종류 이름만 적고, 1초가 안 되는 시간은 줄도 글도 그리지 않는다", () => {
  const long = saved(72_000);
  assert.match(
    long.text,
    /^작업 과정: 1분 12초 동안 작업했어요 · 그 밖의 도구 · 도우미/,
  );
  assert.ok(long.text.includes("걸린 시간 1분 12초"));
  assert.match(long.html, /aria-expanded="false"/);
  assert.ok(long.text.endsWith("자세히 보기"));

  const short = saved(999);
  assert.match(short.text, /^작업 과정: 작업했어요 · 그 밖의 도구 · 도우미/);
  assert.ok(!short.html.includes('data-testid="activity-duration"'));
  for (const { text } of [long, short])
    assert.doesNotMatch(text, /도구 [0-9]|입력 |출력 |하위 에이전트/);
});

test("병렬 도우미가 거꾸로 끝나도 줄마다 제 시간이 붙고 모델과 토큰은 그리지 않는다", () => {
  const items = fromTree({
    truncated: false,
    root: root([
      ...TOOLS,
      helper(5, "SUBAGENT_STARTED", "first"),
      helper(6, "SUBAGENT_STARTED", "second"),
      helper(7, "SUBAGENT_COMPLETED", "second", 2_000),
      helper(8, "SUBAGENT_COMPLETED", "first", 1_000),
    ]),
  });
  const rows = items
    .filter((item) => item.kind === "subagent")
    .map((item) =>
      textOf(
        renderToStaticMarkup(
          createElement(ActivityTimelineItem, { item, giveBack: false }),
        ),
      ),
    );
  assert.deepEqual(rows, [
    "끝남 도우미 첫째 조사 1초",
    "끝남 도우미 둘째 조사 2초",
  ]);

  const html = renderToStaticMarkup(createElement(ActivityTimeline, { items }));
  assert.ok(textOf(html).includes("일 2개를 맡겼어요"));
  assert.equal(html.match(/data-kind="tool" data-state="failed"/g)?.length, 1);
  assert.doesNotMatch(textOf(html), /model-|입력|출력|100|200/);
});

test("사건 없는 자식은 줄에서 빼고 펼친 머리도 그 자식을 세지 않는다", () => {
  const items = fromTree({
    truncated: false,
    root: root(
      [
        ...TOOLS,
        helper(5, "SUBAGENT_STARTED", "first"),
        helper(6, "SUBAGENT_COMPLETED", "first", 1_000),
      ],
      [{ ...root([]), executionId: -1 }],
    ),
  });
  assert.equal(items.filter((item) => item.kind === "subagent").length, 1);
  assert.equal(
    finishedActivityTitle({ items, uses: [], outcome: "done", duration: null }),
    "작업했어요 · 다른 작업 2 · 도우미 · 1곳 실패",
  );
});

test("연결이 끊긴 블록은 끝까지 하지 못한 것으로 멈추고 도우미의 결과 누락과 실패한 도구를 보인다", (t) => {
  const events = [
    { type: "tool", phase: "started", toolName: "실패 도구" },
    { type: "tool", phase: "completed", toolName: "실패 도구", failed: true },
    {
      type: "subagent",
      phase: "started",
      goal: "끝나지 않은 조사",
      subagentId: "pending",
      model: "숨길 모델",
    },
  ] as unknown as ChatEvent[];
  const state = failActivity(
    events.reduce(applyChatEvent, emptyActivity(1_000)),
    4_000,
  );
  const draw = () =>
    renderToStaticMarkup(
      createElement(ActivityBlock, {
        mode: "live",
        state,
        expanded: true,
        onExpandedChange() {},
      }),
    );
  t.mock.timers.enable({ apis: ["Date"], now: 5_000 });
  const html = draw();
  const text = textOf(html);
  assert.ok(text.startsWith("작업 과정: 3초 동안 끝까지 하지 못했어요"), text);
  assert.match(html, /data-kind="tool" data-state="failed"/);
  assert.match(html, /data-kind="subagent" data-state="result-missing"/);
  assert.match(text, /끝나지 않은 조사 결과를 받지 못함/);
  assert.doesNotMatch(text, /숨길 모델|입력 |출력 /);

  t.mock.timers.setTime(65_000);
  assert.equal(draw(), html, "끝난 뒤에는 시각이 흘러도 글이 같다");
});
