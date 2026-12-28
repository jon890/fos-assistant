import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import {
  expectAdminPlace,
  expectNoOverlap,
  narrowDesktop,
  openAdminScreen,
} from "./helpers.ts";

/** 품질의 「막힌 곳」 과 「문항」 탭이다. 집계는 backend 테스트가 보고 여기서는 받은 값을 그대로 보이는지 본다. */

const NO_CAUSES = { answer: 0, environment: 0, timedOut: 0, unknown: 0 };

const TOTALS = {
  runs: 12,
  items: 100,
  passed: 81,
  causes: { answer: 9, environment: 6, timedOut: 3, unknown: 1 },
  skipped: 4,
  elapsedMs: 34_560_000,
  inputTokens: 225_500_000,
  outputTokens: 1_200_000,
  costMicros: 230_600_000,
  currency: "USD",
  costUnknown: 5,
};

const STUCK = {
  bundle: "service-concepts",
  bundleTitle: "서비스 개념",
  question: "files-put-with-a-very-long-question-identifier-that-has-to-wrap",
  ran: 6,
  notPassed: 5,
  streak: 4,
  streakCauses: { ...NO_CAUSES, answer: 3, environment: 1 },
  lastReasonCode: "RULES",
  lastRule: "NOT_DELEGATED",
  lastStoppedTurn: null,
  lastStartedAt: "2026-12-20T01:00:00Z",
  lastPassedAt: "2026-12-10T01:00:00Z",
  elapsedMs: 900_000,
  costMicros: 1_250_000,
  currency: "USD",
  costUnknown: 0,
  lastRunPublicId: "0195f1aa-0000-7000-8000-0000000000e1",
};

const OVERVIEW = {
  from: "2026-12-12T00:00:00Z",
  to: "2026-12-26T00:00:00Z",
  current: TOTALS,
  previous: { ...TOTALS, passed: 78, elapsedMs: 32_760_000 },
  causes: [
    {
      cause: "ANSWER",
      reasonCode: "RULES",
      rule: "NOT_DELEGATED",
      count: 9,
      questions: 4,
      costMicros: 3_000_000,
      currency: "USD",
      costUnknown: 0,
    },
    {
      // 화면이 까닭 코드로 나눔을 다시 정하지 않는지 보려고 서버가 보낸 나눔을 코드의 뜻과 어긋나게 둔다.
      cause: "UNKNOWN",
      reasonCode: "TIMED_OUT",
      rule: null,
      count: 3,
      questions: 2,
      costMicros: null,
      currency: null,
      costUnknown: 3,
    },
  ],
  stuck: [
    STUCK,
    {
      ...STUCK,
      question: "delegate-search",
      streak: 2,
      streakCauses: { ...NO_CAUSES, timedOut: 1, unknown: 1 },
      lastReasonCode: "RULES",
      lastRule: null,
      lastPassedAt: null,
      costMicros: null,
      currency: null,
      costUnknown: 6,
    },
  ],
  bundles: [],
  models: [
    {
      tier: null,
      model: {
        provider: "anthropic",
        model: "claude-example-high",
        reasoningEffort: "high",
      },
      served: [
        {
          provider: "anthropic",
          model: "claude-example-high",
          reasoningEffort: "high",
        },
        {
          provider: "openai-codex",
          model: "example-fast",
          reasoningEffort: null,
        },
      ],
      ran: 60,
      passed: 45,
      averageElapsedMs: 125_000,
      inputTokens: 1_000_000,
      outputTokens: 20_000,
      costMicros: 12_500_000,
      currency: "USD",
      costUnknown: 0,
      mismatched: 7,
    },
    {
      tier: "MEDIUM",
      model: null,
      served: [],
      ran: 40,
      passed: 36,
      averageElapsedMs: null,
      inputTokens: 0,
      outputTokens: 0,
      costMicros: null,
      currency: null,
      costUnknown: 40,
      mismatched: 0,
    },
  ],
  running: null,
};

const EMPTY = {
  ...OVERVIEW,
  current: {
    ...TOTALS,
    runs: 0,
    items: 0,
    passed: 0,
    causes: NO_CAUSES,
    skipped: 0,
    elapsedMs: 0,
    inputTokens: 0,
    outputTokens: 0,
    costMicros: null,
    currency: null,
    costUnknown: 0,
  },
  previous: null,
  causes: [],
  stuck: [],
  models: [],
};

const OVERVIEW_API = "**/api/admin/quality/evals/overview**";

async function expectNoSideScroll(page: Page): Promise<void> {
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
    "화면이 옆으로 밀리지 않는다",
  ).toBeLessThanOrEqual(page.viewportSize()?.width ?? 0);
}

