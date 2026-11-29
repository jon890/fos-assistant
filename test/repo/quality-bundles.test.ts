// 평가 묶음 파일로 옮긴 서비스 개념 문항이 옛 평가 세트와 같은지 본다(docs/features/agent-quality/design.md 의 「묶음 파일」, 스펙 REQ6).
// 옛 평가 세트(test/model-eval/concepts/)를 지우는 PR 이 이 테스트도 함께 지운다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

const REPO_ROOT = join(import.meta.dirname, "../../");

type OldQuestion = { id: string; concept: string; messages: string[]; expect: Record<string, string[]> };
type Turn = { text: string; card?: string; attachment?: string; newConversation?: boolean };
type NewQuestion = { id: string; tag: string; turns: Turn[]; expect: Record<string, unknown> };

function readJson<T>(relative: string): T {
  return JSON.parse(readFileSync(join(REPO_ROOT, relative), "utf8")) as T;
}

test("서비스 개념 묶음은 옛 평가 세트의 문항 id, 글, 기대를 그대로 옮긴다", () => {
  const old = readJson<{ questions: OldQuestion[] }>("test/model-eval/concepts/questions.json").questions;
  const bundle = readJson<{ id: string; questions: NewQuestion[] }>("backend/src/main/resources/quality/bundles/service-concepts.json");

  assert.equal(bundle.id, "service-concepts");
  // 문항 중간에 새 대화를 여는 문항은 옛 평가 세트가 돌리지 못해 묶음에만 둔다
  const carried = bundle.questions.filter((question) => !question.turns.some((turn) => turn.newConversation));
  assert.deepEqual(carried.map((question) => question.id), old.map((question) => question.id));
  for (const [index, question] of carried.entries()) {
    const before = old[index];
    assert.equal(question.tag, before.concept, question.id);
    assert.deepEqual(question.turns.map((turn) => turn.text), before.messages, question.id);
    assert.ok(question.turns.every((turn) => turn.card === undefined && turn.attachment === undefined), question.id);
    assert.deepEqual(question.expect, before.expect, question.id);
  }
});

test("답변 품질 묶음은 옛 질문 세트의 문항 id, 글, 보는 것을 그대로 옮기고 대화를 남긴다", () => {
  const old = readJson<{ questions: { id: string; category: string; messages: string[]; check: string }[] }>("test/model-eval/answer/questions.json").questions;
  const bundle = readJson<{ id: string; pass: { type: string }; questions: (NewQuestion & { keepConversation: boolean })[] }>(
    "backend/src/main/resources/quality/bundles/answer-quality.json",
  );

  assert.equal(bundle.id, "answer-quality");
  assert.equal(bundle.pass.type, "answer-quality", "판정은 평가 실행기의 답변 품질 기준이 한다");
  assert.deepEqual(bundle.questions.map((question) => question.id), old.map((question) => question.id));
  for (const [index, question] of bundle.questions.entries()) {
    assert.equal(question.tag, old[index].category, question.id);
    assert.deepEqual(question.turns.map((turn) => turn.text), old[index].messages, question.id);
    assert.equal(question.expect.check, old[index].check, question.id);
    // 배포 뒤 옛 score-eval 결과와 비교하려고 통과한 문항의 대화도 남긴다. 옛 스크립트를 지우는 PR 이 사람 비교 문항만 남기게 바꾼다
    assert.equal(question.keepConversation, true, question.id);
  }
});

test("어려운 답변 묶음은 채점용 문항 파일과 문항 id, 범주, 글이 같고 밖에서 채점하며 대화를 남긴다", () => {
  const questions = readJson<{ questions: { id: string; category: string; messages: string[] }[] }>("test/model-eval/answer/hard-questions.json").questions;
  const bundle = readJson<{ id: string; pass: { type: string }; questions: (NewQuestion & { keepConversation: boolean })[] }>(
    "backend/src/main/resources/quality/bundles/answer-hard.json",
  );

  assert.equal(bundle.id, "answer-hard");
  assert.equal(bundle.pass.type, "external", "판정은 answer/run.ts score-eval --bundle answer-hard 가 한다");
  assert.deepEqual(bundle.questions.map((question) => question.id), questions.map((question) => question.id));
  for (const [index, question] of bundle.questions.entries()) {
    assert.equal(question.tag, questions[index].category, question.id);
    assert.deepEqual(question.turns.map((turn) => turn.text), questions[index].messages, question.id);
    assert.equal(question.keepConversation, true, question.id);
  }
});

test("새 대화로 묻는 서비스 개념 문항은 첫 차례에 기억시키고 둘째 차례만 새 대화로 보낸다", () => {
  const bundle = readJson<{ questions: NewQuestion[] }>("backend/src/main/resources/quality/bundles/service-concepts.json");
  const fresh = bundle.questions.filter((question) => question.turns.some((turn) => turn.newConversation));

  assert.ok(fresh.length > 0);
  for (const question of fresh) {
    assert.equal(question.turns.length, 2, question.id);
    assert.equal(question.turns[0].newConversation, undefined, question.id);
    assert.equal(question.turns[1].newConversation, true, question.id);
    assert.match(question.turns[0].text, /기억해/, question.id);
  }
});
