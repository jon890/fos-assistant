import assert from "node:assert/strict";
import test from "node:test";
import {
  activityLabel,
  applyChatEvent,
  emptyActivity,
  failActivity,
  fromTree,
} from "../../src/components/chat/activity/activity-state.ts";
import { heldWaitOf } from "../../src/components/chat/activity/activity-browser-wait.ts";
import {
  activityOutcome,
  activityUses,
} from "../../src/components/chat/activity/activity-summary.ts";
import { formatSeconds } from "../../packages/shared/src/lib/format.ts";
import {
  applyDelegationActivity,
  applyDelegationName,
  routeDelegationActivity,
  takeHeldDelegationActivity,
} from "../../src/components/chat/activity/activity-delegation.ts";
import type { ChatEvent } from "../../src/lib/chat-event.ts";
import type {
  ExecutionEventView,
  ExecutionTreeNode,
  ExecutionTreeResponse,
} from "../../packages/shared/src/components/execution/execution-tree.tsx";

function toolStarted(sequence: number, toolName: string): ExecutionEventView {
  return {
    sequence,
    eventType: "TOOL_STARTED",
    toolName,
    subagentName: null,
    hermesSessionId: null,
    durationMs: null,
    failed: null,
    detail: null,
    model: null,
    inputTokens: null,
    outputTokens: null,
    occurredAt: "2026-09-28T00:00:01Z",
  };
}

function node(
  executionId: number,
  status: string,
  events: ExecutionEventView[],
  children: ExecutionTreeNode[] = [],
): ExecutionTreeNode {
  return {
    truncated: false,
    executionId,
    agentCode: null,
    agentName: `에이전트 ${executionId}`,
    status,
    model: null,
    inputTokens: null,
    outputTokens: null,
    estimatedCostMicros: null,
    latencyMs: null,
    startedAt: "2026-09-28T00:00:00Z",
    events,
    children,
  };
}

/** 루트는 끝났고 자식 노드와 그 안의 도구는 아직 돈다. */
function treeWithRunningChild(): ExecutionTreeResponse {
  return {
    truncated: false,
    root: node(
      1,
      "SUCCEEDED",
      [toolStarted(1, "검색")],
      [node(2, "RUNNING", [toolStarted(2, "읽기")])],
    ),
  };
}

function states(items: ReturnType<typeof fromTree>) {
  return items.map((item) => `${item.kind}:${item.name}:${item.state}`);
}

test("끝난 답의 완료되지 않은 자식은 결과를 받지 못한 것으로 보인다", () => {
  assert.deepEqual(states(fromTree(treeWithRunningChild())), [
    "tool:검색:unfinished",
    "subagent:에이전트 2:result-missing",
    "tool:읽기:unfinished",
  ]);
});

function subagentStarted(): ExecutionEventView {
  return {
    ...toolStarted(1, ""),
    eventType: "SUBAGENT_STARTED",
    toolName: null,
    hermesSessionId: "child-session",
    detail: "자료를 찾는다",
    model: "example-model",
  };
}

test("완료 사건이 없는 자식의 목표를 이름으로 쓰고 토큰과 시간을 비워 둔다", () => {
  const [item] = fromTree({
    truncated: false,
    root: node(1, "SUCCEEDED", [subagentStarted()]),
  });
  assert.equal(item.state, "result-missing");
  assert.equal(item.name, "자료를 찾는다");
  assert.equal(item.inputTokens, null);
  assert.equal(item.outputTokens, null);
  assert.equal(item.durationMs, null);
});

test("사용자가 중지한 답의 완료되지 않은 자식만 중지됨으로 보인다", () => {
  const tree = {
    truncated: false,
    root: node(1, "CANCELLED", [subagentStarted()]),
  };
  assert.equal(fromTree(tree)[0].state, "stopped");
  tree.root.status = "SUCCEEDED";
  assert.equal(fromTree(tree, { cancelled: true })[0].state, "stopped");
});

