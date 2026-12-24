import assert from "node:assert/strict";
import { test } from "node:test";
import {
  safeTaskCards,
  taskStoppable,
  withStopped,
  type TaskCard,
} from "../../src/lib/task-card.ts";
import {
  cardNeedsCount,
  isMultiWork,
  safeSubtaskLines,
  safeSubtaskResult,
  subtaskOpen,
  subtaskStateText,
  heldWait,
  waitsForGiveBack,
  workCardName,
  workCountText,
  workStateText,
  type SubtaskLine,
  type SubtaskLineState,
} from "../../src/lib/work-card.ts";

/** 큰 작업 카드의 줄 값과 셈을 본다(docs/features/agent/multi-task-card/spec.md 의 「요구사항과 인수 조건」 의 줄 상태 표, REQ5, REQ9, DECISION53). */

function line(
  subtaskId: number,
  state: SubtaskLineState,
  extra: Partial<SubtaskLine> = {},
): SubtaskLine {
  return {
    subtaskId,
    name: `줄 ${subtaskId}`,
    agent: null,
    state,
    progress: null,
    handoffIds: [],
    approvalIds: [],
    offerIds: [],
    asks: [],
    report: null,
    stepCount: 0,
    lastStepAt: null,
    ...extra,
  };
}

function card(
  state: TaskCard["state"],
  subtasks: SubtaskLine[],
): Pick<TaskCard, "state" | "subtasks"> {
  return { state, subtasks };
}

test("카드 응답의 줄과 일 이름을 읽고 모양이 틀린 줄은 버린다", () => {
  const { cards } = safeTaskCards({
    cards: [
      {
        taskId: null,
        workId: 7,
        answerExecutionId: 3,
        state: "RUNNING",
        startedAt: "2026-12-06T00:00:00Z",
        workTitle: " 이번 달 가계부 정리 ",
        subtasks: [
          {
            subtaskId: 1,
            name: "올리브영 조회",
            agent: {
              code: "shopping",
              name: "쇼핑 담당",
              icon: null,
              color: null,
            },
            state: "RUNNING",
            progress: { text: "결제 내역을 읽고 있어요", toolName: null },
            handoffIds: ["h1", 3],
            approvalIds: [],
          },
          { subtaskId: 2, name: "쿠팡 조회", state: "MYSTERY" },
          { name: "번호 없음", state: "QUEUED" },
        ],
      },
    ],
  });
  assert.equal(cards.length, 1);
  assert.equal(cards[0].workTitle, "이번 달 가계부 정리");
  assert.deepEqual(
    cards[0].subtasks.map((row) => [
      row.subtaskId,
      row.name,
      row.state,
      row.handoffIds,
    ]),
    [[1, "올리브영 조회", "RUNNING", ["h1"]]],
  );
  assert.equal(cards[0].subtasks[0].progress?.text, "결제 내역을 읽고 있어요");
  // 하위 작업이 없는 맡긴 일 카드는 줄이 비고 일 이름은 null 이다.
  const single = safeTaskCards({
    cards: [
      {
        taskId: 9,
        answerExecutionId: 3,
        state: "RUNNING",
        startedAt: "2026-12-06T00:00:00Z",
      },
    ],
  }).cards[0];
  assert.deepEqual(single.subtasks, []);
  assert.equal(single.workTitle, null);
  assert.equal(single.partial, false);
  assert.equal(safeSubtaskLines("x").length, 0);
  // 보고와 조작 수가 없는 줄은 보고 없는 줄이고 조작 수는 0 이다.
  assert.equal(cards[0].subtasks[0].report, null);
  assert.equal(cards[0].subtasks[0].stepCount, 0);
});

