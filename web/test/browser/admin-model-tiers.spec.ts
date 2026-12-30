import { expect, setSession, test } from "./fixtures.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import type { GroupModelCatalog } from "@fos/admin/lib/model-settings.ts";

/**
 * 관리자 「모델」 화면의 단계별 모델 칸이 그룹 목록에서만 고르는지 본다.
 *
 * 단계 정의와 목록은 응답을 바꿔 끼운다. 실제로 저장하면 다른 검사가 보는 그룹 단계가 바뀌므로 저장 요청도 가로채
 * 본문만 확인한다.
 */

type Tier = {
  tier: "INSTANT" | "MEDIUM" | "HIGH" | "EXTRA_HIGH" | "PRO";
  label: string;
  provider: string | null;
  model: string | null;
  reasoningEffort: string | null;
};

const TIERS: Tier[] = [
  {
    tier: "INSTANT",
    label: "Instant",
    provider: "openai-codex",
    model: "listed-fast",
    reasoningEffort: "low",
  },
  {
    tier: "MEDIUM",
    label: "Medium",
    provider: "openai-codex",
    model: "retired-model",
    reasoningEffort: "medium",
  },
  {
    tier: "HIGH",
    label: "High",
    provider: null,
    model: null,
    reasoningEffort: null,
  },
  {
    tier: "EXTRA_HIGH",
    label: "Extra High",
    provider: null,
    model: null,
    reasoningEffort: null,
  },
  {
    tier: "PRO",
    label: "Pro",
    provider: null,
    model: null,
    reasoningEffort: null,
  },
];

type Catalog = {
  providers: {
    provider: string;
    name: string;
    models: string[];
    reasoning: object;
    unpricedModels: string[] | null;
  }[];
  reasoningEfforts: string[];
  diagnostics?: GroupModelCatalog["diagnostics"];
};

const CATALOG: Catalog = {
  providers: [
    {
      provider: "openai-codex",
      name: "ChatGPT 구독",
      models: ["listed-fast", "listed-deep"],
      reasoning: {},
      unpricedModels: [],
    },
    {
      provider: "anthropic",
      name: "Anthropic",
      models: ["other-model"],
      reasoning: {},
      unpricedModels: [],
    },
  ],
  reasoningEfforts: ["low", "medium", "high", "xhigh", "max"],
};

/** 단계 정의와 그룹 목록을 바꿔 끼우고, 저장 요청의 본문을 모은다. */
async function stub(
  page: Page,
  catalog: Catalog | null,
  categories: Record<string, unknown> = {},
): Promise<unknown[]> {
  const saved: unknown[] = [];
  await page.route(
    (url) => url.pathname === "/api/admin/model-tiers",
    (route) =>
      route.fulfill({
        json: { tiers: TIERS, groupDefaultTier: null, ...categories },
      }),
  );
  await page.route(
    (url) => url.pathname === "/api/admin/model-catalog",
    (route) => route.fulfill({ json: { catalog } }),
  );
  await page.route(
    (url) => url.pathname === "/api/chat/model-tiers/group",
    (route) => {
      saved.push(route.request().postDataJSON());
      return route.fulfill({ status: 204 });
    },
  );
  return saved;
}

function tierFieldset(page: Page, label: string) {
  return page
    .getByRole("region", { name: "전체 모델 설정" })
    .getByRole("group", { name: label, exact: true });
}

