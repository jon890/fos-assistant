import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import {
  clickAndWaitForResponse,
  expectNoOverlap,
  narrowDesktop,
  openAdminScreen,
} from "./helpers.ts";

/**
 * 품질의 「실행 기록」, 「배포 뒤 확인」, 「운영 지표」 탭이다. 확인 기록과 평가 사용자 상태는 대역으로 답한다.
 *
 * <p>실제 확인은 기능마다 수 분이 걸려 브라우저 검사에서 돌리지 않는다. 상태 전이와 판정은 backend 통합 테스트와 e2e 가 본다.
 */

const FAILED_CHECK = {
  publicId: "0195f1aa-0000-7000-8000-000000000001",
  trigger: "PIPELINE",
  status: "FAILED",
  startedAt: "2026-11-21T01:00:00Z",
  finishedAt: "2026-11-21T01:05:00Z",
  elapsedMs: 300_000,
  itemCount: 2,
  modelCallCount: 3,
  results: [
    {
      feature: "SEARCH",
      status: "FAILED",
      reasonCode: "NO_SOURCES",
      elapsedMs: 61_000,
      conversationPublicId: "0195f1aa-0000-7000-8000-0000000000c1",
      executionIds: [41],
    },
    {
      feature: "MEMORY_READ",
      status: "PASSED",
      reasonCode: null,
      elapsedMs: 12_000,
      conversationPublicId: null,
      executionIds: [],
    },
  ],
  environmentError: false,
};

const OLD_CHECK = {
  ...FAILED_CHECK,
  publicId: "0195f1aa-0000-7000-8000-000000000000",
  trigger: "ADMIN",
  startedAt: "2026-10-01T01:00:00Z",
  results: [
    {
      feature: "IMAGE",
      status: "TIMED_OUT",
      reasonCode: "TIMED_OUT",
      elapsedMs: 600_000,
      conversationPublicId: null,
      executionIds: [],
    },
  ],
};

const READY = { ready: true, hermesProfile: "evaluation", missing: [] };

const SHARED_CHECK_MODEL = { category: null, tier: null, unreadable: false };

/** 켠 범주(빈 단계 하나 포함), 끈 범주, 선언에서 빠진 범주다. 고를 수 있는 것은 켜고 선언된 범주의 모델이 있는 단계뿐이다. */
const GROUP_MODEL_TIERS = {
  tiers: [],
  groupDefaultTier: null,
  sharedName: null,
  nameSource: null,
  providersRead: true,
  personal: [
    personalCategory("claude", "Claude", true, [
      ["MEDIUM", "claude-example-medium", "medium"],
      ["HIGH", "claude-example-high", "high"],
      ["PRO", null, null],
    ]),
    personalCategory("other", "꺼 둔 구독", false, [
      ["HIGH", "other-example", null],
    ]),
    {
      ...personalCategory("gone", "선언에서 빠진 구독", true, [
        ["HIGH", "gone-example", null],
      ]),
      declared: false,
    },
  ],
};

function personalCategory(
  id: string,
  categoryName: string,
  enabled: boolean,
  tiers: [string, string | null, string | null][],
) {
  return {
    id,
    categoryName,
    declared: true,
    installable: true,
    enabled,
    tiers: tiers.map(([tier, model, reasoningEffort]) => ({
      tier,
      label: tier,
      provider: model === null ? null : "anthropic",
      model,
      // 이름을 만들지 못한 모델은 비어 온다. 한 단계만 읽기 쉬운 이름을 둔다.
      modelLabel: model === "claude-example-high" ? "Example High" : null,
      reasoningEffort,
    })),
    models: [],
    tokenReaders: [],
  };
}

/** 평가 사용자 상태와 확인 목록을 대역으로 답한다. 함수를 주면 요청마다 그때의 응답을 고른다. */
async function fakeQuality(
  page: Page,
  evaluation: () => unknown,
  checks: unknown[],
  outcomes: unknown = { weeks: 8, connectors: [] },
  guide: unknown = { weeks: [] },
): Promise<void> {
  await page.route("**/api/admin/quality/tool-denials**", (route) =>
    route.fulfill({
      status: 200,
      json: {
        days: 30,
        total: 0,
        reasons: [],
        browser: { total: 0, reasons: [] },
      },
    }),
  );
  await page.route("**/api/admin/quality/task-outcomes**", (route) =>
    route.fulfill({ status: 200, json: outcomes }),
  );
  // null 이면 대역을 두지 않아 서버 라우트가 테스트용 Control Plane 에 묻는다.
  if (guide !== null) {
    await page.route("**/api/admin/quality/browser-guide**", (route) =>
      route.fulfill({ status: 200, json: guide }),
    );
  }
  await page.route("**/api/admin/quality/evaluation-user", (route) =>
    route.request().method() === "GET"
      ? route.fulfill({ status: 200, json: evaluation() })
      : route.fallback(),
  );
  await page.route("**/api/admin/quality/checks", (route) =>
    route.request().method() === "GET"
      ? route.fulfill({
          status: 200,
          json: { items: checks, nextCursor: null },
        })
      : route.fallback(),
  );
  await page.route("**/api/admin/quality/check-model", (route) =>
    route.request().method() === "GET"
      ? route.fulfill({ status: 200, json: SHARED_CHECK_MODEL })
      : route.fallback(),
  );
  await page.route("**/api/admin/model-tiers", (route) =>
    route.fulfill({ status: 200, json: GROUP_MODEL_TIERS }),
  );
}

/** 확인 결과의 까닭 코드와 화면에 보일 글이다. 모르는 코드는 그대로 보인다. */
const REASONS = [
  ["MODEL_CREDENTIAL_MISSING", "평가 사용자에게 그 구독의 토큰이 없어요"],
  ["MODEL_CREDENTIAL_REJECTED", "구독 토큰이 거절됐거나 만료됐어요"],
  ["MODEL_QUOTA_EXHAUSTED", "모델 사용 한도가 찼어요"],
  ["MODEL_UNAVAILABLE", "정한 모델을 쓸 수 없어요"],
  ["MODEL_MISMATCH", "정한 모델이 아닌 모델로 돈 실행이 있어요"],
  ["IMAGE_QUOTA_EXHAUSTED", "그림 서비스의 사용 한도가 찼어요"],
  ["IMAGE_USES_OTHER_PROVIDER", "구독으로는 그림을 만들 수 없어"],
  ["SOME_NEW_CODE", "SOME_NEW_CODE"],
];

