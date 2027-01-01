import { expect, test } from "./fixtures.ts";
import { FRAME, fakeScreen, type Input } from "./fake-screen.ts";
import { progressLine, routeHandoffEvents } from "./helpers.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { resumeByServer } from "./server-resume.ts";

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

const DEVICE_TITLE = "본인 인증이 떴어요";
const CAPTCHA_TITLE = "그림 글자 확인이 떴어요";
const CAPTCHA_DONE =
  "[링크드인] 그림 글자 확인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.";
const DEVICE_DONE =
  "[네이버 쇼핑] 본인 인증을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.";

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
async function routeClose(page: Page, result: () => string | Promise<string>) {
  const bodies: unknown[] = [];
  await page.route(
    "**/api/chat/conversations/*/handoffs/*/close",
    async (route: Route) => {
      bodies.push(route.request().postDataJSON());
      return route.fulfill({ json: { result: await result() } });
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

test("카드는 열기 전에도 멈춘 까닭과 다음 행동을, 결제는 인증 단계, 확인 못 한 주문서, 채운 주문서를 구분해 안내한다 @both", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const conversationId = await createConversation(page);
  const SHOWTIME = "달빛 정거장 · 합성극장 별관, 12월 29일 화요일 14:30 2관";
  // 서버가 줄 수 있는 가장 긴 글이다. 이름, 묶음, 단추 글이 저마다 200자이고 띄어쓰기가 없다
  const LONGEST = `${"가".repeat(200)} · ${"W".repeat(200)} ${"2".repeat(200)}`;
  const payment = {
    ...HANDOFF,
    need: "PAYMENT",
    finalAmountKrw: null as number | null,
    expectedTotalKrw: null as number | null,
  };
  const id = (last: string) => `0190f5b4-0000-7000-8000-0000000000${last}`;
  await routeHandoffs(page, conversationId, () => [
    {
      ...HANDOFF,
      need: "UNEXPECTED_PAGE",
      note: "옵션 창이 닫혀 묶음 선택을 확인하지 못했어요.",
      guide: "묶음 선택을 확인해 주세요.",
    },
    {
      ...payment,
      handoffId: id("c1"),
      note: "추가 인증은 직접 진행해 주세요.",
    },
    { ...payment, handoffId: id("c2") },
    {
      ...payment,
      handoffId: id("c3"),
      finalAmountKrw: 12000,
      expectedTotalKrw: 13000,
      showtime: LONGEST,
    },
    {
      ...payment,
      handoffId: id("c4"),
      paymentSent: true,
      showtime: SHOWTIME,
    },
    {
      ...payment,
      handoffId: id("c5"),
      paymentSent: true,
      note: "추가 인증은 직접 진행해 주세요.",
    },
  ]);
  await page.goto(`/chat/${conversationId}`);
  const cards = page.getByTestId("handoff-card");
  await expect(cards).toHaveCount(6);
  const cardOf = (handoffId: string) =>
    cards.filter({
      has: page.locator(`[data-handoff-open="${handoffId}"]`),
    });

  await test.step("예상 밖 화면은 멈춘 까닭과 비서의 안내를 보인다", async () => {
    const card = cardOf(HANDOFF.handoffId);
    await expect(card).toContainText("묶음 선택을 확인해 주세요.");
    await expect(card.getByTestId("handoff-note")).toContainText(
      "옵션 창이 닫혀 묶음 선택을 확인하지 못했어요.",
    );
  });

  await test.step("추가 인증 단계에서는 주문서를 채웠다고 알리지 않고 인증을 안내한다", async () => {
    const card = cardOf(id("c1"));
    await expect(card).toContainText("결제 인증 화면이 떴어요");
    await expect(card).toContainText("비밀번호나 휴대폰 인증을 직접 해 주세요");
    await expect(card).not.toContainText("결제 차례예요");
    await expect(card).toContainText("추가 인증은 직접 진행해 주세요");
    await expect(card).not.toContainText("주문서까지 채웠고");
  });

  await test.step("주문서 화면을 확인하지 못했으면 지금 화면을 확인하라고 안내한다", async () => {
    const card = cardOf(id("c2"));
    await expect(card).toContainText("결제 전 화면이에요");
    await expect(card).toContainText("주문서의 내용을 확인해 주세요");
    await expect(card).not.toContainText("주문서까지 채웠고");
    await expect(card).not.toContainText("추가 인증");
  });

  await test.step("주문서의 최종 금액을 확인했으면 결제 단추 앞에서 멈췄다고 안내한다", async () => {
    const card = cardOf(id("c3"));
    await expect(card).toContainText(
      "주문서까지 채웠고 결제 단추는 누르지 않았어요",
    );
    await expect(card.getByTestId("handoff-amounts")).toContainText("12,000원");
    await expect(card.getByTestId("handoff-showtime")).toHaveText(
      `고른 회차: ${LONGEST}`,
    );
    expect(
      await card.evaluate((element) => ({
        page: document.documentElement.scrollWidth > window.innerWidth,
        card: element.scrollWidth > element.clientWidth,
        showtime: [
          ...element.querySelectorAll('[data-testid="handoff-showtime"]'),
        ].some((row) => row.scrollWidth > row.clientWidth),
      })),
    ).toEqual({ page: false, card: false, showtime: false });
  });

  await test.step("비서가 결제를 보낸 화면은 결제 전이라고 하지 않고 남은 단계만 마치라고 안내한다", async () => {
    for (const last of ["c4", "c5"]) {
      const card = cardOf(id(last));
      await expect(card).toContainText("결제를 보냈어요");
      await expect(card).toContainText(
        "결제 요청은 이미 보냈어요. 화면을 열어 인증 같은 남은 단계를 마쳐 주세요. 다시 결제하지 마세요.",
      );
      await expect(card).not.toContainText("결제 전 화면이에요");
      await expect(card).not.toContainText("결제하기 전에");
      await expect(card).toContainText(
        "결제 결과는 주문 내역으로 확인해 알려 드려요.",
      );
      await expect(card).not.toContainText("사지 않을");
      await expect(
        card.getByRole("button", { name: "인증을 마쳤어요" }),
      ).toBeVisible();
      await expect(
        card.getByRole("button", { name: "인증하지 않을래요" }),
      ).toBeVisible();
    }
    await expect(cardOf(id("c4")).getByTestId("handoff-showtime")).toHaveText(
      `고른 회차: ${SHOWTIME}`,
    );
    await expect(cardOf(id("c2")).getByTestId("handoff-showtime")).toHaveCount(
      0,
    );
    await expect(cardOf(id("c5")).getByTestId("handoff-note")).toContainText(
      "추가 인증은 직접 진행해 주세요",
    );
  });
});

test("주문 없음은 새 결제 카드에서 빼고 결과를 모르는 주문만 안내한다 @both", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const conversationId = await createConversation(page);
  const absentOnly = {
    ...HANDOFF,
    need: "PAYMENT",
    finalAmountKrw: 5000,
    expectedTotalKrw: 5000,
  };
  const mixedNote =
    "앞서 「컵」 결제 결과를 아직 확인하지 못했어요. 같은 주문이 아닌지 확인해 주세요.";
  const mixed = {
    ...NEWER,
    need: "HUMAN_STEP",
    note: mixedNote,
    finalAmountKrw: null,
    expectedTotalKrw: null,
  };
  // PaymentReopenTest가 검증한 backend note 계약의 두 결과만 대역한다.
  await routeHandoffs(page, conversationId, () => [absentOnly, mixed]);
  await page.goto(`/chat/${conversationId}`);
  const cards = page.getByTestId("handoff-card");
  await expect(cards).toHaveCount(2);
  const cardOf = (handoffId: string) =>
    cards.filter({
      has: page.locator(`[data-handoff-open="${handoffId}"]`),
    });

  const absent = cardOf(absentOnly.handoffId);
  await expect(absent).toBeVisible();
  await expect(absent.getByTestId("handoff-note")).toHaveCount(0);
  await expect(absent).not.toContainText("결제 결과를 아직 확인하지 못했어요");

  const unknown = cardOf(mixed.handoffId);
  await expect(unknown).toBeVisible();
  await expect(unknown.getByTestId("handoff-note")).toContainText(mixedNote);
  await expect(unknown).not.toContainText("「두유」");
  await expect(unknown).not.toContainText("외 1건");
});

test("카드의 「화면 열기」 는 넘겨받은 화면을 휴대폰은 전체 화면으로, 데스크톱은 창 오른쪽에 펼치며, 도구 줄 없이 한 줄과 두 단추만 두고 「다 했어요」 가 화면과 카드를 닫으면 서버가 이어 간 답이 붙고, 휴대폰의 뒤로 가기는 화면만 접는다 @both", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  let open: unknown[] = [HANDOFF];
  await routeHandoffs(page, conversationId, () => open);
  const closes = await routeClose(page, async () => {
    await resumeByServer(page, conversationId, DEVICE_DONE);
    return "RESUMED";
  });
  await page.goto("/connections");
  await page.goto(`/chat/${conversationId}`);

  // 처음 연 대화에 이미 있던 카드는 화면을 저절로 펼치지 않고 대화 맨 아래에 보인다(chat-flow-only spec REQ1).
  const summary = progressLine(page);
  await expect(summary).toHaveText("확인할 일 1건");
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toHaveCount(0);
  const card = page.getByTestId("handoff-card");
  await expect(card).toContainText(DEVICE_TITLE);
  await expect(card).toContainText("네이버 쇼핑 화면에 본인 인증이 떴어요");
  await expect(card.getByRole("link")).toHaveCount(0);

  const opener = card.getByRole("button", { name: "화면 열기" });
  await opener.click();
  await expect(screen).toBeVisible();
  await expect(opener).toHaveAttribute("aria-expanded", "true");
  await expect(
    cardPlace(page, DEVICE_TITLE).getByRole("button", { name: "화면 열기" }),
  ).toHaveAttribute("aria-expanded", "true");
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    ["screen", view("https://nid.example.com/login")],
  ]);
  const image = screen.getByRole("img", { name: "내 브라우저 화면" });
  await expect(image).toBeVisible();
  // 시작 탭 없이 지금 화면을 연다. 탭을 옮기는 입력을 보내지 않고, 다시 그려져도 화면 연결을 다시 열지 않는다.
  expect(ofType(fake.inputs, "tab")).toEqual([]);
  expect(await fake.opens()).toHaveLength(1);

  // 주소창, 이동 단추, 새 창, 크게 보기가 없고 한 줄과 글자 단추 둘만 있다(handoff-screen 스펙 REQ1, REQ11).
  await expect(screen.getByLabel("주소")).toHaveCount(0);
  for (const name of ["뒤로", "새로고침", "닫기"])
    await expect(screen.getByRole("button", { name, exact: true })).toHaveCount(
      0,
    );
  await expect(screen.getByText("새 창으로 열기")).toHaveCount(0);
  await expect(screen.getByTestId("screen-bar-line")).toHaveText(
    "네이버 쇼핑에서 본인 인증을 마쳐 주세요",
  );
  const actions = screen.getByTestId("screen-bar-actions");
  await expect(
    actions.getByRole("button", { name: "다 했어요", exact: true }),
  ).toBeVisible();
  await expect(
    actions.getByRole("button", { name: "그만할래요", exact: true }),
  ).toBeVisible();
  // 키보드와 붙여넣기 그림 단추는 휴대폰에만 있다(DECISION32).
  const tools = [
    actions.getByRole("button", { name: "키보드" }),
    actions.getByRole("button", { name: "휴대폰에서 붙여넣기" }),
  ];

  const tabBar = page.locator("[data-tab-bar]");
  // 그림 단추는 휴대폰에만 있다.
  const isMobile = testInfo.project.name === "mobile";
  for (const tool of tools) await expect(tool).toHaveCount(isMobile ? 1 : 0);
  {
    // 휴대폰은 폭 전체를, 넓은 화면은 창 폭의 절반 넘게 쓴다(REQ2, REQ3).
    const box = await screen.boundingBox();
    const full = page.viewportSize()!.width;
    if (isMobile) expect(box?.width).toBe(full);
    else expect(box?.width).toBeGreaterThan(full / 2);
    expect(box?.height).toBe(page.viewportSize()?.height);
    // 화면 전체를 덮는 휴대폰은 메뉴를 숨기고, 넓은 화면은 남은 대화 자리로 메뉴를 옮긴다.
    if (isMobile) await expect(tabBar).toBeHidden();
    else {
      const menu = (await tabBar.boundingBox())!;
      expect(menu.x).toBeGreaterThanOrEqual(0);
      expect(menu.x + menu.width).toBeLessThanOrEqual(box!.x);
    }
    // 원격 화면 칸이 화면 높이의 절반을 넘고, 얇은 줄은 그 아래 화면 안에 남는다.
    if (isMobile) {
      const remote = (await image.locator("..").boundingBox())!;
      const bar = (await screen.getByTestId("screen-bar").boundingBox())!;
      const height = page.viewportSize()!.height;
      expect(remote.height).toBeGreaterThan(height / 2);
      expect(bar.y + bar.height).toBeLessThanOrEqual(height);
      expect(remote.y + remote.height).toBeLessThanOrEqual(bar.y);
    }
    // 원격 브라우저 크기는 그림 칸 크기에 맞춘다.
    const area = image.locator("..");
    const size = await area.evaluate((element) => ({
      width: element.clientWidth,
      height: element.clientHeight,
    }));
    await expect
      .poll(() => ofType(fake.inputs, "resize").at(-1))
      .toEqual({ type: "resize", width: size.width, height: size.height });
  }
  if (isMobile) {
    // 키보드 그림 단추는 숨은 글자 칸에 초점을 둔다. 그 칸의 Esc 도 원격 페이지로 가지 않고 화면만 접는다(DECISION37).
    await tools[0].click();
    await expect(page.getByLabel("화면에 글자 넣기")).toBeFocused();
    await page.keyboard.press("Escape");
    await expect(screen).toHaveCount(0);
    expect(ofType(fake.inputs, "key").map((input) => input.key)).not.toContain(
      "Escape",
    );
    await expect(opener).toBeFocused();
    await expect(tabBar).toBeVisible();
    await opener.click();
    await expect(screen).toBeVisible();

    // 뒤로 가기는 넘겨받은 화면만 접고 카드를 남긴다.
    await page.goBack();
    await expect(screen).toHaveCount(0);
    await expect(card).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    await opener.click();
    await expect(screen).toBeVisible();
  } else {
    // 1024px 경계의 양쪽 모두 문서 위에 고정해 펼친다.
    const wide = page.viewportSize()!;
    const position = () =>
      screen.evaluate((element) => getComputedStyle(element).position);
    for (const width of [1024, 1023]) {
      await page.setViewportSize({ width, height: 800 });
      await expect.poll(position, `${width}px`).toBe("fixed");
      await expect(tabBar).toBeVisible({ visible: width >= 1024 });
    }
    await page.setViewportSize(wide);
  }

  open = [];
  const written = await page.getByTestId("user-message").count();
  await actions.getByRole("button", { name: "다 했어요", exact: true }).click();
  await expect(screen).toHaveCount(0);
  // 서버가 이어 간 글은 말풍선으로 그리지 않는다. 가짜 Hermes 가 받은 글을 답에 되돌려 이어 간 것을 안다
  await expect(page.getByTestId("assistant-message").last()).toContainText(
    DEVICE_DONE,
  );
  await expect(page.getByTestId("user-message")).toHaveCount(written);
  await expect(summary).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "DONE" }]);
  if (!isMobile) return;

  await test.step("휴대폰에서 「다 했어요」 로 닫은 뒤 뒤로 가기 한 번은 앞 화면으로 간다", async () => {
    // 화면이 내려간 뒤 넣은 이력 칸을 한 박자 늦게 뺀다. 그 칸이 빠지기를 기다린다
    await expect
      .poll(() => page.evaluate(() => "__backToClose" in (history.state ?? {})))
      .toBe(false);
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    await page.goBack();
    await expect(page).toHaveURL(/\/connections$/);
  });
});

