import assert from "node:assert/strict";
import test from "node:test";
import { spawnSync } from "node:child_process";
import {
  mkdirSync,
  mkdtempSync,
  writeFileSync,
  rmSync,
  readFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve, delimiter } from "node:path";
import {
  reviewDiagnostic,
  isQuotaExhausted,
} from "./claude-review-diagnostic.ts";
import { parseDiff } from "./review-range.ts";
import { buildReview, readMark } from "./review-report.ts";
import { reviewForPublish, type Recorded } from "./claude-review.ts";

const event = {
  type: "rate_limit_event",
  rate_limit_info: { status: "rejected", rateLimitType: "five_hour" },
};
const error = { type: "assistant", error: "rate_limit" };
const result = {
  type: "result",
  subtype: "success",
  is_error: true,
  api_error_status: 429,
};
const exhausted = (...messages: object[]) =>
  isQuotaExhausted(reviewDiagnostic(JSON.stringify(messages)));

test("마지막 SDK 한도 이벤트가 사용량 소진을 명시하고 실행이 그 오류로 끝났을 때만 인정한다", () => {
  assert.ok(exhausted(event, error, result));
  for (const messages of [
    [error, result],
    [event, { type: "assistant" }, error, result],
    [event, error, result, result],
    [event, error],
    [event, error, { ...result, is_error: false }],
    [event, error, { ...result, api_error_status: 503 }],
    [event, error, { ...result, structured_output: {} }],
    [event, error, { ...result, subtype: "error_max_turns" }],
    [event, { ...error, error: "billing_error" }, result],
    [
      event,
      { ...event, rate_limit_info: { status: "allowed_warning" } },
      error,
      result,
    ],
    [
      {
        ...event,
        rate_limit_info: { status: "rejected", rateLimitType: "other" },
      },
      error,
      result,
    ],
    [
      { type: "user", content: JSON.stringify(event) },
      error,
      { ...result, result: "usage limit" },
    ],
  ])
    assert.equal(exhausted(...messages), false);
});

const parts = [
  { number: 1, threads: [] },
  { number: 2, threads: [] },
];
const limit: Recorded = {
  key: "run",
  number: 1,
  files: [],
  result: "",
  used: "",
  quotaExhausted: true,
};
const ok: Recorded = {
  key: "run",
  number: 2,
  files: [],
  used: "m",
  result: JSON.stringify({
    complete: true,
    summary: "완료",
    findings: [],
    previous: [],
  }),
};
test("소진과 함께 누락이나 실패가 있으면 경고로 덮지 않는다", () => {
  const check = (records: Recorded[]) =>
    reviewForPublish(parts, new Map(records.map((r) => [r.number, r])), []) ===
    null;
  assert.equal(check([limit, ok]), true);
  assert.equal(check([{ ...ok, number: 1 }, ok]), false);
  for (const records of [
    [limit],
    [limit, { ...ok, result: "" }],
    [limit, { ...ok, result: "{}" }],
    [limit, { ...ok, result: ok.result.replace("true", "false") }],
    [{ ...limit, result: ok.result }, ok],
  ])
    assert.throws(() => check(records));
});

const head = "a".repeat(40);
test("한 부분의 사용량이 소진돼도 다른 부분의 차단 지적은 게시하고 현재 커밋을 검토 완료로 기록하지 않는다", () => {
  for (const severity of ["P1", "P2"]) {
    const finding = {
      severity,
      path: "a.ts",
      line: 1,
      title: "고쳐야 할 오류",
      rules: [],
      body: "오류가 발생한다.",
    };
    const report = {
      ...ok,
      result: JSON.stringify({ ...JSON.parse(ok.result), findings: [finding] }),
    };
    const recorded = new Map([
      [1, { ...limit, files: ["b.ts"] }],
      [2, report],
    ]);
    const result = reviewForPublish(parts, recorded, []);
    assert.ok(result);
    assert.equal(result.complete, false);
    assert.deepEqual(result.unfinished, ["b.ts"]);
    assert.deepEqual(result.findings, [finding]);
    const review = buildReview({
      result,
      threads: [],
      last: null,
      files: parseDiff(
        "diff --git a/a.ts b/a.ts\n--- a/a.ts\n+++ b/a.ts\n@@ -0,0 +1 @@\n+1\n",
      ),
      title: "합성 검사",
      head,
      scope: "",
      model: "m",
      requested: "m",
      risk: false,
      size: null,
    });
    assert.equal(review.comments.length, 1);
    assert.match(review.comments[0].body, /고쳐야 할 오류/);
    assert.equal(readMark(review.body)?.reviewed, null);
  }
});

