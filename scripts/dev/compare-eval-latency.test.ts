import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { compareBundle } from "./compare-eval-latency.ts";

type Run = Parameters<typeof compareBundle>[1];
type Item = Run["items"][number];
type Timing = Parameters<typeof compareBundle>[3][number];
const BUNDLE = "latency";
const a: Item = {
  bundle: BUNDLE,
  question: "simple",
  attempt: 1,
  definitionVersion: 2,
  status: "PASSED",
  reasonCode: null,
  failures: [],
  elapsedMs: 2_000,
  conversationPublicId: "private-conversation",
  executionIds: [123456],
  keep: false,
};
const b = { ...a, question: "complex", definitionVersion: 3 };
const before: Run = {
  publicId: "baseline-id",
  source: "OPERATIONS",
  status: "PASSED",
  tier: "HIGH",
  cleaned: true,
  environmentError: false,
  elapsedMs: 6_000,
  items: [a, b],
  bundles: [
    {
      id: BUNDLE,
      status: "PASSED",
      passed: 2,
      ran: 2,
      skipped: 0,
      errors: 0,
      answer: null,
    },
  ],
};
const after: Run = {
  ...before,
  publicId: "candidate-id",
  tier: "INSTANT",
  items: [b, a],
};
const first: Timing = {
  publicId: before.publicId,
  tier: "HIGH",
  model: null,
  measuredItems: 2,
  firstDisplayMedianMs: 1000,
  firstAnswerMedianMs: 2000,
  completedMedianMs: 3000,
};
const second: Timing = {
  ...first,
  publicId: after.publicId,
  tier: "INSTANT",
  firstDisplayMedianMs: 200,
  firstAnswerMedianMs: 900,
  completedMedianMs: 1000,
};

test("문항 순서가 달라도 글 버전과 회차가 같으면 응답 시간과 품질 건수를 비교한다", () => {
  const result = compareBundle(BUNDLE, before, after, [second, first]);
  assert.deepEqual(result.timing.firstDisplayMedianMs, {
    baselineMs: 1000,
    candidateMs: 200,
    comparison: "UNPAIRED_AGGREGATE",
    deltaMs: null,
  });
  assert.equal(result.baseline.passed, 2);
  assert.equal(result.candidate.judged, 2);
  assert.equal(result.regressions, 0);
  assert.equal(result.candidate.tier, "INSTANT");
  assert.equal(result.notes.length, 3);
});

test("판정 못 한 문항과 통과에서 실패로 떨어진 문항을 빠뜨리지 않는다", () => {
  const result = compareBundle(
    BUNDLE,
    before,
    {
      ...after,
      status: "FAILED",
      bundles: [
        { ...after.bundles[0]!, status: "FAILED", passed: 1, errors: 1 },
      ],
      items: [
        a,
        {
          ...b,
          status: "FAILED",
          reasonCode: "ACTION_FAILED",
          failures: ["READ_ERROR"],
        },
      ],
    },
    [first, second],
  );
  assert.equal(result.candidate.total, 2);
  assert.equal(result.candidate.passed, 1);
  assert.equal(result.candidate.errors, 1);
  assert.equal(result.candidate.judged, 1);
  assert.equal(result.regressions, 1);
});

test("건너뛴 문항도 같은 모집단에 남기고 응답 시간 관측이 빠지면 변화량을 내지 않는다", () => {
  const result = compareBundle(
    BUNDLE,
    before,
    {
      ...after,
      bundles: [{ ...after.bundles[0]!, passed: 1, ran: 1, skipped: 1 }],
      items: [a, { ...b, status: "SKIPPED" }],
    },
    [first, { ...second, measuredItems: 1, firstAnswerMedianMs: null }],
  );
  assert.equal(result.candidate.skipped, 1);
  assert.equal(result.regressions, 1);
  assert.equal(result.timing.firstDisplayMedianMs.deltaMs, null);
  assert.equal(result.timing.firstAnswerMedianMs.deltaMs, null);
});

