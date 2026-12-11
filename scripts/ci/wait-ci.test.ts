import assert from "node:assert/strict";
import test from "node:test";
import { decide, runsPath, wait, type Run } from "./wait-ci.ts";

const run = (
  id: number,
  status: string,
  conclusion: string | null = null,
): Run => ({ id, status, conclusion, html_url: `https://run/${id}` });

test("같은 commit 의 main push 실행만 조회한다", () => {
  assert.equal(
    runsPath("o/r", "abc"),
    "repos/o/r/actions/workflows/ci.yml/runs?head_sha=abc&event=push&branch=main&per_page=10",
  );
});

test("가장 최근 실행이 끝나야 판정하고, success 만 통과다", () => {
  assert.equal(decide([]).done, false);
  assert.equal(decide([run(1, "in_progress")]).done, false);
  assert.deepEqual(decide([run(1, "completed", "success")]), {
    done: true,
    pass: true,
    reason: "CI 가 통과했다: https://run/1",
  });
  for (const conclusion of ["failure", "cancelled", "timed_out", null]) {
    const outcome = decide([run(1, "completed", conclusion)]);
    assert.ok(outcome.done && !outcome.pass, String(conclusion));
  }
  // 가장 최근 실행으로 본다.
  assert.equal(
    decide([run(1, "completed", "failure"), run(2, "queued")]).done,
    false,
  );
});

test("한도 안에 끝나면 그 결과를, 넘으면 마지막 상태를 까닭으로 실패한다", async () => {
  let clock = 0;
  const opts = {
    deadlineMs: 60_000,
    intervalMs: 20_000,
    now: () => clock,
    sleep: async (ms: number) => {
      clock += ms;
    },
    log: () => {},
  };
  const answers = [
    [],
    [run(1, "in_progress")],
    [run(1, "completed", "success")],
  ];
  assert.equal(
    (await wait(async () => answers.shift() ?? [], opts)).pass,
    true,
  );
  clock = 0;
  const late = await wait(async () => [run(1, "in_progress")], opts);
  assert.equal(late.pass, false);
  assert.match(
    late.reason,
    /1분 안에 CI 가 끝나지 않았다. 마지막 상태: CI 실행이 in_progress 이다/,
  );
});