test("중지 사건과 취소된 자식 실행도 중지됨으로 보인다", () => {
  const tree = {
    truncated: false,
    root: node(1, "SUCCEEDED", [
      subagentStarted(),
      { ...toolStarted(2, ""), eventType: "RUN_CANCELLED" as const },
    ]),
  };
  assert.equal(fromTree(tree)[0].state, "stopped");
  const child = node(2, "CANCELLED", [subagentStarted()]);
  const items = fromTree(
    { truncated: false, root: node(1, "RUNNING", [], [child]) },
    { running: true },
  );
  assert.ok(items.every((item) => item.state === "stopped"));
});

test("완료를 받은 자식은 부모가 중지되어도 완료와 실제 토큰 0을 유지한다", () => {
  const started = subagentStarted();
  const completed = {
    ...started,
    sequence: 2,
    eventType: "SUBAGENT_COMPLETED" as const,
    inputTokens: 0,
    outputTokens: 0,
    durationMs: 1000,
  };
  const [item] = fromTree({
    truncated: false,
    root: node(1, "CANCELLED", [started, completed]),
  });
  assert.equal(item.state, "done");
  assert.equal(item.inputTokens, 0);
  assert.equal(item.outputTokens, 0);
});

test("스트림 종료와 오류는 자식의 결과 누락이고 사용자 중지는 중지됨이다", () => {
  const state = applyChatEvent(emptyActivity(0), {
    type: "subagent",
    phase: "started",
    goal: "자료를 찾는다",
  });
  assert.equal(
    applyChatEvent(state, { type: "done" }).items[0].state,
    "result-missing",
  );
  assert.equal(failActivity(state, 1000).items[0].state, "result-missing");
  assert.equal(
    applyChatEvent(state, { type: "stopped" }).items[0].state,
    "stopped",
  );
});

test("이름이 id 로 채워져 와도 목표가 있으면 목표를 보인다", () => {
  const event = subagentStarted();
  event.subagentName = "sa-1";
  assert.equal(
    fromTree({ truncated: false, root: node(1, "SUCCEEDED", [event]) })[0].name,
    "자료를 찾는다",
  );
});

test("목표가 없으면 이름을 쓰고 둘 다 없으면 도우미다", () => {
  const event = subagentStarted();
  event.subagentName = "조사 담당";
  event.detail = null;
  assert.equal(
    fromTree({ truncated: false, root: node(1, "SUCCEEDED", [event]) })[0].name,
    "조사 담당",
  );
  event.detail = "  ";
  assert.equal(
    fromTree({ truncated: false, root: node(1, "SUCCEEDED", [event]) })[0].name,
    "조사 담당",
  );
  event.subagentName = null;
  event.detail = null;
  assert.equal(
    fromTree({ truncated: false, root: node(1, "SUCCEEDED", [event]) })[0].name,
    "도우미",
  );
});

test("이름이 없으면 긴 목표나 preview를 줄인다", () => {
  const event = subagentStarted();
  event.subagentName = null;
  event.detail = "긴 목표 ".repeat(40);
  const [item] = fromTree({
    truncated: false,
    root: node(1, "SUCCEEDED", [event]),
  });
  assert.ok(item.name.endsWith("…"));
  assert.ok(item.name.length <= 80);
});

test("도는 트리로 읽으면 도는 자식 노드와 도구를 그대로 둔다", () => {
  assert.deepEqual(
    states(fromTree(treeWithRunningChild(), { running: true })),
    ["tool:검색:running", "subagent:에이전트 2:running", "tool:읽기:running"],
  );
});

test("도는 트리로 읽어도 끝난 자식 노드는 끝난 상태로 보인다", () => {
  const tree: ExecutionTreeResponse = {
    truncated: false,
    root: node(
      1,
      "RUNNING",
      [],
      [
        node(2, "SUCCEEDED", [toolStarted(1, "검색")]),
        node(3, "FAILED", [toolStarted(2, "읽기")]),
      ],
    ),
  };
  const items = fromTree(tree, { running: true }).filter(
    (item) => item.kind === "subagent",
  );
  assert.deepEqual(states(items), [
    "subagent:에이전트 2:done",
    "subagent:에이전트 3:failed",
  ]);
});

