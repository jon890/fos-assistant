import { expect, test } from "./fixtures.ts";
import type { Locator } from "../../node_modules/@playwright/test/index.js";
import {
  ID,
  HANDOFF,
  STATE,
  SETTLED,
  cardWithLogin,
} from "./login-card-fixture.ts";
import { advanceClockUntil, routeHandoffEvents } from "./helpers.ts";
import { enterLogin, openSheet } from "./login-input.ts";
import { touchProblems } from "./touch-targets.ts";

// 원격 화면, 추가 인증, 간편 로그인은 각각 login-card-screen, login-card-verification, login-card-provider 에서 확인한다.

const BUSY = {
  status: 409,
  json: { code: "BROWSER_LOGIN_BUSY", message: "a card login is in progress" },
};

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

test("카드의 아이디·비밀번호 뒤 인증번호를 넣으면 저장 안내를 보이고 카드를 닫아 이어 간다 @both", async ({
  page,
}) => {
  await page.clock.install();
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
  await page.clock.runFor(2_000);
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(posts).toEqual([
    {
      username: "fos-test-user",
      password: "fos-test-secret-Wb1",
      site: "naver.com",
    },
    { code: "123456", site: "naver.com" },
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
  await page.clock.install();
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
  await page.clock.runFor(2_000);
  await expect(card).toContainText("로그인했어요");
  await expect(card).not.toContainText("아직 마치지 못했어요");
  await expect(card).not.toContainText("아직 로그인이 안 됐어요");
  await page.clock.runFor(2_000);
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "DONE" }, { outcome: "DONE" }]);
});

