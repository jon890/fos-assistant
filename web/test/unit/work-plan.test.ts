import assert from "node:assert/strict";
import test from "node:test";
import {
  currentChoices,
  isChipValue,
  planChoiceList,
  planExpiresBeforeReset,
  planLook,
  planReady,
  safePlanChoices,
  safePlanWorkId,
  safeStartBody,
  safeWorkPlan,
  type WorkPlanQuestion,
} from "../../src/lib/work-plan.ts";
import { safeTaskCards, taskActive } from "../../src/lib/task-card.ts";
import { planPlaceOf } from "../../src/components/chat/plan-place.ts";

const QUESTIONS: WorkPlanQuestion[] = [
  { key: "budget", label: "예산(1박)", chips: ["20만 원까지", "30만 원까지"] },
  { key: "room", label: "방", chips: ["한 방 4인", "상관없음"] },
];

const PLAN = {
  state: "PLANNED",
  plannedAt: "2026-12-08T00:00:00Z",
  expiresAt: "2026-12-09T00:00:00Z",
  questions: QUESTIONS,
  known: ["다음 주 토요일", "가족 넷"],
  steps: [
    { subtaskId: 11, name: "숙소 찾고 비교하기", summary: "후보를 모은다" },
    { subtaskId: 12, name: "예약 직전까지 진행", summary: null },
  ],
};

const PLAN_CARD = {
  taskId: null,
  workId: 11,
  answerExecutionId: 3,
  anchorMessageId: null,
  state: "PLAN",
  agent: null,
  startedAt: "2026-12-08T00:00:00Z",
  handoffIds: [],
  approvalIds: [],
  resultMessageId: null,
  resultExecutionId: null,
  subtasks: [],
  workTitle: "강릉 숙소",
  plan: PLAN,
  conditions: null,
};

test("계획 카드 응답은 계약대로 읽고 진행 중으로 세지 않는다", () => {
  const read = safeTaskCards({ cards: [PLAN_CARD] });
  assert.equal(read.cards.length, 1);
  const card = read.cards[0];
  assert.equal(card.state, "PLAN");
  assert.equal(card.plan?.steps.length, 2);
  assert.equal(card.plan?.questions[0].label, "예산(1박)");
  // 위 막대의 「맡긴 일 N건」 과 「확인할 일 N건」 은 계획 카드를 세지 않는다(spec DECISION16)
  assert.equal(taskActive(card), false);
});

test("계획을 읽지 못한 계획 카드는 버린다", (t) => {
  t.mock.method(console, "warn", () => {});
  const read = safeTaskCards({
    cards: [{ ...PLAN_CARD, plan: { ...PLAN, steps: [] } }],
  });
  assert.equal(read.cards.length, 0);
});

test("시작한 일 카드의 조건 줄을 읽고, 없으면 null 이다", () => {
  const started = safeTaskCards({
    cards: [
      {
        ...PLAN_CARD,
        state: "RUNNING",
        plan: null,
        conditions: "1박 30만 원까지, 한 방 4인",
      },
      { ...PLAN_CARD, workId: 12, state: "RUNNING", plan: null },
    ],
  });
  assert.equal(started.cards[0].conditions, "1박 30만 원까지, 한 방 4인");
  assert.equal(started.cards[0].plan, null);
  assert.equal(started.cards[1].conditions, null);
});

test("시작한 일의 계획은 기한이 지나도 단계와 시작 상태를 보존한다", () => {
  const read = safeTaskCards({
    cards: [
      {
        ...PLAN_CARD,
        state: "RUNNING",
        plan: { ...PLAN, state: "STARTED" },
      },
    ],
  });
  const plan = read.cards[0].plan;
  assert.ok(plan);
  assert.deepEqual(plan.steps, PLAN.steps);
  assert.equal(
    planLook(plan, false, Date.parse(PLAN.expiresAt) + 1),
    "started",
  );
});

