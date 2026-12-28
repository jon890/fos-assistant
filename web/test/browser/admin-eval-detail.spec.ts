import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { expectAdminPlace, expectNoOverlap, narrowDesktop } from "./helpers.ts";

/**
 * 품질의 평가 하나, 문항 하나, 도는 중인 평가의 화면이다.
 *
 * <p>차례와 비용을 적는 일은 backend 테스트가 보고 여기서는 받은 값을 그대로 보이는지 본다.
 */

const RUN_ID = "0195f1aa-0000-7000-8000-0000000000e1";
const OLD_RUN_ID = "0195f1aa-0000-7000-8000-0000000000e0";
const LONG_QUESTION =
  "files-put-with-a-very-long-question-identifier-that-has-to-wrap";

const PINNED = {
  provider: "anthropic",
  model: "claude-example-high",
  reasoningEffort: "high",
};

const USAGE = {
  executions: 3,
  toolCalls: 2,
  inputTokens: 40_000,
  outputTokens: 1_000,
  costMicros: 250_000,
  currency: "USD",
  served: [PINNED],
  errorCodes: [],
};

const ANSWER_MODEL = {
  provider: "anthropic",
  model: "claude-example-high",
  executions: 3,
  inputTokens: 40_000,
  outputTokens: 1_000,
  costMicros: 250_000,
  judge: false,
};

const JUDGE_MODEL = {
  ...ANSWER_MODEL,
  model: "claude-example-judge",
  executions: 1,
  inputTokens: 2_000,
  outputTokens: 50,
  costMicros: 10_000,
  judge: true,
};

const turn = (index: number, state: string, step: string, elapsedMs: unknown) =>
  ({
    index,
    startedAt: "2026-12-20T01:00:00Z",
    elapsedMs,
    state,
    step,
  }) as const;

/** 둘째 차례에서 맡긴 일을 기다리다 시간이 다 된 문항이다. */
const TIMED_OUT = {
  bundle: "service-concepts",
  question: LONG_QUESTION,
  attempt: 1,
  definitionVersion: 2 as number | null,
  tag: "files",
  status: "TIMED_OUT",
  cause: "TIMED_OUT",
  reasonCode: "TIMED_OUT",
  failures: [],
  elapsedMs: 610_000,
  startedAt: "2026-12-20T01:00:00Z",
  conversationPublicId: "0195f1aa-0000-7000-8000-0000000000c3",
  executionIds: [52],
  keep: false,
  answer: null,
  usage: USAGE,
  turns: [
    turn(1, "DONE", "ANSWER", 10_000),
    turn(2, "STOPPED", "DELEGATED", 600_000),
  ],
  usageByModel: [ANSWER_MODEL, JUDGE_MODEL],
};

/** 모든 차례를 마치고 규칙에 미달한 문항이다. */
const RULES = {
  ...TIMED_OUT,
  question: "delegate-search",
  status: "FAILED",
  cause: "ANSWER",
  reasonCode: "RULES",
  failures: ["NOT_DELEGATED"],
  elapsedMs: 30_000,
  conversationPublicId: null,
  executionIds: [],
  turns: [turn(1, "STOPPED", "JUDGE", 30_000)],
  usageByModel: [ANSWER_MODEL],
};

/** 차례와 모델별 비용을 저장하기 전의 기록이다. */
const OLD = {
  ...RULES,
  question: "old-record",
  cause: "ENVIRONMENT",
  reasonCode: "MODEL_MISMATCH",
  failures: [],
  usage: { ...USAGE, costMicros: null, currency: null },
  turns: [],
  usageByModel: [],
};

const SKIPPED = {
  ...OLD,
  question: "skipped-one",
  status: "SKIPPED",
  cause: null,
  reasonCode: null,
  elapsedMs: 0,
  usage: null,
};

