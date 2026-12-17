import { expect, test } from "./fixtures.ts";
import { fakeScreen, FRAME } from "./fake-screen.ts";
import { advanceClockUntil, routeHandoffEvents } from "./helpers.ts";
import { enterLogin, openSheet } from "./login-input.ts";

const ID = "0190f5b4-0000-7000-8000-0000000000aa";
const TAB = "ABC123";
/** 간편 로그인 선택지 「모모」 의 번호다. */
const MOMO = "0123456789abcdef";
const HANDOFF = {
  handoffId: ID,
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "LOGIN",
  tab: TAB,
  createdAt: "2026-11-10T00:00:00Z",
};

test("로그인 카드는 원래 답 아래에 원격 화면을 열고 완료하면 대화를 한 번 이어 간다 @both", async ({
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
  // 로그인 탭을 열 수 없는 화면이라 서버가 멈춘 탭을 돌려주고, 제출 감지가 없어 마치면 저장할 것이 없다
  await page.route(`**/handoffs/${ID}/login/screen`, (route) =>
    route.fulfill({
      json: {
        site: "",
        siteName: "",
        step: "UNKNOWN",
        fields: [],
        notice: null,
        tab: TAB,
      },
    }),
  );
  await page.route(`**/handoffs/${ID}/login/done`, (route) =>
    route.fulfill({
      json: {
        site: "",
        siteName: "",
        step: "DONE",
        fields: [],
        notice: null,
        tab: null,
      },
    }),
  );

  await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
  const row = page.getByTestId("assistant-message").last();
  const card = row.getByTestId("login-card");
  await expect(card).toContainText("로그인이 필요해요");
  await expect(card).toHaveAttribute("data-expanded", "true");
  await expect(card).toContainText("네이버 쇼핑");
  // 로그인 카드는 답 아래 카드의 공통 틀을 쓴다(chat-service-connection spec REQ11).
  await expect(card).toHaveAttribute("data-card-frame", "");
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await expect(page.getByTestId("task-progress")).toHaveCount(0);
  await expect(page).not.toHaveURL(/handoff=/);
  await card.getByRole("button", { name: "화면 열기" }).click();

  const screen = card.getByTestId("login-card-screen");
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  const initialScreen = [
    ["frame", { data: FRAME, width: 400, height: 600 }],
    [
      "screen",
      {
        title: "로그인 화면",
        url: "https://example.com/login",
        attached: false,
      },
    ],
  ] satisfies Parameters<typeof fake.push>[0];
  await fake.push(initialScreen);
  // 시작 탭 없이 지금 화면을 연다. 탭을 옮기는 입력을 보내지 않는다.
  await expect(
    screen.getByRole("img", { name: "내 브라우저 화면" }),
  ).toBeVisible();
  // 도구 줄 없이 카드 제목과 같은 한 줄과 두 단추만 둔다(handoff-screen 스펙 REQ1, REQ11).
  await expect(screen.getByLabel("주소")).toHaveCount(0);
  await expect(screen.getByRole("button", { name: "새로고침" })).toHaveCount(0);
  await expect(screen.getByTestId("screen-bar-line")).toHaveText(
    "로그인이 필요해요",
  );
  await expect(screen).toHaveCSS(
    "position",
    testInfo.project.name === "desktop" ? "static" : "fixed",
  );
  await fake.push([["closed", { reason: "replaced" }]]);
  await screen.getByRole("button", { name: "다시 열기" }).click();
  await expect.poll(fake.opens).toHaveLength(2);
  await fake.push(initialScreen);
  await expect(
    screen.getByRole("img", { name: "내 브라우저 화면" }),
  ).toBeVisible();
  expect(fake.inputs.filter((input) => input.type === "tab")).toEqual([]);
  await screen.getByRole("button", { name: "다 했어요" }).click();

  await expect(page.getByTestId("login-card")).toHaveCount(0);
  await expect(page.getByTestId("user-message").last()).toContainText(
    "로그인을 마쳤어요",
  );
  expect(closes).toEqual([{ outcome: "DONE" }]);
});

/** 비서가 로그인 알림에 쓴 40자 글이다. 서버가 이미 40자로 잘라 「…」 를 붙였다. */
const GUIDE =
  "휴대폰으로 온 인증 번호 6자리를 넣고 확인 단추를 눌러 주세요. 그다…";

test("비서 글이 있는 로그인 넘기기의 넘겨받은 화면은 한 줄을 그 글로 바꿔 위에 「비서의 안내」, 아래에 「로그인」 과 지금 화면의 사이트 주소를 보이고, 주소는 화면을 따라 바뀌며 정하지 못하면 「주소를 확인할 수 없어요」 다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: [
          {
            ...HANDOFF,
            originExecutionId: executionId,
            guide: GUIDE,
            siteName: null,
          },
        ],
      }),
  );
  await page.route(`**/handoffs/${ID}/login/screen`, (route) =>
    route.fulfill({
      json: {
        site: "",
        siteName: "",
        step: "UNKNOWN",
        fields: [],
        notice: null,
        tab: TAB,
      },
    }),
  );

  await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("login-card");
  // 비서 글은 카드 제목을 바꾸지 않는다(handoff-screen 스펙 DECISION22).
  await expect(card).toContainText("로그인이 필요해요");
  await expect(card).not.toContainText(GUIDE);
  await card.getByRole("button", { name: "화면 열기" }).click();
  const screen = card.getByTestId("login-card-screen");
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);

  const bar = screen.getByTestId("screen-bar");
  const line = bar.getByTestId("screen-bar-line");
  await expect(line).toHaveText(GUIDE);
  await expect(bar.getByTestId("screen-bar-guide-label")).toHaveText(
    "비서의 안내",
  );
  // 40자 글은 두 줄까지만 보인다(스펙 DECISION18).
  await expect(line).toHaveCSS("-webkit-line-clamp", "2");
  await expect(bar.getByTestId("screen-bar-kind")).toHaveText("로그인");
  // 첫 화면 사건 전에는 주소 칸을 비워 두어 경고가 깜박이지 않는다(설계 「웹의 비서 글(4번)」).
  await expect(bar.getByTestId("screen-bar-site")).toHaveCount(0);

  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    [
      "screen",
      { title: "로그인", url: "https://example.com/login", attached: false },
    ],
  ]);
  await expect(
    screen.getByRole("img", { name: "내 브라우저 화면" }),
  ).toBeVisible();
  // `site` 칸이 없는 사건(옛 서버)도 정하지 못한 것으로 보지 않는다.
  await expect(bar.getByTestId("screen-bar-site")).toHaveCount(0);

  await fake.push([
    [
      "screen",
      {
        title: "로그인",
        url: "https://nid.naver.com/login",
        attached: false,
        site: "naver.com",
      },
    ],
  ]);
  await expect(bar.getByTestId("screen-bar-site")).toHaveText("naver.com");
  // 주소는 지금 보이는 화면을 따라 바뀐다(스펙 DECISION30).
  await fake.push([
    [
      "screen",
      {
        title: "확인",
        url: "https://login.example-pay.co.kr/",
        attached: false,
        site: "example-pay.co.kr",
      },
    ],
  ]);
  await expect(bar.getByTestId("screen-bar-site")).toHaveText(
    "example-pay.co.kr",
  );
  // 서버가 등록 도메인을 정하지 못한 주소면 같은 자리에 대신하는 글을 보인다(설계 DECISION10).
  await fake.push([
    [
      "screen",
      {
        title: "확인",
        url: "http://192.0.2.10/login",
        attached: false,
        site: null,
      },
    ],
  ]);
  await expect(bar.getByTestId("screen-bar-site")).toHaveText(
    "주소를 확인할 수 없어요",
  );
  await expect(line).toHaveText(GUIDE);
});

