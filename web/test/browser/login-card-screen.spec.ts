import { expect, test } from "./fixtures.ts";
import {
  ID,
  TAB,
  HANDOFF,
  POLL_MS,
  STATE,
  cardWithLogin,
} from "./login-card-fixture.ts";
import { advanceClockUntil, routeHandoffEvents } from "./helpers.ts";
import { fakeScreen, FRAME } from "./fake-screen.ts";
import { enterLogin } from "./login-input.ts";
import { resumeByServer } from "./server-resume.ts";

/** 비서가 로그인 알림에 쓴 40자 글이다. 서버가 이미 40자로 잘라 「…」 를 붙였다. */
const GUIDE =
  "휴대폰으로 온 인증 번호 6자리를 넣고 확인 단추를 눌러 주세요. 그다…";

test("로그인 화면 준비 요청을 기다리는 동안 이유를 보이고 실패 뒤 다시 열 수 있다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { card, posts, closes } = await cardWithLogin(
    page,
    { ...STATE, step: "UNKNOWN", fields: [], screen: "primary" },
    [],
  );
  let requests = 0;
  let answer = () => {};
  const held = new Promise<void>((resolve) => (answer = resolve));
  await page.route(`**/handoffs/${ID}/login/screen`, async (route) => {
    requests += 1;
    if (requests === 1) {
      await held;
      return route.fulfill({
        status: 409,
        json: { code: "BROWSER_LOGIN_BUSY", message: "raw" },
      });
    }
    return route.fulfill({
      json: { ...STATE, step: "UNKNOWN", fields: [], tab: "LOGIN9" },
    });
  });
  const open = card.getByRole("button", { name: "화면 열기" });
  const preparing = card
    .getByRole("status")
    .filter({ hasText: "로그인 화면을 준비하고 있어요" });
  try {
    await open.click();
    await expect.poll(() => requests).toBe(1);
    await expect(preparing).toBeInViewport();
    await expect(page.getByTestId("login-card-screen")).toHaveCount(0);
    expect(await fake.opens()).toHaveLength(0);
    // 같은 요청이 도는 동안 다시 눌러도 준비 요청이나 화면 연결을 더 보내지 않는다.
    await open.click();
    expect(requests).toBe(1);
  } finally {
    answer();
  }
  await expect(card).toContainText(
    "로그인하는 중이에요. 잠시 뒤 다시 해 주세요.",
  );
  await expect(preparing).toHaveCount(0);
  await expect(page.getByTestId("login-card-screen")).toHaveCount(0);

  await open.click();
  await expect(page.getByTestId("login-card-screen")).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  await expect(preparing).toHaveCount(0);
  expect(requests).toBe(2);
  expect(posts).toEqual([]);
  expect(closes).toEqual([]);
});

test("긴 로그인 카드에서 화면 열기 곁에 준비 안내가 보인다 @both", async ({
  page,
}) => {
  // 지원하는 최대 간편 로그인 선택지와 두 칸을 함께 보이는 실제 카드다.
  const { card } = await cardWithLogin(
    page,
    {
      ...STATE,
      providers: Array.from({ length: 5 }, (_, index) => ({
        id: `0123456789abcde${index}`,
        name: `제공자 ${index}`,
        label: `제공자 ${index}로 로그인`,
      })),
    },
    [],
  );
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(`**/handoffs/${ID}/login/screen`, async (route) => {
    await held;
    return route.fulfill({
      status: 409,
      json: { code: "BROWSER_LOGIN_BUSY", message: "" },
    });
  });
  await expect(card.getByLabel("아이디")).toBeVisible();
  await expect(
    card.getByTestId("login-card-options").getByRole("button"),
  ).toHaveCount(5);
  const open = card.getByRole("button", { name: "화면 열기" });
  const preparing = card
    .getByRole("status")
    .filter({ hasText: "로그인 화면을 준비하고 있어요" });
  try {
    await open.click();
    await expect(preparing).toBeInViewport();
    // 버튼 위치에서 카드 위쪽으로 돌아가지 않아도 안내를 읽을 수 있다.
    const [buttonBox, statusBox] = await Promise.all([
      open.boundingBox(),
      preparing.boundingBox(),
    ]);
    expect(Math.abs(buttonBox!.y - statusBox!.y)).toBeLessThan(100);
  } finally {
    release();
  }
  await expect(preparing).toHaveCount(0);
});