test("품질의 첫 탭은 계속 막히는 문항을 먼저 보이고 까닭의 나눔, 모델, 시간, 비용을 서버가 준 대로 보인다 @both", async ({
  page,
}, testInfo) => {
  await page.route(OVERVIEW_API, (route) => route.fulfill({ json: OVERVIEW }));
  await page.goto("/admin/people");
  await openAdminScreen(page, testInfo, "품질");
  await expect(page).toHaveURL(/\/admin\/quality$/);
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("막힌 곳");
  await expect(
    page.getByRole("main").getByRole("heading", { level: 2 }),
  ).toHaveText(["계속 막히는 문항", "합계", "막힌 까닭", "모델"]);

  await test.step("막힌 문항은 이어진 횟수와 나눔, 마지막 까닭, 통과한 때, 비용을 보인다", async () => {
    const rows = page.getByTestId("eval-stuck");
    await expect(rows).toHaveCount(2);
    const first = rows.nth(0);
    await expect(first).toContainText(STUCK.question);
    await expect(first).toContainText("서비스 개념");
    await expect(
      first.getByRole("link", { name: STUCK.question }),
    ).toHaveAttribute(
      "href",
      `/admin/quality/questions/service-concepts/${STUCK.question}`,
    );
    await expect(first).toContainText("4번 이어서 막힘");
    await expect(first).toContainText("비서의 답 3번");
    await expect(first).toContainText("평가 환경 1번");
    await expect(first).toContainText("규칙에 미달했어요 · NOT_DELEGATED");
    await expect(first).toContainText("6번 가운데 5번 막힘");
    await expect(first).toContainText("15분 0초");
    await expect(first).toContainText("1.2500 USD");
    await expect(first).toContainText("멈춘 차례 기록 없음");
    const second = rows.nth(1);
    await expect(second).toContainText("시간 초과 1번");
    await expect(second).toContainText("확인 필요 1번");
    await expect(second).toContainText("규칙 이름 기록 없음");
    await expect(second).toContainText("이 기간에 없음");
    await expect(second).toContainText("모름");
  });

  await test.step("합계는 통과율과 평가 환경 때문에 재지 못한 수, 앞 기간과의 차이를 보인다", async () => {
    const totals = page.getByRole("region", { name: "합계" });
    await expect(totals).toContainText("81%");
    await expect(totals).toContainText("앞 기간보다 +3%p");
    await expect(totals).toContainText("6번");
    await expect(totals).toContainText("9시간 36분");
    await expect(totals).toContainText("앞 기간보다 +30분 0초");
    await expect(totals).toContainText("230.6000 USD");
    await expect(totals).toContainText(
      "비용을 모르는 5번은 빠졌어요 · 앞 기간과 비교할 수 없어요",
    );
    await expect(totals).toContainText("채점에 쓴 것을 빼고 센 값");
  });

  await test.step("까닭의 나눔은 화면이 다시 정하지 않고 서버가 준 것을 옮긴다", async () => {
    const causes = page.getByTestId("eval-cause");
    await expect(causes).toHaveCount(2);
    await expect(causes.nth(0)).toContainText("비서의 답");
    await expect(causes.nth(0)).toContainText("9번 · 문항 4개");
    await expect(causes.nth(1)).toContainText("확인 필요");
    await expect(causes.nth(1)).toContainText("비용 모름");
  });

  await test.step("모델은 정한 것과 답한 것을 나눠 보이고 다르면 표시한다", async () => {
    const models = page.getByTestId("eval-model");
    await expect(models).toHaveCount(2);
    await expect(models.nth(0)).toContainText(
      "정한 모델: Anthropic · claude-example-high · high",
    );
    await expect(models.nth(0)).toContainText("ChatGPT 구독 · example-fast");
    await expect(models.nth(0)).toContainText("다른 모델이 답함 7번");
    await expect(models.nth(0)).toContainText("2분 5초");
    await expect(models.nth(1)).toContainText("정한 모델: Medium 단계");
    await expect(models.nth(1)).toContainText("답한 모델: 기록 없음");
    await expect(models.nth(1)).not.toContainText("다른 모델이 답함");
  });

  await expectNoSideScroll(page);
  await expectAdminPlace(page, testInfo, "품질", "막힌 곳");
});