test("얇은 줄은 비서 글이 없으면 정해 둔 글, 있으면 비서의 안내를 보이고, 넘긴 화면의 주소가 바뀌면 「화면이 바뀌었어요」 로 바뀌며 딸린 창과 다시 열기로는 바뀌지 않는다 @both", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  // 사람 몫 단추 넘기기는 Control Plane 이 낸 것이라 플러그인 이름이 공용 이름이고, 사이트 이름은 서버가 탭 주소로 정해 준다(설계 DECISION6).
  const human = {
    ...HANDOFF,
    handoffId: "0190f5b4-0000-7000-8000-0000000000cc",
    connectorId: "browser-agent",
    connectorTitle: "에이전트의 브라우저 조작",
    need: "HUMAN_STEP",
    guide: null,
    siteName: "쿠팡",
  };
  const guide = "보안 문자를 그림대로 넣어 주세요";
  await routeHandoffs(page, conversationId, () => [
    human,
    { ...NEWER, guide, siteName: null },
    HANDOFF,
  ]);
  await page.goto(`/chat/${conversationId}`);
  const screen = page.getByTestId("handoff-screen");
  const bar = screen.getByTestId("screen-bar");
  const fold = async () => {
    await page.keyboard.press("Escape");
    await expect(screen).toHaveCount(0);
  };

  await test.step("비서 글이 없으면 사이트 이름을 붙인 정해 둔 글이고, 「비서의 안내」 와 넘기기 종류 없이 사이트 주소만 보인다", async () => {
    const card = cardPlace(page, "마지막 단추 앞에서 멈췄어요");
    // 카드 제목은 지금처럼 정해 둔 글이다(handoff-screen 스펙 DECISION22).
    await expect(card).toContainText("마지막 단추 앞에서 멈췄어요");
    await card.getByRole("button", { name: "화면 열기" }).click();
    await expect(bar.getByTestId("screen-bar-line")).toHaveText(
      "쿠팡에서 마지막 단추를 직접 눌러 주세요",
    );
    await expect(bar.getByTestId("screen-bar-guide-label")).toHaveCount(0);
    await expect(bar.getByTestId("screen-bar-kind")).toHaveCount(0);
    await expect(bar.getByTestId("screen-bar-site")).toHaveCount(0);

    await fake.push([
      ["frame", { data: FRAME, width: 400, height: 600 }],
      [
        "screen",
        { ...view("https://cart.coupang.com/checkout"), site: "coupang.com" },
      ],
    ]);
    // 비서 글이 없어도 사이트 주소는 보인다(스펙 DECISION21).
    await expect(bar.getByTestId("screen-bar-site")).toHaveText("coupang.com");
    await expect(bar.getByTestId("screen-bar-kind")).toHaveCount(0);
    await fold();
  });

  await test.step("비서 글이 있어도 주소가 바뀌면 한 줄이 바뀌고 「비서의 안내」 와 넘기기 종류는 사라진다", async () => {
    await cardPlace(page, CAPTCHA_TITLE)
      .getByRole("button", { name: "화면 열기" })
      .click();
    await fake.push([
      ["frame", { data: FRAME, width: 400, height: 600 }],
      [
        "screen",
        { ...view("https://captcha.example.com/check"), site: "example.com" },
      ],
    ]);
    await expect(bar.getByTestId("screen-bar-line")).toHaveText(guide);
    await expect(bar.getByTestId("screen-bar-guide-label")).toHaveText(
      "비서의 안내",
    );
    await expect(bar.getByTestId("screen-bar-kind")).toHaveText("보안 확인");

    // 다 마쳤는지 알리는 글(handoff-screen 스펙 REQ6)을 비서 글이 가리지 않는다.
    await fake.push([
      [
        "screen",
        { ...view("https://shop.example.com/done"), site: "example.com" },
      ],
    ]);
    await expect(bar.getByTestId("screen-bar-line")).toHaveText(
      /화면이 바뀌었어요/,
    );
    await expect(bar.getByTestId("screen-bar-guide-label")).toHaveCount(0);
    await expect(bar.getByTestId("screen-bar-kind")).toHaveCount(0);
    await expect(bar.getByTestId("screen-bar-site")).toHaveText("example.com");
    await fold();
  });

  await test.step("딸린 창으로는 바뀌지 않고, 다시 열면 원래 글로 돌아가 그때 주소를 새 기준으로 삼는다", async () => {
    const opener = cardPlace(page, DEVICE_TITLE).getByRole("button", {
      name: "화면 열기",
    });
    await opener.click();
    const line = screen.getByTestId("screen-bar-line");
    const original = "네이버 쇼핑에서 본인 인증을 마쳐 주세요";
    const changed = "화면이 바뀌었어요. 다 마치셨으면 다 했어요를 눌러 주세요";

    // 딸린 창이 아닌 첫 화면의 주소가 기준이다. # 뒤만 바뀐 것은 같은 화면이다.
    await fake.push([["screen", view("https://nid.example.com/login")]]);
    await fake.push([["screen", view("https://nid.example.com/login#otp")]]);
    // 간편 로그인 팝업 같은 딸린 창이 뜨고 닫혀 바탕 화면으로 돌아와도 바뀐 것이 아니다(browser-single-screen 스펙 DECISION26).
    await fake.push([["screen", view("https://sso.example.com/popup", true)]]);
    await fake.push([["screen", view("https://nid.example.com/login")]]);
    await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
    await expect(
      screen.getByRole("img", { name: "내 브라우저 화면" }),
    ).toBeVisible();
    await expect(line).toHaveText(original);

    await fake.push([["screen", view("https://nid.example.com/otp")]]);
    await expect(line).toHaveText(changed);
    // 단추는 둘 그대로이고 「아직이에요」 는 없다. 저절로 보내지 않는다(DECISION9).
    await expect(
      screen.getByRole("button", { name: "아직이에요" }),
    ).toHaveCount(0);
    await expect(
      screen.getByRole("button", { name: "다 했어요", exact: true }),
    ).toBeVisible();
    await expect(
      screen.getByRole("button", { name: "그만할래요", exact: true }),
    ).toBeVisible();

    // 다시 열면 원래 한 줄이고, 그때 받은 주소가 새 기준이다(DECISION31).
    await page.keyboard.press("Escape");
    await expect(screen).toHaveCount(0);
    await opener.click();
    await expect(line).toHaveText(original);
    await fake.push([["screen", view("https://nid.example.com/otp")]]);
    await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
    await expect(
      screen.getByRole("img", { name: "내 브라우저 화면" }),
    ).toBeVisible();
    await expect(line).toHaveText(original);
    await fake.push([["screen", view("https://shop.example.com/done")]]);
    await expect(line).toHaveText(changed);
    expect(ofType(fake.inputs, "tab")).toEqual([]);
  });
});