test("품질의 「배포 뒤 확인」 탭은 확인 기록을 최근 순으로 보이고 실패, 환경 오류, 건너뜀과 기능마다의 까닭, 실행 트리 링크를 보인다 @both", async ({
  page,
}, testInfo) => {
  const check = (index: number, results: unknown[], extra = {}) => ({
    ...FAILED_CHECK,
    publicId: `0195f1aa-0000-7000-8000-00000000001${index}`,
    results,
    ...extra,
  });
  const result = (feature: string, status: string, reasonCode: string) => ({
    feature,
    status,
    reasonCode,
    elapsedMs: 30_000,
    conversationPublicId: null,
    executionIds: [],
  });
  const environment = check(
    1,
    [result("TOOL_DISCOVERY", "FAILED", "ENVIRONMENT")],
    { environmentError: true },
  );
  const skipped = check(
    2,
    [
      FAILED_CHECK.results[1],
      result("IMAGE", "SKIPPED", "IMAGE_USES_OTHER_PROVIDER"),
    ],
    { status: "PASSED" },
  );
  const mixed = check(3, [
    result("MEMORY_READ", "FAILED", "FACT_MISSING"),
    result("TOOL_DISCOVERY", "FAILED", "ENVIRONMENT"),
  ]);
  const reasoned = check(
    4,
    REASONS.map(([reasonCode], index) => ({
      ...result(`FEATURE_${index}`, "FAILED", reasonCode),
      servedModels:
        reasonCode === "MODEL_MISMATCH"
          ? [
              {
                provider: "anthropic",
                model: "claude-example-other",
                reasoningEffort: "low",
              },
            ]
          : [],
    })),
  );
  await fakeQuality(page, () => READY, [
    FAILED_CHECK,
    OLD_CHECK,
    environment,
    skipped,
    mixed,
    reasoned,
  ]);
  await page.goto("/admin/people");

  await openAdminScreen(page, testInfo, "품질", "배포 뒤 확인");
  await expect(page).toHaveURL(/\/admin\/quality\/deploy-checks$/);
  await expect(page).toHaveTitle(/품질/);
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(
    "배포 뒤 확인",
  );

  const checks = page.getByTestId("quality-check");
  await expect(checks).toHaveCount(6);
  const failed = checks.nth(0);
  await expect(failed.getByText("실패", { exact: true })).toBeVisible();
  await expect(failed.getByText("배포")).toBeVisible();
  const features = failed.getByTestId("quality-feature");
  await expect(features.nth(0)).toContainText("검색과 출처");
  await expect(features.nth(0)).toContainText("답에 출처 링크가 없어요");
  await expect(
    features.nth(0).getByRole("link", { name: "실행 #41" }),
  ).toHaveAttribute("href", "/admin/quality/deploy-checks/executions/41");
  await expect(features.nth(1)).toContainText("기억 읽기");
  await expect(features.nth(1).getByRole("link")).toHaveCount(0);
  // 30일이 지나 링크를 비운 실패 줄은 실행 링크를 그리지 않는다.
  await expect(
    checks.nth(1).getByTestId("quality-feature").getByRole("link"),
  ).toHaveCount(0);

  await test.step("Control Plane 연결이 끊긴 확인은 「실패」 대신 「환경 오류」 다", async () => {
    const row = checks.nth(2);
    await expect(row.getByText("환경 오류", { exact: true })).toBeVisible();
    await expect(row.getByText("실패", { exact: true })).toHaveCount(0);
    const feature = row.getByTestId("quality-feature");
    await expect(feature).toContainText("도구 찾기");
    await expect(feature).toContainText(
      "평가 비서의 Control Plane 연결이 없었어요",
    );
  });

  await test.step("건너뛴 기능이 있어도 나머지가 통과한 확인은 「통과」 이고 그 기능은 실패 색이 아닌 「건너뜀」 이다", async () => {
    const row = checks.nth(3);
    await expect(row.getByText("실패", { exact: true })).toHaveCount(0);
    await row.locator("summary").click();
    const image = row.getByTestId("quality-feature").nth(1);
    await expect(image).toContainText("그림 만들기 · 건너뜀");
    await expect(image.getByText("건너뜀")).toHaveClass(
      /text-muted-foreground/,
    );
  });

  await test.step("규칙 미달과 환경 오류가 섞이면 「실패(일부 환경 오류)」 로 보여 진짜 실패를 가리지 않는다", async () => {
    const row = checks.nth(4);
    await expect(
      row.getByText("실패(일부 환경 오류)", { exact: true }),
    ).toBeVisible();
    await expect(row.getByText("환경 오류", { exact: true })).toHaveCount(0);
    await expect(row.getByTestId("quality-feature").nth(0)).toContainText(
      "미리 넣은 기억이 답에 없어요",
    );
  });

  await test.step("까닭 코드는 한국어로, 모르는 코드는 그대로 보이고 실제로 돈 모델을 보인다", async () => {
    const features = checks.nth(5).getByTestId("quality-feature");
    await expect(features).toHaveCount(REASONS.length);
    for (const [index, [, text]] of REASONS.entries()) {
      await expect(features.nth(index)).toContainText(text);
    }
    await expect(features.nth(4)).toContainText(
      "실제로 돈 모델: claude-example-other · low",
    );
    await expect(features.nth(0)).not.toContainText("실제로 돈 모델");
  });
});

