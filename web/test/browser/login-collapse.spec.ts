import type { Page, Route } from "@playwright/test";
import { expect, test } from "./fixtures.ts";
import { enterLogin } from "./login-input.ts";

/*
 * 로그인 카드를 제출하면 바로 한 줄로 접고, 서버가 뒤에서 로그인하는 동안(`WORKING`) 그 줄을 두며, 끝나면 "로그인했어요" 줄로 닫고 사람이
 * 할 단계에서 다시 펼치는 동작이다. 사이트 거부(`REJECTED`) 카드의 문구와 세 단추도 본다.
 * 근거는 docs/features/browser/in-chat-login/spec.md 의 REQ37, REQ38 과 design.md 의 「PR11 웹 카드」 다.
 */

const ID = "0190f5b4-0000-7000-8000-0000000000ab";
const TAB = "ABC123";
const HANDOFF = {
  handoffId: ID,
  connectorId: "coupang",
  connectorTitle: "쿠팡",
  need: "LOGIN",
  tab: TAB,
  createdAt: "2026-12-12T00:00:00Z",
};
const STATE = {
  site: "coupang.com",
  siteName: "coupang.com",
  step: "CREDENTIALS",
  fields: ["username", "password"],
  notice: null,
  tab: TAB,
};
const WORKING = {
  ...STATE,
  step: "WORKING",
  fields: [],
  working: "credentials",
};
const REJECTED = {
  ...STATE,
  step: "REJECTED",
  fields: [],
  screen: "primary",
  siteMessage: "데이터 요청에 실패 하였습니다.",
  saved: "unverified",
};
const LINE = "coupang.com 로그인 정보를 확인했어요. 로그인해 볼게요.";

type Calls = { posts: unknown[]; retries: number; screens: number };

/**
 * 대화와 로그인 카드를 준비한다. 카드 읽기(GET)는 `reads` 를 차례로 돌려주고 마지막 값에 머문다. 제출(POST)과 「다시 해 보기」 는
 * `hold` 가 풀릴 때까지 응답을 붙잡아, 응답 전에 카드가 접히는지 볼 수 있게 한다.
 */
async function loginCard(
  page: Page,
  reads: object[],
  answers: { post?: object | ((body: unknown) => object); retry?: object } = {},
) {
  const created = await page.request.post("/api/chat", {
    data: { text: "쿠팡 주문 목록 보여 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  let open = true;
  const closes: unknown[] = [];
  const calls: Calls = { posts: [], retries: 0, screens: 0 };
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  let current = reads[0];
  const queue = [...reads.slice(1)];
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: open ? [{ ...HANDOFF, originExecutionId: executionId }] : [],
      }),
  );
  await page.route(`**/handoffs/${ID}/login`, async (route: Route) => {
    if (route.request().method() === "POST") {
      const body: unknown = route.request().postDataJSON();
      calls.posts.push(body);
      await held;
      const answer = answers.post;
      current =
        (typeof answer === "function" ? answer(body) : answer) ?? current;
      return route.fulfill({ json: current });
    }
    current = queue.shift() ?? current;
    return route.fulfill({ json: current });
  });
  await page.route(`**/handoffs/${ID}/login/retry`, async (route) => {
    calls.retries += 1;
    await held;
    current = answers.retry ?? current;
    return route.fulfill({ json: current });
  });
  await page.route(`**/handoffs/${ID}/login/screen`, (route) => {
    calls.screens += 1;
    return route.fulfill({ json: { ...current, step: "UNKNOWN" } });
  });
  await page.route(`**/handoffs/${ID}/close`, (route) => {
    closes.push(route.request().postDataJSON());
    open = false;
    return route.fulfill({ json: { result: "CONTINUE" } });
  });
  await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("login-card");
  await expect(card).toHaveAttribute("data-expanded", "true");
  return {
    card,
    calls,
    closes,
    release,
    setNext: (next: object) => queue.push(next),
  };
}

