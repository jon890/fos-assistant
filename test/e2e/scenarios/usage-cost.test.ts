/**
 * 사용량 구간 계산이 자정, 월말, 연말에도 같은 시나리오 실행을 세는지 본다.
 *
 * <p>서버를 띄우지 않는다. 시각은 #3709 실패와 같은 서비스 시간대(Asia/Seoul, UTC+9)다.
 * 추천과 요약은 합성 실행기의 입력 표지로 구분한다.
 */
import assert from "node:assert/strict";
import test from "node:test";
import {
  ROOM_SUMMARY_MARK,
  STARTER_MARK,
} from "../fake-hermes/scenario-fixtures.ts";
import {
  countMarks,
  detachedAccountingError,
  finishedInMonth,
  serviceDate,
  serviceMonth,
  splitUsageWindow,
  USAGE_SERVICE_ZONE,
  type UsageMarkText,
  type WindowExecution,
} from "./usage-window.ts";

const ZONE = USAGE_SERVICE_ZONE;
const MARKS: UsageMarkText = {
  starter: STARTER_MARK,
  summary: ROOM_SUMMARY_MARK,
};
/** 시나리오가 기대는 추천 실행 수다. */
const EXPECTED_STARTERS = 1;

function execution(
  id: number,
  startedAt: string,
  conversationId: string | null,
  status = "SUCCEEDED",
  input = "",
): WindowExecution {
  return {
    id,
    conversationId,
    startedAt,
    status,
    input,
  };
}

function ids(executions: readonly { id: number }[]): number[] {
  return executions.map((item) => item.id).sort((left, right) => left - right);
}

function rowMarks(executions: readonly WindowExecution[]) {
  return countMarks(
    executions.map((item) => item.input ?? ""),
    MARKS,
  );
}

test("서비스 시간대의 자정과 월말과 연말을 날짜와 달로 읽는다", () => {
  // 2026-12-28 23:59:56 KST, 그리고 다음 날 00:00:00.049 KST.
  assert.equal(serviceDate("2026-12-28T14:59:56.347Z", ZONE), "2026-12-28");
  assert.equal(serviceDate("2026-12-28T15:00:00.049Z", ZONE), "2026-12-29");
  assert.equal(serviceMonth("2026-01-31T14:50:00.000Z", ZONE), "2026-01");
  assert.equal(serviceMonth("2026-01-31T15:10:00.000Z", ZONE), "2026-02");
  assert.equal(serviceMonth("2026-12-31T14:50:00.000Z", ZONE), "2026-12");
  assert.equal(serviceMonth("2026-12-31T15:10:00.000Z", ZONE), "2027-01");
});

test("같은 날이면 표지 없는 대화 없는 실행을 날 바뀜 요약으로 빼지 않는다", () => {
  const split = splitUsageWindow(
    [
      execution(1, "2026-12-28T14:59:00.000Z", null),
      execution(2, "2026-12-28T14:59:30.000Z", "room", "SUCCEEDED", "안녕"),
      execution(3, "2026-12-28T14:59:40.000Z", null),
    ],
    "2026-12-28T14:50:00.000Z",
    MARKS,
    ZONE,
  );
  assert.deepEqual(ids(split.scenario), [1, 2, 3]);
  assert.deepEqual(split.dayRollSummaries, []);
  assert.deepEqual(split.unmarked, []);
});