test("브라우저 차례를 너무 오래 기다려 포기한 시간 지남 줄은 timedOut 이 BROWSER 이고, 모르는 값이나 없는 칸은 null 이다", () => {
  const read = (timedOut: unknown) =>
    safeTaskCards({
      cards: [
        {
          taskId: null,
          workId: 8,
          answerExecutionId: 3,
          state: "TIMED_OUT",
          startedAt: "2026-12-09T00:00:00Z",
          subtasks: [
            { subtaskId: 1, name: "쿠팡 조회", state: "TIMED_OUT", timedOut },
          ],
        },
      ],
    }).cards[0].subtasks[0];
  assert.equal(read("BROWSER").timedOut, "BROWSER");
  assert.equal(subtaskStateText(read("BROWSER")), "시간이 지났어요");
  assert.equal(read("OFFER").timedOut, null);
  assert.equal(read(undefined).timedOut, null);
});

test("줄의 보고와 조작 수, 카드의 일부 끝남을 읽고, 일부 끝남은 끝난 카드에만 「일부 끝남」 이다", () => {
  const { cards } = safeTaskCards({
    cards: [
      {
        taskId: null,
        workId: 7,
        answerExecutionId: 3,
        state: "SUCCEEDED",
        startedAt: "2026-12-06T00:00:00Z",
        partial: true,
        subtasks: [
          {
            subtaskId: 1,
            name: "LinkedIn 프로필 갱신",
            state: "SUCCEEDED",
            report: {
              kind: "profile",
              summary: "헤드라인을 바꿨어요",
              fields: [{ name: "소개", state: "waiting" }],
            },
            stepCount: 12,
          },
          {
            subtaskId: 2,
            name: "모양이 틀린 보고",
            state: "SUCCEEDED",
            report: { fields: "x" },
            stepCount: -1,
          },
        ],
      },
    ],
  });
  const [card] = cards;
  assert.equal(card.partial, true);
  assert.equal(card.subtasks[0].report?.summary, "헤드라인을 바꿨어요");
  assert.equal(card.subtasks[0].stepCount, 12);
  assert.equal(card.subtasks[1].report, null);
  assert.equal(card.subtasks[1].stepCount, 0);
  assert.equal(workStateText(card), "일부 끝남");
  assert.equal(
    workStateText({ state: "SUCCEEDED", partial: false }),
    "끝났어요",
  );
  assert.equal(workStateText({ state: "RUNNING", partial: true }), "진행 중");
});

test("사람이 브라우저를 쥐어 기다리는 브라우저 대기 줄에만 돌려주기를 붙이고, 다른 작업을 기다리는 줄에는 붙이지 않는다", () => {
  const human = {
    text: "브라우저를 돌려주시면 이어 할게요",
    toolName: null,
    connector: null,
    browserWait: { reason: "HUMAN" as const, ahead: 0, conversationId: null },
  };
  const other = {
    text: "다른 작업이 브라우저를 쓰는 중이에요 · 앞에 1건",
    toolName: null,
    connector: null,
    browserWait: { reason: "OTHER" as const, ahead: 1, conversationId: null },
  };
  assert.equal(
    waitsForGiveBack(line(1, "BROWSER_WAIT", { progress: human })),
    true,
  );
  assert.equal(
    subtaskStateText(line(1, "BROWSER_WAIT", { progress: human })),
    "브라우저를 돌려주시면 이어 할게요",
  );
  assert.equal(
    waitsForGiveBack(line(1, "BROWSER_WAIT", { progress: other })),
    false,
  );
  assert.equal(
    waitsForGiveBack(line(1, "RUNNING", { progress: human })),
    false,
  );
});

