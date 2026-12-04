import assert from "node:assert/strict";
import { test } from "node:test";
import { assistantNameOf, subjectOf, type AgentView } from "../../src/lib/agent.ts";

/** 기본 비서에게 지은 이름과 기다림 글의 조사를 본다(docs/features/chat/agent-avatar/spec.md 의 REQ2, DECISION12, DECISION21). */

function agent(name: string, primary: boolean): AgentView {
  return {
    code: name,
    name,
    visibility: "PRIVATE",
    acceptsAttachments: true,
    editable: true,
    ownedByMe: true,
    primary,
  };
}

test("기본 비서의 이름이 기본 이름이 아니면 지은 이름이다", () => {
  assert.equal(assistantNameOf([agent("쇼핑 담당", false), agent("토리", true)]), "토리");
});

test("기본 이름이거나 기본 비서가 없으면 지은 이름이 없다", () => {
  assert.equal(assistantNameOf([agent("비서", true)]), null);
  assert.equal(assistantNameOf([agent("쇼핑 담당", false)]), null);
  assert.equal(assistantNameOf([]), null);
});

test("받침 있는 한글 끝 글자에는 「이」, 그 밖에는 「가」 를 붙인다", () => {
  assert.equal(subjectOf("토리"), "토리가");
  assert.equal(subjectOf("하늘"), "하늘이");
  assert.equal(subjectOf("비서"), "비서가");
  assert.equal(subjectOf("Bot"), "Bot가");
  assert.equal(subjectOf("R2"), "R2가");
});
