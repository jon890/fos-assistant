import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import test from "node:test";
import { fileURLToPath } from "node:url";
import {
  exitCodeOf,
  parseOptions,
  report,
  UsageError,
  type EvalView,
} from "./run-eval.ts";

const SCRIPT = fileURLToPath(new URL("./run-eval.ts", import.meta.url));

const view = (overrides: Partial<EvalView> = {}): EvalView => ({
  publicId: "0b0f2f0e-0000-4000-8000-000000000001",
  status: "PASSED",
  tier: "HIGH",
  elapsedMs: 61_000,
  cleaned: true,
  environmentError: false,
  bundles: [
    {
      id: "answer-quality",
      status: "PENDING_COMPARE",
      passed: 2,
      ran: 2,
      skipped: 0,
      errors: 0,
      answer: { reasons: [] },
    },
  ],
  items: [
    {
      bundle: "answer-quality",
      question: "shop-vacuum",
      status: "PASSED",
      reasonCode: null,
      failures: [],
      elapsedMs: 30_000,
      conversationPublicId: "0b0f2f0e-0000-4000-8000-0000000000aa",
      executionIds: [11],
      keep: true,
    },
    {
      bundle: "answer-quality",
      question: "life-fraction",
      status: "PASSED",
      reasonCode: null,
      failures: [],
      elapsedMs: 31_000,
      conversationPublicId: null,
      executionIds: [],
      keep: false,
    },
  ],
  ...overrides,
});

test("묶음을 여럿 받고 겹친 id 는 한 번만 보낸다. 묶음을 적지 않으면 전체다", () => {
  assert.deepEqual(
    parseOptions([
      "--bundle",
      "answer-quality",
      "--bundle",
      "service-concepts",
      "--bundle",
      "answer-quality",
    ]),
    {
      bundles: ["answer-quality", "service-concepts"],
      tier: null,
      model: null,
      pollMs: 15_000,
      maxWaitMs: 240 * 60_000,
    },
  );
  assert.deepEqual(parseOptions([]), {
    bundles: [],
    tier: null,
    model: null,
    pollMs: 15_000,
    maxWaitMs: 240 * 60_000,
  });
  assert.deepEqual(
    parseOptions([
      "--tier",
      "PRO",
      "--poll-seconds",
      "5",
      "--max-wait-minutes",
      "30",
    ]),
    {
      bundles: [],
      tier: "PRO",
      model: null,
      pollMs: 5_000,
      maxWaitMs: 30 * 60_000,
    },
  );
  assert.equal(parseOptions(["--help"]), "help");
});

test("모르는 단계, 틀린 묶음 id, 양수가 아닌 간격, 모르는 인자는 사용법 오류다", () => {
  for (const args of [
    ["--tier", "FAST"],
    ["--bundle", "../etc"],
    ["--poll-seconds", "0"],
    ["--max-wait-minutes", "x"],
    ["--bogus"],
    ["extra"],
  ])
    assert.throws(() => parseOptions(args), UsageError, args.join(" "));
});

test("모델을 고정하면 provider, 모델, 강도를 보내고 단계와 함께 쓰거나 OpenRouter 의 무료가 아닌 모델이면 사용법 오류다", () => {
  assert.deepEqual(
    parseOptions([
      "--provider",
      "openrouter",
      "--model",
      "vendor/model:free",
      "--reasoning-effort",
      "low",
    ]),
    {
      bundles: [],
      tier: null,
      model: {
        provider: "openrouter",
        model: "vendor/model:free",
        reasoningEffort: "low",
      },
      pollMs: 15_000,
      maxWaitMs: 240 * 60_000,
    },
  );
  assert.deepEqual(
    (
      parseOptions([
        "--provider",
        "openrouter",
        "--model",
        "vendor/model",
        "--allow-paid",
      ]) as { model: unknown }
    ).model,
    {
      provider: "openrouter",
      model: "vendor/model",
      reasoningEffort: null,
    },
  );
  assert.deepEqual(
    (
      parseOptions(["--provider", "openai-codex", "--model", "frontier"]) as {
        model: unknown;
      }
    ).model,
    {
      provider: "openai-codex",
      model: "frontier",
      reasoningEffort: null,
    },
  );
  assert.deepEqual(
    (
      parseOptions([
        "--provider",
        " openrouter ",
        "--model",
        " vendor/model:free ",
      ]) as { model: unknown }
    ).model,
    {
      provider: "openrouter",
      model: "vendor/model:free",
      reasoningEffort: null,
    },
  );
  for (const args of [
    ["--provider", "openrouter", "--model", "vendor/model"],
    ["--provider", " openrouter ", "--model", "vendor/model"],
    ["--provider", "OpenRouter", "--model", "vendor/model"],
    ["--provider", " ", "--model", "vendor/model:free"],
    ["--provider", "openrouter"],
    ["--model", "vendor/model:free"],
    [
      "--tier",
      "HIGH",
      "--provider",
      "openrouter",
      "--model",
      "vendor/model:free",
    ],
    [
      "--provider",
      "openrouter",
      "--model",
      "vendor/model:free",
      "--reasoning-effort",
      "huge",
    ],
    ["--reasoning-effort", "low"],
    ["--allow-paid"],
  ])
    assert.throws(() => parseOptions(args), UsageError, args.join(" "));
});