test("activityLabel 은 같은 도구 항목이 도는 중일 때와 끝났을 때 다른 문장을 낸다", () => {
  const started = applyChatEvent(emptyActivity(0), {
    type: "tool",
    toolName: "terminal",
    phase: "started",
  });
  const running = started.items[0]!;
  const done = applyChatEvent(started, {
    type: "tool",
    toolName: "terminal",
    phase: "completed",
  }).items[0]!;

  assert.equal(running.name, "terminal");
  assert.equal(done.name, "terminal");
  assert.equal(activityLabel(running), "작업하고 있어요");
  assert.equal(activityLabel(done), "작업을 했어요");
});

test("switched 사건은 글이 있든 비었든 대화의 작업 과정에 줄을 만들지 않는다", () => {
  for (const text of [undefined, null, "", "  ", "다른 모델"]) {
    const state = applyChatEvent(emptyActivity(0), { type: "switched", text });

    assert.deepEqual(
      state.items,
      [],
      `text=${JSON.stringify(text)} 인데 줄이 생겼다`,
    );
  }
});

test("실행 트리의 PROVIDER_SWITCHED 사건은 줄을 만들지 않고 같은 실행의 도구 줄은 남는다", () => {
  const switched: ExecutionEventView = {
    ...toolStarted(1, "검색"),
    eventType: "PROVIDER_SWITCHED",
    toolName: null,
    detail: "다른 모델",
  };
  const tree = {
    truncated: false,
    root: node(1, "SUCCEEDED", [switched, toolStarted(2, "검색")]),
  };

  assert.deepEqual(
    fromTree(tree).map((item) => [item.kind, item.name]),
    [["tool", "검색"]],
  );
});

test("흘러온 항목은 도구와 도우미만 쓴 것으로 바뀌고 플러그인 이름을 함께 넘긴다", () => {
  const gmail = { service: "Gmail", title: "메일 읽기" };
  let state = applyChatEvent(emptyActivity(0), {
    type: "interim",
    text: "찾아볼게요",
  });
  state = applyChatEvent(state, {
    type: "tool",
    toolName: "mcp__gmail__get_message",
    connector: gmail,
    phase: "started",
  });
  state = applyChatEvent(state, {
    type: "subagent",
    phase: "started",
    goal: "자료를 찾는다",
  });

  assert.deepEqual(activityUses(state.items), [
    { kind: "TOOL", toolName: "mcp__gmail__get_message", connector: gmail },
    { kind: "SUBAGENT" },
  ]);
  assert.equal(activityLabel(state.items[1]!), "Gmail · 메일 읽기");
});

test("실행 트리의 플러그인 도구도 서비스 이름과 도구 제목으로 보인다", () => {
  const started: ExecutionEventView = {
    ...toolStarted(2, "mcp__gmail__get_message"),
    connector: { service: "Gmail", title: "메일 읽기" },
  };
  const tree = { truncated: false, root: node(1, "SUCCEEDED", [started]) };

  assert.deepEqual(fromTree(tree).map(activityLabel), ["Gmail · 메일 읽기"]);
});

test("흘러온 사건으로 끝난 블록은 중지가 있으면 멈춤, 끝나지 않은 줄이 있으면 실패, 그 밖에는 끝남이다", () => {
  const tool = applyChatEvent(emptyActivity(0), {
    type: "tool",
    toolName: "terminal",
    phase: "started",
  });
  const child = applyChatEvent(emptyActivity(0), {
    type: "subagent",
    phase: "started",
    goal: "자료를 찾는다",
  });
  const finished = applyChatEvent(tool, {
    type: "tool",
    toolName: "terminal",
    phase: "completed",
  });

  assert.equal(
    activityOutcome(applyChatEvent(tool, { type: "stopped" }).items),
    "stopped",
  );
  assert.equal(activityOutcome(failActivity(tool, 1000).items), "failed");
  assert.equal(activityOutcome(failActivity(child, 1000).items), "failed");
  assert.equal(
    activityOutcome(applyChatEvent(finished, { type: "done" }).items),
    "done",
  );
  assert.equal(activityOutcome([]), "done");
});