for (const fails of [false, true]) {
  test(`로그인 화면 준비 중 카드가 새로 그려져도 요청은 한 번이고 ${fails ? "실패를 알린다" : "화면을 연다"}`, async ({
    page,
  }) => {
    const created = await page.request.post("/api/chat", {
      data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
    });
    expect(created.ok()).toBeTruthy();
    const { conversationId, executionId } = await created.json();
    const events = await routeHandoffEvents(page, conversationId);
    const fake = await fakeScreen(page);
    const state = { ...STATE, step: "UNKNOWN", fields: [], screen: "primary" };
    let listed = true;
    await page.route(
      `**/api/chat/conversations/${conversationId}/handoffs`,
      (route) =>
        route.fulfill({
          json: listed ? [{ ...HANDOFF, originExecutionId: executionId }] : [],
        }),
    );
    await page.route(`**/handoffs/${ID}/login`, (route) =>
      route.fulfill({ json: state }),
    );
    let requests = 0;
    let release = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    await page.route(`**/handoffs/${ID}/login/screen`, async (route) => {
      requests += 1;
      await held;
      return route.fulfill(
        fails
          ? { status: 409, json: { code: "BROWSER_LOGIN_BUSY", message: "" } }
          : { json: state },
      );
    });
    await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
    const card = page.getByTestId("login-card");
    const open = card.getByRole("button", { name: "화면 열기" });
    const preparing = card
      .getByRole("status")
      .filter({ hasText: "로그인 화면을 준비하고 있어요" });
    try {
      await open.click();
      await expect.poll(() => requests).toBe(1);
      listed = false;
      await events.bump();
      await expect(card).toHaveCount(0);
      listed = true;
      await events.bump();
      await expect(preparing).toBeVisible();
      await open.click();
      expect(requests).toBe(1);
    } finally {
      release();
    }
    if (fails) {
      await expect(card).toContainText(
        "로그인하는 중이에요. 잠시 뒤 다시 해 주세요.",
      );
      expect(await fake.opens()).toHaveLength(0);
    } else {
      await expect(page.getByTestId("login-card-screen")).toBeVisible();
      await expect.poll(fake.opens).toHaveLength(1);
    }
    await expect(preparing).toHaveCount(0);
    expect(requests).toBe(1);
  });
}

for (const oldFails of [false, true]) {
  test(`준비 중 다른 화면에 갔다 오면 지난 ${oldFails ? "실패" : "성공"} 대신 새 요청의 안내와 결과만 이어받는다 @both`, async ({
    page,
  }) => {
    const fake = await fakeScreen(page);
    const state = { ...STATE, step: "UNKNOWN", fields: [], screen: "primary" };
    await cardWithLogin(page, state, []);
    let requests = 0;
    let first = () => {};
    let second = () => {};
    const firstHeld = new Promise<void>((resolve) => (first = resolve));
    const secondHeld = new Promise<void>((resolve) => (second = resolve));
    await page.route(`**/handoffs/${ID}/login/screen`, async (route) => {
      const request = ++requests;
      await (request === 1 ? firstHeld : secondHeld);
      return route.fulfill(
        request === 1 && oldFails
          ? { status: 409, json: { code: "BROWSER_LOGIN_BUSY", message: "" } }
          : { json: state },
      );
    });
    const card = page.getByTestId("login-card");
    const open = card.getByRole("button", { name: "화면 열기" });
    const preparing = card
      .getByRole("status")
      .filter({ hasText: "로그인 화면을 준비하고 있어요" });
    try {
      await open.click();
      await expect(preparing).toBeVisible();
      await expect.poll(() => requests).toBe(1);

      // 전체 문서를 새로 고치지 않고 다른 화면으로 이동해 이전 대화 화면 저장소를 버린다.
      await page
        .getByRole("navigation", { name: "주요 화면" })
        .getByRole("link", { name: /^할 일/ })
        .click();
      await expect(page).toHaveURL(/\/todo$/);
      await expect(card).toHaveCount(0);
      await page.goBack();
      await expect(card).toHaveAttribute("data-expanded", "false");
      await card.getByRole("button", { name: "로그인하기" }).click();
      await open.click();
      await expect(preparing).toBeVisible();
      await expect.poll(() => requests).toBe(2);

      // 새 요청을 기다리는 동안 지난 화면의 결과가 와도 현재 안내를 지우거나 화면을 열지 않는다.
      const oldResponse = page.waitForResponse((response) =>
        response.url().endsWith(`/handoffs/${ID}/login/screen`),
      );
      first();
      await (await oldResponse).finished();
      await expect(preparing).toBeVisible();
      await expect(card).not.toContainText(
        "로그인하는 중이에요. 잠시 뒤 다시 해 주세요.",
      );
      await expect(page.getByTestId("login-card-screen")).toHaveCount(0);
      expect(await fake.opens()).toHaveLength(0);
      await open.click();
      expect(requests).toBe(2);
    } finally {
      first();
      second();
    }
    await expect(page.getByTestId("login-card-screen")).toBeVisible();
    await expect.poll(fake.opens).toHaveLength(1);
    await expect(preparing).toHaveCount(0);
    expect(requests).toBe(2);
  });
}