test("넘겨받은 화면이 열린 동안 입력창의 Esc 는 화면만 접고 도는 답을 멈추지 않으며, 접은 뒤의 Esc 는 답을 멈춘다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  await fakeScreen(page);
  await page.route("**/api/chat/conversations/*/handoffs", (route: Route) =>
    route.fulfill({ json: [HANDOFF] }),
  );
  await hermes.holdNextRun();
  await page.goto("/");
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("넘기기 화면 Esc 검사");
  await page.getByRole("button", { name: "보내기" }).click();
  await hermes.waitForHeldRun();
  const stop = page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "중지" });
  await expect(stop).toBeEnabled();
  let stops = 0;
  page.on("request", (request) => {
    if (
      /\/api\/chat\/executions\/[^/]+\/stop$/.test(
        new URL(request.url()).pathname,
      )
    )
      stops += 1;
  });

  await page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "화면 열기" })
    .click();
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toBeVisible();
  // 데스크톱은 카드 자리라 입력창에서 누른다. 휴대폰은 화면이 입력창을 덮어 화면 안에서 누른다(handoff-screen 스펙 DECISION37).
  if (testInfo.project.name === "desktop") await composer.focus();
  await page.keyboard.press("Escape");
  await expect(screen).toHaveCount(0);
  await expect(stop).toBeEnabled();
  expect(stops, "화면을 접은 Esc 가 보낸 중지 요청 수").toBe(0);
  if (testInfo.project.name === "desktop") {
    // 화면을 접은 뒤의 Esc 는 지금처럼 도는 답을 멈춘다.
    await composer.focus();
    await page.keyboard.press("Escape");
    await expect(page.getByTestId("stopped-mark")).toBeVisible({
      timeout: 30_000,
    });
    expect(stops).toBe(1);
  } else {
    await hermes.releaseHeldRun();
  }
});

