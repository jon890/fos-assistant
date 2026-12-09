import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";

/**
 * 「외부 서비스 연결」 화면의 한 목록과 필터, 대화로 가는 「연결하기」 다(chat-service-connection spec REQ4, DECISION16, DECISION94,
 * DECISION95). 끊기와 펼친 줄의 내용은 `saved-logins.spec.ts` 가 본다.
 */

function plugin(
  id: string,
  title: string,
  myStatus: string,
  extra: Record<string, unknown> = {},
) {
  return {
    id,
    title,
    description: `${title} 설명`,
    myStatus,
    available: true,
    bindings: [],
    tools: [],
    fields: [],
    tier: "stable",
    ...extra,
  };
}

const CONNECTORS = [
  plugin("demo-ready", "연결한 메모", "READY"),
  plugin("demo-recheck", "다시 연결할 일정", "NEEDS_RECONNECT"),
  plugin("demo-new", "새 메일", "DISCONNECTED"),
  plugin("demo-off", "닫힌 서비스", "DISCONNECTED", { available: false }),
];

const SAVED = {
  available: true,
  items: [
    {
      site: "naver.com",
      siteName: "네이버",
      username: "naver-id",
      savedAt: "2026-11-30T01:00:00Z",
      lastUsedAt: null,
      status: "READY",
      blocked: false,
      enabled: true,
      history: [],
      method: null,
    },
  ],
  deleted: [
    {
      site: "wanted.jobs",
      siteName: "원티드",
      enabled: true,
      history: [],
      cookieClearPending: false,
    },
  ],
};

async function fakeRoutes(page: Page) {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: CONNECTORS }),
  );
  await page.route("**/api/browser/saved-logins", (route) =>
    route.fulfill({ json: SAVED }),
  );
}

/** 지금 보이는 줄의 이름이다. 플러그인 카드와 저장한 로그인, 지운 기록을 함께 본다. */
function shown(page: Page) {
  return {
    plugins: page.getByTestId("connector-card"),
    saved: page.getByTestId("saved-login"),
    deleted: page.getByTestId("deleted-saved-login"),
  };
}

test("전체는 플러그인 등급 구역 뒤에 저장한 로그인을 두고 맨 아래에 지운 로그인의 기록을 보인다", async ({
  page,
}) => {
  await fakeRoutes(page);
  await page.goto("/connections");
  const rows = shown(page);
  await expect(rows.plugins).toHaveCount(4);
  await expect(rows.saved).toHaveCount(1);
  await expect(rows.deleted).toHaveCount(1);
  await expect(
    page.getByTestId("connection-filter").filter({ hasText: "전체" }),
  ).toHaveAttribute("aria-current", "page");

  // 화면 순서: 플러그인 구역, 저장한 로그인, 지운 로그인의 기록
  const headings = await page
    .getByRole("main")
    .getByRole("heading", { level: 2 })
    .allTextContents();
  expect(headings).toEqual(["안정", "저장한 로그인", "지운 로그인의 기록"]);
});

test("연결함은 다시 연결이 필요한 것까지 연결한 플러그인과 저장한 로그인만 보이고 새로 고쳐도 남는다", async ({
  page,
}) => {
  await fakeRoutes(page);
  await page.goto("/connections");
  await page.getByTestId("connection-filter").filter({ hasText: /^연결함$/ }).click();
  await expect(page).toHaveURL(/\/connections\?filter=connected$/);

  const rows = shown(page);
  await expect(rows.plugins).toHaveCount(2);
  // 구역 안은 서비스 이름 순이다
  await expect(rows.plugins.nth(0)).toContainText("다시 연결할 일정");
  await expect(rows.plugins.nth(1)).toContainText("연결한 메모");
  await expect(rows.saved).toHaveCount(1);
  await expect(rows.deleted).toHaveCount(0);

  await page.reload();
  await expect(
    page.getByTestId("connection-filter").filter({ hasText: /^연결함$/ }),
  ).toHaveAttribute("aria-current", "page");
  await expect(rows.plugins).toHaveCount(2);
  await expect(rows.saved).toHaveCount(1);
});

test("연결 안 함은 연결할 수 있는데 아직 연결하지 않은 플러그인만 보인다", async ({
  page,
}) => {
  await fakeRoutes(page);
  await page.goto("/connections?filter=not_connected");
  const rows = shown(page);
  await expect(rows.plugins).toHaveCount(1);
  await expect(rows.plugins).toContainText("새 메일");
  await expect(rows.saved).toHaveCount(0);
  await expect(rows.deleted).toHaveCount(0);
});

test("모르는 필터 값은 전체로 읽는다", async ({ page }) => {
  await fakeRoutes(page);
  await page.goto("/connections?filter=everything");
  await expect(
    page.getByTestId("connection-filter").filter({ hasText: "전체" }),
  ).toHaveAttribute("aria-current", "page");
  await expect(shown(page).plugins).toHaveCount(4);
});

