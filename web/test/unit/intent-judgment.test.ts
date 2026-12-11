import assert from "node:assert/strict";
import test from "node:test";
import {
  intentJudgmentLine,
  isIntentJudgeNode,
  isUnrecordedAgentlessChild,
} from "../../packages/shared/src/lib/intent-judgment.ts";

const line = (detail: object) => intentJudgmentLine(JSON.stringify(detail));

test("판단 결과와 실제로 한 것을 한 줄로 보인다(mid-turn-message 스펙 REQ9)", () => {
  assert.equal(
    line({
      intent: "steer",
      ambiguous: false,
      applied: "STEER",
      elapsedMs: 1200,
    }),
    "판단: 방향 바꾸기, 지금 답에 넣음 · 1.2초",
  );
  assert.equal(
    line({ intent: "new", applied: "LATER", elapsedMs: 800 }),
    "판단: 새 요청, 답이 끝나면 함 · 800ms",
  );
  assert.equal(
    line({
      intent: "stop",
      target: "answer",
      followUp: true,
      applied: "STOP_ANSWER",
    }),
    "판단: 중지(지금 답, 이어서 할 요청 있음), 지금 답을 멈춤",
  );
  assert.equal(
    line({
      intent: "stop",
      target: "work",
      card: "work:12",
      applied: "STOP_WORK",
    }),
    "판단: 중지(맡긴 일), 맡긴 일을 멈춤",
  );
  assert.equal(
    line({ intent: "new", ambiguous: true, applied: "STEER" }),
    "판단: 새 요청, 애매함, 지금 답에 넣음",
  );
});

test("판단이 실패하면 사유를 보이고, 반영을 버린 판단은 「반영하지 않음」 이다", () => {
  assert.equal(
    line({
      intent: null,
      failure: "TIMEOUT",
      applied: "STEER",
      elapsedMs: 10000,
    }),
    "판단: 판단 실패(TIMEOUT), 지금 답에 넣음 · 10.0초",
  );
  assert.equal(
    line({
      intent: "stop",
      target: "answer",
      failure: "STOP_FAILED",
      applied: "STEER",
    }),
    "판단: 중지(지금 답), STOP_FAILED, 지금 답에 넣음",
  );
  assert.equal(
    line({ intent: "steer", applied: null }),
    "판단: 방향 바꾸기, 반영하지 않음",
  );
});

test("판단 기록을 읽지 못하면 원문 없이 그렇다고만 보인다", () => {
  assert.equal(intentJudgmentLine("{"), "판단 기록을 읽지 못함");
  assert.equal(intentJudgmentLine(null), "판단 기록을 읽지 못함");
});

test("판단 사건이 있는 노드를 판단 노드로 알아본다", () => {
  const event = {
    sequence: 0,
    eventType: "INTENT_JUDGED" as const,
    toolName: null,
    subagentName: null,
    hermesSessionId: null,
    durationMs: null,
    failed: null,
    detail: "{}",
    model: null,
    inputTokens: null,
    outputTokens: null,
    occurredAt: "2026-12-08T00:00:00Z",
  };
  assert.equal(isIntentJudgeNode({ events: [event] }), true);
  assert.equal(isIntentJudgeNode({ events: [] }), false);
});

test("판단 결과를 적기 전의 판단 실행처럼 에이전트도 사건도 없는 자식만 사용자 화면에서 숨길 노드로 본다", () => {
  const blank = { agentCode: null, agentName: null, events: [], children: [] };
  assert.equal(isUnrecordedAgentlessChild(blank), true);
  assert.equal(
    isUnrecordedAgentlessChild({ ...blank, agentName: "쇼핑" }),
    false,
  );
  assert.equal(isUnrecordedAgentlessChild({ ...blank, events: [{}] }), false);
  assert.equal(isUnrecordedAgentlessChild({ ...blank, children: [{}] }), false);
});
