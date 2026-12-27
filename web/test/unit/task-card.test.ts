import assert from "node:assert/strict";
import test from "node:test";
import {
  keepEndedLines,
  originalRequest,
  safeTaskCards,
  safeTaskStop,
  taskActive,
  taskCardKey,
  taskCardName,
  taskElapsedText,
  taskEnded,
  taskMenu,
  taskStoppable,
  taskProgressLine,
  taskStateText,
  taskStopNotice,
  withStopped,
  type TaskCard,
  waitingKeys,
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

test("카드 목록은 계약대로 읽고 모양이 틀린 카드는 버리며 버린 수를 남긴다", (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const read = safeTaskCards({
    cards: [
      CARD,
      { ...CARD, state: "DEFERRED" },
      { ...CARD, state: "WEIRD" },
      { taskId: "x" },
    ],
    recheckAt: "2026-11-29T00:00:30Z",
  });
  // 결제를 나중에 하기로 내린 카드(payment-handoff 스펙 REQ8)도 버리지 않는다.
  assert.deepEqual(
    read.cards.map((card) => card.state),
    [CARD.state, "DEFERRED"],
  );
  assert.deepEqual(read.cards[0].handoffIds, ["h1"]);
  assert.equal(read.recheckAt, "2026-11-29T00:00:30Z");
  assert.deepEqual(safeTaskCards(null), {
    cards: [],
    failedDeliveries: [],
    recheckAt: null,
    elsewhere: [],
  });
  assert.deepEqual(
    warn.mock.calls.map((call) => call.arguments[0]),
    [
      "[control-plane] stage=shape path=/api/v1/chat/conversations/:id/tasks dropped=2",
    ],
  );
});

test("다른 대화의 기다리는 것은 공개 번호와 제목, 0 이상의 정수 수가 있는 줄만 읽고 버린 수를 남긴다", (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const line = {
    conversationId: "0190f5b4-0000-7000-8000-0000000000aa",
    title: "지난 쇼핑",
    approvals: 2,
    handoffs: 1,
  };
  const read = safeTaskCards({
    cards: [],
    recheckAt: null,
    elsewhere: [
      line,
      { ...line, conversationId: "not-a-uuid" },
      { ...line, approvals: -1 },
      { ...line, handoffs: 1.5 },
      { ...line, title: null },
    ],
  });
  assert.deepEqual(read.elsewhere, [line]);
  assert.deepEqual(safeTaskCards({ cards: [] }).elsewhere, []);
  assert.deepEqual(
    warn.mock.calls.map((call) => call.arguments[0]),
    [
      "[control-plane] stage=shape path=/api/v1/chat/conversations/:id/tasks dropped=4",
    ],
  );
});

test("진행 중과 확인 필요만 「맡긴 일 N건」 에 세고 끝난 카드는 뺀다", () => {
  assert.equal(taskActive({ ...CARD, state: "RUNNING" } as never), true);
  assert.equal(taskActive({ ...CARD, state: "NEEDS_ACTION" } as never), true);
  for (const state of ["SUCCEEDED", "FAILED", "STOPPED", "DEFERRED"])
    assert.equal(taskActive({ ...CARD, state } as never), false);
});

test("상태 글은 정해 둔 문구다", () => {
  assert.equal(taskStateText("NEEDS_ACTION"), "확인 필요");
  assert.equal(taskStateText("SUCCEEDED"), "끝났어요");
  assert.equal(taskStateText("FAILED"), "실패했어요");
  assert.equal(taskStateText("STOPPED"), "그만뒀어요");
  assert.equal(taskStateText("DEFERRED"), "나중에 하기로 했어요");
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

test("「다시 맡기기」 의 원래 요청은 카드 단추가 만든 글을 건너뛰고 그 앞의 사람 메시지다", () => {
  const turns = [
    { role: "USER", content: "운동화 찾아 줘" },
    { role: "ASSISTANT", content: "로그인해 주세요", executionId: 2 },
    {
      role: "USER",
      content: "마쳤어요",
      parts: [{ pendingId: 1, length: 4, sentAt: "", card: true }],
    },
    { role: "ASSISTANT", content: "맡겼어요", executionId: 3 },
  ];
  assert.equal(originalRequest(turns, 3), "운동화 찾아 줘");
});

test("「다시 맡기기」 의 원래 요청은 사람 글과 카드 글이 한 행에 섞였으면 사람 글만이다", () => {
  const turns = [
    {
      role: "USER",
      content: "마쳤어요\n\n검은색으로 해 줘",
      parts: [
        { pendingId: 1, length: 4, sentAt: "", card: true },
        { pendingId: 2, length: 9, sentAt: "" },
      ],
    },
    { role: "ASSISTANT", content: "맡겼어요", executionId: 3 },
  ];
  assert.equal(originalRequest(turns, 3), "검은색으로 해 줘");
});

test("카드의 한 줄은 중간 안내가 있으면 그 글, 없으면 마지막 도구의 도는 문구다", () => {
  const read = safeTaskCards({
    cards: [
      {
        ...CARD,
        progress: { text: "3개 찾았어요", toolName: null, connector: null },
      },
      {
        ...CARD,
        taskId: 8,
        progress: { text: null, toolName: "web_search", connector: null },
      },
      {
        ...CARD,
        taskId: 9,
        progress: {
          text: null,
          toolName: "mcp__naver_shopping__search_products",
          connector: { service: "네이버 쇼핑", title: "상품 검색" },
        },
      },
      { ...CARD, taskId: 10, progress: { text: null, toolName: null } },
      { ...CARD, taskId: 11, progress: "이상한 값" },
    ],
    recheckAt: null,
  });
  assert.deepEqual(
    read.cards.map((card) => taskProgressLine(card.progress)),
    [
      { interim: true, text: "3개 찾았어요" },
      { interim: false, text: "검색하고 있어요" },
      { interim: false, text: "네이버 쇼핑 · 상품 검색" },
      null,
      null,
    ],
  );
  assert.equal(safeTaskCards({ cards: [CARD] }).cards[0].progress, null);
  // 확인 필요처럼 멈춰 기다리는 카드는 끝난 꼴의 문구다.
  assert.deepEqual(
    taskProgressLine(
      { text: null, toolName: "web_search", connector: null },
      false,
    ),
    { interim: false, text: "검색했어요" },
  );
});

test("「⋯」 의 그만두기는 진행 중과 확인 필요 카드에만 있고 끝난 카드에는 진행 내역 보기만 있다", () => {
  assert.deepEqual(taskMenu({ state: "RUNNING" }), ["history", "stop"]);
  assert.deepEqual(taskMenu({ state: "NEEDS_ACTION" }), ["history", "stop"]);
  for (const state of ["SUCCEEDED", "FAILED", "STOPPED"] as const)
    assert.deepEqual(taskMenu({ state: state }), ["history"], state);
});

test("그만두기 답은 계약대로 읽고 틀린 답은 버리며, 틀린 카드는 카드만 비운다", () => {
  const read = safeTaskStop({ result: "ALREADY_ENDED", card: CARD });
  assert.equal(read?.result, "ALREADY_ENDED");
  assert.equal(read?.card?.taskId, 7);
  assert.equal(
    safeTaskStop({ result: "STOPPED", card: { taskId: "x" } })?.card,
    null,
  );
  assert.equal(safeTaskStop({ result: "GONE", card: CARD }), null);
  assert.equal(safeTaskStop(["STOPPED"]), null);
});

test("그만두기 답의 한 줄은 이미 끝남과 마무리 중에만 있다", () => {
  assert.equal(taskStopNotice("ALREADY_ENDED"), "이미 끝났어요");
  assert.equal(
    taskStopNotice("APPROVED_RUNNING"),
    "승인한 작업을 마무리하는 중이에요",
  );
  assert.equal(taskStopNotice("STOPPED"), null);
});

test("그만둔 번호의 카드는 진행 중이나 확인 필요로 읽혀도 그만둔 카드로 접히고, 끝남과 실패는 서버 값을 따른다", () => {
  const running = safeTaskCards({ cards: [CARD] }).cards[0] as TaskCard;
  const [stopped] = withStopped([running], new Set(["task:7"]));
  assert.equal(stopped.state, "STOPPED");
  assert.deepEqual(stopped.handoffIds, []);
  assert.equal(stopped.progress, null);
  const [succeeded] = withStopped(
    [{ ...running, state: "SUCCEEDED" }],
    new Set(["task:7"]),
  );
  assert.equal(succeeded.state, "SUCCEEDED");
  const [other] = withStopped([running], new Set(["work:7"]));
  assert.equal(
    other.state,
    "RUNNING",
    "같은 번호라도 일 카드 열쇠는 맡긴 일 카드를 고르지 않는다",
  );
});

const WORK_CARD = {
  taskId: null,
  workId: 7,
  answerExecutionId: 3,
  anchorMessageId: null,
  state: "RUNNING",
  agent: null,
  startedAt: "2026-12-04T00:00:00Z",
  handoffIds: [],
  approvalIds: [],
  resultMessageId: null,
  resultExecutionId: null,
  summarizing: true,
  resultDelivery: { deliveryId: 31, status: "FAILED" },
  subtasks: [
    {
      subtaskId: 1,
      name: "운동화 찾기",
      state: "RUNNING",
      handoffIds: [],
      approvalIds: [],
    },
    {
      subtaskId: 2,
      name: "가격 비교",
      state: "QUEUED",
      handoffIds: [],
      approvalIds: [],
    },
  ],
};

test("일 카드는 붙을 메시지가 없어도 받고, 실행 카드는 붙을 메시지가 없으면 버린다", (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const read = safeTaskCards({
    cards: [
      WORK_CARD,
      { ...WORK_CARD, workId: null },
      { ...WORK_CARD, workId: 8, answerExecutionId: null },
      { ...WORK_CARD, workId: 9, answerExecutionId: null, anchorMessageId: 40 },
      { ...CARD, answerExecutionId: null },
    ],
  });
  assert.deepEqual(
    read.cards.map((card) => [
      card.taskId,
      card.workId,
      card.answerExecutionId,
      card.anchorMessageId,
    ]),
    [
      [null, 7, 3, null],
      [null, 8, null, null],
      [null, 9, null, 40],
    ],
  );
  assert.equal(read.cards[0].summarizing, true);
  assert.deepEqual(read.cards[0].resultDelivery, {
    deliveryId: 31,
    status: "FAILED",
  });
  assert.deepEqual(
    warn.mock.calls.map((call) => call.arguments[0]),
    [
      "[control-plane] stage=shape path=/api/v1/chat/conversations/:id/tasks dropped=2",
    ],
  );
});

test("카드 열쇠는 맡긴 일 카드와 일 카드를 다른 글로 가른다", () => {
  assert.equal(taskCardKey({ taskId: 7, workId: null }), "task:7");
  assert.equal(taskCardKey({ taskId: null, workId: 7 }), "work:7");
});

test("대화 끝의 다시 전달 묶음은 번호와 상태가 있는 것만 읽는다", (t) => {
  t.mock.method(console, "warn", () => {});
  const read = safeTaskCards({
    cards: [],
    failedDeliveries: [
      { deliveryId: 12, status: "FAILED" },
      { deliveryId: "x", status: "FAILED" },
      { status: "STOPPED" },
      { deliveryId: 13, status: "STOPPED", afterMessageId: 40 },
    ],
  });
  assert.deepEqual(read.failedDeliveries, [
    { deliveryId: 12, status: "FAILED" },
    { deliveryId: 13, status: "STOPPED", afterMessageId: 40 },
  ]);
});

test("일 카드의 메뉴에는 진행 내역이 없고, 결과를 정리하는 중이면 그 글이 한 줄이다", () => {
  assert.deepEqual(taskMenu({ state: "RUNNING" }, true), ["stop"]);
  assert.deepEqual(taskMenu({ state: "SUCCEEDED" }, true), []);
  assert.deepEqual(taskProgressLine(null, true, true), {
    interim: false,
    text: "결과를 정리하고 있어요",
  });
});

test("카드가 보는 맡긴 실행 번호를 읽고, 번호가 아닌 값은 버린다(agent-avatar 설계 DECISION11)", () => {
  const base = {
    taskId: 11,
    answerExecutionId: 10,
    state: "RUNNING",
    agent: null,
    startedAt: "2026-12-04T00:00:00Z",
  };
  const read = safeTaskCards({
    cards: [
      { ...base, delegationIds: [11, 12, "x"] },
      { ...base, taskId: 13, delegationIds: [] },
    ],
  });
  assert.deepEqual(
    read.cards.map((card) => card.delegationIds),
    [[11, 12], []],
  );
});

test("N분째는 시작 뒤 1분부터 분 단위로, 한 시간부터 시간 단위로 센다", () => {
  const started = "2026-12-04T00:00:00Z";
  const at = (seconds: number) => Date.parse(started) + seconds * 1000;
  assert.equal(taskElapsedText(started, at(59)), null);
  assert.equal(taskElapsedText(started, at(60)), "1분째");
  assert.equal(taskElapsedText(started, at(60 * 60 - 1)), "59분째");
  assert.equal(taskElapsedText(started, at(60 * 60)), "1시간째");
  assert.equal(taskElapsedText(started, at(-30)), null);
  assert.equal(taskElapsedText("잘못된 시각", at(600)), null);
});

test("카드 머리는 작업 이름이 있으면 그것을, 없으면 에이전트 이름으로 보인다", () => {
  const read = safeTaskCards({
    cards: [
      { ...CARD, title: "  두유 주문 " },
      { ...CARD, taskId: 8, title: "   " },
      { ...CARD, taskId: 9, title: 3 },
      { ...CARD, taskId: 10 },
    ],
  }).cards;
  assert.deepEqual(
    read.map((card) => card.title),
    ["두유 주문", null, null, null],
  );
  assert.equal(taskCardName(read[0], "쇼핑 담당"), "두유 주문");
  assert.equal(taskCardName(read[1], "쇼핑 담당"), "쇼핑 담당에게 맡긴 일");
});

test("그만둔 큰 작업 카드는 끝나지 않은 줄만 그만둠으로 바꾸고 그 줄의 넘기기와 한 줄을 비운다", (t) => {
  t.mock.method(console, "warn", () => {});
  const card = safeTaskCards({
    cards: [
      {
        ...WORK_CARD,
        state: "NEEDS_ACTION",
        subtasks: [
          {
            subtaskId: 1,
            name: "올리브영 조회",
            state: "SUCCEEDED",
            handoffIds: [],
            approvalIds: [],
          },
          {
            subtaskId: 2,
            name: "쿠팡 조회",
            state: "NEEDS_ACTION",
            progress: { text: "로그인을 기다려요", toolName: null },
            handoffIds: ["h2"],
            approvalIds: ["a2"],
          },
          {
            subtaskId: 3,
            name: "가계부에 넣기",
            state: "WAITING_PREVIOUS",
            handoffIds: [],
            approvalIds: [],
          },
        ],
      },
    ],
  }).cards[0];
  const [stopped] = withStopped([card], new Set(["work:7"]));
  assert.deepEqual(
    stopped.subtasks.map((line) => [
      line.state,
      line.progress,
      line.handoffIds,
      line.approvalIds,
    ]),
    [
      ["SUCCEEDED", null, [], []],
      ["STOPPED", null, [], ["a2"]],
      ["STOPPED", null, [], []],
    ],
  );
});

test("줄 그만두기 답이 늦게 와도 화면에서 이미 끝난 줄은 진행 중으로 돌아가지 않는다", (t) => {
  t.mock.method(console, "warn", () => {});
  const [shown] = safeTaskCards({ cards: [WORK_CARD] }).cards;
  const lines = (states: string[]) =>
    shown.subtasks.map((line, index) => ({
      ...line,
      state: states[index],
    })) as TaskCard["subtasks"];
  // 화면은 두 번째 줄을 그만둔 뒤이고, 첫 번째 줄을 그만둔 답이 늦게 와 두 번째 줄을 아직 진행 중으로 읽는다.
  const kept = keepEndedLines(
    { ...shown, subtasks: lines(["RUNNING", "STOPPED"]) },
    { ...shown, summarizing: false, subtasks: lines(["STOPPED", "RUNNING"]) },
  );
  assert.deepEqual(
    kept.subtasks.map((line) => line.state),
    ["STOPPED", "STOPPED"],
  );
  // 줄이 아닌 칸은 답을 따른다.
  assert.equal(kept.summarizing, false);
});

test("시간이 지난 카드는 「맡긴 일 N건」 에 세지 않지만 「⋯」 에서 그만둘 수 있고 머리 글은 「시간이 지났어요」 다", () => {
  const { cards } = safeTaskCards({
    cards: [
      {
        workId: 3,
        state: "TIMED_OUT",
        startedAt: "2026-12-08T00:00:00Z",
        subtasks: [],
      },
    ],
  });
  assert.equal(cards.length, 1, "시간 지남 카드를 버리지 않는다");
  assert.equal(taskActive(cards[0]), false);
  assert.equal(taskStoppable(cards[0]), true);
  assert.deepEqual(taskMenu({ state: "TIMED_OUT" }, true), ["stop"]);
  assert.deepEqual(taskMenu({ state: "TIMED_OUT" }), ["history", "stop"]);
  assert.equal(taskStateText("TIMED_OUT"), "시간이 지났어요");
});

test("끝난 카드는 끝남, 실패, 그만둠과 로그인 만료뿐이고 시작 전 계획과 나중에 하기로 한 카드는 끝나지 않았다", () => {
  for (const state of ["SUCCEEDED", "FAILED", "STOPPED"] as const)
    assert.equal(taskEnded({ state }), true, state);
  for (const state of [
    "RUNNING",
    "NEEDS_ACTION",
    "TIMED_OUT",
    "PLAN",
    "DEFERRED",
  ] as const)
    assert.equal(taskEnded({ state }), false, state);
  // 로그인 만료는 줄이 모두 끝난 시간 지남이다.
  const [line] = safeTaskCards({
    cards: [
      {
        ...CARD,
        taskId: null,
        workId: 1,
        state: "TIMED_OUT",
        subtasks: [
          {
            subtaskId: 1,
            name: "주문 찾기",
            agent: CARD.agent,
            state: "TIMED_OUT",
            timedOut: "LOGIN",
            handoffIds: [],
            approvalIds: [],
          },
        ],
      },
    ],
  }).cards;
  assert.equal(line.subtasks.length, 1);
  assert.equal(taskEnded(line), true);
});

test("확인할 것의 열쇠는 승인과 넘기기의 수만큼, 전달 실패는 하나씩 생기고 수가 줄면 빠지기만 한다", () => {
  const line = { conversationId: "a", title: "점검", handoffs: 1 };
  const failedDeliveries = [{ deliveryId: 7, status: "FAILED" }];
  const two = waitingKeys({
    elsewhere: [{ ...line, approvals: 2 }],
    failedDeliveries,
  });
  assert.deepEqual(two, [
    "approval:a:0",
    "approval:a:1",
    "handoff:a:0",
    "delivery:7:FAILED",
  ]);
  const one = waitingKeys({
    elsewhere: [{ ...line, approvals: 1 }],
    failedDeliveries: [],
  });
  assert.deepEqual(
    one.filter((key) => !two.includes(key)),
    [],
  );
});
