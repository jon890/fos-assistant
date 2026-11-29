import assert from "node:assert/strict";
import test from "node:test";
import {
  attentionNoticeText,
  originalRequest,
  safeTaskCards,
  taskActive,
  taskStateText,
} from "../../src/lib/task-card.ts";

const CARD = {
  taskId: 7,
  answerExecutionId: 3,
  state: "RUNNING",
  agent: { code: "shopping", name: "쇼핑 담당", icon: null, color: null },
  startedAt: "2026-11-29T00:00:00Z",
  handoffIds: ["h1"],
  approvalIds: [],
  resultMessageId: null,
  resultExecutionId: null,
};

test("카드 목록은 계약대로 읽고 모양이 틀린 카드는 버린다", () => {
  const read = safeTaskCards({
    cards: [CARD, { ...CARD, state: "WEIRD" }, { taskId: "x" }],
    recheckAt: "2026-11-29T00:00:30Z",
  });
  assert.equal(read.cards.length, 1);
  assert.deepEqual(read.cards[0].handoffIds, ["h1"]);
  assert.equal(read.recheckAt, "2026-11-29T00:00:30Z");
  assert.deepEqual(safeTaskCards(null), { cards: [], recheckAt: null });
});

test("진행 중과 확인 필요만 「맡긴 일 N건」 에 세고 끝난 카드는 뺀다", () => {
  assert.equal(taskActive({ ...CARD, state: "RUNNING" } as never), true);
  assert.equal(taskActive({ ...CARD, state: "NEEDS_ACTION" } as never), true);
  for (const state of ["SUCCEEDED", "FAILED", "STOPPED"])
    assert.equal(taskActive({ ...CARD, state } as never), false);
});

test("상태 글과 위쪽 안내는 정해 둔 문구다", () => {
  assert.equal(taskStateText("NEEDS_ACTION"), "확인 필요");
  assert.equal(taskStateText("SUCCEEDED"), "끝났어요");
  assert.equal(taskStateText("FAILED"), "실패했어요");
  assert.equal(taskStateText("STOPPED"), "그만뒀어요");
  assert.equal(attentionNoticeText(1), "확인할 일 1건");
});

test("「다시 맡기기」 는 카드가 달린 답 바로 앞의 사람 메시지를 쓴다", () => {
  const turns = [
    { role: "USER", content: "첫 질문" },
    { role: "ASSISTANT", content: "답", executionId: 1 },
    { role: "USER", content: "운동화 찾아 줘" },
    { role: "ASSISTANT", content: "맡겼어요", executionId: 3 },
  ];
  assert.equal(originalRequest(turns, 3), "운동화 찾아 줘");
  assert.equal(originalRequest(turns, 9), null);
});