test("준비 중 카드가 읽은 단계가 바뀌어도 준비 요청의 실패를 알린다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const fake = await fakeScreen(page);
  let state: object = {
    ...STATE,
    step: "JUDGING",
    fields: [],
    screen: "primary",
  };
  const { card } = await cardWithLogin(page, state, []);
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: state }),
  );
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  let requests = 0;
  await page.route(`**/handoffs/${ID}/login/screen`, async (route) => {
    requests += 1;
    await held;
    return route.fulfill({
      status: 409,
      json: { code: "BROWSER_LOGIN_BUSY", message: "" },
    });
  });
  const preparing = card
    .getByRole("status")
    .filter({ hasText: "로그인 화면을 준비하고 있어요" });
  try {
    await card.getByRole("button", { name: "화면 열기" }).click();
    await expect(preparing).toBeVisible();
    state = STATE;
    await advanceClockUntil(
      page,
      POLL_MS,
      async () => (await card.getByLabel("아이디").count()) > 0,
      "준비 중 새로 읽은 아이디 칸이 나타나지 않았다",
    );
    await expect(card.getByLabel("아이디")).toBeVisible();
  } finally {
    release();
  }
  await expect(card).toContainText(
    "로그인하는 중이에요. 잠시 뒤 다시 해 주세요.",
  );
  await expect(preparing).toHaveCount(0);
  expect(requests).toBe(1);
  expect(await fake.opens()).toHaveLength(0);
});

for (const fails of [false, true]) {
  test(`준비 중 그만두기가 거절되면 다시 눌러 원래 준비 응답으로 ${fails ? "실패를 알린다" : "화면을 연다"} @both`, async ({
    page,
  }) => {
    const fake = await fakeScreen(page);
    const state = { ...STATE, step: "UNKNOWN", fields: [], screen: "primary" };
    const { card } = await cardWithLogin(page, state, []);
    let release = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    let requests = 0;
    await page.route(`**/handoffs/${ID}/login/screen`, async (route) => {
      requests += 1;
      await held;
      return route.fulfill(
        fails
          ? { status: 409, json: { code: "BROWSER_HUMAN_HELD", message: "" } }
          : { json: state },
      );
    });
    const stops: unknown[] = [];
    await page.route(`**/handoffs/${ID}/close`, (route) => {
      stops.push(route.request().postDataJSON());
      return route.fulfill({
        status: 409,
        json: { code: "BROWSER_LOGIN_BUSY", message: "" },
      });
    });
    const open = card.getByRole("button", { name: "화면 열기" });
    const preparing = card
      .getByRole("status")
      .filter({ hasText: "로그인 화면을 준비하고 있어요" });
    try {
      await open.click();
      await expect(preparing).toBeVisible();
      await card.getByRole("button", { name: "그만할래요" }).click();
      await expect(card).toContainText(
        "로그인 완료를 기다리고 있어요. 잠시 뒤 다시 눌러 주세요.",
      );
      expect(stops).toEqual([{ outcome: "STOP" }]);
      expect(await fake.opens()).toHaveLength(0);
      // 그만두기가 거절됐다고 저절로 열지 않는다. 사람의 다시 누르기로 진행 중인 응답을 이어받는다.
      await open.click();
      await expect(card).not.toContainText(
        "로그인 완료를 기다리고 있어요. 잠시 뒤 다시 눌러 주세요.",
      );
      await expect(preparing).toBeVisible();
      expect(requests).toBe(1);
    } finally {
      release();
    }
    if (fails) {
      await expect(card).toContainText(
        "다른 카드에서 화면을 직접 쓰는 중이에요. 그 카드를 마친 뒤 다시 해 주세요.",
      );
      await expect(page.getByTestId("login-card-screen")).toHaveCount(0);
      expect(await fake.opens()).toHaveLength(0);
    } else {
      await expect(page.getByTestId("login-card-screen")).toBeVisible();
      await expect.poll(fake.opens).toHaveLength(1);
    }
    await expect(preparing).toHaveCount(0);
    expect(requests).toBe(1);
  });
}

