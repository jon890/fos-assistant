import assert from "node:assert/strict";
import test from "node:test";
import {
  BACKEND_JOBS,
  BROWSER_SHARDS,
  REQUIRED,
  SHARDS,
  combined,
  judge,
  nameArgument,
  withShards,
  type Needs,
} from "./ci-required.ts";

const ran = (result = "success") => ({ result });
const flags = (value: string) =>
  Object.fromEntries(
    ["backend", "web", "browser", "e2e", "hermes", "quality"].map((flag) => [
      flag,
      value,
    ]),
  );
const allRan: Needs = {
  changes: { result: "success", outputs: flags("true") },
  ...Object.fromEntries(BACKEND_JOBS.map((name) => [name, ran()])),
  "e2e-tests": ran(),
  "browser-backend": ran(),
  ...Object.fromEntries(BROWSER_SHARDS.map((name) => [name, ran()])),
  "hermes-connectors": ran(),
  "hermes-python": ran(),
  quality: { result: "success", outputs: { "web-result": "success" } },
};

test("함께 도는 작업은 모두 성공하거나 모두 생략됐을 때만 같은 결과를 보고한다", () => {
  assert.equal(combined({ a: ran(), b: ran() }, ["a", "b"]), "success");
  assert.equal(
    combined({ a: ran("failure"), b: ran("cancelled") }, ["a", "b"]),
    "failure",
  );
  assert.equal(
    combined({ a: ran("skipped"), b: ran("skipped") }, ["a", "b"]),
    "skipped",
  );
  assert.equal(combined({ a: ran(), b: ran("skipped") }, ["a", "b"]), "mixed");
  assert.equal(
    combined({ a: ran("skipped"), b: ran("failure") }, ["a", "b"]),
    "failure",
  );
  assert.equal(combined({ a: ran() }, ["a", "b"]), undefined);
});

test("돌린 job 이 모두 성공하면 모든 필수 검사가 통과하고, 하나만 실패하면 그 이름만 실패한다", () => {
  assert.ok(judge(allRan).every((verdict) => verdict.pass));
  const failed = judge({ ...allRan, "hermes-python": ran("failure") });
  assert.deepEqual(
    failed.filter((verdict) => !verdict.pass).map((verdict) => verdict.name),
    ["hermes"],
  );
});

test("건너뛰기로 한 검사는 생략만 통과다. 판정 job 이 실패하면 모두 실패다", () => {
  const skipped: Needs = Object.fromEntries(
    Object.entries(allRan).map(([name, need]) => [
      name,
      name === "changes" || name === "quality" ? need : ran("skipped"),
    ]),
  );
  skipped.changes = { result: "success", outputs: flags("false") };
  skipped.quality = { result: "success", outputs: { "web-result": "skipped" } };
  assert.ok(judge(skipped).every((verdict) => verdict.pass));
  assert.ok(
    judge({ ...skipped, changes: { result: "failure" } }).every(
      (verdict) => !verdict.pass,
    ),
  );
  // 건너뛰기로 했는데 돌았으면 판정과 실행이 어긋난 것이다.
  assert.equal(
    judge({ ...skipped, [BACKEND_JOBS[0]]: ran() }).find(
      (verdict) => verdict.name === "backend",
    )!.pass,
    false,
  );
});

test("브라우저는 판정을 통과해도 폭별 shard 가 모두 한 번씩 성공해야 통과한다", () => {
  const shards = (project: string, failing = 0) =>
    Array.from({ length: SHARDS }, (_, index) => ({
      name: `browser-${project}-shard-${index + 1}`,
      run_attempt: 1,
      conclusion: index + 1 === failing ? "failure" : "success",
    }));
  const verdicts = withShards(judge(allRan), allRan, [
    ...shards("mobile"),
    ...shards("desktop", 3),
  ]);
  const browser = verdicts.filter((verdict) =>
    verdict.name.startsWith("browser-"),
  );
  assert.deepEqual(
    browser.map((verdict) => [verdict.name, verdict.pass]),
    [
      ["browser-mobile", true],
      ["browser-desktop", false],
    ],
  );
  // 브라우저를 돌리지 않았으면 shard 를 보지 않는다.
  const notRun: Needs = {
    ...allRan,
    changes: {
      result: "success",
      outputs: { ...flags("true"), browser: "false" },
    },
    "browser-backend": ran("skipped"),
    ...Object.fromEntries(BROWSER_SHARDS.map((name) => [name, ran("skipped")])),
  };
  assert.ok(
    withShards(judge(notRun), notRun, []).every((verdict) => verdict.pass),
  );
});

test("필수 검사 이름은 한 번씩만 있다", () => {
  const names = REQUIRED.map((entry) => entry.name);
  assert.equal(new Set(names).size, names.length);
});

test("이름 하나만 판정하고 종료 코드로 결과를 낸다", async () => {
  const { spawnSync } = await import("node:child_process");
  const { fileURLToPath } = await import("node:url");
  const script = fileURLToPath(new URL("./ci-required.ts", import.meta.url));
  const offline = {
    ...process.env,
    GITHUB_REPOSITORY: "",
    GH_TOKEN: "",
    GITHUB_STEP_SUMMARY: "",
  };
  const ok = spawnSync(process.execPath, [script, "hermes"], {
    encoding: "utf8",
    env: { ...offline, NEEDS: JSON.stringify(allRan) },
  });
  assert.equal(ok.status, 0, ok.stderr);
  assert.match(ok.stdout, /^통과 hermes:/);
  assert.doesNotMatch(ok.stdout, /backend/);
  const failed = spawnSync(process.execPath, [script, "backend"], {
    encoding: "utf8",
    env: {
      ...offline,
      NEEDS: JSON.stringify({ ...allRan, [BACKEND_JOBS[0]]: ran("failure") }),
    },
  });
  assert.equal(failed.status, 1);
  assert.match(failed.stdout, /^실패 backend:/);
  assert.throws(() => nameArgument(["unit"]), /필수 검사 이름이 아니다/);
  assert.throws(() => nameArgument([]), /필수 검사 이름이 아니다/);
});