test("맡긴 일 칸과 공통 요령 칸은 주마다 일 수, 비율, 판정 못 한 수와 바뀐 날을 보이고 분모가 없는 주는 「-」 로 보인다 @both", async ({
  page,
}) => {
  const week = {
    tasks: 0,
    oneShot: 0,
    retried: 0,
    handedOff: 0,
    failed: 0,
    abandoned: 0,
    undecided: 0,
  };
  await fakeQuality(
    page,
    () => READY,
    [FAILED_CHECK],
    {
      weeks: 2,
      connectors: [
        {
          connector: "naver-shopping",
          title: "네이버 쇼핑",
          version: 1,
          pending: 3,
          weeks: [
            {
              ...week,
              weekStart: "2026-11-30",
              tasks: 5,
              oneShot: 2,
              failed: 2,
              abandoned: 1,
              oneShotRate: 0.5,
              tokensPerTask: 12345,
              playbookVersions: ["deadbeef"],
              playbookChangeDates: ["2026-12-01"],
            },
            {
              ...week,
              weekStart: "2026-11-23",
              tasks: 1,
              abandoned: 1,
              oneShotRate: null,
              tokensPerTask: 800,
            },
          ],
        },
      ],
    },
    {
      weeks: [
        {
          weekStart: "2026-12-07",
          runs: 4,
          readFirst: 3,
          undecided: 1,
          rate: 0.75,
          guideChangeDates: ["2026-12-08"],
        },
        {
          weekStart: "2026-11-30",
          runs: 0,
          readFirst: 0,
          undecided: 2,
          rate: null,
          guideChangeDates: [],
        },
      ],
    },
  );
  await page.goto("/admin/quality/operations");

  await test.step("플러그인마다 주별 일 수, 한 번에 끝난 비율, 일당 token, 판정 대기 수를 보인다", async () => {
    const section = page.getByRole("region", {
      name: "맡긴 일이 한 번에 끝난 비율",
    });
    await expect(section.getByText("공용 파일 변경 2026-12-01")).toBeVisible();
    const connector = section.getByTestId("task-outcome-connector");
    await expect(
      connector.getByRole("heading", { name: "네이버 쇼핑" }),
    ).toBeVisible();
    await expect(connector).toContainText("판정 대기 3건");
    const weeks = connector.getByTestId("task-outcome-week");
    await expect(weeks).toHaveCount(2);
    await expect(weeks.nth(0)).toContainText("2026-11-30 주");
    await expect(weeks.nth(0)).toContainText("50%");
    await expect(weeks.nth(0)).toContainText("12,345");
    await expect(weeks.nth(0)).toContainText("작업 지식 deadbeef");
    await expect(weeks.nth(1)).not.toContainText("작업 지식");
    await expect(
      weeks.nth(1).getByRole("cell", { name: "-", exact: true }),
    ).toBeVisible();
  });

  await test.step("공통 요령은 주별 실행 수, 먼저 읽은 비율, 판정 못 한 실행 수를 보인다", async () => {
    const section = page.getByRole("region", {
      name: "브라우저 일에서 공통 요령을 먼저 읽은 비율",
    });
    const weeks = section.getByTestId("browser-guide-week");
    await expect(weeks).toHaveCount(2);
    await expect(weeks.nth(0)).toContainText("2026-12-07 주");
    await expect(weeks.nth(0)).toContainText("공통 요령 변경 2026-12-08");
    // 열 순서는 주, 실행 수, 먼저 읽음, 판정 못 함이다. 값이 다른 열에 들어가면 여기서 깨진다.
    const first = weeks.nth(0).getByRole("cell");
    await expect(first.nth(1)).toHaveText("4");
    await expect(first.nth(2)).toHaveText("75%");
    await expect(first.nth(3)).toHaveText("1");
    await expect(weeks.nth(1)).not.toContainText("공통 요령 변경");
    const second = weeks.nth(1).getByRole("cell");
    await expect(second.nth(1)).toHaveText("0");
    await expect(second.nth(2)).toHaveText("-");
    await expect(second.nth(3)).toHaveText("2");
  });
});

test("맡긴 일과 공통 요령은 값이 없으면 빈 안내를 보이고, 공통 요령을 읽지 못해도 나머지 칸은 보이며 「다시 읽기」 로 다시 불러온다", async ({
  page,
}) => {
  const section = page.getByRole("region", {
    name: "브라우저 일에서 공통 요령을 먼저 읽은 비율",
  });

  await test.step("맡긴 일 칸은 빈 안내를, 공통 요령 칸은 Control Plane 의 주별 값을 보인다", async () => {
    await fakeQuality(page, () => READY, [], undefined, null);
    const guide = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/admin/quality/browser-guide",
    );
    await page.goto("/admin/quality/operations");

    const response = await guide;
    expect(
      response.status(),
      "서버 라우트가 Control Plane 의 응답을 그대로 넘긴다",
    ).toBe(200);
    const body = (await response.json()) as { weeks: { weekStart: string }[] };
    expect(body.weeks, "기본 8주를 최근 주부터 낸다").toHaveLength(8);
    await expect(
      section
        .getByText("아직 화면 도구를 쓴 실행이 없어요")
        .or(section.getByTestId("browser-guide-week").first()),
    ).toBeVisible();
    await expect(
      section.getByText("공통 요령 읽은 비율을 불러오지 못했어요"),
    ).toHaveCount(0);
    await expect(page.getByText("아직 판정한 일이 없어요")).toBeVisible();
  });

  await test.step("화면 도구를 쓴 실행이 없는 주만 있으면 빈 안내를 보인다", async () => {
    const empty = {
      weeks: [
        {
          weekStart: "2026-12-07",
          runs: 0,
          readFirst: 0,
          undecided: 0,
          rate: null,
          guideChangeDates: ["2026-12-08"],
        },
      ],
    };
    await fakeQuality(page, () => READY, [], undefined, empty);
    await page.goto("/admin/quality/operations");
    await expect(
      section.getByText("아직 화면 도구를 쓴 실행이 없어요"),
    ).toBeVisible();
  });

  await test.step("읽지 못하면 알리고 「다시 읽기」 로 표를 다시 불러온다", async () => {
    let calls = 0;
    await page.route("**/api/admin/quality/browser-guide**", (route) => {
      calls += 1;
      return calls === 1
        ? route.fulfill({ status: 500, json: {} })
        : route.fulfill({
            status: 200,
            json: {
              weeks: [
                {
                  weekStart: "2026-12-07",
                  runs: 2,
                  readFirst: 1,
                  undecided: 0,
                  rate: 0.5,
                  guideChangeDates: [],
                },
              ],
            },
          });
    });
    await page.reload();
    await expect(
      section.getByText("공통 요령 읽은 비율을 불러오지 못했어요"),
    ).toBeVisible();
    await section.getByRole("button", { name: "다시 읽기" }).click();
    await expect(section.getByTestId("browser-guide-week")).toContainText(
      "50%",
    );
  });
});