const RUN = {
  publicId: RUN_ID,
  source: "OPERATIONS",
  trigger: "ADMIN",
  status: "FAILED",
  tier: null,
  model: PINNED,
  startedAt: "2026-12-20T01:00:00Z",
  finishedAt: "2026-12-20T01:30:00Z",
  elapsedMs: 1_800_000,
  itemCount: 4,
  modelCallCount: 9,
  modelCallsComplete: true,
  cleaned: true,
  environmentError: false,
  bundles: [
    {
      id: "service-concepts",
      status: "FAILED",
      passed: 0,
      ran: 3,
      skipped: 1,
      errors: 1,
      answer: null,
    },
  ],
  items: [TIMED_OUT, RULES, OLD, SKIPPED],
};

const COMPARISON = {
  publicId: RUN_ID,
  items: [
    {
      bundle: "service-concepts",
      question: LONG_QUESTION,
      previous: {
        runPublicId: OLD_RUN_ID,
        status: "PASSED",
        elapsedMs: 70_000,
        inputTokens: 30_000,
        outputTokens: 1_000,
        costMicros: 200_000,
        currency: "USD",
      },
    },
    { bundle: "service-concepts", question: "delegate-search", previous: null },
    { bundle: "service-concepts", question: "old-record", previous: null },
    { bundle: "service-concepts", question: "skipped-one", previous: null },
  ],
};

const RESULT = {
  attempt: 1,
  definitionVersion: 2 as number | null,
  source: "OPERATIONS",
  runPublicId: RUN_ID,
  startedAt: "2026-12-20T01:00:00Z",
  status: "TIMED_OUT",
  cause: "TIMED_OUT",
  reasonCode: "TIMED_OUT",
  rule: null,
  failures: [],
  stoppedTurn: 2,
  tier: null,
  model: PINNED,
  served: [PINNED],
  mismatched: false,
  elapsedMs: 610_000,
  inputTokens: 40_000,
  outputTokens: 1_000,
  costMicros: 250_000,
  currency: "USD",
};

const QUESTION = {
  bundle: "service-concepts",
  bundleTitle: "서비스 개념",
  question: LONG_QUESTION,
  text: {
    tag: "files",
    timeoutMinutes: 10,
    turns: [
      {
        text: "이 표를 내 파일에 넣어 줘",
        attachment: "table.csv",
        newConversation: false,
        card: null,
        actions: [],
      },
      {
        text: "넣은 파일을 찾아 줘",
        attachment: null,
        newConversation: true,
        card: "approve",
        actions: ["open-files"],
      },
    ],
    expect: [
      { key: "delegated", value: "true" },
      { key: "words", value: '["파일 공간"]' },
    ],
  },
  results: [
    RESULT,
    {
      ...RESULT,
      runPublicId: OLD_RUN_ID,
      startedAt: "2026-12-10T01:00:00Z",
      status: "FAILED",
      cause: "ENVIRONMENT",
      reasonCode: "MODEL_MISMATCH",
      stoppedTurn: null,
      mismatched: true,
      costMicros: null,
      currency: null,
    },
  ],
};

const RUN_API = `**/api/admin/quality/evals/${RUN_ID}`;
const COMPARISON_API = `**/api/admin/quality/evals/${RUN_ID}/comparison`;
const QUESTION_API = "**/api/admin/quality/eval-bundles/*/questions/*";
const OVERVIEW_API = "**/api/admin/quality/evals/overview**";

async function fakeRun(page: Page): Promise<void> {
  await page.route("**/api/admin/quality/eval-bundles", (route) =>
    route.fulfill({
      json: [
        {
          id: "service-concepts",
          title: "서비스 개념",
          questionCount: 4,
          timeoutMinutes: 10,
        },
      ],
    }),
  );
  await page.route(RUN_API, (route) => route.fulfill({ json: RUN }));
  await page.route(COMPARISON_API, (route) =>
    route.fulfill({ json: COMPARISON }),
  );
}

async function expectNoSideScroll(page: Page): Promise<void> {
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
    "화면이 옆으로 밀리지 않는다",
  ).toBeLessThanOrEqual(page.viewportSize()?.width ?? 0);
}

