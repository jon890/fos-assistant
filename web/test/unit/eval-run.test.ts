import assert from "node:assert/strict";
import { test } from "node:test";
import {
  evalStatus,
  itemChange,
  itemElapsed,
  itemReason,
  modelTotals,
  runningTurnText,
  stopText,
  turnElapsed,
  versionUnknown,
} from "../../packages/admin/src/lib/eval-run.ts";

const DONE = {
  index: 1,
  startedAt: "2026-12-20T01:00:00Z",
  elapsedMs: 12_000 as number | null,
  state: "DONE" as const,
  step: "ANSWER" as const,
};

const USAGE = {
  executions: 2,
  toolCalls: 1,
  inputTokens: 1_000,
  outputTokens: 100,
  costMicros: 2_000_000 as number | null,
  currency: "USD" as string | null,
  served: [],
  errorCodes: [],
};

const PREVIOUS = {
  runPublicId: "0195f1aa-0000-7000-8000-0000000000e0",
  status: "PASSED" as const,
  elapsedMs: 60_000,
  inputTokens: 900 as number | null,
  outputTokens: 100 as number | null,
  costMicros: 1_500_000 as number | null,
  currency: "USD" as string | null,
};

const MODEL = {
  provider: "anthropic",
  model: "claude-example",
  executions: 1,
  inputTokens: 100,
  outputTokens: 10,
  costMicros: 1_000_000 as number | null,
  judge: false,
};

test("버전 모름은 버전을 찾지 못한 로컬 결과에만 붙인다", () => {
  assert.equal(versionUnknown("LOCAL", { definitionVersion: null }), true);
  assert.equal(versionUnknown("LOCAL", { definitionVersion: 1 }), false);
  assert.equal(
    versionUnknown("OPERATIONS", { definitionVersion: null }),
    false,
  );
});

test("멈춘 차례는 번호와 하던 일을 적고, 판정에서 미달했거나 기록이 없으면 그 사실을 적는다", () => {
  const stopped = { ...DONE, index: 2, state: "STOPPED" as const };
  assert.equal(
    stopText({
      status: "TIMED_OUT",
      cause: "TIMED_OUT",
      turns: [DONE, { ...stopped, step: "DELEGATED" }],
    }),
    "2번째 차례에서 맡긴 일을 기다리다 멈췄어요",
  );
  assert.equal(
    stopText({
      status: "FAILED",
      cause: "ANSWER",
      turns: [{ ...stopped, step: "JUDGE" }],
    }),
    "모든 차례를 마친 뒤 답이 기대와 달랐어요",
  );
  assert.equal(
    stopText({
      status: "FAILED",
      cause: "ENVIRONMENT",
      turns: [{ ...stopped, step: "JUDGE" }],
    }),
    "모든 차례를 마쳤지만 답을 판정하지 못했어요",
    "채점 모델이 답하지 못했거나 판정하다 끊긴 문항은 비서의 답이 틀렸다고 적지 않는다",
  );
  assert.equal(
    stopText({ status: "FAILED", cause: "ENVIRONMENT", turns: [] }),
    "멈춘 차례 기록 없음",
  );
  assert.equal(stopText({ status: "PASSED", cause: null, turns: [] }), null);
  assert.equal(stopText({ status: "SKIPPED", cause: null, turns: [] }), null);
});

test("도는 차례와 언제 멈췄는지 모르는 차례는 0초로 적지 않는다", () => {
  assert.equal(turnElapsed(DONE), "12초");
  assert.equal(
    turnElapsed({ ...DONE, elapsedMs: null, state: "RUNNING" }),
    "아직 도는 중",
  );
  assert.equal(
    turnElapsed({ ...DONE, elapsedMs: null, state: "STOPPED" }),
    "시간 모름",
  );
  assert.equal(itemElapsed(0), "모름");
  assert.equal(itemElapsed(61_000), "1분 1초");
  assert.equal(runningTurnText({ turns: [] }), "첫 차례를 시작하기 전");
  assert.equal(
    runningTurnText({ turns: [DONE, { ...DONE, index: 2, state: "RUNNING" }] }),
    "2번째 차례 · 답 기다리기",
  );
});

