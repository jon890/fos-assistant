import {
  CONNECTION_DEFAULTS,
  CONNECTOR_DEFAULTS,
} from "./connector-fixture.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { asPage } from "./message-pages.ts";

/**
 * 「외부 서비스 연결」 화면의 한 목록과 필터, 대화로 가는 「연결하기」 다(chat-service-connection spec REQ4, DECISION16, DECISION94,
 * DECISION95). 끊기와 펼친 줄의 내용은 `saved-logins.spec.ts` 가 본다. 맨 아래 브라우저 칸과 없앤 「내 브라우저」 화면의 옛 주소는
 * handoff-screen 스펙 REQ9, REQ10 이다.
 */

function plugin(
  id: string,
  title: string,
  myStatus: string,
  extra: Record<string, unknown> = {},
) {
  return {
    ...CONNECTOR_DEFAULTS,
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

/** 브라우저가 있고 꺼져 있는 상태다. 스위치는 꺼져 있다. */
const BROWSER = {
  enabled: true,
  exists: true,
  status: "STOPPED",
  lastError: null,
  startedAt: null,
  lastActiveAt: null,
  idleTimeoutSeconds: 600,
  agentControl: { enabled: false, adminAllowed: true },
};

async function fakeRoutes(page: Page) {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: CONNECTORS }),
  );
  await page.route("**/api/browser", (route) =>
    route.fulfill({ json: BROWSER }),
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

test("플러그인 카드에서 연결을 부탁하거나 상세로 가고 확인을 거쳐 끊는다", async ({
  page,
}) => {
  await test.step("연결 안 한 플러그인의 연결하기를 누르면 대화 탭에서 그 서비스 연결을 부탁한 말풍선이 보인다", async () => {
    await fakeRoutes(page);
    await page.goto("/connections");
    const card = page
      .getByTestId("connector-card")
      .filter({ hasText: "새 메일" });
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

  await test.step("연결한 플러그인 카드를 누르면 연결 하나의 화면으로 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeRoutes(page);
    await page.goto("/connections");
    await page
      .getByTestId("connector-card")
      .filter({ hasText: "연결한 메모" })
      .getByRole("link", { name: "연결한 메모" })
      .click();
    await expect(page).toHaveURL(/\/connections\/demo-ready$/);
  });

  await test.step("연결한 플러그인의 끊기는 확인 창을 거쳐 연결 해제를 보내고 목록을 다시 읽어 연결하기로 바꾼다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
          ...CONNECTION_DEFAULTS,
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
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "끊기" })
      .click();
    await expect(page.getByRole("alertdialog")).toHaveCount(0);
    expect(deleted).toBe(1);
    await expect(card.getByTestId("connector-disconnect")).toHaveCount(0);
    await expect(card.getByTestId("connector-action")).toBeVisible();
    // 브라우저로 로그인하지 않는 플러그인은 브라우저 안내를 보이지 않는다
    await expect(page.getByTestId("browser-login-kept")).toHaveCount(0);
  });

  await test.step("브라우저로 로그인하는 플러그인을 끊으면 로그인이 남는다고 알리고 링크가 같은 화면의 브라우저 칸으로 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeRoutes(page);
    await page.route("**/api/connectors", (route) =>
      route.fulfill({
        json: CONNECTORS.map((item) => ({
          ...item,
          ownerBrowser: item.id === "demo-ready",
        })),
      }),
    );
    await page.route("**/api/connections/demo-ready", (route) =>
      route.request().method() === "DELETE"
        ? route.fulfill({
            json: {
              ...CONNECTION_DEFAULTS,
              connectorId: "demo-ready",
              status: "DISCONNECTED",
              secretPrefixes: {},
              values: {},
              checkedAt: null,
              bindings: [],
              undeclaredTools: 0,
            },
          })
        : route.fallback(),
    );
    await page.goto("/connections");
    const kept = page.getByTestId("browser-login-kept");
    await page.getByRole("button", { name: "연결한 메모 끊기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "끊기" })
      .click();
    await expect(kept).toContainText("비서 브라우저의 로그인은 그대로 남아요.");
    await kept.getByRole("link", { name: "브라우저 로그인 관리" }).click();
    await expect(page).toHaveURL(/\/connections#browser$/);
    await expect(
      page
        .getByTestId("browser-section")
        .getByRole("button", { name: "모든 사이트에서 로그아웃" }),
    ).toBeInViewport();
  });

  await test.step("플러그인 끊기가 에이전트에서 떼다 멈추면 다시 끊기를 누르라고 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "끊기" })
      .click();
    await expect(page.getByRole("main").getByRole("alert")).toHaveText(
      "연결한 메모 끊기가 끝나지 않았어요. 다시 끊기를 눌러 주세요.",
    );
  });
});