test("숨김과 일부 profile 모델의 제외 이유 및 목록 조회 상태를 관리자가 구별한다", async ({
  page,
}) => {
  await stub(page, {
    ...CATALOG,
    diagnostics: {
      profileCount: 3,
      cacheReadProfiles: 1,
      staleProfiles: 1,
      refreshReplyProfiles: 1,
      excludedModels: [
        {
          provider: "openai-codex",
          model: "new-model",
          reason: "NOT_IN_ALL_PROFILES",
          offeringProfiles: 1,
        },
        {
          provider: "openai-codex",
          model: "retired-model",
          reason: "HIDDEN",
          offeringProfiles: 3,
        },
        {
          provider: "personal",
          model: "only-personal",
          reason: "PERSONAL_CATEGORY",
          offeringProfiles: 3,
        },
      ],
      unauthenticatedProviders: [{ provider: "personal", profileCount: 1 }],
    },
  });
  await page.goto("/admin/models");
  const diagnosis = page.getByTestId("model-catalog-diagnostics");
  await diagnosis.getByText("모델 목록 상태와 제외 이유").click();
  await expect(diagnosis).toContainText("일반 조회 응답(캐시 포함) 1개");
  await expect(diagnosis).toContainText("새로 읽기 응답 1개");
  await expect(diagnosis).toContainText("조회 실패 후 이전 목록 1개");
  await expect(
    diagnosis.getByText("일부 profile 목록에만 있음 (1/3)"),
  ).toBeVisible();
  await expect(
    diagnosis.getByText("관리자가 숨긴 모델", { exact: true }),
  ).toBeVisible();
  await expect(
    diagnosis.getByText("개인 구독 범주에서 고르는 모델"),
  ).toBeVisible();
  await diagnosis.getByText("인증 안 됨으로 표시된 제공자").click();
  await expect(diagnosis).toContainText("personal · 1/3개");
  await expect(diagnosis).toContainText("구별할 수 없어요");
  await expect(tierFieldset(page, "Medium")).toContainText(
    "관리자가 숨긴 모델",
  );
  await expect(
    tierFieldset(page, "High")
      .locator("option")
      .filter({ hasText: "new-model" }),
  ).toHaveCount(0);
});