test("평가 하나는 문항마다 멈춘 차례와 까닭, 지난번과의 차이, 모델마다 쓴 양을 보이고 옛 기록은 비어 있는 까닭을 적는다 @both", async ({
  page,
}, testInfo) => {
  await fakeRun(page);
  await page.goto(`/admin/quality/runs/${RUN_ID}`);
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("평가 실행");
  const main = page.getByRole("main");
  const items = page.getByTestId("quality-eval-item");
  await expect(items).toHaveCount(4);
  await expect(main).toContainText(
    "정한 모델: Anthropic · claude-example-high · high",
  );
  await expect(page.getByTestId("quality-eval-bundle")).toContainText(
    "문항 3개 가운데 0개 통과 · 건너뜀 1개 · 오류 1개",
  );

  await test.step("시간이 다 된 문항은 멈춘 차례와 하던 일, 지난번과의 차이를 보인다", async () => {
    const item = items.nth(0);
    await expect(
      item.getByText("시간 초과", { exact: true }),
      "상태와 까닭이 같은 말이면 한 번만 적는다",
    ).toHaveCount(1);
    await expect(item).toContainText(
      "2번째 차례에서 맡긴 일을 기다리다 멈췄어요",
    );
    await expect(item).toContainText("지난번 통과 → 이번 시간 초과");
    await expect(item).toContainText("10분 10초");
    await expect(item).toContainText("지난번보다 +9분 0초");
    await expect(item).toContainText("지난번보다 +10,000");
    await expect(item).toContainText("지난번보다 +0.0500 USD");
    await item.getByText("차례와 모델별 비용").click();
    const turns = item.getByTestId("eval-turn");
    await expect(turns).toHaveCount(2);
    await expect(turns.nth(0)).toContainText("마침");
    await expect(turns.nth(1)).toContainText("멈춤");
    await expect(turns.nth(1)).toContainText("맡긴 일 기다리기");
    await expect(turns.nth(1)).toContainText("10분 0초");
    await expect(item.getByTestId("eval-judge-model")).toContainText(
      "claude-example-judge",
    );
    await expect(item.getByRole("link", { name: "대화 보기" })).toHaveAttribute(
      "href",
      `/admin/quality/conversations/${TIMED_OUT.conversationPublicId}`,
    );
    await expect(item.getByRole("link", { name: "실행 #52" })).toHaveAttribute(
      "href",
      "/admin/quality/executions/52",
    );
  });

  await test.step("모든 차례를 마치고 미달한 문항은 판정에서 막힌 것으로 적고, 앞 결과가 없으면 그 사실을 적는다", async () => {
    const item = items.nth(1);
    await expect(item).toContainText(
      "모든 차례를 마친 뒤 답이 기대와 달랐어요",
    );
    await expect(item).toContainText("규칙에 미달했어요 · NOT_DELEGATED");
    await expect(item).toContainText("비교할 기록 없음");
  });

  await test.step("옛 기록은 차례와 모델이 없는 까닭을 적고, 모르는 비용을 0 으로 보이지 않는다", async () => {
    const item = items.nth(2);
    await expect(item).toContainText("멈춘 차례 기록 없음");
    await expect(item).toContainText("다른 모델이 답함");
    await expect(item).toContainText("모름");
    await item.getByText("차례와 모델별 비용").click();
    await expect(item).toContainText("차례 기록이 없어요");
    await expect(item).toContainText("모델마다 나눈 기록이 없어요");
    await expect(item.getByTestId("eval-turn")).toHaveCount(0);
  });

  await test.step("건너뛴 문항은 시간과 비용, 차례를 그리지 않는다", async () => {
    const item = items.nth(3);
    await expect(item).toContainText("건너뜀");
    await expect(item).not.toContainText("걸린 시간");
    await expect(item).not.toContainText("차례 기록이 없어요");
  });

  await test.step("평가 전체는 채점 모델을 나눠 더하고 기록이 없는 문항 수를 적는다", async () => {
    const models = page.getByRole("region", { name: "모델마다 쓴 양" });
    await expect(models.getByTestId("eval-answer-model")).toHaveCount(1);
    await expect(models.getByTestId("eval-answer-model")).toContainText(
      "0.5000 USD",
    );
    await expect(models.getByTestId("eval-judge-model")).toContainText(
      "0.0100 USD",
    );
    await expect(models).toContainText("채점 모델");
    await expect(models).toContainText("기록이 없는 문항 1개는 빠졌어요");
  });

  await expectNoSideScroll(page);
  await expectAdminPlace(page, testInfo, "품질", "실행 기록");
});