test("로그인 확인이 거절된 뒤 화면을 열고 접어도 그대로 이어서 할 선택을 남긴다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { card, closes } = await cardWithLogin(
    page,
    {
      ...STATE,
      step: "UNKNOWN",
      fields: [],
      screen: "primary",
    },
    [],
  );
  let denied = 0;
  await page.route(`**/handoffs/${ID}/close`, (route) =>
    denied++ === 0
      ? route.fulfill({
          status: 409,
          json: { code: "BROWSER_LOGIN_UNCONFIRMED", message: "" },
        })
      : route.fallback(),
  );
  await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
  const continueButton = card.getByRole("button", {
    name: "이대로 이어서 할게요",
  });
  await expect(continueButton).toBeVisible();
  await card.getByRole("button", { name: "화면 열기" }).click();
  const screen = page.getByTestId("login-card-screen");
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  await screen.getByRole("button", { name: "그만할래요" }).click();
  await expect(screen).toHaveCount(0);
  await expect(continueButton).toBeVisible();
  await expect(card).toContainText("로그인됐는지 확인하지 못했어요");
  expect(denied).toBe(1);
  await continueButton.click();
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "DONE_UNCONFIRMED" }]);
});

for (const unconfirmed of [false, true]) {
  test(`로그인 마침이 거절된 뒤 화면 준비 실패를 알리고 ${unconfirmed ? "그대로 이어서 할 선택을 남긴다" : "지난 거절은 지운다"} @both`, async ({
    page,
  }) => {
    const fake = await fakeScreen(page);
    const state = { ...STATE, step: "UNKNOWN", fields: [], screen: "primary" };
    const { card } = await cardWithLogin(page, state, []);
    const closes: unknown[] = [];
    await page.route(`**/handoffs/${ID}/close`, (route) => {
      closes.push(route.request().postDataJSON());
      return route.fulfill({
        status: 409,
        json: {
          code: unconfirmed
            ? "BROWSER_LOGIN_UNCONFIRMED"
            : "BROWSER_LOGIN_NOT_DONE",
          message: "",
        },
      });
    });
    let opens = 0;
    await page.route(`**/handoffs/${ID}/login/screen`, (route) => {
      opens += 1;
      return route.fulfill({
        status: 409,
        json: { code: "BROWSER_HUMAN_HELD", message: "" },
      });
    });
    const old = unconfirmed
      ? "로그인됐는지 확인하지 못했어요"
      : "아직 로그인이 안 됐어요";
    await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
    await expect(card).toContainText(old);
    await card.getByRole("button", { name: "화면 열기" }).click();
    await expect(card).toContainText(
      "다른 카드에서 화면을 직접 쓰는 중이에요. 그 카드를 마친 뒤 다시 해 주세요.",
    );
    await expect(card).not.toContainText(old);
    await expect(
      card.getByRole("button", { name: "이대로 이어서 할게요" }),
    ).toHaveCount(unconfirmed ? 1 : 0);
    expect(closes).toEqual([{ outcome: "DONE" }]);
    expect(opens).toBe(1);
    expect(await fake.opens()).toHaveLength(0);
    if (unconfirmed) {
      // 새 마침 요청이 거절되면 그 앞 화면 준비 실패가 새 거절을 가리지 않는다.
      await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
      await expect(card).toContainText(old);
      await expect(card).not.toContainText(
        "다른 카드에서 화면을 직접 쓰는 중이에요",
      );
      await expect(
        card.getByRole("button", { name: "이대로 이어서 할게요" }),
      ).toBeVisible();
      expect(closes).toEqual([{ outcome: "DONE" }, { outcome: "DONE" }]);
      expect(opens).toBe(1);
    }
  });
}