test("다른 작업이 확인을 기다리며 브라우저를 붙잡은 줄은 돌려주기 없이 그 대화를 돌려주고, 열 수 없는 대화면 null 이다", () => {
  const chat = "0190f5b4-0000-7000-8000-0000000000aa";
  const text = "다른 작업이 확인을 기다리며 브라우저를 붙잡고 있어요";
  const held = {
    text,
    toolName: null,
    connector: null,
    browserWait: { reason: "HELD" as const, ahead: 0, conversationId: chat },
  };
  const hidden = {
    ...held,
    browserWait: { ...held.browserWait, conversationId: null },
  };
  const other = {
    text: "다른 작업이 브라우저를 쓰는 중이에요",
    toolName: null,
    connector: null,
    browserWait: { reason: "OTHER" as const, ahead: 1, conversationId: null },
  };
  assert.equal(heldWait(line(1, "BROWSER_WAIT", { progress: held })), chat);
  assert.equal(
    waitsForGiveBack(line(1, "BROWSER_WAIT", { progress: held })),
    false,
  );
  assert.equal(
    subtaskStateText(line(1, "BROWSER_WAIT", { progress: held })),
    text,
  );
  assert.equal(heldWait(line(1, "BROWSER_WAIT", { progress: hidden })), null);
  assert.equal(
    heldWait(line(1, "BROWSER_WAIT", { progress: other })),
    undefined,
  );
  assert.equal(heldWait(line(1, "RUNNING", { progress: held })), undefined);
});

test("줄 상태마다 스펙 표의 문구를 보인다", () => {
  assert.equal(
    subtaskStateText(
      line(1, "RUNNING", {
        progress: {
          text: "주문 내역을 읽고 있어요",
          toolName: null,
          connector: null,
        },
      }),
    ),
    "주문 내역을 읽고 있어요",
  );
  assert.equal(subtaskStateText(line(1, "RUNNING")), "진행 중이에요");
  assert.equal(subtaskStateText(line(1, "QUEUED")), "차례를 기다려요");
  assert.equal(
    subtaskStateText(line(1, "WAITING_PREVIOUS")),
    "앞 작업을 기다려요",
  );
  assert.equal(
    subtaskStateText(
      line(1, "BROWSER_WAIT", {
        progress: {
          text: "다른 작업이 브라우저를 쓰는 중이에요 · 앞에 1건",
          toolName: null,
          connector: null,
        },
      }),
    ),
    "다른 작업이 브라우저를 쓰는 중이에요 · 앞에 1건",
  );
  assert.equal(
    subtaskStateText(line(1, "BROWSER_WAIT")),
    "다른 작업이 브라우저를 쓰는 중이에요",
  );
  assert.equal(subtaskStateText(line(1, "NEEDS_ACTION")), "확인이 필요해요");
  assert.equal(subtaskStateText(line(1, "SUCCEEDED")), "끝났어요");
  assert.equal(subtaskStateText(line(1, "FAILED")), "실패했어요");
  assert.equal(
    subtaskStateText(line(1, "SKIPPED")),
    "앞 작업이 실패해 하지 않았어요",
  );
  assert.equal(subtaskStateText(line(1, "STOPPED")), "그만뒀어요");
  // 그만두기 단추는 끝나지 않은 줄에만 있다(REQ7).
  assert.deepEqual(
    (
      [
        "RUNNING",
        "QUEUED",
        "WAITING_PREVIOUS",
        "BROWSER_WAIT",
        "NEEDS_ACTION",
        "SUCCEEDED",
        "FAILED",
        "SKIPPED",
        "STOPPED",
      ] as const
    ).filter((state) => subtaskOpen({ state })),
    ["RUNNING", "QUEUED", "WAITING_PREVIOUS", "BROWSER_WAIT", "NEEDS_ACTION"],
  );
});