test("자정을 넘기면 요약 표지만 시나리오 건수에서 빠지고 추천 표지는 남는다", () => {
  const countedFrom = "2026-12-28T14:50:00.000Z";
  const starter = execution(
    1,
    "2026-12-28T14:59:56.347Z",
    null,
    "SUCCEEDED",
    STARTER_MARK,
  );
  const before = execution(
    2,
    "2026-12-28T14:59:58.000Z",
    "room",
    "SUCCEEDED",
    "오늘 할 일",
  );
  const summary = execution(
    3,
    "2026-12-28T15:00:00.010Z",
    null,
    "SUCCEEDED",
    ROOM_SUMMARY_MARK,
  );
  const after = execution(
    4,
    "2026-12-28T15:00:00.049Z",
    "room",
    "SUCCEEDED",
    "이어서",
  );
  const executions = [starter, before, summary, after];
  const split = splitUsageWindow(executions, countedFrom, MARKS, ZONE);
  assert.notEqual(executions.length, split.scenario.length);
  assert.deepEqual(ids(split.scenario), [1, 2, 4]);
  assert.deepEqual(ids(split.dayRollSummaries), [3]);
  assert.deepEqual(split.unmarked, []);
  assert.equal(
    detachedAccountingError(2, rowMarks(executions), EXPECTED_STARTERS),
    null,
  );
});

test("자정을 넘겼어도 요약 표지가 없으면 추천을 요약으로 빼지 않는다", () => {
  const split = splitUsageWindow(
    [
      execution(1, "2026-12-28T14:59:56.347Z", null, "SUCCEEDED", STARTER_MARK),
      execution(2, "2026-12-28T14:59:58.000Z", "room", "SUCCEEDED", "오늘"),
      execution(3, "2026-12-28T15:00:00.049Z", "room", "SUCCEEDED", "내일"),
    ],
    "2026-12-28T14:50:00.000Z",
    MARKS,
    ZONE,
  );
  assert.deepEqual(ids(split.scenario), [1, 2, 3]);
  assert.deepEqual(split.dayRollSummaries, []);
  assert.deepEqual(split.unmarked, []);
});

test("요약 표지가 추천보다 앞이어도 추천을 요약으로 빼지 않는다", () => {
  const summary = execution(
    1,
    "2026-12-28T14:59:50.000Z",
    null,
    "SUCCEEDED",
    ROOM_SUMMARY_MARK,
  );
  const starter = execution(
    3,
    "2026-12-28T15:00:00.049Z",
    null,
    "SUCCEEDED",
    STARTER_MARK,
  );
  const executions = [
    summary,
    execution(2, "2026-12-28T14:59:58.000Z", "room", "SUCCEEDED", "오늘"),
    starter,
    execution(4, "2026-12-28T15:00:00.080Z", "room", "SUCCEEDED", "내일"),
  ];
  const forward = splitUsageWindow(
    executions,
    "2026-12-28T14:50:00.000Z",
    MARKS,
    ZONE,
  );
  const reversed = splitUsageWindow(
    [...executions].reverse(),
    "2026-12-28T14:50:00.000Z",
    MARKS,
    ZONE,
  );
  assert.deepEqual(ids(forward.scenario), [2, 3, 4]);
  assert.deepEqual(ids(forward.dayRollSummaries), [summary.id]);
  assert.deepEqual(ids(reversed.scenario), ids(forward.scenario));
  assert.deepEqual(
    ids(reversed.dayRollSummaries),
    ids(forward.dayRollSummaries),
  );
  assert.equal(
    forward.scenario.some((item) => item.id === starter.id),
    true,
  );
  assert.equal(
    detachedAccountingError(2, rowMarks(executions), EXPECTED_STARTERS),
    null,
  );
});

test("추천이 없고 요약만 있으면 시나리오 11건으로 세지 않고 추천 검사가 실패한다", () => {
  const chats = Array.from({ length: 10 }, (_, index) =>
    execution(
      index + 1,
      index < 5
        ? `2026-12-28T14:59:${String(index).padStart(2, "0")}.000Z`
        : `2026-12-28T15:00:${String(index).padStart(2, "0")}.000Z`,
      "room",
      "SUCCEEDED",
      `대화 ${index}`,
    ),
  );
  const summary = execution(
    11,
    "2026-12-28T15:00:00.010Z",
    null,
    "SUCCEEDED",
    ROOM_SUMMARY_MARK,
  );
  const executions = [...chats, summary];
  const split = splitUsageWindow(
    executions,
    "2026-12-28T14:40:00.000Z",
    MARKS,
    ZONE,
  );
  assert.equal(split.scenario.length, 10);
  assert.deepEqual(ids(split.dayRollSummaries), [11]);
  assert.notEqual(split.scenario.length, 11);
  assert.match(
    detachedAccountingError(1, rowMarks(executions), EXPECTED_STARTERS) ?? "",
    /추천 실행이 1건이어야 하는데 0건이다/,
  );
});

