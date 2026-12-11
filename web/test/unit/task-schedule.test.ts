import assert from "node:assert/strict";
import test from "node:test";
import { serviceLocalDateTime } from "../../packages/shared/src/lib/service-time.ts";
import {
  choiceOf,
  describeSchedule,
  hasSeconds,
  runReasonText,
  scheduleRequestOf,
} from "../../src/lib/task.ts";

test("매일 09:30 은 30 9 * * * 이다", () => {
  assert.deepEqual(scheduleRequestOf({ kind: "daily", time: "09:30" }), {
    type: "CRON",
    cron: "30 9 * * *",
  });
});

test("매주 월요일 09:00 은 0 9 * * 1 이다", () => {
  assert.equal(
    scheduleRequestOf({ kind: "weekly", weekday: 1, time: "09:00" }).cron,
    "0 9 * * 1",
  );
});

test("매달 1일 09:00 은 0 9 1 * * 이다", () => {
  assert.equal(
    scheduleRequestOf({ kind: "monthly", day: 1, time: "09:00" }).cron,
    "0 9 1 * *",
  );
});

test("한 번은 ONCE 와 시간대 없는 날짜와 시각이다", () => {
  assert.deepEqual(
    scheduleRequestOf({ kind: "once", date: "2026-11-01", time: "09:00" }),
    {
      type: "ONCE",
      fireAt: "2026-11-01T09:00",
    },
  );
});

test("직접 입력은 cron 을 그대로 보낸다", () => {
  assert.equal(
    scheduleRequestOf({ kind: "cron", cron: "*/15 * * * *" }).cron,
    "*/15 * * * *",
  );
});

test("choiceOf 는 위 변환의 반대로 돌아간다", () => {
  assert.deepEqual(
    choiceOf({ type: "CRON", cron: "30 9 * * *", fireAt: null }),
    { kind: "daily", time: "09:30" },
  );
  assert.deepEqual(
    choiceOf({ type: "CRON", cron: "0 9 * * 1", fireAt: null }),
    {
      kind: "weekly",
      weekday: 1,
      time: "09:00",
    },
  );
  assert.deepEqual(
    choiceOf({ type: "CRON", cron: "0 9 1 * *", fireAt: null }),
    {
      kind: "monthly",
      day: 1,
      time: "09:00",
    },
  );
  assert.deepEqual(
    choiceOf({ type: "ONCE", cron: null, fireAt: "2026-11-01T09:00" }),
    {
      kind: "once",
      date: "2026-11-01",
      time: "09:00",
    },
  );
});

test("넷 중 어느 모양도 아닌 cron 은 직접 입력이다", () => {
  assert.deepEqual(
    choiceOf({ type: "CRON", cron: "*/15 * * * *", fireAt: null }),
    {
      kind: "cron",
      cron: "*/15 * * * *",
    },
  );
  assert.equal(
    choiceOf({ type: "CRON", cron: "0 9 1 6 *", fireAt: null }).kind,
    "cron",
  );
});

test("시각을 사람 말로 적는다", () => {
  assert.equal(
    describeSchedule({ type: "CRON", cron: "0 9 * * *", fireAt: null }),
    "매일 09:00",
  );
  assert.equal(
    describeSchedule({ type: "CRON", cron: "0 9 * * 1", fireAt: null }),
    "매주 월요일 09:00",
  );
  assert.equal(
    describeSchedule({ type: "CRON", cron: "0 9 1 * *", fireAt: null }),
    "매달 1일 09:00",
  );
  assert.equal(
    describeSchedule({ type: "ONCE", cron: null, fireAt: "2026-11-01T09:00" }),
    "한 번, 2026-11-01 09:00",
  );
  assert.equal(
    describeSchedule({ type: "CRON", cron: "0 9 1 * 1", fireAt: null }),
    "직접 입력: 0 9 1 * 1",
  );
});

test("까닭을 화면 문구로 바꾸고 보이지 않을 까닭은 null 이다", () => {
  assert.equal(
    runReasonText("MISSED"),
    "서버가 꺼져 있던 동안의 실행이라 건너뛰었어요",
  );
  assert.equal(runReasonText("PAUSED"), "작업을 멈춰 건너뛰었어요");
  assert.equal(runReasonText("DAILY_LIMIT"), "하루 실행 횟수를 다 썼어요");
  assert.equal(
    runReasonText("NOTHING_TO_REPORT"),
    "알릴 것이 없어 조용히 끝냈어요",
  );
  assert.equal(runReasonText("OWNER_REVOKED"), null);
  assert.equal(runReasonText(null), null);
});

test("초가 있는 ONCE 는 초를 보존해 되돌려 보낸다", () => {
  const choice = choiceOf({
    type: "ONCE",
    cron: null,
    fireAt: "2026-11-01T09:00:30",
  });
  assert.deepEqual(choice, {
    kind: "once",
    date: "2026-11-01",
    time: "09:00:30",
  });
  assert.equal(scheduleRequestOf(choice).fireAt, "2026-11-01T09:00:30");
});

test("말일 cron(L)은 매달 말일로 읽히고 같은 cron 으로 되돌아간다(지출 리뷰 F1a)", () => {
  const choice = choiceOf({ type: "CRON", cron: "0 20 L * *", fireAt: null });
  assert.deepEqual(choice, { kind: "monthly", day: "last", time: "20:00" });
  assert.equal(scheduleRequestOf(choice).cron, "0 20 L * *");
  assert.equal(
    describeSchedule({ type: "CRON", cron: "0 20 L * *", fireAt: null }),
    "매달 말일 20:00",
  );
  assert.equal(
    choiceOf({ type: "CRON", cron: "0 20 L * 1", fireAt: null }).kind,
    "cron",
  );
});

test("서비스 시간은 브라우저 시간대와 관계없이 서울 날짜로 넘어간다", () => {
  assert.equal(
    serviceLocalDateTime(new Date("2026-12-04T15:00:00Z")),
    "2026-12-05T00:00:00",
  );
});

test("초가 0 이 아닌 한 번 실행만 시각 칸에 초를 보인다", () => {
  const plain = choiceOf({
    type: "ONCE",
    cron: null,
    fireAt: "2026-12-05T07:00:00+09:00",
  });
  const precise = choiceOf({
    type: "ONCE",
    cron: null,
    fireAt: "2026-12-05T07:00:30+09:00",
  });

  assert.ok(plain.kind === "once" && !hasSeconds(plain.time));
  assert.ok(precise.kind === "once" && hasSeconds(precise.time));
  assert.equal(hasSeconds("09:00"), false);
});