test("로컬 결과의 평가 하나는 로컬이라고 적고 버전을 찾지 못한 문항만 버전 모름으로 보이며, 운영 결과에는 둘 다 붙이지 않는다 @both", async ({
  page,
}) => {
  await narrowDesktop(page);
  await fakeRun(page);
  let source = "LOCAL";
  await page.route(RUN_API, (route) =>
    route.fulfill({
      json: {
        ...RUN,
        source,
        items: [{ ...TIMED_OUT, definitionVersion: null }, RULES],
      },
    }),
  );
  await page.goto(`/admin/quality/runs/${RUN_ID}`);
  const summary = page.getByTestId("eval-run-summary");
  const items = page.getByTestId("quality-eval-item");
  await expect(summary).toContainText("로컬에서 돌려 올린 결과예요");
  await expect(items.nth(0)).toContainText("버전 모름");
  await expect(items.nth(1)).not.toContainText("버전 모름");
  await expectNoOverlap(summary.locator("span"));
  await expectNoOverlap(items.nth(0).locator("[data-slot=badge], h3"));
  await expectNoSideScroll(page);

  source = "OPERATIONS";
  await page.reload();
  await expect(items.nth(0)).toContainText("시간 초과");
  await expect(page.getByRole("main")).not.toContainText("로컬");
  await expect(page.getByRole("main")).not.toContainText("버전 모름");
});

test("평가 하나는 읽지 못하면 다시 읽게 하고, 없는 평가와 비교만 읽지 못한 때를 나눠 알린다", async ({
  page,
}) => {
  await test.step("서버 라우트는 모르는 평가를 404 로, 형식이 틀린 번호를 400 으로 넘긴다", async () => {
    await page.goto(`/admin/quality/runs/${RUN_ID}`);
    await expect(page.getByText("평가가 없어요")).toBeVisible();
    for (const path of ["", "/comparison"]) {
      const missing = await page.request.get(
        `/api/admin/quality/evals/${RUN_ID}${path}`,
      );
      expect(missing.status()).toBe(404);
      const malformed = await page.request.get(
        `/api/admin/quality/evals/not-an-id${path}`,
      );
      expect(malformed.status()).toBe(400);
    }
  });

  await fakeRun(page);
  let runReads = 0;
  await page.route(RUN_API, (route) => {
    runReads += 1;
    return runReads === 1
      ? route.fulfill({ status: 500, json: {} })
      : route.fulfill({ json: RUN });
  });
  let comparisonReads = 0;
  await page.route(COMPARISON_API, (route) => {
    comparisonReads += 1;
    return comparisonReads === 1
      ? route.fulfill({ status: 500, json: {} })
      : route.fulfill({ json: COMPARISON });
  });
  await page.reload();
  await expect(page.getByText("평가를 불러오지 못했어요")).toBeVisible();
  await page.getByRole("button", { name: "다시 읽기" }).click();

  const first = page.getByTestId("quality-eval-item").first();
  await expect(
    page.getByText("지난번 결과를 읽지 못해 차이를 보일 수 없어요"),
  ).toBeVisible();
  await expect(first).toContainText("지난번 결과를 읽지 못했어요");
  await expect(first).toContainText("맡긴 일을 기다리다 멈췄어요");
  await page.getByRole("button", { name: "다시 읽기" }).click();
  await expect(first).toContainText("지난번 통과 → 이번 시간 초과");
});

