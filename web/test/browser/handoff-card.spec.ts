import { expect, test } from "./fixtures.ts";
import { FRAME, fakeScreen, type Input } from "./fake-screen.ts";
import { progressLine, routeHandoffEvents } from "./helpers.ts";
import type {
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

const TAB = "ABCDEF0123456789";

const HANDOFF = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000aa",
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "DEVICE_CHECK",
  tab: TAB,
  createdAt: "2026-11-10T00:00:00Z",
};

const NEWER = {
  ...HANDOFF,
  handoffId: "0190f5b4-0000-7000-8000-0000000000bb",
  need: "CAPTCHA",
  tab: "FEDCBA9876543210",
  createdAt: "2026-11-10T00:01:00Z",
};

const DEVICE_TITLE = "「내 브라우저」에서 기기 인증을 해 주세요";
const CAPTCHA_TITLE = "「내 브라우저」에서 보안 확인을 풀어 주세요";
const DEVICE_DONE =
  "[네이버 쇼핑] 「내 브라우저」에서 기기 인증을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. 다른 일은 그대로 두세요.";

/** 새 대화를 만들어 질문 하나와 답 하나를 저장하고 그 공개 식별자를 돌려준다. */
async function createConversation(page: Page): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text: `화면 넘기기 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

/** 대화의 넘기기 읽기를 대역한다. `current` 가 주는 목록을 돌려준다. */
async function routeHandoffs(
  page: Page,
  conversationId: string,
  current: () => unknown[],
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route: Route) => route.fulfill({ json: current() }),
  );
}

/** 카드 닫기를 대역한다. 받은 본문을 모으고 `result` 가 주는 답을 돌려준다. */
async function routeClose(page: Page, result: () => string) {
  const bodies: unknown[] = [];
  await page.route(
    "**/api/chat/conversations/*/handoffs/*/close",
    (route: Route) => {
      bodies.push(route.request().postDataJSON());
      return route.fulfill({ json: { result: result() } });
    },
  );
  return bodies;
}

function ofType(inputs: Input[], type: string): Input[] {
  return inputs.filter((input) => input.type === type);
}

/** 서버가 알리는 지금 화면이다. 딸린 창(간편 로그인 팝업)이면 `attached` 가 참이다. */
function view(url: string, attached = false) {
  return { title: "넘긴 화면", url, attached };
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

/** 휴대폰 project 는 360px 로 맞춘다(todo-screen spec 의 화면 인수 조건 폭). */
async function narrowToPhone(page: Page, projectName: string) {
  if (projectName === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
}

/** 그 넘기기 카드의 대화 흐름 자리다. 원격 화면은 카드 바로 아래에 그린다. */
function cardPlace(page: Page, title: string) {
  return page.locator("[data-flow-todo]").filter({ hasText: title });
}

test("카드의 「내 브라우저 열기」 는 그 카드 자리에 원격 화면을 펼치고, 좁으면 전체 화면으로 덮으며, 화면의 「다 했어요」 가 화면을 닫고 정해 둔 글을 보낸다", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  let open: unknown[] = [HANDOFF];
  await routeHandoffs(page, conversationId, () => open);
  const closes = await routeClose(page, () => "CONTINUE");
  await page.goto(`/chat/${conversationId}`);

  // 처음 연 대화에 이미 있던 카드는 화면을 저절로 펼치지 않고 대화 맨 아래에 보인다(chat-flow-only spec REQ1).
  const summary = progressLine(page);
  await expect(summary).toHaveText("확인할 일 1건");
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toHaveCount(0);
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  const card = page.getByTestId("handoff-card");
  await expect(card).toContainText(DEVICE_TITLE);
  await expect(card).toContainText("「네이버 쇼핑」");
  await expect(card.getByRole("link")).toHaveCount(0);

  const opener = card.getByRole("button", { name: "내 브라우저 열기" });
  await opener.click();
  await expect(screen).toBeVisible();
  await expect(opener).toHaveAttribute("aria-expanded", "true");
  // 화면은 그 카드의 자리 안에 있다.
  await expect(cardPlace(page, DEVICE_TITLE).getByTestId("handoff-screen")).toHaveCount(1);
  await expect(page.getByTestId("handoff-open-window")).toHaveAttribute(
    "href",
    "/browser",
  );
  await expect(page.getByTestId("handoff-open-window")).toHaveAttribute(
    "target",
    "_blank",
  );
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    ["screen", view("https://nid.example.com/login")],
  ]);
  // 시작 탭 없이 지금 화면을 연다. 탭을 옮기는 입력을 보내지 않는다.
  await expect(screen.getByTestId("screen-title")).toHaveText("넘긴 화면");
  expect(ofType(fake.inputs, "tab")).toEqual([]);
  // 다시 그려져도 화면 연결을 다시 열지 않는다.
  expect(await fake.opens()).toHaveLength(1);

  const composer = page.getByRole("textbox", { name: "메시지" });
  const tabBar = page.locator("[data-tab-bar]");
  if (testInfo.project.name === "desktop") {
    // 넓은 화면은 흐름 안 카드 자리라 입력창을 함께 쓴다.
    expect(await screen.evaluate((element) => getComputedStyle(element).position)).toBe("static");
    await expect(composer).toBeVisible();
    await composer.fill("화면을 연 채 쓰는 글");
  } else {
    // 좁은 화면은 전체 화면으로 덮고 탭 바를 숨긴다(todo-screen spec REQ7, DECISION17).
    const box = await screen.boundingBox();
    expect(box?.width).toBe(page.viewportSize()?.width);
    expect(box?.height).toBe(page.viewportSize()?.height);
    await expect(tabBar).toBeHidden();
    // 화면 글자 칸의 Esc 는 원격 페이지로 가고 화면을 접지 않는다.
    await page.getByLabel("화면에 글자 넣기").focus();
    await page.keyboard.press("Escape");
    await expect
      .poll(() => ofType(fake.inputs, "key").map((input) => input.key))
      .toContain("Escape");
    await expect(screen).toBeVisible();
    // 그 밖의 Esc 는 화면만 접고 초점을 카드의 「내 브라우저 열기」 로 돌린다.
    await page.getByTestId("handoff-open-window").focus();
    await page.keyboard.press("Escape");
    await expect(screen).toHaveCount(0);
    await expect(opener).toBeFocused();
    await expect(tabBar).toBeVisible();
    await opener.click();
    await expect(screen).toBeVisible();
  }
  // 화면의 「닫기」 는 화면만 접고 넘기기는 남긴다.
  await screen.getByRole("button", { name: "닫기", exact: true }).click();
  await expect(screen).toHaveCount(0);
  await expect(card).toBeVisible();
  await expect(summary).toBeVisible();
  await expect(opener).toBeFocused();

  await opener.click();
  await expect(screen).toBeVisible();
  open = [];
  await screen
    .getByTestId("handoff-screen-actions")
    .getByRole("button", { name: "다 했어요", exact: true })
    .click();
  await expect(screen).toHaveCount(0);
  await expect(page.getByTestId("user-message").last().locator("p")).toHaveText(
    DEVICE_DONE,
  );
  await expect(summary).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "DONE" }]);
});

test("1024px 부터 카드 자리에, 1023px 은 전체 화면으로 펼친다", async ({
  page,
}, testInfo) => {
  test.skip(testInfo.project.name !== "desktop", "폭을 직접 바꾸는 경계 검사라 한 번만 돈다");
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  await routeHandoffs(page, conversationId, () => [HANDOFF]);
  await page.setViewportSize({ width: 1024, height: 800 });
  await page.goto(`/chat/${conversationId}`);
  await page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "내 브라우저 열기" })
    .click();
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toBeVisible();
  const position = () => screen.evaluate((element) => getComputedStyle(element).position);
  expect(await position()).toBe("static");

  await page.setViewportSize({ width: 1023, height: 800 });
  await expect.poll(position).toBe("fixed");
  await expect(page.locator("[data-tab-bar]")).toBeHidden();
});

test("휴대폰 폭 전체 화면에서 원격 화면은 머리 줄과 아래 단추 사이의 남는 높이를 채운다", async ({
  page,
}, testInfo) => {
  test.skip(testInfo.project.name !== "mobile", "좁은 화면의 전체 화면 동작만 확인한다");
  await narrowToPhone(page, testInfo.project.name);
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  await routeHandoffs(page, conversationId, () => [HANDOFF]);
  await page.goto(`/chat/${conversationId}`);
  await page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "내 브라우저 열기" })
    .click();
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toBeVisible();
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    ["screen", view("https://nid.example.com/login")],
  ]);
  const image = screen.getByRole("img", { name: "내 브라우저 화면" });
  await expect(image).toBeVisible();
  const viewport = page.viewportSize()!;
  // 원격 화면 칸이 화면 높이의 절반을 넘고, 아래 단추는 화면 안에 남는다.
  const area = (await image.locator("..").boundingBox())!;
  expect(area.height).toBeGreaterThan(viewport.height / 2);
  const actions = (await screen.getByTestId("handoff-screen-actions").boundingBox())!;
  expect(actions.y + actions.height).toBeLessThanOrEqual(viewport.height);
  expect(area.y + area.height).toBeLessThanOrEqual(actions.y);
});

test("좁은 화면에서 전체 화면 원격 화면의 Esc 는 화면만 접고 도는 답을 멈추지 않는다", async ({
  page,
  hermes,
}, testInfo) => {
  test.skip(testInfo.project.name !== "mobile", "좁은 화면의 전체 화면 동작만 확인한다");
  await narrowToPhone(page, testInfo.project.name);
  await fakeScreen(page);
  await page.route("**/api/chat/conversations/*/handoffs", (route: Route) =>
    route.fulfill({ json: [HANDOFF] }),
  );
  await hermes.holdNextRun();
  await page.goto("/new");
  await page.getByRole("textbox", { name: "메시지" }).fill("넘기기 화면 Esc 검사");
  await page.getByRole("button", { name: "보내기" }).click();
  await hermes.waitForHeldRun();
  const stop = page.getByTestId("composer-shell").getByRole("button", { name: "중지" });
  await expect(stop).toBeEnabled();

  await page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "내 브라우저 열기" })
    .click();
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toBeVisible();
  await page.getByTestId("handoff-open-window").focus();
  await page.keyboard.press("Escape");
  await expect(screen).toHaveCount(0);
  await expect(stop).toBeEnabled();
  await hermes.releaseHeldRun();
  await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
    timeout: 30_000,
  });
});

test("다른 질문을 보내고 새로 고쳐도 카드가 남고, 그만뒀거나 이어 갈 수 없거나 이미 닫힌 카드는 글을 보내지 않는다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  let open: unknown[] = [HANDOFF];
  await routeHandoffs(page, conversationId, () => open);
  let answer = "UNAVAILABLE";
  const closes = await routeClose(page, () => answer);
  await page.goto(`/chat/${conversationId}`);
  const summary = progressLine(page);
  await expect(summary).toHaveText("확인할 일 1건");

  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("내일 일정 알려 줘");
  await composer.press("Enter");
  await expect(page.getByTestId("user-message").last().locator("p")).toHaveText(
    "내일 일정 알려 줘",
  );
  await page.reload();
  await expect(summary).toHaveText("확인할 일 1건");
  const card = page.getByTestId("handoff-card");
  await expect(card.getByRole("button", { name: "내 브라우저 열기" })).toBeVisible();
  const messages = page.getByTestId("user-message");
  await expect(messages.last().locator("p")).toHaveText("내일 일정 알려 줘");
  const sent = await messages.count();

  // 이어 갈 수 없으면 서버가 알림 줄을 남기고 화면은 보내지 않는다.
  open = [];
  await card.getByRole("button", { name: "다 했어요", exact: true }).click();
  await expect.poll(() => closes.length).toBe(1);
  await expect(card).toHaveCount(0);

  // 다른 창이 먼저 닫았으면 보내지 않는다.
  open = [HANDOFF];
  answer = "ALREADY_CLOSED";
  await page.reload();
  await card.getByRole("button", { name: "다 했어요", exact: true }).click();
  await expect.poll(() => closes.length).toBe(2);
  await expect(messages).toHaveCount(sent);

  // 그만두면 서버가 알림 줄을 남기고 화면은 보내지 않는다. 그만두는 글을 보내면 비서가 대화의 다른 일을 멈출 수 있다.
  answer = "STOPPED";
  await page.reload();
  await card.getByRole("button", { name: "그만할래요" }).click();
  await expect.poll(() => closes.length).toBe(3);
  await expect(card).toHaveCount(0);
  await expect(messages).toHaveCount(sent);
  expect(closes).toEqual([
    { outcome: "DONE" },
    { outcome: "DONE" },
    { outcome: "STOP" },
  ]);
});

test("카드가 둘일 때 한 카드의 「그만할래요」 는 그 카드만 닫고 글을 보내지 않으며, 다른 카드의 「다 했어요」 는 그 사이트 이름을 붙여 보낸다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  const linkedin = {
    ...NEWER,
    connectorId: "linkedin",
    connectorTitle: "LinkedIn",
  };
  let open: unknown[] = [linkedin, HANDOFF];
  await routeHandoffs(page, conversationId, () => open);
  const closed: { handoffId: string; outcome: string }[] = [];
  await page.route(
    "**/api/chat/conversations/*/handoffs/*/close",
    (route: Route) => {
      const handoffId = route.request().url().split("/").at(-2) ?? "";
      const { outcome } = route.request().postDataJSON() as {
        outcome: string;
      };
      closed.push({ handoffId, outcome });
      open = open.filter(
        (handoff) => (handoff as { handoffId: string }).handoffId !== handoffId,
      );
      // 이어 가는 글의 사이트 이름은 서버가 답한 것을 쓴다(Control Plane 이 낸 로그인 카드는 플러그인 이름이 같다).
      return route.fulfill({
        json:
          outcome === "STOP"
            ? { result: "STOPPED" }
            : { result: "CONTINUE", siteName: "링크드인" },
      });
    },
  );
  await page.goto(`/chat/${conversationId}`);
  const cards = page.getByTestId("handoff-card");
  await expect(cards).toHaveCount(2);
  const messages = page.getByTestId("user-message");
  const sent = await messages.count();

  const naver = cards.filter({ hasText: "「네이버 쇼핑」" });
  await naver.getByRole("button", { name: "그만할래요" }).click();
  await expect.poll(() => closed.length).toBe(1);
  await expect(naver).toHaveCount(0);
  const other = cards.filter({ hasText: "「LinkedIn」" });
  await expect(other).toBeVisible();

  // 남은 카드를 마치면 그 글만 보낸다. 앞선 그만두기가 글을 보냈다면 메시지가 둘 늘어난다.
  await other.getByRole("button", { name: "다 했어요", exact: true }).click();
  await expect(messages.last().locator("p")).toHaveText(
    "[링크드인] 「내 브라우저」에서 보안 확인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. 다른 일은 그대로 두세요.",
  );
  await expect(messages).toHaveCount(sent + 1);
  expect(closed).toEqual([
    { handoffId: HANDOFF.handoffId, outcome: "STOP" },
    { handoffId: linkedin.handoffId, outcome: "DONE" },
  ]);
});

test("넘긴 화면의 주소가 바뀌면 끝났는지 묻고, 딸린 창이 뜨거나 닫히는 것으로는 묻지 않으며, 「아직이에요」 뒤에는 다시 바뀔 때만 묻는다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  await routeHandoffs(page, conversationId, () => [HANDOFF]);
  await page.goto(`/chat/${conversationId}`);
  await page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "내 브라우저 열기" })
    .click();
  const changed = page.getByTestId("handoff-changed");

  // 딸린 창이 아닌 첫 화면의 주소가 기준이다. # 뒤만 바뀐 것은 같은 화면이다.
  await fake.push([["screen", view("https://nid.example.com/login")]]);
  await fake.push([["screen", view("https://nid.example.com/login#otp")]]);
  // 간편 로그인 팝업 같은 딸린 창이 뜨고 닫혀 바탕 화면으로 돌아와도 묻지 않는다(browser-single-screen 스펙 DECISION26).
  await fake.push([["screen", view("https://sso.example.com/popup", true)]]);
  await fake.push([["screen", view("https://nid.example.com/login")]]);
  await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
  await expect(page.getByTestId("handoff-screen").getByRole("img", { name: "내 브라우저 화면" })).toBeVisible();
  await expect(changed).toHaveCount(0);

  await fake.push([["screen", view("https://nid.example.com/otp")]]);
  await expect(changed).toContainText("화면이 바뀌었어요. 다 마치셨나요?");
  await changed.getByRole("button", { name: "아직이에요" }).click();
  await expect(changed).toHaveCount(0);

  await fake.push([["screen", view("https://nid.example.com/otp")]]);
  await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
  await expect(changed).toHaveCount(0);

  await fake.push([["screen", view("https://shop.example.com/done")]]);
  await expect(changed).toBeVisible();
  expect(ofType(fake.inputs, "tab")).toEqual([]);
});

test("새 넘기기가 생겨도 화면을 저절로 펼치지 않고, 한 번에 하나만 펼치며, 새 답과 다른 넘기기의 판정은 넘어오지 않고, 넘기기가 닫히면 화면도 접힌다", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  let open: unknown[] = [HANDOFF];
  await routeHandoffs(page, conversationId, () => open);
  const events = await routeHandoffEvents(page, conversationId);
  await page.goto(`/chat/${conversationId}`);
  await expect(progressLine(page)).toHaveText("확인할 일 1건");
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toHaveCount(0);

  open = [NEWER, HANDOFF];
  await events.bump();
  await expect(progressLine(page)).toHaveText("확인할 일 2건");
  await expect(screen).toHaveCount(0);

  await cardPlace(page, CAPTCHA_TITLE)
    .getByRole("button", { name: "내 브라우저 열기" })
    .click();
  await expect(cardPlace(page, CAPTCHA_TITLE).getByTestId("handoff-screen")).toBeVisible();
  await fake.push([["screen", view("https://captcha.example.com")]]);
  await fake.push([["screen", view("https://shop.example.com")]]);
  await expect(page.getByTestId("handoff-changed")).toBeVisible();

  // 다른 카드에서 열면 앞의 화면은 접히고, 앞 넘기기의 판정은 넘어오지 않는다. 휴대폰은 전체 화면이 대화를 덮으므로 닫고 누른다.
  if (testInfo.project.name !== "desktop")
    await screen.getByRole("button", { name: "닫기", exact: true }).click();
  await cardPlace(page, DEVICE_TITLE)
    .getByRole("button", { name: "내 브라우저 열기" })
    .click();
  await expect(screen).toHaveCount(1);
  await expect(cardPlace(page, DEVICE_TITLE).getByTestId("handoff-screen")).toBeVisible();
  await expect(page.getByTestId("handoff-changed")).toHaveCount(0);

  // 펼친 동안 새 답이 와도 화면은 펼친 채다. 넓은 화면만 입력창을 함께 쓴다.
  if (testInfo.project.name === "desktop") {
    const composer = page.getByRole("textbox", { name: "메시지" });
    await composer.fill("화면을 연 채 보낸 질문");
    await composer.press("Enter");
    await expect(page.getByTestId("user-message").last().locator("p")).toHaveText(
      "화면을 연 채 보낸 질문",
    );
    await expect(page.getByTestId("assistant-message")).toHaveCount(2, { timeout: 30_000 });
    await expect(screen).toBeVisible();
  }

  // 사람이 입력창에 직접 답해 서버가 넘기기를 닫았다.
  open = [NEWER];
  await events.bump();
  await expect(screen).toHaveCount(0, { timeout: 15_000 });
  await expect(progressLine(page)).toHaveText("확인할 일 1건");
});

test("펼친 화면은 다른 곳에 갔다 돌아오면 접혀 있다", async ({ page }, testInfo) => {
  test.skip(testInfo.project.name !== "desktop", "옆 막대로 곳을 옮기는 넓은 화면에서 본다");
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  await routeHandoffs(page, conversationId, () => [HANDOFF]);
  await page.goto(`/chat/${conversationId}`);
  await page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "내 브라우저 열기" })
    .click();
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toBeVisible();

  const places = page.getByRole("navigation", { name: "주요 화면" });
  await places.getByRole("link", { name: "맡길 일" }).click();
  await expect(page).toHaveURL(/\/use-cases$/);
  await page.goBack();
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(page.getByTestId("handoff-card")).toBeVisible();
  await expect(screen).toHaveCount(0);
});

test("새 넘기기가 생기거나 닫혀도 열어 둔 작업 과정 패널은 그대로다", async ({
  page,
}) => {
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  let open: unknown[] = [];
  await routeHandoffs(page, conversationId, () => open);
  const events = await routeHandoffEvents(page, conversationId);
  await page.goto(`/chat/${conversationId}`);
  const block = page
    .locator('[data-testid="activity-block"][data-mode="saved"]')
    .last();
  await block.getByTestId("activity-toggle").click();
  await block.getByTestId("activity-open-panel").click();
  const activity = page.getByTestId("activity-panel");
  await expect(activity).toBeVisible();

  open = [HANDOFF];
  await events.bump();
  await expect(progressLine(page)).toHaveText("확인할 일 1건");
  await expect(activity).toBeVisible();
  await expect(page.getByTestId("handoff-screen")).toHaveCount(0);

  open = [];
  await events.bump();
  await expect(progressLine(page)).toHaveCount(0, {
    timeout: 15_000,
  });
  await expect(activity).toBeVisible();
});

test("화면의 「새 창으로 열기」 는 그 탭의 내 브라우저를 새 창으로 열고 화면을 접는다", async ({
  page,
}) => {
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  await routeHandoffs(page, conversationId, () => [HANDOFF]);
  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("handoff-card");
  await card.getByRole("button", { name: "내 브라우저 열기" }).click();
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toBeVisible();

  const [popup] = await Promise.all([
    page.waitForEvent("popup"),
    page.getByTestId("handoff-open-window").click(),
  ]);
  expect(new URL(popup.url()).pathname + new URL(popup.url()).search).toBe(
    "/browser",
  );
  await popup.close();
  await expect(screen).toHaveCount(0);
  await expect(card).toBeVisible();
});

test("알림에서 들어오면 가장 최근 넘기기 카드로 가서 그 자리에 화면을 펼치고 주소에서 표시를 지운다", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  await routeHandoffs(page, conversationId, () => [NEWER, HANDOFF]);
  for (const value of [conversationId, "open"]) {
    await page.goto(`/chat/${conversationId}?handoff=${value}`);
    const place = cardPlace(page, CAPTCHA_TITLE);
    await expect(place.getByTestId("handoff-screen")).toBeVisible();
    await expect(page.getByTestId("handoff-screen")).toHaveCount(1);
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    if (testInfo.project.name === "desktop")
      await expect(place.getByTestId("handoff-card")).toBeInViewport();
  }
});

test("열린 넘기기가 없는 대화에 알림으로 들어오면 대화만 연다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  await routeHandoffs(page, conversationId, () => []);
  await page.goto(`/chat/${conversationId}?handoff=open`);

  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
});

test("넘기기가 없는 대화에는 카드를 그리지 않는다", async ({ page }) => {
  // 계약 밖의 줄을 버리는 것은 웹 서버 라우트다. 브라우저의 요청 대역은 그 뒤라 web/test/node/handoff-route.test.ts 가 본다.
  const conversationId = await createConversation(page);
  await page.goto(`/chat/${conversationId}`);
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await expect(page.getByTestId("handoff-card")).toHaveCount(0);
});

test("사람이 브라우저를 쓰는 중 카드는 탭 없이 화면을 펼치고, 화면에서 넘겨받으면 대화 번호를 보내고, 화면의 「돌려주기」 는 글을 보내지 않고 카드의 「돌려주기」 는 그 카드를 서버에서 닫는다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  let open: unknown[] = [{ ...HANDOFF, need: "HUMAN_BROWSER", tab: null }];
  await routeHandoffs(page, conversationId, () => open);
  const bodies: (string | null)[] = [];
  await page.route("**/api/browser/takeover", (route) => {
    bodies.push(route.request().postData());
    return route.fulfill({ status: 204 });
  });
  const givenBack: (string | null)[] = [];
  await page.route("**/api/browser/give-back", (route) => {
    givenBack.push(route.request().postData());
    return route.fulfill({ status: 204 });
  });
  const closes: unknown[] = [];
  await page.route(`**/api/chat/conversations/${conversationId}/handoffs/*/close`, (route) => {
    closes.push(route.request().postDataJSON());
    open = [];
    return route.fulfill({ json: { result: "RESUMED", siteName: null } });
  });
  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("handoff-card");
  await expect(card).toContainText("「내 브라우저」를 직접 쓰는 동안 멈췄어요");
  await expect(card.getByRole("button", { name: "다 했어요", exact: true })).toHaveCount(0);
  const sentBefore = await page.getByTestId("user-message").count();
  await card.getByRole("button", { name: "내 브라우저 열기" }).click();
  const panel = page.getByTestId("handoff-screen");
  await expect(panel).toBeVisible();
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    ["screen", view("https://shop.example.com")],
    ["owner", { owner: "AGENT", human: null, work: null, more: 0 }],
  ]);
  await panel.getByRole("button", { name: "직접 할게요" }).click();
  await expect(panel.getByTestId("human-band")).toBeVisible();
  expect(bodies).toEqual([JSON.stringify({ conversationId })]);

  await panel.getByTestId("human-band").getByRole("button", { name: "돌려주기" }).click();
  await expect.poll(() => givenBack).toEqual(["{}"]);
  // 이어 가는 글은 서버가 넣는다. 화면은 글을 보내지 않는다(browser-lock 설계 DECISION17)
  await expect(page.getByTestId("user-message")).toHaveCount(sentBefore);

  // 카드와 화면 아래의 「돌려주기」 는 그 카드로 하는 돌려주기다. 좁은 화면은 화면이 카드를 덮어 화면 아래 단추를 누른다
  await panel
    .getByTestId("handoff-screen-actions")
    .getByRole("button", { name: "돌려주기", exact: true })
    .click();
  await expect.poll(() => closes).toEqual([{ outcome: "DONE" }]);
  await expect(page.getByTestId("user-message")).toHaveCount(sentBefore);
});
