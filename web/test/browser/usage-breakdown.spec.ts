import type { Page } from "../../node_modules/@playwright/test/index.js";
import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import { expect, test } from "./fixtures.ts";
import { CONTROL_PLANE_BASE_URL, JWT_SECRET, TEST_EMAIL } from "./settings.ts";

const SUPPORT_PATH = `${CONTROL_PLANE_BASE_URL}/api/v1/test-support/usage/executions`;

type Seed = {
  agentCode: string;
  model?: string;
  runtimeFingerprint?: string;
  startedAt: string;
  inputTokens: number;
  outputTokens: number;
  contextChars: number;
  estimatedCostMicros: number;
  actualCostMicros: number | null;
};

async function controlPlaneToken(): Promise<string> {
  return new SignJWT({ name: "브라우저 테스트" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(TEST_EMAIL)
    .setIssuedAt()
    .setExpirationTime("2m")
    .sign(new TextEncoder().encode(JWT_SECRET));
}

/** 이번 달 1일의 이른 시각이다. 달 경계를 넘지 않아 어느 날 돌려도 이번 달 합계에 들어간다. */
function thisMonthAt(hour: number): string {
  // 러너의 시간대가 UTC여도 집계가 쓰는 서울 달력의 첫날에 넣는다.
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Seoul",
    year: "numeric",
    month: "2-digit",
  }).formatToParts(new Date());
  const year = parts.find((part) => part.type === "year")!.value;
  const month = parts.find((part) => part.type === "month")!.value;
  return new Date(
    `${year}-${month}-01T${String(hour).padStart(2, "0")}:00:00+09:00`,
  ).toISOString();
}

async function replaceExecutions(page: Page, seeds: Seed[]): Promise<void> {
  const headers = { Authorization: `Bearer ${await controlPlaneToken()}` };
  const cleared = await page.request.delete(SUPPORT_PATH, { headers });
  expect(cleared.ok()).toBeTruthy();
  const seeded = await page.request.post(SUPPORT_PATH, {
    headers,
    data: seeds,
  });
  expect(seeded.ok()).toBeTruthy();
}

function breakdown(page: Page, project: string) {
  return page.getByTestId(
    project === "mobile" ? "breakdown-cards" : "breakdown-table",
  );
}

