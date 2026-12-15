import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 상품 고르기 카드(docs/features/connectors/purchase-flow/design.md 의 「카드 그리기」). 카드 목록과 고르기, 취소는 대역하고
 * 대화는 실제로 만든다. 상품 이름과 금액은 합성이다.
 */

const OFFER_ID = "1a2b3c4d-0000-4000-8000-000000000001";
const FAR = "2099-01-01T00:00:00Z";

const value = (label: string, extra_krw: number | null, sold_out = false) => ({
  label,
  extra_krw,
  sold_out,
});

function snapshot(overrides: Record<string, unknown> = {}) {
  return {
    v: 1,
    title: "합성 두유 24팩",
    image_url: null,
    last_purchase: { amount_krw: 18000, paid_at: "2026.11.20" },
    compare_url: "https://search.shopping.example/catalog/7",
    sellers: [
      {
        store: "가게A",
        url: "https://shop.example/a/1",
        price_krw: 18900,
        options: [
          {
            name: "맛",
            values: [value("담백", 0), value("달콤", 500), value("초코", null)],
          },
        ],
        options_unknown: false,
        shipping: { fee_krw: 3000, free_over_krw: 30000 },
        regional_extra: false,
      },
      {
        store: "가게B",
        url: "https://shop.example/b/2",
        price_krw: 17900,
        options: [
          { name: "맛", values: [value("담백", 0), value("달콤", 0, true)] },
        ],
        options_unknown: false,
        shipping: { fee_krw: 0, free_over_krw: null },
        regional_extra: true,
      },
      {
        store: "가게C",
        url: "https://shop.example/c/3",
        price_krw: 16000,
        options: [],
        options_unknown: true,
        shipping: { fee_krw: 2500, free_over_krw: null },
        regional_extra: false,
      },
    ],
    others: [
      { store: "가게D", price_krw: 15000, url: "https://shop.example/d/4" },
    ],
    defaults: { options: ["달콤"], quantity: 2 },
    ...overrides,
  };
}

function offer(overrides: Record<string, unknown> = {}) {
  return {
    offerId: OFFER_ID,
    status: "OPEN",
    expiresAt: FAR,
    rootExecutionId: null,
    snapshot: snapshot(),
    choice: null,
    actionId: null,
    ...overrides,
  };
}

