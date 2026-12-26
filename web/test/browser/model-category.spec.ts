import { expect, test } from "./fixtures.ts";
import { expectModel, openAddMenu, openModelList } from "./helpers.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 입력창의 범주 고르기다(Claude 구독 스펙 REQ14).
 *
 * <p>검사용 그룹에는 개인 구독 범주가 없고 사용자에게 토큰도 없다. 그룹 설정이나 사용자 기본값을 바꾸면 같은 shard 의 다른 검사에
 * 번지므로, 단계 목록 응답과 범주 저장만 대역으로 둔다. 범주와 단계를 정하는 규칙은 Control Plane 테스트가 본다.
 */

const PERSONAL = "personal-sub";

type Tier = {
  tier: string;
  label: string;
  provider: string | null;
  model: string | null;
  modelLabel: string | null;
  reasoningEffort: string | null;
};

function tier(
  code: string,
  label: string,
  model: string,
  modelLabel: string | null = null,
): Tier {
  return {
    tier: code,
    label,
    provider: null,
    model,
    modelLabel,
    reasoningEffort: "high",
  };
}

const SHARED_TIERS = [
  tier("INSTANT", "Instant", "shared-fast"),
  tier("MEDIUM", "Medium", "shared-balanced"),
  tier("HIGH", "High", "shared-deep"),
];

const PERSONAL_TIERS = [
  tier("MEDIUM", "Medium", "personal-mid-5-6", "Mid 5.6"),
  {
    ...tier("PRO", "Pro", "personal-top-5-6", "Top 5.6"),
    reasoningEffort: null,
  },
];

const SHARED_CATEGORY = {
  id: null,
  name: "OpenAI",
  nameSource: null,
  kind: "SHARED",
  available: true,
  defaultTier: "MEDIUM",
  tiers: SHARED_TIERS,
};

function categories(page: Page): Locator {
  return page.getByTestId("model-category-list");
}

function category(page: Page, name: string): Locator {
  return categories(page).getByRole("radio", { name, exact: true });
}

function tierList(page: Page): Locator {
  return page.getByTestId("model-tier-list").getByRole("radiogroup").last();
}

function isTierSave(url: URL): boolean {
  return /\/api\/chat\/conversations\/[^/]+\/model-tier$/.test(url.pathname);
}

/** 단계 목록 응답을 주어진 범주로 바꾼다. 실제 응답의 나머지 칸은 그대로 둔다. */
async function serveCategories(
  page: Page,
  listed: unknown[],
  selectedCategory: string | null,
  groupDefaultTier = "MEDIUM",
): Promise<void> {
  await page.route(
    (url) => url.pathname === "/api/chat/model-tiers",
    async (route) => {
      const response = await route.fetch();
      const body = (await response.json()) as Record<string, unknown>;
      await route.fulfill({
        response,
        json: {
          ...body,
          tiers: SHARED_TIERS,
          groupDefaultTier,
          userDefaultTier: null,
          categories: listed,
          selectedCategory,
        },
      });
    },
  );
}

/** 범주 저장을 Control Plane 에 보내지 않고 저장된 대화 한 줄로 답한다. 범주를 바꾸면 그 범주의 기본 단계를 돌려준다. */
async function fakeSaves(page: Page, bodies: unknown[]): Promise<void> {
  await page.route(
    (url) => isTierSave(url),
    async (route) => {
      if (route.request().method() !== "PUT") return route.fallback();
      const body = route.request().postDataJSON() as {
        tier: string;
        category: string;
      };
      bodies.push(body);
      await route.fulfill({
        json: {
          id: new URL(route.request().url()).pathname.split("/").at(-2),
          title: "새 대화",
          agentCode: "browser",
          agentName: "브라우저 비서",
          updatedAt: new Date().toISOString(),
          modelSelectionMode: "TIER",
          modelTier: body.category === PERSONAL ? "MEDIUM" : "INSTANT",
          purpose: "CHAT",
          taskId: null,
          taskTitle: null,
        },
      });
    },
  );
}