test("고정 모델 보고서는 머리에 고정 모델을, 문항마다 실제로 돈 모델과 사용량을, 끝에 작업 유형별 비교표를 낸다", () => {
  const usage = (toolCalls: number, errorCodes: string[] = []) => ({
    executions: 1,
    toolCalls,
    inputTokens: 100,
    outputTokens: 10,
    costMicros: 0,
    currency: "USD",
    served: [
      {
        provider: "openrouter",
        model: "vendor/model:free",
        reasoningEffort: null,
      },
    ],
    errorCodes,
  });
  const item = (
    question: string,
    tag: string,
    status: string,
    reasonCode: string | null,
    failures: string[],
    toolCalls: number,
    errorCodes: string[] = [],
  ) => ({
    bundle: "free-model-pilot",
    question,
    status,
    reasonCode,
    failures,
    elapsedMs: 10_000,
    conversationPublicId: null,
    executionIds: [],
    keep: false,
    tag,
    usage: usage(toolCalls, errorCodes),
  });
  const text = report(
    view({
      tier: null,
      model: {
        provider: "openrouter",
        model: "vendor/model:free",
        reasoningEffort: null,
      },
      bundles: [
        {
          id: "free-model-pilot",
          status: "FAILED",
          passed: 1,
          ran: 4,
          skipped: 0,
          errors: 2,
          answer: null,
        },
      ],
      items: [
        item("a", "email-triage", "PASSED", null, [], 0),
        item("b", "email-triage", "FAILED", "RULES", ["MISSING_WORD:견적"], 0),
        item("c", "tool-chain", "FAILED", "RUN_FAILED", [], 1, [
          "HERMES_RUN_FAILED",
        ]),
        item("d", "tool-chain", "FAILED", "MODEL_MISMATCH", [], 2),
      ],
    }),
  );
  assert.match(text, /\(고정 모델 openrouter\/vendor\/model:free, 61초\)/);
  assert.match(
    text,
    /\| free-model-pilot \| a \| 통과 \| - \| 10초 \| - \| - \| 0 \| 100\/10 \| 0\.0000 USD \| openrouter\/vendor\/model:free \|/,
  );
  assert.match(
    text,
    /\| email-triage \| 50% \(1\/2\) \| 100% \(2\/2\) \| 10초 \| 0 \| 200\/20 \| 0\.0000 USD \| - \|/,
  );
  assert.match(
    text,
    /\| tool-chain \| - \| 0% \(0\/2\) \| 10초 \| 3 \| 200\/20 \| 0\.0000 USD \| RUN_FAILED 1, HERMES_RUN_FAILED 1, MODEL_MISMATCH 1 \|/,
  );
});

test("종료 코드는 통과 0, 미달 1, 평가 환경 오류 2 다", () => {
  assert.equal(exitCodeOf(view()), 0);
  assert.equal(exitCodeOf(view({ status: "FAILED" })), 1);
  assert.equal(
    exitCodeOf(view({ status: "FAILED", environmentError: true })),
    2,
  );
});

test("보고서는 묶음과 문항 표를 내고 사람 비교로 남긴 대화만 따로 적는다", () => {
  const text = report(view());
  assert.match(
    text,
    /^평가 0b0f2f0e-0000-4000-8000-000000000001: 통과 \(모델 단계 HIGH, 61초\)/,
  );
  assert.match(
    text,
    /\| answer-quality \| 규칙 통과, 사람 비교 대기 \| 2 \| 2 \| 0 \| 0 \| - \|/,
  );
  assert.match(
    text,
    /\| answer-quality \| shop-vacuum \| 통과 \| - \| 30초 \| 0b0f2f0e-0000-4000-8000-0000000000aa \| 11 \|/,
  );
  assert.match(
    text,
    /- answer-quality\/shop-vacuum: 0b0f2f0e-0000-4000-8000-0000000000aa/,
  );
  assert.doesNotMatch(text, /life-fraction: /);
  const failed = report(
    view({
      status: "FAILED",
      cleaned: false,
      bundles: [
        {
          id: "service-concepts",
          status: "FAILED",
          passed: 0,
          ran: 1,
          skipped: 0,
          errors: 0,
          answer: null,
        },
      ],
      items: [
        {
          bundle: "service-concepts",
          question: "files-put",
          status: "FAILED",
          reasonCode: "RULES",
          failures: ["MISSING_WORD:파일 공간|내 파일"],
          elapsedMs: 1_000,
          conversationPublicId: null,
          executionIds: [],
          keep: false,
        },
      ],
    }),
  );
  assert.match(failed, /: 미달 \(모델 단계 HIGH, 61초, 비우기 남음\)/);
  // 표 칸을 나누는 글자는 이스케이프한다
  assert.match(failed, /\| RULES, MISSING_WORD:파일 공간\\\|내 파일 \|/);
});

test("환경 변수가 없으면 요청하지 않고 2 로 끝난다", () => {
  const result = spawnSync(
    process.execPath,
    [SCRIPT, "--bundle", "answer-quality"],
    {
      env: { PATH: process.env.PATH ?? "" },
      encoding: "utf8",
      timeout: 30_000,
    },
  );
  assert.equal(result.status, 2);
  assert.match(result.stderr, /FOS_EVAL_BASE_URL, FOS_EVAL_TOKEN/);
});

test("주소가 틀리거나 연결하지 못해도 주소를 출력하지 않고 2 로 끝난다", () => {
  const secret = "secret-host.invalid";
  for (const base of [
    `${secret}:1234`,
    `ftp://${secret}`,
    `http://${secret}:1`,
  ]) {
    const result = spawnSync(
      process.execPath,
      [SCRIPT, "--bundle", "answer-quality"],
      {
        env: {
          PATH: process.env.PATH ?? "",
          FOS_EVAL_BASE_URL: base,
          FOS_EVAL_TOKEN: "token-value",
        },
        encoding: "utf8",
        timeout: 30_000,
      },
    );
    assert.equal(result.status, 2, base);
    assert.doesNotMatch(
      result.stdout + result.stderr,
      /secret-host|token-value/,
      base,
    );
  }
});