test("로그인 카드는 보낸 즉시 한 줄로 접히고 서버가 바꾼 단계에 따라 펼치거나 닫는다 @both", async ({
  page,
}) => {
  await test.step("값을 넣고 누르면 응답 전에 칸을 치우고 누를 단추 없는 한 줄로 접고, 서버가 끝내면 「로그인했어요」 와 저장 안내 한 줄 뒤 카드를 닫는다", async () => {
    await page.clock.install();
    const { card, calls, closes, release, setNext } = await loginCard(
      page,
      [STATE],
      { post: WORKING },
    );

    await enterLogin(
      page,
      card,
      [
        ["아이디", "fos-test-user"],
        ["비밀번호", "fos-test-secret-Wb1"],
      ],
      "coupang.com로 로그인",
    );

    // 응답을 붙잡은 동안에도 칸이 사라지고 누른 종류의 한 줄만 남는다(스펙 REQ37)
    const line = card.getByTestId("login-card-working");
    await expect(line).toContainText(LINE);
    await expect(card.getByRole("textbox")).toHaveCount(0);
    await expect(card.getByRole("button")).toHaveCount(0);
    release();
    await expect
      .poll(() => calls.posts)
      .toEqual([
        {
          username: "fos-test-user",
          password: "fos-test-secret-Wb1",
          site: "coupang.com",
        },
      ]);
    // 서버가 일하는 동안 1초마다 읽고, 접힌 줄은 그대로다
    await expect(line).toContainText(LINE);
    setNext({ ...STATE, step: "DONE", fields: [], notice: "saved", tab: null });
    await page.clock.runFor(1_000);

    await expect(card).toContainText("coupang.com에 로그인했어요");
    await expect(card.getByTestId("login-card-text")).toHaveText(
      "로그인 정보를 저장했어요. 다음부터 끊기면 이 정보로 다시 로그인해요.",
    );
    await page.clock.runFor(1_500);
    await expect(page.getByTestId("login-card")).toHaveCount(0);
    expect(closes).toEqual([{ outcome: "DONE_AUTO" }]);
  });

  await test.step("접힌 줄 뒤 서버가 인증번호 단계를 보이면 카드를 다시 펼쳐 인증번호 칸을 보이고, 넣은 인증번호도 「인증번호를 확인했어요」 한 줄로 접는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.clock.install();
    const code = { ...STATE, step: "CODE", fields: ["code"] };
    const { card, release, setNext } = await loginCard(page, [STATE], {
      // 인증번호를 넣은 제출이면 서버가 인증번호 종류로 접는다
      post: (body) =>
        body && typeof body === "object" && "code" in body
          ? { ...WORKING, working: "code" }
          : WORKING,
    });
    release();
    await enterLogin(
      page,
      card,
      [
        ["아이디", "fos-test-user"],
        ["비밀번호", "fos-test-secret-Wb1"],
      ],
      "coupang.com로 로그인",
    );
    await expect(card.getByTestId("login-card-working")).toContainText(LINE);
    setNext(code);
    await page.clock.runFor(1_000);

    await expect(card.getByLabel("인증번호")).toBeVisible();
    await expect(card).toHaveAttribute("data-expanded", "true");
    await enterLogin(page, card, [["인증번호", "123456"]], "확인");
    await expect(card.getByTestId("login-card-working")).toContainText(
      "인증번호를 확인했어요. 로그인해 볼게요.",
    );
  });

  await test.step("대화를 새로 열 때 서버가 일하는 카드는 접힌 줄로 보이며 1초마다 읽고, 사이트 거부로 바뀌면 펼친다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.clock.install();
    const created = await page.request.post("/api/chat", {
      data: { text: "쿠팡 주문 목록 보여 줘", agentCode: "browser" },
    });
    const { conversationId, executionId } = await created.json();
    let next: object = WORKING;
    await page.route(
      `**/api/chat/conversations/${conversationId}/handoffs`,
      (route) =>
        route.fulfill({
          json: [{ ...HANDOFF, originExecutionId: executionId }],
        }),
    );
    await page.route(`**/handoffs/${ID}/login`, (route) =>
      route.fulfill({ json: next }),
    );
    await page.goto(`/chat/${conversationId}`);
    const card = page
      .getByTestId("assistant-message")
      .last()
      .getByTestId("login-card");
    await expect(card.getByTestId("login-card-working")).toContainText(LINE);

    next = REJECTED;
    await page.clock.runFor(1_000);
    await expect(card.getByTestId("login-card-refused")).toBeVisible();
    await expect(card).toHaveAttribute("data-expanded", "true");
    // 늘어난 카드를 화면에 들여 아래 단추까지 보인다
    await expect(
      card.getByRole("button", { name: "다시 해 보기" }),
    ).toBeInViewport();
  });
});

