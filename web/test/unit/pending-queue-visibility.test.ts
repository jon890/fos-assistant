import assert from "node:assert/strict";
import test from "node:test";
import {
  askFields,
  cardFields,
  hasUnsettledJudgment,
  heldSteerItems,
  isQueuedBubbleItem,
  queueSourceOf,
  type PendingMessage,
} from "../../src/lib/pending-messages.ts";

const PLAIN: PendingMessage = { id: 1, text: "보통 글", createdAt: "" };
const SHOWN: PendingMessage = {
  id: 2,
  text: "이미 말풍선인 글",
  createdAt: "",
  messageId: 40,
};

const STEERING: PendingMessage = {
  id: 3,
  text: "끼우는 중인 글",
  createdAt: "",
  steering: true,
};

test("멈춘 줄에 남은 steer 말풍선 글만 그 말풍선이 취소와 보내기를 그린다. 멈추지 않은 줄에는 없다", () => {
  assert.deepEqual(
    heldSteerItems({ held: false, items: [SHOWN, PLAIN, STEERING] }),
    [],
  );
  assert.deepEqual(
    heldSteerItems({ held: true, items: [SHOWN, PLAIN, STEERING] }),
    [SHOWN],
  );
});

test("이미 steer 말풍선인 글만 빼고 모두 대기 말풍선이 된다. 끼우는 중인 글은 「확인하는 중」 말풍선이다", () => {
  assert.equal(isQueuedBubbleItem(PLAIN), true);
  assert.equal(isQueuedBubbleItem(SHOWN), false);
  assert.equal(isQueuedBubbleItem(STEERING), true);
});

test("판단 중, 넣는 중, 멈추는 중인 글이 있으면 답이 끝났어도 입력창 글을 대기 경로로 보낸다", () => {
  const queue = (items: PendingMessage[]) => ({ held: false, items });
  assert.equal(hasUnsettledJudgment(queue([PLAIN])), false);
  assert.equal(hasUnsettledJudgment(queue([STEERING])), true);
  for (const judgment of ["JUDGING", "STOPPING", "STOPPING_THEN_SEND"] as const)
    assert.equal(hasUnsettledJudgment(queue([{ ...PLAIN, judgment }])), true);
  for (const judgment of ["LATER", "CARRY", "SEND_FIRST"] as const)
    assert.equal(hasUnsettledJudgment(queue([{ ...PLAIN, judgment }])), false);
});

test("글을 따로 주지 않은 보내기만 입력창 글로 끼워 넣기를 청한다", () => {
  assert.equal(queueSourceOf(undefined), "composer");
  assert.equal(queueSourceOf("카드 답"), "other");
  assert.equal(queueSourceOf(""), "other");
});

test("카드 글에만 그 카드를 띄운 실행 번호를 함께 넘기고, 모양이 틀린 번호는 뺀다", () => {
  assert.deepEqual(cardFields({ card: true, originExecutionId: 7 }), {
    card: true,
    originExecutionId: 7,
  });
  assert.deepEqual(cardFields({ card: true, originExecutionId: "7" }), {
    card: true,
  });
  assert.deepEqual(cardFields({ originExecutionId: 7 }), {});
});

test("질문 카드 답의 번호는 양의 정수일 때만 넘긴다", () => {
  assert.deepEqual(askFields({ askMessageId: 7 }), { askMessageId: 7 });
  for (const askMessageId of [undefined, null, "7", 0, -1, 1.5])
    assert.deepEqual(askFields({ askMessageId }), {});
});
