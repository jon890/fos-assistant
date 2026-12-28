import "../../../infra/local/shared/test-slot.ts";

import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

import {
  INTERVAL_MS,
  leftover,
  nextQueue,
  parseState,
  previousRun,
  reasonToWait,
  reportable,
} from "./model-regress-main.ts";

const SHA = "a".repeat(40);
const NOW = Date.parse("2026-12-28T12:00:00Z");
const state = (ago: number, pending: string[] = []) => ({
  startedAt: new Date(NOW - ago).toISOString(),
  commit: SHA,
  pending,
});

test("앞 실행이 시작된 지 두 시간이 넘고 돌 시나리오가 있을 때만 시작한다", () => {
  assert.equal(INTERVAL_MS, 7_200_000);
  const over = state(INTERVAL_MS + 1);
  assert.equal(reasonToWait(undefined, ["a"], false, NOW), undefined);
  assert.equal(reasonToWait(over, ["a"], false, NOW), undefined);
  assert.match(
    reasonToWait(state(INTERVAL_MS), ["a"], false, NOW)!,
    /두 시간이 넘지 않았다/,
  );
  assert.match(reasonToWait(over, [], false, NOW)!, /시나리오가 없다/);
});

test("사람이 시작한 실행이 돌거나 기다리면 시작하지 않는다", () => {
  assert.match(
    reasonToWait(undefined, ["a"], true, NOW)!,
    /사람이 시작한 실행/,
  );
});

test("지난번에 남은 시나리오를 먼저 돌고 새로 걸린 것을 뒤에 한 번만 붙인다", () => {
  assert.deepEqual(nextQueue(["c", "d"], ["a", "c", "e"]), [
    "c",
    "d",
    "a",
    "e",
  ]);
});

test("끝내지 못한 맨 앞의 시나리오는 맨 뒤로 가서 뒤의 것을 막지 않는다", () => {
  assert.deepEqual(leftover(["a", "b", "c", "d"], ["a"]), ["c", "d", "b"]);
  assert.deepEqual(leftover(["a", "b"], ["a", "b"]), []);
  // 하나도 끝내지 못하는 실행이 이어져도 모두 한 번씩 맨 앞에 온다
  let queue = ["a", "b", "c"];
  const heads = [];
  for (let i = 0; i < 3; i += 1) {
    heads.push(queue[0]);
    queue = leftover(queue, []);
  }
  assert.deepEqual(heads, ["a", "b", "c"]);
});

test("상태의 모양이 다르면 없는 것으로 보고, 허용 목록에서 빠진 시나리오는 버린다", () => {
  const good = state(0, ["chat-today-date", "no-such"]);
  assert.deepEqual(parseState(JSON.stringify(good)), {
    ...good,
    pending: ["chat-today-date"],
  });
  for (const bad of [
    "",
    "{}",
    "null",
    JSON.stringify({ ...good, commit: "--output=x" }),
    JSON.stringify({ ...good, startedAt: "어제" }),
    JSON.stringify({ ...good, pending: "chat-today-date" }),
  ])
    assert.equal(parseState(bad), undefined, bad);
});

const artifact = (id: number, over: object = {}, expired = false) => ({
  expired,
  created_at: `2026-12-28T0${id}:00:00Z`,
  workflow_run: {
    id,
    head_branch: "main",
    repository_id: 1,
    head_repository_id: 1,
    ...over,
  },
});
const OWN = {
  event: "workflow_run",
  path: ".github/workflows/model-regress.yml",
  status: "completed",
};

test("상태는 main 에서 저절로 시작한 실행이 올린 것만, 가장 최근 것으로 읽는다", async () => {
  const runs: Record<number, typeof OWN> = {
    1: OWN,
    2: OWN,
    // PR 의 코드가 도는, 사람이 시작한 실행과 다른 workflow 다
    3: { ...OWN, event: "workflow_dispatch" },
    4: { ...OWN, path: ".github/workflows/ci.yml" },
  };
  const find = (list: ReturnType<typeof artifact>[]) =>
    previousRun(list, async (id) => runs[id] ?? OWN);
  assert.equal(await find([artifact(1), artifact(2)]), 2);
  assert.equal(
    await find([
      artifact(8, { head_repository_id: 2 }),
      artifact(7, { head_branch: "feature" }),
      artifact(6, {}, true),
      artifact(4),
      artifact(3),
      artifact(1),
    ]),
    1,
  );
  assert.equal(await find([artifact(3)]), undefined);
  assert.equal(await find([]), undefined);
});

test("틀린 시나리오와 까닭을 모르는 멈춤만 이슈로 알리고, 한도와 시간 상한, 취소는 알리지 않는다", () => {
  const failures = [{ scenario: "a", lines: ["- a/q: 통과 0/3"] }];
  const wrong = { name: "a", lines: ["- a/q: 통과 0/3"] };
  for (const stopped of [
    undefined,
    "모델 한도에 걸려 멈췄다",
    "run 단계가 시간 상한 90분을 넘었다",
  ])
    assert.deepEqual(
      reportable(
        { finished: ["a"], failures, unjudged: [], stopped },
        "failure",
      ),
      [wrong],
    );
  assert.deepEqual(
    reportable(
      {
        finished: ["a"],
        failures,
        unjudged: ["- b/q: 통과 2/3, 실행 실패 1번"],
        stopped: "스택을 띄우지 못했다(build-images)",
      },
      "failure",
    ),
    [
      wrong,
      {
        name: "(실행)",
        lines: [
          "- 까닭: 스택을 띄우지 못했다(build-images)",
          "- b/q: 통과 2/3, 실행 실패 1번",
        ],
      },
    ],
  );
  assert.deepEqual(reportable(null, "cancelled"), []);
  assert.deepEqual(reportable(null, "failure"), [
    { name: "(실행)", lines: ["- 까닭: 앞 단계가 멈췄다(까닭 모름)"] },
  ]);
});

test("확인한 커밋과 남은 시나리오를 다음 실행이 읽을 파일로 남기고, 결과가 없으면 모두 남긴다", () => {
  const settle = (result: string) => {
    const file = join(
      mkdtempSync(join(tmpdir(), "fos-model-regress-")),
      "state/state.json",
    );
    const { status, stderr } = spawnSync(
      process.execPath,
      ["scripts/ci/run/model-regress-main.ts", "settle"],
      {
        encoding: "utf8",
        env: {
          ...process.env,
          GITHUB_SHA: SHA,
          QUEUE: "chat-today-date connected-facts workspace-shell",
          STARTED_AT: "2026-12-28T12:00:00.000Z",
          RESULT: result,
          STATE_FILE: file,
        },
      },
    );
    assert.equal(status, 0, stderr);
    return parseState(readFileSync(file, "utf8"));
  };
  const saved = { startedAt: "2026-12-28T12:00:00.000Z", commit: SHA };
  assert.deepEqual(
    settle(JSON.stringify({ finished: ["chat-today-date"], failures: [] })),
    { ...saved, pending: ["workspace-shell", "connected-facts"] },
  );
  assert.equal(settle("")?.pending.length, 3);
});