test("로그인 마침 거절 뒤 연 화면에서 새 마침 실패를 알린다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { card } = await cardWithLogin(
    page,
    { ...STATE, step: "UNKNOWN", fields: [], screen: "primary" },
    [],
  );
  await page.route(`**/handoffs/${ID}/close`, (route) =>
    route.fulfill({
      status: 409,
      json: { code: "BROWSER_LOGIN_NOT_DONE", message: "" },
    }),
  );
  let dones = 0;
  await page.route(`**/handoffs/${ID}/login/done`, (route) => {
    dones += 1;
    return route.fulfill({
      status: 409,
      json: { code: "BROWSER_HUMAN_HELD", message: "" },
    });
  });
  await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
  await expect(card).toContainText("아직 로그인이 안 됐어요");
  await card.getByRole("button", { name: "화면 열기" }).click();
  const screen = page.getByTestId("login-card-screen");
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  await screen.getByRole("button", { name: "다 했어요" }).click();
  await expect(screen).toContainText(
    "다른 카드에서 화면을 직접 쓰는 중이에요. 그 카드를 마친 뒤 다시 해 주세요.",
  );
  await expect(screen).not.toContainText("아직 로그인이 안 됐어요");
  expect(dones).toBe(1);
});

test("로그인 화면 준비 중 카드를 그만두면 뒤늦은 응답으로 안내나 화면이 되살아나지 않는다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { card, posts, closes } = await cardWithLogin(
    page,
    { ...STATE, step: "UNKNOWN", fields: [], screen: "primary" },
    [],
  );
  let answer = () => {};
  const held = new Promise<void>((resolve) => (answer = resolve));
  await page.route(`**/handoffs/${ID}/login/screen`, async (route) => {
    await held;
    return route.fulfill({
      json: { ...STATE, step: "UNKNOWN", fields: [], tab: "LOGIN9" },
    });
  });
  const response = page.waitForResponse((result) =>
    result.url().endsWith(`/handoffs/${ID}/login/screen`),
  );
  try {
    await card.getByRole("button", { name: "화면 열기" }).click();
    await expect(card.getByText("로그인 화면을 준비하고 있어요")).toBeVisible();
    await card.getByRole("button", { name: "그만할래요" }).click();
    await expect(card).toHaveCount(0);
  } finally {
    answer();
  }
  await response;
  await expect(card).toHaveCount(0);
  await expect(page.getByTestId("login-card-screen")).toHaveCount(0);
  expect(await fake.opens()).toHaveLength(0);
  expect(posts).toEqual([]);
  expect(closes).toEqual([{ outcome: "STOP" }]);
});