test("다른 질문을 보내고 새로 고쳐도 카드가 남고, 그만뒀거나 이어 갈 수 없거나 이미 닫힌 카드는 글을 보내지 않으며, 카드가 둘이면 누른 카드만 닫는다", async ({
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
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();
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

  await test.step("한 카드의 「그만할래요」 는 그 카드만 닫고, 다른 카드의 「다 했어요」 는 그 카드만 이어 가게 한다", async () => {
    const linkedin = {
      ...NEWER,
      connectorId: "linkedin",
      connectorTitle: "LinkedIn",
    };
    open = [linkedin, HANDOFF];
    const closed: { handoffId: string; outcome: string }[] = [];
    await page.route(
      "**/api/chat/conversations/*/handoffs/*/close",
      async (route: Route) => {
        const handoffId = route.request().url().split("/").at(-2) ?? "";
        const { outcome } = route.request().postDataJSON() as {
          outcome: string;
        };
        closed.push({ handoffId, outcome });
        open = open.filter(
          (handoff) =>
            (handoff as { handoffId: string }).handoffId !== handoffId,
        );
        if (outcome !== "STOP")
          await resumeByServer(page, conversationId, CAPTCHA_DONE);
        return route.fulfill({
          json: { result: outcome === "STOP" ? "STOPPED" : "RESUMED" },
        });
      },
    );
    await page.reload();
    const cards = page.getByTestId("handoff-card");
    await expect(cards).toHaveCount(2);

    const naver = cards.filter({ hasText: "네이버 쇼핑 화면에" });
    await naver.getByRole("button", { name: "그만할래요" }).click();
    await expect.poll(() => closed.length).toBe(1);
    await expect(naver).toHaveCount(0);
    const other = cards.filter({ hasText: "LinkedIn 화면에" });
    await expect(other).toBeVisible();

    // 남은 카드를 마치면 그 카드의 일만 이어 간다.
    await other.getByRole("button", { name: "다 했어요", exact: true }).click();
    await expect(page.getByTestId("assistant-message").last()).toContainText(
      CAPTCHA_DONE,
    );
    await expect(messages).toHaveCount(sent);
    expect(closed).toEqual([
      { handoffId: HANDOFF.handoffId, outcome: "STOP" },
      { handoffId: linkedin.handoffId, outcome: "DONE" },
    ]);
  });
});

test("결제 화면을 새로 띄운 넘기기는 한 줄이 「결제 화면이 만료돼 새로 띄웠어요」 로 정해 둔 글과 비서 글보다 앞서고, 주소가 바뀌면 「화면이 바뀌었어요」 가 앞서며, 닫았다 다시 열면 원래 한 줄로 돌아간다 @both", async ({
  page,
}, testInfo) => {
  /** payment-handoff 스펙 DECISION25 의 한 줄 우선순위가 어긋나면 깨진다. */
  await narrowToPhone(page, testInfo.project.name);
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  const reopened = "결제 화면이 만료돼 새로 띄웠어요";
  await routeHandoffs(page, conversationId, () => [
    {
      ...HANDOFF,
      need: "PAYMENT",
      note: reopened,
      guide: "결제 단추를 눌러 주세요",
      finalAmountKrw: 12000,
      expectedTotalKrw: null,
    },
  ]);
  // 결제 넘기기는 펼치고 접을 때 서버에 알린다. 이 테스트는 그 신호의 결과를 보지 않는다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs/*/view`,
    (route: Route) => route.fulfill({ status: 204 }),
  );
  await page.goto(`/chat/${conversationId}`);
  const opener = page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "화면 열기" });
  await opener.click();
  const bar = page.getByTestId("handoff-screen").getByTestId("screen-bar");
  const line = bar.getByTestId("screen-bar-line");

  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    ["screen", view("https://pay.example.com/order")],
  ]);
  await expect(line).toHaveText(reopened);
  await expect(bar.getByTestId("screen-bar-guide-label")).toHaveCount(0);

  await fake.push([["screen", view("https://pay.example.com/done")]]);
  await expect(line).toHaveText(
    "화면이 바뀌었어요. 다 마치셨으면 결제했어요를 눌러 주세요",
  );

  // 한 번 닫으면 그 넘기기에는 까닭 글을 더 보이지 않고 원래 한 줄(비서 글이 있으면 비서 글)로 돌아간다.
  await page.keyboard.press("Escape");
  await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
  await opener.click();
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    ["screen", view("https://pay.example.com/order")],
  ]);
  await expect(line).toHaveText("결제 단추를 눌러 주세요");
  await expect(bar.getByTestId("screen-bar-guide-label")).toBeVisible();
});