test("연결 목록은 고른 필터에 맞는 플러그인과 저장한 로그인만 보인다", async ({
  page,
}) => {
  await test.step("전체는 플러그인 등급 구역 뒤에 저장한 로그인을 두고 맨 아래에 지운 로그인의 기록을 보인다", async () => {
    await fakeRoutes(page);
    await page.goto("/connections");
    const rows = shown(page);
    await expect(rows.plugins).toHaveCount(4);
    await expect(rows.saved).toHaveCount(1);
    await expect(rows.deleted).toHaveCount(1);
    await expect(
      page.getByTestId("connection-filter").filter({ hasText: "전체" }),
    ).toHaveAttribute("aria-current", "page");

    // 화면 순서: 플러그인 구역, 저장한 로그인, 지운 로그인의 기록, 브라우저 칸
    const headings = await page
      .getByRole("main")
      .getByRole("heading", { level: 2 })
      .allTextContents();
    expect(headings).toEqual([
      "안정",
      "저장한 로그인",
      "지운 로그인의 기록",
      "브라우저",
    ]);
  });

  await test.step("연결함은 다시 연결이 필요한 것까지 연결한 플러그인과 저장한 로그인만 보이고 새로 고쳐도 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeRoutes(page);
    await page.goto("/connections");
    await page
      .getByTestId("connection-filter")
      .filter({ hasText: /^연결함$/ })
      .click();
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

  await test.step("연결 안 함은 연결할 수 있는데 아직 연결하지 않은 플러그인만 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeRoutes(page);
    await page.goto("/connections?filter=not_connected");
    const rows = shown(page);
    await expect(rows.plugins).toHaveCount(1);
    await expect(rows.plugins).toContainText("새 메일");
    await expect(rows.saved).toHaveCount(0);
    await expect(rows.deleted).toHaveCount(0);
  });

  await test.step("모르는 필터 값은 전체로 읽는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeRoutes(page);
    await page.goto("/connections?filter=everything");
    await expect(
      page.getByTestId("connection-filter").filter({ hasText: "전체" }),
    ).toHaveAttribute("aria-current", "page");
    await expect(shown(page).plugins).toHaveCount(4);
  });

  await test.step("플러그인 목록을 읽지 못해도 저장한 로그인은 보이고 끊을 수 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.route("**/api/connectors", (route) =>
      route.fulfill({
        status: 503,
        json: { code: "UPSTREAM_UNAVAILABLE", message: "raw" },
      }),
    );
    await page.route("**/api/browser/saved-logins", (route) =>
      route.fulfill({ json: SAVED }),
    );
    await page.goto("/connections");
    await expect(page.getByText(/서비스 목록을 읽지 못했어요/)).toBeVisible();
    await expect(page.getByTestId("saved-login")).toHaveCount(1);
    await expect(
      page.getByRole("button", { name: "네이버 끊기" }),
    ).toBeEnabled();
    await expect(page.getByTestId("deleted-saved-login")).toHaveCount(1);
  });
});