async function createConversation(page: Page): Promise<string> {
  const created = await page.request.post("/api/chat/conversations", {
    data: { agentCode: "browser" },
  });
  expect(
    created.ok(),
    `빈 대화를 만들지 못했다: ${created.status()}`,
  ).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

test("범주가 둘이면 범주를 먼저 고르고 고른 범주의 단계가 읽기 쉬운 모델 이름으로 보인다", async ({
  page,
}) => {
  await serveCategories(
    page,
    [
      SHARED_CATEGORY,
      {
        id: PERSONAL,
        name: "구독",
        nameSource: null,
        kind: "PERSONAL",
        available: true,
        defaultTier: "MEDIUM",
        tiers: PERSONAL_TIERS,
      },
    ],
    null,
  );
  const bodies: unknown[] = [];
  await fakeSaves(page, bodies);
  const conversationId = await createConversation(page);
  await page.goto(`/chat/${conversationId}`);

  await expectModel(page, "OpenAI · Medium");
  await openModelList(page);
  await expect(category(page, "OpenAI")).toBeChecked();
  await expect(tierList(page).getByRole("radio")).toHaveCount(3);

  const saved = page.waitForResponse(
    (response) =>
      response.request().method() === "PUT" &&
      isTierSave(new URL(response.url())),
  );
  await category(page, "구독").check();
  expect((await saved).ok()).toBeTruthy();

  expect(bodies).toEqual([
    { mode: "TIER", tier: "MEDIUM", category: PERSONAL },
  ]);
  await expect(category(page, "구독")).toBeChecked();
  await expect(tierList(page).getByRole("radio")).toHaveCount(2);
  await expect(
    tierList(page).getByRole("radio", { name: "Medium", exact: true }),
  ).toBeChecked();
  // 서버가 보낸 이름과 강도를 보이고, 강도를 받지 않는 모델은 이름만 보인다. 모델 id 는 보이지 않는다.
  await expect(tierList(page).getByTestId("model-tier-model")).toHaveText([
    "Mid 5.6 · high",
    "Top 5.6",
  ]);
  await expectModel(page, "구독 · Medium");
});

test("모델을 고른 적 없는 사용자의 입력창은 그룹 기본 범주와 단계를 고르기 전부터 보인다 @both", async ({
  page,
}) => {
  await serveCategories(
    page,
    [
      SHARED_CATEGORY,
      {
        id: PERSONAL,
        name: "Claude",
        nameSource: null,
        kind: "PERSONAL",
        available: true,
        defaultTier: "MEDIUM",
        tiers: PERSONAL_TIERS,
      },
    ],
    // 고른 적 없는 사용자에게 Control Plane 이 정하는 시작 범주다.
    PERSONAL,
  );
  const conversationId = await createConversation(page);
  await page.goto(`/chat/${conversationId}`);

  await expectModel(page, "Claude · Medium");
  await openModelList(page);
  await expect(category(page, "Claude")).toBeChecked();
  await expect(
    tierList(page).getByRole("radio", { name: "Medium", exact: true }),
  ).toBeChecked();
});

test("범주 이름이 길어도 더하기 메뉴의 모델 줄에서 단계 이름까지 잘리지 않고 보인다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  await serveCategories(
    page,
    [
      { ...SHARED_CATEGORY, name: "ChatGPT 구독" },
      {
        id: PERSONAL,
        name: "Claude",
        nameSource: null,
        kind: "PERSONAL",
        available: true,
        defaultTier: "MEDIUM",
        tiers: PERSONAL_TIERS,
      },
    ],
    null,
  );
  await page.goto(`/chat/${await createConversation(page)}`);
  const current = (await openAddMenu(page)).getByTestId("model-tier-current");
  await expect(current).toHaveText("ChatGPT 구독 · Medium");
  expect(
    await current.evaluate((value) => value.scrollWidth - value.clientWidth),
    "잘린 폭(px)",
  ).toBeLessThanOrEqual(0);
});

test("그룹 기본이 개인 구독의 단계인데 그 범주를 쓸 수 없는 사용자는 공용에서 실제로 돌 단계를 본다 @both", async ({
  page,
}) => {
  // 그룹 기본은 「Claude · Pro」 이고 이 사용자는 토큰이 없다. 공용 표의 Pro 는 비어 있어 서버는 채운 첫 단계로 돈다.
  await serveCategories(
    page,
    [{ ...SHARED_CATEGORY, defaultTier: "INSTANT" }],
    null,
    "PRO",
  );
  const conversationId = await createConversation(page);
  await page.goto(`/chat/${conversationId}`);

  await expectModel(page, "Instant");
  await openModelList(page);
  await expect(
    tierList(page).getByRole("radio", { name: "Instant", exact: true }),
  ).toBeChecked();
});

test("토큰을 지운 대화는 쓸 수 없는 범주가 고른 상태로 보이고 공용으로 바꾸면 사라진다 @both", async ({
  page,
}) => {
  await serveCategories(
    page,
    [
      SHARED_CATEGORY,
      {
        id: PERSONAL,
        name: "구독",
        nameSource: null,
        kind: "PERSONAL",
        available: false,
        defaultTier: null,
        tiers: [],
      },
    ],
    PERSONAL,
  );
  const bodies: unknown[] = [];
  await fakeSaves(page, bodies);
  const conversationId = await createConversation(page);
  await page.goto(`/chat/${conversationId}`);

  await openModelList(page);
  const unavailable = category(page, "구독(쓸 수 없음)");
  await expect(unavailable).toBeChecked();
  await expect(unavailable).toBeDisabled();

  const saved = page.waitForResponse(
    (response) =>
      response.request().method() === "PUT" &&
      isTierSave(new URL(response.url())),
  );
  // 고르면 범주가 하나만 남아 목록이 사라진다. check() 는 누른 뒤 고른 상태를 다시 확인하다가 사라진 단추를 기다려 멈추므로
  // 누르기만 하고, 결과는 아래 저장 본문과 사라진 목록으로 본다.
  await category(page, "OpenAI").click();
  expect((await saved).ok()).toBeTruthy();

  expect(bodies).toEqual([{ mode: "TIER", tier: null, category: "" }]);
  // 범주가 하나만 남으면 범주 고르기를 그리지 않고 지금처럼 단계만 보인다.
  await expect(categories(page)).toHaveCount(0);
  await expectModel(page, "Instant");
});
