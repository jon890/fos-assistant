import { ASK_CARD_PROBE } from "../../../test/e2e/fake-hermes.ts";
import { contrast, readDrawnPair } from "./color.ts";
import { conversationIdOf, expect, test } from "./fixtures.ts";
import { progressLine, todoEntry } from "./helpers.ts";

test("답 끝의 질문을 카드로 그리고 고른 답을 다음 메시지로 보낸다", async ({
  page,
}) => {
  await page.goto("/new");
  await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
  await page.getByRole("button", { name: "보내기", exact: true }).click();

  const card = page.getByTestId("ask-card");
  await expect(card).toBeVisible();
  await expect(page.getByTestId("assistant-message").last()).toContainText(
    "두 가지만 알려 줘",
  );
  // 태그가 글자로 새지 않는다.
  await expect(page.getByTestId("assistant-message").last()).not.toContainText(
    "<question",
  );

  const submit = card.getByTestId("ask-submit");
  await expect(submit).toBeDisabled();
  await card.getByRole("radio", { name: "행복담" }).check();
  await expect(submit).toBeDisabled();
  await card.getByRole("checkbox", { name: "국밥" }).check();
  await card.getByRole("checkbox", { name: "직접 입력" }).check();
  await card.getByRole("textbox", { name: "먹은 메뉴 직접 입력" }).fill("만두");
  await submit.click();

  await expect(page.getByTestId("user-message").last().locator("p")).toHaveText(
    "식당 이름: 행복담\n먹은 메뉴: 국밥, 만두",
  );
  // 답이 온 뒤 지난 카드에도 고른 답이 남고 누를 수 없다.
  await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  await expect(card.getByTestId("ask-submit")).toHaveCount(0);
  await expect(card.getByRole("radio", { name: "행복담" })).toBeDisabled();
  await expect(card.getByRole("radio", { name: "행복담" })).toBeChecked();
  await expect(card.getByRole("checkbox", { name: "국밥" })).toBeChecked();
  await expect(card.getByRole("checkbox", { name: "직접 입력" })).toBeChecked();
  await expect(card).toContainText("만두");

  await page.reload();
  const restored = page.getByTestId("ask-card");
  await expect(restored.getByRole("radio", { name: "행복담" })).toBeChecked();
  await expect(restored.getByRole("checkbox", { name: "국밥" })).toBeChecked();
  await expect(
    restored.getByRole("checkbox", { name: "직접 입력" }),
  ).toBeChecked();
  await expect(restored).toContainText("만두");
});