test("사이트가 거부하거나 제출이 겹친 로그인 카드는 까닭과 다음 단추를 보이고 넣은 값을 지킨다 @both", async ({
  page,
}, testInfo) => {
  await test.step("사이트 거부 카드는 사이트 문구와 닫힐 때 저장한다는 안내, 큰 「화면에서 직접 로그인할게요」, 「다시 해 보기」, 「그만할래요」 를 보이고, 첫 단추는 원격 화면을 연다", async () => {
    const { card, calls, closes } = await loginCard(page, [REJECTED]);
    await expect(card.getByTestId("login-card-text")).toHaveText(
      "coupang.com 사이트가 로그인을 받지 않았어요: 데이터 요청에 실패 하였습니다.",
    );
    await expect(card).toContainText(
      "카드를 닫으면 아이디와 비밀번호를 저장해 둘게요(확인 안 됨).",
    );
    // 칸으로 돌아가지 않는다(스펙 DECISION107)
    await expect(card.getByRole("textbox")).toHaveCount(0);
    const screen = card.getByRole("button", {
      name: "화면에서 직접 로그인할게요",
    });
    await expect(screen).toHaveCSS("background-color", /rgb/);
    await expect(
      card.getByRole("button", { name: "다시 해 보기" }),
    ).toBeVisible();

    await screen.click();
    await expect.poll(() => calls.screens).toBe(1);
    await expect(page.getByTestId("login-card-screen")).toBeVisible();
    await page
      .getByTestId("login-card-screen")
      .getByRole("button", { name: "그만할래요" })
      .click();

    await card.getByRole("button", { name: "그만할래요" }).click();
    await expect(page.getByTestId("login-card")).toHaveCount(0);
    expect(closes).toEqual([{ outcome: "STOP" }]);
  });

  await test.step("사이트 거부 카드의 「다시 해 보기」 는 서버에 한 번 보내고 응답 전에 접으며, 저장하지 않은 값이라 칸이 돌아오면 거부 문구를 칸 위에 둔다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { card, calls, release } = await loginCard(
      page,
      [{ ...REJECTED, saved: null }],
      {
        retry: {
          ...STATE,
          siteMessage: "데이터 요청에 실패 하였습니다.",
        },
      },
    );
    // 저장하지 않았으면 확인 안 됨 안내가 없다
    await expect(card).not.toContainText("저장해 둘게요");
    await card.getByRole("button", { name: "다시 해 보기" }).click();
    await expect(card.getByTestId("login-card-working")).toContainText(LINE);
    release();

    await expect(card.getByLabel("아이디")).toBeVisible();
    await expect(card.getByTestId("login-card-text")).toHaveText(
      "coupang.com 사이트가 로그인을 받지 않았어요: 데이터 요청에 실패 하였습니다.",
    );
    expect(calls.retries).toBe(1);
  });

  await test.step("사이트 문구가 없는 거부 카드도 같은 세 단추를 보이고, 간편 로그인 계정 탭의 「다시 해 보기」 는 접지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { card, calls, release } = await loginCard(page, [
      {
        ...REJECTED,
        siteMessage: null,
        saved: null,
        provider: { site: "kakao.com", siteName: "카카오", name: "카카오" },
      },
    ]);
    await expect(card.getByTestId("login-card-text")).toHaveText(
      // 계정 화면이 값을 받지 않은 것이라 원래 사이트가 아니라 값이 간 제공자를 부른다(스펙 DECISION125)
      "카카오 (kakao.com) 사이트가 로그인을 받지 않았어요.",
    );
    for (const name of [
      "화면에서 직접 로그인할게요",
      "다시 해 보기",
      "그만할래요",
    ])
      await expect(card.getByRole("button", { name })).toBeVisible();
    await card.getByRole("button", { name: "다시 해 보기" }).click();
    await expect.poll(() => calls.retries).toBe(1);
    await expect(card.getByTestId("login-card-working")).toHaveCount(0);
    release();
  });

  await test.step("제출 요청이 겹침(409)으로 실패하면 접힌 줄을 칸으로 되돌리고 오류 안내를 보이며, 서버가 받지 못한 아이디와 비밀번호를 그대로 남긴다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { card, release } = await loginCard(page, [STATE]);
    release();
    let posts = 0;
    await page.route(`**/handoffs/${ID}/login`, (route) => {
      if (route.request().method() !== "POST") return route.fallback();
      posts += 1;
      return route.fulfill({
        status: 409,
        json: { code: "BROWSER_LOGIN_BUSY" },
      });
    });

    await enterLogin(
      page,
      card,
      [
        ["아이디", "fos-test-user"],
        ["비밀번호", "fos-test-secret-Wb1"],
      ],
      "coupang.com로 로그인",
    );

    await expect(card).toContainText(
      "로그인하는 중이에요. 잠시 뒤 다시 해 주세요.",
    );
    await expect(card.getByTestId("login-card-working")).toHaveCount(0);
    await expect(card.getByLabel("아이디", { exact: true })).toHaveValue(
      "fos-test-user",
    );
    await expect(card.getByLabel("비밀번호", { exact: true })).toHaveValue(
      "fos-test-secret-Wb1",
    );
    expect(posts).toBe(1);
  });
});
