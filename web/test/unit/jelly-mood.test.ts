import assert from "node:assert/strict";
import { test } from "node:test";
import type {
  ActivityItem,
  ActivityState,
} from "../../src/components/chat/activity/activity-state.ts";
import {
  autoColor,
  jellyTintClass,
} from "../../packages/shared/src/lib/agent-badge.ts";
import {
  applyDelegatedTool,
  faceLook,
  liveMood,
  resultLook,
  runningMood,
  STILL_FACE,
  taskLook,
  type DelegatedTools,
} from "../../packages/shared/src/lib/jelly-mood.ts";

// 비서 캐릭터의 상태 고르기(docs/features/chat/agent-avatar/spec.md 의 REQ5, REQ6, DECISION5, DECISION14)를 본다.

function item(
  name: string,
  state: ActivityItem["state"] = "running",
  extra: Partial<ActivityItem> = {},
): ActivityItem {
  return {
    key: `${name}-${state}-${Math.random()}`,
    kind: "tool",
    name,
    connector: null,
    detail: null,
    model: null,
    inputTokens: null,
    outputTokens: null,
    durationMs: null,
    state,
    pairKey: null,
    ...extra,
  };
}

function running(...items: ActivityItem[]): {
  sending: boolean;
  activity: ActivityState;
} {
  return { sending: true, activity: { items, startedAt: 0, endedAt: null } };
}

test("답이 돌지 않으면 상태가 없다", () => {
  assert.equal(liveMood({ sending: false, activity: null }), null);
  assert.equal(
    liveMood({
      sending: false,
      activity: running(item("web_search")).activity,
    }),
    null,
  );
  // 끝남 사건 뒤 이력을 다시 읽거나 작업 과정을 비운 뒤 스트림이 늦게 닫히는 동안은 보내는 중이어도 답이 돌지 않는다.
  assert.equal(liveMood({ sending: true, activity: null }), null);
  assert.equal(
    liveMood({
      sending: true,
      activity: { items: [], startedAt: 0, endedAt: 5 },
    }),
    null,
  );
});

test("첫 사건 전과 도는 도구가 없을 때는 생각 중이다", () => {
  assert.equal(
    liveMood({
      sending: true,
      activity: { items: [], startedAt: 0, endedAt: null },
    }),
    "thinking",
  );
  assert.equal(
    liveMood(running(item("비서 안내", "running", { kind: "interim" }))),
    "thinking",
  );
  assert.equal(
    liveMood(
      running(item("browser_page_read", "done"), item("web_search", "failed")),
    ),
    "thinking",
  );
});

test("도구가 돌면 도구 사용이고 플러그인 도구와 도우미도 같다", () => {
  assert.equal(liveMood(running(item("web_search"))), "tool");
  assert.equal(
    liveMood(
      running(
        item("mcp__gmail__search", "running", {
          connector: { service: "Gmail", title: "검색" },
        }),
      ),
    ),
    "tool",
  );
  assert.equal(
    liveMood(running(item("도우미", "running", { kind: "subagent" }))),
    "tool",
  );
  assert.equal(liveMood(running(item("agent_delegate"))), "tool");
});

test("브라우저나 화면 조작 도구가 하나라도 돌면 브라우저 조작이다", () => {
  assert.equal(liveMood(running(item("browser_page_read"))), "browser");
  assert.equal(liveMood(running(item("computer_use"))), "browser");
  assert.equal(
    liveMood(running(item("web_search"), item("browser_page_read"))),
    "browser",
  );
  // 도구 찾기로 부른 브라우저 도구도 실제로 부른 이름으로 본다.
  assert.equal(
    liveMood(
      running(item("tool_call", "running", { calledToolName: "browser_exec" })),
    ),
    "browser",
  );
});

test("되묻는 도구가 돌면 다른 도구와 함께여도 사람을 기다림이다", () => {
  assert.equal(liveMood(running(item("clarify"))), "waiting");
  assert.equal(
    liveMood(running(item("browser_exec"), item("clarify"))),
    "waiting",
  );
});

test("맡긴 실행 안의 도구 줄은 비서의 상태로 보지 않는다", () => {
  assert.equal(
    liveMood(
      running(
        item("browser_page_read", "running", { parent: "41", delegated: true }),
      ),
    ),
    "thinking",
  );
  assert.equal(
    liveMood(
      running(item("agent_delegate", "handed-off", { delegated: true })),
    ),
    "thinking",
  );
  // 맡긴 실행의 도우미 줄은 답이 끝날 때까지 도는 줄로 남는다. 비서가 글을 쓰는 동안은 생각 중이다.
  assert.equal(
    liveMood(
      running(
        item("쇼핑 담당", "running", {
          kind: "subagent",
          delegated: true,
          pairKey: "41",
        }),
      ),
    ),
    "thinking",
  );
});

test("큰 얼굴은 답이 도는 동안 확인할 일과 상관없이 답 자리와 같은 상태로 움직인다", () => {
  // assistant-presence 스펙 DECISION6: 답 자리가 보여도 눈만 깜박이지 않는다.
  assert.deepEqual(faceLook({ live: "browser", needsAction: false }), {
    mood: "browser",
    motion: "loop",
  });
  assert.deepEqual(faceLook({ live: "browser", needsAction: true }), {
    mood: "browser",
    motion: "loop",
  });
  assert.deepEqual(faceLook({ live: "thinking", needsAction: true }), {
    mood: "thinking",
    motion: "loop",
  });
});