/** 대화를 만들고 카드 목록과 승인 줄 읽기를 대역한 뒤 연다. 카드 읽기 횟수를 센다. */
async function openWith(page: Page, card: Record<string, unknown>) {
  const created = await page.request.post("/api/chat", {
    data: { text: `상품 고르기 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
  const state = { offers: [card], offerReads: 0 };
  await page.route(
    `**/api/chat/conversations/${conversationId}/product-offers`,
    (route) => {
      state.offerReads += 1;
      return route.fulfill({ json: state.offers });
    },
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) => {
      return route.fulfill({ json: [] });
    },
  );
  await page.goto(`/chat/${conversationId}`);
  await expect(page.getByTestId("product-offer-card")).toBeVisible();
  return state;
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

for (const width of [1280, 360]) {
  test(`폭 ${width}px 에서 미리 고른 값으로 판매처마다 예상 합계를 보이고 옵션과 수량을 바꾸면 금액이 바뀐다 @both`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height: 900 });
    await openWith(page, offer());
    const card = page.getByTestId("product-offer-card");
    await expect(card.getByRole("heading")).toHaveText("합성 두유 24팩");
    await expect(card.getByTestId("product-offer-last")).toHaveText(
      "지난 구매 18,000원 (2026.11.20)",
    );
    await expect(card.getByTestId("product-offer-compare")).toHaveAttribute(
      "href",
      "https://search.shopping.example/catalog/7",
    );
    await expect(card.getByTestId("product-offer-image")).toHaveCount(0);
    await expect(card.getByLabel("맛")).toHaveValue("달콤");
    await expect(card.getByTestId("product-offer-quantity")).toHaveText("2");

    const choose = card.getByTestId("product-offer-choose");
    // 가게A: (18900 + 500) × 2 = 38800, 30000 이상이라 배송비 0. 가게B 의 달콤은 품절이다.
    await expect(choose).toHaveText([
      "38,800원 · 주문서 준비",
      "고를 수 없어요",
    ]);
    await expect(choose.nth(1)).toBeDisabled();
    // 옵션을 모르는 판매처와 바로 살 수 없는 판매처는 가격과 링크만 보인다.
    const sellers = card.getByTestId("product-offer-seller");
    await expect(sellers).toHaveCount(3);
    await expect(sellers.nth(2)).toContainText("16,000원");
    await expect(sellers.nth(2)).toContainText("옵션을 읽지 못해");
    await expect(sellers.nth(1)).toContainText("지역에 따라 배송비가");
    await expect(card.getByTestId("product-offer-other")).toContainText(
      "15,000원",
    );

    await card.getByLabel("맛").selectOption("담백");
    await card.getByRole("button", { name: "수량 줄이기" }).click();
    // 가게A: 18900 + 3000, 가게B: 17900 + 0
    await expect(choose).toHaveText([
      "21,900원 · 주문서 준비",
      "17,900원 · 주문서 준비",
    ]);
    await card.getByLabel("맛").selectOption("초코");
    await expect(choose.first()).toHaveText("21,900원 · 주문서 준비");
    await expect(sellers.first()).toContainText(
      "옵션 추가 금액은 주문서에서 확인돼요",
    );
    await expect(choose.nth(1)).toBeDisabled();

    const overflow = await card.evaluate(
      (element) => element.scrollWidth > element.clientWidth,
    );
    expect(overflow).toBe(false);
  });
}

test("판매처 단추는 고른 값만 보내고, 주문을 요청했다고 표시한다", async ({
  page,
}) => {
  await openWith(page, offer());
  const card = page.getByTestId("product-offer-card");
  let sent: unknown = null;
  await page.route(`**/api/product-offers/${OFFER_ID}/choose`, (route) => {
    sent = route.request().postDataJSON();
    return route.fulfill({
      json: offer({
        status: "CHOSEN",
        choice: { store: "가게A", total_krw: 38800, quantity: 2 },
      }),
    });
  });
  await clickAndWaitForResponse(
    page,
    card.getByTestId("product-offer-choose").first(),
    "POST",
    /\/choose$/,
  );
  await expect(card).toContainText(
    "가게A에서 38,800원으로 주문 진행을 요청했어요.",
  );
  expect(sent).toEqual({ seller: 0, options: { 맛: "달콤" }, quantity: 2 });
  await expect(card.getByTestId("product-offer-choose").first()).toBeDisabled();
  await expect(card.getByTestId("product-offer-cancel")).toHaveCount(0);
});

for (const width of [1280, 360]) {
  test(`폭 ${width}px 에서 답변 중 선택을 거절하면 안내와 선택한 금액이 남는다 @both`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height: 900 });
    await openWith(page, offer());
    const card = page.getByTestId("product-offer-card");
    const seller = card.getByTestId("product-offer-choose").first();
    await page.route(`**/api/product-offers/${OFFER_ID}/choose`, (route) =>
      route.fulfill({ status: 409, json: { code: "CONVERSATION_BUSY" } }),
    );
    const refused = page.waitForResponse((response) =>
      new URL(response.url()).pathname.endsWith("/choose"),
    );
    await seller.click();
    expect((await refused).status()).toBe(409);
    await expect(card.getByRole("alert")).toHaveText(
      "답변이 끝나면 다시 눌러 주세요.",
    );
    await expect(card.getByLabel("맛")).toHaveValue("달콤");
    await expect(seller).toHaveText("38,800원 · 주문서 준비");
    await expect(seller).toBeEnabled();
  });
}

test("고를 수 없는 값이라고 서버가 거절하면 안내를 보이고 카드는 열려 있다", async ({
  page,
}) => {
  await openWith(page, offer());
  const card = page.getByTestId("product-offer-card");
  await page.route(`**/api/product-offers/${OFFER_ID}/choose`, (route) =>
    route.fulfill({
      status: 400,
      json: { code: "PRODUCT_OFFER_INVALID_CHOICE", message: "" },
    }),
  );
  const refused = page.waitForResponse((response) =>
    new URL(response.url()).pathname.endsWith("/choose"),
  );
  await card.getByTestId("product-offer-choose").first().click();
  expect((await refused).status()).toBe(400);
  await expect(card.getByRole("alert")).toContainText("다른 값을 골라 주세요");
  await expect(card.getByTestId("product-offer-choose").first()).toBeEnabled();
});

test("취소하면 판매처 단추가 꺼지고 취소했다고 보인다", async ({ page }) => {
  await openWith(page, offer());
  const card = page.getByTestId("product-offer-card");
  let cancels = 0;
  await page.route(`**/api/product-offers/${OFFER_ID}/cancel`, (route) => {
    cancels += 1;
    return route.fulfill({ json: offer({ status: "CANCELLED" }) });
  });
  await clickAndWaitForResponse(
    page,
    card.getByTestId("product-offer-cancel"),
    "POST",
    /\/cancel$/,
  );
  await expect(card).toContainText("취소했어요");
  expect(cancels).toBe(1);
  for (const button of await card.getByTestId("product-offer-choose").all())
    await expect(button).toBeDisabled();
});

for (const width of [1280, 360]) {
  test(`폭 ${width}px 에서 접힌 카드는 판매처 단추를 끄고 새 카드에서 고르라고 안내한다 @both`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height: 900 });
    await openWith(page, offer({ status: "FOLDED" }));
    const card = page.getByTestId("product-offer-card");
    await expect(card).toContainText("새 카드에서 골라 주세요.");
    await expect(card.getByTestId("product-offer-cancel")).toHaveCount(0);
    await expect(card.getByLabel("맛")).toHaveCount(0);
    const choose = card.getByTestId("product-offer-choose");
    await expect(choose).toHaveCount(2);
    for (const button of await choose.all())
      await expect(button).toBeDisabled();
    const overflow = await card.evaluate(
      (element) => element.scrollWidth > element.clientWidth,
    );
    expect(overflow).toBe(false);
  });
}

test("서버 시각으로 수명이 지난 카드는 단추를 끄고 다시 찾아 달라고 안내하며 읽지 못한 사진은 자리를 비운다", async ({
  page,
}) => {
  await openWith(
    page,
    offer({
      expiresAt: "2026-01-01T00:00:00Z",
      snapshot: snapshot({ image_url: "https://127.0.0.1:9/missing.jpg" }),
    }),
  );
  const card = page.getByTestId("product-offer-card");
  await expect(card).toContainText("다시 찾아 달라고 말씀해 주세요");
  await expect(card.getByTestId("product-offer-cancel")).toHaveCount(0);
  await expect(card.getByLabel("맛")).toHaveCount(0);
  for (const button of await card.getByTestId("product-offer-choose").all())
    await expect(button).toBeDisabled();
  await expect(card.getByTestId("product-offer-image")).toHaveCount(0);
});

test("열린 카드는 서버가 정한 수명이 지나는 순간 서버를 부르지 않고 단추를 끈다", async ({
  page,
}) => {
  const start = Date.parse("2026-12-04T00:00:00Z");
  await page.clock.install({ time: start });
  const state = await openWith(
    page,
    offer({ expiresAt: new Date(start + 60_000).toISOString() }),
  );
  const card = page.getByTestId("product-offer-card");
  await expect(card.getByTestId("product-offer-choose").first()).toBeEnabled();
  const reads = state.offerReads;
  await page.clock.runFor(61_000);
  await expect(card).toContainText("다시 찾아 달라고 말씀해 주세요");
  await expect(card.getByTestId("product-offer-cancel")).toHaveCount(0);
  for (const button of await card.getByTestId("product-offer-choose").all())
    await expect(button).toBeDisabled();
  expect(state.offerReads).toBe(reads);
});

test("판매처 단추를 두 번 빨리 눌러도 고르기 요청은 한 번만 간다", async ({
  page,
}) => {
  await openWith(page, offer());
  const card = page.getByTestId("product-offer-card");
  let chooses = 0;
  let release: () => void = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(
    `**/api/product-offers/${OFFER_ID}/choose`,
    async (route) => {
      chooses += 1;
      await held;
      return route.fulfill({
        json: offer({
          status: "CHOSEN",
          choice: { store: "가게A", total_krw: 38800, quantity: 2 },
        }),
      });
    },
  );
  await card.getByTestId("product-offer-choose").first().dblclick();
  await expect.poll(() => chooses).toBe(1);
  release();
  await expect(card).toContainText(
    "가게A에서 38,800원으로 주문 진행을 요청했어요.",
  );
  expect(chooses).toBe(1);
});

test("이미 고르거나 끝난 카드라는 답이면 안내 없이 카드 목록을 다시 읽어 지금 상태를 보인다", async ({
  page,
}) => {
  const state = await openWith(page, offer());
  const card = page.getByTestId("product-offer-card");
  const reads = state.offerReads;
  await page.route(`**/api/product-offers/${OFFER_ID}/choose`, (route) => {
    // 다른 창에서 이미 골랐다.
    state.offers = [
      offer({
        status: "CHOSEN",
        choice: { store: "가게B", total_krw: 35800, quantity: 2 },
      }),
    ];
    return route.fulfill({
      status: 409,
      json: { code: "PRODUCT_OFFER_NOT_OPEN", message: "" },
    });
  });
  await card.getByTestId("product-offer-choose").first().click();
  await expect(card).toContainText(
    "가게B에서 35,800원으로 주문 진행을 요청했어요.",
  );
  expect(state.offerReads).toBeGreaterThan(reads);
  await expect(card.getByRole("alert")).toHaveCount(0);
});

for (const width of [1280, 360]) {
  test(`폭 ${width}px 에서 띄운 답이 화면에 없는 카드는 열려 있을 때만 맨 아래에 남고 고르면 맨 아래에서 빠진다 @both`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height: 900 });
    // 받지 않은 이전 쪽의 답이 띄운 카드다
    const root = 987_654_321;
    await openWith(page, offer({ rootExecutionId: root }));
    const card = page.getByTestId("product-offer-card");
    await page.route(`**/api/product-offers/${OFFER_ID}/choose`, (route) =>
      route.fulfill({
        json: offer({
          status: "CHOSEN",
          rootExecutionId: root,
          choice: { store: "가게A", total_krw: 38800, quantity: 2 },
        }),
      }),
    );
    await clickAndWaitForResponse(
      page,
      card.getByTestId("product-offer-choose").first(),
      "POST",
      /\/choose$/,
    );
    await expect(card).toHaveCount(0);
  });
}