test("답이 보이지 않는 로그인 카드는 대화 흐름 끝에 접힌 채 남는다 @both", async ({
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

  const loose = page.getByTestId("message-scroll").getByTestId("login-card");
  await expect(loose).toHaveCount(1);
  await expect(loose).toHaveAttribute("data-expanded", "false");
  await expect(loose.getByRole("button", { name: "로그인하기" })).toBeVisible();
  await expect(
    page.getByTestId("assistant-message").last().getByTestId("login-card"),
  ).toHaveCount(0);
});

test("보던 중 생긴 로그인 카드로 이동해 펼치고, 같은 알림을 다시 열어도 이동한다 @both", async ({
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
    route.fulfill({
      json: open ? [{ ...HANDOFF, originExecutionId: executionId }] : [],
    }),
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
  await expect(card).toHaveAttribute("data-expanded", "true");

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

const STATE = {
  site: "naver.com",
  siteName: "네이버",
  step: "CREDENTIALS",
  fields: ["username", "password"],
  notice: null,
  tab: TAB,
};

/** 대화와 열린 로그인 카드를 준비하고, 칸 API 는 `answers` 차례대로 답한다. 받은 본문과 닫기 요청을 돌려준다. */
async function cardWithLogin(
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
    ["HUMAN", "CODE", "QUESTION", "CAPTCHA", "CONSENT", "ACCOUNT"].includes(
      first.step as string,
    );
  if (waiting) {
    await expect(card).toHaveAttribute("data-expanded", "true");
    return { card, posts, closes };
  }
  await expect(card).toContainText("네이버 로그인하기");
  // 대화를 열 때 이미 있던 카드는 접혀 있다
  await expect(card).toHaveAttribute("data-expanded", "false");
  if (expand) await card.getByRole("button", { name: "로그인하기" }).click();
  return { card, posts, closes };
}

test("카드의 아이디·비밀번호 뒤 인증번호를 넣으면 저장 안내를 보이고 카드를 닫아 이어 간다 @both", async ({
  page,
}) => {
  const { card, posts, closes } = await cardWithLogin(page, STATE, [
    { ...STATE, step: "CODE", fields: ["code"] },
    { ...STATE, step: "DONE", fields: [], notice: "saved", tab: null },
  ]);

  await expect(card.getByLabel("아이디")).toHaveAttribute(
    "autocomplete",
    "username",
  );
  await expect(card.getByLabel("비밀번호")).toHaveAttribute("type", "password");
  await enterLogin(
    page,
    card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "fos-test-secret-Wb1"],
    ],
    "로그인",
    false,
  );

  await expect(card).toContainText("문자로 받은 인증번호를 넣어 주세요");
  await expect(card.getByLabel("비밀번호")).toHaveCount(0);
  await expect(card.getByLabel("인증번호")).toHaveAttribute(
    "autocomplete",
    "one-time-code",
  );
  await enterLogin(page, card, [["인증번호", "123456"]], "확인");

  await expect(card).toContainText("로그인 정보를 저장했어요");
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(posts).toEqual([
    { username: "fos-test-user", password: "fos-test-secret-Wb1" },
    { code: "123456" },
  ]);
  expect(closes).toEqual([{ outcome: "DONE" }]);
});

test("카드는 서비스 색 머리 띠와 큰 칸으로 그리고, 접힌 카드는 카드 전체가 서비스 색 단추다 @both", async ({
  page,
}) => {
  const naver = "rgb(3, 199, 90)";
  const { card } = await cardWithLogin(page, STATE, [], false);
  // 접힌 카드는 카드 전체가 서비스 색 단추이고 아이콘은 글자로 그린 단순 표시다(스펙 REQ33)
  const open = card.getByTestId("login-card-open");
  await expect(open).toHaveCSS("background-color", naver);
  await expect(open.getByTestId("service-icon")).toContainText("N");
  await open.click();

  await expect(card.getByTestId("login-card-band")).toHaveCSS(
    "background-color",
    naver,
  );
  await expect(card.getByTestId("login-card-band")).toContainText(
    "네이버 로그인",
  );
  for (const label of ["아이디", "비밀번호"]) {
    const box = await card.getByLabel(label).boundingBox();
    expect(box?.height ?? 0).toBeGreaterThanOrEqual(48);
    const size = await card
      .getByLabel(label)
      .evaluate((input) => parseFloat(getComputedStyle(input).fontSize));
    expect(size).toBeGreaterThanOrEqual(16);
  }
  // 저장은 묻지 않고 안내만 한다. 체크박스가 없다
  await expect(card).toContainText("다음부터 자동으로 로그인해요");
  await expect(card.getByRole("checkbox")).toHaveCount(0);
  // 좁은 화면은 칸을 누르면 여는 전체 화면 입력창에서 넣는다(스펙 REQ40)
  const narrow = (page.viewportSize()?.width ?? 1280) < 1024;
  const form = narrow ? await openSheet(page, card, "비밀번호") : card;
  await form.getByLabel("비밀번호").fill("fos-test-secret-Wb1");
  await form.getByRole("button", { name: "보기" }).click();
  await expect(form.getByLabel("비밀번호")).toHaveAttribute("type", "text");
  await form.getByRole("button", { name: "숨기기" }).click();
  await expect(form.getByLabel("비밀번호")).toHaveAttribute("type", "password");
  await form.getByLabel("아이디").fill("fos-test-user");
  const submit = form.getByRole("button", { name: "네이버로 로그인" });
  await expect(submit).toHaveCSS("background-color", naver);
  if (narrow) await form.getByRole("button", { name: "닫기" }).click();
  // 원격 화면은 맨 아래 작은 글 단추로만 연다
  await expect(card.getByRole("button", { name: "화면 열기" })).toHaveCount(1);
});

test("색을 정하지 않은 사이트는 기본 색과 이름의 첫 글자로 그리고, 인증번호는 큰 칸 하나다 @both", async ({
  page,
}) => {
  const plain = {
    ...STATE,
    site: "example.com",
    siteName: "example.com",
    step: "CODE",
    fields: ["code"],
  };
  const { card } = await cardWithLogin(page, plain, []);
  await expect(
    card.getByTestId("login-card-band").getByTestId("service-icon"),
  ).toContainText("E");
  await expect(card.getByLabel("인증번호")).toHaveCount(1);
  const box = await card.getByLabel("인증번호").boundingBox();
  expect(box?.height ?? 0).toBeGreaterThanOrEqual(56);
  await expect(card).toContainText(
    "인증번호는 이번 한 번만 쓰고 저장하지 않아요",
  );
});

test("저장한 값으로 다시 로그인하는 동안은 칸 없이 한 줄과 도는 표시만 보인다 @both", async ({
  page,
}) => {
  const relogging = {
    ...STATE,
    site: "",
    siteName: "",
    step: "UNKNOWN",
    fields: [],
    notice: "relogging",
  };
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({ json: [{ ...HANDOFF, originExecutionId: executionId }] }),
  );
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: relogging }),
  );
  await page.goto(`/chat/${conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("login-card");
  await expect(card.getByRole("status")).toContainText(
    "다시 로그인하는 중이에요",
  );
  await expect(card.getByTestId("login-card-text")).toHaveText(
    "저장한 로그인 정보로 다시 로그인하고 있어요. 잠시만 기다려 주세요.",
  );
  await expect(card.getByRole("textbox")).toHaveCount(0);
  await expect(card.getByRole("button", { name: "그만할래요" })).toBeVisible();
});

test("다른 카드에서 같은 사이트에 로그인하는 중이면 「로그인하는 중이에요」 를 보이고 누를 수 없는 단추는 막아 둔다 @both", async ({
  page,
}) => {
  const elsewhere = {
    ...STATE,
    step: "UNKNOWN",
    fields: [],
    notice: "elsewhere",
    screen: "secondary",
  };
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({ json: [{ ...HANDOFF, originExecutionId: executionId }] }),
  );
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: elsewhere }),
  );
  await page.goto(`/chat/${conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("login-card");
  await expect(card.getByRole("status")).toContainText("로그인하는 중이에요");
  await expect(card.getByTestId("login-card-text")).toHaveText(
    "다른 카드에서 로그인을 마치면 이어서 해요.",
  );
  await expect(card.getByRole("textbox")).toHaveCount(0);
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toHaveCount(0);
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeDisabled();
  await expect(card.getByRole("button", { name: "그만할래요" })).toBeEnabled();
});

