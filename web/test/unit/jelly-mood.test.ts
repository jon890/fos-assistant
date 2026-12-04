import assert from "node:assert/strict";
import { test } from "node:test";
import type { ActivityItem, ActivityState } from "../../src/components/chat/activity/activity-state.ts";
import { faceLook, liveMood, STILL_FACE } from "../../src/lib/jelly-mood.ts";

// 비서 캐릭터의 상태 고르기(docs/features/chat/agent-avatar/spec.md 의 REQ5, REQ6, DECISION5, DECISION14)를 본다.

function item(name: string, state: ActivityItem["state"] = "running", extra: Partial<ActivityItem> = {}): ActivityItem {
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

function running(...items: ActivityItem[]): { sending: boolean; activity: ActivityState } {
  return { sending: true, activity: { items, startedAt: 0, endedAt: null } };
}

test("답이 돌지 않으면 상태가 없다", () => {
  assert.equal(liveMood({ sending: false, activity: null }), null);
  assert.equal(liveMood({ sending: false, activity: running(item("web_search")).activity }), null);
  // 끝남 사건 뒤 이력을 다시 읽거나 작업 과정을 비운 뒤 스트림이 늦게 닫히는 동안은 보내는 중이어도 답이 돌지 않는다.
  assert.equal(liveMood({ sending: true, activity: null }), null);
  assert.equal(liveMood({ sending: true, activity: { items: [], startedAt: 0, endedAt: 5 } }), null);
});

test("첫 사건 전과 도는 도구가 없을 때는 생각 중이다", () => {
  assert.equal(liveMood({ sending: true, activity: { items: [], startedAt: 0, endedAt: null } }), "thinking");
  assert.equal(liveMood(running(item("비서 안내", "running", { kind: "interim" }))), "thinking");
  assert.equal(liveMood(running(item("browser_page_read", "done"), item("web_search", "failed"))), "thinking");
});

test("도구가 돌면 도구 사용이고 플러그인 도구와 도우미도 같다", () => {
  assert.equal(liveMood(running(item("web_search"))), "tool");
  assert.equal(liveMood(running(item("mcp__gmail__search", "running", { connector: { service: "Gmail", title: "검색" } }))), "tool");
  assert.equal(liveMood(running(item("도우미", "running", { kind: "subagent" }))), "tool");
  assert.equal(liveMood(running(item("agent_delegate"))), "tool");
});

test("브라우저나 화면 조작 도구가 하나라도 돌면 브라우저 조작이다", () => {
  assert.equal(liveMood(running(item("browser_page_read"))), "browser");
  assert.equal(liveMood(running(item("computer_use"))), "browser");
  assert.equal(liveMood(running(item("web_search"), item("browser_page_read"))), "browser");
  // 도구 찾기로 부른 브라우저 도구도 실제로 부른 이름으로 본다.
  assert.equal(liveMood(running(item("tool_call", "running", { calledToolName: "browser_exec" }))), "browser");
});

test("되묻는 도구가 돌면 다른 도구와 함께여도 사람을 기다림이다", () => {
  assert.equal(liveMood(running(item("clarify"))), "waiting");
  assert.equal(liveMood(running(item("browser_exec"), item("clarify"))), "waiting");
});

test("맡긴 실행 안의 도구 줄은 비서의 상태로 보지 않는다", () => {
  assert.equal(liveMood(running(item("browser_page_read", "running", { parent: "41", delegated: true }))), "thinking");
  assert.equal(liveMood(running(item("agent_delegate", "handed-off", { delegated: true }))), "thinking");
  // 맡긴 실행의 도우미 줄은 답이 끝날 때까지 도는 줄로 남는다. 비서가 글을 쓰는 동안은 생각 중이다.
  assert.equal(liveMood(running(item("쇼핑 담당", "running", { kind: "subagent", delegated: true, pairKey: "41" }))), "thinking");
});

test("얼굴은 답 자리 캐릭터가 보이면 눈만 깜박이고 안 보이면 같은 상태로 움직인다", () => {
  assert.deepEqual(faceLook({ live: "browser", answerVisible: true, needsAction: false }), { mood: "idle", motion: "blink" });
  assert.deepEqual(faceLook({ live: "browser", answerVisible: true, needsAction: true }), { mood: "idle", motion: "blink" });
  assert.deepEqual(faceLook({ live: "browser", answerVisible: false, needsAction: false }), { mood: "browser", motion: "loop" });
  assert.deepEqual(faceLook({ live: "thinking", answerVisible: false, needsAction: true }), { mood: "thinking", motion: "loop" });
});

test("답이 돌지 않으면 확인할 일이 있을 때만 사람을 기다리고 없으면 멈춘다", () => {
  assert.deepEqual(faceLook({ live: null, answerVisible: false, needsAction: true }), { mood: "waiting", motion: "loop" });
  assert.deepEqual(faceLook({ live: null, answerVisible: true, needsAction: false }), STILL_FACE);
  assert.deepEqual(STILL_FACE, { mood: "idle", motion: "still" });
});
