import type { Page } from "@playwright/test";
import { expect } from "./fixtures.ts";
import { resumeByServer } from "./server-resume.ts";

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
  page: Page,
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
  await page.route(`**/handoffs/${ID}/close`, async (route) => {
    closes.push(route.request().postDataJSON());
    open = false;
    await resumeByServer(
      page,
      conversationId,
      "로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
      executionId,
    );
    return route.fulfill({ json: { result: "RESUMED" } });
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
    ["HUMAN", "CODE", "QUESTION", "CAPTCHA", "CONSENT", "ACCOUNT"].includes(
      first.step as string,
    );
  if (waiting) {
    await expect(card).toHaveAttribute("data-expanded", "true");
    return { card, posts, closes };
  }
  // 제공자의 계정 화면으로 열린 카드는 제공자의 이름으로 부른다
  const { provider } = first as { provider?: object | null };
  const shown: { siteName?: string; publicSiteName?: string } =
    provider ?? first;
  const name = shown.publicSiteName ?? shown.siteName ?? STATE.siteName;
  await expect(card).toContainText(`${name} 로그인하기`);
  // 대화를 열 때 이미 있던 카드는 접혀 있다
  await expect(card).toHaveAttribute("data-expanded", "false");
  if (expand) await card.getByRole("button", { name: "로그인하기" }).click();
  return { card, posts, closes };
}

export const SETTLED = { ...STATE, step: "HUMAN", fields: [] };

/** 펼친 카드가 상태를 다시 읽는 간격이다. 화면의 `POLL_MS` 와 같다. */
export const POLL_MS = 2_000;

/**
 * 서버가 답할 카드 상태를 테스트가 바꾸게 한다. `show` 는 상태를 바꾸고 다시 읽기를 앞당긴다. 새 상태를 돌려준 뒤 한 번 더 읽을 때까지
 * 기다려, 돌아왔을 때는 앞 응답이 카드에 반영돼 있다. 값 넣기 요청은 앞의 대역이 받는다.
 */
export async function serveState(page: Page, first: object) {
  let current = first;
  // 지금 상태를 다 돌려준 횟수다. 상태를 바꾸기 전에 시작한 읽기는 세지 않는다.
  let served = 0;
  await page.route(`**/handoffs/${ID}/login`, async (route) => {
    if (route.request().method() === "POST") return route.fallback();
    const answer = current;
    await route.fulfill({ json: answer });
    if (answer === current) served += 1;
  });
  return async (next: object) => {
    current = { ...next };
    served = 0;
    for (const expected of [1, 2]) {
      await page.clock.runFor(POLL_MS);
      await expect.poll(() => served).toBeGreaterThanOrEqual(expected);
    }
  };
}