test("단계별 모델은 그룹 목록에서만 고르고 목록에 없거나 목록을 못 읽은 값도 지킨다", async ({
  page,
}) => {
  await test.step("관리자는 실제 Control Plane 에서 그룹 모델 목록을 받는다", async () => {
    await page.goto("/admin/models");
    const response = await page.request.get("/api/admin/model-catalog");
    expect(response.ok()).toBeTruthy();
    const body = (await response.json()) as { catalog: typeof CATALOG | null };
    expect(
      body.catalog,
      "가짜 Hermes 는 모든 profile 에 목록을 준다",
    ).not.toBeNull();
    expect(body.catalog?.reasoningEfforts).toContain("medium");
  });

  await test.step("관리자 화면은 다섯 칸을 정해진 차례대로 그린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page, CATALOG);
    await page.goto("/admin/models");
    const region = page.getByRole("region", { name: "전체 모델 설정" });
    for (const label of ["Instant", "Medium", "High", "Extra High", "Pro"]) {
      await expect(
        region.getByRole("group", { name: label, exact: true }),
      ).toBeVisible();
    }
  });

  await test.step("단계별 모델은 그룹 목록에서 고르고 고른 provider 와 모델을 함께 저장한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const saved = await stub(page, CATALOG);
    await page.goto("/admin/models");

    const deep = tierFieldset(page, "High");
    const model = deep.getByLabel("모델");
    await expect(model).toHaveValue("");
    await expect(deep.getByLabel("강도")).toBeDisabled();
    // 입력칸이 아니라 고르는 칸이다. 목록에 없는 문자열을 쓸 자리가 없다.
    await expect(deep.getByRole("textbox")).toHaveCount(0);
    await expect(model.locator("optgroup")).toHaveCount(2);

    await model.selectOption({ label: "other-model" });
    await deep.getByLabel("강도").selectOption("high");
    await page
      .getByRole("region", { name: "전체 모델 설정" })
      .getByRole("button", { name: "저장" })
      .click();

    await expect.poll(() => saved.length).toBe(1);
    const body = saved[0] as { tiers: Tier[] };
    expect(body.tiers.find((item) => item.tier === "HIGH")).toMatchObject({
      provider: "anthropic",
      model: "other-model",
      reasoningEffort: "high",
    });
  });

  await test.step("가격을 모르는 모델을 고르면 하루 한도에서 세지 못한다고 알리고 저장은 된다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const [codex, anthropic] = CATALOG.providers;
    const saved = await stub(page, {
      ...CATALOG,
      providers: [
        { ...codex, unpricedModels: ["listed-deep"] },
        // 가격표를 읽지 못한 provider 는 알리지 않는다
        { ...anthropic, unpricedModels: null },
      ],
    });
    await page.goto("/admin/models");
    const instant = tierFieldset(page, "Instant");
    const model = instant.getByLabel("모델");
    const notice = page.getByText("가격을 몰라 하루 한도에서 세지 못해요.");
    await expect(model).toHaveValue(
      JSON.stringify(["openai-codex", "listed-fast"]),
    );
    await expect(notice).toHaveCount(0);

    await model.selectOption(JSON.stringify(["anthropic", "other-model"]));
    await expect(notice).toHaveCount(0);

    await model.selectOption(JSON.stringify(["openai-codex", "listed-deep"]));
    await expect(notice).toHaveCount(1);
    await expect(model).toHaveAccessibleDescription(
      "가격을 몰라 하루 한도에서 세지 못해요.",
    );
    await page
      .getByRole("region", { name: "전체 모델 설정" })
      .getByRole("button", { name: "저장", exact: true })
      .click();
    await expect(page.getByText("저장했어요", { exact: true })).toBeVisible();
    expect(saved).toHaveLength(1);
  });

  await test.step("저장된 모델이 목록에 없으면 그 값을 남겨 보이고 그대로 저장하거나 다른 모델로 바꿀 수 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const saved = await stub(page, CATALOG);
    await page.goto("/admin/models");

    const balanced = tierFieldset(page, "Medium");
    const model = balanced.getByLabel("모델");
    await expect(model.locator("option:checked")).toHaveText(
      "ChatGPT 구독 · retired-model (목록에 없음)",
    );
    await expect(
      balanced.getByText("저장된 모델이 지금 목록에 없어요.", { exact: false }),
    ).toBeVisible();
    // 목록에 있는 단계에는 안내가 없다.
    await expect(
      tierFieldset(page, "Instant").getByText("목록에 없어요", {
        exact: false,
      }),
    ).toHaveCount(0);

    await page
      .getByRole("region", { name: "전체 모델 설정" })
      .getByRole("button", { name: "저장" })
      .click();
    await expect.poll(() => saved.length).toBe(1);
    expect(
      (saved[0] as { tiers: Tier[] }).tiers.find(
        (item) => item.tier === "MEDIUM",
      ),
    ).toMatchObject({
      provider: "openai-codex",
      model: "retired-model",
    });

    await model.selectOption({ label: "listed-deep" });
    await expect(
      balanced.getByText("저장된 모델이 지금 목록에 없어요.", { exact: false }),
    ).toHaveCount(0);
    await expect(
      model.locator("option", { hasText: "retired-model" }),
    ).toHaveCount(0);
  });

  await test.step("목록을 읽지 못하면 저장된 값만 보이고 비울 수는 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const saved = await stub(page, null);
    await page.goto("/admin/models");

    const section = page.getByRole("region", { name: "전체 모델 설정" });
    await expect(section.getByRole("alert")).toContainText(
      "모델 목록을 불러오지 못했어요.",
    );

    const fast = tierFieldset(page, "Instant");
    const model = fast.getByLabel("모델");
    await expect(model.locator("option:checked")).toHaveText(
      "ChatGPT 구독 · listed-fast (목록에 없음)",
    );
    // 비우기와 저장된 값 말고는 고를 것이 없다.
    await expect(model.locator("option")).toHaveCount(2);
    await expect(
      tierFieldset(page, "High").getByLabel("모델").locator("option"),
    ).toHaveCount(1);

    await model.selectOption("");
    await expect(fast.getByLabel("강도")).toBeDisabled();
    await section.getByRole("button", { name: "저장" }).click();
    await expect.poll(() => saved.length).toBe(1);
    expect(
      (saved[0] as { tiers: Tier[] }).tiers.find(
        (item) => item.tier === "INSTANT",
      ),
    ).toMatchObject({
      provider: null,
      model: null,
      reasoningEffort: null,
    });
  });
});