test("추천이 둘이고 요약이 하나면 여분 추천을 요약으로 넘겨 11건을 맞추지 않는다", () => {
  const chats = Array.from({ length: 10 }, (_, index) =>
    execution(
      index + 1,
      index < 5
        ? `2026-12-28T14:59:${String(10 + index).padStart(2, "0")}.000Z`
        : `2026-12-28T15:01:${String(index).padStart(2, "0")}.000Z`,
      "room",
      "SUCCEEDED",
      `대화 ${index}`,
    ),
  );
  const executions = [
    ...chats,
    execution(11, "2026-12-28T14:59:56.347Z", null, "SUCCEEDED", STARTER_MARK),
    execution(12, "2026-12-28T15:00:02.000Z", null, "SUCCEEDED", STARTER_MARK),
    execution(
      13,
      "2026-12-28T15:00:03.000Z",
      null,
      "SUCCEEDED",
      ROOM_SUMMARY_MARK,
    ),
  ];
  const split = splitUsageWindow(
    [...executions].reverse(),
    "2026-12-28T14:40:00.000Z",
    MARKS,
    ZONE,
  );
  assert.deepEqual(
    ids(split.scenario),
    [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12],
  );
  assert.deepEqual(ids(split.dayRollSummaries), [13]);
  assert.equal(split.scenario.length, 12);
  assert.notEqual(split.scenario.length, 11);
  assert.match(
    detachedAccountingError(3, rowMarks(executions), EXPECTED_STARTERS) ?? "",
    /추천 실행이 1건이어야 하는데 2건이다/,
  );
});

test("월말을 넘기면 이번 달 합계는 그 달에 시작한 실행만 세고 요약 표지는 시나리오에서 빠진다", () => {
  const countedFrom = "2026-01-31T14:40:00.000Z";
  const january = [
    execution(1, "2026-01-31T14:50:00.000Z", null, "SUCCEEDED", STARTER_MARK),
    execution(2, "2026-01-31T14:55:00.000Z", "room", "SUCCEEDED", "1월"),
  ];
  const february = [
    execution(
      3,
      "2026-01-31T15:00:10.000Z",
      null,
      "SUCCEEDED",
      ROOM_SUMMARY_MARK,
    ),
    execution(4, "2026-01-31T15:10:00.000Z", "room", "SUCCEEDED", "2월"),
  ];
  const executions = [...january, ...february];
  const split = splitUsageWindow(executions, countedFrom, MARKS, ZONE);
  assert.deepEqual(ids(split.scenario), [1, 2, 4]);
  assert.deepEqual(ids(split.dayRollSummaries), [3]);
  const counted = [...split.scenario, ...split.dayRollSummaries];
  assert.deepEqual(ids(finishedInMonth(counted, "2026-01", ZONE)), [1, 2]);
  assert.deepEqual(ids(finishedInMonth(counted, "2026-02", ZONE)), [3, 4]);
});

test("연말을 넘기면 이번 달 합계는 그 달에 시작한 실행만 센다", () => {
  const split = splitUsageWindow(
    [
      execution(1, "2026-12-31T14:50:00.000Z", null, "SUCCEEDED", STARTER_MARK),
      execution(2, "2026-12-31T14:55:00.000Z", "room", "SUCCEEDED", "올해"),
      execution(
        3,
        "2026-12-31T15:00:10.000Z",
        null,
        "SUCCEEDED",
        ROOM_SUMMARY_MARK,
      ),
      execution(4, "2026-12-31T15:10:00.000Z", "room", "SUCCEEDED", "새해"),
    ],
    "2026-12-31T14:40:00.000Z",
    MARKS,
    ZONE,
  );
  const counted = [...split.scenario, ...split.dayRollSummaries];
  assert.deepEqual(ids(finishedInMonth(counted, "2026-12", ZONE)), [1, 2]);
  assert.deepEqual(ids(finishedInMonth(counted, "2027-01", ZONE)), [3, 4]);
  assert.equal(split.scenario.length, 3);
});

