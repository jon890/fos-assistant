import assert from "node:assert/strict";
import test from "node:test";
import { latestJobs } from "./browser-ci.mjs";
import {
  REQUIRED,
  SHARDS,
  combined,
  judge,
  replaced,
  withShards,
  type Needs,
} from "./ci-required.ts";

const ran = (result = "success") => ({ result });
const flags = (value: string) =>
  Object.fromEntries(
    [
      "backend",
      "web",
      "browser",
      "browser-pure",
      "browser-related",
      "e2e",
      "hermes",
      "quality",
    ].map((flag) => [flag, value]),
  );
const allRan: Needs = {
  changes: { result: "success", outputs: flags("true") },
  backend: ran(),
  unit: ran(),
  "browser-pure": ran(),
  "browser-related": ran(),
  e2e: ran(),
  browser: ran(),
  hermes: ran(),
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
  const failed = judge({ ...allRan, hermes: ran("failure") });
  assert.deepEqual(
    failed.filter((verdict) => !verdict.pass).map((verdict) => verdict.name),
    ["hermes"],
  );
});

test("건너뛰기로 한 검사는 생략만 통과다. 판정 job 이 실패하면 모두 실패다", () => {
  const skipped: Needs = Object.fromEntries(
    Object.entries(allRan).map(([name, need]) => [
      name,
      ["changes", "quality", "unit"].includes(name) ? need : ran("skipped"),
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
    judge({ ...skipped, backend: ran() }).find(
      (verdict) => verdict.name === "backend",
    )!.pass,
    false,
  );
});

test("브라우저는 판정을 통과해도 폭별 shard 가 모두 한 번씩 성공해야 통과한다", () => {
  const shards = (project: string, failing = 0) =>
    Array.from({ length: SHARDS }, (_, index) => ({
      name: `browser / browser-${project}-shard-${index + 1}`,
      run_attempt: 1,
      conclusion: index + 1 === failing ? "failure" : "success",
    }));
  const verdicts = withShards(
    judge(allRan),
    allRan,
    // 재사용 workflow 안의 job 은 부르는 job 의 이름이 앞에 붙어 온다.
    latestJobs([...shards("mobile"), ...shards("desktop", 3)]),
  );
  const browser = verdicts.filter((verdict) =>
    ["browser-mobile", "browser-desktop"].includes(verdict.name),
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
    browser: ran("skipped"),
  };
  assert.ok(
    withShards(judge(notRun), notRun, []).every((verdict) => verdict.pass),
  );
});

test("검사 job 하나가 실패, 취소, 잘못 건너뜀, 결과 없음이면 그 이름이 실패하고 까닭에 job 이름이 나온다", () => {
  const works = new Set(REQUIRED.flatMap((entry) => entry.works));
  for (const work of works) {
    for (const result of ["failure", "cancelled", "skipped", undefined]) {
      const needs = { ...allRan, [work]: { ...allRan[work], result } };
      const failed = judge(needs).filter((verdict) => !verdict.pass);
      const owners = REQUIRED.filter((entry) => entry.works.includes(work));
      assert.deepEqual(
        failed.map((verdict) => verdict.name),
        owners.map((entry) => entry.name),
        `${work} ${result}`,
      );
      for (const verdict of failed)
        assert.ok(verdict.reason.includes(work), verdict.reason);
    }
  }
});

test("취소된 실행은 새 커밋이 왔거나 같은 커밋에서 뒤에 시작한 실행이 돌고 있을 때만 판정을 넘긴다", () => {
  const run = (id: number, status = "completed", minute = id, pr = 7) => ({
    id,
    status,
    run_started_at: `2026-12-24T00:0${minute}:00Z`,
    display_title: `PR #${pr}: 변경`,
  });
  const pr = { number: 7, headSha: "a", currentSha: "a" };
  const own = run(1, "in_progress");
  assert.equal(replaced([run(2, "pending"), own], 1, pr), true);
  // 다시 돌린 실행은 번호가 앞서도 시작이 뒤다.
  assert.equal(
    replaced([run(2, "in_progress"), run(1, "pending", 3)], 2, pr),
    true,
  );
  assert.equal(replaced([own], 1, { ...pr, currentSha: "b" }), true);
  // 대신할 실행이 없는 취소는 실패로 드러낸다.
  assert.equal(replaced([own], 1, pr), false);
  assert.equal(replaced([run(2), own], 1, pr), false);
  assert.equal(replaced([run(2, "pending", 2, 70), own], 1, pr), false);
  assert.equal(
    replaced([run(0, "in_progress"), own], 1, pr),
    false,
    "앞서 시작한 실행",
  );
});

test("필수 검사 이름은 한 번씩만 있다", () => {
  const names = REQUIRED.map((entry) => entry.name);
  assert.equal(new Set(names).size, names.length);
});

test("명령은 이름마다 판정을 모두 내고, 하나라도 틀리면 종료 코드 1 로, Draft 의 가벼운 실행이면 0 으로 끝난다", async () => {
  const { spawnSync } = await import("node:child_process");
  const { mkdtempSync, readFileSync, rmSync } = await import("node:fs");
  const { tmpdir } = await import("node:os");
  const { join } = await import("node:path");
  const { fileURLToPath } = await import("node:url");
  const script = fileURLToPath(new URL("./ci-required.ts", import.meta.url));
  const dir = mkdtempSync(join(tmpdir(), "ci-required-"));
  // 브라우저를 건너뛴 보통 PR 이라 shard 를 조회하지 않는다.
  const fast: Needs = {
    ...allRan,
    changes: {
      result: "success",
      outputs: { ...flags("true"), browser: "false" },
    },
    browser: ran("skipped"),
  };
  const run = (name: string, needs: Needs) => {
    const summary = join(dir, name);
    const result = spawnSync(process.execPath, [script], {
      encoding: "utf8",
      env: {
        ...process.env,
        GITHUB_REPOSITORY: "",
        GITHUB_RUN_ID: "",
        GH_TOKEN: "",
        GITHUB_STEP_SUMMARY: summary,
        NEEDS: JSON.stringify(needs),
      },
    });
    return { ...result, summary: readFileSync(summary, "utf8") };
  };
  try {
    const ok = run("ok", fast);
    assert.equal(ok.status, 0, ok.stderr);
    for (const { name } of REQUIRED)
      assert.match(ok.stdout, new RegExp(`^통과 ${name}:`, "m"));
    for (const result of ["failure", "cancelled", "skipped"]) {
      const failed = run(result, { ...fast, backend: ran(result) });
      assert.equal(failed.status, 1, result);
      assert.match(
        failed.stdout,
        new RegExp(`^실패 backend: .*backend=${result}`, "m"),
      );
      assert.match(failed.stdout, /^통과 hermes:/m);
      assert.match(failed.summary, /\| backend \| 실패 \| .*\|/);
    }
    assert.equal(run("empty", {}).status, 1);
    // Draft 의 가벼운 실행은 실패를 요약에만 남긴다. draft-checks 가 실패로 남으면 Ready 에서 모두 통과해도 머지가 막힌다.
    const draft = (light: string): Needs => ({
      ...Object.fromEntries(
        Object.keys(allRan).map((name) => [name, ran("skipped")]),
      ),
      changes: { result: "success", outputs: { ...flags("false"), light } },
      quality: { result: "success", outputs: { "web-result": "skipped" } },
      unit: ran("failure"),
    });
    const light = run("light", draft("true"));
    assert.equal(light.status, 0, light.stderr);
    assert.match(light.stdout, /^실패 unit: .*unit=failure/m);
    assert.match(light.summary, /\| unit \| 실패 \|/);
    // 같은 실패라도 가벼운 실행이라고 분명히 정하지 않았으면 실패로 끝난다.
    for (const value of ["false", ""])
      assert.equal(run(`light-${value}`, draft(value)).status, 1, value);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