test("그룹 기본 모델은 켜진 범주의 채운 단계에서 고르고, 저장한 뒤 다시 열어도 남으며, 범주를 끄면 공용으로 돈다고 알린다 @both", async ({
  page,
}) => {
  const personalTiers = EMPTY_TIERS.map((item) =>
    item.tier === "MEDIUM"
      ? { ...item, model: "claude-sonnet-5-5", reasoningEffort: "high" }
      : item,
  );
  const stored: Record<string, unknown> = {
    tiers: TIERS,
    groupDefaultTier: null,
    groupDefaultCategory: null,
    sharedName: "OpenAI",
    providersRead: true,
    personal: [claude({ enabled: true, tiers: personalTiers })],
  };
  await stub(page, CATALOG);
  // 저장한 값을 다음 읽기가 돌려준다. 저장한 뒤 다시 연 화면을 본다.
  await page.route(
    (url) => url.pathname === "/api/admin/model-tiers",
    (route) => route.fulfill({ json: stored }),
  );
  await page.route(
    (url) => url.pathname === "/api/chat/model-tiers/group",
    (route) => {
      const body = route.request().postDataJSON() as {
        defaultTier: string | null;
        defaultCategory: string | null;
        personal: Record<string, { enabled: boolean }>;
      };
      stored.groupDefaultTier = body.defaultTier;
      stored.groupDefaultCategory = body.defaultCategory;
      stored.personal = [
        claude({
          enabled: body.personal["claude-subscription"]?.enabled,
          tiers: personalTiers,
        }),
      ];
      return route.fulfill({ status: 204 });
    },
  );
  const section = page.getByRole("region", { name: "전체 모델 설정" });
  const field = section.getByLabel("전체 기본 모델");
  const save = section.getByRole("button", { name: "저장", exact: true });
  const fallback = section.getByText("지금은 OpenAI 범주로 돌아요.", {
    exact: false,
  });

  await page.goto("/admin/models");
  await expect(field).toHaveValue("");
  // 비워 둔 단계(High 이상의 공용 칸, Medium 밖의 Claude 칸)는 선택지에 없다.
  await expect(field.locator("option")).toHaveText([
    "없음 (OpenAI의 채운 첫 단계로 돌아요)",
    "OpenAI · Instant",
    "OpenAI · Medium",
    "Claude · Medium",
  ]);
  await field.selectOption({ label: "Claude · Medium" });
  await save.click();
  await expect(section.getByText("저장했어요", { exact: true })).toBeVisible();
  expect(stored).toMatchObject({
    groupDefaultTier: "MEDIUM",
    groupDefaultCategory: "claude-subscription",
  });

  await page.reload();
  await expect(field.locator("option:checked")).toHaveText("Claude · Medium");
  await expect(fallback).toHaveCount(0);

  await section.getByLabel("Claude 켜기").uncheck();
  await expect(fallback).toBeVisible();
  await save.click();
  await expect(section.getByText("저장했어요", { exact: true })).toBeVisible();

  await page.reload();
  await expect(field.locator("option:checked")).toHaveText(
    "Claude · Medium (지금 쓸 수 없음)",
  );
  await expect(fallback).toBeVisible();
  await expect(
    field.locator("option", { hasText: /^Claude · Medium$/ }),
  ).toHaveCount(0);
});

const EMPTY_TIERS: Tier[] = TIERS.map((item) => ({
  ...item,
  provider: null,
  model: null,
  reasoningEffort: null,
}));

/** Claude 구독 선언 하나다. 켜기는 `installable` 이 참일 때만 된다 */
function claude(overrides: Record<string, unknown> = {}) {
  return {
    id: "claude-subscription",
    categoryName: "Claude",
    declared: true,
    installable: true,
    enabled: false,
    tiers: EMPTY_TIERS,
    models: [
      {
        id: "claude-haiku-5-5",
        label: "Haiku 5.5",
        efforts: ["low", "medium"],
        source: "LISTED",
      },
      {
        id: "claude-sonnet-5-5",
        label: "Sonnet 5.5",
        efforts: ["low", "high"],
        source: "LISTED",
      },
    ],
    tokenReaders: ["anthropic"],
    modelsRead: true,
    runtimeVersion: "2.1.355",
    addedModels: [],
    ...overrides,
  };
}