test("서버가 막은 플러그인 도구와 화면 도구를 이유별로 많은 것부터 보이고, 모르는 이유와 빈 값, 읽기 실패도 알린다", async ({
  page,
}) => {
  await fakeQuality(page, () => READY, []);
  const denials = "**/api/admin/quality/tool-denials**";
  const section = page.getByRole("region", {
    name: "서버가 막은 플러그인 도구",
  });
  const screenSection = page.getByRole("region", {
    name: "서버가 막은 화면 도구",
  });

  await test.step("Control Plane 의 값을 서버 라우트가 그대로 넘긴다", async () => {
    await page.unroute(denials);
    const read = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/admin/quality/tool-denials",
    );
    await page.goto("/admin/quality/operations");
    const response = await read;
    expect(response.status()).toBe(200);
    expect(await response.json()).toMatchObject({
      days: 30,
      browser: { total: 0, reasons: [] },
    });
  });

  await test.step("이유마다 횟수와 도구를 서버가 준 차례로 보이고, 모르는 이유는 코드를 함께 적는다", async () => {
    await page.route(denials, (route) =>
      route.fulfill({
        status: 200,
        json: {
          days: 30,
          total: 1236,
          reasons: [
            {
              reason: "READ_ONLY_RUN",
              count: 1234,
              tools: [
                {
                  connector: "example",
                  title: "예시 플러그인",
                  tool: "write_note",
                  count: 1230,
                },
                {
                  connector: "example",
                  title: "예시 플러그인",
                  tool: "send_note",
                  count: 4,
                },
              ],
            },
            {
              reason: "NEW_REASON",
              count: 2,
              tools: [
                { connector: "other", title: "other", tool: "read", count: 2 },
              ],
            },
          ],
          browser: {
            total: 1503,
            reasons: [
              {
                reason: "payment_screen:payment_area:secret,keypad",
                count: 1500,
                tools: [
                  { tool: "browser_page_act", count: 1400 },
                  { tool: "browser_page_click", count: 100 },
                ],
              },
              {
                reason: "new_screen:rule",
                count: 3,
                tools: [{ tool: "browser_open", count: 3 }],
              },
            ],
          },
        },
      }),
    );
    await page.reload();
    const reasons = section.getByTestId("tool-denial-reason");
    await expect(reasons).toHaveCount(2);
    await expect(
      reasons.nth(0).getByRole("heading", {
        name: "살펴보기나 예약 작업처럼 읽기만 하는 실행이라 막았어요",
      }),
    ).toBeVisible();
    await expect(reasons.nth(0)).toContainText("1,234번");
    const cells = reasons
      .nth(0)
      .getByTestId("tool-denial-tool")
      .nth(0)
      .getByRole("cell");
    await expect(cells).toHaveText(["예시 플러그인", "write_note", "1,230"]);
    await expect(
      reasons.nth(1).getByRole("heading", {
        name: "아직 설명이 없는 이유예요 (NEW_REASON)",
      }),
    ).toBeVisible();

    const screenReasons = screenSection.getByTestId("browser-denial-reason");
    await expect(screenReasons).toHaveCount(2);
    await expect(
      screenReasons.nth(0).getByRole("heading", {
        name: "결제 화면이라 누르거나 조작하지 않았어요",
      }),
    ).toBeVisible();
    await expect(screenReasons.nth(0)).toContainText("1,500번");
    await expect(screenReasons.nth(0)).toContainText(
      "payment_screen:payment_area:secret,keypad",
    );
    await expect(
      screenReasons
        .nth(0)
        .getByTestId("browser-denial-tool")
        .nth(0)
        .getByRole("cell"),
    ).toHaveText(["browser_page_act", "1,400"]);
    await expect(
      screenReasons.nth(1).getByRole("heading", {
        name: "아직 설명이 없는 이유예요",
      }),
    ).toBeVisible();
    await expect(screenReasons.nth(1)).toContainText("new_screen:rule");
  });

  await test.step("읽지 못하면 알리고 「다시 읽기」 로 다시 불러와 빈 안내를 보인다", async () => {
    let calls = 0;
    await page.route(denials, (route) => {
      calls += 1;
      return calls === 1
        ? route.fulfill({ status: 500, json: {} })
        : route.fulfill({
            status: 200,
            json: {
              days: 30,
              total: 0,
              reasons: [],
              browser: { total: 0, reasons: [] },
            },
          });
    });
    await page.reload();
    await expect(
      section.getByText("막은 도구를 불러오지 못했어요"),
    ).toBeVisible();
    await section.getByRole("button", { name: "다시 읽기" }).click();
    await expect(
      section.getByText("최근 30일 동안 막은 도구가 없어요"),
    ).toBeVisible();
    await expect(
      screenSection.getByText("최근 30일 동안 막은 화면 도구가 없어요"),
    ).toBeVisible();
  });
});

test("도는 확인을 다시 읽다 한 번 실패해도 다음 차례에 다시 읽어 결과를 보이고, 그 사이 다른 확인이 돌면 「다시 확인」 이 알린다", async ({
  page,
}) => {
  await page.clock.install();
  const running = {
    ...FAILED_CHECK,
    status: "RUNNING",
    finishedAt: null,
    elapsedMs: null,
    results: [],
  };
  let reads = 0;
  await page.route("**/api/admin/quality/evaluation-user", (route) =>
    route.fulfill({ status: 200, json: READY }),
  );
  await page.route("**/api/admin/quality/checks", (route) => {
    reads += 1;
    // 처음은 도는 확인, 두 번째 다시 읽기는 500, 세 번째부터 끝난 확인이다.
    if (reads === 1)
      return route.fulfill({
        status: 200,
        json: { items: [running], nextCursor: null },
      });
    if (reads === 2)
      return route.fulfill({
        status: 500,
        json: { code: "INTERNAL_ERROR", message: "x" },
      });
    return route.fulfill({
      status: 200,
      json: { items: [FAILED_CHECK], nextCursor: null },
    });
  });
  await page.goto("/admin/quality/deploy-checks");

  const row = page.getByTestId("quality-check");
  await expect(row.getByText("확인 중", { exact: true })).toBeVisible();
  await page.clock.runFor(10_000);
  await expect.poll(() => reads).toBe(2);
  await expect(row.getByText("확인 중", { exact: true })).toBeVisible();
  await expect(page.getByRole("main").getByRole("alert")).toHaveCount(0);

  await page.clock.runFor(10_000);
  await expect(row.getByText("실패", { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "확인 시작" })).toBeEnabled();

  await test.step("이미 도는 확인이 있으면 「다시 확인」 이 그 사실을 알린다", async () => {
    await page.route(
      `**/api/admin/quality/checks/${FAILED_CHECK.publicId}/retry`,
      (route) =>
        route.fulfill({
          status: 200,
          json: { ...FAILED_CHECK, status: "FAILED" },
        }),
    );

    const retry = page
      .getByTestId("quality-check")
      .getByRole("button", { name: "다시 확인" });
    await clickAndWaitForResponse(
      page,
      retry,
      "POST",
      /\/api\/admin\/quality\/checks\/[^/]+\/retry$/,
    );
    await expect(
      page.getByRole("status").filter({ hasText: "이미 확인이 돌고 있어요" }),
    ).toBeVisible();
  });
});

