import assert from "node:assert/strict";
import test from "node:test";
import {
  afterCancel,
  decide,
  type Run,
  runsPath,
  type Source,
  wait,
} from "./wait-ci.ts";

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
  assert.equal(
    runsPath("o/r", undefined, "publish-images.yml"),
    "repos/o/r/actions/workflows/publish-images.yml/runs?event=push&branch=main&per_page=10",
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

test("취소된 CI 는 더 새 게시가 있으면 넘어가고, 더 새 CI 만 있으면 다시 돌리고, 둘 다 없으면 실패다", () => {
  const ci = run(5, "completed", "cancelled");
  assert.equal(
    afterCancel(ci, 50, [run(6, "queued")], [run(51, "queued")]),
    "superseded",
  );
  assert.equal(
    afterCancel(
      ci,
      50,
      [run(6, "queued")],
      [run(49, "completed"), run(50, "in_progress")],
    ),
    "rerun",
  );
  // 사람이 직접 취소한 것은 다시 돌리지 않고 드러낸다.
  assert.equal(
    afterCancel(ci, 50, [ci, run(4, "completed")], [run(50, "in_progress")]),
    "fail",
  );
});

test("다시 돌린 옛 commit 의 CI 에 밀린 새 commit 은 자기 CI 를 다시 돌린다", () => {
  const ci = {
    ...run(5, "completed", "cancelled"),
    created_at: "2026-12-24T06:00:00Z",
  };
  const old = (run_attempt: number, run_started_at: string): Run => ({
    ...run(4, "queued"),
    run_attempt,
    run_started_at,
  });
  const next = (other: Run) =>
    afterCancel(ci, 50, [ci, other], [run(50, "in_progress")]);
  assert.equal(next(old(2, "2026-12-24T06:00:10Z")), "rerun");
  // 이 CI 가 생기기 전에 다시 돌린 것이나 처음 돈 것에는 밀리지 않는다.
  assert.equal(next(old(2, "2026-12-24T05:00:00Z")), "fail");
  assert.equal(next(old(1, "2026-12-24T06:00:10Z")), "fail");
});

/** 답을 차례로 내는 가짜 GitHub. 마지막 답은 되풀이한다. */
function fake(
  reads: Run[][],
  latest: { ci: Run[]; publish: Run[] }[] = [{ ci: [], publish: [] }],
) {
  const next = <T>(items: T[]) =>
    items.length > 1 ? (items.shift() as T) : items[0];
  const reruns: number[] = [];
  let clock = 0;
  const source: Source = {
    publishRunId: 50,
    read: async () => next(reads),
    latest: async () => next(latest),
    rerun: async (id) => reruns.push(id),
  };
  const options = {
    deadlineMs: 120_000,
    intervalMs: 20_000,
    now: () => clock,
    sleep: async (ms: number) => {
      clock += ms;
    },
    log: () => {},
  };
  return { source, options, reruns };
}

test("한도 안에 끝나면 그 결과를, 넘으면 마지막 상태를 까닭으로 실패한다", async () => {
  const done = fake([
    [],
    [run(1, "in_progress")],
    [run(1, "completed", "success")],
  ]);
  assert.equal((await wait(done.source, done.options)).result, "pass");
  const late = fake([[run(1, "in_progress")]]);
  const { result, reason } = await wait(late.source, late.options);
  assert.equal(result, "fail");
  assert.match(
    reason,
    /2분 안에 CI 가 끝나지 않았다. 마지막 상태: CI 실행이 in_progress 이다/,
  );
});

test("더 새 게시에 밀린 commit 은 실패가 아니라 대신됨으로 끝나고 CI 를 다시 돌리지 않는다", async () => {
  // 새 push 의 게시 실행이 CI 보다 늦게 보여도 바로 다시 돌리지 않는다.
  const { source, options, reruns } = fake(
    [[run(5, "completed", "cancelled")]],
    [
      { ci: [run(6, "queued")], publish: [] },
      { ci: [run(6, "queued")], publish: [run(51, "queued")] },
    ],
  );
  assert.equal((await wait(source, options)).result, "superseded");
  assert.deepEqual(reruns, []);
});

test("게시하지 않는 문서 commit 에 밀렸으면 자기 CI 를 한 번 다시 돌리고 그 결과로 판정한다", async () => {
  const cancelled = [run(5, "completed", "cancelled")];
  const { source, options, reruns } = fake(
    [
      cancelled,
      cancelled,
      [run(5, "queued")],
      [run(5, "completed", "success")],
    ],
    [{ ci: [run(6, "in_progress")], publish: [run(50, "in_progress")] }],
  );
  assert.equal((await wait(source, options)).result, "pass");
  assert.deepEqual(reruns, [5]);
});

test("빌드 전에는 CI 를 기다리지 않고, 이미 실패했거나 밀려난 commit 만 막는다", async () => {
  for (const [runs, expected] of [
    [[], "pass"],
    [[run(5, "queued")], "pass"],
    [[run(5, "completed", "failure")], "fail"],
    [[run(5, "completed", "cancelled")], "superseded"],
  ] as const) {
    const { source, options } = fake(
      [[...runs]],
      [{ ci: [], publish: [run(51, "queued")] }],
    );
    assert.equal(
      (await wait(source, { ...options, beforeBuild: true })).result,
      expected,
    );
  }
});
