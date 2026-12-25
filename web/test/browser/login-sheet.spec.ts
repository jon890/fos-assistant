import type { Page } from "@playwright/test";
import { expect, test } from "./fixtures.ts";
import { openSheet } from "./login-input.ts";

/*
 * 1024px 보다 좁은 화면에서 로그인 카드의 칸을 누르면 여는 전체 화면 입력창이다. 근거는
 * docs/features/browser/in-chat-login/spec.md 의 REQ40, DECISION113, DECISION114 와 design.md 의 「PR11 휴대폰 전체 화면 입력창」 이다.
 */

const ID = "0190f5b4-0000-7000-8000-0000000000ac";
const TAB = "ABC123";
const STATE = {
  site: "coupang.com",
  siteName: "coupang.com",
  step: "CREDENTIALS",
  fields: ["username", "password"],
  notice: null,
  tab: TAB,
};
/** 서버가 잘라 보낸 그림 글자 그림이다. 1x1 PNG 다. */
const CAPTCHA_PNG =
  "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

/** 대화와 펼친 로그인 카드를 준비한다. 제출은 `answer` 로 답하고 받은 본문을 모은다. */
async function card(page: Page, first: object, answer: object = first) {
  const created = await page.request.post("/api/chat", {
    data: { text: "쿠팡 주문 목록 보여 줘", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  const posts: unknown[] = [];
  let current = first;
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: [
          {
            handoffId: ID,
            connectorId: "coupang",
            connectorTitle: "쿠팡",
            need: "LOGIN",
            tab: TAB,
            createdAt: "2026-12-12T00:00:00Z",
            originExecutionId: executionId,
          },
        ],
      }),
  );
  await page.route(`**/handoffs/${ID}/login`, (route) => {
    if (route.request().method() === "POST") {
      posts.push(route.request().postDataJSON());
      current = answer;
    }
    return route.fulfill({ json: current });
  });
  await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
  const login = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("login-card");
  await expect(login).toHaveAttribute("data-expanded", "true");
  return { login, posts };
}

