import assert from "node:assert/strict";
import test from "node:test";
import { looseInOrder } from "../../src/lib/card-list.ts";
import {
  endedTaskPlaces,
  flowTaskCards,
  looseTaskCards,
  looseTaskOrder,
  questionTaskCards,
  shownAnchors,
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
const NONE = new Set<Card>();
const keys = (cards: Card[]) => cards.map((card) => card.key);

test("스킬로 맡긴 일 카드는 그 질문 메시지 아래에만 붙는다", () => {
  assert.deepEqual(keys(questionTaskCards(CARDS, 40)), ["skill", "skill-done"]);
  assert.deepEqual(keys(questionTaskCards(CARDS, 41)), []);
});

test("질문이 화면에 있으면 스킬로 맡긴 일 카드는 대화 끝에 겹쳐 보이지 않는다", () => {
  const loose = looseTaskCards(
    CARDS,
    new Set([3]),
    new Set([40]),
    active,
    NONE,
  );

  assert.deepEqual(keys(loose), []);
});

test("질문이 화면 밖이면 진행 중인 카드만 대화 끝에 남는다", () => {
  const loose = looseTaskCards(CARDS, new Set([3]), new Set(), active, NONE);

  assert.deepEqual(keys(loose), ["skill"]);
});

type Orphan = Card & {
  resultMessageId: number | null;
  resultExecutionId: number | null;
  movedAfterMessageId: number | null;
};

/** 예약 작업이나 아침 브리핑이 맡긴 일의 카드다. 맡긴 답도 질문도 없다. */
function orphan(fields: Partial<Orphan> = {}): Orphan {
  return {
    key: "orphan",
    answerExecutionId: null,
    anchorMessageId: null,
    active: false,
    resultMessageId: null,
    resultExecutionId: null,
    movedAfterMessageId: null,
    ...fields,
  };
}

const TURNS = [
  { id: 50, role: "ASSISTANT", executionId: 5 },
  { id: 51, role: "SYSTEM", executionId: null },
  { id: 52, role: "ASSISTANT", executionId: 6 },
  { id: 53, role: "USER", executionId: null },
];
const lines = (turns: typeof TURNS) => turns.map((turn) => ({ turn }));

/** 카드 하나의 자리다. 답 아래면 `answer:`, 메시지 아래면 `message:`, 그 밖은 대화 끝이나 그리지 않음이다. */
function placeOf(card: Orphan, turns = TURNS, visible = turns, live = [6]) {
  const places = endedTaskPlaces(
    [card],
    turns,
    lines(visible),
    new Set(live),
    (it) => !it.active,
  );
  const [answer] = places.byAnswer.keys();
  const [message] = places.byMessage.keys();
  if (answer !== undefined) return `answer:${answer}`;
  if (message !== undefined) return `message:${message}`;
  const loose = looseTaskCards(
    [card],
    new Set(),
    new Set(),
    active,
    places.settled,
  );
  return loose.length > 0 ? "끝" : "그리지 않음";
}

test("답도 질문도 없는 카드는 끝나지 않은 동안 결과 칸이 있어도 대화 끝에 둔다", () => {
  assert.equal(placeOf(orphan({ active: true })), "끝");
  assert.equal(placeOf(orphan({ active: true, resultExecutionId: 6 })), "끝");
});

test("답도 질문도 없는 끝난 카드는 결과 답 아래에 두고, 결과 답이 화면에 없으면 대화 끝에도 그리지 않는다", () => {
  assert.equal(placeOf(orphan({ resultExecutionId: 6 })), "answer:6");
  assert.equal(placeOf(orphan({ resultMessageId: 51 })), "message:51");
  assert.equal(placeOf(orphan({ resultExecutionId: 99 })), "그리지 않음");
  assert.equal(placeOf(orphan({ resultMessageId: 9 })), "그리지 않음");
  // 결과 답이 없을 때만 쓰는 옮긴 자리로 새지 않는다.
  assert.equal(
    placeOf(orphan({ resultExecutionId: 99, movedAfterMessageId: 51 })),
    "그리지 않음",
  );
});

test("결과 답 없이 끝난 카드는 마지막으로 사람 차례가 된 메시지 아래에 남고, 그 메시지를 받지 않았으면 그리지 않는다", () => {
  assert.equal(placeOf(orphan({ movedAfterMessageId: 51 })), "message:51");
  assert.equal(placeOf(orphan({ movedAfterMessageId: 9 })), "그리지 않음");
  // 카드 응답이 메시지보다 먼저 와 가리키는 새 메시지가 아직 없으면 대화 끝에 둔다.
  assert.equal(placeOf(orphan({ movedAfterMessageId: 54 })), "끝");
});

test("결과 답 없이 끝난 카드의 메시지가 접혔으면 바로 앞의 보이는 메시지 아래에, 둘 곳이 없으면 대화 끝에 둔다", () => {
  const card = orphan({ movedAfterMessageId: 51 });
  assert.equal(
    placeOf(
      card,
      TURNS,
      TURNS.filter((turn) => turn.id !== 51),
    ),
    "message:50",
  );
  assert.equal(
    placeOf(
      card,
      TURNS,
      TURNS.filter((turn) => turn.id > 51),
    ),
    "끝",
  );
  assert.equal(placeOf(orphan()), "끝");
});

test("맡긴 답이나 질문이 있는 끝난 카드는 결과 답이 있어도 자리를 바꾸지 않는다", () => {
  const places = endedTaskPlaces(
    [
      orphan({ answerExecutionId: 5, resultExecutionId: 6 }),
      orphan({ anchorMessageId: 53, resultExecutionId: 6 }),
    ],
    TURNS,
    lines(TURNS),
    new Set([5, 6]),
    () => true,
  );
  assert.equal(places.settled.size, 0);
  assert.equal(places.placed.size, 0);
});

test("맡긴 답의 카드는 그 답이 화면 밖이고 진행 중일 때만 대화 끝에 둔다", () => {
  assert.deepEqual(
    keys(looseTaskCards([ANSWER], new Set(), new Set(), active, NONE)),
    ["answer"],
  );
  assert.deepEqual(
    keys(looseTaskCards([ANSWER], new Set([3]), new Set(), active, NONE)),
    [],
  );
});

test("질문이 화면에 있으면 끝난 스킬 카드도 질문 아래에 남고, 화면 밖이면 진행 중인 카드만 흐름에 남는다", () => {
  assert.deepEqual(
    keys(flowTaskCards(CARDS, new Set([3]), new Set([40]), active, NONE)),
    ["answer", "skill", "skill-done"],
  );
  assert.deepEqual(
    keys(flowTaskCards(CARDS, new Set(), new Set(), active, NONE)),
    ["answer", "skill"],
  );
});

test("보이는 답의 실행 번호와 사람 메시지 번호를 나눠 모으고 받는 중인 답도 보이는 답으로 친다", () => {
  const { shownAnswers, shownQuestions } = shownAnchors(
    [
      { turn: { role: "USER", id: 40 } },
      { turn: { role: "ASSISTANT", id: 41, executionId: 3 } },
      { turn: { role: "USER", id: "local-1" } },
    ],
    9,
  );

  assert.deepEqual([...shownAnswers], [3, 9]);
  assert.deepEqual([...shownQuestions], [40]);
});

const LOOSE = {
  answerExecutionId: null,
  taskId: null,
  anchorMessageId: null,
  orderExecutionId: null,
  state: "NEEDS_ACTION" as const,
};

test("대화 끝에 둔 일 카드의 차례는 맡긴 답, 맡긴 실행 순으로 정하고 답도 질문도 없으면 끝난 카드는 맨 앞, 도는 카드는 맨 뒤다", () => {
  assert.equal(
    looseTaskOrder({ ...LOOSE, answerExecutionId: 3, taskId: 7 }),
    3,
  );
  assert.equal(looseTaskOrder({ ...LOOSE, taskId: 7 }), 7);
  assert.equal(looseTaskOrder({ ...LOOSE, state: "TIMED_OUT" }), 0);
  assert.equal(looseTaskOrder(LOOSE), null);
});

test("/ 스킬로 맡긴 일 카드는 확인을 기다려도 맨 뒤로 가지 않고, 서버가 준 실행의 답이 띄운 카드 뒤이면서 다음 실행의 카드 앞에 놓인다", () => {
  const skill = { ...LOOSE, anchorMessageId: 40 };

  const order = looseTaskOrder({ ...skill, orderExecutionId: 5 });
  assert.deepEqual(
    looseInOrder([
      { answer: order, node: "/ 일" },
      { answer: 6, node: "다음 답의 상품" },
      { answer: 5, node: "앞 답의 상품" },
      { answer: 5, node: "앞 답의 승인" },
    ]),
    ["앞 답의 상품", "앞 답의 승인", "/ 일", "다음 답의 상품"],
  );
  assert.equal(looseTaskOrder(skill), 0);
});