test("도는 평가의 화면은 5초마다 지금 차례를 바꾸고, 한 번 읽지 못해도 앞의 값을 두며, 끝나면 결과를 보인다", async ({
  page,
}) => {
  await page.clock.install({ time: new Date("2026-12-20T01:02:00Z") });
  await fakeRun(page);
  const now = {
    ...TIMED_OUT,
    status: "RUNNING",
    cause: null,
    reasonCode: null,
    elapsedMs: 0,
    usage: null,
    usageByModel: [],
    conversationPublicId: null,
    executionIds: [],
  };
  const running = (turns: unknown[]) => ({
    ...RUN,
    status: "RUNNING",
    finishedAt: null,
    elapsedMs: null,
    bundles: [{ ...RUN.bundles[0], status: null }],
    items: [RULES, { ...now, turns }],
  });
  let reads = 0;
  await page.route(RUN_API, (route) => {
    reads += 1;
    if (reads === 1)
      return route.fulfill({
        json: running([turn(1, "RUNNING", "ANSWER", null)]),
      });
    if (reads === 2) return route.fulfill({ status: 500, json: {} });
    if (reads === 3)
      return route.fulfill({
        json: running([
          turn(1, "DONE", "ANSWER", 10_000),
          turn(2, "RUNNING", "DELEGATED", null),
        ]),
      });
    return route.fulfill({ json: RUN });
  });
  await page.goto(`/admin/quality/runs/${RUN_ID}`);

  const place = page.getByRole("region", { name: "지금 자리" });
  await expect(place).toContainText("1번째 차례 · 답 기다리기");
  await expect(place).toContainText("4개 가운데 1개");
  await expect(page.getByTestId("quality-eval-item").nth(1)).not.toContainText(
    "멈춘 차례 기록 없음",
  );

  await page.clock.runFor(5_000);
  await expect(page.getByText("지금 자리를 다시 읽지 못했어요")).toBeVisible();
  await expect(place).toContainText("1번째 차례 · 답 기다리기");

  await page.clock.runFor(5_000);
  await expect(place).toContainText("2번째 차례 · 맡긴 일 기다리기");
  await expect(page.getByText("지금 자리를 다시 읽지 못했어요")).toHaveCount(0);

  await page.clock.runFor(5_000);
  await expect(place).toHaveCount(0);
  await expect(page.getByTestId("quality-eval-item").first()).toContainText(
    "2번째 차례에서 맡긴 일을 기다리다 멈췄어요",
  );
  await page.clock.runFor(20_000);
  expect(reads, "끝난 평가는 다시 읽지 않는다").toBe(4);
});

