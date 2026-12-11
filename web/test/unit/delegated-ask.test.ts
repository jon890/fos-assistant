import assert from "node:assert/strict";
import { test } from "node:test";
import {
  closeOpenAsks,
  delegatedAskClosedText,
  safeAnswersBody,
  safeAskAnswer,
  safeDelegatedAsks,
} from "../../src/lib/delegated-ask.ts";
import { safeTaskCards, withStopped } from "../../src/lib/task-card.ts";

/** 맡은 에이전트의 질문 카드 값을 본다(docs/features/agent/delegated-ask/design.md 의 「카드 응답」, 「질문의 상태」, 「답하기」). */

const LEDGER = { code: "ledger", name: "가계부 담당", icon: null, color: null };
const SCOUT = { code: "scout", name: "조회 담당", icon: null, color: null };

/** REQ2 의 결제 카드 질문이다. 서버 `WorkAskView` 모양 그대로다. */
function cardQuestion(extra: Record<string, unknown> = {}) {
  return {
    askId: 41,
    agent: LEDGER,
    questions: [
      {
        header: "결제 카드",
        text: "가계부에 어느 카드 결제를 넣을까요?",
        why: "결제 카드가 둘이에요. 가계부에 어느 쪽을 넣을지 정해야 해요",
        multiple: false,
        options: [
          {
            label: "국민카드",
            emoji: null,
            description: null,
            recommended: false,
          },
          {
            label: "신한카드",
            emoji: "💳",
            description: "생활비 카드",
            recommended: true,
          },
        ],
        reason: "지난달에도 생활비는 신한카드로만 넣었어요",
      },
    ],
    state: "OPEN",
    closedReason: null,
    answers: null,
    askedAt: "2026-12-06T00:00:00Z",
    ...extra,
  };
}

test("질문 카드를 읽어 왜 묻는지, 권장, 이유와 물은 에이전트를 그대로 둔다", () => {
  const [ask] = safeDelegatedAsks([cardQuestion({ agent: SCOUT })]);

  assert.equal(ask.askId, 41);
  assert.deepEqual(ask.agent, SCOUT);
  assert.equal(ask.state, "OPEN");
  assert.equal(ask.closedReason, null);
  assert.equal(ask.answers, null);
  const [question] = ask.questions;
  assert.equal(
    question.why,
    "결제 카드가 둘이에요. 가계부에 어느 쪽을 넣을지 정해야 해요",
  );
  assert.equal(question.reason, "지난달에도 생활비는 신한카드로만 넣었어요");
  assert.deepEqual(
    question.options.map((option) => [
      option.label,
      option.recommended,
      option.emoji,
    ]),
    [
      ["국민카드", false, null],
      ["신한카드", true, "💳"],
    ],
  );
});

test("선택지 없는 질문은 이유를 버리고, 답함은 답을, 닫힘은 까닭을 둔다", () => {
  const asks = safeDelegatedAsks([
    cardQuestion({
      askId: 42,
      questions: [
        {
          header: null,
          text: "어느 달까지 넣을까요?",
          why: "기간을 정해야 해요",
          multiple: false,
          options: [],
          reason: "무시",
        },
      ],
    }),
    cardQuestion({ askId: 43, state: "ANSWERED", answers: [["신한카드"]] }),
    cardQuestion({ askId: 44, state: "CLOSED", closedReason: "STOPPED" }),
    // 옛 응답처럼 닫힌 까닭이 없으면 끝나지 못한 일로 본다.
    cardQuestion({ askId: 45, state: "CLOSED" }),
  ]);

  assert.deepEqual(
    asks.map((ask) => ask.askId),
    [42, 43, 44, 45],
  );
  assert.equal(asks[0].questions[0].reason, null);
  assert.deepEqual(asks[1].answers, [["신한카드"]]);
  assert.equal(asks[2].closedReason, "STOPPED");
  assert.equal(asks[3].closedReason, "ENDED");
});

