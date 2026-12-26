import assert from "node:assert/strict";
import test from "node:test";
import { movedTaskPlaces } from "../../src/lib/task-card-slots.ts";

type Card = {
  key: string;
  answerExecutionId: number | null;
  anchorMessageId: number | null;
  movedAt: string | null;
  movedAfterMessageId: number | null;
};

// 질문 1, 맡긴 답 2(실행 20), 질문 3, 답 4(실행 21), 알림 줄 5 순으로 보이는 대화다.
const VISIBLE = [
  { turn: { role: "USER", id: 1 } },
  { turn: { role: "ASSISTANT", id: 2, executionId: 20 } },
  { turn: { role: "USER", id: 3 } },
  { turn: { role: "ASSISTANT", id: 4, executionId: 21 } },
  { turn: { role: "SYSTEM", id: 5 } },
];

const card = (patch: Partial<Card>): Card => ({
  key: "buy",
  answerExecutionId: 20,
  anchorMessageId: null,
  movedAt: "2026-12-14T00:10:00Z",
  movedAfterMessageId: 4,
  ...patch,
});

const placed = (cards: Card[], live: number | null = null) => {
  const { byMessage, moved } = movedTaskPlaces(cards, VISIBLE, live);
  return {
    byMessage: Object.fromEntries(
      [...byMessage].map(([id, list]) => [id, list.map((c) => c.key)]),
    ),
    moved: [...moved].map((c) => c.key),
  };
};

test("맡긴 답 뒤에 메시지가 쌓인 뒤 사람 차례가 되면 그때의 마지막 메시지 아래로 옮긴다", () => {
  assert.deepEqual(placed([card({})]), {
    byMessage: { 4: ["buy"] },
    moved: ["buy"],
  });
});

test("사람 차례가 된 때의 마지막 메시지가 맡긴 답이면 이미 맨 아래라 옮기지 않는다", () => {
  // 옮긴 자리에도 넣지 않아야 카드가 두 번 그려지지 않는다.
  assert.deepEqual(placed([card({ movedAfterMessageId: 2 })]), {
    byMessage: {},
    moved: [],
  });
});

test("사람 차례가 없었던 카드는 옮기지 않는다", () => {
  assert.deepEqual(
    placed([card({ movedAt: null, movedAfterMessageId: null })]).moved,
    [],
  );
});

test("옮길 메시지를 아직 받지 않았으면 지금 자리에 둔다", () => {
  assert.deepEqual(placed([card({ movedAfterMessageId: 99 })]).moved, []);
});

test("맡긴 답이 앞 기록에 있어 화면에 없어도 옮길 메시지가 보이면 그 아래로 옮긴다", () => {
  assert.deepEqual(placed([card({ answerExecutionId: 7 })]).moved, ["buy"]);
});

test("맡긴 답이 아직 흐르는 답이면 대화 끝이라 옮기지 않는다", () => {
  assert.deepEqual(placed([card({ answerExecutionId: 30 })], 30).moved, []);
});

test("스킬로 맡긴 일 카드는 그 질문보다 뒤 메시지로 옮기고, 답도 질문도 없는 카드는 늘 대화 끝이다", () => {
  const skill = card({
    key: "skill",
    answerExecutionId: null,
    anchorMessageId: 1,
  });
  const briefing = card({ key: "brief", answerExecutionId: null });
  assert.deepEqual(placed([skill, briefing]).moved, ["skill"]);
});

test("같은 메시지 아래로 옮긴 카드 둘은 사람 차례가 된 순서대로 쌓인다", () => {
  const later = card({ key: "later", movedAt: "2026-12-14T00:20:00Z" });
  const earlier = card({ key: "earlier", movedAt: "2026-12-14T00:05:00Z" });
  assert.deepEqual(placed([later, earlier]).byMessage, {
    4: ["earlier", "later"],
  });
});