test("formatSeconds 는 1초가 안 되면 null 이고 그 밖에는 초와 분으로 보인다", () => {
  assert.equal(formatSeconds(0), null);
  assert.equal(formatSeconds(999), null);
  assert.equal(formatSeconds(1_000), "1초");
  assert.equal(formatSeconds(2_100), "2초");
  assert.equal(formatSeconds(72_000), "1분 12초");
});

test("끝 사건의 빈 덧붙임은 시작 사건의 검색어를 지우지 않는다", () => {
  let state = applyChatEvent(emptyActivity(0), {
    type: "tool",
    toolName: "web_search",
    shownDetail: "서울 날씨",
    phase: "started",
  });
  state = applyChatEvent(state, {
    type: "tool",
    toolName: "web_search",
    shownDetail: "",
    phase: "completed",
  });
  assert.equal(state.items[0]!.detail, "서울 날씨");
});

const SHOPPER = {
  code: "shopper",
  name: "쇼핑 담당",
  icon: "🛍️",
  color: "ROSE",
};

function delegatedTool(
  phase: "started" | "completed",
  toolName: string,
  shownDetail: string | null,
): ChatEvent {
  return {
    type: "delegation_activity",
    executionId: 91,
    toolName,
    shownDetail,
    phase,
    durationMs: phase === "completed" ? 300 : null,
    failed: phase === "completed" ? false : null,
    delegation: {
      executionId: 91,
      parentExecutionId: 90,
      status: "RUNNING",
      agent: SHOPPER,
    },
  };
}

test("맡긴 실행의 도구 사건은 맡은 에이전트 도우미 줄 아래에 차례로 들어간다", () => {
  let state = applyChatEvent(emptyActivity(0), {
    type: "tool",
    phase: "started",
    toolName: "agent_delegate",
  });
  state = applyDelegationActivity(
    state,
    delegatedTool("started", "web_search", "운동화"),
  );
  state = applyChatEvent(state, {
    type: "tool",
    phase: "started",
    toolName: "memory_search",
  });
  state = applyDelegationActivity(
    state,
    delegatedTool("completed", "web_search", null),
  );
  state = applyDelegationActivity(
    state,
    delegatedTool("started", "web_extract", "https://example.com"),
  );

  assert.deepEqual(
    state.items.map((item) => [
      item.kind,
      item.name,
      item.state,
      item.parent ?? null,
    ]),
    [
      ["tool", "agent_delegate", "running", null],
      ["subagent", "쇼핑 담당", "running", null],
      ["tool", "web_search", "done", "91"],
      ["tool", "web_extract", "running", "91"],
      ["tool", "memory_search", "running", null],
    ],
  );
  assert.equal(state.items[2].detail, "운동화");
});

test("답이 끝날 때 아직 도는 맡긴 실행은 맡겨 둠이고 답은 실패로 보이지 않는다", () => {
  let state = applyDelegationActivity(
    emptyActivity(0),
    delegatedTool("started", "web_search", "운동화"),
  );
  state = applyChatEvent(state, { type: "done" });

  assert.deepEqual(
    state.items.map((item) => item.state),
    ["handed-off", "handed-off"],
  );
  assert.equal(activityOutcome(state.items), "done");
});

test("Hermes 내장 도우미는 지금처럼 결과를 받지 못함이다", () => {
  let state = applyChatEvent(emptyActivity(0), {
    type: "subagent",
    phase: "started",
    subagentId: "s1",
    goal: "조사",
  });
  state = failActivity(state, 1);

  assert.equal(state.items[0].state, "result-missing");
  assert.equal(activityOutcome(state.items), "failed");
});