test("막힌 곳은 기간을 바꾸면 다시 읽고, 읽는 중과 실패, 자료가 없을 때를 알린다 @both", async ({
  page,
}) => {
  await test.step("서버 라우트가 Control Plane 의 집계를 넘긴다", async () => {
    // 도는 중인 평가를 찾는 요청(1일)과 나눠 화면이 고른 기간의 요청을 기다린다.
    const read = page.waitForResponse((response) => {
      const url = new URL(response.url());
      return (
        url.pathname === "/api/admin/quality/evals/overview" &&
        url.searchParams.get("days") !== "1"
      );
    });
    await page.goto("/admin/quality");
    const response = await read;
    expect(response.status()).toBe(200);
    expect(new URL(response.url()).searchParams.get("days")).toBe("14");
    expect(await response.json()).toHaveProperty("stuck");
    const rejected = await page.request.get(
      "/api/admin/quality/evals/overview?days=91",
    );
    expect(rejected.status()).toBe(400);
  });

  let release = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  let failedOnce = false;
  await page.route(OVERVIEW_API, async (route) => {
    const days = new URL(route.request().url()).searchParams.get("days");
    if (days === "1" || days === "7") return route.fulfill({ json: EMPTY });
    if (days === "30") {
      if (failedOnce) return route.fulfill({ json: OVERVIEW });
      failedOnce = true;
      return route.fulfill({ status: 500, json: {} });
    }
    if (days === "90")
      return route.fulfill({
        json: {
          ...OVERVIEW,
          previous: null,
          stuck: [],
          causes: [],
          current: { ...TOTALS, passed: 100, causes: NO_CAUSES },
        },
      });
    await held;
    return route.fulfill({ json: OVERVIEW });
  });
  await page.reload();
  const main = page.getByRole("main");
  const period = page.getByLabel("기간");

  await test.step("읽는 동안 알리고, 다 읽으면 목록을 보인다", async () => {
    await expect(period).toHaveValue("14");
    await expect(main.getByText("불러오는 중이에요")).toBeVisible();
    await expect(main.getByText("지금 도는 평가가 없어요")).toBeVisible();
    release();
    await expect(page.getByTestId("eval-stuck")).toHaveCount(2);
  });

  await test.step("돈 평가가 없으면 빈 안내와 평가를 시작하는 길을 보인다", async () => {
    await period.selectOption("7");
    await expect(
      main.getByText("이 기간에 돈 평가 문항이 없어요"),
    ).toBeVisible();
    await expect(page.getByTestId("eval-stuck")).toHaveCount(0);
    await expect(
      main.getByRole("link", { name: "실행 기록에서 평가 시작하기" }),
    ).toHaveAttribute("href", "/admin/quality/runs");
    await expectNoSideScroll(page);
  });

  await test.step("읽지 못하면 알리고 「다시 읽기」 로 다시 불러온다", async () => {
    await period.selectOption("30");
    await expect(main.getByText("평가 기록을 읽지 못했어요")).toBeVisible();
    await main.getByRole("button", { name: "다시 읽기" }).click();
    await expect(page.getByTestId("eval-stuck")).toHaveCount(2);
  });

  await test.step("막힌 문항과 앞 기간의 기록이 없으면 그 사실을 적는다", async () => {
    await period.selectOption("90");
    await expect(main.getByText("계속 막히는 문항이 없어요")).toBeVisible();
    await expect(main.getByText("막힌 문항이 없어요")).toBeVisible();
    await expect(page.getByRole("region", { name: "합계" })).toContainText(
      "비교할 기록 없음",
    );
  });
});