test("대기 줄이 멈춘 동안 고른 카드의 답은 입력창 글처럼 대기 말풍선이 된다", async ({
  page,
}) => {
  await page.goto("/new");
  await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  const card = page.getByTestId("ask-card");
  await expect(card).toBeVisible();

  // 멈춘 대기 줄을 응답 대역으로 둔다. 카드의 답은 입력창의 보내기와 같은 대기 경로로 간다(instant-bubble 스펙 REQ7).
  const held = { id: 91_000_001, text: "멈춘 글", createdAt: new Date().toISOString() };
  const items = [held];
  await page.route("**/api/chat/conversations/*/pending", async (route) => {
    if (route.request().method() === "GET")
      return route.fulfill({ json: { held: true, items } });
    const { text } = route.request().postDataJSON() as { text: string };
    const added = { id: 91_000_002, text, createdAt: new Date().toISOString() };
    items.push(added);
    return route.fulfill({ status: 201, json: { held: true, items, added } });
  });
  await page.reload();
  await expect(page.getByTestId("queued-bubble").locator("p")).toHaveText(["멈춘 글"]);

  await card.getByRole("radio", { name: "행복담" }).check();
  await card.getByRole("checkbox", { name: "국밥" }).check();
  await card.getByTestId("ask-submit").click();

  await expect(page.getByTestId("queued-bubble").locator("p")).toHaveText([
    "멈춘 글",
    "식당 이름: 행복담\n먹은 메뉴: 국밥",
  ]);
  await expect(page.getByTestId("queued-status")).toHaveCount(1);
  await expect(page.getByTestId("queued-status")).toContainText("멈춰 뒀어요");
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("두 밝기에서 고른 선택지의 설명 글자가 옅은 주색 바탕과 대비 4.5 이상이다", async ({
  page,
}) => {
  // 고른 선택지는 옅은 주색 바탕이다. 보조 글자는 그 위에서 4.1:1 이라 foreground-soft 로 쓴다(docs/features/chat/warm-companion/design.md DECISION13).
  await page.goto("/new");
  await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  const card = page.getByTestId("ask-card");
  await card.getByRole("radio", { name: /행복한 담벼락/ }).check();
  const option = card.getByTestId("ask-option").filter({ hasText: "행복한 담벼락" });
  const description = option.getByText("사진의 간판 글자");
  await expect(description).toBeVisible();

  for (const theme of ["light", "dark"] as const) {
    await option.evaluate((node, dark) => {
      document.documentElement.classList.toggle("dark", dark);
      for (const element of [node, ...node.querySelectorAll("*")])
        (element as HTMLElement).style.transition = "none";
    }, theme === "dark");
    const { color, background } = await readDrawnPair(description);
    expect(
      contrast(color, background),
      `${theme}: 설명 글자 ${color} / 바탕 ${background}`,
    ).toBeGreaterThanOrEqual(4.5);
  }
});

test("카드 대신 입력창으로 답해도 된다", async ({ page }) => {
  await page.goto("/new");
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill(ASK_CARD_PROBE);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  await expect(page.getByTestId("ask-card")).toBeVisible();
  // 블록이 닫히면 답이 끝나기 전에도 카드가 보인다. 답이 끝나 중지 단추가 사라진 뒤에 입력한다.
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0);

  await composer.fill("잘 모르겠어");
  await page.getByRole("button", { name: "보내기", exact: true }).click();

  await expect(page.getByTestId("user-message").last().locator("p")).toHaveText(
    "잘 모르겠어",
  );
  await expect(page.getByTestId("ask-submit")).toHaveCount(0);
  await expect(
    page.getByTestId("ask-card").getByRole("radio", { name: "행복담" }),
  ).not.toBeChecked();
});

test("보낸 답이 전송에 실패하면 카드를 다시 누를 수 있다", async ({ page }) => {
  await page.goto("/new");
  await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  const card = page.getByTestId("ask-card");
  await expect(card).toBeVisible();
  // 답이 끝난 뒤에 누른다. 답이 오는 동안 누른 답은 대기 메시지로 쌓여 아래에서 실패시킬 요청을 지나지 않는다.
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0);

  const conversationId = conversationIdOf(page.url());
  let sends = 0;
  let fallbackSends = 0;
  page.on("request", (request) => {
    if (
      request.method() === "POST" &&
      new URL(request.url()).pathname === "/api/chat"
    )
      fallbackSends++;
  });
  // Chromium 153에서는 마지막 times: 1 route를 해제하는 동안 바로 뒤의 복구 조회가 유실될 수 있다.
  // 첫 송신만 실패시키고 route는 유지해 실제 running·이력 조회와 사용자 재시도를 검사한다.
  await page.route("**/api/chat/stream", (route) => {
    sends++;
    if (sends > 1) return route.continue();
    return route.fulfill({
      status: 503,
      contentType: "application/json",
      body: JSON.stringify({ code: "HERMES_UNAVAILABLE", message: "down" }),
    });
  });
  await card.getByRole("radio", { name: "행복담" }).check();
  await card.getByRole("checkbox", { name: "국밥" }).check();
  await card.getByTestId("ask-submit").click();

  // 실패한 답이 치워지면 카드가 다시 마지막 답의 카드가 된다. 고른 것도 그대로 남는다.
  await expect(card.getByTestId("ask-submit")).toBeEnabled();
  await expect(card.getByRole("radio", { name: "행복담" })).toBeChecked();
  await expect(card.getByRole("checkbox", { name: "국밥" })).toBeChecked();
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  expect(conversationIdOf(page.url())).toBe(conversationId);
  expect(sends).toBe(1);
  expect(fallbackSends).toBe(0);
  const beforeRetry = await page.request.get(
    `/api/chat/conversations/${conversationId}/messages/page`,
  );
  expect(beforeRetry.ok()).toBeTruthy();
  expect(
    (await beforeRetry.json()).messages.map((message: { role: string }) => message.role),
  ).toEqual(["USER", "ASSISTANT"]);
  await card.getByTestId("ask-submit").click();
  await expect(page.getByTestId("user-message").last().locator("p")).toHaveText(
    "식당 이름: 행복담\n먹은 메뉴: 국밥",
  );
  await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  await expect(card.getByTestId("ask-submit")).toHaveCount(0);
  expect(sends).toBe(2);
  expect(fallbackSends).toBe(0);
});

