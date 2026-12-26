import assert from "node:assert/strict";
import { test } from "node:test";
import {
  causeCounts,
  causeText,
  costUnknownText,
  evalCost,
  evalDuration,
  plannedName,
  servedNames,
  totalsChange,
} from "../../packages/admin/src/lib/eval-overview.ts";

const TOTALS = {
  runs: 2,
  items: 10,
  passed: 8,
  causes: { answer: 1, environment: 1, timedOut: 0, unknown: 0 },
  skipped: 0,
  elapsedMs: 600_000,
  inputTokens: 1_000,
  outputTokens: 100,
  costMicros: 2_000_000 as number | null,
  currency: "USD" as string | null,
  costUnknown: 0,
};

test("비용은 모르는 값과 0 을 나눠 적고, 합계에서 빠진 수를 함께 알린다", () => {
  assert.equal(evalCost({ costMicros: null, currency: null }), "모름");
  assert.equal(evalCost({ costMicros: 0, currency: "USD" }), "0.0000 USD");
  assert.equal(
    costUnknownText({ costMicros: 1, currency: "USD", costUnknown: 0 }),
    null,
  );
  assert.equal(
    costUnknownText({ costMicros: 1, currency: "USD", costUnknown: 3 }),
    "비용을 모르는 3번은 빠졌어요",
  );
  assert.equal(
    costUnknownText({ costMicros: null, currency: null, costUnknown: 3 }),
    "3번의 비용을 몰라요",
  );
});

test("시간은 한 시간부터 시간과 분으로 적고, 재지 못했으면 모른다고 적는다", () => {
  assert.equal(evalDuration(null), "모름");
  assert.equal(evalDuration(61_000), "1분 1초");
  assert.equal(evalDuration(3_600_000), "1시간 0분");
  assert.equal(evalDuration(34_560_000), "9시간 36분");
});

test("까닭은 코드의 글과 규칙 이름이고, 기록이 없으면 그 사실을 적으며, 모르는 코드는 그대로 보인다", () => {
  assert.equal(
    causeText("RULES", "NOT_DELEGATED"),
    "규칙에 미달했어요 · NOT_DELEGATED",
  );
  assert.equal(
    causeText("RULES", null),
    "규칙에 미달했어요 · 규칙 이름 기록 없음",
  );
  assert.equal(causeText("SOME_NEW_CODE", null), "SOME_NEW_CODE");
  assert.equal(causeText(null, null), "까닭 기록 없음");
  assert.deepEqual(causeCounts(TOTALS.causes), [
    { cause: "ANSWER", count: 1 },
    { cause: "ENVIRONMENT", count: 1 },
  ]);
});

test("앞 기간과의 차이는 늘고 줄고 같은 것을 나누고, 앞 기록이 없는 것과 비용을 모르는 것을 구별한다", () => {
  assert.deepEqual(totalsChange(TOTALS, null), {
    passRate: "비교할 기록 없음",
    elapsed: "비교할 기록 없음",
    tokens: "비교할 기록 없음",
    cost: "비교할 기록 없음",
  });
  assert.deepEqual(
    totalsChange(TOTALS, {
      ...TOTALS,
      passed: 9,
      elapsedMs: 540_000,
      costMicros: 1_500_000,
    }),
    {
      passRate: "앞 기간보다 -10%p",
      elapsed: "앞 기간보다 +1분 0초",
      tokens: "앞 기간과 같아요",
      cost: "앞 기간보다 +0.5000 USD",
    },
  );
  const cannot = "앞 기간과 비교할 수 없어요";
  assert.equal(
    totalsChange(TOTALS, { ...TOTALS, costMicros: null, currency: null }).cost,
    cannot,
  );
  assert.equal(
    totalsChange(TOTALS, { ...TOTALS, costMicros: 1, costUnknown: 9 }).cost,
    cannot,
  );
  assert.equal(
    totalsChange({ ...TOTALS, costUnknown: 1 }, TOTALS).cost,
    cannot,
  );
  assert.equal(
    totalsChange(TOTALS, { ...TOTALS, currency: "KRW" }).cost,
    cannot,
  );
});

test("정한 모델은 모델이나 단계의 이름으로, 답한 모델의 기록이 없으면 없다고 적는다", () => {
  assert.equal(plannedName({ model: null, tier: null }), "기본 단계");
  assert.equal(plannedName({ model: null, tier: "HIGH" }), "High 단계");
  assert.equal(
    plannedName({
      model: {
        provider: "anthropic",
        model: "claude-example",
        reasoningEffort: "low",
      },
      tier: null,
    }),
    "Anthropic · claude-example · low",
  );
  assert.equal(servedNames([]), "기록 없음");
  assert.equal(
    servedNames([{ provider: null, model: null, reasoningEffort: null }]),
    "모델 모름",
  );
});