test("모양이 틀린 질문과 단계는 버리고 빈 known 은 뺀다", () => {
  const plan = safeWorkPlan({
    ...PLAN,
    questions: [...QUESTIONS, { key: "", label: "x" }, "bad"],
    known: ["", "가족 넷", 3],
    steps: [...PLAN.steps, { name: "번호 없음" }],
  });
  assert.equal(plan?.questions.length, 2);
  assert.deepEqual(plan?.known, ["가족 넷"]);
  assert.equal(plan?.steps.length, 2);
  assert.equal(plan?.steps[1].summary, null);
});

test("카드 모양은 읽기 전용, 시작, 접힘, 열림 순으로 정한다", () => {
  const before = Date.parse("2026-12-08T12:00:00Z");
  const after = Date.parse("2026-12-09T00:00:01Z");
  const plan = { state: "PLANNED" as const, expiresAt: PLAN.expiresAt };
  assert.equal(planLook(plan, false, before), "open");
  // 24시간이 지나면 새로 고치지 않아도 접힌다(spec REQ9)
  assert.equal(planLook(plan, false, after), "folded");
  // 읽기 전용 자리는 기한과 상태를 보지 않는다(spec REQ16)
  assert.equal(planLook(plan, true, after), "readonly");
  assert.equal(
    planLook({ ...plan, state: "UNSTARTED" }, true, before),
    "readonly",
  );
  assert.equal(
    planLook({ ...plan, state: "UNSTARTED" }, false, before),
    "folded",
  );
  assert.equal(
    planLook({ ...plan, state: "EXPIRED" }, false, before),
    "folded",
  );
});

test("다음 한국 시간 0시까지 남지 않는 계획만 한도가 채워지기 전에 접힌다", () => {
  // 한국 시간 2026-12-08 10:00 이고 다음 0시는 2026-12-08T15:00:00Z 다
  const now = Date.parse("2026-12-08T01:00:00Z");
  const closes = (expiresAt: string) =>
    planExpiresBeforeReset({ expiresAt }, now);
  assert.equal(closes("2026-12-08T06:00:00Z"), true);
  assert.equal(closes("2026-12-08T15:00:00Z"), true);
  assert.equal(closes("2026-12-08T15:00:01Z"), false);
  // UTC 날짜가 아니라 한국 시간의 날짜로 센다
  assert.equal(
    planExpiresBeforeReset(
      { expiresAt: "2026-12-09T14:00:00Z" },
      Date.parse("2026-12-08T16:00:00Z"),
    ),
    true,
  );
  assert.equal(closes("읽지 못하는 시각"), false);
});

test("질문마다 값이 있어야 시작할 수 있고 바꾼 값은 마지막 값만 남는다", () => {
  assert.equal(planReady(QUESTIONS, { budget: "20만 원까지" }), false);
  // 공백만 쓴 직접 입력은 값이 아니다
  assert.equal(
    planReady(QUESTIONS, { budget: "20만 원까지", room: "  " }),
    false,
  );
  const picked = { budget: "30만 원까지", room: "한 방 4인" };
  assert.equal(planReady(QUESTIONS, picked), true);
  // 질문이 없으면 한 번에 시작한다(spec REQ5)
  assert.equal(planReady([], {}), true);
  // 고친 계획에 없는 질문의 값은 보내지 않는다
  assert.deepEqual(
    currentChoices(QUESTIONS, {
      ...picked,
      gone: "옛 값",
      budget: " 25만 원 ",
    }),
    { budget: "25만 원", room: "한 방 4인" },
  );
});

test("고칠게요로 보낼 고르던 조건은 질문 순서대로 이름표와 값이다", () => {
  assert.deepEqual(planChoiceList(QUESTIONS, { room: "상관없음" }), [
    { label: "방", value: "상관없음" },
  ]);
  assert.equal(isChipValue(QUESTIONS[0], "20만 원까지"), true);
  assert.equal(isChipValue(QUESTIONS[0], "25만 원"), false);
});