test("로그인 카드는 그 자리에 원격 화면을 열고 비서의 안내와 주소를 보이며 접거나 마친다 @both", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  expect(typeof executionId).toBe("number");

  await test.step("로그인 카드는 원래 답 아래에 원격 화면을 열고 완료하면 대화를 한 번 이어 간다", async () => {
    const fake = await fakeScreen(page);
    let open = true;
    const closes: unknown[] = [];
    await page.route(
      `**/api/chat/conversations/${conversationId}/handoffs`,
      (route) =>
        route.fulfill({
          json: open ? [{ ...HANDOFF, originExecutionId: executionId }] : [],
        }),
    );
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

    const screen = page.getByTestId("login-card-screen");
    await expect(screen).toBeVisible();
    await expect.poll(fake.opens).toHaveLength(1);
    // 카드의 「화면 열기」 를 누른 화면은 창 폭의 절반 넘게, 높이의 대부분을 차지해야 한다(휴대폰은 전체, 데스크톱은 오른쪽).
    const viewport = page.viewportSize()!;
    const stageBox = (await screen.boundingBox())!;
    expect(stageBox.width).toBeGreaterThan(viewport.width / 2);
    expect(stageBox.height).toBeGreaterThanOrEqual(viewport.height * 0.9);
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
    await expect(screen.getByRole("button", { name: "새로고침" })).toHaveCount(
      0,
    );
    await expect(screen.getByTestId("screen-bar-line")).toHaveText(
      "로그인이 필요해요",
    );
    await expect(screen).toHaveCSS("position", "fixed");
    await fake.push([["closed", { reason: "replaced" }]]);
    await screen.getByRole("button", { name: "다시 열기" }).click();
    await expect.poll(fake.opens).toHaveLength(2);
    await fake.push(initialScreen);
    await expect(
      screen.getByRole("img", { name: "내 브라우저 화면" }),
    ).toBeVisible();
    expect(fake.inputs.filter((input) => input.type === "tab")).toEqual([]);
    // 화면 열기와 입력 모두 이 로그인 카드의 번호를 붙인다.
    expect(new URL((await fake.opens())[0]!).search).toBe(`?handoffId=${ID}`);
    await expect.poll(fake.cards).toEqual([ID]);
    await screen.getByRole("button", { name: "다 했어요" }).click();

    await expect(page.getByTestId("login-card")).toHaveCount(0);
    await expect(page.getByTestId("assistant-message").last()).toContainText(
      "로그인을 마쳤어요",
    );
    expect(closes).toEqual([{ outcome: "DONE" }]);
  });

  await test.step("비서 글이 있는 로그인 넘기기의 넘겨받은 화면은 한 줄을 그 글로 바꿔 위에 「비서의 안내」, 아래에 「로그인」 과 지금 화면의 사이트 주소를 보이고, 주소는 화면을 따라 바뀌며 정하지 못하면 「주소를 확인할 수 없어요」 다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const fake = await fakeScreen(page);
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
    // 앞 조건이 끝낸 답이 뒤에 있어, 카드가 달린 답을 카드로 찾는다.
    const card = page.getByTestId("login-card");
    // 비서 글은 카드 제목을 바꾸지 않는다(handoff-screen 스펙 DECISION22).
    await expect(card).toContainText("로그인이 필요해요");
    await expect(card).not.toContainText(GUIDE);
    await card.getByRole("button", { name: "화면 열기" }).click();
    const screen = page.getByTestId("login-card-screen");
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

  // 접었다 다시 연 카드에서 값을 내, 뒤의 두 조건이 한 카드를 이어 본다.
  await page.unrouteAll({ behavior: "ignoreErrors" });
  const fake = await fakeScreen(page);
  const { card, closes } = await cardWithLogin(page, STATE, [
    { ...STATE, step: "UNKNOWN", fields: [], tab: "LOGIN1" },
  ]);
  const dones: string[] = [];
  await page.route(`**/handoffs/${ID}/login/done`, (route) => {
    dones.push(route.request().method());
    return route.fulfill({
      json: { ...STATE, step: "DONE", fields: [], tab: null },
    });
  });

  await test.step("넘겨받은 화면의 「그만할래요」 는 서버를 부르지 않고 화면만 접어 카드의 칸으로 돌아가고, 넘기기는 닫지 않는다", async () => {
    await card.getByRole("button", { name: "화면 열기" }).click();
    const screen = page.getByTestId("login-card-screen");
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
    // 접으면 초점은 다시 그려진 「화면 열기」 로 돌아간다
    await expect(card.getByRole("button", { name: "화면 열기" })).toBeFocused();
    expect(closes).toEqual([]);
    expect(dones).toEqual([]);

    // 접은 뒤 다시 펼치면 원격 화면을 새로 연다
    await card.getByRole("button", { name: "화면 열기" }).click();
    await expect(screen).toBeVisible();
    await expect.poll(fake.opens).toHaveLength(2);
    await page.keyboard.press("Escape");
    await expect(screen).toHaveCount(0);
  });

  await test.step("제출 뒤 칸을 알아보지 못하는 화면이면 원격 화면을 저절로 열지 않고, 큰 「화면 열기」 를 누르면 지금 화면을 그 자리에 열며, 접은 카드의 「그만할래요」 는 넘기기를 한 번만 닫는다", async () => {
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
    await expect(page.getByTestId("login-card-screen")).toHaveCount(0);
    expect(await fake.opens()).toHaveLength(2);
    // 카드로 할 수 없는 화면이라 카드 폭을 채우는 기본 단추다
    const [directWidth, formWidth] = await Promise.all([
      direct.evaluate((element) => element.getBoundingClientRect().width),
      card
        .locator("form")
        .evaluate((element) => element.getBoundingClientRect().width),
    ]);
    expect(directWidth).toBe(formWidth);
    await direct.click();

    await expect(page.getByTestId("login-card-screen")).toBeVisible();
    await expect.poll(fake.opens).toHaveLength(3);
    await fake.push([
      ["frame", { data: FRAME, width: 400, height: 600 }],
      [
        "screen",
        { title: "로그인", url: "https://example.com/login", attached: false },
      ],
    ]);
    await expect(
      page.getByRole("img", { name: "내 브라우저 화면" }),
    ).toBeVisible();
    expect(fake.inputs.filter((input) => input.type === "tab")).toEqual([]);
    await page.keyboard.press("Escape");
    await expect(page.getByTestId("login-card-screen")).toHaveCount(0);

    // 접은 카드의 「그만할래요」 는 넘기기를 한 번만 닫는다
    await card.getByRole("button", { name: "그만할래요" }).click();
    await expect(page.getByTestId("login-card")).toHaveCount(0);
    expect(closes).toEqual([{ outcome: "STOP" }]);
    expect(dones).toEqual([]);
  });
});

