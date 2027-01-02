import assert from "node:assert/strict";
import { test } from "node:test";
import { taskCardKey, type TaskCard } from "../../src/lib/task-card.ts";
import type { SubtaskLine } from "../../src/lib/work-card.ts";
import type { ReportField } from "../../src/lib/work-report.ts";
import { workStrip, workStripLabel } from "../../src/lib/work-strip.ts";

/** 입력창 위 진행 띠의 값을 본다(docs/features/agent/work-in-view/spec.md 의 REQ4, REQ5, DECISION7, DECISION12, DECISION20). */

const NOW = Date.parse("2026-12-14T10:04:00Z");
const STARTED = "2026-12-14T10:00:00Z";

function line(
  subtaskId: number,
  state: SubtaskLine["state"],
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
    report: null,
    stepCount: 0,
    asks: [],
    lastStepAt: null,
    ...extra,
  };
}

function work(
  workId: number,
  state: TaskCard["state"],
  extra: Partial<TaskCard> = {},
): TaskCard {
  return {
    taskId: null,
    workId,
    answerExecutionId: workId * 10,
    anchorMessageId: null,
    summarizing: false,
    resultDelivery: null,
    state,
    agent: null,
    startedAt: STARTED,
    handoffIds: [],
    approvalIds: [],
    resultMessageId: null,
    resultExecutionId: null,
    progress: null,
    subtasks: [line(workId * 100, state === "PLAN" ? "QUEUED" : "RUNNING")],
    workTitle: null,
    title: `일 ${workId}`,
    partial: false,
    plan: null,
    conditions: null,
    movedAt: null,
    movedAfterMessageId: null,
    delegationIds: [],
    asks: [],
    ...extra,
  };
}

function field(name: string, state: ReportField["state"]): ReportField {
  return {
    name,
    before: null,
    after: null,
    state,
    waitLabel: null,
    sensitive: false,
    stage: null,
  };
}

const offscreen = (...cards: TaskCard[]) => new Set(cards.map(taskCardKey));

test("화면 밖 진행 중 카드 하나는 이름, 단계 보고의 지금 단계, 마지막 동작, 맡긴 시각부터 지난 시간을 보인다", () => {
  const buying = work(1, "RUNNING", {
    title: "구매 준비",
    progress: { text: "판매처 옵션 목록을 읽는 중", toolName: null },
    subtasks: [
      line(100, "RUNNING", {
        report: {
          kind: null,
          basis: null,
          summary: null,
          fields: [
            field("상품 고르기", "applied"),
            field("옵션 확인", "not_yet"),
            field("주문", "not_yet"),
          ],
          nextAction: null,
          view: null,
          steps: true,
        },
      }),
    ],
  });
  const strip = workStrip([buying], offscreen(buying), NOW);
  assert.deepEqual(strip, {
    key: "work:1",
    needsAction: false,
    name: "구매 준비",
    stage: "2/3 옵션 확인",
    last: "판매처 옵션 목록을 읽는 중",
    elapsed: "4분째",
    more: 0,
  });
  assert.equal(
    workStripLabel(strip!),
    "구매 준비, 2/3 옵션 확인, 판매처 옵션 목록을 읽는 중, 4분째",
  );
});

test("카드 머리가 화면 안이면 띠는 숨는다", () => {
  const buying = work(1, "RUNNING");
  assert.equal(workStrip([buying], new Set(), NOW), null);
});

test("단계 보고 없이 하위 작업이 둘 이상이면 하위 작업 수가 분모이고 진행 중인 줄 이름이 단계다. 하나짜리면 단계 자리를 비운다", () => {
  const multi = work(1, "RUNNING", {
    workTitle: "장보기",
    subtasks: [
      line(1, "SUCCEEDED", { name: "쿠팡 조회" }),
      line(2, "RUNNING", { name: "컬리 조회" }),
      line(3, "QUEUED", { name: "비교" }),
    ],
  });
  assert.equal(
    workStrip([multi], offscreen(multi), NOW)?.stage,
    "2/3 컬리 조회",
  );
  assert.equal(workStrip([multi], offscreen(multi), NOW)?.name, "장보기");

  const between = work(3, "RUNNING", {
    workTitle: "장보기",
    subtasks: [
      line(1, "SUCCEEDED", { name: "쿠팡 조회" }),
      line(2, "QUEUED", { name: "컬리 조회" }),
    ],
  });
  // 앞 줄이 끝나고 다음 줄이 아직 시작 전이어도 다음 줄 이름을 보인다.
  assert.equal(
    workStrip([between], offscreen(between), NOW)?.stage,
    "2/2 컬리 조회",
  );

  const single = work(2, "RUNNING", { title: "블로그 글 고치기" });
  assert.equal(workStrip([single], offscreen(single), NOW)?.stage, null);
});