test("기록과 게시에서 명시적 소진만 경고하고 오류, 결과 누락, 다른 실행의 결과는 실패한다", (t) => {
  const cwd = mkdtempSync(join(tmpdir(), "quota-test-"));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  mkdirSync(join(cwd, "input", "1"), { recursive: true });
  writeFileSync(join(cwd, "input", "1", "paths.json"), '["a.ts"]');
  const execution = join(cwd, "claude-execution-output.json");
  const run = (command: string, env: Record<string, string> = {}) =>
    spawnSync(
      process.execPath,
      [resolve("scripts/pr/claude-review.ts"), command, "result"],
      {
        cwd,
        encoding: "utf8",
        env: {
          PATH: cwd + delimiter + process.env.PATH,
          GITHUB_REPOSITORY: "owner/repo",
          PR_NUMBER: "7",
          REVIEW_PREPARE: "success",
          REVIEW_HEAD: head,
          REVIEW_KEY: "run",
          REVIEW_PART: "1",
          REVIEW_PARTS: JSON.stringify(parts.slice(0, 1)),
          REVIEW_JOB: "success",
          CLAUDE_OUTCOME: "failure",
          RUNNER_TEMP: cwd,
          EXECUTION_FILE: execution,
          ...env,
        },
      },
    );
  // 조회만 허용하는 대역이다. 댓글이나 리뷰 게시 요청은 실패한다.
  writeFileSync(
    join(cwd, "gh"),
    `#!/usr/bin/env node
 const args=process.argv.slice(2).join(" ");
 if(args.includes("--method"))process.exit(1);
 if(args.includes("graphql"))console.log(JSON.stringify([{data:{repository:{pullRequest:{reviewThreads:{nodes:[]}}}}}]));
 else if(args.includes("reviews?"))console.log("[]");
 else console.log(JSON.stringify({head:{sha:"${head}"},base:{sha:"${head}"},labels:[]}));
 `,
    { mode: 0o755 },
  );
  writeFileSync(
    join(cwd, "git"),
    `#!/usr/bin/env node
 if(process.argv.includes("merge-base"))console.log("${head}");
 `,
    { mode: 0o755 },
  );
  assert.equal(run("record").status, 1);
  for (const messages of [
    [error, result],
    [event, error],
    [event, error, { ...result, api_error_status: 500 }],
    [event, error, { ...result, subtype: "error_during_execution" }],
  ]) {
    writeFileSync(execution, JSON.stringify(messages));
    assert.equal(run("record").status, 1);
  }
  writeFileSync(execution, JSON.stringify([event, error, result]));
  assert.equal(run("record", { CLAUDE_OUTCOME: "success" }).status, 1);
  assert.equal(run("record", { REVIEW_RESULT: ok.result }).status, 1);
  assert.equal(run("record").status, 0);
  assert.equal(
    JSON.parse(readFileSync(join(cwd, "result/result-1.json"), "utf8"))
      .quotaExhausted,
    true,
  );
  const published = run("publish");
  assert.equal(published.status, 0, published.stdout);
  assert.deepEqual(
    published.stdout
      .split("\n")
      .filter((line) => line.includes("orch-claude-review:")),
    [
      `orch-claude-review:v1 Claude 사용량 소진 · PR #7 · ${head} · 대체 요청 미발송`,
    ],
  );
  assert.doesNotMatch(published.stdout, /::warning/);
  assert.doesNotMatch(published.stdout, /리뷰를 게시했다/);
  const failures: Record<string, string>[] = [
    { REVIEW_JOB: "failure" },
    { REVIEW_KEY: "other" },
    { REVIEW_HEAD: "b".repeat(40) },
    { REVIEW_PARTS: JSON.stringify(parts) },
  ];
  for (const env of failures) {
    const stopped = run("publish", env);
    assert.equal(stopped.status, 1);
    assert.doesNotMatch(stopped.stdout, /::warning|orch-claude-review:/);
  }
});

test("기본 브랜치가 사용량 판정을 지원할 때만 실패한 단계의 상태를 기록기로 넘긴다", () => {
  const workflow = readFileSync(".github/workflows/claude-review.yml", "utf8");
  assert.match(workflow, /quotaCheck: .*steps\.prepare\.outputs\.quotaCheck/);
  assert.match(
    workflow,
    /id: claude\n(?: +#.*\n)* +continue-on-error: .*needs\.prepare\.outputs\.quotaCheck == 'true'/,
  );
  assert.match(workflow, /CLAUDE_OUTCOME: .*steps\.claude\.outcome/);
});