test("답이 돌지 않으면 확인할 일이 있을 때만 사람을 기다리고 없으면 멈춘다", () => {
  assert.deepEqual(faceLook({ live: null, needsAction: true }), {
    mood: "waiting",
    motion: "loop",
  });
  assert.deepEqual(faceLook({ live: null, needsAction: false }), STILL_FACE);
  assert.deepEqual(STILL_FACE, { mood: "idle", motion: "still" });
});

// 전문 에이전트 캐릭터(docs/features/chat/agent-avatar/spec.md 의 REQ9, REQ10, DECISION17, DECISION23)를 본다.

test("맡긴 일 카드는 진행 중이면 도는 도구로, 확인 필요면 사람을 기다림으로 되풀이해 움직인다", () => {
  assert.deepEqual(
    taskLook({ state: "RUNNING", running: [], sawActive: true }),
    { mood: "thinking", motion: "loop" },
  );
  assert.deepEqual(
    taskLook({
      state: "RUNNING",
      running: [item("browser_page_read"), item("web_search")],
      sawActive: true,
    }),
    { mood: "browser", motion: "loop" },
  );
  assert.deepEqual(
    taskLook({
      state: "NEEDS_ACTION",
      running: [item("browser_exec")],
      sawActive: true,
    }),
    {
      mood: "waiting",
      motion: "loop",
    },
  );
});

test("끝난 카드는 진행 중을 본 카드만 한 번 움직이고, 그만둔 카드는 멈춘 기본 모습이다", () => {
  assert.deepEqual(
    taskLook({ state: "SUCCEEDED", running: [], sawActive: true }),
    { mood: "done", motion: "once" },
  );
  assert.deepEqual(
    taskLook({ state: "SUCCEEDED", running: [], sawActive: false }),
    { mood: "done", motion: "still" },
  );
  assert.deepEqual(
    taskLook({ state: "FAILED", running: [], sawActive: true }),
    { mood: "failed", motion: "once" },
  );
  assert.deepEqual(
    taskLook({ state: "FAILED", running: [], sawActive: false }),
    { mood: "failed", motion: "still" },
  );
  assert.deepEqual(
    taskLook({
      state: "STOPPED",
      running: [item("web_search")],
      sawActive: true,
    }),
    STILL_FACE,
  ); // 결제를 나중에 하기로 내린 카드는 돌던 도구 줄이 남아도 멈춘 기본 모습이다(payment-handoff 설계 「화면(PR3)」).
  assert.deepEqual(
    taskLook({
      state: "DEFERRED",
      running: [item("browser_exec")],
      sawActive: true,
    }),
    STILL_FACE,
  );
});

test("결과 줄은 사건으로 받은 줄만 한 번 움직이고, 끝남과 실패가 아니면 멈춘 기본 모습이다", () => {
  assert.deepEqual(resultLook({ status: "SUCCEEDED", arrivedLive: true }), {
    mood: "done",
    motion: "once",
  });
  assert.deepEqual(resultLook({ status: "SUCCEEDED", arrivedLive: false }), {
    mood: "done",
    motion: "still",
  });
  assert.deepEqual(resultLook({ status: "FAILED", arrivedLive: true }), {
    mood: "failed",
    motion: "once",
  });
  assert.deepEqual(
    resultLook({ status: "CANCELLED", arrivedLive: true }),
    STILL_FACE,
  );
});

test("도는 줄의 모습은 비서와 같은 순서로 고른다", () => {
  assert.equal(runningMood([item("clarify"), item("browser_exec")]), "waiting");
  assert.equal(runningMood([item("web_search")]), "tool");
  assert.equal(runningMood([]), "thinking");
});

test("맡긴 실행의 도구 사건을 실행 번호마다 모으고 끝 사건이면 같은 이름 줄 하나를 뺀다", () => {
  let state: DelegatedTools = new Map();
  state = applyDelegatedTool(state, {
    executionId: 7,
    toolName: "browser_page_read",
    phase: "started",
  });
  state = applyDelegatedTool(state, {
    executionId: 7,
    toolName: "web_search",
    phase: "started",
  });
  state = applyDelegatedTool(state, {
    executionId: 8,
    toolName: "web_search",
    phase: "started",
  });
  assert.equal(runningMood(state.get(7) ?? []), "browser");
  state = applyDelegatedTool(state, {
    executionId: 7,
    toolName: "browser_page_read",
    phase: "completed",
  });
  assert.deepEqual(
    (state.get(7) ?? []).map((entry) => entry.name),
    ["web_search"],
  );
  assert.equal(state.get(8)?.length, 1);
});

test("짝이 없는 끝 사건과 실행 번호 없는 사건은 버린다", () => {
  const empty: DelegatedTools = new Map();
  assert.equal(
    applyDelegatedTool(empty, {
      executionId: 7,
      toolName: "web_search",
      phase: "completed",
    }),
    empty,
  );
  assert.equal(
    applyDelegatedTool(empty, {
      executionId: null,
      toolName: "web_search",
      phase: "started",
    }),
    empty,
  );
});

test("젤리 색은 이름표와 같이 고른 색, 없으면 code 의 자동 색이다", () => {
  assert.equal(jellyTintClass("ROSE", "shopping"), "jelly-tint-rose");
  assert.equal(
    jellyTintClass(null, "shopping"),
    `jelly-tint-${autoColor("shopping").toLowerCase()}`,
  );
  assert.equal(jellyTintClass("NOPE", null), "jelly-tint-slate");
});
