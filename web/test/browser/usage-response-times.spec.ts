// 응답 시간 탭(docs/features/admin/response-time-trends/spec.md REQ4~REQ7, REQ10, REQ11, REQ13, REQ14).
// 첫 화면은 서버가 그린다. 묶음 10개 이상, 실패와 캐시 미보고 같은 값은 대화로 만들 수 없어,
// 단계를 바꾸거나 더 보기를 누를 때 브라우저가 부르는 서버 라우트의 응답만 대역으로 바꾼다.
// 대역은 화면이 값을 어떻게 그리고 요청에 무엇을 넣는지만 증명한다. 묶음 경계와 단계별 다시 묶기는 서버 테스트가 갖는다.
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { clearPrimary, isolatedUser, usePrimary } from "./helpers.ts";
import { SCRIPT_PAUSE_EVENT } from "../../../test/e2e/fake-hermes.ts";
import { script } from "./new-person.ts";
import { CONTROL_PLANE_BASE_URL, JWT_SECRET, TEST_EMAIL } from "./settings.ts";

const ROUTE = "/api/admin/usage/response-times";

type Kind = "DELEGATED" | "BROWSER" | "TOOL" | "CHAT";

type Bundle = Record<string, unknown> & { number: number };

async function controlPlaneToken(): Promise<string> {
  return new SignJWT({ name: "브라우저 테스트" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(TEST_EMAIL)
    .setIssuedAt()
    .setExpirationTime("2m")
    .sign(new TextEncoder().encode(JWT_SECRET));
}

/** 실행이 하나도 없는 관리자를 같은 그룹에 만들고 그 세션으로 바꾼다. 그룹에 채운 단계는 공용 관리자와 같다. */
async function freshAdmin(
  page: Page,
  testInfo: Parameters<typeof isolatedUser>[0],
  prefix: string,
) {
  const user = isolatedUser(testInfo, prefix);
  const created = await page.request.post(
    `${CONTROL_PLANE_BASE_URL}/api/v1/test-support/usage/admin-user`,
    {
      headers: { Authorization: `Bearer ${await controlPlaneToken()}` },
      data: { email: user.email, displayName: user.name },
    },
  );
  expect(
    created.ok(),
    `검사용 관리자를 만들지 못했다: ${created.status()}`,
  ).toBeTruthy();
  await setSession(page.context(), user);
  return user;
}

function metric(
  medianMs: number | null,
  p90Ms: number | null = medianMs,
  count = medianMs === null ? 0 : 20,
) {
  return { medianMs, p90Ms, count };
}

function bundle(
  number: number,
  overrides: Record<string, unknown> = {},
): Bundle {
  return {
    number,
    count: 20,
    firstDate: "2026-12-01",
    lastDate: "2026-12-03",
    failed: 0,
    cancelled: 0,
    firstDisplay: metric(4_600, 24_900),
    firstAnswer: metric(6_000, 30_000),
    completed: metric(9_000, 40_000),
    prepMedianMs: 200,
    waitCount: 0,
    waitMedianMs: null,
    roundTrips: {
      perRunMedian: 3,
      durationMedianMs: 4_100,
      cacheReadRatio: 0.72,
      missingRuns: 0,
      cacheUnknownCalls: 0,
    },
    ...overrides,
  };
}

function kindView(
  kind: Kind,
  bundles: Bundle[] = [],
  nextBefore: number | null = null,
  awaitingResults = 0,
) {
  return { kind, awaitingResults, bundles, nextBefore };
}

function view(
  tier: string | null,
  kinds: ReturnType<typeof kindView>[],
  tiers: { tier: string; label: string }[],
) {
  const all = (["DELEGATED", "BROWSER", "TOOL", "CHAT"] as const).map(
    (kind) => kinds.find((each) => each.kind === kind) ?? kindView(kind),
  );
  return { tier, tiers, kinds: all };
}

/** 첫 화면의 단계 선택에서 첫 단계를 읽는다. 그룹에 채운 단계가 하나도 없으면 검사가 성립하지 않는다. */
async function firstTier(page: Page): Promise<{ tier: string; label: string }> {
  const options = page.getByTestId("response-time-tier").locator("option");
  await expect(options.nth(1), "그룹에 채운 단계가 없다").toBeAttached();
  const option = options.nth(1);
  return {
    tier: (await option.getAttribute("value"))!,
    label: (await option.textContent())!,
  };
}

function visibleBundles(page: Page, kind: Kind) {
  return page
    .locator(`[data-testid="response-time-kind"][data-kind="${kind}"]`)
    .getByTestId("response-time-bundle")
    .filter({ visible: true });
}

function kindSection(page: Page, kind: Kind) {
  return page.locator(
    `[data-testid="response-time-kind"][data-kind="${kind}"]`,
  );
}

test("실행이 없는 관리자의 응답 시간 탭은 종류마다 아직 실행이 없어요를 보이고 다른 탭은 그대로다", async ({
  page,
}, testInfo) => {
  await freshAdmin(page, testInfo, "response-empty");
  await page.goto("/admin/usage?tab=response-times");
  await expect(
    page
      .getByRole("navigation", { name: "사용량 탭" })
      .getByRole("link", { name: "응답 시간", exact: true }),
  ).toHaveAttribute("aria-current", "page");
  for (const kind of ["DELEGATED", "BROWSER", "TOOL", "CHAT"] as const) {
    await expect(
      kindSection(page, kind).getByText("아직 실행이 없어요", { exact: true }),
    ).toBeVisible();
  }
  await expect(page.getByTestId("response-time-tier")).toHaveValue("");
  // 품질 평가 비교 절도 같은 탭에 있다.
  await expect(
    page.getByRole("heading", { name: "품질 평가 비교" }),
  ).toBeVisible();
  // 옛 날짜별 첫 반응 시간 절은 요약 탭에 더는 없다.
  await page.goto("/admin/usage");
  await expect(page.getByRole("heading", { name: "첫 반응 시간" })).toHaveCount(
    0,
  );
});

test("화면에서 보낸 질문이 끝나면 응답 시간 탭의 그 종류 묶음에 든다", async ({
  page,
}) => {
  const total = async (): Promise<Record<string, number>> => {
    const response = await page.request.get(ROUTE);
    expect(response.ok()).toBeTruthy();
    const body = (await response.json()) as {
      kinds: { kind: string; bundles: { number: number; count: number }[] }[];
    };
    return Object.fromEntries(
      body.kinds.map((kind) => [
        kind.kind,
        // 화면은 최근 묶음 10개만 받는다. 건수를 더하면 새 묶음이 옛 묶음을 밀어낼 때 줄어드므로 끝 묶음의 번호로 센다
        Math.max(
          0,
          ...kind.bundles.map((each) => (each.number - 1) * 20 + each.count),
        ),
      ]),
    );
  };
  const before = await total();
  await page.goto("/");
  await page.getByRole("textbox", { name: "메시지" }).fill("응답 시간 탭 검사");
  await page.getByRole("button", { name: "보내기" }).click();
  const answer = page.getByTestId("assistant-message").last();
  await expect(answer.getByRole("button", { name: "답 복사" })).toBeVisible({
    timeout: 30_000,
  });

  // 답을 저장할 때 묶음에 넣는다. 어느 종류에 들었는지는 서버가 정하므로 늘어난 종류를 찾는다.
  let grown: string | undefined;
  await expect
    .poll(async () => {
      const after = await total();
      grown = Object.keys(after).find(
        (kind) => after[kind] > (before[kind] ?? 0),
      );
      return grown;
    })
    .toBeTruthy();

  await page.goto("/admin/usage?tab=response-times");
  const latest = visibleBundles(page, grown as Kind).first();
  await expect(latest).toBeVisible();
  await expect(latest).toContainText(/[1-9]\d*건/);
});

test("질문 카드의 실제 표시와 서버 응답 시간 기록을 구별한다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  const user = await freshAdmin(page, testInfo, "response-card");
  const created = await page.request.post("/api/agents", {
    data: { name: "응답 시간 검사 비서" },
  });
  expect(created.status()).toBe(201);
  const agent = (await created.json()) as { code: string };
  let paused = 0;
  try {
    await usePrimary(user.email, agent.code);
    const readBundles = async () => {
      const response = await page.request.get(ROUTE);
      expect(response.ok()).toBeTruthy();
      const body = (await response.json()) as {
        kinds: {
          kind: Kind;
          bundles: {
            number: number;
            count: number;
            failed: number;
            cancelled: number;
            firstDisplay: ReturnType<typeof metric>;
            firstAnswer: ReturnType<typeof metric>;
            completed: ReturnType<typeof metric>;
          }[];
        }[];
      };
      return body.kinds.flatMap(({ kind, bundles }) =>
        bundles.map((entry) => ({ kind, ...entry })),
      );
    };
    expect(await readBundles()).toEqual([]);

    const input = `질문 카드 응답 시간 검사 ${user.email}`;
    const question = "어느 색으로 할까요?";
    const first = `<ask>\n<question header="색">${question}</question>\n`;
    const rest = "<option>파랑</option>\n</ask>";
    const answerText = "원하는 색을 골라 주세요.";
    const last = `\n\n${answerText}`;
    await script(input, first + rest + last, [
      { event: "message.delta", delta: first },
      { event: SCRIPT_PAUSE_EVENT },
      { event: "message.delta", delta: rest },
      { event: SCRIPT_PAUSE_EVENT },
      { event: "message.delta", delta: last },
      { event: SCRIPT_PAUSE_EVENT },
    ]);

    await page.goto("/");
    await expect(page).toHaveURL(CONVERSATION_URL);
    const composer = page.getByRole("textbox", { name: "메시지" });
    await expect(composer).toBeEnabled();
    await composer.fill(input);
    paused = 3;
    await page.getByRole("button", { name: "보내기", exact: true }).click();
    const row = page.getByTestId("assistant-message").last();
    // 첫 서버 글 조각은 닫히지 않은 카드라 보이는 답이 아니다.
    await expect(row).toHaveAttribute("data-live-answer", "");
    await expect(row.getByTestId("waiting-indicator")).toBeVisible();
    await expect(row.getByTestId("ask-card")).toHaveCount(0);
    await expect(row.getByText(question, { exact: true })).toHaveCount(0);
    await expect(row.getByText(answerText, { exact: true })).toHaveCount(0);

    await hermes.releaseLongActivity();
    paused -= 1;
    await expect(row.getByTestId("ask-card").getByText(question)).toBeVisible();
    await expect(row.getByTestId("ask-card").getByText("파랑")).toBeVisible();
    await expect(page.getByTestId("waiting-indicator")).toHaveCount(0);
    await expect(row.getByText(answerText, { exact: true })).toHaveCount(0);
    await expect(row).toHaveAttribute("data-live-answer", "");

    await hermes.releaseLongActivity();
    paused -= 1;
    await expect(row.getByText(answerText, { exact: true })).toBeVisible();
    await expect(row.getByTestId("ask-card")).toBeVisible();
    await expect(row).toHaveAttribute("data-live-answer", "");

    await hermes.releaseLongActivity();
    paused -= 1;
    await expect(row.getByRole("button", { name: "답 복사" })).toBeVisible({
      timeout: 30_000,
    });
    // 서버는 DOM 표시 시각이 아니라 첫 전달 조각의 시각을 기록한다.
    // 벽시계 간격을 단정하지 않고 분리된 세 기록이 한 성공 실행에 있는지만 본다.
    await expect.poll(async () => (await readBundles()).length).toBe(1);
    const [record] = await readBundles();
    expect(record.kind).toBe("CHAT");
    expect(record.count).toBe(1);
    expect(record.failed).toBe(0);
    expect(record.cancelled).toBe(0);
    for (const value of [
      record.firstDisplay,
      record.firstAnswer,
      record.completed,
    ]) {
      expect(value.count).toBe(1);
      expect(value.medianMs).not.toBeNull();
      expect(value.medianMs!).toBeGreaterThanOrEqual(0);
      expect(value.p90Ms).toBe(value.medianMs);
    }
    expect(record.firstDisplay.medianMs!).toBeLessThanOrEqual(
      record.completed.medianMs!,
    );
    expect(record.firstAnswer.medianMs!).toBeLessThanOrEqual(
      record.completed.medianMs!,
    );
    await page.goto("/admin/usage?tab=response-times");
    await expect(visibleBundles(page, "CHAT")).toHaveCount(1);
    await expect(visibleBundles(page, "CHAT").first()).toContainText("1건");
  } finally {
    for (; paused > 0; paused -= 1) await hermes.releaseLongActivity();
    await clearPrimary(user.email);
    const removed = await page.request.delete(`/api/agents/${agent.code}`);
    expect(removed.status()).toBe(204);
  }
});

test("단계를 고르면 그 단계로 다시 읽고 종류마다 더 보기가 앞 묶음을 붙이며 단계를 바꾸면 커서가 처음으로 돈다", async ({
  page,
}, testInfo) => {
  await freshAdmin(page, testInfo, "response-paging");
  await page.goto("/admin/usage?tab=response-times");
  const tier = await firstTier(page);
  const tiers = [tier];
  const asked: URLSearchParams[] = [];
  await page.route(
    (url) => url.pathname === ROUTE,
    async (route: Route) => {
      const params = new URL(route.request().url()).searchParams;
      asked.push(params);
      const chosen = params.get("tier");
      if (params.get("kind") === "CHAT") {
        // 앞 묶음 둘이다. 붙인 뒤에는 더 앞이 없다.
        return route.fulfill({
          json: view(
            chosen,
            [kindView("CHAT", [bundle(2), bundle(1)], null)],
            tiers,
          ),
        });
      }
      const newest = Array.from({ length: 10 }, (_, index) =>
        bundle(12 - index),
      );
      return route.fulfill({
        json: view(
          chosen,
          [kindView("CHAT", newest, 3), kindView("DELEGATED", [], null, 2)],
          tiers,
        ),
      });
    },
  );

  await page.getByTestId("response-time-tier").selectOption(tier.tier);
  await expect(visibleBundles(page, "CHAT")).toHaveCount(10);
  expect(asked.at(-1)?.get("tier")).toBe(tier.tier);
  expect(asked.at(-1)?.has("before")).toBe(false);
  // 묶음 줄의 맨 앞 값은 첫 표시다.
  await expect(visibleBundles(page, "CHAT").first()).toContainText(
    "4.6초 / 24.9초",
  );
  await expect(kindSection(page, "DELEGATED")).toContainText("결과 대기 2건");
  await expect(
    kindSection(page, "BROWSER").getByText("아직 실행이 없어요", {
      exact: true,
    }),
  ).toBeVisible();

  await kindSection(page, "CHAT")
    .getByRole("button", { name: "더 보기" })
    .click();
  await expect(visibleBundles(page, "CHAT")).toHaveCount(12);
  const more = asked.at(-1)!;
  expect(more.get("kind")).toBe("CHAT");
  expect(more.get("before")).toBe("3");
  // 고른 단계를 함께 보내야 같은 번호 체계의 앞 묶음이 붙는다.
  expect(more.get("tier")).toBe(tier.tier);
  await expect(
    kindSection(page, "CHAT").getByRole("button", { name: "더 보기" }),
  ).toHaveCount(0);

  // 모든 단계로 돌아가면 네 종류를 다시 읽어 더 보기가 처음 상태로 돌아온다.
  await page.getByTestId("response-time-tier").selectOption("");
  await expect(visibleBundles(page, "CHAT")).toHaveCount(10);
  expect(asked.at(-1)?.has("tier")).toBe(false);
  expect(asked.at(-1)?.has("before")).toBe(false);
  await expect(
    kindSection(page, "CHAT").getByRole("button", { name: "더 보기" }),
  ).toBeVisible();
});

test("단계를 바꾸는 사이 늦게 온 더 보기 응답은 새 단계의 묶음에 섞이지 않는다", async ({
  page,
}, testInfo) => {
  await freshAdmin(page, testInfo, "response-stale");
  await page.goto("/admin/usage?tab=response-times");
  const tier = await firstTier(page);
  let releaseMore: () => void = () => {};
  const moreHeld = new Promise<void>((resolve) => {
    releaseMore = resolve;
  });
  let moreArrived: () => void = () => {};
  const moreAsked = new Promise<void>((resolve) => {
    moreArrived = resolve;
  });
  await page.route(
    (url) => url.pathname === ROUTE,
    async (route: Route) => {
      const params = new URL(route.request().url()).searchParams;
      const chosen = params.get("tier");
      if (params.get("kind") === "CHAT") {
        moreArrived();
        await moreHeld;
        return route.fulfill({
          json: view(
            chosen,
            [kindView("CHAT", [bundle(2), bundle(1)], null)],
            [tier],
          ),
        });
      }
      return chosen === null
        ? route.fulfill({
            json: view(null, [kindView("CHAT", [bundle(50)], null)], [tier]),
          })
        : route.fulfill({
            json: view(
              chosen,
              [kindView("CHAT", [bundle(4), bundle(3)], 3)],
              [tier],
            ),
          });
    },
  );

  await page.getByTestId("response-time-tier").selectOption(tier.tier);
  await expect(visibleBundles(page, "CHAT")).toHaveCount(2);
  await kindSection(page, "CHAT")
    .getByRole("button", { name: "더 보기" })
    .click();
  await moreAsked;
  await page.getByTestId("response-time-tier").selectOption("");
  await expect(visibleBundles(page, "CHAT")).toHaveCount(1);
  releaseMore();
  // 늦은 응답이 처리된 뒤에도 새 단계의 묶음 하나만 남는다. 번호 2 와 1 이 붙지 않았는지 본다.
  await expect(
    page.locator('[data-testid="response-time-bundle"][data-number="2"]'),
  ).toHaveCount(0);
  await expect(visibleBundles(page, "CHAT")).toHaveCount(1);
  await expect(page.getByTestId("response-time-tier")).toHaveValue("");
});

test("묶음 줄은 실패와 취소 수, 앞 turn 대기, 비어 있는 캐시 비율과 왕복 기록 없음 수를 0 과 구분해 보인다", async ({
  page,
}, testInfo) => {
  await freshAdmin(page, testInfo, "response-values");
  await page.goto("/admin/usage?tab=response-times");
  const tier = await firstTier(page);
  await page.route(
    (url) => url.pathname === ROUTE,
    (route: Route) =>
      route.fulfill({
        json: view(
          tier.tier,
          [
            kindView("TOOL", [
              bundle(2, {
                failed: 1,
                cancelled: 2,
                completed: metric(null),
                waitCount: 2,
                waitMedianMs: 18_000,
                roundTrips: {
                  perRunMedian: null,
                  durationMedianMs: null,
                  cacheReadRatio: null,
                  missingRuns: 20,
                  cacheUnknownCalls: 4,
                },
              }),
              bundle(1, {
                roundTrips: {
                  perRunMedian: 2,
                  durationMedianMs: 3_000,
                  cacheReadRatio: 0,
                  missingRuns: 0,
                  cacheUnknownCalls: 0,
                },
              }),
            ]),
          ],
          [tier],
        ),
      }),
  );
  await page.getByTestId("response-time-tier").selectOption(tier.tier);
  const rows = visibleBundles(page, "TOOL");
  await expect(rows).toHaveCount(2);
  const missing = rows.nth(0);
  await expect(missing).toContainText("실패 1건");
  await expect(missing).toContainText("취소 2건");
  await expect(missing).toContainText("앞 turn 대기 2건, 18.0초");
  await expect(missing).toContainText("캐시 읽기 -");
  await expect(missing).toContainText("캐시 값 없음 4건");
  await expect(missing).toContainText("왕복 기록 없음 20건");
  // 캐시를 읽지 않은 것이 확인된 묶음은 빈 칸이 아니라 0% 다.
  await expect(rows.nth(1)).toContainText("캐시 읽기 0%");
  await expect(rows.nth(1)).not.toContainText("왕복 기록 없음");
});

test("단계를 바꾼 조회가 실패하면 탭 안에만 실패 문구가 보이고 앞의 묶음과 단계는 그대로다", async ({
  page,
}, testInfo) => {
  await freshAdmin(page, testInfo, "response-failure");
  await page.goto("/admin/usage?tab=response-times");
  const tier = await firstTier(page);
  await page.route(
    (url) => url.pathname === ROUTE,
    (route: Route) =>
      route.fulfill({
        status: 500,
        json: { code: "INTERNAL", message: "실패" },
      }),
  );
  await page.getByTestId("response-time-tier").selectOption(tier.tier);
  const tab = page.getByRole("region", { name: "응답 시간" });
  await expect(tab.getByRole("alert")).toHaveText(
    "응답 시간을 불러오지 못했어요.",
  );
  await expect(page.getByTestId("response-time-tier")).toHaveValue("");
  await expect(
    kindSection(page, "CHAT").getByText("아직 실행이 없어요", { exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("navigation", { name: "사용량 탭" }),
  ).toBeVisible();
  await expect(
    page.getByRole("heading", { name: "품질 평가 비교" }),
  ).toBeVisible();
});

test("다른 품질 묶음을 고르면 그 묶음의 평가끼리 한 줄씩 비교하고 모델을 고정한 평가는 모델을 보인다", async ({
  page,
}, testInfo) => {
  await freshAdmin(page, testInfo, "response-eval");
  await page.goto("/admin/usage?tab=response-times");
  const select = page.getByTestId("eval-response-time-bundle");
  const second = select.locator("option").nth(1);
  await expect(second, "평가 묶음이 둘 이상 있어야 한다").toBeAttached();
  const bundleId = (await second.getAttribute("value"))!;
  let askedBundle: string | null = null;
  await page.route(
    (url) =>
      /^\/api\/admin\/quality\/eval-bundles\/[^/]+\/response-times$/.test(
        url.pathname,
      ),
    (route: Route) => {
      askedBundle = decodeURIComponent(
        new URL(route.request().url()).pathname.split("/")[5],
      );
      return route.fulfill({
        json: [
          {
            publicId: "00000000-0000-4000-8000-000000000002",
            startedAt: "2026-12-08T01:00:00Z",
            tier: null,
            model: "example-fixed-model",
            firstDisplayMedianMs: 3_200,
            firstAnswerMedianMs: 5_400,
            completedMedianMs: 8_800,
            measuredItems: 4,
          },
          {
            publicId: "00000000-0000-4000-8000-000000000001",
            startedAt: "2026-12-07T01:00:00Z",
            tier: "HIGH",
            model: null,
            firstDisplayMedianMs: 4_100,
            firstAnswerMedianMs: null,
            completedMedianMs: null,
            measuredItems: 3,
          },
        ],
      });
    },
  );
  await select.selectOption(bundleId);
  const rows = page.getByTestId("eval-response-time").filter({ visible: true });
  await expect(rows).toHaveCount(2);
  await expect(select).toHaveValue(bundleId);
  expect(askedBundle).toBe(bundleId);
  await expect(rows.nth(0)).toContainText("example-fixed-model");
  await expect(rows.nth(0)).toContainText("3.2초");
  await expect(rows.nth(0)).toContainText("4개");
  await expect(rows.nth(1)).toContainText("High");
  await expect(rows.nth(1)).toContainText("4.1초");
  await expect(rows.nth(1)).toContainText("3개");
});

test("다른 품질 묶음을 읽는 동안과 읽지 못했을 때는 앞 묶음의 선택과 줄을 그대로 둔다 @both", async ({
  page,
}, testInfo) => {
  await freshAdmin(page, testInfo, "response-eval-hold");
  await page.goto("/admin/usage?tab=response-times");
  const section = page.getByTestId("eval-response-times");
  const select = page.getByTestId("eval-response-time-bundle");
  const second = select.locator("option").nth(1);
  await expect(second, "평가 묶음이 둘 이상 있어야 한다").toBeAttached();
  const firstId = await select.inputValue();
  const secondId = (await second.getAttribute("value"))!;
  // 첫 묶음의 줄은 서버가 그린 실제 값이다. 바뀌지 않았는지 보려고 글을 적어 둔다.
  const before = await section
    .locator("table:visible, div.grid:visible, [data-testid] p:visible")
    .allInnerTexts();
  let release: () => void = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  let arrived: () => void = () => {};
  const asked = new Promise<void>((resolve) => {
    arrived = resolve;
  });
  await page.route(
    (url) =>
      /^\/api\/admin\/quality\/eval-bundles\/[^/]+\/response-times$/.test(
        url.pathname,
      ),
    async (route: Route) => {
      arrived();
      await held;
      return route.fulfill({
        status: 500,
        json: { code: "INTERNAL", message: "실패" },
      });
    },
  );
  const heightBefore = (await section.boundingBox())!.height;
  await select.selectOption(secondId);
  await asked;
  await expect(section.getByRole("status")).toHaveText("불러오는 중…");
  // 불러오는 중 표시가 생겨도 절의 높이가 그대로여야 아래 표가 밀리지 않는다(rule-61).
  expect((await section.boundingBox())!.height).toBe(heightBefore);
  await expect(select).toHaveValue(firstId);
  expect(
    await section
      .locator("table:visible, div.grid:visible, [data-testid] p:visible")
      .allInnerTexts(),
  ).toEqual(before);
  release();
  await expect(section.getByRole("alert")).toHaveText(
    "평가 비교를 불러오지 못했어요.",
  );
  await expect(section.getByRole("status")).toHaveText("");
  await expect(select).toHaveValue(firstId);
  expect(
    await section
      .locator("table:visible, div.grid:visible, [data-testid] p:visible")
      .allInnerTexts(),
  ).toEqual(before);
});

test("MEMBER 역할은 응답 시간과 평가 비교의 서버 라우트를 받지 못한다 @both", async ({
  context,
  page,
}) => {
  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });
  const times = await page.request.get(ROUTE);
  expect(times.status()).toBe(403);
  const evals = await page.request.get(
    "/api/admin/quality/eval-bundles/answer-quality/response-times",
  );
  expect(evals.status()).toBe(403);
});
