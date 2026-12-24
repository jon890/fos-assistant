import assert from "node:assert/strict";
import test from "node:test";
import { visibleTurns } from "../../src/components/chat/visible-turns.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";
import { waitingContinues } from "../../src/components/chat/pending-answer.ts";
import { emptyActivity } from "../../src/components/chat/activity/activity-state.ts";

function turn(
  id: number,
  role: Turn["role"],
  content: string,
  extra: Partial<Turn> = {},
): Turn {
  return { id, role, content, senderName: null, ...extra };
}

function continuedIds(turns: Turn[]): (number | string)[] {
  return visibleTurns(turns, {})
    .visible.filter((line) => line.continued)
    .map((line) => line.turn.id);
}

test("로그인을 마친 뒤 이어 간 답은 앞 답 바로 아래에 이어짐으로 놓인다", () => {
  const { visible } = visibleTurns(
    [
      turn(1, "USER", "쿠팡 주문 목록 정리해 줘"),
      turn(2, "ASSISTANT", "쿠팡 로그인이 필요해요"),
      turn(3, "ASSISTANT", "최근 주문 세 건이에요", { continuesMessageId: 2 }),
    ],
    {},
  );
  assert.deepEqual(
    visible.map((line) => [line.turn.id, Boolean(line.continued)]),
    [
      [1, false],
      [2, false],
      [3, true],
    ],
  );
});

test("그리지 않는 카드 이어 가기 글 뒤의 답은 앞 답에 이어짐으로 놓이고, 사람이 쓴 질문 뒤의 답은 그렇지 않다", () => {
  const card = turn(3, "USER", "[네이버] 로그인을 마쳤어요.", {
    parts: [
      {
        pendingId: 0,
        length: "[네이버] 로그인을 마쳤어요.".length,
        sentAt: "2026-12-03T01:00:00Z",
        card: true,
      },
    ],
  });
  const head = [
    turn(1, "USER", "주문 목록 정리해 줘"),
    turn(2, "ASSISTANT", "로그인이 필요해요"),
  ];
  assert.deepEqual(
    continuedIds([...head, card, turn(4, "ASSISTANT", "주문 세 건이에요")]),
    [4],
  );
  assert.deepEqual(
    continuedIds([
      ...head,
      turn(3, "USER", "로그인을 마쳤어요."),
      turn(4, "ASSISTANT", "주문 세 건이에요"),
    ]),
    [],
  );
});

test("두 답 사이에 알림 줄이 끼어도 이어짐으로 놓인다", () => {
  const notice = {
    kind: "HANDOFF",
    targetType: "CONVERSATION",
    targetId: null,
  } as unknown as Turn["notice"];
  assert.deepEqual(
    continuedIds([
      turn(1, "USER", "쿠팡 주문 목록 정리해 줘"),
      turn(2, "ASSISTANT", "쿠팡 로그인이 필요해요"),
      turn(3, "SYSTEM", "쿠팡 로그인을 마쳤어요", { notice }),
      turn(4, "ASSISTANT", "최근 주문 세 건이에요", { continuesMessageId: 2 }),
    ]),
    [4],
  );
  assert.deepEqual(
    continuedIds([
      turn(1, "USER", "쿠팡 주문 목록 정리해 줘"),
      turn(2, "ASSISTANT", "쿠팡 로그인이 필요해요"),
      turn(3, "SYSTEM", "쿠팡 로그인을 마쳤어요"),
      turn(4, "ASSISTANT", "최근 주문 세 건이에요", { continuesMessageId: 2 }),
    ]),
    [4],
  );
});

test("앞 답과 사이에 다른 질문이나 답이 끼면 보통 답으로 놓인다", () => {
  assert.deepEqual(
    continuedIds([
      turn(1, "USER", "쿠팡 주문 목록 정리해 줘"),
      turn(2, "ASSISTANT", "쿠팡 로그인이 필요해요"),
      turn(3, "USER", "날씨 어때?"),
      turn(4, "ASSISTANT", "맑아요"),
      turn(5, "ASSISTANT", "최근 주문 세 건이에요", { continuesMessageId: 2 }),
    ]),
    [],
  );
});

test("이어 간 답을 다시 이어 가면 사슬마다 이어짐으로 놓인다", () => {
  assert.deepEqual(
    continuedIds([
      turn(1, "USER", "쿠팡과 네이버 주문 모아 줘"),
      turn(2, "ASSISTANT", "쿠팡 로그인이 필요해요"),
      turn(3, "ASSISTANT", "네이버 로그인도 필요해요", {
        continuesMessageId: 2,
      }),
      turn(4, "ASSISTANT", "두 곳 주문을 모았어요", { continuesMessageId: 3 }),
    ]),
    [3, 4],
  );
});

test("흐르는 답도 이어 간 답 번호가 있으면 처음부터 앞 답에 붙는다", () => {
  assert.deepEqual(
    continuedIds([
      turn(1, "USER", "쿠팡 주문 목록 정리해 줘"),
      turn(2, "ASSISTANT", "쿠팡 로그인이 필요해요"),
      {
        ...turn(3, "ASSISTANT", "최근 주문"),
        id: "assistant-auto-1",
        continuesMessageId: 2,
      },
    ]),
    ["assistant-auto-1"],
  );
});

test("답이 오기 전의 기다림 줄은 마지막 줄이 이어 간 앞 답일 때만 붙는다", () => {
  const { visible } = visibleTurns(
    [
      turn(1, "USER", "쿠팡 주문 목록 정리해 줘"),
      turn(2, "ASSISTANT", "쿠팡 로그인이 필요해요"),
      turn(3, "SYSTEM", "쿠팡 로그인을 마쳤어요"),
    ],
    {},
  );
  const activity = (continuesMessageId: number | null) => ({
    ...emptyActivity(0),
    continuesMessageId,
  });
  assert.equal(waitingContinues(visible, activity(2)), true);
  assert.equal(waitingContinues(visible, activity(1)), false);
  assert.equal(waitingContinues(visible, activity(null)), false);
  assert.equal(waitingContinues(visible, null), false);
});

test("그리지 않는 카드 이어 가기 글 뒤의 기다림 줄은 앞 답에 붙고, 앞이 답이 아니면 붙지 않는다", () => {
  const card = {
    id: 2,
    role: "USER" as const,
    content: "마쳤어요",
    senderName: null,
    parts: [{ pendingId: 1, length: 4, sentAt: "", card: true }],
  };
  const answer = {
    id: 1,
    role: "ASSISTANT" as const,
    content: "로그인해 주세요",
    senderName: null,
  };
  assert.equal(
    waitingContinues([{ turn: answer }, { turn: card }], null),
    true,
  );
  assert.equal(waitingContinues([{ turn: card }], null), false);
});