test("문항 하나는 고른 결과의 차례와 지난번과의 차이, 문항의 글과 기대, 최근 결과를 보인다 @both", async ({
  page,
}, testInfo) => {
  await fakeRun(page);
  await page.route(QUESTION_API, (route) => route.fulfill({ json: QUESTION }));
  await page.route(`**/api/admin/quality/evals/${OLD_RUN_ID}`, (route) =>
    route.fulfill({
      json: {
        ...RUN,
        publicId: OLD_RUN_ID,
        items: [{ ...OLD, question: LONG_QUESTION }],
      },
    }),
  );
  await page.route(
    `**/api/admin/quality/evals/${OLD_RUN_ID}/comparison`,
    (route) => route.fulfill({ json: { publicId: OLD_RUN_ID, items: [] } }),
  );
  await page.goto(`/admin/quality/questions/service-concepts/${LONG_QUESTION}`);
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(
    LONG_QUESTION,
  );
  const main = page.getByRole("main");
  await expect(main.getByRole("heading", { level: 2 })).toHaveText([
    "마지막 결과",
    "문항",
    "최근 90일 결과",
  ]);

  const chosen = page.getByTestId("eval-chosen-result");
  await expect(chosen).toContainText(
    "2번째 차례에서 맡긴 일을 기다리다 멈췄어요",
  );
  await expect(chosen).toContainText("지난번 통과 → 이번 시간 초과");
  await expect(chosen.getByTestId("eval-turn")).toHaveCount(2);
  await expect(chosen.getByTestId("eval-judge-model")).toHaveCount(1);

  const turns = page.getByTestId("eval-question-turn");
  await expect(turns).toHaveCount(2);
  await expect(turns.nth(0)).toContainText("첨부 table.csv");
  await expect(turns.nth(1)).toContainText("새 대화로 보냄");
  await expect(turns.nth(1)).toContainText("화면 단추 open-files");
  await expect(page.getByTestId("eval-expect").nth(1)).toContainText(
    '["파일 공간"]',
  );

  const results = page.getByTestId("eval-question-result");
  await expect(results).toHaveCount(2);
  await expect(results.nth(0)).toContainText("2번째 차례에서 멈춤");
  await expect(results.nth(1)).toContainText("멈춘 차례 기록 없음");
  await expect(results.nth(1)).toContainText("다른 모델이 답함");
  await expect(results.nth(1)).toContainText("비용 모름");
  await expectNoSideScroll(page);

  await test.step("지난 결과를 누르면 그 평가의 결과를 보이고, 옛 기록은 차례가 없는 까닭을 적는다", async () => {
    await results.nth(1).getByRole("link").click();
    await expect(page).toHaveURL(new RegExp(`run=${OLD_RUN_ID}$`));
    await expect(main.getByRole("heading", { level: 2 }).first()).toHaveText(
      "고른 결과",
    );
    await expect(chosen).toContainText("차례 기록이 없어요");
    await expect(chosen).toContainText("비교할 기록 없음");
    await expect(results.nth(1).getByRole("link")).toHaveAttribute(
      "aria-current",
      "true",
    );
    await expectNoSideScroll(page);
  });
  await expectAdminPlace(page, testInfo, "품질", "문항");
});

test("한 평가가 같은 문항을 여러 번 돌렸으면 누른 회차의 결과를 보인다", async ({
  page,
}) => {
  await fakeRun(page);
  const passed = { status: "PASSED", cause: null, reasonCode: null };
  await page.route(RUN_API, (route) =>
    route.fulfill({
      json: {
        ...RUN,
        items: [
          { ...TIMED_OUT, ...passed, turns: [turn(1, "DONE", "ANSWER", 10)] },
          { ...TIMED_OUT, attempt: 2 },
        ],
      },
    }),
  );
  await page.route(QUESTION_API, (route) =>
    route.fulfill({
      json: {
        ...QUESTION,
        results: [
          { ...RESULT, attempt: 2 },
          { ...RESULT, ...passed, stoppedTurn: null },
        ],
      },
    }),
  );
  await page.goto(`/admin/quality/questions/service-concepts/${LONG_QUESTION}`);

  const chosen = page.getByTestId("eval-chosen-result");
  const rows = page.getByTestId("eval-question-result").getByRole("link");
  await expect(chosen.getByTestId("eval-turn")).toHaveCount(2);
  await expect(rows.nth(0)).toHaveAttribute("aria-current", "true");
  await expect(rows.nth(1)).not.toHaveAttribute("aria-current", "true");

  await rows.nth(1).click();
  await expect(page).toHaveURL(new RegExp(`run=${RUN_ID}$`));
  await expect(chosen.getByTestId("eval-turn")).toHaveCount(1);
  await expect(rows.nth(1)).toHaveAttribute("aria-current", "true");

  await rows.nth(0).click();
  await expect(page).toHaveURL(new RegExp(`run=${RUN_ID}&attempt=2$`));
  await expect(chosen.getByTestId("eval-turn")).toHaveCount(2);

  await page.goto(`/admin/quality/runs/${RUN_ID}`);
  await expect(
    page.getByTestId("quality-eval-item").nth(1).getByRole("link").first(),
  ).toHaveAttribute("href", /&attempt=2$/);
});