test("머리 셈은 진행 중이면 끝난 수, 끝난 카드에 실패가 섞였으면 실패와 못 함, 그만둠을 센다", () => {
  assert.equal(
    workCountText(
      card("RUNNING", [
        line(1, "SUCCEEDED"),
        line(2, "RUNNING"),
        line(3, "WAITING_PREVIOUS"),
      ]),
    ),
    "3건 가운데 1건 끝남",
  );
  assert.equal(
    workCountText(card("RUNNING", [line(1, "FAILED"), line(2, "RUNNING")])),
    "2건 가운데 0건 끝남, 1건 실패",
  );
  assert.equal(
    workCountText(
      card("SUCCEEDED", [
        line(1, "SUCCEEDED"),
        line(2, "SUCCEEDED"),
        line(3, "FAILED"),
        line(4, "SKIPPED"),
      ]),
    ),
    "4건 중 1건 실패, 1건 못 함",
  );
  assert.equal(
    workCountText(card("STOPPED", [line(1, "SUCCEEDED"), line(2, "STOPPED")])),
    "2건 중 1건 그만둠",
  );
  assert.equal(
    workCountText(
      card("SUCCEEDED", [line(1, "SUCCEEDED"), line(2, "SUCCEEDED")]),
    ),
    "2건 가운데 2건 끝남",
  );
  // 줄 그만두기 뒤처럼 진행 중 카드에 그만둠, 못 함이 섞이면 끝남 셈 뒤에 붙인다.
  assert.equal(
    workCountText(
      card("NEEDS_ACTION", [
        line(1, "SUCCEEDED"),
        line(2, "STOPPED"),
        line(3, "NEEDS_ACTION"),
      ]),
    ),
    "3건 가운데 1건 끝남, 1건 그만둠",
  );
  // 끝남이 하나도 없는 끝난 카드도 실패와 그만둠을 센다.
  assert.equal(
    workCountText(card("FAILED", [line(1, "FAILED"), line(2, "FAILED")])),
    "2건 중 2건 실패",
  );
  assert.equal(
    workCountText(card("FAILED", [line(1, "FAILED"), line(2, "SKIPPED")])),
    "2건 중 1건 실패, 1건 못 함",
  );
});

test("일 이름이 없으면 「맡긴 일」 이고 줄이 둘 이상인 일 카드만 큰 작업 카드다", () => {
  assert.equal(
    workCardName({ workTitle: "이번 달 가계부 정리" }),
    "이번 달 가계부 정리",
  );
  assert.equal(workCardName({ workTitle: null }), "맡긴 일");
  assert.equal(workCardName({ workTitle: "  " }), "맡긴 일");
  const base = { taskId: null, workId: 7 } as TaskCard;
  assert.equal(
    isMultiWork({ ...base, subtasks: [line(1, "RUNNING"), line(2, "QUEUED")] }),
    true,
  );
  assert.equal(isMultiWork({ ...base, subtasks: [line(1, "RUNNING")] }), false);
  assert.equal(
    isMultiWork({
      ...base,
      workId: null,
      taskId: 3,
      subtasks: [line(1, "RUNNING"), line(2, "QUEUED")],
    }),
    false,
  );
});

test("확인할 일은 확인 필요 카드의 확인 필요 줄마다 세고, 줄이 없으면 카드 하나를 한 건으로 센다", () => {
  assert.equal(
    cardNeedsCount(
      card("NEEDS_ACTION", [
        line(1, "NEEDS_ACTION"),
        line(2, "NEEDS_ACTION"),
        line(3, "RUNNING"),
      ]),
    ),
    2,
  );
  assert.equal(cardNeedsCount(card("NEEDS_ACTION", [])), 1);
  assert.equal(cardNeedsCount(card("RUNNING", [line(1, "RUNNING")])), 0);
});

test("줄 결과 답은 번호와 상태가 있어야 하고 글이 없으면 null 이다", () => {
  assert.deepEqual(
    safeSubtaskResult({
      subtaskId: 1,
      status: "SUCCEEDED",
      text: "쿠팡 결제 12건을 찾았어요",
    }),
    {
      subtaskId: 1,
      status: "SUCCEEDED",
      text: "쿠팡 결제 12건을 찾았어요",
    },
  );
  assert.deepEqual(
    safeSubtaskResult({ subtaskId: 1, status: "RUNNING", text: null }),
    { subtaskId: 1, status: "RUNNING", text: null },
  );
  assert.equal(
    safeSubtaskResult({ subtaskId: "1", status: "SUCCEEDED" }),
    null,
  );
  assert.equal(
    safeSubtaskResult({ subtaskId: 1, status: "SUCCEEDED", text: 3 }),
    null,
  );
});

