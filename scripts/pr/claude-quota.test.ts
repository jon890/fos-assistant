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
  const comments = join(cwd, "comments.json");
  const threads = join(cwd, "threads.json");
  const calls = join(cwd, "gh-calls.txt");
  const postedReview = join(cwd, "posted-review.json");
  writeFileSync(comments, "[]");
  writeFileSync(threads, "[]");
  const run = (command: string, env: Record<string, string> = {}) => {
    writeFileSync(calls, "");
    return spawnSync(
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
          FIXTURE_COMMENTS: comments,
          FIXTURE_THREADS: threads,
          FIXTURE_CALLS: calls,
          FIXTURE_POSTED_REVIEW: postedReview,
          ...env,
        },
      },
    );
  };
  // 조회만 허용하는 대역이다. 댓글이나 리뷰 게시 요청은 실패한다.
  writeFileSync(
    join(cwd, "gh"),
    `#!/usr/bin/env node
 const args=process.argv.slice(2).join(" ");
 const {readFileSync,appendFileSync,writeFileSync} = require("node:fs");
 const priorCalls=readFileSync(process.env.FIXTURE_CALLS,"utf8");
 appendFileSync(process.env.FIXTURE_CALLS,args+"\\n");
 if(args.includes("--method")) {
   if(process.env.FIXTURE_ALLOW_REVIEW_POST==="1" && args.endsWith("/reviews --method POST --input -")) {
     writeFileSync(process.env.FIXTURE_POSTED_REVIEW,readFileSync(0,"utf8"));
     console.log(JSON.stringify({html_url:"https://example.invalid/review"}));
     process.exit(0);
   }
   process.exit(1);
 }
 if(args.includes("graphql")) {
   const nodes=JSON.parse(readFileSync(process.env.FIXTURE_THREADS,"utf8"));
   if(process.env.FIXTURE_REOPEN_AFTER_POST==="1" && priorCalls.includes("/reviews --method POST"))nodes[0].isResolved=false;
   console.log(JSON.stringify([{data:{repository:{pullRequest:{reviewThreads:{nodes}}}}}]));
 }
 else if(args.includes("/comments?")) {
   if(process.env.FIXTURE_COMMENTS_ERROR==="1")process.exit(1);
   console.log(readFileSync(process.env.FIXTURE_COMMENTS,"utf8"));
 }
 else if(args.includes("reviews?"))console.log(process.env.FIXTURE_SAVED_REVIEW==="1"
    ? JSON.stringify([[{user:{login:"github-actions[bot]"},body:JSON.parse(readFileSync(process.env.FIXTURE_POSTED_REVIEW,"utf8")).body}]])
    : "[]");
 else {
   const changed=process.env.FIXTURE_NEW_HEAD && priorCalls.includes("/comments?");
   console.log(JSON.stringify({head:{sha:changed?process.env.FIXTURE_NEW_HEAD:"${head}"},base:{sha:"${head}"},labels:[],title:"합성 PR"}));
 }
 `,
    { mode: 0o755 },
  );
  writeFileSync(
    join(cwd, "git"),
    `#!/usr/bin/env node
 if(process.argv.includes("merge-base"))console.log("${head}");
 if(process.argv.includes("--unified=3"))console.log(${JSON.stringify("diff --git a/a.ts b/a.ts\n--- a/a.ts\n+++ b/a.ts\n@@ -0,0 +1 @@\n+1")});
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
  // 고정 이름의 파일이 있어도 action 출력이 비면 이번 실행에서 남긴 기록인지 추정하지 않는다.
  assert.equal(run("record", { EXECUTION_FILE: "" }).status, 1);
  assert.equal(run("record").status, 0);
  assert.equal(
    JSON.parse(readFileSync(join(cwd, "result/result-1.json"), "utf8"))
      .quotaExhausted,
    true,
  );
  const summaryFile = join(cwd, "summary.md");
  const published = run("publish", { GITHUB_STEP_SUMMARY: summaryFile });
  assert.equal(published.status, 1, published.stdout);
  assert.match(published.stdout, /needs_review/);
  assert.match(published.stdout, /orch-claude-review:v1/);
  assert.match(readFileSync(summaryFile, "utf8"), /Claude 사용량 소진/);

  const codex = (
    state: object = {},
    user: object = { login: "chatgpt-codex-connector[bot]", type: "Bot" },
  ) => ({
    user,
    body:
      "<!-- codex-pull-request-review-summary -->\n" +
      "<!-- codex-review-state:v1 " +
      JSON.stringify({
        code_review: {
          commit_sha: head,
          status: "completed",
          has_any_findings: false,
          has_unresolved_findings: false,
          ...state,
        },
      }) +
      " -->",
  });
  for (const entry of [
    codex({ commit_sha: "b".repeat(40) }),
    codex({ commit_sha: head.slice(0, 10) }),
    codex({ status: "in_progress" }),
    codex({ status: "failed" }),
    codex({ has_any_findings: true }),
    codex({ has_unresolved_findings: true }),
    codex({ has_unresolved_findings: null }),
    codex({}, { login: "someone", type: "User" }),
    codex({}, { login: "chatgpt-codex-connector[bot]", type: "User" }),
    { ...codex(), body: "<!-- codex-review-receipt:v1 -->" },
    {
      ...codex(),
      body: "<!-- codex-pull-request-review-summary -->\n<!-- codex-review-state:v1 broken -->",
    },
  ]) {
    writeFileSync(comments, JSON.stringify([[entry]]));
    const pending = run("publish");
    assert.equal(pending.status, 1, pending.stdout);
    assert.match(pending.stdout, /needs_review/);
  }
  for (const response of [
    "broken",
    "{}",
    "[]",
    JSON.stringify([[codex(), codex()]]),
  ]) {
    writeFileSync(comments, response);
    const pending = run("publish");
    assert.equal(pending.status, 1, pending.stdout);
    assert.match(pending.stdout, /needs_review/);
  }
  // 공식 요약을 읽을 뿐 요청 댓글이나 Claude 리뷰 기록을 게시하지 않는다.
  writeFileSync(comments, JSON.stringify([[codex()]]));
  const inaccessible = run("publish", { FIXTURE_COMMENTS_ERROR: "1" });
  assert.equal(inaccessible.status, 1, inaccessible.stdout);
  assert.match(inaccessible.stdout, /needs_review/);
  const changed = run("publish", { FIXTURE_NEW_HEAD: "b".repeat(40) });
  assert.equal(changed.status, 1, changed.stdout);
  assert.match(changed.stdout, /needs_review/);
  const verified = run("publish");
  assert.equal(verified.status, 0, verified.stdout);
  assert.match(verified.stdout, /Codex/);
  assert.match(verified.stdout, new RegExp(head));
  // 큐가 새 검토를 요청하게 만드는 소진 표시는 이미 완료된 검토에는 내지 않는다.
  assert.doesNotMatch(verified.stdout, /orch-claude-review:v1/);
  const repeated = run("publish");
  assert.equal(repeated.status, 0, repeated.stdout);
  assert.doesNotMatch(
    readFileSync(calls, "utf8"),
    /(?:comments|reviews).*--method/,
  );
  // 해결되지 않은 스레드는 동일 커밋의 clean 요약이 있어도 통과하지 않는다.
  writeFileSync(
    threads,
    JSON.stringify([
      {
        isResolved: false,
        path: "a.ts",
        line: 1,
        comments: {
          nodes: [
            {
              databaseId: 9,
              url: "",
              body: "P2",
              author: { login: "chatgpt-codex-connector", __typename: "Bot" },
              authorAssociation: "NONE",
            },
          ],
        },
      },
    ]),
  );
  const unresolved = run("publish");
  assert.equal(unresolved.status, 1, unresolved.stdout);
  assert.match(unresolved.stdout, /needs_review/);
  // 닫았지만 Claude가 고친 것을 확인하지 않은 차단 지적은 Codex 요약만으로 통과하지 않는다.
  writeFileSync(
    threads,
    JSON.stringify([
      {
        isResolved: true,
        path: "a.ts",
        line: 1,
        comments: {
          nodes: [
            {
              databaseId: 9,
              url: "",
              body: "**🟠 P2 - 적극적으로 고려해주세요 (머지 전 반영 권장)**",
              author: { login: "github-actions", __typename: "Bot" },
              authorAssociation: "NONE",
            },
          ],
        },
      },
    ]),
  );
  const unchecked = run("publish", {
    REVIEW_PARTS: JSON.stringify([{ number: 1, threads: [9] }]),
  });
  assert.equal(unchecked.status, 1, unchecked.stdout);
  assert.match(unchecked.stdout, /닫혔지만.*Claude.*재확인/);
  assert.match(unchecked.stdout, /needs_review/);

  const priorPart = [
    { number: 1, threads: [] },
    { number: 2, threads: [9] },
  ];
  const previous = [{ id: 9, status: "fixed", note: "고친 것을 확인했다." }];
  const priorResult = (overrides: object = {}) =>
    writeFileSync(
      join(cwd, "result/result-2.json"),
      JSON.stringify({
        ...ok,
        files: ["a.ts"],
        result: JSON.stringify({
          ...JSON.parse(ok.result),
          previous,
          ...overrides,
        }),
      }),
    );
  const recheck = (env: Record<string, string> = {}) =>
    run("publish", {
      REVIEW_PARTS: JSON.stringify(priorPart),
      FIXTURE_ALLOW_REVIEW_POST: "1",
      ...env,
    });
  priorResult();
  const fixed = recheck();
  assert.equal(fixed.status, 0, fixed.stdout);
  assert.match(fixed.stdout, /Codex 리뷰 완료 확인/);
  const fixedReview = JSON.parse(readFileSync(postedReview, "utf8"));
  assert.equal(fixedReview.commit_id, head);
  assert.deepEqual(fixedReview.comments, []);
  assert.equal(readMark(fixedReview.body)?.reviewed, null);
  assert.deepEqual(readMark(fixedReview.body)?.settled, [9]);
  assert.match(fixedReview.body, /확인한 앞 지적만 기록합니다/);
  assert.match(
    fixedReview.body,
    /체크 결과는 현재 커밋의 Codex 리뷰 완료와 스레드 확인에 따릅니다/,
  );
  assert.doesNotMatch(fixedReview.body, /체크를 실패로 두고/);
  const repeatedRecheck = recheck({
    FIXTURE_SAVED_REVIEW: "1",
    FIXTURE_ALLOW_REVIEW_POST: "",
  });
  assert.equal(repeatedRecheck.status, 0, repeatedRecheck.stdout);
  assert.doesNotMatch(
    readFileSync(calls, "utf8"),
    /(?:comments|reviews).*--method/,
  );
  priorResult({ previous: [{ ...previous[0], status: "answered" }] });
  assert.equal(recheck().status, 0);
  const reopened = recheck({ FIXTURE_REOPEN_AFTER_POST: "1" });
  assert.equal(reopened.status, 1, reopened.stdout);
  assert.match(reopened.stdout, /needs_review/);
  const postFailed = recheck({ FIXTURE_ALLOW_REVIEW_POST: "" });
  assert.equal(postFailed.status, 1, postFailed.stdout);
  assert.doesNotMatch(postFailed.stdout, /Codex 리뷰 완료 확인/);
  writeFileSync(comments, "[]");
  priorResult();
  const noCodex = recheck();
  assert.equal(noCodex.status, 1, noCodex.stdout);
  assert.match(noCodex.stdout, /needs_review/);
  const noCodexReview = JSON.parse(readFileSync(postedReview, "utf8"));
  assert.equal(noCodexReview.body, fixedReview.body);
  assert.equal(readMark(noCodexReview.body)?.reviewed, null);
  writeFileSync(comments, JSON.stringify([[codex()]]));
  priorResult({ complete: false });
  assert.equal(recheck().status, 1);
  priorResult({ previous: [] });
  assert.equal(recheck().status, 1);
  priorResult({ previous: [{ ...previous[0], status: "open" }] });
  const stillOpen = recheck();
  assert.equal(stillOpen.status, 1, stillOpen.stdout);
  assert.doesNotMatch(stillOpen.stdout, /Codex 리뷰 완료 확인/);
  priorResult({ previous: [] });
  const skippedRecheck = recheck({
    REVIEW_PARTS: JSON.stringify([
      { number: 1, threads: [9] },
      { number: 2, threads: [] },
    ]),
  });
  assert.equal(skippedRecheck.status, 1, skippedRecheck.stdout);
  assert.match(skippedRecheck.stdout, /닫혔지만.*Claude.*재확인/);
  priorResult();
  const changedWhileChecking = recheck({ FIXTURE_NEW_HEAD: "b".repeat(40) });
  assert.equal(changedWhileChecking.status, 1, changedWhileChecking.stdout);
  assert.match(changedWhileChecking.stdout, /새 커밋/);
  rmSync(join(cwd, "result/result-2.json"));
  writeFileSync(threads, "[]");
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
  const finding = {
    severity: "P2",
    path: "a.ts",
    line: 1,
    title: "차단 지적",
    rules: [],
    body: "실패한다.",
  };
  writeFileSync(
    join(cwd, "result/result-2.json"),
    JSON.stringify({
      ...ok,
      files: ["a.ts"],
      result: JSON.stringify({
        ...JSON.parse(ok.result),
        findings: [finding],
      }),
    }),
  );
  const partial = run("publish", {
    REVIEW_PARTS: JSON.stringify(parts),
    FIXTURE_ALLOW_REVIEW_POST: "1",
  });
  assert.equal(partial.status, 1, partial.stdout);
  assert.match(partial.stdout, /리뷰를 게시했다:[\s\S]*orch-claude-review:v1/);
  assert.match(partial.stdout, /사용량이 돌아오면 실행 전체를 다시 돌린다/);
  const posted = JSON.parse(readFileSync(postedReview, "utf8"));
  assert.equal(posted.commit_id, head);
  assert.match(posted.comments[0].body, /차단 지적/);
  assert.equal(readMark(posted.body)?.reviewed, null);
  assert.match(posted.body, /체크를 실패로 두고/);
  assert.doesNotMatch(posted.body, /체크 결과는 현재 커밋의 Codex 리뷰 완료/);
  // 게시 실패는 소진만으로 덮지 않는다.
  const failedPost = run("publish", { REVIEW_PARTS: JSON.stringify(parts) });
  assert.equal(failedPost.status, 1, failedPost.stdout);
  assert.doesNotMatch(failedPost.stdout, /orch-claude-review:v1/);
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