const AUTH_NOTE = "인증 뒤에 주문이 확인되면 결제 완료로 표시해요.";
const AUTH_REOPENED = "결제 화면이 만료돼 새로 띄웠어요";
/** 승인한 결제의 인증 넘기기다. 다시 눌러 생긴 두 번째 화면도 같은 번호를 쓰고 넘긴 시각만 다르다. */
const AUTH = {
  ...HANDOFF,
  need: "PAYMENT_AUTH",
  note: AUTH_NOTE,
  finalAmountKrw: null,
  expectedTotalKrw: null,
};
const AUTH_AGAIN = {
  ...AUTH,
  createdAt: "2026-11-10T00:10:00Z",
  reopened: true,
};

test("앞서 보낸 인증 요청이 갔는지 모르면 결제 인증 카드에 휴대폰을 먼저 확인하라는 안내와 결제 확인 안내가 함께 보인다 @both", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const conversationId = await createConversation(page);
  let open: unknown[] = [{ ...AUTH, authUnconfirmed: true }];
  await routeHandoffs(page, conversationId, () => open);
  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("handoff-card");
  await expect(card.getByTestId("handoff-check-phone")).toContainText(
    "휴대폰에 인증 요청이 왔는지 먼저 확인해 주세요",
  );
  await expect(card.getByTestId("handoff-note")).toContainText(AUTH_NOTE);
  open = [AUTH];
  await page.reload();
  await expect(card.getByTestId("handoff-note")).toContainText(AUTH_NOTE);
  await expect(card.getByTestId("handoff-check-phone")).toHaveCount(0);
});

