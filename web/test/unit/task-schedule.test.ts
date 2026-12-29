import assert from "node:assert/strict";
import test from "node:test";
import { serviceLocalDateTime } from "../../packages/shared/src/lib/service-time.ts";
import {
  choiceOf,
  describeEndDate,
  describeSchedule,
  describeWatchSchedule,
  hasSeconds,
  runReasonText,
  scheduleRequestOf,
  watchedDays,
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

test("지켜보기의 확인 간격은 cron 대신 사람 말로 적는다", () => {
  const text = (cron: string) =>
    describeWatchSchedule({ type: "CRON", cron, fireAt: null });
  assert.equal(text("17 * * * *"), "1시간마다");
  assert.equal(text("*/30 * * * *"), "30분마다");
  assert.equal(text("0 */2 * * *"), "2시간마다");
  assert.equal(text("0 9-18 * * *"), "9시~18시 1시간마다");
  assert.equal(text("0 9 * * *"), "매일 09:00");
  assert.equal(text("0 * * * 1"), "직접 입력: 0 * * * 1");
});

test("지켜본 날은 만든 날을 첫날로, 서비스 시간대의 날짜로 센다", () => {
  const created = "2026-12-01T14:50:00Z";
  assert.equal(watchedDays(created, new Date("2026-12-01T14:59:00Z")), 1);
  assert.equal(watchedDays(created, new Date("2026-12-01T15:01:00Z")), 2);
  assert.equal(watchedDays(created, new Date("2026-12-12T03:00:00Z")), 12);
});

test("사이트가 막아 멈춘 실행의 까닭을 적는다", () => {
  assert.equal(
    runReasonText("SITE_BLOCKED"),
    "사이트가 접근을 막아 지켜보기를 멈췄어요",
  );
});

test("되풀이에는 종료일을 싣고, 비었으면 싣지 않으며, 한 번 하는 작업에는 싣지 않는다", () => {
  assert.deepEqual(
    scheduleRequestOf({ kind: "daily", time: "09:00" }, "2027-01-10"),
    { type: "CRON", cron: "0 9 * * *", endDate: "2027-01-10" },
  );
  assert.deepEqual(
    scheduleRequestOf({ kind: "cron", cron: "0 9 * * 1" }, "2027-01-10"),
    { type: "CRON", cron: "0 9 * * 1", endDate: "2027-01-10" },
  );
  assert.deepEqual(scheduleRequestOf({ kind: "daily", time: "09:00" }, ""), {
    type: "CRON",
    cron: "0 9 * * *",
  });
  assert.deepEqual(
    scheduleRequestOf(
      { kind: "once", date: "2027-01-02", time: "09:00" },
      "2027-01-10",
    ),
    { type: "ONCE", fireAt: "2027-01-02T09:00" },
  );
});

test("종료일은 해가 바뀌어도 가까우면 월과 일만, 반년 넘게 떨어졌으면 해도 적는다", () => {
  const now = new Date("2026-12-29T00:00:00Z");
  assert.equal(describeEndDate("2027-01-10", now), "1월 10일까지");
  assert.equal(describeEndDate("2027-12-31", now), "2027년 12월 31일까지");
});
