import assert from "node:assert/strict";
import { test } from "node:test";
import {
  executionsInMonth,
  monthStartFixtures,
  seoulMonth,
} from "../browser/admin-overview-fixtures.ts";

test("서울 새해 첫 분에는 지난달로 돌아가지 않고 이번 달 월초를 심는다", () => {
  const now = new Date("2026-12-31T15:00:17Z");
  assert.equal(seoulMonth(now), "2027-01");
  const oldStart = new Date(now.getTime() - 60_000).toISOString();
  assert.equal(executionsInMonth([oldStart], "2027-01"), 0);
  const seeds = monthStartFixtures(now);
  assert.deepEqual(seeds, [
    "2026-12-31T15:00:00.000Z",
    "2027-01-31T15:00:00.000Z",
  ]);
  assert.equal(executionsInMonth(seeds, "2027-01"), 1);
  assert.equal(executionsInMonth(seeds, "2027-02"), 1);
});

test("서울 월 경계를 검사 도중 넘겨도 읽은 달에 한 건만 들어간다", () => {
  const before = new Date("2026-12-31T14:59:59Z");
  assert.equal(seoulMonth(before), "2026-12");
  const seeds = monthStartFixtures(before);
  assert.deepEqual(seeds, [
    "2026-11-30T15:00:00.000Z",
    "2026-12-31T15:00:00.000Z",
  ]);
  assert.equal(executionsInMonth(seeds, "2026-12"), 1);
  assert.equal(executionsInMonth(seeds, "2027-01"), 1);
});

test("일반 시점과 윤년 2월 경계에도 실제로 심은 시각만 센다", () => {
  const seeds = monthStartFixtures(new Date("2028-02-14T03:00:00Z"));
  assert.deepEqual(seeds, [
    "2028-01-31T15:00:00.000Z",
    "2028-02-29T15:00:00.000Z",
  ]);
  assert.equal(executionsInMonth(seeds, "2028-02"), 1);
  const mixed = [...seeds, "2028-02-14T03:00:00.000Z"];
  assert.equal(executionsInMonth(mixed, "2028-02"), 2);
  assert.equal(executionsInMonth(mixed, "2028-03"), 1);
});