test("평가 사용자가 없으면 준비 칸만 보이다 준비하면 기록 칸이 나오고, 준비가 덜 끝났으면 남은 일을 안내한다", async ({
  page,
}) => {
  let prepared = false;
  await fakeQuality(
    page,
    () =>
      prepared
        ? READY
        : { ready: false, hermesProfile: null, missing: ["USER"] },
    [],
  );
  let body: unknown = null;
  await page.route("**/api/admin/quality/evaluation-user", (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    body = route.request().postDataJSON();
    prepared = true;
    return route.fulfill({ status: 200, json: READY });
  });
  await page.goto("/admin/quality/runs");

  const panel = page.getByTestId("evaluation-user");
  await expect(panel).toContainText("먼저 평가 사용자를 준비해 주세요");
  await expect(page.getByRole("heading", { name: "평가 기록" })).toHaveCount(0);

  await test.step("「배포 뒤 확인」 탭은 기록 대신 준비하는 탭으로 가는 길을 보인다", async () => {
    await page.goto("/admin/quality/deploy-checks");
    await expect(page.getByText("평가 사용자가 아직 없어요")).toBeVisible();
    await expect(page.getByRole("button", { name: "확인 시작" })).toHaveCount(
      0,
    );
    await page.getByRole("link", { name: "실행 기록에서 준비하기" }).click();
    await expect(page).toHaveURL(/\/admin\/quality\/runs$/);
  });

  await panel.getByLabel("Hermes profile").fill("evaluation");
  await clickAndWaitForResponse(
    page,
    panel.getByRole("button", { name: "평가 사용자 준비" }),
    "POST",
    /\/api\/admin\/quality\/evaluation-user$/,
  );

  expect(body).toEqual({ hermesProfile: "evaluation" });
  await expect(page.getByTestId("evaluation-user")).toHaveCount(0);
  await expect(page.getByRole("heading", { name: "평가 기록" })).toBeVisible();

  await test.step("준비가 덜 끝났으면 실행 공간과 커리어 담당 안내를 보이고 기록 칸은 그대로 보인다", async () => {
    await fakeQuality(
      page,
      () => ({
        ready: false,
        hermesProfile: "evaluation",
        missing: ["POLICY_REGISTRATION_REQUIRED", "CAREER_SPECIALIST"],
      }),
      [],
    );
    await page.goto("/admin/quality/runs");

    const panel = page.getByTestId("evaluation-user");
    await expect(panel).toContainText(
      "실행 공간과 사진 정책에 평가 profile 등록이 필요해요",
    );
    await expect(panel).toContainText("커리어 담당 연결이 준비되지 않았어요");
    await expect(
      panel.getByRole("button", { name: "다시 준비" }),
    ).toBeEnabled();
    await expect(
      page.getByRole("heading", { name: "평가 기록" }),
    ).toBeVisible();

    await page.goto("/admin/quality/deploy-checks");
    await expect(page.getByText("준비가 덜 끝났어요")).toBeVisible();
    await expect(page.getByText("아직 확인 기록이 없어요")).toBeVisible();
  });
});

test("요약의 이번 달 사용량 카드는 평가 사용자의 실행을 「평가」 한 줄로 따로 보인다", async ({
  page,
}) => {
  await page.route("**/api/admin/overview/monthly", (route) =>
    route.fulfill({
      status: 200,
      json: {
        month: "2026-11",
        currency: "USD",
        totalExecutions: 10,
        subscriptionExecutions: 4,
        actualCostMicros: 0,
        incomplete: false,
        evaluation: { executions: 7, actualCostMicros: 0, incomplete: false },
      },
    }),
  );
  await page.goto("/admin");

  const monthly = page.getByRole("region", { name: "이번 달 사용량" });
  await expect(monthly.getByTestId("overview-monthly-total")).toHaveText(
    "10건",
  );
  await expect(
    monthly.getByTestId("overview-monthly-evaluation"),
  ).toContainText("평가");
  await expect(
    monthly.getByTestId("overview-monthly-evaluation"),
  ).toContainText("7건");
});

const BUNDLES = [
  {
    id: "answer-quality",
    title: "답변 품질",
    questionCount: 21,
    timeoutMinutes: 15,
  },
  {
    id: "service-concepts",
    title: "서비스 개념",
    questionCount: 22,
    timeoutMinutes: 10,
  },
];

const FINISHED_EVAL = {
  source: "OPERATIONS",
  publicId: "0195f1aa-0000-7000-8000-0000000000e1",
  trigger: "ADMIN",
  status: "FAILED",
  tier: "HIGH",
  model: null,
  startedAt: "2026-11-28T01:00:00Z",
  finishedAt: "2026-11-28T01:30:00Z",
  elapsedMs: 1_800_000,
  itemCount: 2,
  modelCallCount: 4,
  modelCallsComplete: true,
  cleaned: true,
  bundles: [
    {
      id: "answer-quality",
      status: "PENDING_COMPARE",
      passed: 1,
      ran: 1,
      skipped: 0,
      errors: 0,
      answer: { reasons: [] },
    },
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
      bundle: "answer-quality",
      question: "shop-vacuum",
      status: "PASSED",
      reasonCode: null,
      failures: [],
      elapsedMs: 90_000,
      startedAt: "2026-11-28T01:00:00Z",
      conversationPublicId: "0195f1aa-0000-7000-8000-0000000000c2",
      executionIds: [51],
      keep: true,
      answer: null,
    },
    {
      bundle: "service-concepts",
      question: "files-put",
      status: "FAILED",
      reasonCode: "RULES",
      failures: ["MISSING_WORD:파일 공간"],
      elapsedMs: 30_000,
      startedAt: "2026-11-28T01:10:00Z",
      conversationPublicId: "0195f1aa-0000-7000-8000-0000000000c3",
      executionIds: [52],
      keep: false,
      answer: null,
    },
  ],
  environmentError: false,
};

