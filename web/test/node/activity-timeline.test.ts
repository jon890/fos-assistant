import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import type { ActivityItem } from "../../src/components/chat/activity/activity-state.ts";
import { loadScreenModule } from "./avatar-sheet.ts";
import { taggedParts, visibleText } from "./screen-html.ts";

/**
 * 끝난 답의 작업 과정 줄을 실행 트리 응답에서 실제 부품으로 그려 본다(docs/features/chat/single-chat-ui/README.md).
 * 패널을 여닫는 것과 다시 읽기는 activity-panel.spec.ts 가 본다.
 */

const WEB = join(import.meta.dirname, "../..");
const ACTIVITY = join(WEB, "src/components/chat/activity");
const { fromTree } = loadScreenModule<{
  fromTree: (tree: unknown, options?: object) => ActivityItem[];
}>(join(ACTIVITY, "activity-state.ts"));
const { ActivityTimeline } = loadScreenModule<{
  ActivityTimeline: ComponentType<{ items: ActivityItem[] }>;
}>(join(ACTIVITY, "activity-timeline.tsx"));
const { ExecutionTree } = loadScreenModule<{
  ExecutionTree: ComponentType<{ tree: unknown; isAdmin: boolean }>;
}>(join(WEB, "packages/shared/src/components/execution/execution-tree.tsx"));

const RAW = '{"output":"terminal-raw-result"}';
const GOAL = "이름 없이 자료를 찾는 하위 에이전트";
const DELEGATE = "mcp__fos__agent_delegate";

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
    durationMs: fields.eventType === "TOOL_COMPLETED" ? 2_100 : null,
    failed: fields.eventType === "TOOL_COMPLETED" ? false : null,
    occurredAt: "2026-09-28T00:00:01Z",
    delegatedAgentName: null,
    ...fields,
  };
}

/** 시작과 끝 사건 한 쌍이다. */
function toolCall(
  sequence: number,
  toolName: string,
  started: string | null,
  completed: string | null,
  delegatedAgentName: string | null = null,
  shownDetail: string | null = null,
) {
  return [
    event(sequence, {
      eventType: "TOOL_STARTED",
      toolName,
      detail: started,
      shownDetail,
      delegatedAgentName,
    }),
    event(sequence + 1, {
      eventType: "TOOL_COMPLETED",
      toolName,
      detail: completed,
      delegatedAgentName,
    }),
  ];
}

function tree(events: unknown[]) {
  return {
    truncated: false,
    root: {
      truncated: false,
      executionId: 960,
      agentCode: "browser",
      agentName: "비서",
      status: "SUCCEEDED",
      model: "example-model",
      inputTokens: 10,
      outputTokens: 20,
      estimatedCostMicros: null,
      latencyMs: 500,
      startedAt: "2026-09-28T00:00:00Z",
      children: [],
      events,
    },
  };
}

/** 대화의 줄마다 여는 태그와 보이는 글이다. */
function lines(events: unknown[], options?: object) {
  const html = renderToStaticMarkup(
    createElement(ActivityTimeline, { items: fromTree(tree(events), options) }),
  );
  return { html, items: taggedParts(html, "activity-item") };
}

/** 완료 사건이 오지 않은 도우미다. 이름이 없고 목표와 모델, 토큰이 있다. */
const LOST_HELPER = [
  event(1, {
    eventType: "SUBAGENT_STARTED",
    hermesSessionId: "child-session",
    detail: GOAL,
    model: "child-model",
    inputTokens: 1_234,
    outputTokens: 5_678,
  }),
];

test("완료 사건이 없는 도우미 줄은 목표와 「결과를 받지 못함」 을 보이고 모델과 토큰은 그리지 않는다", () => {
  const { items } = lines(LOST_HELPER);
  assert.equal(items.length, 1);
  assert.match(items[0].tag, /data-kind="subagent"/);
  assert.match(items[0].tag, /data-state="result-missing"/);
  for (const text of ["도우미", GOAL, "결과를 받지 못함"])
    assert.ok(items[0].text.includes(text), text);
  assert.doesNotMatch(
    items[0].text,
    /child-model|입력 |출력 |1,?234|5,?678|이름 없음/,
  );
});

test("사용자가 중지한 답의 도우미 줄은 결과를 받지 못함이 아니라 중지됨이다", () => {
  const { items } = lines(LOST_HELPER, { cancelled: true });
  assert.match(items[0].tag, /data-state="stopped"/);
  assert.ok(items[0].text.includes(GOAL));
  assert.ok(items[0].text.includes("중지됨"));
  assert.ok(!items[0].text.includes("결과를 받지 못함"));
});

test("패널의 실행 트리도 이름 없는 도우미를 목표로 부른다", () => {
  const text = visibleText(
    renderToStaticMarkup(
      createElement(ExecutionTree, { tree: tree(LOST_HELPER), isAdmin: false }),
    ),
  );
  assert.ok(text.includes(`도우미: ${GOAL}`), text);
  assert.ok(!text.includes("이름 없음"));
});

test("도구 줄은 사람 말만 보이고 원본과 표에 없는 도구의 이름은 글에 없으며, 맡기기 줄은 맡은 에이전트 이름이다", () => {
  const query = "제주 3월 날씨";
  const { html, items } = lines([
    ...toolCall(1, "terminal", "ls-원본-명령", RAW),
    ...toolCall(3, "web_search", query, "검색 결과 원본", null, query),
    ...toolCall(5, "mcp__ledger__query", "select-원본", RAW),
    ...toolCall(7, DELEGATE, null, null, "커리어"),
    ...toolCall(9, "web_search", "가리지 않은 원본 검색", "원본"),
    ...toolCall(11, DELEGATE, null, null),
  ]);
  const of = (tool: string) =>
    items
      .filter(({ tag }) => tag.includes(`data-tool="${tool}"`))
      .map(({ text }) => text);

  assert.equal(of("terminal").length, 1);
  assert.match(of("terminal")[0], /작업을 했어요.*2초/);
  assert.ok(of("web_search")[0].includes(query));
  assert.ok(of("mcp__ledger__query")[0].includes("연결된 서비스를 썼어요"));
  const [named, unnamed] = of(DELEGATE);
  assert.ok(named.includes("커리어에게 맡겼어요"), named);
  assert.ok(unnamed.includes("다른 에이전트에게 맡겼어요"), unnamed);
  assert.doesNotMatch(
    visibleText(html),
    /terminal-raw-result|원본|mcp__ledger__query|example-model/,
  );
  assert.ok(!html.includes('data-testid="activity-raw"'));
});

test("일반 화면의 실행 트리는 도구 원본, 모델, 토큰을 그리지 않고 원본은 관리자 화면만 그린다", () => {
  const events = toolCall(1, "terminal", "ls-원본-명령", RAW);
  const draw = (isAdmin: boolean) =>
    renderToStaticMarkup(
      createElement(ExecutionTree, { tree: tree(events), isAdmin }),
    );
  assert.doesNotMatch(
    draw(false),
    /activity-raw|example-model|terminal-raw-result|ls-원본-명령/,
  );
  assert.match(draw(true), /data-testid="activity-raw"/);
});