function categoryRegion(page: Page) {
  return page.getByRole("region", { name: "개인 구독 범주" });
}

test("개인 구독 범주는 선언이 있을 때만 켜고 고른 단계 표를 함께 저장한다", async ({
  page,
}) => {
  await test.step("개인 구독 선언이 없으면 Claude 칸이 없고 공용 범주 이름은 첫 칸의 provider 이름으로 채워진다", async () => {
    const saved = await stub(page, CATALOG, {
      nameSource: "openai-codex",
      providersRead: true,
      personal: [],
    });
    await page.goto("/admin/models");

    await expect(page.getByLabel("공용 범주 이름")).toHaveValue("ChatGPT 구독");
    await expect(
      categoryRegion(page).getByText(
        "Hermes 에 개인 구독 provider 선언이 없어요.",
      ),
    ).toBeVisible();
    await expect(page.getByRole("group", { name: "Claude" })).toHaveCount(0);

    await page.getByLabel("공용 범주 이름").fill("OpenAI");
    await page
      .getByRole("region", { name: "전체 모델 설정" })
      .getByRole("button", { name: "저장" })
      .click();
    await expect.poll(() => saved.length).toBe(1);
    expect(saved[0]).toMatchObject({ sharedName: "OpenAI", personal: {} });
  });

  await test.step("선언을 읽지 못하면 개인 구독 범주를 켤 수 없다고 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page, CATALOG, { providersRead: false, personal: [] });
    await page.goto("/admin/models");

    await expect(
      categoryRegion(page).getByText(
        "Hermes 의 provider 선언을 읽지 못했어요.",
        {
          exact: false,
        },
      ),
    ).toBeVisible();
    await expect(page.getByLabel("공용 범주 이름")).toHaveValue("기본 모델");
  });

  await test.step("설치할 수 없는 선언이면 그 까닭이 보이고 켜기 칸이 꺼져 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page, CATALOG, {
      providersRead: true,
      personal: [claude({ installable: false })],
    });
    await page.goto("/admin/models");

    const group = page.getByRole("group", { name: "Claude" });
    await expect(
      group.getByText("Hermes 에 Claude 구독 provider 가 없어요."),
    ).toBeVisible();
    await expect(group.getByLabel("Claude 켜기")).toBeDisabled();
  });

  await test.step("Claude 를 켜고 Instant 에 Haiku 5.5, Medium 에 Sonnet 5.5 를 고르면 그 표를 함께 저장한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const saved = await stub(page, CATALOG, {
      providersRead: true,
      personal: [claude()],
    });
    await page.goto("/admin/models");

    const group = page.getByRole("group", { name: "Claude" });
    await group.getByLabel("Claude 켜기").check();
    const save = page
      .getByRole("region", { name: "전체 모델 설정" })
      .getByRole("button", { name: "저장" });
    await expect(save).toBeDisabled();
    await group.getByLabel("Instant 모델").selectOption("claude-haiku-5-5");
    await group.getByLabel("Medium 모델").selectOption("claude-sonnet-5-5");
    await group.getByLabel("Medium 강도").selectOption("high");
    // 공용 Instant 가 Anthropic 직접 호출이 아니므로 토큰 안내가 없다.
    await expect(
      page.getByText("토큰을 넣은 사용자의 비공개 에이전트에서는", {
        exact: false,
      }),
    ).toHaveCount(0);
    await save.click();

    await expect.poll(() => saved.length).toBe(1);
    const body = saved[0] as {
      personal: Record<string, { enabled: boolean; tiers: Tier[] }>;
    };
    expect(body.personal["claude-subscription"].enabled).toBe(true);
    expect(
      body.personal["claude-subscription"].tiers.slice(0, 2),
    ).toMatchObject([
      { tier: "INSTANT", model: "claude-haiku-5-5", reasoningEffort: "low" },
      { tier: "MEDIUM", model: "claude-sonnet-5-5", reasoningEffort: "high" },
    ]);
  });

  await test.step("Claude 가 켜졌고 공용 단계가 Anthropic 직접 호출이면 그 단계 옆에 안내가 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const tiers = TIERS.map((item) =>
      item.tier === "HIGH"
        ? {
            ...item,
            provider: "anthropic",
            model: "other-model",
            reasoningEffort: "high",
          }
        : item,
    );
    await page.route(
      (url) => url.pathname === "/api/admin/model-tiers",
      (route) =>
        route.fulfill({
          json: {
            tiers,
            groupDefaultTier: null,
            providersRead: true,
            personal: [
              claude({
                enabled: true,
                tiers: EMPTY_TIERS.map((item) =>
                  item.tier === "INSTANT"
                    ? {
                        ...item,
                        model: "claude-haiku-5-5",
                        reasoningEffort: "low",
                      }
                    : item,
                ),
              }),
            ],
          },
        }),
    );
    await page.route(
      (url) => url.pathname === "/api/admin/model-catalog",
      (route) => route.fulfill({ json: { catalog: CATALOG } }),
    );
    await page.goto("/admin/models");

    await expect(
      tierFieldset(page, "High").getByText(
        "토큰을 넣은 사용자의 비공개 에이전트에서는 이 단계가 돌지 않아요.",
      ),
    ).toBeVisible();
    await expect(
      tierFieldset(page, "Instant").getByText("토큰을 넣은 사용자의", {
        exact: false,
      }),
    ).toHaveCount(0);
  });
});