test("만료된 인증 화면을 접어 두거나 펼쳐 둔 사이 새 인증 화면이 뜨면 한 줄이 「결제 화면이 만료돼 새로 띄웠어요」 이고 카드의 확인 안내는 그대로다 @both", async ({
  page,
}, testInfo) => {
  /** 새 인증 화면이 앞 화면의 닫음이나 주소 바뀜 표시를 물려받거나, 확인 안내를 덮으면 깨진다(payment-handoff 스펙 DECISION25). */
  await narrowToPhone(page, testInfo.project.name);
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  let open: unknown[] = [AUTH];
  await routeHandoffs(page, conversationId, () => open);
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs/*/view`,
    (route: Route) => route.fulfill({ status: 204 }),
  );
  const events = await routeHandoffEvents(page, conversationId);
  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("handoff-card");
  const opener = card.getByRole("button", { name: "화면 열기" });
  const screen = page.getByTestId("handoff-screen");
  const line = screen.getByTestId("screen-bar-line");
  const show = (url: string) =>
    fake.push([
      ["frame", { data: FRAME, width: 400, height: 600 }],
      ["screen", view(url)],
    ]);
  const fold = async () => {
    await page.keyboard.press("Escape");
    await expect(screen).toHaveCount(0);
  };
  const original = "네이버 쇼핑에서 결제 인증을 마쳐 주세요";
  /** 새 인증 화면에서 인증을 마친 주소가 오면 바뀐 것으로 알고, 닫았다 다시 열면 원래 한 줄로 돌아간다. */
  const finishAndReopen = async () => {
    await show("https://pay.example.com/done");
    await expect(line).toHaveText(
      "화면이 바뀌었어요. 다 마치셨으면 인증을 마쳤어요를 눌러 주세요",
    );
    await fold();
    await opener.click();
    await show("https://pay.example.com/auth/2");
    await expect(line).toHaveText(original);
  };

  await opener.click();
  await show("https://pay.example.com/auth/1");
  await expect(line).toHaveText(original);

  await test.step("접어 둔 사이 새 인증 화면이 뜬다", async () => {
    await fold();
    open = [AUTH_AGAIN];
    await events.bump();
    await expect(async () => {
      // 새 목록을 읽기 전에 펼쳤으면 접고 다시 펼친다.
      if ((await screen.count()) === 0) await opener.click();
      await expect(line).toHaveText(AUTH_REOPENED, { timeout: 1_000 });
    }).toPass();
    await expect(card.getByTestId("handoff-note")).toContainText(AUTH_NOTE);
    await show("https://pay.example.com/auth/2");
    await expect(line).toHaveText(AUTH_REOPENED);
    await finishAndReopen();
  });

  await test.step("펼쳐 둔 사이 새 인증 화면이 뜬다", async () => {
    // 비서가 결제를 다시 준비하는 동안 같은 화면의 주소가 먼저 바뀐다.
    await show("https://shop.example.com/order");
    await expect(line).toHaveText(/화면이 바뀌었어요/);
    // 서버는 새 인증 화면을 본 뒤에 넘기기를 적는다. 새 주소가 카드 목록보다 먼저 온다.
    await show("https://pay.example.com/auth/3");
    open = [{ ...AUTH_AGAIN, createdAt: "2026-11-10T00:20:00Z" }];
    await events.bump();
    await expect(line).toHaveText(AUTH_REOPENED);
    await expect(card.getByTestId("handoff-note")).toContainText(AUTH_NOTE);
    // 새 목록 뒤에 처음 온 주소가 인증을 마친 뒤의 주소여도 바뀐 것으로 안다.
    await finishAndReopen();
  });
});

