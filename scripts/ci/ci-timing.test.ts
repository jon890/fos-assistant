import assert from "node:assert/strict";
import test from "node:test";
import {
  byJob,
  median,
  peakConcurrency,
  summarizeRun,
  type Job,
  type Run,
} from "./ci-timing.ts";

const at = (minute: number) =>
  new Date(Date.UTC(2026, 11, 2, 0, minute)).toISOString();
const job = (
  name: string,
  created: number,
  started: number,
  completed: number,
  extra: Partial<Job> = {},
): Job => ({
  name,
  conclusion: "success",
  created_at: at(created),
  started_at: at(started),
  completed_at: at(completed),
  run_attempt: 1,
  ...extra,
});

const run: Run = {
  id: 1,
  event: "pull_request",
  conclusion: "success",
  jobs: [
    job("public-safe", 0, 1, 2),
    job("backend-unit", 2, 4, 12),
    job("browser-mobile-shard-1", 2, 3, 10),
    job("e2e-tests", 2, 2, 2, { conclusion: "skipped" }),
    job("required", 12, 14, 15),
  ],
};

test("실행마다 벽시계, job 합, 최대 대기, 판정 꼬리를 센다. 생략된 job 은 뺀다", () => {
  const row = summarizeRun(run)!;
  assert.equal(row.wall, 15);
  assert.equal(row.jobMinutes, 1 + 8 + 7 + 1);
  assert.equal(row.jobs, 4);
  assert.equal(row.maxQueue, 2);
  assert.equal(row.tail, 3);
});

test("브라우저 shard 는 하나로 묶고 동시에 돈 job 최댓값을 낸다", () => {
  assert.deepEqual([...byJob([run]).keys()].sort(), [
    "backend-unit",
    "browser-shard",
    "public-safe",
    "required",
  ]);
  assert.equal(peakConcurrency([run]), 2);
  assert.equal(median([3, 1, 2]), 2);
  assert.equal(median([1, 2, 3, 4]), 2.5);
});