test("합계는 기본으로 운영만 세고, 「로컬도 함께」 를 고르면 로컬까지 세며, 고른 값이 주소에 남아 새로 고쳐도 그대로다 @both", async ({
  page,
}) => {
  await narrowDesktop(page);
  await test.step("서버 라우트가 고른 값을 넘기고, 모르는 값은 넘기지 않는다", async () => {
    for (const source of ["ALL", "OTHER"]) {
      const response = await page.request.get(
        `/api/admin/quality/evals/overview?days=14&source=${source}`,
      );
      expect(response.status()).toBe(200);
    }
  });

  await page.route(OVERVIEW_API, (route) => {
    const { searchParams } = new URL(route.request().url());
    const all = searchParams.get("source") === "ALL";
    return route.fulfill({
      json: all
        ? { ...OVERVIEW, current: { ...TOTALS, items: 120, runs: 15 } }
        : OVERVIEW,
    });
  });
  await page.goto("/admin/quality");
  const source = page.getByLabel("셀 결과");
  const totals = page.getByRole("region", { name: "합계" });
  const stuck = page.getByRole("region", { name: "계속 막히는 문항" });
  const model = page.getByTestId("eval-model").first();
  await expect(source).toHaveValue("OPERATIONS");
  await expect(totals).toContainText("문항이 100번 돌았어요");
  await expect(page.getByRole("main")).not.toContainText("로컬 결과");

  await source.selectOption("ALL");
  await expect(page).toHaveURL(/\/admin\/quality\?source=ALL$/);
  await expect(totals).toContainText("문항이 120번 돌았어요");
  await expect(totals).toContainText("로컬에서 돌린 결과도 함께 셌어요");
  await expect(stuck).toContainText("로컬 결과도 여기에는 세지 않아요");
  await expect(model).toContainText("로컬 결과는 빼고 냄");
  await expectNoOverlap(
    page.locator("[data-slot=page-head] h1, [data-slot=native-select]"),
  );
  await expectNoSideScroll(page);

  await page.reload();
  await expect(source).toHaveValue("ALL");
  await expect(totals).toContainText("문항이 120번 돌았어요");

  await test.step("문항에 갔다가 돌아와도 고른 값이 남는다", async () => {
    await stuck.getByRole("link").first().click();
    await expect(page).toHaveURL(/\/admin\/quality\/questions\//);
    await page.goBack();
    await expect(source).toHaveValue("ALL");
    await expect(totals).toContainText("문항이 120번 돌았어요");
  });

  await source.selectOption("OPERATIONS");
  await expect(page).toHaveURL(/\/admin\/quality$/);
  await expect(totals).toContainText("문항이 100번 돌았어요");
});

test("문항 탭은 고른 묶음의 문항과 마지막 결과를 보이고, 읽지 못하면 다시 읽게 한다 @both", async ({
  page,
}, testInfo) => {
  await test.step("서버 라우트가 Control Plane 의 문항을 넘긴다", async () => {
    const read = page.waitForResponse((response) =>
      /\/eval-bundles\/[^/]+\/questions$/.test(
        new URL(response.url()).pathname,
      ),
    );
    await page.goto("/admin/quality/questions");
    expect((await read).status()).toBe(200);
    await expect(page.getByTestId("eval-question").first()).toBeVisible();
    await expectNoSideScroll(page);
    await expectAdminPlace(page, testInfo, "품질", "문항");
  });

  const result = {
    runPublicId: STUCK.lastRunPublicId,
    startedAt: "2026-12-20T01:00:00Z",
    status: "FAILED",
    cause: "ENVIRONMENT",
    reasonCode: "MODEL_MISMATCH",
    rule: null,
    failures: [],
    stoppedTurn: null,
    tier: null,
    model: null,
    served: [],
    mismatched: true,
    elapsedMs: 30_000,
    inputTokens: null,
    outputTokens: null,
    costMicros: null,
    currency: null,
  };
  let reads = 0;
  await page.route("**/api/admin/quality/eval-bundles", (route) =>
    route.fulfill({
      json: [
        { id: "first", title: "첫 묶음", questionCount: 3, timeoutMinutes: 5 },
        {
          id: "second",
          title: "둘째 묶음",
          questionCount: 1,
          timeoutMinutes: 5,
        },
      ],
    }),
  );
  await page.route(
    "**/api/admin/quality/eval-bundles/first/questions",
    (route) =>
      route.fulfill({
        json: [
          { question: "stuck", tag: "a", turnCount: 2, lastResult: result },
          {
            question: "fine",
            tag: "a",
            turnCount: 1,
            lastResult: {
              ...result,
              status: "PASSED",
              cause: null,
              reasonCode: null,
            },
          },
          { question: "never", tag: "a", turnCount: 1, lastResult: null },
        ],
      }),
  );
  await page.route(
    "**/api/admin/quality/eval-bundles/second/questions",
    (route) => {
      reads += 1;
      return reads === 1
        ? route.fulfill({ status: 500, json: {} })
        : route.fulfill({
            json: [
              { question: "other", tag: "b", turnCount: 1, lastResult: null },
            ],
          });
    },
  );
  await page.reload();

  const rows = page.getByTestId("eval-question");
  await expect(rows).toHaveCount(3);
  await expect(rows.nth(0)).toContainText("평가 환경");
  await expect(rows.nth(0)).toContainText("정한 모델이 아닌 모델로 돈 실행");
  await expect(rows.nth(1)).toContainText("통과");
  await expect(rows.nth(2)).toContainText("최근 90일 결과 없음");

  await page.getByLabel("묶음").selectOption("second");
  await expect(page.getByText("문항을 불러오지 못했어요")).toBeVisible();
  await page.getByRole("button", { name: "다시 읽기" }).click();
  await expect(rows).toHaveText([/other/]);
});
