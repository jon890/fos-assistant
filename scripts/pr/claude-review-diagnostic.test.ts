import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import test from "node:test";
import {
  actionDiagnostic,
  reviewDiagnostic,
} from "./claude-review-diagnostic.ts";

const fixture = (result: object, assistant?: object) =>
  JSON.stringify([
    { type: "system", subtype: "init" },
    ...(assistant ? [{ type: "assistant", ...assistant }] : []),
    { type: "result", ...result },
  ]);

test("success subtype 이어도 is_error 를 그대로 보여 모델 실행 실패와 가른다", () => {
  assert.deepEqual(
    reviewDiagnostic(
      fixture(
        {
          subtype: "success",
          is_error: true,
          modelUsage: {},
          api_error_status: 401,
        },
        { error: "authentication_failed" },
      ),
    ),
    {
      state: "result-metadata",
      subtype: "success",
      isError: true,
      assistantError: "authentication_failed",
      apiErrorStatus: 401,
      hasStructuredOutput: false,
      hasModelUsage: false,
    },
  );
});

test("구조화 출력 빠짐과 SDK 오류를 분리한다", () => {
  const result = { subtype: "success", is_error: false, modelUsage: { m: {} } };
  assert.deepEqual(
    reviewDiagnostic(fixture({ ...result, structured_output: {} })),
    {
      state: "result-metadata",
      subtype: "success",
      isError: false,
      assistantError: null,
      apiErrorStatus: null,
      hasStructuredOutput: true,
      hasModelUsage: true,
    },
  );
  assert.equal(reviewDiagnostic(fixture(result)).hasStructuredOutput, false);
});

test("알려진 오류 종류는 보존하고 임의 문자열과 자유 문구는 출력하지 않는다", () => {
  const marker = "합성 민감 문구";
  for (const error of [
    "rate_limit",
    "billing_error",
    "model_not_found",
    "invalid_request",
  ]) {
    const report = reviewDiagnostic(
      fixture(
        { subtype: "success", is_error: true, result: marker },
        { error },
      ),
    );
    assert.equal(report.assistantError, error);
    assert.doesNotMatch(JSON.stringify(report), new RegExp(marker));
  }
  const report = reviewDiagnostic(
    fixture(
      {
        subtype: marker,
        is_error: true,
        modelUsage: { [marker]: {} },
        result: marker,
        errors: [marker],
        structured_output: [marker],
        api_error_status: marker,
      },
      { error: marker, message: { content: marker } },
    ),
  );
  assert.equal(report.assistantError, "unknown");
  assert.equal(report.subtype, "unknown");
  assert.equal(report.apiErrorStatus, null);
  assert.doesNotMatch(JSON.stringify(report), new RegExp(marker));
});

test("실행 기록이 없거나 깨져도 원문을 출력하지 않는다", () => {
  assert.deepEqual(reviewDiagnostic("합성 민감 문구"), {
    state: "invalid-transcript",
  });
  assert.deepEqual(reviewDiagnostic("{}"), { state: "invalid-transcript" });
  assert.deepEqual(reviewDiagnostic("[null,7]"), { state: "no-result" });
  assert.deepEqual(actionDiagnostic(), { state: "transcript-unavailable" });
});

test("action 임시 파일 이외와 링크를 읽지 않는다", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "review-diagnostic-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const source = join(dir, "other.json");
  const target = join(dir, "claude-execution-output.json");
  writeFileSync(source, "[]");
  assert.deepEqual(actionDiagnostic(source, dir), {
    state: "transcript-unavailable",
  });
  symlinkSync(source, target);
  assert.deepEqual(actionDiagnostic(target, dir), {
    state: "transcript-unavailable",
  });
});

test("호출 경로에서도 고정된 메타데이터만 출력한다", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "review-diagnostic-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = join(dir, "claude-execution-output.json");
  writeFileSync(
    file,
    fixture({ subtype: "success", is_error: true, result: "합성 민감 문구" }),
  );
  const run = spawnSync(
    process.execPath,
    [resolve("scripts/pr/claude-review-diagnostic.ts")],
    {
      encoding: "utf8",
      env: { ...process.env, EXECUTION_FILE: file, RUNNER_TEMP: dir },
    },
  );
  assert.equal(run.status, 0);
  assert.equal(run.stderr, "");
  assert.doesNotMatch(run.stdout, /합성 민감 문구/);
  assert.deepEqual(JSON.parse(run.stdout), {
    state: "result-metadata",
    subtype: "success",
    isError: true,
    assistantError: null,
    apiErrorStatus: null,
    hasStructuredOutput: false,
    hasModelUsage: false,
  });
});
