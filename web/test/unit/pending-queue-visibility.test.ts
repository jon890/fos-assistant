import assert from "node:assert/strict";
import test from "node:test";
import {
  isQueuedBubbleItem,
  queueSourceOf,
  steerBoxItems,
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

test("입력창 위 상자는 끼우는 중인 글과 멈춘 줄의 steer 말풍선 글만 그린다", () => {
  assert.deepEqual(
    steerBoxItems({ held: false, items: [SHOWN, PLAIN, STEERING] }),
    [STEERING],
  );
  assert.deepEqual(
    steerBoxItems({ held: true, items: [SHOWN, PLAIN, STEERING] }),
    [SHOWN, STEERING],
  );
});

test("보통 대기 글만 대화 맨 아래 대기 말풍선이 된다. 옛 서버 응답처럼 칸이 없으면 보통 글이다", () => {
  assert.equal(isQueuedBubbleItem(PLAIN), true);
  assert.equal(isQueuedBubbleItem(SHOWN), false);
  assert.equal(isQueuedBubbleItem(STEERING), false);
});

test("글을 따로 주지 않은 보내기만 입력창 글로 끼워 넣기를 청한다", () => {
  assert.equal(queueSourceOf(undefined), "composer");
  assert.equal(queueSourceOf("카드 답"), "other");
  assert.equal(queueSourceOf(""), "other");
});