const REFRESHED_CATALOG = {
  ...CATALOG,
  providers: [
    {
      provider: "openai-codex",
      name: "ChatGPT 구독",
      models: ["listed-fast", "listed-deep", "brand-new"],
      reasoning: {},
    },
    CATALOG.providers[1],
  ],
};

type RefreshAnswer =
  | { status: "REFRESHED" | "REUSED" | "FAILED"; refreshedAt: string | null }
  | { httpStatus: number };

/**
 * 다시 읽기 경로를 대역으로 두고, 다시 읽은 뒤의 그룹 목록을 새 모델이 든 것으로 바꾼다. 그룹 목록을 몇 번 읽었는지
 * 돌려준다. `gate` 를 주면 그것이 풀릴 때까지 다시 읽기가 답하지 않는다.
 */
async function stubRefresh(
  page: Page,
  answer: RefreshAnswer,
  gate?: Promise<void>,
): Promise<{ catalogReads: number }> {
  const counts = { catalogReads: 0 };
  let refreshed = false;
  await page.route(
    (url) => url.pathname === "/api/admin/model-catalog",
    (route) => {
      counts.catalogReads += 1;
      return route.fulfill({
        json: { catalog: refreshed ? REFRESHED_CATALOG : CATALOG },
      });
    },
  );
  await page.route(
    (url) => url.pathname === "/api/admin/model-catalog/refresh",
    async (route) => {
      if (gate) await gate;
      if ("httpStatus" in answer)
        return route.fulfill({
          status: answer.httpStatus,
          json: { code: "INTERNAL_ERROR" },
        });
      refreshed = answer.status !== "FAILED";
      return route.fulfill({ json: answer });
    },
  );
  return counts;
}

function modelOptions(page: Page, label: string) {
  return tierFieldset(page, label).getByLabel("모델").locator("option");
}

