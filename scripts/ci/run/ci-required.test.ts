import assert from "node:assert/strict";
import test from "node:test";
import { latestJobs } from "../browser/browser-ci.mjs";
import {
  REQUIRED,
  SHARDS,
  combined,
  judge,
  settledShards,
  SHARD_WAITS,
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
      ["changes", "quality"].includes(name) ? need : ran("skipped"),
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
    Array.from({ length: SHARDS[project] }, (_, index) => ({
      name: `browser / browser-${project}-shard-${index + 1}`,
      run_attempt: 1,
      conclusion: index + 1 === failing ? "failure" : "success",
    }));
  const verdicts = withShards(
    judge(allRan),
    allRan,
    // 재사용 workflow 안의 job 은 부르는 job 의 이름이 앞에 붙어 온다.
    latestJobs([...shards("mobile"), ...shards("desktop", SHARDS.desktop)]),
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

test("끝난 shard 가 아직 도는 중으로 조회되면 다시 조회하고, 실패한 shard 는 기다리지 않으며, 끝내 반영되지 않으면 실패로 둔다", async () => {
  const names = ["mobile", "desktop"].flatMap((project) =>
    Array.from(
      { length: SHARDS[project] },
      (_, index) => `browser-${project}-shard-${index + 1}`,
    ),
  );
  const answer = (status: string, conclusion: string | null) =>
    names.map((name) => ({ name, run_attempt: 1, status, conclusion }));
  const run = async (answers: ReturnType<typeof answer>[]) => {
    let calls = 0;
    const jobs = await settledShards(
      ["mobile", "desktop"],
      async () => answers[Math.min(calls++, answers.length - 1)],
      async () => {},
    );
    const pass = withShards(judge(allRan), allRan, jobs).every(
      (verdict) => verdict.pass,
    );
    return { calls, pass };
  };
  const late = answer("in_progress", null);
  assert.deepEqual(await run([late, late, answer("completed", "success")]), {
    calls: 3,
    pass: true,
  });
  assert.deepEqual(await run([late, answer("completed", "failure")]), {
    calls: 2,
    pass: false,
  });
  assert.deepEqual(await run([answer("completed", "failure")]), {
    calls: 1,
    pass: false,
  });
  assert.deepEqual(await run([late]), { calls: SHARD_WAITS + 1, pass: false });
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
        VERIFIED_REUSE: "[]",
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
    const rejectedReuse = run("rejected-reuse", {
      ...fast,
      changes: {
        result: "success",
        outputs: {
          ...fast.changes.outputs,
          "reuse-run-id": "9",
          "reuse-backend": "true",
        },
      },
      backend: ran("skipped"),
    });
    assert.equal(rejectedReuse.status, 1);
    assert.match(
      rejectedReuse.stdout,
      /^실패 backend: .*재검증하지 못했다.*최신 main을 반영한 새 CI 실행.*backend=skipped/m,
    );
    assert.match(
      rejectedReuse.summary,
      /\| backend \| 실패 \| .*재검증하지 못했다.*최신 main을 반영한 새 CI 실행/,
    );
    assert.equal(run("empty", {}).status, 1);
    // Draft 실행은 실패를 요약에만 남긴다. draft-checks 가 실패로 남으면 Ready 에서 모두 통과해도 머지가 막힌다.
    const drafted = (draft: string): Needs => ({
      ...Object.fromEntries(
        Object.keys(allRan).map((name) => [name, ran("skipped")]),
      ),
      changes: { result: "success", outputs: { ...flags("false"), draft } },
      quality: { result: "failure", outputs: { "web-result": "skipped" } },
    });
    const draft = run("draft", drafted("true"));
    assert.equal(draft.status, 0, draft.stderr);
    assert.match(draft.stdout, /^실패 quality: .*quality=failure/m);
    assert.match(draft.summary, /\| quality \| 실패 \|/);
    // 같은 실패라도 Draft 라고 분명히 정하지 않았으면 실패로 끝난다.
    for (const value of ["false", ""])
      assert.equal(run(`draft-${value}`, drafted(value)).status, 1, value);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("앞 실행을 독립적으로 다시 확인한 묶음만 생략을 통과로 본다", () => {
  const needs: Needs = {
    ...allRan,
    changes: {
      result: "success",
      outputs: {
        ...allRan.changes.outputs,
        "reuse-run-id": "9",
        "reuse-backend": "true",
        "reuse-browser": "true",
      },
    },
    backend: ran("skipped"),
    browser: ran("skipped"),
  };
  const failed = judge(needs).filter((v) => !v.pass);
  assert.deepEqual(
    failed.map((v) => v.name),
    ["backend", "browser-mobile", "browser-desktop"],
  );
  for (const verdict of failed) {
    assert.match(verdict.reason, /이전 검사 결과 재사용을 재검증하지 못했다/);
    assert.match(verdict.reason, /최신 main을 반영한 새 CI 실행/);
  }
  const partiallyVerified = judge(needs, new Set(["backend"]));
  assert.ok(partiallyVerified.find((v) => v.name === "backend")?.reused);
  assert.deepEqual(
    partiallyVerified.filter((v) => !v.pass).map((v) => v.name),
    ["browser-mobile", "browser-desktop"],
  );
  assert.ok(
    partiallyVerified
      .filter((v) => !v.pass)
      .every((v) => v.reason.includes("재검증하지 못했다")),
  );
  for (const outputs of [
    { ...needs.changes.outputs, "reuse-run-id": "" },
    { ...needs.changes.outputs, "reuse-backend": "false" },
  ]) {
    const unrelated = judge({
      ...needs,
      changes: { result: "success", outputs },
    }).find((v) => v.name === "backend")!;
    assert.equal(unrelated.pass, false);
    assert.doesNotMatch(unrelated.reason, /재검증하지 못했다/);
  }
  const verified = judge(needs, new Set(["backend", "browser"]));
  assert.ok(verified.every((v) => v.pass));
  assert.deepEqual(
    verified.filter((v) => v.reused).map((v) => v.name),
    ["backend", "browser-mobile", "browser-desktop"],
  );
  assert.ok(withShards(verified, needs, []).every((v) => v.pass));
  // 출력만으로는 증거를 만들지 못하고, 앞 검사 실패를 다시 확인한 성공으로 바꾸지 않는다.
  assert.equal(
    judge({ ...needs, backend: ran("failure") }, new Set(["backend"])).find(
      (v) => v.name === "backend",
    )?.pass,
    false,
  );
  assert.equal(
    judge(
      {
        ...needs,
        changes: { result: "failure", outputs: needs.changes.outputs },
      },
      new Set(["backend"]),
    ).find((v) => v.name === "backend")?.pass,
    false,
  );
});

test("다시 확인한 결과도 quality 와 짧은 검사를 생략하지 않는다", () => {
  const needs: Needs = {
    ...allRan,
    changes: {
      result: "success",
      outputs: {
        ...allRan.changes.outputs,
        "reuse-run-id": "9",
        "reuse-quality": "true",
        "reuse-browser-pure": "true",
      },
    },
    quality: ran("skipped"),
    "browser-pure": ran("skipped"),
  };
  const verdicts = judge(needs, new Set(["quality", "browser-pure"]));
  for (const name of ["quality", "web", "browser-pure"])
    assert.equal(verdicts.find((v) => v.name === name)?.pass, false, name);
});
