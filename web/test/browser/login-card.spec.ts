import { expect, test } from "./fixtures.ts";
import { fakeScreen, FRAME } from "./fake-screen.ts";
import { routeHandoffEvents } from "./helpers.ts";

const ID = "0190f5b4-0000-7000-8000-0000000000aa";
const TAB = "ABC123";
const HANDOFF = {
  handoffId: ID,
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "LOGIN",
  tab: TAB,
  createdAt: "2026-11-10T00:00:00Z",
};

test("로그인 카드는 원래 답 아래에 원격 화면을 열고 완료하면 대화를 한 번 이어 간다", async ({
  page,
}, testInfo) => {
  const fake = await fakeScreen(page);
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  expect(typeof executionId).toBe("number");

  let open = true;
  const closes: unknown[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: open ? [{ ...HANDOFF, originExecutionId: executionId }] : [],
      }),
  );
  await page.route(`**/handoffs/${ID}/close`, (route) => {
    closes.push(route.request().postDataJSON());
    open = false;
    return route.fulfill({ json: { result: "CONTINUE" } });
  });

  await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
  const row = page.getByTestId("assistant-message").last();
  const card = row.getByTestId("login-card");
  await expect(card).toContainText("로그인이 필요해요");
  await expect(card).toContainText("네이버 쇼핑");
  // 로그인 카드는 답 아래 카드의 공통 틀을 쓴다(chat-service-connection spec REQ11).
  await expect(card).toHaveAttribute("data-card-frame", "");
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await expect(page.getByTestId("task-progress")).toHaveCount(0);
  await expect(page).not.toHaveURL(/handoff=/);
  await card.getByRole("button", { name: "화면 보기" }).click();

  const screen = card.getByTestId("login-card-screen");
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  const initialScreen = [
    ["frame", { data: FRAME, width: 400, height: 600 }],
    [
      "tabs",
      [
        {
          id: "OTHER",
          title: "다른 탭",
          url: "https://example.org",
          active: true,
        },
        {
          id: TAB,
          title: "로그인 탭",
          url: "https://example.com/login",
          active: false,
        },
      ],
    ],
  ] satisfies Parameters<typeof fake.push>[0];
  await fake.push(initialScreen);
  await expect.poll(() => fake.inputs).toContainEqual({ type: "tab", id: TAB });
  await expect(screen).toHaveCSS(
    "position",
    testInfo.project.name === "desktop" ? "static" : "fixed",
  );
  await fake.push([["closed", { reason: "replaced" }]]);
  await screen.getByRole("button", { name: "다시 열기" }).click();
  await expect.poll(fake.opens).toHaveLength(2);
  await fake.push(initialScreen);
  await expect
    .poll(() => fake.inputs.filter((input) => input.type === "tab"))
    .toEqual([{ type: "tab", id: TAB }, { type: "tab", id: TAB }]);
  await screen.getByRole("button", { name: "다 했어요" }).click();

  await expect(page.getByTestId("login-card")).toHaveCount(0);
  await expect(page.getByTestId("user-message").last()).toContainText(
    "로그인을 마쳤어요",
  );
  expect(closes).toEqual([{ outcome: "DONE" }]);
});

test("답이 보이지 않는 로그인 카드는 대화 흐름 끝에 남는다", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = await created.json();
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) => route.fulfill({ json: [HANDOFF] }),
  );

  await page.goto(`/chat/${conversationId}`);

  await expect(
    page.getByTestId("message-scroll").getByTestId("login-card"),
  ).toHaveCount(1);
  await expect(
    page.getByTestId("assistant-message").last().getByTestId("login-card"),
  ).toHaveCount(0);
});

test("보던 중 생긴 로그인 카드로 이동하고, 같은 알림을 다시 열어도 이동한다", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  let open = false;
  await page.addInitScript(() => {
    const scroll = Element.prototype.scrollIntoView;
    Element.prototype.scrollIntoView = function (options) {
      if (this instanceof HTMLElement && this.dataset.testid === "login-card") {
        this.dataset.scrolls = String(Number(this.dataset.scrolls ?? 0) + 1);
      }
      scroll.call(this, options);
    };
  });
  const events = await routeHandoffEvents(page, conversationId);
  const endpoint = `**/api/chat/conversations/${conversationId}/handoffs`;
  await page.route(endpoint, (route) =>
    route.fulfill({ json: open ? [{ ...HANDOFF, originExecutionId: executionId }] : [] }),
  );
  const loaded = page.waitForResponse(endpoint);
  await page.goto(`/chat/${conversationId}`);
  const firstRead = await loaded;
  await firstRead.finished();
  await expect(page.getByTestId("assistant-message").last()).toBeVisible();

  open = true;
  await events.bump();
  const card = page.getByTestId("login-card");
  await expect(card).toHaveAttribute("data-scrolls", "1");

  for (const count of [2, 3]) {
    await page.evaluate((id) => {
      const url = new URL(window.location.href);
      url.searchParams.set("handoff", id);
      window.history.pushState(null, "", url);
    }, conversationId);
    await expect(card).toHaveAttribute("data-scrolls", String(count));
    await expect(page).not.toHaveURL(/handoff=/);
  }
});
