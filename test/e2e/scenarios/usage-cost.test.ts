/**
 * 사용량 구간 계산이 자정, 월말, 연말에도 같은 시나리오 실행을 세는지 본다.
 *
 * <p>서버를 띄우지 않는다. 시각은 #3709 실패와 같은 서비스 시간대(Asia/Seoul, UTC+9)다.
 */
import assert from "node:assert/strict";
import test from "node:test";
import {
  finishedInMonth,
  serviceDate,
  serviceMonth,
  splitUsageWindow,
  USAGE_SERVICE_ZONE,
  type WindowExecution,
} from "./usage-window.ts";

const ZONE = USAGE_SERVICE_ZONE;
/** 추천 질문을 만드는 대화 없는 실행. 시나리오가 기대는 수다. */
const DETACHED_RUNS = 1;

function execution(
  id: number,
  startedAt: string,
  conversationId: string | null,
  status = "SUCCEEDED",
): WindowExecution {
  return {
    id,
    conversationId,
    startedAt,
    status,
    estimatedCostMicros: 1440,
    costMode: "SUBSCRIPTION",
  };
}

function ids(executions: readonly WindowExecution[]): number[] {
  return executions.map((item) => item.id).sort((left, right) => left - right);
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

test("같은 날이면 대화 없는 실행을 날 바뀜 요약으로 빼지 않는다", () => {
  const countedFrom = "2026-12-28T14:50:00.000Z";
  const split = splitUsageWindow(
    [
      execution(1, "2026-12-28T14:59:00.000Z", null),
      execution(2, "2026-12-28T14:59:30.000Z", "room"),
      execution(3, "2026-12-28T14:59:40.000Z", null),
    ],
    countedFrom,
    DETACHED_RUNS,
    ZONE,
  );
  assert.deepEqual(ids(split.scenario), [1, 2, 3]);
  assert.deepEqual(split.dayRollSummaries, []);
});

test("자정을 넘기면 목록 길이는 시나리오 건수와 어긋나고 구간으로 나누면 시나리오 건수는 같다", () => {
  const countedFrom = "2026-12-28T14:50:00.000Z";
  const starter = execution(1, "2026-12-28T14:59:56.347Z", null);
  const before = execution(2, "2026-12-28T14:59:58.000Z", "room");
  const summary = execution(3, "2026-12-28T15:00:00.010Z", null);
  const after = execution(4, "2026-12-28T15:00:00.049Z", "room");
  const executions = [starter, before, summary, after];
  const split = splitUsageWindow(executions, countedFrom, DETACHED_RUNS, ZONE);
  assert.notEqual(executions.length, split.scenario.length);
  assert.equal(split.scenario.length, 3);
  assert.deepEqual(ids(split.scenario), [1, 2, 4]);
  assert.deepEqual(ids(split.dayRollSummaries), [3]);
});

test("자정을 넘겼어도 대화 없는 실행이 시나리오 수와 같으면 요약을 빼지 않는다", () => {
  const split = splitUsageWindow(
    [
      execution(1, "2026-12-28T14:59:56.347Z", null),
      execution(2, "2026-12-28T14:59:58.000Z", "room"),
      execution(3, "2026-12-28T15:00:00.049Z", "room"),
    ],
    "2026-12-28T14:50:00.000Z",
    DETACHED_RUNS,
    ZONE,
  );
  assert.deepEqual(ids(split.scenario), [1, 2, 3]);
  assert.deepEqual(split.dayRollSummaries, []);
});

test("요약이 추천보다 먼저여도 시나리오 건수는 대화 있는 실행에 시나리오 수를 더한 값이다", () => {
  const summary = execution(1, "2026-12-28T15:00:00.010Z", null);
  const starter = execution(3, "2026-12-28T15:00:00.049Z", null);
  const split = splitUsageWindow(
    [
      summary,
      execution(2, "2026-12-28T14:59:58.000Z", "room"),
      starter,
      execution(4, "2026-12-28T15:00:00.080Z", "room"),
    ],
    "2026-12-28T14:50:00.000Z",
    DETACHED_RUNS,
    ZONE,
  );
  const attached = 2;
  assert.equal(split.scenario.length, attached + DETACHED_RUNS);
  assert.deepEqual(ids(split.scenario), [summary.id, 2, 4]);
  assert.deepEqual(ids(split.dayRollSummaries), [starter.id]);
});

test("월말을 넘기면 이번 달 합계는 그 달의 끝난 실행만 세고 시나리오 실행은 두 달에 남는다", () => {
  const countedFrom = "2026-01-31T14:40:00.000Z";
  const january = [
    execution(1, "2026-01-31T14:50:00.000Z", null),
    execution(2, "2026-01-31T14:55:00.000Z", "room"),
  ];
  const february = [
    execution(3, "2026-01-31T15:00:10.000Z", null),
    execution(4, "2026-01-31T15:10:00.000Z", "room"),
  ];
  const split = splitUsageWindow(
    [...january, ...february],
    countedFrom,
    DETACHED_RUNS,
    ZONE,
  );
  assert.deepEqual(ids(split.scenario), [1, 2, 4]);
  assert.deepEqual(ids(split.dayRollSummaries), [3]);
  assert.equal(split.scenario.length, 3);
  const counted = [...split.scenario, ...split.dayRollSummaries];
  assert.deepEqual(ids(finishedInMonth(counted, "2026-01", ZONE)), [1, 2]);
  assert.deepEqual(ids(finishedInMonth(counted, "2026-02", ZONE)), [3, 4]);
});

test("연말을 넘기면 이번 달 합계는 새해의 끝난 실행만 센다", () => {
  const countedFrom = "2026-12-31T14:40:00.000Z";
  const split = splitUsageWindow(
    [
      execution(1, "2026-12-31T14:50:00.000Z", null),
      execution(2, "2026-12-31T14:55:00.000Z", "room"),
      execution(3, "2026-12-31T15:00:10.000Z", null),
      execution(4, "2026-12-31T15:10:00.000Z", "room"),
    ],
    countedFrom,
    DETACHED_RUNS,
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
      execution(1, "2026-12-28T14:49:59.000Z", "room"),
      execution(2, countedFrom, null),
      execution(4, "2026-12-28T14:59:58.000Z", "room"),
      execution(3, "2026-12-28T15:00:00.010Z", null),
    ],
    countedFrom,
    DETACHED_RUNS,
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

test("도는 중인 실행은 이번 달 합계에서 뺀다", () => {
  const executions = [
    execution(1, "2026-12-28T14:59:00.000Z", "room", "SUCCEEDED"),
    execution(2, "2026-12-28T14:59:30.000Z", "room", "RUNNING"),
    execution(3, "2026-11-30T14:59:00.000Z", "room", "SUCCEEDED"),
  ];
  assert.deepEqual(ids(finishedInMonth(executions, "2026-12", ZONE)), [1]);
});

test("실행 시각을 읽지 못하면 한국어 오류를 낸다", () => {
  assert.throws(
    () => splitUsageWindow([], "not-a-time", DETACHED_RUNS, ZONE),
    /실행 시각을 읽지 못했다: not-a-time/,
  );
});