test("끝난 카드의 저절로 마침이 거절되면 다시 저절로 보내지 않고, 카드를 새로 그리지 않으며, 로그인했다는 제목 대신 아직 마치지 못했다는 제목과 까닭을 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  let attempts = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({ json: [{ ...HANDOFF, originExecutionId: executionId }] }),
  );
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({
      json: { ...STATE, step: "DONE", fields: [], notice: null, tab: null },
    }),
  );
  await page.route(`**/handoffs/${ID}/close`, (route) => {
    attempts++;
    return route.fulfill({
      status: 409,
      json: { code: "BROWSER_LOGIN_NOT_DONE", message: "" },
    });
  });
  await page.goto(`/chat/${conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("login-card");
  await expect(card).toContainText("로그인했어요");
  // 카드가 지워졌다 새로 그려지면 이 표시가 사라진다
  await card.evaluate((element) => {
    element.dataset.kept = "yes";
  });

  await page.clock.runFor(2_000);
  await expect(card).toContainText(
    "아직 로그인이 안 됐어요. 카드의 안내대로 남은 단계를 마친 뒤 다시 눌러 주세요.",
  );
  await expect(card).toContainText("로그인을 아직 마치지 못했어요");
  await expect(card).not.toContainText("로그인했어요");
  expect(attempts).toBe(1);

  // 운영에서는 거절 뒤 1.7초마다 마침이 되풀이됐다. 시간이 지나도 더 보내지 않는다
  await page.clock.runFor(10_000);
  expect(attempts).toBe(1);
  await expect(card).toHaveAttribute("data-kept", "yes");

  // 다음 행동은 사람이 누른다
  await card.getByRole("button", { name: "다 했어요" }).click();
  await expect.poll(() => attempts).toBe(2);
  await expect(card).toHaveAttribute("data-kept", "yes");
});

test("승인이 끝나지 않았는데 「로그인을 마쳤어요」 를 누르면 카드를 둔 채 아직 로그인이 안 됐다고 알린다 @both", async ({
  page,
}) => {
  const { card, closes } = await cardWithLogin(page, SETTLED, []);
  await expect(card).toContainText("화면에서 남은 로그인 단계를 마쳐 주세요");
  let ready = false;
  await page.route(`**/handoffs/${ID}/close`, (route) =>
    ready
      ? route.fallback()
      : route.fulfill({
          status: 409,
          json: { code: "BROWSER_LOGIN_NOT_DONE", message: "" },
        }),
  );

  const done = card.getByRole("button", { name: "로그인을 마쳤어요" });
  await done.click();
  await expect(card).toContainText(
    "아직 로그인이 안 됐어요. 카드의 안내대로 남은 단계를 마친 뒤 다시 눌러 주세요.",
  );
  await expect(done).toBeVisible();
  expect(closes).toEqual([]);

  ready = true;
  await done.click();
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "DONE" }]);
});

test("마침이 거절된 뒤 서버가 다시 끝을 알리면 지난 거절 오류를 지우고 로그인했다는 제목으로 한 번 저절로 마친다 @both", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  let open = true;
  let current: object = SETTLED;
  const closes: unknown[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: open ? [{ ...HANDOFF, originExecutionId: executionId }] : [],
      }),
  );
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: current }),
  );
  await page.route(`**/handoffs/${ID}/close`, (route) => {
    closes.push(route.request().postDataJSON());
    if (closes.length === 1)
      return route.fulfill({
        status: 409,
        json: { code: "BROWSER_LOGIN_NOT_DONE", message: "" },
      });
    open = false;
    return route.fulfill({ json: { result: "CONTINUE" } });
  });
  await page.goto(`/chat/${conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("login-card");
  await expect(card).toContainText("화면에서 남은 로그인 단계를 마쳐 주세요");

  await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
  await expect(card).toContainText(
    "아직 로그인이 안 됐어요. 카드의 안내대로 남은 단계를 마친 뒤 다시 눌러 주세요.",
  );

  // 휴대폰 승인을 마쳐 서버가 작업 탭을 확인한 끝을 알린다
  current = { ...STATE, step: "DONE", fields: [], notice: null, tab: null };
  await expect(card).toContainText("로그인했어요");
  await expect(card).not.toContainText("아직 마치지 못했어요");
  await expect(card).not.toContainText("아직 로그인이 안 됐어요");
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "DONE" }, { outcome: "DONE" }]);
});

test("틀린 비밀번호면 안내와 칸이 다시 보이고 비밀번호 칸은 비어 있다 @both", async ({
  page,
}) => {
  const { card } = await cardWithLogin(page, STATE, [
    { ...STATE, step: "WRONG", notice: "wrong" },
  ]);

  await enterLogin(
    page,
    card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "nope"],
    ],
    "로그인",
    false,
  );

  await expect(card).toContainText("아이디나 비밀번호가 맞지 않아요");
  await expect(card.getByLabel("비밀번호")).toHaveValue("");
  await expect(card.getByLabel("아이디")).toHaveValue("fos-test-user");
});

test("보낸 값을 사이트 화면에 넣지 못했으면 카드를 접지 않고 「값을 넣지 못했어요」 와 큰 「화면 열기」 를 보이며 아이디는 남긴다 @both", async ({
  page,
}) => {
  const { card } = await cardWithLogin(page, STATE, [
    { ...STATE, notice: "unfilled", screen: "primary" },
  ]);

  await enterLogin(
    page,
    card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "fos-test-secret-Uf1"],
    ],
    "로그인",
    false,
  );

  await expect(card).toContainText(
    "값을 넣지 못했어요. 화면에서 직접 해 주세요.",
  );
  await expect(card.getByLabel("아이디")).toHaveValue("fos-test-user");
  await expect(card.getByLabel("비밀번호")).toHaveValue("");
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();
});

test("휴대폰 승인을 기다리면 제목이 무엇이 떴는지 말하고, 「로그인을 마쳤어요」 로 카드를 닫고 이어 간다 @both", async ({
  page,
}) => {
  const settled = await cardWithLogin(page, STATE, [
    { ...STATE, step: "HUMAN", fields: [], humanMethod: "휴대폰 앱 승인" },
  ]);
  await enterLogin(
    page,
    settled.card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "fos-test-secret-Wb1"],
    ],
    "로그인",
    false,
  );

  await expect(settled.card).toContainText(
    "화면에서 남은 로그인 단계를 마쳐 주세요",
  );
  // 제목은 판단이 쓴 방식으로 무엇이 떴는지 말한다
  await expect(settled.card).toContainText(
    "네이버 화면에 휴대폰 앱 승인이 떴어요",
  );
  await settled.card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(settled.closes).toEqual([{ outcome: "DONE" }]);
});

test("마친 로그인 카드는 갑자기 사라지지 않고 높이를 줄이며 접힌 뒤 빠진다 @both", async ({
  page,
}) => {
  // 검사는 움직임 줄이기로 돌아 접힘이 바로 끝난다. 이 테스트만 움직임을 켜 실제 높이 변화를 본다
  await page.emulateMedia({ reducedMotion: "no-preference" });
  const settled = await cardWithLogin(page, STATE, [
    { ...STATE, step: "HUMAN", fields: [] },
  ]);
  await enterLogin(
    page,
    settled.card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "fos-test-secret-Wb1"],
    ],
    "로그인",
    false,
  );
  await expect(settled.card).toContainText(
    "화면에서 남은 로그인 단계를 마쳐 주세요",
  );
  // 접히는 시간이 짧아 누른 뒤 따라 읽으면 놓칠 수 있다. 누르기 전에 화면이 접힘을 시작한 순간부터 빠질 때까지 높이를 프레임마다 적어 둔다
  await page.evaluate(() => {
    const store = window as unknown as { foldHeights?: number[] };
    store.foldHeights = [];
    const observer = new MutationObserver(() => {
      const box = document.querySelector<HTMLElement>(
        '[data-testid="fold-away"][data-folding]',
      );
      if (!box) return;
      observer.disconnect();
      const sample = () => {
        if (!box.isConnected) return;
        store.foldHeights!.push(box.getBoundingClientRect().height);
        requestAnimationFrame(sample);
      };
      sample();
    });
    observer.observe(document.body, {
      subtree: true,
      attributes: true,
      attributeFilter: ["data-folding"],
    });
  });

  await settled.card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  const heights = await page.evaluate(
    () => (window as unknown as { foldHeights: number[] }).foldHeights,
  );
  const first = heights[0] ?? 0;
  expect(
    first,
    `접힘을 시작할 때 카드 높이가 있다: ${heights.join(", ")}`,
  ).toBeGreaterThan(0);
  expect(
    heights.some((height) => height > 1 && height < first - 1),
    `높이가 한 번에 0 이 되지 않고 중간 높이를 거친다: ${heights.join(", ")}`,
  ).toBe(true);
  expect(settled.closes).toEqual([{ outcome: "DONE" }]);
});

test("제출 뒤 칸을 알아보지 못하는 화면이면 원격 화면을 저절로 열지 않고, 큰 「화면 열기」 를 누르면 지금 화면을 그 자리에 연다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { card } = await cardWithLogin(page, STATE, [
    { ...STATE, step: "UNKNOWN", fields: [], tab: "LOGIN1" },
  ]);
  await enterLogin(
    page,
    card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "fos-test-secret-Wb1"],
    ],
    "로그인",
    false,
  );
  // 제출 전 칸 화면에도 작은 「화면 열기」 가 있다. 칸이 사라져 바뀐 화면을 그린 뒤에 잰다
  await expect(card.getByLabel("아이디")).toHaveCount(0);

  // 스펙 DECISION64: 원격 화면은 사람이 누를 때만 연다
  const direct = card.getByRole("button", { name: "화면 열기" });
  await expect(direct).toBeVisible();
  // 큰 단추 하나만 있고 맨 아래 작은 글 단추는 없다
  await expect(direct).toHaveCount(1);
  await expect(card.getByTestId("login-card-screen")).toHaveCount(0);
  expect(await fake.opens()).toHaveLength(0);
  // 카드로 할 수 없는 화면이라 카드 폭을 채우는 기본 단추다
  const [directWidth, formWidth] = await Promise.all([
    direct.evaluate((element) => element.getBoundingClientRect().width),
    card
      .locator("form")
      .evaluate((element) => element.getBoundingClientRect().width),
  ]);
  expect(directWidth).toBe(formWidth);
  await direct.click();

  await expect(card.getByTestId("login-card-screen")).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    [
      "screen",
      { title: "로그인", url: "https://example.com/login", attached: false },
    ],
  ]);
  await expect(
    card.getByRole("img", { name: "내 브라우저 화면" }),
  ).toBeVisible();
  expect(fake.inputs.filter((input) => input.type === "tab")).toEqual([]);
});