test("끝난 답을 트리로 그리면 도는 맡긴 자식은 맡겨 둠, 끝난 맡긴 자식은 그 도구 줄과 함께 끝남이다", () => {
  const running = {
    ...node(2, "RUNNING", [toolStarted(2, "web_search")]),
    delegated: true,
  };
  const ended = {
    ...node(3, "SUCCEEDED", [toolStarted(3, "web_extract")]),
    delegated: true,
  };
  const items = fromTree({
    truncated: false,
    root: node(1, "SUCCEEDED", [], [running, ended]),
  });

  assert.deepEqual(
    items.map((item) => [item.kind, item.state]),
    [
      ["subagent", "handed-off"],
      ["tool", "handed-off"],
      ["subagent", "done"],
      ["tool", "unfinished"],
    ],
  );
  assert.equal(activityOutcome(items.slice(0, 2)), "done");
});

test("답이 끝난 뒤에 온 맡긴 도구 사건은 버린다", () => {
  const ended = applyChatEvent(emptyActivity(0), { type: "done" });
  assert.equal(
    applyDelegationActivity(
      ended,
      delegatedTool("started", "web_search", "운동화"),
    ),
    ended,
  );
});

function toolCompleted(sequence: number, toolName: string): ExecutionEventView {
  return {
    ...toolStarted(sequence, toolName),
    eventType: "TOOL_COMPLETED",
    durationMs: 300,
    failed: false,
  };
}

test("트리로 그릴 때 맡긴 실행의 도구는 그 도우미 아래에 두고 부모의 같은 이름 도구를 끝내지 않는다", () => {
  const child = {
    ...node(2, "SUCCEEDED", [
      toolStarted(1, "web_search"),
      toolCompleted(2, "web_search"),
    ]),
    delegated: true,
  };
  const items = fromTree(
    {
      truncated: false,
      root: node(1, "RUNNING", [toolStarted(1, "web_search")], [child]),
    },
    { running: true },
  );

  assert.deepEqual(
    items.map((item) => [
      item.kind,
      item.name,
      item.state,
      item.parent ?? null,
    ]),
    [
      ["tool", "web_search", "running", null],
      ["subagent", "에이전트 2", "done", null],
      ["tool", "web_search", "done", "2"],
    ],
  );
});

test("실행 번호가 정해지기 전에 온 맡긴 도구 사건은 붙잡았다가 그 답의 것만 꺼내고 다른 답의 것은 버린다", () => {
  const held: ChatEvent[] = [];
  const mine = delegatedTool("started", "web_search", "운동화");
  const older = {
    ...mine,
    delegation: { ...mine.delegation!, parentExecutionId: 77 },
  };

  assert.equal(routeDelegationActivity(held, null, mine), null);
  assert.equal(routeDelegationActivity(held, null, older), null);
  assert.deepEqual(takeHeldDelegationActivity(held, 90), [mine]);
  assert.equal(held.length, 0);
  assert.equal(routeDelegationActivity(held, 90, older), null);
  assert.equal(routeDelegationActivity(held, 90, mine), mine);
});

test("도는 답의 맡긴 줄이 오면 지금 도는 이름 없는 맡기기 도구 줄 하나에 그 에이전트 이름이 붙고, 끝난 뒤에도 남는다", () => {
  const started: ChatEvent = {
    type: "tool",
    toolName: "mcp__fos__agent_delegate",
    phase: "started",
  };
  const completed: ChatEvent = { ...started, phase: "completed" };
  let state = applyChatEvent(emptyActivity(0), started);
  assert.equal(
    activityLabel(state.items[0]!),
    "다른 에이전트에게 맡기고 있어요",
  );

  state = applyDelegationName(state, "커리어");
  assert.equal(activityLabel(state.items[0]!), "커리어에게 맡기고 있어요");
  state = applyChatEvent(state, completed);
  assert.equal(activityLabel(state.items[0]!), "커리어에게 맡겼어요");
  // 이름 없는 도는 줄이 없거나 이름이 비면 그대로다.
  assert.equal(applyDelegationName(state, "또 다른"), state);
  assert.equal(applyDelegationName(emptyActivity(0), null).items.length, 0);
});