test("시작 본문은 plannedAt 과 3개까지의 100자 이하 값만 받는다", () => {
  assert.deepEqual(safeStartBody({ plannedAt: PLAN.plannedAt }), {
    plannedAt: PLAN.plannedAt,
    choices: {},
  });
  assert.equal(safeStartBody({ plannedAt: "아님" }), null);
  assert.equal(
    safeStartBody({
      plannedAt: PLAN.plannedAt,
      choices: { a: "x".repeat(101) },
    }),
    null,
  );
  assert.equal(
    safeStartBody({
      plannedAt: PLAN.plannedAt,
      choices: { a: "1", b: "2", c: "3", d: "4" },
    }),
    null,
  );
});

test("planChoices 는 없으면 undefined, 모양이 틀리면 null 이다", () => {
  assert.equal(safePlanChoices(undefined), undefined);
  assert.deepEqual(safePlanChoices([{ label: "방", value: "상관없음" }]), [
    { label: "방", value: "상관없음" },
  ]);
  assert.equal(safePlanChoices([{ label: "방" }]), null);
  assert.equal(
    safePlanChoices(new Array(4).fill({ label: "a", value: "b" })),
    null,
  );
});

test("planWorkId 는 없으면 undefined, 양의 정수가 아니면 null 이다", () => {
  assert.equal(safePlanWorkId(undefined), undefined);
  assert.equal(safePlanWorkId(null), undefined);
  assert.equal(safePlanWorkId(88), 88);
  for (const wrong of [0, -1, 1.5, "88", {}])
    assert.equal(safePlanWorkId(wrong), null);
});

test("계획 카드 자리는 읽기 전용 대화, 이전 버전 보기, 이전 버전 답에서 읽기 전용이다", () => {
  const answer = (executionId: number, index: number, count: number) => ({
    turn: {
      id: executionId * 10,
      role: "ASSISTANT" as const,
      content: "",
      senderName: null,
      executionId,
    },
    answerVersion: { slotId: 1, index, count },
  });
  const visible = [answer(3, 0, 2), answer(4, 1, 2)];
  const base = {
    visible,
    latestView: true,
    writable: true,
    liveExecutionId: null,
  };
  // 다시 만든 답의 이전 버전에 붙은 계획은 읽기만 된다
  assert.equal(planPlaceOf(base).place({ answerExecutionId: 3 }), "readonly");
  assert.equal(planPlaceOf(base).place({ answerExecutionId: 4 }), "open");
  assert.equal(
    planPlaceOf({ ...base, writable: false }).place({ answerExecutionId: 4 }),
    "readonly",
  );
  assert.equal(
    planPlaceOf({ ...base, latestView: false }).place({ answerExecutionId: 4 }),
    "readonly",
  );
  // 계획이 붙은 답이 아직 흐르면 단추를 막는다
  assert.equal(
    planPlaceOf({ ...base, liveExecutionId: 4 }).place({
      answerExecutionId: 4,
    }),
    "streaming",
  );
});

test("질문 키가 constructor 나 __proto__ 처럼 객체의 상속 이름이어도 고르지 않은 질문으로 보고 고른 값은 제 칸에 둔다", () => {
  const questions: WorkPlanQuestion[] = [
    { key: "constructor", label: "방", chips: ["한 방"] },
    { key: "__proto__", label: "예산", chips: ["상관없음"] },
  ];
  // 빈 선택에서 상속된 값을 읽어 터지지 않고 시작할 수 없다
  assert.equal(planReady(questions, {}), false);
  const picked = {
    ...JSON.parse('{"__proto__": "상관없음"}'),
    constructor: "한 방",
  };
  assert.equal(planReady(questions, picked), true);
  assert.deepEqual(planChoiceList(questions, picked), [
    { label: "방", value: "한 방" },
    { label: "예산", value: "상관없음" },
  ]);
  assert.equal(
    Object.hasOwn(currentChoices(questions, picked), "__proto__"),
    true,
  );
});
