import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";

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

/**
 * 대화를 만들고 카드 목록과 승인 줄 읽기를 대역한 뒤 연다. 카드 읽기 횟수를 센다. 조건이 다른 카드를 한 대화에 함께 띄우고 `of` 로 제목이 같은
 * 카드를 찾는다. 카드 번호는 제목마다 다르다.
 */
async function openWith(page: Page, cards: Record<string, unknown>[]) {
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
  const state = { offers: cards, offerReads: 0 };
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
  const all = page.getByTestId("product-offer-card");
  await expect(all).toHaveCount(cards.length);
  const of = (title: string) =>
    all.filter({
      has: page.getByRole("heading", { name: title, exact: true }),
    });
  return { state, of };
}

/** 제목과 번호가 다른 카드다. 한 대화에 함께 띄운다. */
function titled(
  index: number,
  title: string,
  overrides: Record<string, unknown> = {},
  shot: Record<string, unknown> = {},
) {
  return offer({
    offerId: `1a2b3c4d-0000-4000-8000-00000000000${index}`,
    snapshot: snapshot({ title, ...shot }),
    ...overrides,
  });
}

/** 고르기를 누르고 그 응답의 상태 코드를 돌려준다. */
async function pressChoose(page: Page, button: Locator): Promise<number> {
  const answered = page.waitForResponse((response) =>
    new URL(response.url()).pathname.endsWith("/choose"),
  );
  await button.click();
  return (await answered).status();
}

/** 카드의 판매처 단추가 모두 꺼졌고 취소 단추가 없다. */
async function expectClosed(card: Locator) {
  const choose = card.getByTestId("product-offer-choose");
  await expect(choose).toHaveCount(2);
  for (const button of await choose.all()) await expect(button).toBeDisabled();
  await expect(card.getByTestId("product-offer-cancel")).toHaveCount(0);
}