test.describe("좁은 화면", () => {
  test.skip(
    ({ viewport }) => (viewport?.width ?? 1280) >= 1024,
    "입력창은 1024px 보다 좁은 화면에서만 연다",
  );

  test("로그인 칸은 화면 전체 입력창으로 받고 닫아도 글자를 남기며 카드와 같이 제출한다 @both", async ({
    page,
  }) => {
    await test.step("칸을 누르면 미리 그려 둔 입력창이 화면 전체를 덮어 하단 메뉴를 숨기고 누른 칸에 초점을 주며, 자동 완성 이름과 비밀번호 「보기」 를 둔다", async () => {
      const { login } = await card(page, STATE);
      const sheet = page.getByTestId("login-sheet");
      // 칸을 누르기 전부터 숨긴 채 그려 두어 누른 뒤 새로 만들지 않는다(rule-61)
      await expect(sheet).toBeHidden();
      await sheet.evaluate((element) => {
        (element as HTMLElement & { __first?: boolean }).__first = true;
      });
      await expect(page.locator("[data-tab-bar]").first()).toBeVisible();

      await openSheet(page, login, "비밀번호");
      expect(
        await sheet.evaluate(
          (element) => (element as HTMLElement & { __first?: boolean }).__first,
        ),
      ).toBe(true);
      await expect(sheet.getByLabel("비밀번호")).toBeFocused();
      await expect(page.locator("[data-tab-bar]").first()).toBeHidden();
      const viewport = page.viewportSize();
      const box = await sheet.boundingBox();
      expect(box?.width).toBe(viewport?.width);
      expect(box?.height).toBe(viewport?.height);
      await expect(sheet).toContainText("coupang.com 로그인");
      await expect(sheet.getByLabel("아이디")).toHaveAttribute(
        "autocomplete",
        "username",
      );
      await expect(sheet.getByLabel("비밀번호")).toHaveAttribute(
        "autocomplete",
        "current-password",
      );
      await sheet.getByLabel("비밀번호").fill("fos-test-secret-Wb1");
      await sheet.getByRole("button", { name: "보기" }).click();
      await expect(sheet.getByLabel("비밀번호")).toHaveAttribute(
        "type",
        "text",
      );
      // 입력창이 열린 동안 카드의 칸은 글자를 받지 않는 자리다
      await expect(login.getByLabel("아이디")).toHaveAttribute("readonly", "");
    });

    await test.step("닫기, Esc, 뒤로 가기는 제출하지 않고 넣던 글자를 카드 칸에 남긴다", async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      const { login, posts } = await card(page, STATE);
      const sheet = await openSheet(page, login, "아이디");
      await sheet.getByLabel("아이디").fill("fos-test-user");
      await sheet.getByRole("button", { name: "닫기" }).click();
      await expect(sheet).toBeHidden();
      await expect(login.getByLabel("아이디")).toHaveValue("fos-test-user");

      await openSheet(page, login, "비밀번호");
      await sheet.getByLabel("비밀번호").fill("fos-test-secret-Wb1");
      await page.keyboard.press("Escape");
      await expect(sheet).toBeHidden();
      await expect(login.getByLabel("비밀번호")).toHaveValue(
        "fos-test-secret-Wb1",
      );

      await openSheet(page, login, "아이디");
      await page.goBack();
      await expect(sheet).toBeHidden();
      await expect(login).toBeVisible();
      expect(posts).toEqual([]);
    });

    await test.step("입력창의 주 단추는 카드와 같이 제출하고 입력창을 닫아 카드가 한 줄로 접힌다", async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      const { login, posts } = await card(page, STATE, {
        ...STATE,
        step: "WORKING",
        fields: [],
        working: "credentials",
      });
      const sheet = await openSheet(page, login, "아이디");
      await sheet.getByLabel("아이디").fill("fos-test-user");
      await sheet.getByLabel("비밀번호").fill("fos-test-secret-Wb1");
      await sheet.getByRole("button", { name: "coupang.com로 로그인" }).click();

      await expect(sheet).toHaveCount(0);
      await expect(login.getByTestId("login-card-working")).toContainText(
        "coupang.com 로그인 정보를 확인했어요. 로그인해 볼게요.",
      );
      expect(posts).toEqual([
        {
          username: "fos-test-user",
          password: "fos-test-secret-Wb1",
          site: "coupang.com",
        },
      ]);
    });

    await test.step("인증번호, 보안 질문, 그림 글자도 같은 입력창으로 받고 칸에 딸린 질문 글과 그림, 「다른 그림」 을 함께 보인다", async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      const { login } = await card(page, {
        ...STATE,
        step: "CAPTCHA",
        fields: ["captcha"],
        captcha: { image: CAPTCHA_PNG, refresh: "0123456789abcdef" },
        siteMessage: "영수증의 총 금액은 얼마인가요?",
      });
      // 그림 글자 칸의 이름은 판단이 옮긴 화면의 물음이다
      const sheet = await openSheet(
        page,
        login,
        "영수증의 총 금액은 얼마인가요?",
      );
      await expect(sheet.getByTestId("login-card-captcha")).toBeVisible();
      await expect(
        sheet.getByRole("button", { name: "다른 그림" }),
      ).toBeVisible();
      await expect(sheet.getByRole("button", { name: "확인" })).toBeVisible();
    });

    await test.step("보안 질문은 질문 글과 답 칸을 입력창에 보인다", async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      const { login } = await card(page, {
        ...STATE,
        step: "QUESTION",
        fields: ["answer"],
        question: "가장 좋아하는 선생님 이름은?",
      });
      const sheet = await openSheet(
        page,
        login,
        "가장 좋아하는 선생님 이름은?",
      );
      await expect(sheet.getByTestId("login-card-question")).toHaveText(
        "가장 좋아하는 선생님 이름은?",
      );
    });

    await test.step("인증번호 칸도 입력창으로 받는다", async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      const { login } = await card(page, {
        ...STATE,
        step: "CODE",
        fields: ["code"],
      });
      const sheet = await openSheet(page, login, "인증번호");
      await expect(sheet.getByLabel("인증번호")).toHaveAttribute(
        "autocomplete",
        "one-time-code",
      );
    });
  });
});

test("1024px 보다 좁으면 768px 이상 태블릿 폭에서도 입력창을 열고, 1024px 이상은 카드 칸에 바로 넣는다 @both", async ({
  page,
}) => {
  await page.setViewportSize({ width: 800, height: 900 });
  const { login } = await card(page, STATE);
  const sheet = await openSheet(page, login, "아이디");
  await expect(sheet).toBeVisible();
  await sheet.getByRole("button", { name: "닫기" }).click();

  await page.setViewportSize({ width: 1280, height: 900 });
  await expect(page.getByTestId("login-sheet")).toHaveCount(0);
  await login.getByLabel("아이디").fill("fos-test-user");
  await expect(login.getByLabel("아이디")).toHaveValue("fos-test-user");
});
