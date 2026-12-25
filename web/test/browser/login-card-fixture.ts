import { expect } from "./fixtures.ts";

export const ID = "0190f5b4-0000-7000-8000-0000000000aa";
export const TAB = "ABC123";

export const HANDOFF = {
  handoffId: ID,
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "LOGIN",
  tab: TAB,
  createdAt: "2026-11-10T00:00:00Z",
};

export const STATE = {
  site: "naver.com",
  siteName: "네이버",
  step: "CREDENTIALS",
  fields: ["username", "password"],
  notice: null,
  tab: TAB,
};

/** 대화와 열린 로그인 카드를 준비하고, 칸 API 는 `answers` 차례대로 답한다. 받은 본문과 닫기 요청을 돌려준다. */
export async function cardWithLogin(
  page: import("@playwright/test").Page,
  first: object,
  answers: object[],
  expand = true,
) {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  let open = true;
  const posts: unknown[] = [];
  const closes: unknown[] = [];
  let current = first;
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: open ? [{ ...HANDOFF, originExecutionId: executionId }] : [],
      }),
  );
  await page.route(`**/handoffs/${ID}/login`, (route) => {
    if (route.request().method() === "POST") {
      posts.push(route.request().postDataJSON());
      current = answers.shift() ?? current;
    }
    return route.fulfill({ json: current });
  });
  await page.route(`**/handoffs/${ID}/close`, (route) => {
    closes.push(route.request().postDataJSON());
    open = false;
    return route.fulfill({ json: { result: "CONTINUE" } });
  });
  // 원격 화면은 서버가 지금 상태의 탭에 감지를 건 뒤 연다
  await page.route(`**/handoffs/${ID}/login/screen`, (route) =>
    route.fulfill({ json: { ...current, step: "UNKNOWN", fields: [] } }),
  );
  await page.goto(`/chat/${conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("login-card");
  // 사람이 할 것이 정해진 단계로 열리면 카드가 저절로 펼쳐진다
  const waiting =
    "step" in first &&
    [
      "METHOD",
      "HUMAN",
      "CODE",
      "QUESTION",
      "CAPTCHA",
      "CONSENT",
      "ACCOUNT",
    ].includes(first.step as string);
  if (waiting) {
    await expect(card).toHaveAttribute("data-expanded", "true");
    return { card, posts, closes };
  }
  const name = "siteName" in first ? first.siteName : STATE.siteName;
  await expect(card).toContainText(`${name} 로그인하기`);
  // 대화를 열 때 이미 있던 카드는 접혀 있다
  await expect(card).toHaveAttribute("data-expanded", "false");
  if (expand) await card.getByRole("button", { name: "로그인하기" }).click();
  return { card, posts, closes };
}

export const SETTLED = { ...STATE, step: "HUMAN", fields: [] };