test("그릴 수 없는 질문 카드는 버리고 나머지는 남긴다", () => {
  const question = cardQuestion().questions[0];
  const asks = safeDelegatedAsks([
    cardQuestion({ askId: 0 }),
    cardQuestion({ askId: 2, state: "WAITING" }),
    cardQuestion({ askId: 3, questions: [] }),
    cardQuestion({ askId: 4, questions: [{ ...question, text: "  " }] }),
    cardQuestion({
      askId: 5,
      questions: [{ ...question, why: "가".repeat(401) }],
    }),
    cardQuestion({
      askId: 6,
      questions: [
        { ...question, options: [question.options[0], question.options[0]] },
      ],
    }),
    cardQuestion({ askId: 7, questions: Array(5).fill(question) }),
    cardQuestion({ askId: 8, answers: [[1]], state: "ANSWERED" }),
    "카드",
    cardQuestion({ askId: 9 }),
  ]);

  assert.deepEqual(
    asks.map((ask) => ask.askId),
    [9],
  );
});

test("닫힌 질문 카드의 문구는 그만둔 일과 끝나지 못한 일로 나뉜다", () => {
  assert.equal(delegatedAskClosedText("STOPPED"), "그만둔 일이에요");
  assert.equal(delegatedAskClosedText("ENDED"), "끝나지 못한 일이에요");
  assert.equal(delegatedAskClosedText(null), "끝나지 못한 일이에요");
});

test("열린 질문만 그만둔 일의 닫힌 질문으로 바꾼다", () => {
  const asks = safeDelegatedAsks([
    cardQuestion({ askId: 1 }),
    cardQuestion({ askId: 2, state: "ANSWERED", answers: [["국민카드"]] }),
  ]);

  const closed = closeOpenAsks(asks);

  assert.deepEqual(
    closed.map((ask) => [ask.askId, ask.state, ask.closedReason]),
    [
      [1, "CLOSED", "STOPPED"],
      [2, "ANSWERED", null],
    ],
  );
});

test("화면에서 그만둔 일 카드는 카드와 끝나지 않은 줄의 열린 질문을 닫는다", () => {
  const open = cardQuestion();
  const { cards } = safeTaskCards({
    cards: [
      {
        taskId: null,
        workId: 7,
        answerExecutionId: 3,
        anchorMessageId: null,
        state: "NEEDS_ACTION",
        agent: LEDGER,
        startedAt: "2026-12-06T00:00:00Z",
        asks: [open],
        subtasks: [
          {
            subtaskId: 1,
            name: "카드 내역 조회",
            state: "SUCCEEDED",
            asks: [],
          },
          {
            subtaskId: 2,
            name: "가계부에 넣기",
            state: "NEEDS_ACTION",
            asks: [open],
          },
        ],
      },
    ],
  });
  assert.equal(cards[0].asks?.[0].state, "OPEN");

  const [stopped] = withStopped(cards, new Set(["work:7"]));

  assert.equal(stopped.asks?.[0].state, "CLOSED");
  assert.equal(stopped.asks?.[0].closedReason, "STOPPED");
  assert.equal(stopped.subtasks[1].asks?.[0].closedReason, "STOPPED");
});

test("답 API 의 성공 답을 읽고 모양이 틀리면 버린다", () => {
  assert.deepEqual(
    safeAskAnswer({ askId: 41, state: "ANSWERED", answers: [["신한카드"]] }),
    {
      askId: 41,
      state: "ANSWERED",
      answers: [["신한카드"]],
    },
  );
  assert.equal(
    safeAskAnswer({ askId: 41, state: "DONE", answers: null }),
    null,
  );
  assert.equal(
    safeAskAnswer({ askId: "41", state: "ANSWERED", answers: null }),
    null,
  );
  assert.equal(
    safeAskAnswer({ askId: 41, state: "ANSWERED", answers: "신한카드" }),
    null,
  );
});

test("라우트는 질문마다 고른 값의 배열을 상한 안에서만 받는다", () => {
  assert.deepEqual(safeAnswersBody([["신한카드"], ["3월", "4월"]]), [
    ["신한카드"],
    ["3월", "4월"],
  ]);
  assert.deepEqual(safeAnswersBody([Array(7).fill("값")]), [
    Array(7).fill("값"),
  ]);
  for (const bad of [
    undefined,
    [],
    [[]],
    [["  "]],
    [["가".repeat(401)]],
    [Array(8).fill("값")],
    Array(5).fill(["값"]),
    [[1]],
    ["신한카드"],
  ])
    assert.equal(safeAnswersBody(bad), null, JSON.stringify(bad));
});