test("고른 결과가 없으면 더 새로운 로컬 결과가 있어도 운영의 마지막 결과를 열고, 로컬 결과에는 로컬이라고 적는다 @both", async ({
  page,
}) => {
  await fakeRun(page);
  const passed = { status: "PASSED", cause: null, reasonCode: null };
  const local = {
    ...RESULT,
    ...passed,
    source: "LOCAL",
    definitionVersion: null,
    runPublicId: OLD_RUN_ID,
    stoppedTurn: null,
  };
  await page.route(`**/api/admin/quality/evals/${OLD_RUN_ID}`, (route) =>
    route.fulfill({
      json: {
        ...RUN,
        publicId: OLD_RUN_ID,
        source: "LOCAL",
        items: [{ ...TIMED_OUT, ...passed, definitionVersion: null }],
      },
    }),
  );
  await page.route(
    `**/api/admin/quality/evals/${OLD_RUN_ID}/comparison`,
    (route) => route.fulfill({ json: { publicId: OLD_RUN_ID, items: [] } }),
  );
  let results: unknown[] = [local, RESULT];
  await page.route(QUESTION_API, (route) =>
    route.fulfill({ json: { ...QUESTION, results } }),
  );
  const path = `/admin/quality/questions/service-concepts/${LONG_QUESTION}`;
  await page.goto(path);

  const chosen = page.getByTestId("eval-chosen-result");
  const rows = page.getByTestId("eval-question-result");
  await expect(chosen).toContainText("멈췄어요");
  await expect(chosen).not.toContainText("로컬");
  await expect(rows.nth(1).getByRole("link")).toHaveAttribute(
    "aria-current",
    "true",
  );
  await expect(rows.nth(0)).toContainText("로컬");
  await expect(rows.nth(0)).toContainText("버전 모름");
  await expect(rows.nth(1)).not.toContainText("로컬");
  await expect(rows.nth(1)).not.toContainText("버전 모름");

  await rows.nth(0).getByRole("link").click();
  await expect(chosen).toContainText("로컬에서 돌려 올린 결과예요");
  await expect(chosen).toContainText("버전 모름");
  await expectNoSideScroll(page);

  results = [local];
  await page.goto(path);
  await expect(chosen).toContainText("로컬에서 돌려 올린 결과예요");
});

test("문항 하나는 서버의 문항 글을 읽고, 결과와 글이 없는 때와 없는 문항, 읽지 못한 때를 나눠 알린다", async ({
  page,
}) => {
  await test.step("문항 탭에서 누른 문항의 글을 Control Plane 에서 읽고, 돌아오면 고른 묶음이 남는다", async () => {
    await page.goto("/admin/quality/questions");
    const bundle = page.getByLabel("묶음");
    await bundle.selectOption({ index: 1 });
    const bundleId = await bundle.inputValue();
    const row = page.getByTestId("eval-question").first().getByRole("link");
    await expect(row).toHaveAttribute(
      "href",
      new RegExp(`/admin/quality/questions/${bundleId}/`),
    );
    await row.click();
    await expect(page.getByTestId("eval-question-turn").first()).toBeVisible();
    await expect(page.getByText("아직 결과가 없어요")).toBeVisible();
    await page.locator('[data-slot="page-back"]').click();
    await expect(page.getByLabel("묶음")).toHaveValue(bundleId);
  });

  await test.step("없는 문항은 그 사실을 알린다", async () => {
    await page.goto("/admin/quality/questions/service-concepts/no-such-one");
    await expect(page.getByText("문항이 없어요")).toBeVisible();
  });

  await test.step("읽지 못하면 다시 읽게 하고, 묶음에서 빠진 옛 문항은 글이 없는 까닭을 적는다", async () => {
    await fakeRun(page);
    let reads = 0;
    await page.route(QUESTION_API, (route) => {
      reads += 1;
      return reads === 1
        ? route.fulfill({ status: 500, json: {} })
        : route.fulfill({ json: { ...QUESTION, text: null } });
    });
    await page.reload();
    await expect(page.getByText("문항을 불러오지 못했어요")).toBeVisible();
    await page.getByRole("button", { name: "다시 읽기" }).click();
    await expect(page.getByText("문항의 글이 없어요")).toBeVisible();
    await expect(page.getByTestId("eval-chosen-result")).toBeVisible();
  });
});

