// 기본 대화 위 막대의 비서 이름이다. 기준은 docs/features/chat/agent-avatar/spec.md 의 DECISION6, DECISION24 와 warm-companion 스펙 REQ9 다.
import assert from "node:assert/strict";
import test from "node:test";
import { chosenAssistantName } from "../../src/lib/assistant-name.ts";

test("이름을 짓기 전(처음 이름 「비서」)이면 앱 이름을 보이도록 이름이 없다", () => {
  assert.equal(chosenAssistantName("비서"), null);
  assert.equal(chosenAssistantName(" 비서 "), null);
  assert.equal(chosenAssistantName(null), null);
  assert.equal(chosenAssistantName(""), null);
});

test("이미 이름을 바꾼 기본 비서는 그 이름을 보인다", () => {
  assert.equal(chosenAssistantName("토리"), "토리");
  assert.equal(chosenAssistantName("브라우저 비서"), "브라우저 비서");
});