test("사용량은 고른 축으로 묶고 하위 에이전트와 달라진 구간을 표 안에서 보인다 @both", async ({
  page,
}, testInfo) => {
  await test.step("묶는 기준을 바꾸면 표가 그 축으로 바뀐다", async () => {
    await replaceExecutions(page, [
      {
        agentCode: "browser",
        model: "gpt-breakdown-big",
        startedAt: thisMonthAt(1),
        inputTokens: 1_000,
        outputTokens: 500,
        contextChars: 7_313,
        estimatedCostMicros: 14_090_000,
        actualCostMicros: null,
      },
      {
        agentCode: "browser",
        model: "gpt-breakdown-small",
        startedAt: thisMonthAt(2),
        inputTokens: 100,
        outputTokens: 50,
        contextChars: 570,
        estimatedCostMicros: 60_000,
        actualCostMicros: null,
      },
    ]);
    await page.goto("/admin/usage");

    const rows = breakdown(page, testInfo.project.name);
    await expect(rows.getByText("브라우저 비서").first()).toBeVisible();
    await expect(rows.getByText("gpt-breakdown-big")).toHaveCount(0);

    await page.getByTestId("breakdown-axis").selectOption("model");

    await expect(rows.getByText("gpt-breakdown-big")).toBeVisible();
    await expect(rows.getByText("gpt-breakdown-small")).toBeVisible();
  });

  await test.step("하위 에이전트가 있는 묶음은 건수를 따로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    test.setTimeout(60_000);
    // 실행을 비우면 앞 검사의 자식 줄은 부모 실행과 이어지지 않아 세어지지 않는다.
    await replaceExecutions(page, []);
    const response = await page.request.post("/api/chat/stream", {
      data: { text: "자식 완료 사건 없음 검사", agentCode: "browser" },
    });
    expect(response.ok()).toBeTruthy();

    // 토큰이 적힌 줄만 세므로 재조회가 한 주기 돌 때까지 다시 열어 본다.
    await expect(async () => {
      await page.goto("/admin/usage");
      await expect(
        breakdown(page, testInfo.project.name).getByText("도우미 1건"),
      ).toBeVisible({ timeout: 2_000 });
    }).toPass({ timeout: 30_000 });
  });

  await test.step("두 폭 모두에서 축별 표가 가로로 넘치지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await replaceExecutions(page, [
      {
        agentCode: "browser",
        model: "아주-긴-모델-이름-gpt-breakdown-overflow-check",
        runtimeFingerprint: "8c11aaaa1111",
        startedAt: thisMonthAt(1),
        inputTokens: 1_234_567,
        outputTokens: 987_654,
        contextChars: 1_234_567,
        estimatedCostMicros: 14_090_000,
        actualCostMicros: 14_090_000,
      },
      {
        agentCode: "browser",
        model: "아주-긴-모델-이름-gpt-breakdown-overflow-other",
        runtimeFingerprint: "a3f2bbbb2222",
        startedAt: thisMonthAt(3),
        inputTokens: 2_345_678,
        outputTokens: 876_543,
        contextChars: 2_345_678,
        estimatedCostMicros: 23_450_000,
        actualCostMicros: 23_450_000,
      },
    ]);
    await page.goto("/admin/usage");
    await page.getByTestId("breakdown-axis").selectOption("model");
    await expect(
      breakdown(page, testInfo.project.name).getByText("2,345,678").first(),
    ).toBeVisible();

    const width = testInfo.project.name === "mobile" ? 390 : 1280;
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(width);
  });

  await test.step("지문이 하나뿐이면 무엇이 달라졌나 절을 그리지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await replaceExecutions(page, [
      {
        agentCode: "browser",
        runtimeFingerprint: "same-fingerprint",
        startedAt: thisMonthAt(1),
        inputTokens: 1_000,
        outputTokens: 500,
        contextChars: 600,
        estimatedCostMicros: 50_000,
        actualCostMicros: null,
      },
      {
        agentCode: "browser",
        runtimeFingerprint: "same-fingerprint",
        startedAt: thisMonthAt(2),
        inputTokens: 1_000,
        outputTokens: 500,
        contextChars: 620,
        estimatedCostMicros: 60_000,
        actualCostMicros: null,
      },
    ]);
    await page.goto("/admin/usage");
    await expect(page.getByTestId("breakdown-axis")).toBeVisible();

    await page.goto("/admin/usage?tab=fingerprints");
    await expect(
      page.getByRole("navigation", { name: "사용량 탭" }),
    ).toBeVisible();
    await expect(page.getByTestId("fingerprint-section")).toHaveCount(0);
  });

  await test.step("지문이 둘이면 구간마다 실행당 평균을 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await replaceExecutions(page, [
      {
        agentCode: "browser",
        runtimeFingerprint: "8c11aaaa1111",
        startedAt: thisMonthAt(1),
        inputTokens: 1_000,
        outputTokens: 500,
        contextChars: 600,
        estimatedCostMicros: 60_000,
        actualCostMicros: null,
      },
      {
        agentCode: "browser",
        runtimeFingerprint: "a3f2bbbb2222",
        startedAt: thisMonthAt(3),
        inputTokens: 1_000,
        outputTokens: 500,
        contextChars: 900,
        estimatedCostMicros: 100_000,
        actualCostMicros: null,
      },
    ]);
    await page.goto("/admin/usage?tab=fingerprints");

    const section = page.getByTestId("fingerprint-section");
    await expect(
      section.getByText("설정 구분값 a3f2bbbb…", { exact: true }),
    ).toBeVisible();
    await expect(
      section.getByText("0.1000 USD/실행", { exact: true }),
    ).toBeVisible();
    await expect(
      section.getByText("0.0600 USD/실행", { exact: true }),
    ).toBeVisible();
  });
});