test("앞 맡기기가 거절돼 끝난 뒤 다음 맡기기의 줄이 오면 도는 다음 줄에만 이름이 붙는다", () => {
  const started: ChatEvent = {
    type: "tool",
    toolName: "mcp__fos__agent_delegate",
    phase: "started",
  };
  let state = applyChatEvent(emptyActivity(0), started);
  state = applyChatEvent(state, {
    ...started,
    phase: "completed",
    failed: true,
  });
  state = applyChatEvent(state, started);

  state = applyDelegationName(state, "커리어");

  assert.deepEqual(state.items.map(activityLabel), [
    "다른 에이전트에게 맡겼어요",
    "커리어에게 맡기고 있어요",
  ]);
});

test("맡기기 줄이 동시에 둘 이상 돌면 어느 쪽인지 몰라 이름을 붙이지 않는다", () => {
  const started: ChatEvent = {
    type: "tool",
    toolName: "mcp__fos__agent_delegate",
    phase: "started",
  };
  const state = applyChatEvent(
    applyChatEvent(emptyActivity(0), started),
    started,
  );

  assert.equal(applyDelegationName(state, "커리어"), state);
});

test("실행 트리의 맡기기 도구 사건은 Control Plane 이 정한 맡은 에이전트 이름으로 보인다", () => {
  const started = {
    ...toolStarted(1, "mcp__fos__agent_delegate"),
    delegatedAgentName: "커리어",
  };
  const completed = {
    ...started,
    sequence: 2,
    eventType: "TOOL_COMPLETED" as const,
  };
  const items = fromTree({
    truncated: false,
    root: node(1, "SUCCEEDED", [started, completed]),
  });
  assert.deepEqual(items.map(activityLabel), ["커리어에게 맡겼어요"]);
});

test("맡은 에이전트가 다시 맡긴 지난 도구 줄도 Control Plane 이 정한 이름으로 보인다", () => {
  const started = {
    ...toolStarted(2, "mcp__fos__agent_delegate"),
    delegatedAgentName: "리서치",
  };
  const completed = {
    ...started,
    sequence: 3,
    eventType: "TOOL_COMPLETED" as const,
  };
  const child = {
    ...node(2, "SUCCEEDED", [started, completed]),
    delegated: true,
  };
  const items = fromTree({
    truncated: false,
    root: node(1, "SUCCEEDED", [], [child]),
  });
  assert.deepEqual(items.map(activityLabel), [
    "에이전트 2",
    "리서치에게 맡겼어요",
  ]);
});

test("막힌 도구의 끝 사건은 흐를 때도 실행 트리로 다시 열 때도 실패와 다른 막힘 줄로 보인다", () => {
  let state = applyChatEvent(emptyActivity(0), {
    type: "tool",
    phase: "started",
    toolName: "mcp_naver_shopping_prepare_checkout",
  });
  state = applyChatEvent(state, {
    type: "tool",
    phase: "completed",
    toolName: "mcp_naver_shopping_prepare_checkout",
    failed: true,
    code: "blocked",
  });
  state = applyChatEvent(state, {
    type: "tool",
    phase: "started",
    toolName: "terminal",
  });
  state = applyChatEvent(state, {
    type: "tool",
    phase: "completed",
    toolName: "terminal",
    failed: true,
  });
  assert.deepEqual(
    state.items.map((item) => item.state),
    ["blocked", "failed"],
  );
  assert.equal(activityOutcome(state.items), "done");

  const blocked: ExecutionEventView = {
    ...toolStarted(2, "mcp_naver_shopping_prepare_checkout"),
    eventType: "TOOL_COMPLETED",
    failed: true,
    blocked: true,
  };
  const failed: ExecutionEventView = {
    ...toolStarted(4, "terminal"),
    eventType: "TOOL_COMPLETED",
    failed: true,
  };
  const items = fromTree({
    truncated: false,
    root: node(1, "SUCCEEDED", [
      toolStarted(1, "mcp_naver_shopping_prepare_checkout"),
      blocked,
      toolStarted(3, "terminal"),
      failed,
    ]),
  });
  assert.deepEqual(
    items.map((item) => item.state),
    ["blocked", "failed"],
  );
});