test("새 넘기기가 생겨도 화면을 저절로 펼치거나 작업 과정 패널을 닫지 않고, 한 번에 하나만 펼치며, 다른 넘기기의 판정은 넘어오지 않고, 넘기기가 닫히면 화면도 접힌다 @both", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  let open: unknown[] = [];
  await routeHandoffs(page, conversationId, () => open);
  const events = await routeHandoffEvents(page, conversationId);
  await page.goto(`/chat/${conversationId}`);
  const screen = page.getByTestId("handoff-screen");
  const activity = page.getByTestId("activity-panel");

  await test.step("넘기기가 생기거나 닫혀도 열어 둔 작업 과정 패널은 그대로다", async () => {
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await block.getByTestId("activity-toggle").click();
    await block.getByTestId("activity-open-panel").click();
    await expect(activity).toBeVisible();
    open = [HANDOFF];
    await events.bump();
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
    await expect(activity).toBeVisible();
    await expect(screen).toHaveCount(0);
    open = [];
    await events.bump();
    await expect(progressLine(page)).toHaveCount(0, { timeout: 15_000 });
    await expect(activity).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(activity).toHaveCount(0);
  });

  open = [NEWER, HANDOFF];
  await events.bump();
  await expect(progressLine(page)).toHaveText("확인할 일 2건");
  await expect(screen).toHaveCount(0);

  await cardPlace(page, CAPTCHA_TITLE)
    .getByRole("button", { name: "화면 열기" })
    .click();
  await expect(
    cardPlace(page, CAPTCHA_TITLE).getByRole("button", { name: "화면 열기" }),
  ).toHaveAttribute("aria-expanded", "true");
  await fake.push([["screen", view("https://captcha.example.com")]]);
  await fake.push([["screen", view("https://shop.example.com")]]);
  await expect(screen.getByTestId("screen-bar-line")).toHaveText(
    /화면이 바뀌었어요/,
  );

  // 다른 카드에서 열면 앞의 화면은 접히고, 앞 넘기기의 판정은 넘어오지 않는다. 닫고 누른다.
  await page.keyboard.press("Escape");
  await cardPlace(page, DEVICE_TITLE)
    .getByRole("button", { name: "화면 열기" })
    .click();
  await expect(screen).toHaveCount(1);
  await expect(
    cardPlace(page, DEVICE_TITLE).getByRole("button", { name: "화면 열기" }),
  ).toHaveAttribute("aria-expanded", "true");
  await expect(screen.getByTestId("screen-bar-line")).toHaveText(
    "네이버 쇼핑에서 본인 인증을 마쳐 주세요",
  );

  // 사람이 입력창에 직접 답해 서버가 넘기기를 닫았다.
  open = [NEWER];
  await events.bump();
  await expect(screen).toHaveCount(0, { timeout: 15_000 });
  await expect(progressLine(page)).toHaveText("확인할 일 1건");
});

test("알림에서 들어오면 가장 최근 넘기기 카드에 화면을 펼치고 주소에서 표시를 지우며, 뒤로 가면 다시 펼치지 않고, 넘기기가 없으면 대화만 연다 @both", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  await fakeScreen(page);
  const conversationId = await createConversation(page);

  await test.step("넘기기가 없는 대화에는 카드를 그리지 않는다", async () => {
    // 계약 밖의 줄을 버리는 것은 웹 서버 라우트다. 브라우저의 요청 대역은 그 뒤라 web/test/node/handoff-route.test.ts 가 본다.
    await page.goto(`/chat/${conversationId}`);
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await expect(page.getByTestId("handoff-card")).toHaveCount(0);
  });

  await test.step("열린 넘기기가 없는 대화에 알림으로 들어오면 대화만 연다", async () => {
    await routeHandoffs(page, conversationId, () => []);
    await page.goto(`/chat/${conversationId}?handoff=open`);

    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
  });

  await routeHandoffs(page, conversationId, () => [NEWER, HANDOFF]);
  for (const value of [conversationId, "open"]) {
    await page.goto(`/chat/${conversationId}?handoff=${value}`);
    const place = cardPlace(page, CAPTCHA_TITLE);
    await expect(
      place.getByRole("button", { name: "화면 열기" }),
    ).toHaveAttribute("aria-expanded", "true");
    await expect(page.getByTestId("handoff-screen")).toBeVisible();
    await expect(page.getByTestId("handoff-screen")).toHaveCount(1);
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    if (testInfo.project.name === "desktop")
      await expect(place.getByTestId("handoff-card")).toBeInViewport();
  }
  if (testInfo.project.name === "mobile") {
    // 검색어를 지운 뒤에 넣은 이력 칸이라 뒤로 가기가 화면만 접고, 검색어가 남은 앞 칸으로 가 화면을 다시 펼치지 않는다.
    await page.goBack();
    await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    await expect(
      cardPlace(page, CAPTCHA_TITLE).getByTestId("handoff-card"),
    ).toBeVisible();
  } else {
    // 펼친 화면은 다른 곳에 갔다 돌아오면 접혀 있다.
    await page.goto("/connections");
    await expect(page).toHaveURL(/\/connections$/);
    await page.goBack();
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    await expect(page.getByTestId("handoff-card")).toHaveCount(2);
    await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
  }
});

test("대화의 위쪽을 보다가 직접 쓰는 중 카드의 알림을 누르면, 열 화면이 없어도 그 카드가 보이는 자리로 간다 @both", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const conversationId = await createConversation(page);
  const waiting = {
    ...NEWER,
    handoffId: "0190f5b4-0000-7000-8000-0000000000d0",
    need: "HUMAN_BROWSER",
    tab: null,
  };
  const others = Array.from({ length: 8 }, (_, index) => ({
    ...HANDOFF,
    handoffId: `0190f5b4-0000-7000-8000-0000000000e${index}`,
  }));
  await routeHandoffs(page, conversationId, () => [waiting, ...others]);
  await page.goto(`/chat/${conversationId}`);
  await expect(page.getByTestId("handoff-card")).toHaveCount(9);
  const card = page
    .getByTestId("handoff-card")
    .filter({ hasText: "먼저 뜬 카드에서 부탁한 일을 해 주세요." });
  await expect(async () => {
    await page
      .getByTestId("message-scroll")
      .evaluate((scroll) => scroll.scrollTo({ top: 0, behavior: "instant" }));
    await expect(card).not.toBeInViewport({ timeout: 500 });
  }).toPass();

  // 같은 대화를 보는 중에 알림을 누르면 주소의 검색어만 바뀐다
  await page.evaluate(
    (id) => window.history.pushState(null, "", `/chat/${id}?handoff=${id}`),
    conversationId,
  );

  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(card).toBeInViewport();
});

