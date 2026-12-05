import assert from "node:assert/strict";
import test from "node:test";
import {
  looseTaskCards,
  questionTaskCards,
} from "../../src/lib/task-card-slots.ts";

type Card = {
  key: string;
  answerExecutionId: number | null;
  anchorMessageId: number | null;
  active: boolean;
};

const ANSWER: Card = {
  key: "answer",
  answerExecutionId: 3,
  anchorMessageId: null,
  active: true,
};
const SKILL: Card = {
  key: "skill",
  answerExecutionId: null,
  anchorMessageId: 40,
  active: true,
};
const SKILL_DONE: Card = { ...SKILL, key: "skill-done", active: false };
const CARDS = [ANSWER, SKILL, SKILL_DONE];
const active = (card: Card) => card.active;
const keys = (cards: Card[]) => cards.map((card) => card.key);

test("스킬로 맡긴 일 카드는 그 질문 메시지 아래에만 붙는다", () => {
  assert.deepEqual(keys(questionTaskCards(CARDS, 40)), ["skill", "skill-done"]);
  assert.deepEqual(keys(questionTaskCards(CARDS, 41)), []);
});

test("질문이 화면에 있으면 스킬로 맡긴 일 카드는 대화 끝에 겹쳐 보이지 않는다", () => {
  const loose = looseTaskCards(CARDS, new Set([3]), new Set([40]), active);

  assert.deepEqual(keys(loose), []);
});

test("질문이 화면 밖이면 진행 중인 카드만 대화 끝에 남는다", () => {
  const loose = looseTaskCards(CARDS, new Set([3]), new Set(), active);

  assert.deepEqual(keys(loose), ["skill"]);
});

test("답도 질문도 없는 카드는 붙을 곳이 없어 늘 대화 끝에 둔다", () => {
  const orphan: Card = {
    key: "orphan",
    answerExecutionId: null,
    anchorMessageId: null,
    active: false,
  };

  assert.deepEqual(
    keys(looseTaskCards([orphan], new Set(), new Set(), active)),
    ["orphan"],
  );
});

test("맡긴 답의 카드는 그 답이 화면 밖이고 진행 중일 때만 대화 끝에 둔다", () => {
  assert.deepEqual(
    keys(looseTaskCards([ANSWER], new Set(), new Set(), active)),
    ["answer"],
  );
  assert.deepEqual(
    keys(looseTaskCards([ANSWER], new Set([3]), new Set(), active)),
    [],
  );
});