test("까닭은 어긴 규칙을 함께 적고, 막혔는데 남은 까닭이 없으면 그 사실을 적는다", () => {
  assert.equal(
    itemReason({
      status: "FAILED",
      reasonCode: "RULES",
      failures: ["MISSING_WORD:가", "NOT_DELEGATED"],
    }),
    "규칙에 미달했어요 · MISSING_WORD:가, NOT_DELEGATED",
  );
  assert.equal(
    itemReason({ status: "FAILED", reasonCode: "RULES", failures: [] }),
    "규칙에 미달했어요 · 규칙 이름 기록 없음",
  );
  assert.equal(
    itemReason({ status: "FAILED", reasonCode: null, failures: [] }),
    "까닭 기록 없음",
  );
  assert.equal(
    itemReason({ status: "PASSED", reasonCode: null, failures: [] }),
    null,
  );
});

test("지난번과의 차이는 양쪽을 모두 아는 값만 견준다", () => {
  const current = {
    status: "FAILED" as const,
    elapsedMs: 90_000,
    usage: USAGE,
  };
  assert.deepEqual(itemChange(current, PREVIOUS), {
    status: "지난번 통과 → 이번 실패",
    elapsed: "지난번보다 +30초",
    tokens: "지난번보다 +100",
    cost: "지난번보다 +0.5000 USD",
  });
  const none = "지난번과 비교할 수 없어요";
  assert.deepEqual(
    itemChange({ ...current, elapsedMs: 0, usage: null }, PREVIOUS),
    {
      status: "지난번 통과 → 이번 실패",
      elapsed: none,
      tokens: none,
      cost: none,
    },
  );
  assert.equal(
    itemChange(current, { ...PREVIOUS, costMicros: null, currency: null }).cost,
    none,
  );
  assert.equal(
    itemChange(current, { ...PREVIOUS, currency: "KRW" }).cost,
    none,
    "화폐가 다르면 빼지 않는다",
  );
  assert.equal(
    itemChange({ ...current, status: "PASSED" }, PREVIOUS).status,
    "지난번과 같은 결과예요 (통과)",
  );
});

test("모델마다의 합은 채점 모델을 나누고, 모르는 비용은 0 으로 더하지 않는다", () => {
  const totals = modelTotals([
    {
      usage: USAGE,
      usageByModel: [
        { ...MODEL, judge: true, costMicros: 10_000 },
        MODEL,
        { ...MODEL, provider: null, model: null, costMicros: null },
      ],
    },
    { usage: USAGE, usageByModel: [MODEL, { ...MODEL, costMicros: null }] },
    { usage: null, usageByModel: [] },
  ]);
  assert.deepEqual(
    totals.map(({ model, judge, executions, costMicros, costUnknown }) => [
      model,
      judge,
      executions,
      costMicros,
      costUnknown,
    ]),
    [
      ["claude-example", false, 3, 2_000_000, 1],
      [null, false, 1, null, 1],
      ["claude-example", true, 1, 10_000, 0],
    ],
  );
  assert.equal(totals[0].currency, "USD");
});

test("화폐가 섞이면 모델의 비용을 더하지 않는다", () => {
  const [total] = modelTotals([
    { usage: USAGE, usageByModel: [MODEL] },
    { usage: { ...USAGE, currency: "KRW" }, usageByModel: [MODEL] },
  ]);
  assert.equal(total.costMicros, null);
  assert.equal(total.costUnknown, 2);
});

test("환경 오류만 있는 실패는 「실패」 가 아니다", () => {
  assert.equal(
    evalStatus({ status: "FAILED", environmentError: true }).label,
    "환경 오류",
  );
  assert.equal(
    evalStatus({ status: "FAILED", environmentError: false }).label,
    "실패",
  );
});