test("브라우저 칸은 옛 주소와 알림에서도 찾아가고 확인한 뒤에만 로그아웃한다 @both", async ({
  page,
}, testInfo) => {
  await test.step("없앤 「내 브라우저」 화면의 옛 주소는 검색어를 버리고 외부 서비스 연결 화면의 브라우저 칸으로 간다", async () => {
    await fakeRoutes(page);
    await page.goto("/browser?tab=x&url=https%3A%2F%2Fexample.com");
    await expect(page).toHaveURL(/\/connections#browser$/);
    await expect(
      page
        .getByTestId("browser-section")
        .getByRole("heading", { name: "브라우저" }),
    ).toBeInViewport();
  });

  await test.step("브라우저를 꺼 둔 알림 줄의 「브라우저 설정」 은 목록을 늦게 읽어도 연결 화면의 브라우저 칸을 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    let release: () => void = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    await page.route("**/api/connectors", async (route) => {
      await held;
      await route.fulfill({ json: CONNECTORS });
    });
    await page.route("**/api/browser/saved-logins", (route) =>
      route.fulfill({ json: SAVED }),
    );
    await page.route("**/api/browser", (route) =>
      route.fulfill({ json: BROWSER }),
    );
    await openRoomWithLine(
      page,
      "비서가 내 브라우저를 쓰지 않게 꺼 두셨어요. [브라우저 설정](/connections#browser)",
    );

    const link = page.getByTestId("room-notice-link");
    await expect(link).toHaveText("브라우저 설정");
    await link.click();
    await expect(page).toHaveURL(/\/connections#browser$/);
    release();
    await expect(page.getByTestId("connector-card")).toHaveCount(4);
    await expect(
      page
        .getByTestId("browser-section")
        .getByRole("heading", { name: "브라우저" }),
    ).toBeInViewport();
  });

  await test.step("맨 아래 브라우저 칸에는 「에이전트가 이 브라우저를 쓰게 하기」 스위치와 「모든 사이트에서 로그아웃」 만 있고, 확인 뒤에만 브라우저 지우기를 한 번 보낸다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeRoutes(page);
    const deletes: string[] = [];
    const controls: unknown[] = [];
    await page.route("**/api/browser", (route) => {
      if (route.request().method() === "DELETE")
        deletes.push(route.request().url());
      return route.fulfill({ json: BROWSER });
    });
    await page.route("**/api/browser/agent-control", (route) => {
      controls.push(route.request().postDataJSON());
      return route.fulfill({
        json: {
          ...BROWSER,
          agentControl: { enabled: true, adminAllowed: true },
        },
      });
    });
    await page.goto("/connections");

    // 헤더의 「내 브라우저」 링크는 없다(handoff-screen 스펙 REQ9)
    await expect(
      page.getByRole("main").getByRole("link", { name: "내 브라우저" }),
    ).toHaveCount(0);
    const section = page.getByTestId("browser-section");
    await expect(
      section.getByRole("heading", { name: "브라우저" }),
    ).toBeVisible();
    const switcher = section.getByRole("switch", {
      name: "에이전트가 이 브라우저를 쓰게 하기",
    });
    await expect(switcher).toBeVisible();
    // 만들기, 켜기, 끄기, 화면 열기 단추는 어디에도 없다
    await expect(section.getByRole("button")).toHaveText([
      "모든 사이트에서 로그아웃",
    ]);
    await expect(
      page.getByRole("button", {
        name: /브라우저 만들기|^켜기$|^끄기$|화면 열기/,
      }),
    ).toHaveCount(0);

    await switcher.click();
    await expect.poll(() => controls).toEqual([{ enabled: true }]);
    await expect(switcher).toBeChecked();

    await section
      .getByRole("button", { name: "모든 사이트에서 로그아웃" })
      .click();
    const dialog = page.getByRole("alertdialog", {
      name: "모든 사이트에서 로그아웃할까요?",
    });
    await expect(dialog).toContainText("저장한 로그인은 남아요.");
    await dialog.getByRole("button", { name: "취소" }).click();
    await expect(dialog).toHaveCount(0);
    expect(deletes).toEqual([]);

    await section
      .getByRole("button", { name: "모든 사이트에서 로그아웃" })
      .click();
    await dialog.getByRole("button", { name: "로그아웃", exact: true }).click();
    await expect(dialog).toHaveCount(0);
    expect(deletes).toHaveLength(1);
  });

  await test.step("브라우저 칸은 기능이 꺼졌으면 없고, 브라우저가 없거나 켜는 중이면 로그아웃을 누를 수 없으며, 읽기나 로그아웃에 실패하면 문장으로 알린다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeRoutes(page);
    let answer: { status: number; json: unknown } = {
      status: 200,
      json: { enabled: false },
    };
    await page.route("**/api/browser", (route) =>
      route.request().method() === "DELETE"
        ? route.fulfill({
            status: 409,
            json: { code: "BROWSER_BUSY", message: "busy" },
          })
        : route.fulfill(answer),
    );
    const section = page.getByTestId("browser-section");
    const logOut = section.getByRole("button", {
      name: "모든 사이트에서 로그아웃",
    });

    await page.goto("/connections");
    await expect(page.getByTestId("saved-login")).toHaveCount(1);
    await expect(section).toHaveCount(0);

    answer = {
      status: 200,
      json: { enabled: true, exists: false, idleTimeoutSeconds: 600 },
    };
    await page.reload();
    await expect(logOut).toBeDisabled();

    answer = { status: 200, json: { ...BROWSER, status: "STARTING" } };
    await page.reload();
    await expect(logOut).toBeDisabled();

    answer = { status: 500, json: { code: "INTERNAL", message: "x" } };
    await page.reload();
    await expect(section.getByRole("alert")).toContainText(
      "브라우저 상태를 읽지 못했어요.",
    );

    answer = { status: 200, json: BROWSER };
    await section.getByRole("button", { name: "다시 읽기" }).click();
    await logOut.click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "로그아웃", exact: true })
      .click();
    await expect(section.getByRole("alert")).toBeVisible();
    await expect(section.getByRole("alert")).not.toContainText("BROWSER_BUSY");
  });

  await test.step("브라우저 칸을 켜는 중에 열면 다 켜질 때까지 상태를 다시 읽어 로그아웃 단추가 풀린다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeRoutes(page);
    let answer: unknown = { ...BROWSER, status: "STARTING" };
    let reads = 0;
    await page.route("**/api/browser", (route) => {
      reads += 1;
      return route.fulfill({ json: answer });
    });
    const logOut = page
      .getByTestId("browser-section")
      .getByRole("button", { name: "모든 사이트에서 로그아웃" });

    await page.goto("/connections");
    await expect(logOut).toBeDisabled();
    answer = BROWSER;
    await expect(logOut).toBeEnabled();
    expect(reads).toBeGreaterThanOrEqual(2);
  });
});

/** 기본 대화가 아닌 새 대화를 만들고 그 이력 끝에 서버가 남기는 모양의 알림 줄을 더한다. */
async function openRoomWithLine(page: Page, content: string) {
  const created = await page.request.post("/api/chat", {
    data: { text: `브라우저 설정 링크 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Record<
        string,
        unknown
      >[];
      const line = {
        ...turns[0],
        id: 9_000_000_101,
        role: "SYSTEM",
        content,
        senderName: null,
        executionId: null,
        status: null,
        replacesMessageId: null,
        delegations: [],
        deliveredResults: [],
        attachments: [],
        artifacts: [],
        reply: null,
        notice: null,
      };
      await route.fulfill({ response, json: asPage([...turns, line]) });
    },
  );
  await page.goto(`/chat/${conversationId}`);
}