test("원격 화면이 열린 동안 상태를 읽지 않고 값을 받지 못했으면 저장할 칸을 다시 보인다 @both", async ({
  page,
}) => {
  await test.step("원격 화면이 열려 있는 동안은 상태를 다시 읽지 않아, 로그인이 끝나도 「다 했어요」 전에 카드가 닫히지 않는다", async () => {
    await page.clock.install();
    const fake = await fakeScreen(page);
    const { card, closes } = await cardWithLogin(
      page,
      { ...STATE, step: "UNKNOWN", fields: [] },
      [],
    );
    await card.getByRole("button", { name: "화면 열기" }).click();
    const screen = page.getByTestId("login-card-screen");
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
    await expect(
      screen.getByRole("button", { name: "다 했어요" }),
    ).toBeVisible();
    expect(closes).toEqual([]);
  });

  await test.step("원격 화면으로 로그인했는데 값을 받지 못했으면 다시 넣을 칸을 보이고, 넣은 값은 저장만 하고 카드를 닫는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.clock.install();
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
    const screen = page.getByTestId("login-card-screen");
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
      page.getByRole("img", { name: "내 브라우저 화면" }),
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
    await expect(card.getByRole("button", { name: "화면 열기" })).toHaveCount(
      0,
    );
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
    await page.clock.runFor(2_000);
    await expect(page.getByTestId("login-card")).toHaveCount(0);
    expect(steps).toEqual(["screen", "screen", "done", "done"]);
    expect(posts).toEqual([
      {
        username: "fos-test-user",
        password: "fos-test-secret-Wb1",
        site: "naver.com",
      },
    ]);
    expect(closes).toEqual([{ outcome: "DONE_AUTO" }]);
  });
});