test("목록 새로 읽기는 성공, 실패, 재사용을 구분해 알리고 고친 선택을 남긴다", async ({
  page,
}) => {
  await test.step("목록 새로 읽기를 누르면 읽는 동안 단추가 막히고, 끝나면 새 모델이 선택지에 생기며 시각이 보인다", async () => {
    await stub(page, CATALOG);
    let release = () => {};
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    await stubRefresh(
      page,
      { status: "REFRESHED", refreshedAt: "2026-01-01T00:00:00Z" },
      gate,
    );
    await page.goto("/admin/models");
    await expect(
      modelOptions(page, "High").filter({ hasText: "brand-new" }),
    ).toHaveCount(0);
    // 저장 전에 고친 단계 선택은 다시 읽은 뒤에도 남아야 한다.
    await tierFieldset(page, "High")
      .getByLabel("모델")
      .selectOption({ label: "listed-deep" });

    const button = page.getByTestId("model-catalog-refresh");
    await button.click();
    await expect(button).toBeDisabled();
    await expect(button).toHaveText("읽는 중");
    release();

    const notice = page.getByTestId("model-catalog-refresh-notice");
    await expect(notice).toContainText("모델 목록을 다시 읽었어요.");
    await expect(page.getByTestId("model-catalog-refreshed-at")).toContainText(
      "2026년 1월 1일",
    );
    await expect(button).toBeEnabled();
    await expect(
      modelOptions(page, "High").filter({ hasText: "brand-new" }),
    ).toHaveCount(1);
    await expect(
      tierFieldset(page, "High").getByLabel("모델").locator("option:checked"),
    ).toHaveText("listed-deep");
  });

  for (const [name, answer] of [
    ["FAILED 로 답하면", { status: "FAILED", refreshedAt: null }],
    ["요청이 실패하면", { httpStatus: 500 }],
  ] as [string, RefreshAnswer][]) {
    await test.step(`목록 새로 읽기가 ${name} 선택지를 그대로 두고 실패를 알리며 목록을 다시 읽지 않는다`, async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await stub(page, CATALOG);
      const counts = await stubRefresh(page, answer);
      await page.goto("/admin/models");
      await expect(
        modelOptions(page, "High").filter({ hasText: "listed-deep" }),
      ).toHaveCount(1);
      const before = counts.catalogReads;

      await page.getByTestId("model-catalog-refresh").click();

      const notice = page.getByTestId("model-catalog-refresh-notice");
      await expect(notice.getByRole("alert")).toHaveText(
        "모델 목록을 다시 읽지 못했어요. 화면의 목록과 진단을 갱신하지 않았어요. 잠시 뒤 다시 눌러 주세요.",
      );
      await expect(page.getByTestId("model-catalog-refreshed-at")).toHaveCount(
        0,
      );
      await expect(
        modelOptions(page, "High").filter({ hasText: "brand-new" }),
      ).toHaveCount(0);
      await expect(
        modelOptions(page, "High").filter({ hasText: "listed-deep" }),
      ).toHaveCount(1);
      expect(counts.catalogReads, "실패 뒤 그룹 목록을 읽은 횟수").toBe(before);
    });
  }

  await test.step("30초 안에 다시 누르면 새로 묻지 않았다고 알리고 마지막으로 다시 읽은 시각을 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page, CATALOG);
    await stubRefresh(page, {
      status: "REUSED",
      refreshedAt: "2026-01-01T00:00:00Z",
    });
    await page.goto("/admin/models");

    await page.getByTestId("model-catalog-refresh").click();

    const notice = page.getByTestId("model-catalog-refresh-notice");
    await expect(notice).toContainText("30초 안에는 새로 묻지 않아요.");
    await expect(notice).not.toContainText("다시 읽었어요");
    await expect(page.getByTestId("model-catalog-refreshed-at")).toContainText(
      "마지막으로 다시 읽은 시각 2026년 1월 1일",
    );
  });

  await test.step("다시 읽은 시각이 없으면 시각을 그리지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page, CATALOG);
    await stubRefresh(page, { status: "REUSED", refreshedAt: null });
    await page.goto("/admin/models");

    await page.getByTestId("model-catalog-refresh").click();

    await expect(
      page.getByTestId("model-catalog-refresh-notice"),
    ).toContainText("30초 안에는 새로 묻지 않아요.");
    await expect(page.getByTestId("model-catalog-refreshed-at")).toHaveCount(0);
  });
});

test("MEMBER 역할은 그룹 모델 목록을 받지 못한다 @both", async ({
  context,
  page,
}) => {
  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });
  const response = await page.request.get("/api/admin/model-catalog");
  expect(response.status()).toBe(403);
});