test("진행 띠의 위치는 성공 여부와 달리 끝난 줄을 세고 실패, 못 함, 중단과 로그인 만료를 따로 알린다", () => {
  const terminal = [
    [line(1, "FAILED"), "실패"],
    [line(1, "SKIPPED"), "못 함"],
    [line(1, "STOPPED"), "그만둠"],
    [line(1, "TIMED_OUT", { timedOut: "LOGIN" }), "시간 지남"],
  ] as const;
  for (const [ended, reason] of terminal) {
    const multi = work(1, "RUNNING", {
      subtasks: [
        ended,
        line(2, "RUNNING", { name: "컬리 조회" }),
        line(3, "QUEUED", { name: "비교" }),
      ],
    });
    assert.equal(
      workStrip([multi], offscreen(multi), NOW)?.stage,
      `2/3 컬리 조회 · 1건 ${reason}`,
    );
  }

  const summarizing = work(2, "RUNNING", {
    summarizing: true,
    subtasks: [
      line(1, "SUCCEEDED"),
      line(2, "FAILED"),
      line(3, "SKIPPED"),
    ],
  });
  const summary = workStrip([summarizing], offscreen(summarizing), NOW);
  assert.equal(summary?.stage, "3/3 · 1건 실패, 1건 못 함");
  assert.equal(summary?.last, "결과를 정리하고 있어요");
});

test("다시 이어 갈 수 있는 시간 지남은 끝난 줄에 넣지 않는다", () => {
  const multi = work(1, "RUNNING", {
    subtasks: [
      line(1, "TIMED_OUT", { timedOut: "BROWSER" }),
      line(2, "RUNNING", { name: "컬리 조회" }),
      line(3, "QUEUED", { name: "비교" }),
    ],
  });
  assert.equal(
    workStrip([multi], offscreen(multi), NOW)?.stage,
    "1/3 컬리 조회",
  );
});

test("화면 밖 카드가 둘이면 가장 최근에 움직인 일 하나와 외 N건이고, 화면 안 카드는 세지 않는다", () => {
  const buying = work(1, "RUNNING", {
    subtasks: [line(100, "RUNNING", { lastStepAt: "2026-12-14T10:03:30Z" })],
  });
  const movie = work(2, "RUNNING", {
    subtasks: [line(200, "RUNNING", { lastStepAt: "2026-12-14T10:01:00Z" })],
  });
  const blog = work(3, "RUNNING", {
    subtasks: [line(300, "RUNNING", { lastStepAt: "2026-12-14T10:03:59Z" })],
  });
  const strip = workStrip([movie, buying, blog], offscreen(buying, movie), NOW);
  assert.equal(strip?.key, "work:1");
  assert.equal(strip?.more, 1);
});

test("마친 조작이 없는 일은 맡긴 시각으로 움직인 때를 본다", () => {
  const old = work(1, "RUNNING", {
    subtasks: [line(100, "RUNNING", { lastStepAt: "2026-12-14T10:01:00Z" })],
  });
  const fresh = work(2, "RUNNING", { startedAt: "2026-12-14T10:02:00Z" });
  assert.equal(
    workStrip([old, fresh], offscreen(old, fresh), NOW)?.key,
    "work:2",
  );
});

test("화면 밖에 사람 차례인 일이 있으면 그 일을 먼저 「확인이 필요해요」 로 보이고 지난 시간과 마지막 동작은 비운다", () => {
  const running = work(1, "RUNNING", {
    subtasks: [line(100, "RUNNING", { lastStepAt: "2026-12-14T10:03:59Z" })],
  });
  const needs = work(2, "NEEDS_ACTION", {
    title: "구매 준비",
    progress: { text: "옵션을 골라 주세요", toolName: null },
    movedAt: "2026-12-14T10:02:00Z",
  });
  const strip = workStrip([running, needs], offscreen(running, needs), NOW);
  assert.deepEqual(strip, {
    key: "work:2",
    needsAction: true,
    name: "구매 준비",
    stage: "확인이 필요해요",
    last: null,
    elapsed: null,
    more: 1,
  });
});

test("사람 차례인 일이 둘이면 가장 늦게 사람 차례가 된 일을 보인다", () => {
  const early = work(1, "NEEDS_ACTION", { movedAt: "2026-12-14T10:01:00Z" });
  const late = work(2, "NEEDS_ACTION", { movedAt: "2026-12-14T10:03:00Z" });
  assert.equal(
    workStrip([late, early], offscreen(early, late), NOW)?.key,
    "work:2",
  );
});

test("계획 카드, 시간 지남, 결제 미룸, 끝난 일은 화면 밖이어도 띠에 들지 않는다", () => {
  const cards = (
    ["PLAN", "TIMED_OUT", "DEFERRED", "SUCCEEDED", "FAILED", "STOPPED"] as const
  ).map((state, index) => work(index + 1, state));
  assert.equal(workStrip(cards, offscreen(...cards), NOW), null);
});

test("맡긴 일 카드(일 번호 없는 옛 카드)도 이름과 지난 시간으로 띠에 든다", () => {
  const legacy = work(1, "RUNNING", {
    taskId: 9,
    workId: null,
    subtasks: [],
    title: null,
    agent: { code: "shopping", name: "쇼핑 담당", icon: null, color: null },
  });
  const strip = workStrip([legacy], offscreen(legacy), NOW);
  assert.equal(strip?.key, "task:9");
  assert.equal(strip?.name, "쇼핑 담당에게 맡긴 일");
  assert.equal(strip?.stage, null);
});
