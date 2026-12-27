import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { openAccountMenu } from "./helpers.ts";
import { TEST_EMAIL } from "./settings.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

// 설정 「계정」 묶음의 로그아웃을 본다(docs/features/chat/app-shell/spec.md 의 REQ6, docs/features/chat/single-chat-ui/spec.md 의 REQ4). 세션은 테스트마다 자기 context 에만 있다.

async function createConversation(page: Page, title: string): Promise<string> {
  const response = await page.request.post("/api/chat", {
    data: { text: title, agentCode: "browser" },
  });
  expect(response.ok()).toBeTruthy();
  return ((await response.json()) as { conversationId: string }).conversationId;
}

/** 기본 검사 사용자로 이 context 에 세션을 다시 넣는다. 세션 쿠키는 테스트마다 자기 context 에만 있다. */
const TEST_USER = { email: TEST_EMAIL, name: "브라우저 테스트" };

test("로그아웃은 우리 화면에서 성공했을 때만 끝나고 뒤로 가기와 저장한 주소로는 화면이 열리지 않는다 @both", async ({
  page,
  context,
}, testInfo) => {
  const title = `로그아웃 전 대화 ${Date.now()}`;
  const id = await createConversation(page, title);
  await test.step("다른 출처에서 보낸 로그아웃 요청은 거절하고 로그인은 그대로다", async () => {
    for (const origin of ["https://other.example", "null"]) {
      const response = await page.request.post("/signout", {
        headers: { origin },
      });
      expect(response.status(), origin).toBe(403);
    }
    await page.goto("/");
    await expect(page).toHaveURL(new RegExp(`/chat/${id}$`));
  });

  await openAccountMenu(page, testInfo);
  for (const failure of ["500", "끊김"] as const) {
    await test.step(`로그아웃 요청이 ${failure} 이면 안내가 보이고 화면은 그대로다`, async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      // 앞 실패의 안내가 남아 있어, 이번 요청이 실패한 것을 먼저 확인한다.
      let tried = 0;
      await page.route("**/signout", (route) => {
        tried += 1;
        return failure === "500"
          ? route.fulfill({ status: 500 })
          : route.abort("internetdisconnected");
      });
      const signOut = page.getByRole("button", { name: "로그아웃" });
      await signOut.click();
      await expect.poll(() => tried).toBe(1);
      await expect(
        page.getByRole("alert").filter({ hasText: "로그아웃하지 못했어요" }),
      ).toBeVisible();
      await expect(signOut).toBeEnabled();
      await expect(page).toHaveURL(/\/settings$/);
    });
  }

  await test.step("로그아웃하면 로그인 화면으로 가고 뒤로 가기와 저장한 주소로는 화면이 열리지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.getByRole("button", { name: "로그아웃" }).click();
    await expect(page).toHaveURL(/\/signin$/);

    await page.goBack();
    await expect(page).toHaveURL(/\/signin$/);
    await page.goto(`/chat/${id}`);
    await expect(page).toHaveURL(/\/signin$/);

    // 데이터는 지워지지 않는다. 같은 사용자로 다시 들어오면 기본 대화가 그대로다.
    await setSession(context, TEST_USER);
    await page.goto("/");
    await expect(page).toHaveURL(new RegExp(`/chat/${id}$`));
    await expect(page.getByTestId("user-message").first()).toContainText(title);
  });
});

test("로그아웃은 다른 브라우저의 로그인을 풀지 않는다 @both", async ({
  browser,
  page,
}, testInfo) => {
  const other = await browser.newContext();
  try {
    await setSession(other, TEST_USER);
    await page.goto("/");
    await openAccountMenu(page, testInfo);
    await page.getByRole("button", { name: "로그아웃" }).click();
    await expect(page).toHaveURL(/\/signin$/);

    const otherPage = await other.newPage();
    await otherPage.goto("/");
    await expect(otherPage).toHaveURL(CONVERSATION_URL);
  } finally {
    await other.close();
  }
});

test("bfcache 에서 돌아온 문서는 세션이 있으면 그대로 두고 없으면 다시 읽는다 @both", async ({
  context,
  page,
}) => {
  type Marked = Window & { beforeReload?: boolean };
  const restore = () =>
    page.evaluate(() =>
      window.dispatchEvent(
        new PageTransitionEvent("pageshow", { persisted: true }),
      ),
    );
  await page.goto("/");
  await page.evaluate(() => {
    (window as Marked).beforeReload = true;
  });
  // 세션이 있으면 다시 읽지 않아 쓰던 글과 스크롤이 남는다.
  const sessionRead = page.waitForResponse(
    (response) => new URL(response.url()).pathname === "/api/auth/session",
  );
  await restore();
  await sessionRead;
  expect(await page.evaluate(() => (window as Marked).beforeReload)).toBe(true);

  // 로그아웃된 브라우저에서 돌아온 문서는 다시 읽고 로그인 화면으로 간다.
  await context.clearCookies();
  const reloaded = page.waitForEvent("load");
  await restore();
  await reloaded;
  await expect(page).toHaveURL(/\/signin$/);
});