test("원격 화면이 열려 있는 동안은 상태를 다시 읽지 않아, 로그인이 끝나도 「다 했어요」 전에 카드가 닫히지 않는다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const fake = await fakeScreen(page);
  const { card, closes } = await cardWithLogin(
    page,
    { ...STATE, step: "UNKNOWN", fields: [] },
    [],
  );
  await card.getByRole("button", { name: "화면 열기" }).click();
  const screen = card.getByTestId("login-card-screen");
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  // 사람이 원격 화면에서 로그인을 마쳐 서버 상태가 DONE 이 됐다
  let reads = 0;
  await page.route(`**/handoffs/${ID}/login`, (route) => {
    reads += 1;
    return route.fulfill({
      json: { ...STATE, step: "DONE", fields: [], notice: null, tab: null },
    });
  });

  await page.clock.runFor(6_000);

  expect(reads).toBe(0);
  await expect(screen).toBeVisible();
  await expect(screen.getByRole("button", { name: "다 했어요" })).toBeVisible();
  expect(closes).toEqual([]);
});

test("넘겨받은 화면의 「그만할래요」 는 서버를 부르지 않고 화면만 접어 카드의 칸으로 돌아가고, 넘기기는 닫지 않는다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { card, closes } = await cardWithLogin(page, STATE, []);
  const dones: string[] = [];
  await page.route(`**/handoffs/${ID}/login/done`, (route) => {
    dones.push(route.request().method());
    return route.fulfill({
      json: { ...STATE, step: "DONE", fields: [], tab: null },
    });
  });
  await card.getByRole("button", { name: "화면 열기" }).click();
  const screen = card.getByTestId("login-card-screen");
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);

  // 로그인 포기는 카드에 남은 단추가 맡는다(handoff-screen 스펙 DECISION35)
  await expect(screen.getByRole("button", { name: "화면 접기" })).toHaveCount(
    0,
  );
  await screen.getByRole("button", { name: "그만할래요" }).click();

  await expect(screen).toHaveCount(0);
  await expect(card.getByLabel("아이디")).toBeVisible();
  await expect(card.getByLabel("비밀번호")).toBeVisible();
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();
  expect(closes).toEqual([]);
  expect(dones).toEqual([]);

  // 접은 뒤 다시 펼치면 원격 화면을 새로 연다
  await card.getByRole("button", { name: "화면 열기" }).click();
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(2);
  await page.keyboard.press("Escape");
  await expect(screen).toHaveCount(0);

  // 접은 카드의 「그만할래요」 는 넘기기를 한 번만 닫는다
  await card.getByRole("button", { name: "그만할래요" }).click();
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "STOP" }]);
  expect(dones).toEqual([]);
});

const SETTLED = { ...STATE, step: "HUMAN", fields: [] };
const APPROVAL = {
  guide: ["카카오톡 메시지를 확인해 주세요. <b>굵게</b> **별표**"],
  remaining: 299,
  expired: false,
  actions: [
    {
      id: "0123456789abcdef0123456789abcdef",
      label: "다른 방법으로 인증",
      resend: false,
    },
  ],
};

test("5분 뒤 작업 탭이 아직 열리지 않았으면 승인 카드를 두고 다시 누르면 이어 간다 @both", async ({
  page,
}) => {
  await page.clock.install();
  await fakeScreen(page);
  const { card, closes } = await cardWithLogin(page, SETTLED, []);
  await expect(card).toContainText("화면에서 남은 로그인 단계를 마쳐 주세요");
  let ready = false;
  await page.route(`**/handoffs/${ID}/close`, (route) =>
    ready
      ? route.fallback()
      : route.fulfill({
          status: 409,
          json: { code: "BROWSER_LOGIN_BUSY", message: "" },
        }),
  );

  await page.clock.runFor(5 * 60_000 + 2_000);

  await expect(card.getByTestId("login-card-screen")).toHaveCount(0);
  const done = card.getByRole("button", { name: "로그인을 마쳤어요" });
  await done.click();
  await expect(card).toContainText(
    "로그인 완료를 기다리고 있어요. 잠시 뒤 다시 눌러 주세요.",
  );
  expect(closes).toEqual([]);

  ready = true;
  await done.click();
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "DONE" }]);
});

test("승인 화면이면 안내 글을 글자 그대로, 남은 시간을 1초마다 줄여 보이고 화면의 단추를 카드 단추로 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: APPROVAL },
    [],
  );
  const approval = card.getByTestId("login-approval");

  await expect(approval).toContainText(
    "카카오톡 메시지를 확인해 주세요. <b>굵게</b> **별표**",
  );
  await expect(approval.locator("b")).toHaveCount(0);
  await expect(card.getByTestId("login-approval-remaining")).toHaveText(
    "남은 시간 4:59",
  );
  await expect(
    approval.getByRole("button", { name: "다른 방법으로 인증" }),
  ).toBeVisible();
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toBeVisible();

  await page.clock.runFor(1_000);
  await expect(card.getByTestId("login-approval-remaining")).toHaveText(
    "남은 시간 4:58",
  );
});

test("남은 시간이 0 이 되면 「시간이 지났어요」 와 「다시 요청」 을 보이고 「로그인을 마쳤어요」 는 숨긴다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: { ...APPROVAL, remaining: 2 } },
    [],
  );
  await expect(card.getByTestId("login-approval-remaining")).toHaveText(
    "남은 시간 0:02",
  );
  // 그 뒤 다시 읽은 화면에서 남은 시간을 찾지 못하면 앞의 끝 시각을 그대로 쓴다
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({
      json: { ...SETTLED, approval: { ...APPROVAL, remaining: null } },
    }),
  );

  await page.clock.runFor(3_000);

  await expect(card).toContainText("시간이 지났어요");
  await expect(card.getByRole("button", { name: "다시 요청" })).toBeVisible();
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toHaveCount(0);
  await expect(card.getByTestId("login-card-text")).toHaveCount(0);
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();
});