test("측정 문항 수가 모두 같고 중앙값이 있어도 지표별 관측 문항은 알 수 없어 변화량을 내지 않는다", () => {
  const result = compareBundle(BUNDLE, before, after, [
    first,
    { ...second, completedMedianMs: 10 },
  ]);
  assert.equal(result.baseline.measuredItems, 2);
  assert.equal(result.candidate.measuredItems, 2);
  assert.deepEqual(result.timing.completedMedianMs, {
    baselineMs: 3000,
    candidateMs: 10,
    comparison: "UNPAIRED_AGGREGATE",
    deltaMs: null,
  });
  const missing = compareBundle(BUNDLE, before, after, [
    first,
    { ...second, completedMedianMs: null },
  ]);
  assert.equal(missing.timing.completedMedianMs.candidateMs, null);
  assert.equal(missing.timing.completedMedianMs.deltaMs, null);
  assert.equal(missing.timing.firstAnswerMedianMs.deltaMs, null);
});

test("문항, 회차, 글 버전이 달라지거나 모르면 비교를 거절한다", () => {
  for (const changed of [
    { ...b, question: "changed" },
    { ...b, attempt: 2 },
    { ...b, definitionVersion: 4 },
    { ...b, definitionVersion: null },
    a,
  ])
    assert.throws(() =>
      compareBundle(BUNDLE, before, { ...after, items: [a, changed] }, [
        first,
        second,
      ]),
    );
});

test("끝나지 않았거나 다른 곳에서 올린 평가, 같은 평가와 묶음·문항 수가 맞지 않는 평가는 비교하지 않는다", () => {
  for (const changed of [
    { ...after, source: "LOCAL" as const },
    { ...after, status: "RUNNING" as const },
    before,
    { ...after, items: [a] },
    { ...after, bundles: [] },
  ])
    assert.throws(() =>
      compareBundle(BUNDLE, before, changed, [first, second]),
    );
});

test("응답 시간 줄이 중복·누락됐거나 모델과 건수 및 시간값이 맞지 않으면 비교를 거절한다", () => {
  for (const timings of [
    [first],
    [first, second, second],
    [first, { ...second, tier: "HIGH" }],
    [first, { ...second, measuredItems: 3 }],
    [first, { ...second, completedMedianMs: -1 }],
  ])
    assert.throws(() => compareBundle(BUNDLE, before, after, timings));
});

test("명시적으로 고정한 모델과 실제 모델 보고를 구별한다", () => {
  const model = {
    provider: "test",
    model: "example-fast",
    reasoningEffort: "low",
  };
  const result = compareBundle(
    BUNDLE,
    before,
    {
      ...after,
      tier: null,
      model,
      items: after.items.map((item) => ({
        ...item,
        usage: {
          executions: 1,
          toolCalls: 0,
          inputTokens: 10,
          outputTokens: 2,
          costMicros: null,
          currency: null,
          served: [{ ...model, model: "example-other" }],
          errorCodes: [],
        },
      })),
    },
    [first, { ...second, tier: null, model: model.model }],
  );
  assert.deepEqual(result.candidate.pinnedModel, model);
  assert.deepEqual(result.candidate.served, [["test", "example-other", "low"]]);
  assert.throws(() =>
    compareBundle(BUNDLE, before, { ...after, model }, [first, second]),
  );
});

test("파일 입력으로 실행해 건수만 출력하고 비교할 수 없으면 실패한다", () => {
  const dir = mkdtempSync(join(tmpdir(), "eval-latency-"));
  try {
    const args = [before, after, [first, second]].map((body, index) => {
      const path = join(dir, `${index}.json`);
      writeFileSync(path, JSON.stringify(body));
      return path;
    });
    const script = fileURLToPath(
      new URL("./compare-eval-latency.ts", import.meta.url),
    );
    const result = spawnSync(process.execPath, [script, BUNDLE, ...args], {
      encoding: "utf8",
    });
    assert.equal(result.status, 0, result.stderr);
    assert.equal(JSON.parse(result.stdout).candidate.total, 2);
    assert.doesNotMatch(
      result.stdout,
      /private-conversation|123456|baseline-id|candidate-id/,
    );
    const invalid = spawnSync(process.execPath, [script, "other", ...args], {
      encoding: "utf8",
    });
    assert.equal(invalid.status, 1);
    assert.equal(invalid.stdout, "");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