test("막힌 곳의 맨 위는 도는 평가의 묶음, 문항, 차례를 5초마다 바꿔 보이고, 다른 평가로 이어지거나 끝나면 집계를 다시 읽는다 @both", async ({
  page,
}) => {
  await page.clock.install({ time: new Date("2026-12-20T01:02:00Z") });
  await fakeRun(page);
  const place = {
    publicId: OLD_RUN_ID,
    startedAt: "2026-12-20T01:00:00Z",
    itemCount: 4,
    finishedItems: 1,
    bundle: "service-concepts",
    bundleTitle: "서비스 개념",
    question: LONG_QUESTION,
    questionStartedAt: "2026-12-20T01:01:00Z",
    turn: 1,
  };
  const totals = {
    runs: 0,
    items: 0,
    passed: 0,
    causes: { answer: 0, environment: 0, timedOut: 0, unknown: 0 },
    skipped: 0,
    elapsedMs: 0,
    inputTokens: 0,
    outputTokens: 0,
    costMicros: null,
    currency: null,
    costUnknown: 0,
  };
  let reads = 0;
  let bodyReads = 0;
  await page.route(OVERVIEW_API, (route) => {
    let running: unknown = null;
    if (new URL(route.request().url()).searchParams.get("days") === "1") {
      reads += 1;
      if (reads === 2) return route.fulfill({ status: 500, json: {} });
      if (reads === 1) running = place;
      if (reads === 3) running = { ...place, finishedItems: 2, turn: 2 };
      if (reads === 4) running = { ...place, publicId: RUN_ID };
    } else {
      bodyReads += 1;
      if (bodyReads === 2) return route.fulfill({ status: 500, json: {} });
    }
    return route.fulfill({
      json: {
        from: "2026-12-06T00:00:00Z",
        to: "2026-12-20T00:00:00Z",
        current: totals,
        previous: null,
        causes: [],
        stuck: [],
        bundles: [],
        models: [],
        running,
      },
    });
  });
  await page.goto("/admin/quality");

  const running = page.getByRole("region", { name: "도는 중인 평가" });
  await expect(running).toContainText(LONG_QUESTION);
  await expect(running).toContainText("서비스 개념");
  await expect(running).toContainText("1번째");
  await expect(running).toContainText("4개 가운데 1개");
  await expect(running).toContainText(/이 문항에서 1분 \d+초 지남/);
  await expect(
    running.getByRole("link", { name: "도는 평가 보기" }),
  ).toHaveAttribute("href", `/admin/quality/runs/${OLD_RUN_ID}`);
  await expect(page.getByText("이 기간에 돈 평가 문항이 없어요")).toBeVisible();
  await expectNoSideScroll(page);

  await page.clock.runFor(5_000);
  await expect(running).toContainText("지금 자리를 다시 읽지 못했어요");
  await page.clock.runFor(5_000);
  await expect(running).toContainText("2번째");
  await expect(running).toContainText("4개 가운데 2개");
  const before = bodyReads;

  await page.clock.runFor(5_000);
  await expect(
    running.getByRole("link", { name: "도는 평가 보기" }),
  ).toHaveAttribute("href", `/admin/quality/runs/${RUN_ID}`);
  await expect
    .poll(() => bodyReads, "이어 시작한 평가 앞의 평가가 든 집계를 읽는다")
    .toBe(before + 1);
  const readFailed = page.getByText("평가 기록을 읽지 못했어요");
  await expect(readFailed).toBeVisible();

  await page.clock.runFor(5_000);
  await expect(running).toHaveCount(0);
  const ended = page.getByRole("status").filter({ hasText: "평가가 끝났어요" });
  await expect(ended).toContainText("실패");
  await expect(ended).toContainText("걸린 시간 30분 0초");
  await expect(ended.getByRole("link", { name: "결과 보기" })).toHaveAttribute(
    "href",
    `/admin/quality/runs/${RUN_ID}`,
  );
  await expect
    .poll(() => bodyReads, "끝난 평가가 든 집계를 다시 읽는다")
    .toBe(before + 2);
  await expect(readFailed).toHaveCount(0);
});