test("끝난 뒤 저절로 닫기가 실패하면 「다 했어요」 로 다시 닫을 수 있다 @both", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  let open = true;
  let attempts = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: open ? [{ ...HANDOFF, originExecutionId: executionId }] : [],
      }),
  );
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({
      json: { ...STATE, step: "DONE", fields: [], notice: "saved", tab: null },
    }),
  );
  await page.route(`**/handoffs/${ID}/close`, (route) => {
    attempts++;
    if (attempts === 1)
      return route.fulfill({
        status: 502,
        json: { code: "INTERNAL_ERROR", message: "" },
      });
    open = false;
    return route.fulfill({ json: { result: "CONTINUE" } });
  });
  await page.goto(`/chat/${conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("login-card");
  await expect(card).toContainText("로그인 정보를 저장했어요");

  await card.getByRole("button", { name: "다 했어요" }).click();

  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(attempts).toBe(2);
});

test("원격 화면으로 로그인했는데 값을 받지 못했으면 다시 넣을 칸을 보이고, 넣은 값은 저장만 하고 카드를 닫는다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { card, posts, closes } = await cardWithLogin(
    page,
    { ...STATE, step: "UNKNOWN", fields: [] },
    [{ ...STATE, step: "DONE", fields: [], notice: "saved", tab: null }],
  );
  const steps: string[] = [];
  await page.route(`**/handoffs/${ID}/login/screen`, (route) => {
    steps.push("screen");
    // 처음 한 번은 화면 준비가 실패한다. 감지 없이 화면을 열지 않고 오류를 보인다
    if (steps.length === 1)
      return route.fulfill({
        status: 409,
        json: { code: "BROWSER_LOGIN_BUSY", message: "" },
      });
    return route.fulfill({
      json: { ...STATE, step: "UNKNOWN", fields: [], tab: "LOGIN9" },
    });
  });
  await page.route(`**/handoffs/${ID}/login/done`, (route) => {
    steps.push("done");
    // 처음 한 번은 통신이 실패한다. 받은 값을 잃지 않게 카드와 화면이 남아 다시 누를 수 있다
    if (steps.filter((step) => step === "done").length === 1)
      return route.fulfill({
        status: 502,
        json: { code: "INTERNAL_ERROR", message: "" },
      });
    return route.fulfill({
      json: {
        ...STATE,
        step: "DONE",
        fields: ["username", "password"],
        notice: "reenter",
        tab: null,
      },
    });
  });

  await card.getByRole("button", { name: "화면 열기" }).click();
  const screen = card.getByTestId("login-card-screen");
  await expect(card).toContainText(
    "로그인하는 중이에요. 잠시 뒤 다시 해 주세요.",
  );
  await expect(screen).toHaveCount(0);
  await card.getByRole("button", { name: "화면 열기" }).click();
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    [
      "screen",
      { title: "로그인", url: "https://example.com/login", attached: false },
    ],
  ]);
  await expect(
    card.getByRole("img", { name: "내 브라우저 화면" }),
  ).toBeVisible();
  expect(fake.inputs.filter((input) => input.type === "tab")).toEqual([]);
  await screen.getByRole("button", { name: "다 했어요" }).click();
  await expect(screen).toContainText("로그인하지 못했어요");
  expect(closes).toEqual([]);
  await screen.getByRole("button", { name: "다 했어요" }).click();

  await expect(screen).toHaveCount(0);
  await expect(card).toContainText(
    "다음에 자동으로 로그인하도록 아이디와 비밀번호를 저장할까요?",
  );
  await expect(card.getByRole("button", { name: "화면 열기" })).toHaveCount(0);
  await enterLogin(
    page,
    card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "fos-test-secret-Wb1"],
    ],
    "저장",
  );

  await expect(card).toContainText("로그인 정보를 저장했어요");
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(steps).toEqual(["screen", "screen", "done", "done"]);
  expect(posts).toEqual([
    { username: "fos-test-user", password: "fos-test-secret-Wb1" },
  ]);
  expect(closes).toEqual([{ outcome: "DONE" }]);
});

test("원격 화면에서 「다 했어요」 를 눌렀는데 아직 아이디와 비밀번호가 남았다는 카드가 오면 넘기기를 마치지 않고 화면을 닫아 그 칸을 보인다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { card, closes } = await cardWithLogin(
    page,
    { ...STATE, step: "UNKNOWN", fields: [] },
    [],
  );
  await page.route(`**/handoffs/${ID}/login/screen`, (route) =>
    route.fulfill({
      json: { ...STATE, step: "UNKNOWN", fields: [], tab: "LOGIN9" },
    }),
  );
  await page.route(`**/handoffs/${ID}/login/done`, (route) =>
    route.fulfill({ json: { ...STATE, tab: "LOGIN9" } }),
  );

  await card.getByRole("button", { name: "화면 열기" }).click();
  const screen = card.getByTestId("login-card-screen");
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    [
      "screen",
      { title: "로그인", url: "https://example.com/login", attached: false },
    ],
  ]);
  await screen.getByRole("button", { name: "다 했어요" }).click();

  await expect(screen).toHaveCount(0);
  await expect(card.getByLabel("아이디")).toBeVisible();
  await expect(card.getByLabel("비밀번호")).toBeVisible();
  await expect(page.getByTestId("login-card")).toHaveCount(1);
  expect(closes).toEqual([]);
});

test("카드 단추를 누르면 그 번호를 서버에 보내며 응답 전에 한 줄로 접고, 돌아온 인증번호 단계의 칸을 보인다 @both", async ({
  page,
}) => {
  // 2초마다 다시 읽기가 단추 응답 뒤에 끼어 카드를 되돌리지 않게 시계를 멈춰 둔다
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: APPROVAL },
    [],
  );
  const actions: unknown[] = [];
  let release = () => {};
  const answered = new Promise<void>((resolve) => (release = resolve));
  await page.route(`**/handoffs/${ID}/login/action`, async (route) => {
    actions.push(route.request().postDataJSON());
    await answered;
    return route.fulfill({
      json: { ...STATE, step: "CODE", fields: ["code"] },
    });
  });
  const button = card.getByRole("button", { name: "다른 방법으로 인증" });

  await button.click();
  // 보내는 동안은 단추 없이 누른 종류의 한 줄로 접어 두 번 보내지 않는다(in-chat-login 스펙 DECISION105)
  await expect(card.getByTestId("login-card-working")).toContainText(
    "요청을 확인했어요. 계속해 볼게요.",
  );
  await expect(card.getByRole("button")).toHaveCount(0);
  release();

  await expect(card.getByLabel("인증번호")).toBeVisible();
  await expect(card).toContainText("문자로 받은 인증번호를 넣어 주세요");
  expect(actions).toEqual([{ action: APPROVAL.actions[0].id }]);
});

/** 서버가 잘라 보낸 그림 글자 그림이다. 1x1 PNG 다. */
const CAPTCHA_PNG =
  "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

test("2단계 인증 화면의 요청 단추를 누르면 그 번호를 보내고, 서버가 누른 단추는 「다시 보내기」 로 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const requests = [
    { id: "aaaaaaaaaaaaaaaa", label: "문자로 받기", resend: false },
    { id: "bbbbbbbbbbbbbbbb", label: "메일로 받기", resend: false },
  ];
  const { card } = await cardWithLogin(
    page,
    { ...STATE, step: "CODE", fields: [], codeRequests: requests },
    [],
  );
  const actions: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    actions.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        step: "CODE",
        fields: ["code"],
        codeRequests: [{ ...requests[1], resend: true }],
      },
    });
  });
  const buttons = card
    .getByTestId("login-card-code-requests")
    .getByRole("button");
  await expect(card).toContainText("인증번호를 받을 곳을 골라 주세요");
  await expect(buttons).toHaveText(["문자로 받기", "메일로 받기"]);

  await buttons.last().click();

  await expect(card.getByLabel("인증번호")).toBeVisible();
  await expect(buttons).toHaveText(["다시 보내기"]);
  await expect(card).toContainText("받은 인증번호를 넣어 주세요");
  expect(actions).toEqual([{ action: "bbbbbbbbbbbbbbbb" }]);
});

test("보안 질문은 질문 글과 가린 답 칸을, 그림 글자는 그림과 「다른 그림」, 글자 칸을 보이고 넣은 값을 한 번만 보낸다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const question = "가장 기억에 남는 선생님 이름은?";
  const asked = "영수증의 총 금액은 얼마인가요?";
  const { card, posts } = await cardWithLogin(
    page,
    { ...STATE, step: "QUESTION", fields: ["answer"], question },
    [
      {
        ...STATE,
        step: "CAPTCHA",
        fields: ["captcha"],
        captcha: { image: CAPTCHA_PNG, refresh: "cccccccccccccccc" },
        siteMessage: asked,
      },
      { ...STATE, step: "DONE", fields: [], notice: "saved", tab: null },
    ],
  );
  const actions: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    actions.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        step: "CAPTCHA",
        fields: ["captcha"],
        captcha: { image: CAPTCHA_PNG, refresh: "dddddddddddddddd" },
        siteMessage: asked,
      },
    });
  });

  await expect(card.getByTestId("login-card-question")).toHaveText(question);
  await expect(card).toContainText("화면의 질문에 답해 주세요");
  // 답 칸의 이름은 화면의 질문 글이다
  await expect(card.getByLabel(question)).toHaveAttribute("type", "password");
  await enterLogin(page, card, [[question, "김선생"]], "확인");

  const picture = card.getByTestId("login-card-captcha");
  await expect(picture).toHaveAttribute("src", CAPTCHA_PNG);
  await expect(card.getByTestId("login-card-question")).toHaveText(asked);
  await card.getByRole("button", { name: "다른 그림" }).click();
  await expect.poll(() => actions).toEqual([{ action: "cccccccccccccccc" }]);
  await enterLogin(page, card, [[asked, "XK3P9"]], "확인");

  await expect
    .poll(() => posts)
    .toEqual([{ answer: "김선생" }, { captcha: "XK3P9" }]);
});

test("그림 보안문자 카드는 판단이 옮긴 화면의 물음을 띠가 아니라 그림 아래 답 칸 바로 위 Q 줄에 한 번만 보이고, 그 물음이 답 칸의 이름이며 그림을 카드 폭으로 그린다 @both", async ({
  page,
}) => {
  const asked = "가장 비싼 물건의 개당 가격을 넣어 주세요";
  const { card } = await cardWithLogin(
    page,
    {
      ...STATE,
      step: "CAPTCHA",
      fields: ["captcha"],
      captcha: { image: CAPTCHA_PNG, refresh: null },
      siteMessage: asked,
    },
    [],
  );

  const line = card.getByTestId("login-card-question");
  await expect(line).toHaveText(asked);
  // 물음은 띠에 함께 두지 않는다. 카드에 한 번만 보인다
  await expect(card.getByText(asked)).toHaveCount(1);
  await expect(card).not.toContainText("로그인을 받지 않았어요");
  const picture = card.getByTestId("login-card-captcha");
  await expect(picture).toBeVisible();
  const input = card.getByLabel(asked);
  await expect(input).toBeVisible();
  const box = await picture.boundingBox();
  const cardBox = await card.boundingBox();
  const lineBox = await line.boundingBox();
  const inputBox = await input.boundingBox();
  // 그림은 카드 폭의 대부분을 쓴다. 옛 카드는 높이 56px 띠에 줄여 그려 물음이 잘렸다
  expect(box!.width).toBeGreaterThan(cardBox!.width * 0.6);
  // 그림 → Q 줄 → 답 칸 순서다
  expect(lineBox!.y).toBeGreaterThan(box!.y + box!.height);
  expect(inputBox!.y).toBeGreaterThan(lineBox!.y + lineBox!.height - 1);
});

test("그림 보안문자 카드에 판단이 옮긴 물음이 없으면 Q 줄에 기본 안내를 보이고 그 줄이 답 칸의 이름이다", async ({
  page,
}) => {
  const { card } = await cardWithLogin(
    page,
    {
      ...STATE,
      step: "CAPTCHA",
      fields: ["captcha"],
      captcha: { image: CAPTCHA_PNG, refresh: null },
    },
    [],
  );

  const line = card.getByTestId("login-card-question");
  await expect(line).not.toBeEmpty();
  const text = (await line.textContent()) ?? "";
  await expect(card.getByLabel(text)).toBeVisible();
});

test("시간이 지난 카드의 「다시 요청」 은 서버에 한 번 보내고 돌아온 새 승인 화면의 남은 시간을 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: { ...APPROVAL, expired: true } },
    [],
  );
  let retries = 0;
  await page.route(`**/handoffs/${ID}/login/retry`, (route) => {
    retries += 1;
    return route.fulfill({
      json: { ...SETTLED, approval: { ...APPROVAL, remaining: 180 } },
    });
  });
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({
      json: { ...SETTLED, approval: { ...APPROVAL, remaining: 180 } },
    }),
  );

  await card.getByRole("button", { name: "다시 요청" }).click();

  await expect(card.getByTestId("login-approval-remaining")).toHaveText(
    "남은 시간 3:00",
  );
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toBeVisible();
  expect(retries).toBe(1);
});

test("남은 시간이 지난 뒤 「다시 요청」 의 응답이 남은 시간 없는 승인 화면이면 앞의 끝 시각을 버려 다시 승인을 기다린다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: { ...APPROVAL, remaining: 2 } },
    [],
  );
  const again = { ...SETTLED, approval: { ...APPROVAL, remaining: null } };
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: again }),
  );
  await page.route(`**/handoffs/${ID}/login/retry`, (route) =>
    route.fulfill({ json: again }),
  );
  await page.clock.runFor(3_000);
  await expect(card).toContainText("시간이 지났어요");

  await card.getByRole("button", { name: "다시 요청" }).click();

  await expect(card).toContainText("카카오톡 메시지를 확인해 주세요");
  await expect(card).not.toContainText("시간이 지났어요");
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toBeVisible();
  await expect(card.getByTestId("login-approval-remaining")).toHaveCount(0);
});

test("단추를 보내기 전에 시작한 상태 읽기가 늦게 와도 단추 응답의 새 단계를 덮지 않는다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: APPROVAL },
    [],
  );
  let releaseRead = () => {};
  const lateRead = new Promise<void>((resolve) => (releaseRead = resolve));
  let reads = 0;
  await page.route(`**/handoffs/${ID}/login`, async (route) => {
    reads += 1;
    // 단추를 누르기 전에 시작한 읽기를 붙잡았다가 단추 응답 뒤에 옛 승인 화면으로 답한다
    await lateRead;
    return route.fulfill({ json: { ...SETTLED, approval: APPROVAL } });
  });
  await page.route(`**/handoffs/${ID}/login/action`, (route) =>
    route.fulfill({ json: { ...STATE, step: "CODE", fields: ["code"] } }),
  );
  await page.clock.runFor(2_000);
  await expect.poll(() => reads).toBe(1);

  await card.getByRole("button", { name: "다른 방법으로 인증" }).click();
  await expect(card.getByLabel("인증번호")).toBeVisible();
  // 붙잡았던 읽기의 응답이 화면에 닿을 때까지 기다린다
  const late = page.waitForResponse(`**/handoffs/${ID}/login`);
  releaseRead();
  await late;

  await expect(card.getByLabel("인증번호")).toBeVisible();
  await expect(card.getByTestId("login-approval")).toHaveCount(0);
});

test("화면을 읽는 동안 도는 표시를 보이고 1초 뒤 다시 읽어 판단이 끝나면 칸을 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...STATE, step: "JUDGING", fields: [], screen: "secondary" },
    [],
  );
  let reads = 0;
  await page.route(`**/handoffs/${ID}/login`, (route) => {
    reads += 1;
    return route.fulfill({ json: STATE });
  });
  await expect(card.getByTestId("login-card-judging")).toHaveText(
    "로그인 화면을 읽고 있어요",
  );
  await expect(card.getByRole("button", { name: "화면 열기" })).toHaveCount(1);

  await page.clock.runFor(1_000);

  await expect.poll(() => reads).toBeGreaterThan(0);
  await expect(card.getByLabel("아이디")).toBeVisible();
  await expect(card.getByTestId("login-card-judging")).toHaveCount(0);
});

test("로그인 화면이 아니면 안내와 큰 「화면 열기」, 「로그인을 마쳤어요」 를 보인다 @both", async ({
  page,
}) => {
  const { card, closes } = await cardWithLogin(
    page,
    { ...STATE, step: "NOT_LOGIN", fields: [], screen: "primary" },
    [],
  );

  await expect(card.getByTestId("login-card-text")).toContainText(
    "로그인 화면을 찾지 못했어요",
  );
  const screen = card.getByRole("button", { name: "화면 열기" });
  await expect(screen).toHaveCount(1);
  await expect(screen).toHaveClass(/h-1[2-9]|h-\[/);
  await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
  await expect.poll(() => closes.length).toBe(1);
});

test("펼친 카드는 칸 단계에서도 다시 읽어 사이트 화면이 승인으로 바뀌면 승인 카드를 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(page, STATE, []);
  await expect(card.getByLabel("아이디")).toBeVisible();
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: { ...SETTLED, approval: APPROVAL } }),
  );

  await page.clock.runFor(2_000);

  await expect(card.getByTestId("login-approval")).toContainText(
    "카카오톡 메시지를 확인해 주세요.",
  );
  await expect(card.getByLabel("아이디")).toHaveCount(0);
});

test("승인 단추는 쓰임이 있으면 그 이름을, 없으면 긴 화면 글을 자르지 않고 줄을 바꿔 보인다 @both", async ({
  page,
}) => {
  const long =
    "등록한 휴대폰으로 인증 요청을 다시 보내고 앱에서 확인하기 (최대 3회까지 다시 보낼 수 있어요)";
  const actions = [
    {
      id: "0123456789abcdef0123456789abcdef",
      label: long,
      resend: false,
      use: null,
    },
    {
      id: "fedcba9876543210fedcba9876543210",
      label: "Resend",
      resend: true,
      use: "RESEND",
    },
  ];
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: { ...APPROVAL, actions } },
    [],
  );
  const approval = card.getByTestId("login-approval");

  const wrapped = approval.getByRole("button", { name: long });
  await expect(wrapped).toHaveText(long);
  await expect(
    approval.getByRole("button", { name: "다시 보내기" }),
  ).toBeVisible();
  const fits = await wrapped.evaluate(
    (button) => button.scrollWidth <= button.clientWidth,
  );
  expect(fits).toBe(true);
});

test("사이트 칸과 간편 로그인 단추를 함께 보이고, 간편 로그인을 고르면 고른 번호를 보내 계정 로그인 칸을 보인다 @both", async ({
  page,
}) => {
  const providers = [
    { id: MOMO, name: "모모", label: "모모로 로그인" },
    { id: "fedcba9876543210", name: "페이스북", label: "페이스북으로 로그인" },
  ];
  const { card } = await cardWithLogin(
    page,
    { ...STATE, providers, provider: null },
    [],
  );
  const choices = card.getByTestId("login-card-options");
  await expect(choices).toBeVisible();
  // 묻는 단계 없이 칸과 "또는" 아래 간편 로그인 단추가 함께 보인다(스펙 DECISION64)
  await expect(card.getByLabel("아이디")).toBeVisible();
  await expect(choices).toContainText("또는");
  // 아이콘 글자는 화면 읽기에서 감추므로 단추 이름으로 본다
  await expect(choices.getByRole("button")).toHaveCount(2);
  await expect(choices.getByRole("button").first()).toHaveAccessibleName(
    "모모로 계속",
  );
  await expect(choices.getByRole("button").last()).toHaveAccessibleName(
    "페이스북으로 계속",
  );

  const again = card;
  const methods: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    methods.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        site: "naver.com",
        providers: [],
        provider: {
          site: "momo-id.net",
          siteName: "momo-id.net",
          name: "모모",
        },
        tab: "POP1",
      },
    });
  });
  await again
    .getByTestId("login-card-options")
    .getByRole("button", { name: "모모로 계속" })
    .click();

  await expect(again.getByTestId("login-card-provider")).toHaveText(
    "모모 계정으로 로그인",
  );
  await expect(again.getByLabel("아이디")).toBeVisible();
  await expect(again.getByTestId("login-card-options")).toHaveCount(0);
  expect(methods).toEqual([{ id: MOMO }]);
});

test("기억한 간편 로그인이면 선택지 없이 한 번만 고르며 응답 전에 「모모 로그인을 확인했어요」 한 줄로 접고, 서버가 선택지를 돌려주면 선택지를 보인다 @both", async ({
  page,
}) => {
  const methods: unknown[] = [];
  let release = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(`**/handoffs/${ID}/login/method`, async (route) => {
    methods.push(route.request().postDataJSON());
    await held;
    // 화면에 같은 글의 단추가 없어 서버가 선택지를 다시 돌려준다
    return route.fulfill({
      json: {
        ...STATE,
        providers: [
          { id: "00112233aabbccdd", name: "Zeta", label: "Continue with Zeta" },
        ],
        method: null,
      },
    });
  });
  const { card } = await cardWithLogin(
    page,
    { ...STATE, method: { id: MOMO, name: "모모", label: "모모로 로그인" } },
    [],
  );

  // 펼치자마자 기억한 방식을 고르고, 응답을 기다리는 동안 카드는 그 제공자의 한 줄로 접힌다(in-chat-login 설계 「PR11 접힌 줄과 서버 단계」)
  await expect(card.getByTestId("login-card-working")).toContainText(
    "모모 로그인을 확인했어요. 로그인해 볼게요.",
  );
  await expect(card.getByTestId("login-card-options")).toHaveCount(0);
  await expect(card.getByLabel("아이디")).toHaveCount(0);
  await expect.poll(() => methods).toEqual([{ id: MOMO }]);
  release();

  const choices = card.getByTestId("login-card-options");
  await expect(choices.getByRole("button")).toHaveCount(1);
  await expect(choices.getByRole("button")).toHaveAccessibleName("Zeta로 계속");
  await expect(card.getByTestId("login-card-method")).toHaveCount(0);
  expect(methods).toHaveLength(1);
});

test("기억한 간편 로그인을 고르는 요청이 실패하면 다시 누를 단추를 보인다 @both", async ({
  page,
}) => {
  let calls = 0;
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    calls += 1;
    return calls === 1
      ? route.fulfill({
          status: 409,
          json: { code: "BROWSER_LOGIN_BUSY", message: "busy" },
        })
      : route.fulfill({
          json: {
            ...STATE,
            providers: [],
            provider: {
              site: "momo-id.net",
              siteName: "momo-id.net",
              name: "모모",
            },
            tab: "POP1",
          },
        });
  });
  const { card } = await cardWithLogin(
    page,
    { ...STATE, method: { id: MOMO, name: "모모", label: "모모로 로그인" } },
    [],
  );

  await card.getByRole("button", { name: "모모로 다시 로그인" }).click();

  await expect(card.getByTestId("login-card-provider")).toHaveText(
    "모모 계정으로 로그인",
  );
  expect(calls).toBe(2);
});

test("기억한 간편 로그인이 있어도 접힌 카드는 고르지 않고, 펼친 뒤에 한 번 고른다 @both", async ({
  page,
}) => {
  const methods: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    methods.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        providers: [],
        provider: {
          site: "momo-id.net",
          siteName: "momo-id.net",
          name: "모모",
        },
        tab: "POP1",
      },
    });
  });
  const { card } = await cardWithLogin(
    page,
    { ...STATE, method: { id: MOMO, name: "모모", label: "모모로 로그인" } },
    [],
    false,
  );
  // 대화를 열기만 해서는 로그인 탭을 열거나 승인 요청을 보내지 않는다
  await page.waitForTimeout(500);
  expect(methods).toEqual([]);

  await card.getByRole("button", { name: "로그인하기" }).click();

  await expect(card.getByTestId("login-card-provider")).toHaveText(
    "모모 계정으로 로그인",
  );
  expect(methods).toEqual([{ id: MOMO }]);
});

test("펼친 카드가 기억한 간편 로그인을 고른 결과가 칸을 알아보지 못하는 화면이어도 원격 화면을 저절로 열지 않는다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const methods: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    methods.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        step: "UNKNOWN",
        fields: [],
        providers: [],
        method: null,
        tab: "POP1",
      },
    });
  });
  const { card } = await cardWithLogin(
    page,
    { ...STATE, method: { id: MOMO, name: "모모", label: "모모로 로그인" } },
    [],
  );

  const direct = card.getByRole("button", { name: "화면 열기" });
  await expect(direct).toBeVisible();
  expect(methods).toEqual([{ id: MOMO }]);
  await expect(card.getByTestId("login-card-screen")).toHaveCount(0);
  expect(await fake.opens()).toHaveLength(0);

  await direct.click();
  await expect(card.getByTestId("login-card-screen")).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
});

const BUSY = {
  status: 409,
  json: { code: "BROWSER_LOGIN_BUSY", message: "a card login is in progress" },
};

test("제출 중에 응답이 끝나 카드 자리가 바뀌어도 새 카드가 승인 기다림을 보인다 @both", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  const events = await routeHandoffEvents(page, conversationId);
  let origin: number | null = executionId;
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({ json: [{ ...HANDOFF, originExecutionId: origin }] }),
  );
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  let reads = 0;
  let moved = false;
  await page.route(`**/handoffs/${ID}/login`, async (route) => {
    if (route.request().method() === "POST") {
      await held;
      return route.fulfill({ json: SETTLED });
    }
    if (!moved) return route.fulfill({ json: STATE });
    // 제출이 잠금을 쥔 동안 새 카드의 처음 읽기는 겹침을 받는다
    reads += 1;
    return reads <= 2 ? route.fulfill(BUSY) : route.fulfill({ json: STATE });
  });
  await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
  const card = page.getByTestId("login-card");
  await enterLogin(
    page,
    card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "fos-test-secret-Wb1"],
    ],
    "로그인",
    false,
  );

  // 응답이 끝나 카드의 자리가 바뀌어 새로 그려진다
  moved = true;
  origin = null;
  await events.bump();
  await expect.poll(() => reads).toBeGreaterThan(0);
  release();

  const next = page.getByTestId("login-card");
  await expect(next).toContainText("화면에서 남은 로그인 단계를 마쳐 주세요");
  await expect(
    next.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toBeVisible();
});

test("새 카드의 처음 읽기가 제출 응답보다 늦게 와도 제출 응답의 단계를 덮지 않는다 @both", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  const events = await routeHandoffEvents(page, conversationId);
  let origin: number | null = executionId;
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({ json: [{ ...HANDOFF, originExecutionId: origin }] }),
  );
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  let reads = 0;
  let postFinished = () => {};
  const postDone = new Promise<void>((resolve) => (postFinished = resolve));
  let moved = false;
  await page.route(`**/handoffs/${ID}/login`, async (route) => {
    if (route.request().method() === "POST") {
      await held;
      await route.fulfill({ json: SETTLED });
      return postFinished();
    }
    if (!moved) return route.fulfill({ json: STATE });
    // 제출이 잠금을 쥔 동안 새 카드의 처음 읽기는 겹침을 받는다
    reads += 1;
    // 제출 전 상태를 읽은 응답이 제출 응답보다 늦게 도착한다
    await postDone;
    return route.fulfill({ json: STATE });
  });
  await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
  const card = page.getByTestId("login-card");
  await enterLogin(
    page,
    card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "fos-test-secret-Wb1"],
    ],
    "로그인",
    false,
  );

  // 응답이 끝나 카드의 자리가 바뀌어 새로 그려진다
  moved = true;
  origin = null;
  await events.bump();
  await expect.poll(() => reads).toBeGreaterThan(0);
  release();

  const next = page.getByTestId("login-card");
  await expect(next).toContainText("화면에서 남은 로그인 단계를 마쳐 주세요");
  await expect(
    next.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toBeVisible();
});

test("처음 읽기가 겹침이면 다시 읽고, 계속 실패하면 오류와 다시 읽기를 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  let fail = true;
  const { card } = await cardWithLogin(page, STATE, []);
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    fail ? route.fulfill(BUSY) : route.fulfill({ json: { ...SETTLED } }),
  );
  await page.reload();
  const again = page.getByTestId("login-card");
  // 단언 실패마다 기다리지 않고, 시계를 다시 읽기 주기만큼 앞당기며 단추가 생겼는지 바로 본다.
  await advanceClockUntil(
    page,
    2_000,
    async () =>
      (await again.getByRole("button", { name: "다시 읽기" }).count()) > 0,
    "계속 실패한 뒤의 다시 읽기 단추",
  );
  await expect(again.getByRole("button", { name: "다시 읽기" })).toBeVisible();
  fail = false;
  await again.getByRole("button", { name: "다시 읽기" }).click();
  await expect(again).toContainText("화면에서 남은 로그인 단계를 마쳐 주세요");
  void card;
});

/** Google 계정으로 LinkedIn 에 로그인하는 중 제공자 화면에 멈춘 카드다. 서버는 두 단계에 큰 화면 단추(`primary`)를 준다. */
const PROVIDER_STEP = {
  ...STATE,
  site: "linkedin.com",
  siteName: "LinkedIn",
  fields: [],
  provider: { site: "google.com", siteName: "Google", name: "Google" },
  screen: "primary",
};
const ALLOW = "a1a1a1a1a1a1a1a1";

test("제공자의 정보 제공 동의 화면이면 접힌 카드를 펼쳐 알려 줄 정보와 「동의하고 계속」 을 보이고, 사람이 누를 때만 허용 단추 번호를 보낸다 @both", async ({
  page,
}) => {
  // 2초마다 다시 읽기가 단추 응답 뒤에 끼어 카드를 되돌리지 않게 시계를 멈춰 둔다
  await page.clock.install();
  const consent = {
    ...PROVIDER_STEP,
    step: "CONSENT",
    consent: { items: ["이름", "이메일 주소"], allow: ALLOW },
  };
  const { card } = await cardWithLogin(page, consent, []);
  const actions: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    actions.push(route.request().postDataJSON());
    return route.fulfill({
      json: { ...PROVIDER_STEP, step: "JUDGING", screen: "secondary" },
    });
  });

  await expect(card.getByTestId("login-card-consent")).toContainText(
    "Google 계정의 아래 정보를 LinkedIn에 알려 줘도 될까요?",
  );
  await expect(
    card.getByTestId("login-card-consent-items").getByRole("listitem"),
  ).toHaveText(["이름", "이메일 주소"]);
  await expect(card).toContainText("알려 줄 정보를 확인해 주세요");
  // 서버가 큰 화면 단추로 보내도 카드로 할 수 있으니 「화면 열기」 는 맨 아래 작은 글 단추다
  const screenButtons = card.getByRole("button", {
    name: "화면 열기",
  });
  await expect(screenButtons).toHaveCount(1);
  await expect(screenButtons).toHaveClass(/underline/);
  await expect(card.getByRole("button", { name: "그만할래요" })).toBeVisible();
  // 사람이 누르기 전에는 허용 단추를 누르라고 보내지 않는다
  expect(actions).toEqual([]);

  await card.getByRole("button", { name: "동의하고 계속" }).click();

  await expect(card.getByTestId("login-card-judging")).toBeVisible();
  await expect(card.getByTestId("login-card-consent")).toHaveCount(0);
  expect(actions).toEqual([{ action: ALLOW }]);
});

test("계정 고르기 화면이면 화면의 계정 글을 단추로 보이고, 처음 쓰는 앱의 정보 제공 안내도 함께 보이며 고른 항목 번호만 보낸다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const accounts = [
    { id: "b1b1b1b1b1b1b1b1", texts: ["홍길동", "hong@example.com"] },
    { id: "c2c2c2c2c2c2c2c2", texts: ["홍길동", "gildong.work@example.com"] },
  ];
  const informed = {
    ...PROVIDER_STEP,
    step: "ACCOUNT",
    consent: { items: ["이름", "프로필 사진"], allow: null },
    accounts,
  };
  const { card } = await cardWithLogin(page, informed, []);
  const actions: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    actions.push(route.request().postDataJSON());
    return route.fulfill({
      json: { ...PROVIDER_STEP, step: "JUDGING", screen: "secondary" },
    });
  });

  const list = card.getByTestId("login-card-accounts");
  await expect(list).toContainText(
    "계정을 고르면 Google 계정의 아래 정보를 LinkedIn에 알려 줘요",
  );
  await expect(list.getByRole("listitem")).toHaveText(["이름", "프로필 사진"]);
  await expect(card).toContainText("로그인할 계정을 골라 주세요");
  const buttons = list.getByRole("button");
  await expect(buttons).toHaveText([
    "홍길동hong@example.com",
    "홍길동gildong.work@example.com",
  ]);
  // 동의 안내만 있고 허용 단추가 없으니 「동의하고 계속」 은 없다
  await expect(card.getByRole("button", { name: "동의하고 계속" })).toHaveCount(
    0,
  );
  await expect(card.getByRole("button", { name: "화면 열기" })).toHaveClass(
    /underline/,
  );
  expect(actions).toEqual([]);

  await buttons.last().click();

  await expect(card.getByTestId("login-card-judging")).toBeVisible();
  expect(actions).toEqual([{ action: "c2c2c2c2c2c2c2c2" }]);
});

test("허용 단추가 없는 동의 단계면 접힌 카드를 펼쳐 화면에서 직접 동의하라는 안내와 알려 줄 정보를 보이고, 큰 「화면 열기」 를 둔다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    {
      ...PROVIDER_STEP,
      step: "CONSENT",
      consent: { items: ["이름", "이메일 주소"], allow: null },
    },
    [],
  );

  // 사람이 원격 화면에서 동의해야 하는 단계라 접힌 카드도 펼친다
  await expect(card).toHaveAttribute("data-expanded", "true");
  await expect(card).toContainText("화면에서 직접 동의해 주세요");
  await expect(card).not.toContainText("알려 줄 정보를 확인해 주세요");
  const notice = card.getByTestId("login-card-consent-notice");
  await expect(notice).toContainText(
    "화면에서 동의하면 Google 계정의 아래 정보를 LinkedIn에 알려 줘요",
  );
  await expect(notice.getByRole("listitem")).toHaveText([
    "이름",
    "이메일 주소",
  ]);
  await expect(card.getByRole("button", { name: "동의하고 계속" })).toHaveCount(
    0,
  );
  await expect(card.getByRole("button", { name: "화면 열기" })).not.toHaveClass(
    /underline/,
  );
});

test("서버가 동의 안내 없이 계정 항목만 주면 안내 없이 목록만 보이고, 고를 항목이 없는 단계는 큰 「화면 열기」 로 둔다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const accounts = [{ id: "d3d3d3d3d3d3d3d3", texts: ["hong@example.com"] }];
  const { card } = await cardWithLogin(
    page,
    { ...PROVIDER_STEP, step: "ACCOUNT", accounts },
    [],
  );

  const list = card.getByTestId("login-card-accounts");
  await expect(list.getByRole("button")).toHaveText(["hong@example.com"]);
  await expect(list.getByRole("listitem")).toHaveCount(0);
  await expect(list).not.toContainText("알려 줘요");

  // 다시 읽은 상태가 허용 단추 없는 동의 단계면 카드로 할 수 없어 큰 단추로 돌아간다
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({
      json: {
        ...PROVIDER_STEP,
        step: "CONSENT",
        consent: { items: ["이름"], allow: null },
      },
    }),
  );
  await page.clock.runFor(2_100);
  await expect(card.getByTestId("login-card-accounts")).toHaveCount(0);
  await expect(card.getByTestId("login-card-consent")).toHaveCount(0);
  await expect(card.getByTestId("login-card-consent-notice")).toContainText(
    "화면에서 동의하면",
  );
  await expect(card.getByRole("button", { name: "화면 열기" })).not.toHaveClass(
    /underline/,
  );
});

test("로그인 기한이 지나거나 이미 끝난 일은 카드에 이유만 남기고 로그인 조작과 대화 메시지를 추가하지 않는다 @both", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "주문 내역 찾기", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: ["LOGIN_EXPIRED", "INVALID"].map((closedReason, i) => ({
          ...HANDOFF,
          handoffId: i ? ID.replace(/aa$/, "ab") : ID,
          tab: null,
          closedReason,
          originExecutionId: executionId,
        })),
      }),
  );
  await page.goto(`/chat/${conversationId}`);
  const closed = page.getByTestId("closed-login");
  await expect(closed).toHaveCount(2);
  await expect(closed.first()).toContainText(
    "로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.",
  );
  await expect(closed.last()).toContainText("이미 끝난 일");
  await expect(closed.getByRole("button")).toHaveCount(0);
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
});