test("맡긴 실행에서 막힌 도구도 도우미 줄 아래에 막힘 줄로 보인다", () => {
  let state = applyDelegationActivity(
    emptyActivity(0),
    delegatedTool("started", "mcp_naver_shopping_prepare_checkout", null),
  );
  state = applyDelegationActivity(state, {
    ...delegatedTool("completed", "mcp_naver_shopping_prepare_checkout", null),
    failed: true,
    code: "blocked",
  });
  assert.equal(
    state.items.find((item) => item.kind === "tool")?.state,
    "blocked",
  );
});

test("답 중 글 판단 줄은 도우미가 아니라 대화의 작업 과정에 넣지 않는다(mid-turn-message 설계)", () => {
  const judged: ExecutionEventView = {
    ...toolStarted(5, "x"),
    eventType: "INTENT_JUDGED",
    toolName: null,
    detail: JSON.stringify({ intent: "new", applied: "LATER", elapsedMs: 800 }),
  };
  const tree: ExecutionTreeResponse = {
    truncated: false,
    root: node(
      1,
      "SUCCEEDED",
      [toolStarted(1, "검색")],
      [node(3, "SUCCEEDED", [judged])],
    ),
  };
  assert.deepEqual(states(fromTree(tree)), ["tool:검색:unfinished"]);
});

test("다른 작업이 확인을 기다리며 브라우저를 붙잡아 기다리는 줄이 마지막이면 그 대화를 알려 주고, 열 수 없는 대화면 대화가 비어 있다", () => {
  const wait = "mcp__fos__browser_turn_wait";
  const chat = "0190f5b4-0000-7000-8000-0000000000aa";
  let state = applyChatEvent(emptyActivity(0), {
    type: "tool",
    toolName: wait,
    phase: "started",
  });
  state = applyChatEvent(state, {
    type: "tool",
    toolName: wait,
    phase: "completed",
    detailKind: "browser_held",
    detailConversationId: chat,
    detailConversationTitle: "합성 제목",
  });

  assert.deepEqual(heldWaitOf(state.items), {
    key: state.items[0]!.key,
    conversationId: chat,
    title: "합성 제목",
  });

  const next = applyChatEvent(state, {
    type: "tool",
    toolName: "mcp__fos__browser_page_read",
    phase: "started",
  });
  assert.equal(heldWaitOf(next.items), null);

  let hidden = applyChatEvent(emptyActivity(0), {
    type: "tool",
    toolName: wait,
    phase: "started",
  });
  hidden = applyChatEvent(hidden, {
    type: "tool",
    toolName: wait,
    phase: "completed",
    detailKind: "browser_held",
  });
  assert.deepEqual(heldWaitOf(hidden.items), {
    key: hidden.items[0]!.key,
    conversationId: null,
    title: null,
  });
});

test("새 브라우저 기다림은 이전 자리의 제목을 재사용하지 않고 링크 없는 제목도 버린다", () => {
  const toolName = "mcp__fos__browser_turn_wait";
  const complete = (
    state: ReturnType<typeof emptyActivity>,
    conversationId: string | null,
    title?: string,
  ) =>
    applyChatEvent(
      applyChatEvent(state, { type: "tool", toolName, phase: "started" }),
      {
        type: "tool",
        toolName,
        phase: "completed",
        detailKind: "browser_held",
        detailConversationId: conversationId,
        detailConversationTitle: title,
      },
    );
  let state = complete(emptyActivity(0), "own-a", "합성 A");
  assert.equal(heldWaitOf(state.items)?.title, "합성 A");
  state = complete(state, "own-b");
  assert.equal(heldWaitOf(state.items)?.conversationId, "own-b");
  assert.equal(heldWaitOf(state.items)?.title, null);
  state = complete(state, null, "숨겨진 합성 제목");
  assert.equal(heldWaitOf(state.items)?.title, null);
  state = applyChatEvent(state, {
    type: "tool",
    toolName: "browser_page_read",
    phase: "started",
  });
  assert.equal(heldWaitOf(state.items), null);
});