test("글을 쓸 수 없는 예약 작업 대화의 카드도 화면을 열어 마칠 수 있고, 거절되면 카드가 남아 까닭을 보이며, 이어 가는 글은 웹이 보내지 않는다 @both", async ({
  page,
}, testInfo) => {
  await narrowToPhone(page, testInfo.project.name);
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  await page.route(
    `**/api/chat/conversations/${conversationId}`,
    async (route: Route) => {
      const response = await route.fetch();
      const info = (await response.json()) as Record<string, unknown>;
      await route.fulfill({ response, json: { ...info, writable: false } });
    },
  );
  await routeHandoffs(page, conversationId, () => [NEWER]);
  const refusal =
    "이 일을 맡은 비서가 꺼져 있어요. 비서를 켠 뒤 다시 눌러 주세요.";
  const closes: unknown[] = [];
  await page.route(
    "**/api/chat/conversations/*/handoffs/*/close",
    (route: Route) => {
      closes.push(route.request().postDataJSON());
      return closes.length === 1
        ? route.fulfill({
            status: 409,
            json: { code: "AGENT_DISABLED", message: refusal },
          })
        : route.fulfill({ json: { result: "RESUMED" } });
    },
  );
  const sent: string[] = [];
  page.on("request", (request) => {
    if (
      request.method() === "POST" &&
      /\/api\/chat(\/stream|\/conversations\/[^/]+\/(pending|messages))?$/.test(
        new URL(request.url()).pathname,
      )
    )
      sent.push(request.url());
  });
  await page.goto(`/chat/${conversationId}`);

  const card = page.getByTestId("handoff-card");
  const screen = page.getByTestId("handoff-screen");
  await card.getByRole("button", { name: "화면 열기" }).click();
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);

  await screen.getByRole("button", { name: "다 했어요" }).click();
  await expect(screen).toHaveCount(0);
  await expect(card.getByRole("alert")).toHaveText(refusal);

  const closed = page.waitForResponse(
    (response) =>
      /\/handoffs\/[^/]+\/close$/.test(new URL(response.url()).pathname) &&
      response.ok(),
  );
  await card.getByRole("button", { name: "다 했어요" }).click();
  await expect(card).toHaveCount(0);
  // 카드는 닫기 응답 전에 감춰지고 글은 응답 뒤에 보낸다. 응답을 받고 화면이 두 번 그려진 뒤에 본다
  await (await closed).finished();
  await page.evaluate(
    () =>
      new Promise<void>((resolve) =>
        requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
      ),
  );
  expect(closes).toEqual([{ outcome: "DONE" }, { outcome: "DONE" }]);
  expect(sent).toEqual([]);
});

test("넘겨받은 화면은 사람 차례가 아니면 볼 수만 있다고 알리고 누름을 원격에 보내지 않으며, 사람 차례가 되면 보낸다. 넘긴 화면이 이미 없는 카드면 다시 부탁하라고 알린다. 얇은 줄 아래의 사이트 주소는 지금 화면을 따라 바뀐다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const conversationId = await createConversation(page);
  await routeHandoffs(page, conversationId, () => [HANDOFF]);
  await page.goto(`/chat/${conversationId}`);
  await page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "화면 열기" })
    .click();
  const panel = page.getByTestId("handoff-screen");
  await expect(panel).toBeVisible();
  const site = panel.getByTestId("screen-bar-site");
  // 첫 화면 사건 전에는 주소 자리를 비워 둔다
  await expect(site).toHaveCount(0);
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    ["screen", { ...view("https://shop.example.com"), site: "example.com" }],
    ["owner", { owner: "AGENT" }],
  ]);
  const viewOnly = panel.getByTestId("screen-bar-view-only");
  const image = panel.getByRole("img", { name: "내 브라우저 화면" });
  await expect(viewOnly).toHaveText(
    "비서가 이 화면을 쓰는 중이에요. 끝난 뒤 화면을 닫았다 다시 열면 입력할 수 있어요.",
  );
  await expect(site).toHaveText("example.com");
  await image.click();
  expect(ofType(fake.inputs, "mouse")).toEqual([]);

  // 쓰는 일의 이름을 알면 그 이름과 대화로 가는 링크를 보인다. 이 카드의 대화면 링크를 두지 않는다
  const elsewhere = "0190f5b4-0000-7000-8000-0000000000bb";
  const working = (id: string) => ({
    owner: "AGENT",
    human: null,
    work: { label: "장보기", conversationId: id, handoffId: null },
    more: 0,
  });
  const link = viewOnly.getByRole("link", { name: "그 대화 열기" });
  await fake.push([["owner", working(elsewhere)]]);
  await expect(viewOnly).toContainText(
    "「장보기」 작업이 이 화면을 쓰는 중이에요.",
  );
  await expect(link).toHaveAttribute("href", `/chat/${elsewhere}`);
  await fake.push([["owner", working(conversationId)]]);
  await expect(link).toHaveCount(0);
  await expect(viewOnly).toContainText("「장보기」 작업이");

  // 다른 일이 화면을 새로 받은 카드는 다시 열어도 입력할 수 없으므로 다시 열라고 하지 않는다
  await fake.push([
    ["card", { passed: true }],
    ["owner", { owner: "NONE" }],
  ]);
  await expect(viewOnly).toHaveText(
    "넘긴 화면이 바뀌어 이 카드로는 입력할 수 없어요. 카드를 끝내고 비서에게 다시 부탁해 주세요.",
  );

  // 사람 차례가 되면 안내가 사라지고 누름이 원격으로 간다
  await fake.push([
    ["screen", { ...view("https://pay.example.org"), site: null }],
    ["owner", { owner: "HUMAN" }],
  ]);
  await expect(viewOnly).toHaveCount(0);
  await expect(site).toHaveText("주소를 확인할 수 없어요");
  await image.click();
  await expect
    .poll(() => ofType(fake.inputs, "mouse").length)
    .toBeGreaterThan(0);
});