test("연결 안 한 플러그인의 연결하기를 누르면 대화 탭에서 그 서비스 연결을 부탁한 말풍선이 보인다", async ({
  page,
}) => {
  await fakeRoutes(page);
  await page.goto("/connections");
  const card = page.getByTestId("connector-card").filter({ hasText: "새 메일" });
  // 쓸 수 없는 플러그인에는 연결하기가 없다
  await expect(
    page
      .getByTestId("connector-card")
      .filter({ hasText: "닫힌 서비스" })
      .getByTestId("connector-action"),
  ).toHaveCount(0);
  await card.getByTestId("connector-action").click();

  await expect(page).not.toHaveURL(/\/connections/);
  const bubble = page.getByTestId("user-message");
  await expect(bubble).toHaveCount(1);
  await expect(bubble).toHaveText(/새 메일 연결해 줘/);
});

test("연결한 플러그인 카드를 누르면 연결 하나의 화면으로 간다", async ({
  page,
}) => {
  await fakeRoutes(page);
  await page.goto("/connections");
  await page
    .getByTestId("connector-card")
    .filter({ hasText: "연결한 메모" })
    .getByRole("link", { name: "연결한 메모" })
    .click();
  await expect(page).toHaveURL(/\/connections\/demo-ready$/);
});

test("연결한 플러그인의 끊기는 확인 창을 거쳐 연결 해제를 보내고 목록을 다시 읽어 연결하기로 바꾼다", async ({
  page,
}) => {
  let connectors = CONNECTORS;
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: connectors }),
  );
  await page.route("**/api/browser/saved-logins", (route) =>
    route.fulfill({ json: SAVED }),
  );
  let deleted = 0;
  await page.route("**/api/connections/demo-ready", (route) => {
    if (route.request().method() !== "DELETE") return route.fallback();
    deleted += 1;
    connectors = CONNECTORS.map((item) =>
      item.id === "demo-ready" ? { ...item, myStatus: "DISCONNECTED" } : item,
    );
    return route.fulfill({
      json: {
        connectorId: "demo-ready",
        status: "DISCONNECTED",
        secretPrefixes: {},
        values: {},
        checkedAt: null,
        bindings: [],
        undeclaredTools: 0,
      },
    });
  });
  await page.goto("/connections");
  const card = page
    .getByTestId("connector-card")
    .filter({ hasText: "연결한 메모" });
  await card.getByRole("button", { name: "연결한 메모 끊기" }).click();

  const dialog = page.getByRole("alertdialog");
  await expect(
    dialog.getByRole("heading", { name: "연결한 메모 연결을 끊을까요?" }),
  ).toBeVisible();
  // 취소하면 아무것도 보내지 않는다
  await dialog.getByRole("button", { name: "취소" }).click();
  await expect(dialog).toHaveCount(0);
  expect(deleted).toBe(0);

  await card.getByRole("button", { name: "연결한 메모 끊기" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "끊기" }).click();
  await expect(page.getByRole("alertdialog")).toHaveCount(0);
  expect(deleted).toBe(1);
  await expect(card.getByTestId("connector-disconnect")).toHaveCount(0);
  await expect(card.getByTestId("connector-action")).toBeVisible();
});

test("플러그인 끊기가 에이전트에서 떼다 멈추면 다시 끊기를 누르라고 알린다", async ({
  page,
}) => {
  await fakeRoutes(page);
  await page.route("**/api/connections/demo-ready", (route) =>
    route.request().method() === "DELETE"
      ? route.fulfill({
          status: 500,
          json: { code: "CONNECTOR_OPERATION_FAILED", message: "raw" },
        })
      : route.fallback(),
  );
  await page.goto("/connections");
  await page.getByRole("button", { name: "연결한 메모 끊기" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "끊기" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText(
    "연결한 메모 끊기가 끝나지 않았어요. 다시 끊기를 눌러 주세요.",
  );
});

test("플러그인 목록을 읽지 못해도 저장한 로그인은 보이고 끊을 수 있다", async ({
  page,
}) => {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ status: 503, json: { code: "UPSTREAM_UNAVAILABLE", message: "raw" } }),
  );
  await page.route("**/api/browser/saved-logins", (route) =>
    route.fulfill({ json: SAVED }),
  );
  await page.goto("/connections");
  await expect(page.getByText(/서비스 목록을 읽지 못했어요/)).toBeVisible();
  await expect(page.getByTestId("saved-login")).toHaveCount(1);
  await expect(page.getByRole("button", { name: "네이버 끊기" })).toBeEnabled();
  await expect(page.getByTestId("deleted-saved-login")).toHaveCount(1);
});

test("내 브라우저 화면에는 저장한 로그인 목록이 없다", async ({ page }) => {
  await page.route("**/api/browser", (route) =>
    route.fulfill({
      json: { enabled: true, exists: false, idleTimeoutSeconds: 600 },
    }),
  );
  await page.goto("/browser");
  await expect(page.getByRole("main")).toBeVisible();
  await expect(page.getByText("저장한 로그인")).toHaveCount(0);
});
