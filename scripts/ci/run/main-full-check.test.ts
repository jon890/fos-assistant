import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { decide, fullRunsPath, type FullRun } from "./main-full-check.ts";

const NOW = Date.parse("2026-12-27T12:00:00Z");
const run = (
  head_sha: string,
  time: string,
  status = "completed",
): FullRun => ({
  head_sha,
  status,
  created_at: `2026-12-27T${time}Z`,
});

test("마지막 전체 검사가 시작된 지 한 시간이 넘었고 새 커밋이 있으면 시작한다", () => {
  assert.equal(decide([run("old", "10:59:59")], "new", NOW).start, true);
  assert.equal(decide([run("old", "11:00:00")], "new", NOW).start, false);
  // 목록의 순서와 상관없이 가장 늦게 시작한 실행으로 센다.
  const runs = [run("older", "08:00:00"), run("old", "11:30:00")];
  assert.equal(decide(runs, "new", NOW).start, false);
  assert.equal(decide(runs.reverse(), "new", NOW).start, false);
  // 다시 돌린 실행은 다시 시작한 시각으로 센다.
  const again = {
    ...run("old", "08:00:00"),
    run_started_at: "2026-12-27T11:30:00Z",
  };
  assert.equal(decide([again], "new", NOW).start, false);
  assert.equal(decide([], "new", NOW).start, true);
});

test("전체 검사가 돌거나 기다리는 동안에는 오래됐어도 겹쳐 시작하지 않는다", () => {
  for (const status of ["in_progress", "queued", "pending", "waiting"])
    assert.equal(
      decide([run("old", "08:00:00", status)], "new", NOW).start,
      false,
      status,
    );
});

test("이미 전체 검사를 돌린 커밋이면 한 시간이 넘어도 다시 시작하지 않는다", () => {
  assert.equal(decide([run("same", "08:00:00")], "same", NOW).start, false);
});

test("전체 검사는 main 의 정기 실행과 수동 실행에서만 찾는다", () => {
  assert.equal(
    fullRunsPath("o/r", "schedule"),
    "repos/o/r/actions/workflows/ci.yml/runs?event=schedule&branch=main&per_page=20",
  );
  assert.match(
    fullRunsPath("o/r", "workflow_dispatch"),
    /event=workflow_dispatch&branch=main/,
  );
});

test("main push 의 CI 가 끝난 뒤 따로 돌고, 시작하는 권한은 이 job 만 갖는다", () => {
  const workflow = readFileSync(
    ".github/workflows/main-full-check.yml",
    "utf8",
  );
  assert.match(
    workflow,
    /^on:\n {2}workflow_run:\n {4}workflows: \[CI\]\n {4}types: \[completed\]\n {4}branches: \[main\]\n\npermissions: \{\}$/m,
  );
  assert.match(
    workflow,
    /^ {4}if: github\.event\.workflow_run\.event == 'push'$/m,
  );
  assert.match(
    workflow,
    /^ {4}permissions:\n {6}contents: read\n {6}actions: write\n {4}steps:/m,
  );
  assert.match(
    workflow,
    /if: steps\.decide\.outputs\.start == 'true'\n[\s\S]*run: gh workflow run ci\.yml --ref main -f skip-passed=true\n/,
  );
  // 부르는 입력이 ci.yml 에 없으면 GitHub 이 시작을 거절한다.
  assert.match(
    readFileSync(".github/workflows/ci.yml", "utf8"),
    /^ {2}workflow_dispatch:\n {4}inputs:\n {6}skip-passed:\n/m,
  );
});