/** 평가 묶음과 평가 목록을 대역으로 답한다. 함수를 주면 요청마다 그때의 목록을 고른다. */
async function fakeEvals(page: Page, evals: () => unknown[]): Promise<void> {
  await page.route("**/api/admin/quality/eval-bundles", (route) =>
    route.fulfill({ status: 200, json: BUNDLES }),
  );
  await page.route("**/api/admin/quality/eval-start-receipts/*", (route) =>
    route.fulfill({ status: 404, json: { code: "QUALITY_EVAL_NOT_FOUND" } }),
  );
  await page.route("**/api/admin/quality/evals", (route) =>
    route.request().method() === "GET"
      ? route.fulfill({
          status: 200,
          json: { items: evals(), nextCursor: null },
        })
      : route.fallback(),
  );
}

test("「지금 돌리기」 는 고른 묶음과 단계로 평가를 시작하고, 평가 기록은 결과를 한 줄로 보이며, 도는 평가가 있으면 막는다", async ({
  page,
}) => {
  let current: unknown[] = [];
  let body: unknown = null;
  await fakeQuality(page, () => READY, []);
  await fakeEvals(page, () => current);
  await page.route(
    `**/api/admin/quality/evals/${FINISHED_EVAL.publicId}`,
    (route) => route.fulfill({ status: 200, json: FINISHED_EVAL }),
  );
  await page.route("**/api/admin/quality/evals", (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    body = route.request().postDataJSON();
    // 묶음을 모두 고르면 이미 도는 평가가 있다고 답하고, 하나를 빼면 새 평가를 시작한다.
    if ((body as { bundles: string[] }).bundles.length === 0)
      return route.fulfill({
        status: 200,
        json: { ...FINISHED_EVAL, status: "RUNNING" },
      });
    current = [FINISHED_EVAL];
    return route.fulfill({
      status: 202,
      json: { ...FINISHED_EVAL, status: "RUNNING" },
    });
  });
  await page.goto("/admin/quality/runs");
  await expect(page.getByText("아직 평가 기록이 없어요")).toBeVisible();

  await test.step("묶음을 모두 고르고 단계를 고르지 않으면 전체를 기본 단계로 보낸다", async () => {
    await page.getByRole("button", { name: "지금 돌리기" }).click();
    await clickAndWaitForResponse(
      page,
      page.getByRole("dialog").getByRole("button", { name: "평가 시작" }),
      "POST",
      /\/api\/admin\/quality\/evals$/,
    );

    expect(body).toEqual({
      bundles: [],
      requestId: expect.stringMatching(/^[0-9a-f-]{36}$/),
      expectedAdminId: expect.any(Number),
    });
    await expect(
      page.getByRole("status").filter({ hasText: "접수된 평가가 끝났어요." }),
    ).toBeVisible();
    await expect(page.getByRole("dialog")).toHaveCount(0);
  });

  await test.step("고른 묶음과 모델 단계로 시작하고 새 줄을 보인다", async () => {
    await page.getByRole("button", { name: "지금 돌리기" }).click();
    const dialog = page.getByRole("dialog", { name: "지금 돌리기" });
    await expect(dialog.getByRole("checkbox")).toHaveCount(2);
    await dialog.getByRole("checkbox", { name: /서비스 개념/ }).uncheck();
    await dialog.getByLabel("모델 단계").selectOption("PRO");
    await clickAndWaitForResponse(
      page,
      dialog.getByRole("button", { name: "평가 시작" }),
      "POST",
      /\/api\/admin\/quality\/evals$/,
    );

    expect(body).toEqual({
      bundles: ["answer-quality"],
      tier: "PRO",
      requestId: expect.stringMatching(/^[0-9a-f-]{36}$/),
      expectedAdminId: expect.any(Number),
    });
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await expect(
      page.getByRole("status").filter({ hasText: "접수된 평가가 끝났어요." }),
    ).toBeVisible();
    await expect(page.getByTestId("quality-eval")).toHaveCount(1);
  });

  await test.step("기록은 묶음과 단계, 결과를 한 줄로 보이고 누르면 그 평가의 화면으로 간다", async () => {
    const row = page.getByTestId("quality-eval");
    await expect(row).toHaveCount(1);
    await expect(row.getByText("실패", { exact: true })).toBeVisible();
    await expect(row).toContainText("답변 품질, 서비스 개념");
    await expect(row).toContainText("High");
    await expect(row).toContainText("걸린 시간 30분 0초");
    await expect(row.getByText("모델 호출 4회")).toBeVisible();
    await expect(row.getByRole("link")).toHaveAttribute(
      "href",
      `/admin/quality/runs/${FINISHED_EVAL.publicId}`,
    );
  });

  await test.step("도는 평가가 있으면 「지금 돌리기」 를 막고 그 평가의 화면으로 가는 길을 보인다", async () => {
    const running = {
      ...FINISHED_EVAL,
      status: "RUNNING",
      finishedAt: null,
      elapsedMs: null,
      bundles: FINISHED_EVAL.bundles.map((bundle) => ({
        ...bundle,
        status: null,
      })),
    };
    current = [running];
    await page.reload();

    await expect(
      page.getByTestId("quality-eval").getByText("모델 호출 집계 중"),
    ).toBeVisible();
    await expect(
      page.getByRole("button", { name: "지금 돌리기" }),
    ).toBeDisabled();
    const notice = page
      .getByRole("status")
      .filter({ hasText: "평가가 돌고 있어요" });
    await expect(
      notice.getByRole("link", { name: "도는 평가 보기" }),
    ).toHaveAttribute("href", `/admin/quality/runs/${running.publicId}`);
    await expect(
      page.getByTestId("quality-eval").getByText("평가 중", { exact: true }),
    ).toBeVisible();
  });
});