test("원격 화면의 「다 했어요」 는 서버의 확인을 기다리고 덜 끝났으면 카드의 칸으로 돌아온다 @both", async ({
  page,
}) => {
  await page.clock.install();
  await test.step("원격 화면에서 「다 했어요」 를 눌렀는데 아직 아이디와 비밀번호가 남았다는 카드가 오면 넘기기를 마치지 않고 화면을 닫아 그 칸을 보인다", async () => {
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
    const screen = page.getByTestId("login-card-screen");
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
    // 화면이 왜 닫혔는지 「로그인을 마쳤어요」 의 거절과 같은 안내로 알린다
    await expect(card).toContainText("아직 로그인이 안 됐어요");
    await expect(page.getByTestId("login-card")).toHaveCount(1);
    expect(closes).toEqual([]);
  });

  await test.step("원격 화면의 「다 했어요」 를 서버가 아직 확인하는 중이면 오류 없이 한 줄로 접고, 확인이 끝나면 다시 누르지 않아도 이어 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
    let finished = false;
    let dones = 0;
    const checking = {
      ...STATE,
      step: "WORKING",
      fields: [],
      working: "request",
      hint: "checking",
    };
    await page.route(`**/handoffs/${ID}/login/done`, (route) => {
      dones += 1;
      return route.fulfill({ json: checking });
    });

    await card.getByRole("button", { name: "화면 열기" }).click();
    const screen = page.getByTestId("login-card-screen");
    await expect(screen).toBeVisible();
    await expect.poll(fake.opens).toHaveLength(1);
    await page.route(`**/handoffs/${ID}/login`, (route) =>
      route.fulfill({
        json: finished ? { ...STATE, step: "DONE", fields: [] } : checking,
      }),
    );
    await screen.getByRole("button", { name: "다 했어요" }).click();

    await expect(screen).toHaveCount(0);
    await expect(card).toContainText("로그인을 확인하고 있어요");
    await expect(card).not.toContainText("아직 로그인이 안 됐어요");
    await expect(card).not.toContainText("로그인하는 중이에요");
    expect(closes).toEqual([]);

    finished = true;
    await advanceClockUntil(
      page,
      POLL_MS,
      () => closes.length > 0,
      "끝난 로그인을 다시 읽어 넘기기를 닫지 않았다",
    );
    await expect.poll(() => closes).toEqual([{ outcome: "DONE_AUTO" }]);
    expect(dones).toBe(1);
    // 마친 카드는 대화를 이어 간다. 그 답이 끝난 뒤에 다음 조건의 대화를 만든다.
    await expect(page.getByTestId("assistant-message").last()).toContainText(
      "로그인을 마쳤어요",
    );
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
  });

  await test.step("늦게 끝난 「다 했어요」 가 로그인이 안 된 것으로 끝나면 접힌 카드가 다시 펼쳐져 칸과 다시 할 일을 보이고 카드를 닫지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
    const checking = {
      ...STATE,
      step: "WORKING",
      fields: [],
      working: "request",
      hint: "checking",
    };
    await page.route(`**/handoffs/${ID}/login/done`, (route) =>
      route.fulfill({ json: checking }),
    );
    let failed = false;

    await card.getByRole("button", { name: "화면 열기" }).click();
    const screen = page.getByTestId("login-card-screen");
    await expect.poll(fake.opens).toHaveLength(1);
    await page.route(`**/handoffs/${ID}/login`, (route) =>
      route.fulfill({
        json: failed ? { ...STATE, hint: "not_done" } : checking,
      }),
    );
    await screen.getByRole("button", { name: "다 했어요" }).click();
    await expect(card).toContainText("로그인을 확인하고 있어요");

    failed = true;
    await page.clock.runFor(POLL_MS);
    await expect(card.getByTestId("login-card-text")).toContainText(
      "아직 로그인이 안 됐어요",
    );
    await expect(card.getByLabel("비밀번호")).toBeVisible();
    expect(closes).toEqual([]);
  });

  await test.step("원격 화면의 「다 했어요」 를 누르면 답이 올 때까지 도는 표시와 「로그인을 확인하고 있어요」 를 보이고 화면 낭독기에도 알리며, 실패하면 오류와 함께 원래 단추로 돌아온다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const fake = await fakeScreen(page);
    const { card } = await cardWithLogin(
      page,
      { ...STATE, step: "UNKNOWN", fields: [] },
      [],
    );
    let answer = () => {};
    const held = new Promise<void>((resolve) => (answer = resolve));
    await page.route(`**/handoffs/${ID}/login/done`, async (route) => {
      await held;
      await route.fulfill({
        status: 409,
        json: { code: "BROWSER_LOGIN_BUSY", message: "busy" },
      });
    });
    await card.getByRole("button", { name: "화면 열기" }).click();
    const screen = page.getByTestId("login-card-screen");
    await expect.poll(fake.opens).toHaveLength(1);

    await screen.getByRole("button", { name: "다 했어요" }).click();

    const busy = screen.getByRole("button", {
      name: "로그인을 확인하고 있어요",
    });
    await expect(busy).toBeDisabled();
    await expect(busy).toHaveAttribute("aria-busy", "true");
    await expect(busy.locator("svg")).toBeVisible();
    const status = screen
      .getByTestId("screen-bar")
      .getByRole("status")
      .filter({ hasText: "로그인을 확인하고 있어요" });
    await expect(status).toHaveCount(1);
    await expect(
      screen.getByRole("button", { name: "그만할래요" }),
    ).toBeInViewport();

    answer();
    await expect(
      screen.getByRole("button", { name: "다 했어요" }),
    ).toBeEnabled();
    await expect(status).toHaveCount(0);
    await expect(screen).toContainText("로그인하는 중이에요");
  });
});