test("시간이 지난 줄을 읽고 「시간이 지났어요」 로 보이며, 그 줄은 확인할 일로 세지 않는다", () => {
  const [timed] = safeSubtaskLines([
    {
      subtaskId: 4,
      name: "두유 주문",
      state: "TIMED_OUT",
      offerIds: ["0f0e0d0c-0b0a-4908-8706-050403020100", 7],
    },
  ]);
  assert.equal(timed.state, "TIMED_OUT");
  assert.equal(subtaskStateText(timed), "시간이 지났어요");
  assert.equal(subtaskOpen(timed), true, "끝나지 않은 줄이라 그만둘 수 있다");
  assert.deepEqual(
    timed.offerIds,
    ["0f0e0d0c-0b0a-4908-8706-050403020100"],
    "글이 아닌 번호는 버린다",
  );
  assert.deepEqual(
    safeSubtaskLines([{ subtaskId: 1, name: "진행 줄", state: "RUNNING" }])[0]
      .offerIds,
    [],
    "목록이 아니면 빈 목록이다",
  );
  assert.equal(
    cardNeedsCount(
      card("NEEDS_ACTION", [line(1, "NEEDS_ACTION"), line(2, "TIMED_OUT")]),
    ),
    1,
    "확인 필요 줄만 센다",
  );
  assert.equal(cardNeedsCount(card("TIMED_OUT", [line(1, "TIMED_OUT")])), 0);
});

test("시간 지남 줄의 까닭은 브라우저 차례 포기만 읽고, 없거나 모르는 값이면 null 이다", () => {
  const [browser, unknown, none] = safeSubtaskLines([
    {
      subtaskId: 1,
      name: "브라우저 포기",
      state: "TIMED_OUT",
      timedOut: "BROWSER",
    },
    {
      subtaskId: 2,
      name: "모르는 까닭",
      state: "TIMED_OUT",
      timedOut: "OTHER",
    },
    { subtaskId: 3, name: "까닭 없음", state: "TIMED_OUT" },
  ]);
  assert.equal(browser.timedOut, "BROWSER");
  assert.equal(unknown.timedOut, null);
  assert.equal(none.timedOut, null);
});

test("로그인 만료로 멈춘 줄에서 원인이 된 줄 번호를 읽는다", () => {
  const [expired] = safeSubtaskLines([
    line(2, "TIMED_OUT", { timedOut: "LOGIN", loginExpiredSubtaskId: 1 }),
  ]);
  assert.equal(expired.timedOut, "LOGIN");
  assert.equal(expired.loginExpiredSubtaskId, 1);
});

test("로그인 만료로 끝난 일은 그만둘 수 없고 상품 선택이 남으면 해당 줄만 그만둘 수 있다", () => {
  const expired = line(1, "TIMED_OUT", {
    timedOut: "LOGIN",
    loginExpiredSubtaskId: 1,
  });
  const skipped = line(2, "SKIPPED", { loginExpiredSubtaskId: 1 });
  const done = card("TIMED_OUT", [expired, skipped]);
  assert.equal(taskStoppable(done), false);
  assert.equal(workCountText(done), "2건 중 1건 시간 지남, 1건 못 함");
  assert.equal(subtaskOpen(expired), false);
  const pending = card("TIMED_OUT", [expired, skipped, line(3, "TIMED_OUT")]);
  assert.equal(taskStoppable(pending), true);
  const [stopped] = withStopped(
    [{ ...pending, taskId: null, workId: 3, asks: [] } as TaskCard],
    new Set(["work:3"]),
  );
  assert.deepEqual(
    stopped.subtasks.map((row) => row.state),
    ["TIMED_OUT", "SKIPPED", "STOPPED"],
  );
});