test("평가 접수 번호는 목록이 비어도 남고 그 번호만 읽어 끝난 뒤에 다시 시작할 수 있다", async ({
  page,
}) => {
  let posts = 0;
  let reads = 0;
  let status = "RUNNING";
  await fakeQuality(page, () => READY, []);
  await fakeEvals(page, () => []);
  await page.route("**/api/admin/quality/evals", (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    posts++;
    return route.fulfill({ status: 202, json: { ...FINISHED_EVAL, status } });
  });
  await page.route(
    `**/api/admin/quality/evals/${FINISHED_EVAL.publicId}`,
    (route) => {
      reads++;
      return route.fulfill({ status: 200, json: { ...FINISHED_EVAL, status } });
    },
  );
  await page.goto("/admin/quality/runs");
  await page.getByRole("button", { name: "지금 돌리기" }).click();
  await page
    .getByRole("dialog")
    .getByRole("button", { name: "평가 시작" })
    .click();
  await expect(
    page.getByRole("link", { name: "접수된 평가 보기" }),
  ).toHaveAttribute("href", `/admin/quality/runs/${FINISHED_EVAL.publicId}`);
  await expect(
    page.getByRole("status").filter({ hasText: "평가를 시작했어요" }),
  ).toBeVisible();
  await expect(
    page.getByText("목록에는 아직 확인된 평가가 없어요."),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "지금 돌리기" }),
  ).toBeDisabled();
  status = "PASSED";
  await page.getByRole("button", { name: "기록 다시 확인" }).click();
  await expect(page.getByRole("button", { name: "지금 돌리기" })).toBeEnabled();
  expect(posts).toBe(1);
  expect(reads).toBe(2);
});

for (const response of [
  "bad-202",
  "html-200",
  "empty-204",
  "network",
] as const) {
  test(`평가 시작 여부가 불확실하면 다시 시작하지 않고 접수 번호를 조회한다: ${response}`, async ({
    page,
  }) => {
    let posts = 0;
    await fakeQuality(page, () => READY, []);
    await fakeEvals(page, () => []);
    await page.route("**/api/admin/quality/evals", (route) => {
      if (route.request().method() !== "POST") return route.fallback();
      posts++;
      if (response === "network") return route.abort();
      if (response === "empty-204") return route.fulfill({ status: 204 });
      if (response === "html-200")
        return route.fulfill({
          status: 200,
          contentType: "text/html",
          body: "<html>not a receipt</html>",
        });
      return route.fulfill({ status: 202, json: {} });
    });
    await page.goto("/admin/quality/runs");
    await page.getByRole("button", { name: "지금 돌리기" }).click();
    await page
      .getByRole("dialog")
      .getByRole("button", { name: "평가 시작" })
      .click();
    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: "평가 시작 여부를 확인하지 못했어요" }),
    ).toBeVisible();
    await expect(
      page.getByRole("link", { name: "접수된 평가 보기" }),
    ).toHaveCount(0);
    await expect(
      page.getByRole("button", { name: "지금 돌리기" }),
    ).toBeDisabled();
    await page.getByRole("button", { name: "기록 다시 확인" }).click();
    await expect(
      page.getByRole("button", { name: "지금 돌리기" }),
    ).toBeDisabled();
    expect(posts).toBe(1);
  });
}

test("응답을 잃고 새로 읽어도 같은 요청 번호만 조회하고 새 평가를 시작하지 않는다 @both", async ({
  page,
}) => {
  let posts = 0;
  let requestId: string | null = null;
  let found = false;
  let reads = 0;
  await fakeQuality(page, () => READY, []);
  await fakeEvals(page, () => []);
  await page.route("**/api/admin/quality/evals", (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    posts++;
    requestId = route.request().postDataJSON().requestId as string;
    expect(requestId).toMatch(/^[0-9a-f-]{36}$/);
    return route.abort();
  });
  await page.route("**/api/admin/quality/eval-start-receipts/*", (route) => {
    reads++;
    expect(new URL(route.request().url()).pathname).toBe(
      `/api/admin/quality/eval-start-receipts/${requestId}`,
    );
    return found
      ? route.fulfill({ status: 200, json: FINISHED_EVAL })
      : route.fulfill({
          status: 404,
          json: { code: "QUALITY_EVAL_NOT_FOUND" },
        });
  });
  await page.goto("/admin/quality/runs");
  await page.getByRole("button", { name: "지금 돌리기" }).click();
  await page
    .getByRole("dialog")
    .getByRole("button", { name: "평가 시작" })
    .click();
  await expect(
    page
      .getByRole("alert")
      .filter({ hasText: "평가 시작 여부를 확인하지 못했어요" }),
  ).toBeVisible();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await page.reload();
  await expect(
    page
      .getByRole("alert")
      .filter({ hasText: "평가 시작 여부를 확인하지 못했어요" }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "지금 돌리기" }),
  ).toBeDisabled();
  found = true;
  await page.getByRole("button", { name: "기록 다시 확인" }).click();
  await expect(
    page.getByRole("link", { name: "접수된 평가 보기" }),
  ).toHaveAttribute("href", `/admin/quality/runs/${FINISHED_EVAL.publicId}`);
  await expect(page.getByRole("button", { name: "지금 돌리기" })).toBeEnabled();
  expect(posts).toBe(1);
  expect(reads).toBe(3);
});

test("평가 서버가 보낸 명시적 거절은 다시 볼 수 있게 남긴다", async ({
  page,
}) => {
  await fakeQuality(page, () => READY, []);
  await fakeEvals(page, () => []);
  await page.route("**/api/admin/quality/evals", (route) =>
    route.request().method() === "POST"
      ? route.fulfill({ status: 409, json: { code: "QUALITY_RUN_BUSY" } })
      : route.fallback(),
  );
  await page.goto("/admin/quality/runs");
  await page.getByRole("button", { name: "지금 돌리기" }).click();
  await page
    .getByRole("dialog")
    .getByRole("button", { name: "평가 시작" })
    .click();
  await expect(
    page.getByRole("alert").filter({
      hasText: "다른 평가가 돌고 있거나 지난 평가를 정리하는 중이에요",
    }),
  ).toBeVisible();
  await expect(
    page.getByRole("link", { name: "접수된 평가 보기" }),
  ).toHaveCount(0);
  await expect(page.getByRole("button", { name: "지금 돌리기" })).toBeEnabled();
});

