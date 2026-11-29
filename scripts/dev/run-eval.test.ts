import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { exitCodeOf, parseOptions, report, UsageError, type EvalView } from "./run-eval.ts";

const SCRIPT = fileURLToPath(new URL("./run-eval.ts", import.meta.url));

const view = (overrides: Partial<EvalView> = {}): EvalView => ({
  publicId: "0b0f2f0e-0000-4000-8000-000000000001",
  status: "PASSED",
  tier: "HIGH",
  elapsedMs: 61_000,
  cleaned: true,
  environmentError: false,
  bundles: [{ id: "answer-quality", status: "PENDING_COMPARE", passed: 2, ran: 2, skipped: 0, errors: 0, answer: { reasons: [] } }],
  items: [
    { bundle: "answer-quality", question: "shop-vacuum", status: "PASSED", reasonCode: null, failures: [], elapsedMs: 30_000,
      conversationPublicId: "0b0f2f0e-0000-4000-8000-0000000000aa", executionIds: [11], keep: true },
    { bundle: "answer-quality", question: "life-fraction", status: "PASSED", reasonCode: null, failures: [], elapsedMs: 31_000,
      conversationPublicId: null, executionIds: [], keep: false },
  ],
  ...overrides,
});

test("묶음을 여럿 받고 겹친 id 는 한 번만 보낸다. 묶음을 적지 않으면 전체다", () => {
  assert.deepEqual(parseOptions(["--bundle", "answer-quality", "--bundle", "service-concepts", "--bundle", "answer-quality"]), {
    bundles: ["answer-quality", "service-concepts"],
    tier: null,
    pollMs: 15_000,
    maxWaitMs: 240 * 60_000,
  });
  assert.deepEqual(parseOptions([]), { bundles: [], tier: null, pollMs: 15_000, maxWaitMs: 240 * 60_000 });
  assert.deepEqual(parseOptions(["--tier", "PRO", "--poll-seconds", "5", "--max-wait-minutes", "30"]), {
    bundles: [],
    tier: "PRO",
    pollMs: 5_000,
    maxWaitMs: 30 * 60_000,
  });
  assert.equal(parseOptions(["--help"]), "help");
});

test("모르는 단계, 틀린 묶음 id, 양수가 아닌 간격, 모르는 인자는 사용법 오류다", () => {
  for (const args of [["--tier", "FAST"], ["--bundle", "../etc"], ["--poll-seconds", "0"], ["--max-wait-minutes", "x"], ["--bogus"], ["extra"]])
    assert.throws(() => parseOptions(args), UsageError, args.join(" "));
});

test("종료 코드는 통과 0, 미달 1, 평가 환경 오류 2 다", () => {
  assert.equal(exitCodeOf(view()), 0);
  assert.equal(exitCodeOf(view({ status: "FAILED" })), 1);
  assert.equal(exitCodeOf(view({ status: "FAILED", environmentError: true })), 2);
});

test("보고서는 묶음과 문항 표를 내고 사람 비교로 남긴 대화만 따로 적는다", () => {
  const text = report(view());
  assert.match(text, /^평가 0b0f2f0e-0000-4000-8000-000000000001: 통과 \(모델 단계 HIGH, 61초\)/);
  assert.match(text, /\| answer-quality \| 규칙 통과, 사람 비교 대기 \| 2 \| 2 \| 0 \| 0 \| - \|/);
  assert.match(text, /\| answer-quality \| shop-vacuum \| 통과 \| - \| 30초 \| 0b0f2f0e-0000-4000-8000-0000000000aa \| 11 \|/);
  assert.match(text, /- answer-quality\/shop-vacuum: 0b0f2f0e-0000-4000-8000-0000000000aa/);
  assert.doesNotMatch(text, /life-fraction: /);
  const failed = report(view({
    status: "FAILED",
    cleaned: false,
    bundles: [{ id: "service-concepts", status: "FAILED", passed: 0, ran: 1, skipped: 0, errors: 0, answer: null }],
    items: [{ bundle: "service-concepts", question: "files-put", status: "FAILED", reasonCode: "RULES", failures: ["MISSING_WORD:파일 공간|내 파일"],
      elapsedMs: 1_000, conversationPublicId: null, executionIds: [], keep: false }],
  }));
  assert.match(failed, /: 미달 \(모델 단계 HIGH, 61초, 비우기 남음\)/);
  // 표 칸을 나누는 글자는 이스케이프한다
  assert.match(failed, /\| RULES, MISSING_WORD:파일 공간\\\|내 파일 \|/);
});

test("환경 변수가 없으면 요청하지 않고 2 로 끝난다", () => {
  const result = spawnSync(process.execPath, [SCRIPT, "--bundle", "answer-quality"], {
    env: { PATH: process.env.PATH ?? "" },
    encoding: "utf8",
    timeout: 30_000,
  });
  assert.equal(result.status, 2);
  assert.match(result.stderr, /FOS_EVAL_BASE_URL, FOS_EVAL_TOKEN/);
});

test("주소가 틀리거나 연결하지 못해도 주소를 출력하지 않고 2 로 끝난다", () => {
  const secret = "secret-host.invalid";
  for (const base of [`${secret}:1234`, `ftp://${secret}`, `http://${secret}:1`]) {
    const result = spawnSync(process.execPath, [SCRIPT, "--bundle", "answer-quality"], {
      env: { PATH: process.env.PATH ?? "", FOS_EVAL_BASE_URL: base, FOS_EVAL_TOKEN: "token-value" },
      encoding: "utf8",
      timeout: 30_000,
    });
    assert.equal(result.status, 2, base);
    assert.doesNotMatch(result.stdout + result.stderr, /secret-host|token-value/, base);
  }
});