test("비밀번호가 틀리거나 사이트 화면에 값을 넣지 못하면 까닭을 보이고 아이디만 남긴 채 카드를 접지 않는다 @both", async ({
  page,
}) => {
  const { card } = await cardWithLogin(page, STATE, [
    { ...STATE, step: "WRONG", notice: "wrong" },
    { ...STATE, notice: "unfilled", screen: "primary" },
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

  // 보낸 값을 사이트 화면에 넣지 못하면 화면에서 직접 하게 한다.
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

test("제출한 칸으로 돌아오면 판단이 옮긴 사이트 안내를 칸 위에 보이고, 안내가 없으면 화면을 열어 확인하라고 한다 @both", async ({
  page,
}) => {
  const { card } = await cardWithLogin(page, STATE, [
    { ...STATE, siteMessage: "10분 뒤에 다시 로그인할 수 있어요" },
    { ...STATE, hint: "not_accepted", screen: "primary" },
  ]);
  const enter = () =>
    enterLogin(
      page,
      card,
      [
        ["아이디", "fos-test-user"],
        ["비밀번호", "fos-test-secret-Na1"],
      ],
      "로그인",
      false,
    );

  await enter();
  await expect(card).toContainText(
    "사이트가 로그인을 받지 않았어요: 10분 뒤에 다시 로그인할 수 있어요",
  );
  await expect(card.getByLabel("비밀번호")).toHaveValue("");

  await enter();
  await expect(card).toContainText(
    "사이트가 로그인을 받지 않았어요. 화면을 열어 확인해 주세요.",
  );
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();
});

test("휴대폰 승인을 기다리면 제목이 무엇이 떴는지 말하고, 마치면 카드가 높이를 줄이며 접힌 뒤 빠진다 @both", async ({
  page,
}) => {
  // 검사는 움직임 줄이기로 돌아 접힘이 바로 끝난다. 이 테스트만 움직임을 켜 실제 높이 변화를 본다
  await page.emulateMedia({ reducedMotion: "no-preference" });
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

for (const how of ["직접", "저절로"] as const)
  test(`로그인 카드가 ${how} 끝나면 카드 자리에 줄이 남지 않고 새로 열어도 남지 않는다 @both`, async ({
    page,
  }) => {
    if (how === "저절로") await page.clock.install();
    const { card, closes } = await cardWithLogin(
      page,
      { ...STATE, step: "HUMAN", fields: [] },
      [],
    );
    const answer = page.getByTestId("assistant-message").first();
    const executionId = Number(
      await answer
        .getByTestId("request-card")
        .getAttribute("data-request-card"),
    );
    // 닫은 뒤에는 서버가 같은 카드를 마친 까닭과 함께 돌려준다. 시간이 지난 다른 카드는 목록이 그려졌는지 보는 기준이다
    await page.route("**/api/chat/conversations/*/handoffs", (route) => {
      const mine = {
        ...HANDOFF,
        originExecutionId: executionId,
        siteName: "네이버",
      };
      return route.fulfill({
        json:
          closes.length > 0
            ? [
                { ...mine, tab: null, closedReason: "DONE" },
                {
                  ...mine,
                  handoffId: ID.replace(/aa$/, "ab"),
                  tab: null,
                  closedReason: "LOGIN_EXPIRED",
                },
              ]
            : [mine],
      });
    });
    if (how === "직접")
      await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
    else
      // 다음 읽기에서 서버가 끝을 알리면 사람이 누르지 않아도 카드가 닫는다
      await page.route(`**/handoffs/${ID}/login`, (route) =>
        route.fulfill({
          json: { ...STATE, step: "DONE", fields: [], tab: null },
        }),
      );

    // 다시 읽기와 저절로 닫기의 주기를 실제로 기다리지 않고 시계를 앞당긴다
    if (how === "저절로")
      await advanceClockUntil(
        page,
        1_000,
        async () => closes.length > 0,
        "저절로 보낸 닫기 요청",
      );

    const lines = page.getByTestId("closed-login");
    const expired = [
      "네이버 로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.",
    ];
    await expect(page.getByTestId("login-card")).toHaveCount(0);
    await expect(lines).toHaveText(expired);
    expect(closes).toEqual([{ outcome: "DONE" }]);
    await page.reload();
    await expect(lines).toHaveText(expired);
    await expect(page.getByTestId("login-card")).toHaveCount(0);
  });

test("로그인 카드를 「그만할래요」 로 닫으면 카드 자리에 결과 한 줄이 남고 새로 열어도 보인다 @both", async ({
  page,
}) => {
  const { card, closes } = await cardWithLogin(
    page,
    { ...STATE, step: "HUMAN", fields: [] },
    [],
  );
  const answer = page.getByTestId("assistant-message").last();
  const executionId = Number(
    await answer.getByTestId("request-card").getAttribute("data-request-card"),
  );
  // 닫은 뒤에는 서버가 같은 카드를 닫은 까닭과 함께 돌려준다
  await page.route("**/api/chat/conversations/*/handoffs", (route) =>
    route.fulfill({
      json: [
        {
          ...HANDOFF,
          originExecutionId: executionId,
          siteName: "네이버",
          ...(closes.length > 0 ? { tab: null, closedReason: "STOPPED" } : {}),
        },
      ],
    }),
  );
  await card.getByRole("button", { name: "그만할래요" }).click();
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "STOP" }]);

  const line = page.getByTestId("closed-login");
  const text = "네이버 로그인을 그만뒀어요.";
  await expect(line).toHaveText(text);
  await page.reload();
  await expect(line).toHaveCount(1);
  await expect(line).toHaveText(text);
  await expect(line).toHaveAttribute("data-closed-reason", "STOPPED");
  await expect(line.getByRole("button")).toHaveCount(0);
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  // 폭을 넘지 않는 한 줄이다
  const box = await line.boundingBox();
  expect(box!.height).toBeLessThan(32);
  expect(box!.x + box!.width).toBeLessThanOrEqual(page.viewportSize()!.width);
});

test("끝난 뒤 저절로 닫기가 실패하면 「다 했어요」 로 다시 닫을 수 있다 @both", async ({
  page,
}) => {
  await page.clock.install();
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

  const failedClose = page.waitForResponse(
    (response) =>
      response.url().endsWith(`/handoffs/${ID}/close`) &&
      response.status() === 502,
  );
  await page.clock.runFor(2_000);
  await failedClose;
  await card.getByRole("button", { name: "다 했어요" }).click();

  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(attempts).toBe(2);
});

test("카드는 서버가 준 단계마다 이름과 색, 안내, 할 수 있는 단추를 바꿔 보인다 @both", async ({
  page,
}) => {
  const cases: {
    name: string;
    state: object;
    check: (card: Locator) => Promise<void>;
  }[] = [
    {
      name: "로그인 주소와 서비스 주소가 달라도 서버 이름표로 색을 고른다",
      state: {
        ...STATE,
        site: "wanted.co.kr",
        siteName: "원티드",
        markSite: "wanted.jobs",
      },
      check: async (card) => {
        await expect(card).toContainText("원티드 로그인");
        await expect(card).toHaveCSS("--mark-band", "#3366FF");
      },
    },
    {
      name: "색을 정하지 않은 사이트는 이름의 첫 글자로 그리고 인증번호는 큰 칸 하나다",
      state: {
        ...STATE,
        site: "example.com",
        siteName: "example.com",
        step: "CODE",
        fields: ["code"],
      },
      check: async (card) => {
        await expect(
          card.getByTestId("login-card-band").getByTestId("service-icon"),
        ).toContainText("E");
        await expect(card.getByLabel("인증번호")).toHaveCount(1);
        const box = await card.getByLabel("인증번호").boundingBox();
        expect(box?.height ?? 0).toBeGreaterThanOrEqual(56);
        await expect(card).toContainText(
          "인증번호는 이번 한 번만 쓰고 저장하지 않아요",
        );
      },
    },
    {
      name: "저장한 값으로 다시 로그인하는 동안은 칸 없이 상태만 보인다",
      state: {
        ...STATE,
        site: "",
        siteName: "",
        step: "UNKNOWN",
        fields: [],
        notice: "relogging",
      },
      check: async (card) => {
        await expect(card.getByRole("status")).toContainText(
          "다시 로그인하는 중이에요",
        );
        await expect(card.getByTestId("login-card-text")).toHaveText(
          "저장한 로그인 정보로 다시 로그인하고 있어요. 잠시만 기다려 주세요.",
        );
        await expect(card.getByRole("textbox")).toHaveCount(0);
        await expect(
          card.getByRole("button", { name: "그만할래요" }),
        ).toBeVisible();
        // 답 아래의 작은 단추와 카드 맨 아래의 글 단추까지 넓힌 자리가 잘리지 않는다.
        expect(
          await touchProblems(page, '[data-testid="assistant-message"]'),
        ).toEqual([]);
      },
    },
    {
      name: "다른 카드에서 로그인하는 중이면 누를 수 없는 단추를 막아 둔다",
      state: {
        ...STATE,
        step: "UNKNOWN",
        fields: [],
        notice: "elsewhere",
        screen: "secondary",
      },
      check: async (card) => {
        await expect(card.getByRole("status")).toContainText(
          "로그인하는 중이에요",
        );
        await expect(card.getByTestId("login-card-text")).toHaveText(
          "다른 카드에서 로그인을 마치면 이어서 해요.",
        );
        await expect(card.getByRole("textbox")).toHaveCount(0);
        await expect(
          card.getByRole("button", { name: "로그인을 마쳤어요" }),
        ).toHaveCount(0);
        await expect(
          card.getByRole("button", { name: "화면 열기" }),
        ).toBeDisabled();
        await expect(
          card.getByRole("button", { name: "그만할래요" }),
        ).toBeEnabled();
      },
    },
    {
      name: "로그인 화면이 아니면 안내와 큰 화면 열기, 로그인을 마쳤어요를 보인다",
      state: { ...STATE, step: "NOT_LOGIN", fields: [], screen: "primary" },
      check: async (card) => {
        await card.getByRole("button", { name: "로그인하기" }).click();
        await expect(card.getByTestId("login-card-text")).toContainText(
          "로그인 화면을 찾지 못했어요",
        );
        const screen = card.getByRole("button", { name: "화면 열기" });
        await expect(screen).toHaveCount(1);
        await expect(screen).toHaveClass(/h-1[2-9]|h-\[/);
        await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
        await expect.poll(() => closes.length).toBe(1);
      },
    },
  ];
  const { card, closes } = await cardWithLogin(page, cases[0].state, []);
  for (const [index, { name, state, check }] of cases.entries())
    await test.step(name, async () => {
      if (index > 0) {
        await page.route(`**/handoffs/${ID}/login`, (route) =>
          route.fulfill({ json: state }),
        );
        await page.reload();
        await expect(card).toBeVisible();
      }
      await check(card);
    });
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

test("끝난 로그인은 까닭 한 줄만 남기고 마친 로그인의 줄과 로그인 조작, 대화 메시지를 추가하지 않는다", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "주문 내역과 배송 상태 확인", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  const closedAs = (rows: [string, string, string][]) =>
    rows.map(([suffix, closedReason, siteName]) => ({
      ...HANDOFF,
      handoffId: ID.replace(/aa$/, suffix),
      tab: null,
      closedReason,
      siteName,
      originExecutionId: executionId,
    }));
  let handoffs = closedAs([
    ["aa", "STOPPED", "네이버"],
    ["ab", "STOPPED", "네이버"],
    ["ac", "DONE", "카카오"],
  ]);
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) => {
      expect(route.request().headers()["x-include-login-results"]).toBe("true");
      return route.fulfill({ json: handoffs });
    },
  );
  await page.goto(`/chat/${conversationId}`);
  const closed = page.getByTestId("closed-login");
  await test.step("함께 그만둔 로그인은 한 줄이고 마친 로그인은 없다", async () => {
    await expect(
      page.getByTestId("assistant-message").getByTestId("closed-login"),
    ).toHaveText(["네이버 로그인을 그만뒀어요."]);
    await expect(page.getByTestId("request-card")).toHaveCount(0);
  });
  await test.step("기한이 지나거나 이미 끝난 일은 까닭만 남긴다", async () => {
    handoffs = closedAs([
      ["aa", "INVALID", "네이버"],
      ["ab", "LOGIN_EXPIRED", "네이버"],
    ]);
    await page.reload();
    await expect(closed).toHaveCount(2);
    await expect(closed.first()).toContainText(
      "로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.",
    );
    await expect(closed.last()).toContainText("이미 끝난 일");
    await expect(closed.getByRole("button")).toHaveCount(0);
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  });
});

test("시간이 지난 로그인 카드의 「다시 열기」는 보내는 동안 막히고, 누른 뒤에는 서버가 준 상태를 보인다 @both", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "주문 내역 정리해 줘", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  let reopen: string | null = "AVAILABLE";
  let answer = { status: 502, json: { code: "INTERNAL_ERROR", message: "" } };
  let sent = 0;
  let release = () => {};
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: [
          {
            ...HANDOFF,
            tab: null,
            closedReason: "LOGIN_EXPIRED",
            siteName: "네이버",
            originExecutionId: executionId,
            reopen,
          },
        ],
      }),
  );
  await page.route(`**/handoffs/${ID}/login/reopen`, async (route) => {
    sent += 1;
    await new Promise<void>((resolve) => {
      release = resolve;
    });
    await (answer.status === 204
      ? route.fulfill({ status: 204 })
      : route.fulfill(answer));
  });
  await page.goto(`/chat/${conversationId}`);
  const line = page.getByTestId("closed-login");
  const button = line.getByRole("button", { name: "네이버 로그인 다시 열기" });

  await test.step("보내는 동안 다시 누를 수 없고, 실패하면 다시 누르라고 알린다", async () => {
    await expect(line).toContainText("네이버 로그인 시간이 지났어요.");
    await button.click();
    await expect(button).toBeDisabled();
    await expect.poll(() => sent).toBe(1);
    release();
    await expect(line.getByRole("alert")).toHaveText(
      "다시 열지 못했어요. 잠시 뒤 다시 눌러 주세요.",
    );
    await expect(button).toBeEnabled();
    const box = await line.boundingBox();
    expect(box!.x + box!.width).toBeLessThanOrEqual(page.viewportSize()!.width);
    expect(await touchProblems(page, '[data-testid="closed-login"]')).toEqual(
      [],
    );
  });

  await test.step("대화가 답하는 중이면 다시 여는 중이라고 보인다", async () => {
    answer = { ...answer, status: 204 };
    await button.click();
    await expect.poll(() => sent).toBe(2);
    reopen = "OPENING";
    release();
    await expect(line).toHaveText("네이버 로그인을 다시 여는 중이에요.");
    await expect(line.getByRole("button")).toHaveCount(0);
  });

  await test.step("새로 열어도 서버의 상태대로 글만 보인다", async () => {
    for (const [state, text] of [
      ["REOPENED", "네이버 로그인을 다시 열었어요."],
      ["BLOCKED", "네이버 사이트가 로그인을 막아 다시 열지 않아요."],
      [null, "네이버 로그인 시간이 지났어요. 대화에서 다시 요청해 주세요."],
    ] as const) {
      reopen = state;
      await page.reload();
      await expect(line).toHaveText(text);
      await expect(line.getByRole("button")).toHaveCount(0);
    }
  });

  await test.step("이어 갈 일이 없다는 거절이면 오류 대신 지금 상태를 다시 읽는다", async () => {
    reopen = "AVAILABLE";
    await page.reload();
    answer = {
      status: 409,
      json: { code: "BROWSER_LOGIN_NOT_REOPENABLE", message: "" },
    };
    await button.click();
    await expect.poll(() => sent).toBe(3);
    reopen = null;
    release();
    await expect(line).toHaveText(
      "네이버 로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.",
    );
    await expect(line.getByRole("alert")).toHaveCount(0);
  });
});