test("실행 기록은 로컬에서 올린 평가에만 로컬이라고 적는다 @both", async ({
  page,
}) => {
  await narrowDesktop(page);
  await fakeQuality(page, () => READY, []);
  await fakeEvals(page, () => [
    {
      ...FINISHED_EVAL,
      publicId: "0195f1aa-0000-7000-8000-0000000000e2",
      source: "LOCAL",
    },
    FINISHED_EVAL,
  ]);
  await page.goto("/admin/quality/runs");
  const rows = page.getByTestId("quality-eval");
  await expect(rows).toHaveCount(2);
  await expect(rows.nth(0).getByText("로컬", { exact: true })).toBeVisible();
  await expect(rows.nth(1)).not.toContainText("로컬");
  await expectNoOverlap(rows.nth(0).locator("a > span > span"));
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(page.viewportSize()?.width ?? 0);
});

test("평가 대화는 보낸 글과 답을 읽기 전용으로 보이고, 지운 대화는 없다고 알린다", async ({
  page,
}) => {
  const kept = "0195f1aa-0000-7000-8000-0000000000c2";
  const gone = "0195f1aa-0000-7000-8000-0000000000c9";
  await page.route(
    `**/api/admin/quality/conversations/${kept}/messages`,
    (route) =>
      route.fulfill({
        status: 200,
        json: [
          {
            role: "USER",
            content: "10만원대 무선 청소기 세 개를 비교해 줘",
            executionId: null,
            createdAt: "2026-11-28T01:00:00Z",
          },
          {
            role: "ASSISTANT",
            content:
              "**추천**은 A 예요.\n\n### 출처\n\n- [A](https://example.org/a)",
            executionId: 51,
            createdAt: "2026-11-28T01:01:00Z",
          },
        ],
      }),
  );
  await page.route(
    `**/api/admin/quality/conversations/${gone}/messages`,
    (route) =>
      route.fulfill({
        status: 404,
        json: { code: "CONVERSATION_NOT_FOUND", message: "x" },
      }),
  );
  await page.goto(`/admin/quality/conversations/${kept}`);

  await expect(page.getByRole("heading", { level: 1 })).toHaveText("평가 대화");
  const messages = page.getByTestId("quality-eval-message");
  await expect(messages).toHaveCount(2);
  await expect(messages.nth(0)).toContainText("10만원대 무선 청소기");
  await expect(messages.nth(1).locator("strong")).toHaveText("추천");
  await expect(
    messages.nth(1).getByRole("link", { name: "실행 #51" }),
  ).toHaveAttribute("href", "/admin/quality/executions/51");

  await page.goto(`/admin/quality/conversations/${gone}`);
  await expect(page.getByText("대화가 없어요")).toBeVisible();
});

test("확인 모델 칸은 켠 구독의 단계만 보여 저장하고, 저장이 거절되면 앞 값으로 되돌리며, 저장된 값이 깨졌으면 다시 고르게 한다", async ({
  page,
}) => {
  await fakeQuality(page, () => READY, []);
  const box = page.getByTestId("quality-check-model");
  const select = box.getByLabel("확인에 쓰는 모델");

  await test.step("고르면 저장하는 동안 막고, 「공용 모델로」 를 고르면 비운다", async () => {
    const requests: { method: string; body: unknown }[] = [];
    let release = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route("**/api/admin/quality/check-model", async (route) => {
      const method = route.request().method();
      if (method === "GET") return route.fallback();
      requests.push({ method, body: route.request().postDataJSON() });
      if (method === "DELETE") return route.fulfill({ status: 204 });
      await held;
      return route.fulfill({
        status: 200,
        json: { category: "claude", tier: "HIGH", unreadable: false },
      });
    });
    await page.goto("/admin/quality/deploy-checks");

    await expect(select.locator("option")).toHaveText([
      "공용 모델로",
      "Claude · Medium · claude-example-medium · medium",
      "Claude · High · Example High (claude-example-high) · high",
    ]);
    await expect(box).toContainText("지금은 공용 모델로 확인해요.");

    await select.selectOption("claude:HIGH");
    await expect(select).toBeDisabled();
    release();
    await expect(select).toBeEnabled();
    await expect(box).toContainText(
      "지금 고른 값: Claude · High · Example High (claude-example-high) · high",
    );

    await select.selectOption("");
    await expect(box).toContainText("지금은 공용 모델로 확인해요.");
    expect(requests).toEqual([
      { method: "PUT", body: { category: "claude", tier: "HIGH" } },
      { method: "DELETE", body: null },
    ]);
  });

  await test.step("저장이 거절되면 앞 값으로 되돌려 까닭을 알리고, 다시 읽는 동안에는 막는다", async () => {
    let rejected = false;
    let release = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    // 거절 뒤 다시 읽기를 붙잡아, 그동안 칸이 막혀 있는지 본다.
    await page.route("**/api/admin/model-tiers", async (route) => {
      if (rejected) await held;
      return route.fulfill({ status: 200, json: GROUP_MODEL_TIERS });
    });
    await page.route("**/api/admin/quality/check-model", (route) => {
      if (route.request().method() === "GET") {
        return route.fulfill({
          status: 200,
          json: { category: "claude", tier: "MEDIUM", unreadable: false },
        });
      }
      rejected = true;
      return route.fulfill({
        status: 400,
        json: { code: "VALIDATION_FAILED", message: "the tier is empty" },
      });
    });
    await page.goto("/admin/quality/deploy-checks");

    await expect(select).toHaveValue("claude:MEDIUM");
    await select.selectOption("claude:HIGH");
    await expect(box.getByRole("alert")).toContainText(
      "관리자가 끈 범주이거나 그 단계에 모델이 없어요",
    );
    await expect(select).toHaveValue("claude:MEDIUM");
    await expect(select).toBeDisabled();
    release();
    await expect(select).toBeEnabled();
    await expect(select).toHaveValue("claude:MEDIUM");
  });

  await test.step("저장된 값이 깨졌거나 고를 수 없게 됐으면 알린다", async () => {
    let saved: unknown = { category: null, tier: null, unreadable: true };
    await page.route("**/api/admin/quality/check-model", (route) =>
      route.fulfill({ status: 200, json: saved }),
    );
    await page.goto("/admin/quality/deploy-checks");

    await expect(box.getByRole("alert")).toContainText(
      "저장된 값을 읽지 못해 확인이 실패해요",
    );
    await expect(select).toHaveValue("unknown");

    saved = { category: "other", tier: "HIGH", unreadable: false };
    await page.reload();
    await expect(box.getByRole("alert")).toContainText(
      "쓸 수 없는 범주이거나 단계가 비었어요",
    );
  });
});