test("수락한 카드 답의 응답이 유실되면 저장된 답을 복구하고 다시 보내지 않는다", async ({
  page,
}) => {
  await page.goto("/new");
  await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  const card = page.getByTestId("ask-card");
  await expect(card).toBeVisible();
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0);
  const conversationId = conversationIdOf(page.url());
  let sends = 0;
  let fallbackSends = 0;
  page.on("request", (request) => {
    if (
      request.method() === "POST" &&
      new URL(request.url()).pathname === "/api/chat"
    )
      fallbackSends++;
  });
  await page.route("**/api/chat/stream", async (route) => {
    sends++;
    // 실제 BFF와 backend가 카드 답을 저장하고 실행을 끝낸 뒤 중계 응답만 잃게 한다.
    const accepted = await route.fetch();
    expect(accepted.ok()).toBeTruthy();
    await route.fulfill({
      status: 503,
      contentType: "application/json",
      body: "{}",
    });
  });
  const draft = page.getByRole("textbox", { name: "메시지" });
  await draft.fill("이어 쓸 글");
  await card.getByRole("radio", { name: "행복담" }).check();
  await card.getByRole("checkbox", { name: "국밥" }).check();
  await card.getByTestId("ask-submit").click();
  await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0);
  await expect(card.getByTestId("ask-submit")).toHaveCount(0);
  await expect(card.getByRole("radio", { name: "행복담" })).toBeDisabled();
  await expect(card.getByRole("radio", { name: "행복담" })).toBeChecked();
  await expect(card.getByRole("checkbox", { name: "국밥" })).toBeChecked();
  await expect(draft).toHaveValue("이어 쓸 글");
  expect(conversationIdOf(page.url())).toBe(conversationId);
  expect(sends).toBe(1);
  expect(fallbackSends).toBe(0);
  const history = await page.request.get(
    `/api/chat/conversations/${conversationId}/messages/page`,
  );
  expect(history.ok()).toBeTruthy();
  expect(
    (await history.json()).messages.map((message: { role: string }) => message.role),
  ).toEqual(["USER", "ASSISTANT", "USER", "ASSISTANT"]);
  const pending = await page.request.get(
    `/api/chat/conversations/${conversationId}/pending`,
  );
  expect(pending.ok()).toBeTruthy();
  expect((await pending.json()).items).toHaveLength(0);
});

test("마지막 답의 묻는 카드는 「할 일」 탭에도 보이고 거기서 보낸 답이 다음 메시지로 간다", async ({
  page,
}) => {
  await page.goto("/new");
  await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0);

  // 묻는 카드로는 패널을 저절로 열지 않는다. 입력창 위 한 줄로 연다.
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  const summary = progressLine(page);
  await expect(summary).toHaveText("확인할 일 1건");
  await todoEntry(page).click();
  const tab = page.getByTestId("todo-tab-todo");
  const card = tab.getByTestId("ask-card");
  await expect(card).toBeVisible();
  await card.getByRole("radio", { name: "행복담" }).check();
  await card.getByRole("checkbox", { name: "국밥" }).check();
  await card.getByTestId("ask-submit").click();

  await expect(page.getByTestId("user-message").last().locator("p")).toHaveText(
    "식당 이름: 행복담\n먹은 메뉴: 국밥",
  );
  // 답하면 「할 일」 이 비어 패널이 닫히고, 지난 답의 카드는 탭에 다시 오지 않는다.
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  await expect(summary).toHaveCount(0);
  await expect(
    page.getByTestId("ask-card").first().getByRole("radio", { name: "행복담" }),
  ).toBeChecked();
});