test("검사 시작보다 앞선 실행은 시나리오와 요약 어디에도 넣지 않는다", () => {
  const countedFrom = "2026-12-28T14:50:00.000Z";
  const split = splitUsageWindow(
    [
      execution(1, "2026-12-28T14:49:59.000Z", "room", "SUCCEEDED", "이전"),
      execution(2, countedFrom, null, "SUCCEEDED", STARTER_MARK),
      execution(4, "2026-12-28T14:59:58.000Z", "room", "SUCCEEDED", "오늘"),
      execution(
        3,
        "2026-12-28T15:00:00.010Z",
        null,
        "SUCCEEDED",
        ROOM_SUMMARY_MARK,
      ),
    ],
    countedFrom,
    MARKS,
    ZONE,
  );
  assert.deepEqual(ids(split.scenario), [2, 4]);
  assert.deepEqual(ids(split.dayRollSummaries), [3]);
  const counted = [...split.scenario, ...split.dayRollSummaries];
  assert.equal(
    counted.some((item) => item.id === 1),
    false,
  );
});

test("검사 시작 전 같은 달 실행은 시나리오에서 빠지고 월 합계에는 남는다", () => {
  const countedFrom = "2026-12-28T14:50:00.000Z";
  const earlier = execution(
    1,
    "2026-12-28T14:00:00.000Z",
    "room",
    "SUCCEEDED",
    "이전",
  );
  const starter = execution(
    2,
    "2026-12-28T14:59:00.000Z",
    null,
    "SUCCEEDED",
    STARTER_MARK,
  );
  const split = splitUsageWindow([earlier, starter], countedFrom, MARKS, ZONE);
  assert.deepEqual(ids(split.scenario), [2]);
  assert.deepEqual(
    ids(finishedInMonth([earlier, starter], "2026-12", ZONE)),
    [1, 2],
  );
});

test("이번 달에 시작했고 아직 실행 중이 아닌 실행만 월 합계에 넣는다", () => {
  const executions = [
    execution(1, "2026-12-28T14:59:00.000Z", "room", "SUCCEEDED", "끝"),
    execution(2, "2026-12-28T14:59:30.000Z", "room", "RUNNING", "도는 중"),
    execution(3, "2026-11-30T14:59:00.000Z", "room", "SUCCEEDED", "지난달"),
  ];
  assert.deepEqual(ids(finishedInMonth(executions, "2026-12", ZONE)), [1]);
});

test("분리 결과는 입력의 추가 필드를 유지한다", () => {
  const row = {
    ...execution(1, "2026-12-28T14:59:00.000Z", "room", "SUCCEEDED", "안녕"),
    agentCode: "dad",
    costCurrency: "USD",
    pricingVersion: "models.dev@test",
  };
  const split = splitUsageWindow(
    [row],
    "2026-12-28T14:50:00.000Z",
    MARKS,
    ZONE,
  );
  assert.equal(split.scenario[0]?.agentCode, "dad");
  assert.equal(split.scenario[0]?.costCurrency, "USD");
  assert.equal(split.scenario[0]?.pricingVersion, "models.dev@test");
  const finished = finishedInMonth([row], "2026-12", ZONE);
  assert.equal(finished[0]?.agentCode, "dad");
});

test("실행 시각을 읽지 못하면 한국어 오류를 낸다", () => {
  assert.throws(
    () => splitUsageWindow([], "not-a-time", MARKS, ZONE),
    /실행 시각을 읽지 못했다: not-a-time/,
  );
});