async function overflows(card: Locator) {
  return card.evaluate((element) => element.scrollWidth > element.clientWidth);
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("열린 카드는 판매처마다 예상 합계를 보이고 고르는 값에 따라 바뀌며, 접힌 카드는 고를 수 없고, 띄운 답이 화면에 없는 카드는 고르면 빠진다 @both", async ({
  page,
}, testInfo) => {
  await page.setViewportSize({
    width: testInfo.project.name === "mobile" ? 360 : 1280,
    height: 900,
  });
  // 받지 않은 이전 쪽의 답이 띄운 카드다
  const root = 987_654_321;
  const orphan = titled(3, "합성 이전 쪽 카드", { rootExecutionId: root });
  const { of } = await openWith(page, [
    offer(),
    titled(2, "합성 접힌 카드", { status: "FOLDED" }),
    orphan,
  ]);
  const card = of("합성 두유 24팩");
  const choose = card.getByTestId("product-offer-choose");

  await test.step("미리 고른 값으로 판매처마다 예상 합계를 보인다", async () => {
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
  });

  await test.step("답변 중이라 선택을 거절하면 안내하고 선택한 값과 금액을 남긴다", async () => {
    await page.route(`**/api/product-offers/${OFFER_ID}/choose`, (route) =>
      route.fulfill({ status: 409, json: { code: "CONVERSATION_BUSY" } }),
    );
    expect(await pressChoose(page, choose.first())).toBe(409);
    await expect(card.getByRole("alert")).toHaveText(
      "답변이 끝나면 다시 눌러 주세요.",
    );
    await expect(card.getByLabel("맛")).toHaveValue("달콤");
    await expect(choose.first()).toHaveText("38,800원 · 주문서 준비");
    await expect(choose.first()).toBeEnabled();
  });

  await test.step("옵션과 수량을 바꾸면 금액이 바뀌고 카드가 넘치지 않는다", async () => {
    await card.getByLabel("맛").selectOption("담백");
    await card.getByRole("button", { name: "수량 줄이기" }).click();
    // 가게A: 18900 + 3000, 가게B: 17900 + 0
    await expect(choose).toHaveText([
      "21,900원 · 주문서 준비",
      "17,900원 · 주문서 준비",
    ]);
    await card.getByLabel("맛").selectOption("초코");
    await expect(choose.first()).toHaveText("21,900원 · 주문서 준비");
    await expect(
      card.getByTestId("product-offer-seller").first(),
    ).toContainText("옵션 추가 금액은 주문서에서 확인돼요");
    await expect(choose.nth(1)).toBeDisabled();
    expect(await overflows(card)).toBe(false);
  });

  await test.step("접힌 카드는 판매처 단추를 끄고 새 카드에서 고르라고 안내한다", async () => {
    const folded = of("합성 접힌 카드");
    await expect(folded).toContainText("새 카드에서 골라 주세요.");
    await expect(folded.getByLabel("맛")).toHaveCount(0);
    await expectClosed(folded);
    expect(await overflows(folded)).toBe(false);
  });

  await test.step("띄운 답이 화면에 없는 카드는 고르면 맨 아래에서 빠진다", async () => {
    const loose = of("합성 이전 쪽 카드");
    await page.route(
      `**/api/product-offers/${orphan.offerId}/choose`,
      (route) =>
        route.fulfill({
          json: {
            ...orphan,
            status: "CHOSEN",
            choice: { store: "가게A", total_krw: 38800, quantity: 2 },
          },
        }),
    );
    expect(
      await pressChoose(
        page,
        loose.getByTestId("product-offer-choose").first(),
      ),
    ).toBe(200);
    await expect(loose).toHaveCount(0);
    await expect(card).toBeVisible();
  });
});

test("판매처 단추는 고른 값만 한 번 보내고, 고를 수 없는 값이라는 거절에는 카드를 열어 두며, 받아들이면 주문을 요청했다고 표시한다", async ({
  page,
}) => {
  const { of } = await openWith(page, [offer()]);
  const card = of("합성 두유 24팩");
  const choose = card.getByTestId("product-offer-choose").first();

  await test.step("고를 수 없는 값이라고 거절하면 안내를 보이고 카드는 열려 있다", async () => {
    await page.route(`**/api/product-offers/${OFFER_ID}/choose`, (route) =>
      route.fulfill({
        status: 400,
        json: { code: "PRODUCT_OFFER_INVALID_CHOICE", message: "" },
      }),
    );
    expect(await pressChoose(page, choose)).toBe(400);
    await expect(card.getByRole("alert")).toContainText(
      "다른 값을 골라 주세요",
    );
    await expect(choose).toBeEnabled();
  });

  await test.step("두 번 빨리 눌러도 고른 값을 한 번만 보낸다", async () => {
    const sent: unknown[] = [];
    let release: () => void = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route(
      `**/api/product-offers/${OFFER_ID}/choose`,
      async (route) => {
        sent.push(route.request().postDataJSON());
        await held;
        return route.fulfill({
          json: offer({
            status: "CHOSEN",
            choice: { store: "가게A", total_krw: 38800, quantity: 2 },
          }),
        });
      },
    );
    await choose.dblclick();
    await expect.poll(() => sent.length).toBe(1);
    release();
    await expect(card).toContainText(
      "가게A에서 38,800원으로 주문 진행을 요청했어요.",
    );
    expect(sent).toEqual([{ seller: 0, options: { 맛: "달콤" }, quantity: 2 }]);
    await expectClosed(card);
  });
});

test("취소했거나 수명이 지난 카드는 단추를 끄고 까닭을 보이며, 다른 창에서 이미 고른 카드는 목록을 다시 읽어 지금 상태를 보인다", async ({
  page,
}) => {
  const start = Date.parse("2026-12-04T00:00:00Z");
  await page.clock.install({ time: start });
  const cancelled = titled(2, "합성 취소할 카드");
  const elsewhere = titled(3, "합성 이미 고른 카드");
  const { state, of } = await openWith(page, [
    titled(4, "합성 곧 끝날 카드", {
      expiresAt: new Date(start + 60_000).toISOString(),
    }),
    titled(
      5,
      "합성 끝난 카드",
      { expiresAt: "2026-01-01T00:00:00Z" },
      { image_url: "https://127.0.0.1:9/missing.jpg" },
    ),
    cancelled,
    elsewhere,
  ]);

  await test.step("이미 수명이 지난 카드는 다시 찾아 달라고 안내하고, 읽지 못한 사진은 자리를 비운다", async () => {
    const card = of("합성 끝난 카드");
    await expect(card).toContainText("다시 찾아 달라고 말씀해 주세요");
    await expect(card.getByLabel("맛")).toHaveCount(0);
    await expectClosed(card);
    await expect(card.getByTestId("product-offer-image")).toHaveCount(0);
  });

  await test.step("열린 카드는 수명이 지나는 순간 서버를 부르지 않고 단추를 끈다", async () => {
    const card = of("합성 곧 끝날 카드");
    await expect(
      card.getByTestId("product-offer-choose").first(),
    ).toBeEnabled();
    const reads = state.offerReads;
    await page.clock.runFor(61_000);
    await expect(card).toContainText("다시 찾아 달라고 말씀해 주세요");
    await expectClosed(card);
    expect(state.offerReads).toBe(reads);
  });

  await test.step("취소하면 판매처 단추가 꺼지고 취소했다고 보인다", async () => {
    const card = of("합성 취소할 카드");
    let cancels = 0;
    await page.route(
      `**/api/product-offers/${cancelled.offerId}/cancel`,
      (route) => {
        cancels += 1;
        return route.fulfill({ json: { ...cancelled, status: "CANCELLED" } });
      },
    );
    await clickAndWaitForResponse(
      page,
      card.getByTestId("product-offer-cancel"),
      "POST",
      /\/cancel$/,
    );
    await expect(card).toContainText("취소했어요");
    expect(cancels).toBe(1);
    await expectClosed(card);
  });

  await test.step("이미 고른 카드라는 답이면 안내 없이 목록을 다시 읽는다", async () => {
    const card = of("합성 이미 고른 카드");
    const reads = state.offerReads;
    await page.route(
      `**/api/product-offers/${elsewhere.offerId}/choose`,
      (route) => {
        // 다른 창에서 이미 골랐다.
        state.offers = [
          {
            ...elsewhere,
            status: "CHOSEN",
            choice: { store: "가게B", total_krw: 35800, quantity: 2 },
          },
        ];
        return route.fulfill({
          status: 409,
          json: { code: "PRODUCT_OFFER_NOT_OPEN", message: "" },
        });
      },
    );
    await card.getByTestId("product-offer-choose").first().click();
    await expect(card).toContainText(
      "가게B에서 35,800원으로 주문 진행을 요청했어요.",
    );
    expect(state.offerReads).toBeGreaterThan(reads);
    await expect(card.getByRole("alert")).toHaveCount(0);
  });
});
