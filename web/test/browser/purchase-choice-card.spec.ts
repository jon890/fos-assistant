import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";
import {
  LARGE_TEXT_WAYS,
  largeTextProblems,
  type LargeTextWay,
} from "./large-text.ts";
import { touchProblems } from "./touch-targets.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 맡긴 구매의 마지막 선택 카드(docs/features/connectors/purchase-flow/design.md 의 「선택과 미리 읽기」). 카드 목록과 미리 읽기,
 * 마지막 선택, 금액 확인은 대역하고 대화는 실제로 만든다. 상품 이름과 금액, 카드는 합성이다.
 */

const OFFER_ID = "2b3c4d5e-0000-4000-8000-000000000001";
const OLD_ID = "2b3c4d5e-0000-4000-8000-000000000002";
const CARD_A = "2b3c4d5e-0000-4000-8000-0000000000a1";
const CARD_B = "2b3c4d5e-0000-4000-8000-0000000000b2";
const FAR = "2099-01-01T00:00:00Z";
const PHOTO =
  "https://images.example/mug-white.jpg?w=10" as const satisfies string;

const mug = {
  id: "mug",
  title: "합성 머그컵",
  store: "가게A",
  url: "https://shop.example/a/mug",
  compareUrl: "https://search.shopping.example/catalog/mug",
  priceKrw: 15900,
  shippingKrw: 3000,
  lastPriceKrw: 17000,
  lastPaidAt: "2026.11.20",
  arrival: "내일 도착 예정",
  available: true,
  options: [
    {
      id: "white",
      group: "색상",
      label: "흰색",
      imageUrl: PHOTO,
      extraKrw: 0,
      soldOut: false,
    },
    {
      id: "black",
      group: "색상",
      label: "검정",
      extraKrw: 500,
      soldOut: false,
    },
    { id: "red", group: "색상", label: "빨강", extraKrw: 0, soldOut: true },
  ],
};
const cup = {
  id: "cup",
  title: "합성 유리컵",
  store: "가게B",
  url: "https://shop.example/b/cup",
  priceKrw: 9900,
  shippingKrw: 0,
  available: true,
  options: [],
};
const pricey = {
  id: "pricey",
  title: "합성 도자기컵",
  store: "가게C",
  url: "https://shop.example/c/pricey",
  priceKrw: 18000,
  shippingKrw: 3000,
  available: true,
  options: [],
};
const elsewhere = {
  id: "elsewhere",
  title: "합성 텀블러",
  store: "가게D",
  url: "https://shop.example/d/tumbler",
  priceKrw: 12000,
  available: false,
  options: [],
};

const conditions = {
  shippingKrw: 3000,
  discountKrw: 0,
  destination: "집",
  pointsSupported: true,
  balanceKrw: 5000,
  usableKrw: 5000,
  cardsSupported: true,
  cards: [
    { id: CARD_A, label: "합성카드 •••• 1234" },
    { id: CARD_B, label: "다른카드 •••• 5678" },
  ],
  ready: true,
};

/** 조합을 따로 주지 않은 조건은 카드와 포인트에 상관없이 주문 합계가 같은 것으로 읽은 카드다 */
function withCombinations(last: Record<string, unknown>) {
  const terms = last.conditions as Record<string, unknown> | undefined;
  if (!terms || "combinations" in terms) return last;
  const read = {
    discountKrw: terms.discountKrw,
    orderTotalKrw: last.orderTotalKrw,
  };
  return {
    ...last,
    conditions: { ...terms, combinations: [{ pointsKrw: 0, ...read }, read] },
  };
}

function choice(overrides: Record<string, unknown> = {}) {
  return withCombinations({
    stage: "CANDIDATES",
    revision: 1,
    expiresAt: FAR,
    intent: "BUY",
    candidates: [mug, cup, pricey, elsewhere],
    quantity: 1,
    budgetKrw: 20000,
    optionIds: [],
    loading: false,
    pointsKrw: 0,
    canPreview: true,
    canCommit: false,
    canConfirmPrice: false,
    canCancel: true,
    canRetry: false,
    // 서버는 맡긴 카드에만 이 표시를 보낸다. 닫힌 카드는 맡겼는지를 테스트마다 정한다.
    ...(["CHOSEN", "PRICE", "DECLINED"].includes(String(overrides.stage))
      ? { committed: true }
      : {}),
    ...overrides,
  });
}

/** 흰색 머그컵 한 개의 조건을 읽은 카드다. 합계 18,900원 */
const ready = (overrides: Record<string, unknown> = {}) =>
  choice({
    stage: "READY",
    revision: 4,
    candidateId: "mug",
    optionIds: ["white"],
    conditions,
    orderTotalKrw: 18900,
    chargeKrw: 18900,
    canCommit: true,
    ...overrides,
  });

function offer(
  last: Record<string, unknown>,
  overrides: Record<string, unknown> = {},
) {
  return {
    offerId: OFFER_ID,
    status: "OPEN",
    expiresAt: FAR,
    rootExecutionId: null,
    snapshot: { title: "합성 머그컵" },
    choice: null,
    actionId: null,
    purchaseApproval: null,
    lastChoice: last,
    ...overrides,
  };
}

/** 상품 사진은 합성 주소라 작은 그림으로 대역한다. 대역하지 않으면 읽기에 실패한 때부터 사진 칸이 사라져 배치가 바뀐다 */
const servePhotos = (page: Page) =>
  page.route("https://images.example/**", (route) =>
    route.fulfill({
      contentType: "image/png",
      body: Buffer.from(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==",
        "base64",
      ),
    }),
  );

/** 대화를 만들고 카드 목록과 승인 줄 읽기를 대역한 뒤 연다 */
async function openWith(page: Page, cards: Record<string, unknown>[]) {
  const created = await page.request.post("/api/chat", {
    data: { text: `구매 선택 ${Date.now()}`, agentCode: "browser" },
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
  const state = { offers: cards, reads: 0 };
  await page.route(
    `**/api/chat/conversations/${conversationId}/product-offers`,
    (route) => {
      state.reads += 1;
      return route.fulfill({ json: state.offers });
    },
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) => route.fulfill({ json: [] }),
  );
  await page.goto(`/chat/${conversationId}`);
  return state;
}

/**
 * 조건이 다른 카드를 한 대화에서 차례로 확인한다. 앞 조건과 카드 목록이 다르면 목록만 바꾸고 다시 연다.
 * `name` 은 실패했을 때 어느 조건인지 알리는 단계 이름이다.
 */
async function checkEach(
  page: Page,
  cases: {
    name: string;
    offers: Record<string, unknown>[];
    check: (card: Locator) => Promise<void>;
  }[],
) {
  const state = await openWith(page, cases[0].offers);
  for (const { name, offers, check } of cases)
    await test.step(name, async () => {
      if (state.offers !== offers) {
        state.offers = offers;
        await page.reload();
      }
      const card = page.getByTestId("purchase-choice-card");
      await expect(card).toBeVisible();
      await check(card);
    });
}

/** 그 경로로 받은 본문을 모으고 정한 카드를 돌려준다 */
async function answer(page: Page, path: string, reply: () => unknown) {
  const sent: unknown[] = [];
  await page.route(`**/api/product-offers/${OFFER_ID}/${path}`, (route) => {
    sent.push(route.request().postDataJSON());
    return route.fulfill({ json: reply() });
  });
  return sent;
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("후보를 고르는 단계의 카드는 살 수 있는 후보만 고르게 하고 값과 근거를 보인다 @both", async ({
  page,
}) => {
  const unknown = {
    id: "unknown",
    group: "색상",
    label: "회색",
    soldOut: false,
  };
  const uncertain = { ...mug, id: "uncertain", options: [unknown] };
  const mixed = { ...mug, options: [mug.options[0], unknown] };
  const candidates = [uncertain, mixed, cup];
  await checkEach(page, [
    {
      name: "후보마다 배송비를 더한 합계와 지난 구매가, 비교 링크를 보이고 예산을 넘거나 바로 살 수 없는 후보는 고를 수 없다",
      offers: [offer(choice())],
      check: async (card) => {
        await expect(card).toContainText("후보를 골라 주세요");
        const rows = card.getByTestId("purchase-choice-candidate");
        await expect(rows).toHaveCount(2);
        await expect(rows.nth(0)).toContainText("18,900원");
        await expect(rows.nth(0)).toContainText("배송비 3,000원 포함");
        await rows.nth(0).getByText("자세히", { exact: true }).click();
        await expect(
          rows.nth(0).getByTestId("purchase-choice-last"),
        ).toHaveText("지난 구매 17,000원 (2026.11.20)");
        await expect(
          rows.nth(0).getByRole("link", { name: "가격비교 보기" }),
        ).toHaveAttribute("href", mug.compareUrl);
        await expect(card.getByTestId("purchase-choice-pick")).toHaveText([
          "고르기",
          "고르기",
        ]);
        await card.getByText("고를 수 없는 후보 2개 보기").click();
        const unavailable = card.getByTestId("purchase-choice-unavailable");
        await expect(unavailable.nth(0)).toContainText(
          "예산 20,000원을 넘어요",
        );
        await expect(unavailable.nth(1)).toContainText("바로 살 수 없어요");
        await expect(
          unavailable.nth(1).getByRole("link", { name: /가게D/ }),
        ).toBeVisible();
        // 고르기 전에는 결제 단추가 없다.
        await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
        const overflow = await card.evaluate(
          (element) => element.scrollWidth > element.clientWidth,
        );
        expect(overflow).toBe(false);
      },
    },
    {
      name: "비서 추천은 후보와 옵션에 근거를 표시하고 다른 후보도 고를 수 있다",
      offers: [
        offer(
          choice({
            recommendation: {
              candidateId: "mug",
              optionIds: ["white"],
              reason: "배송비 포함 가격과 품질을 비교해 추천",
            },
          }),
        ),
      ],
      check: async (card) => {
        const rows = card.getByTestId("purchase-choice-candidate");
        const recommended = rows
          .nth(0)
          .getByTestId("purchase-choice-recommendation");
        await expect(
          rows.nth(0).getByTestId("purchase-choice-recommended"),
        ).toHaveText("추천");
        await expect(recommended).toContainText("흰색");
        await expect(recommended).toContainText(
          "배송비 포함 가격과 품질을 비교해 추천",
        );
        await expect(card.getByRole("button", { name: "고르기" })).toHaveCount(
          1,
        );
        await card.getByText("다른 후보 1개 보기").click();
        await expect(
          rows.nth(1).getByTestId("purchase-choice-pick"),
        ).toBeEnabled();
        await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
        await expect(rows.nth(0)).not.toHaveAttribute("data-selected", "true");
      },
    },
    {
      name: "연결하지 않은 비교와 연결된 제외 까닭은 고를 수 없는 후보에 함께 보인다",
      offers: [
        offer(
          choice({
            comparisons: [
              { title: "합성 비교 상품", expectedTotalKrw: 20900 },
              {
                title: pricey.title,
                candidateId: pricey.id,
                excludedReason: "예산에 맞는 구성이 없어요",
              },
            ],
          }),
        ),
      ],
      check: async (card) => {
        await expect(card.getByText("합성 비교 상품")).toBeHidden();
        await card.getByText("고를 수 없는 후보 3개 보기").click();
        const unavailable = card.getByTestId("purchase-choice-unavailable");
        await expect(unavailable.getByText("합성 비교 상품")).toBeVisible();
        await expect(
          unavailable.getByText("예산에 맞는 구성이 없어요"),
        ).toBeVisible();
        await expect(
          unavailable.getByRole("button", { name: "고르기" }),
        ).toHaveCount(0);
        await expect(card.getByTestId("purchase-choice-pick")).toHaveCount(2);
        await expect(card.getByTestId("purchase-choice-reward")).toHaveCount(0);
      },
    },
    {
      name: "추가 금액을 모르는 유일 옵션의 후보와 미확인 옵션은 선택할 수 없다",
      offers: [offer(choice({ candidates }))],
      check: async (card) => {
        const rows = card.getByTestId("purchase-choice-candidate");
        await card.getByText("고를 수 없는 후보 1개 보기").click();
        const unavailable = card.getByTestId("purchase-choice-unavailable");
        await expect(unavailable).toContainText(
          "추가 금액을 확인한 옵션이 없어요",
        );
        await expect(
          unavailable.getByTestId("purchase-choice-pick"),
        ).toHaveCount(0);
        await expect(
          rows.nth(1).getByTestId("purchase-choice-pick"),
        ).toBeEnabled();
        await answer(page, "preview", () =>
          offer(
            choice({
              candidates,
              stage: "OPTIONS",
              revision: 2,
              candidateId: "mug",
            }),
          ),
        );
        await clickAndWaitForResponse(
          page,
          rows.nth(0).getByTestId("purchase-choice-pick"),
          "POST",
          /\/preview$/,
        );
        const tiles = card.getByTestId("purchase-choice-option");
        await expect(tiles.nth(1)).toContainText("추가 금액 모름");
        await expect(tiles.nth(1)).toBeDisabled();
        await tiles.nth(0).click();
        await expect(
          card.getByTestId("purchase-choice-options-done"),
        ).toBeEnabled();
        expect(
          await touchProblems(page, '[data-testid="purchase-choice-card"]'),
        ).toEqual([]);
      },
    },
  ]);
});

test("옵션이 있는 후보를 고르면 옵션 사진과 추가 금액, 품절을 보이고 고른 옵션과 수량으로 조건 읽기를 청한다", async ({
  page,
}) => {
  await servePhotos(page);
  await openWith(page, [offer(choice())]);
  const card = page.getByTestId("purchase-choice-card");
  let stage: Record<string, unknown> = choice({
    stage: "OPTIONS",
    revision: 2,
    candidateId: "mug",
  });
  const sent = await answer(page, "preview", () => offer(stage));
  await clickAndWaitForResponse(
    page,
    card.getByTestId("purchase-choice-pick").first(),
    "POST",
    /\/preview$/,
  );
  expect(sent[0]).toEqual({
    revision: 1,
    candidateId: "mug",
    optionIds: [],
    quantity: 1,
    pointsKrw: 0,
  });
  await expect(card).toContainText("옵션을 골라 주세요");
  const tiles = card.getByTestId("purchase-choice-option");
  await expect(tiles).toHaveCount(3);
  await expect(tiles.nth(0).getByTestId("product-offer-image")).toHaveAttribute(
    "src",
    PHOTO,
  );
  await expect(tiles.nth(1)).toContainText("+500원");
  await expect(tiles.nth(1).getByTestId("product-offer-image")).toHaveCount(0);
  await expect(tiles.nth(2)).toContainText("품절");
  await expect(tiles.nth(2)).toBeDisabled();
  await expect(
    card.getByRole("link", { name: "상품 화면에서 사진 보기", exact: true }),
  ).toBeVisible();
  const done = card.getByTestId("purchase-choice-options-done");
  await expect(done).toBeDisabled();
  await expect(card.getByTestId("purchase-choice-options-missing")).toHaveText(
    "색상을 골라 주세요",
  );

  await tiles.nth(0).click();
  await expect(tiles.nth(0)).toHaveAttribute("aria-pressed", "true");
  await expect(card.getByTestId("purchase-choice-options-missing")).toHaveCount(
    0,
  );
  await card.getByRole("button", { name: "수량 늘리기" }).click();
  stage = choice({
    stage: "READING",
    revision: 3,
    candidateId: "mug",
    optionIds: ["white"],
    quantity: 2,
    loading: true,
    canPreview: false,
  });
  await clickAndWaitForResponse(page, done, "POST", /\/preview$/);
  expect(sent[1]).toEqual({
    revision: 2,
    candidateId: "mug",
    optionIds: ["white"],
    quantity: 2,
    pointsKrw: 0,
  });
  await expect(card).toContainText("결제 조건을 읽고 있어요");
  await expect(card).not.toContainText("주문하거나 결제하지 않아요");
  await expect(card.getByTestId("purchase-choice-chosen-options")).toHaveText(
    "색상 흰색",
  );
});

test(`포인트 일부와 카드를 고르면 단추가 청구액을 적고 누르면 한 번만 맡긴다 @both`, async ({
  page,
}) => {
  await openWith(page, [offer(ready())]);
  const card = page.getByTestId("purchase-choice-card");
  await expect(card).toContainText("결제 조건을 정해 주세요");
  await expect(card.getByTestId("purchase-choice-terms")).toContainText("집");
  await expect(card.getByTestId("purchase-choice-order-total")).toHaveText(
    "18,900원",
  );
  // 추가 인증 없이 결제될 수 있음을 단추 바로 위에 알린다(스펙 REQ4).
  await expect(card.getByTestId("purchase-choice-notice")).toContainText(
    "추가 인증 없이 바로 결제될 수 있어요",
  );
  const commit = card.getByTestId("purchase-choice-commit");
  await expect(commit).toHaveText("18,900원 구매 진행");
  await expect(commit).toBeDisabled();
  await expect(card.getByTestId("purchase-choice-blocked")).toHaveText(
    "결제할 카드를 골라 주세요.",
  );

  await card.getByTestId("purchase-choice-points").fill("2000");
  await expect(card.getByTestId("purchase-choice-charge")).toHaveText(
    "16,900원",
  );
  await card.getByLabel("합성카드 •••• 1234").check();
  await expect(commit).toHaveText("16,900원 구매 진행");
  await expect(commit).toBeEnabled();

  let hold: () => void = () => {};
  const held = new Promise<void>((resolve) => {
    hold = resolve;
  });
  const sent: unknown[] = [];
  await page.route(
    `**/api/product-offers/${OFFER_ID}/commit-choice`,
    async (route) => {
      sent.push(route.request().postDataJSON());
      await held;
      return route.fulfill({
        json: offer(
          ready({
            stage: "CHOSEN",
            revision: 5,
            pointsKrw: 2000,
            cardId: CARD_A,
            chargeKrw: 16900,
            canCommit: false,
            canPreview: false,
          }),
          { status: "CHOSEN" },
        ),
      });
    },
  );
  await commit.click();
  // 응답 전 두 번째 누름은 보내지 않는다.
  await commit.click({ force: true }).catch(() => {});
  hold();
  await expect(card).toContainText("16,900원 구매를 맡겼어요");
  expect(sent).toEqual([
    {
      revision: 4,
      candidateId: "mug",
      optionIds: ["white"],
      quantity: 1,
      pointsKrw: 2000,
      cardId: CARD_A,
      intent: "BUY",
    },
  ]);
  await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
});

test("포인트를 전액 쓰면 청구액은 0원이고 카드를 고르지 않고 맡긴다", async ({
  page,
}) => {
  const rich = { ...conditions, balanceKrw: 50000, usableKrw: 50000 };
  await openWith(page, [offer(ready({ conditions: rich }))]);
  const card = page.getByTestId("purchase-choice-card");
  await card.getByTestId("purchase-choice-points-all").click();
  await expect(card.getByTestId("purchase-choice-points")).toHaveValue("18900");
  await expect(card.getByTestId("purchase-choice-charge")).toHaveText("0원");
  await expect(card.getByTestId("purchase-choice-commit")).toHaveText(
    "포인트 18,900원으로 구매 진행",
  );
  await expect(card.getByTestId("purchase-choice-card-option")).toHaveCount(0);
  const sent = await answer(page, "commit-choice", () =>
    offer(
      ready({
        stage: "CHOSEN",
        conditions: rich,
        pointsKrw: 18900,
        chargeKrw: 0,
      }),
      {
        status: "CHOSEN",
      },
    ),
  );
  await clickAndWaitForResponse(
    page,
    card.getByTestId("purchase-choice-commit"),
    "POST",
    /\/commit-choice$/,
  );
  expect(sent[0]).toEqual({
    revision: 4,
    candidateId: "mug",
    optionIds: ["white"],
    quantity: 1,
    pointsKrw: 18900,
    intent: "BUY",
  });
});

test("카드 할인과 포인트가 겹치지 않으면 까닭과 다른 조합을 보이고, 읽지 않은 카드는 금액 없이 막은 채 합계 읽기를 청한다 @both", async ({
  page,
}) => {
  const why = "카드 할인은 포인트와 함께 쓸 수 없어요";
  const combo = {
    ...conditions,
    shippingKrw: 0,
    balanceKrw: 3200,
    usableKrw: 3200,
    combinations: [
      {
        cardId: CARD_A,
        pointsKrw: 0,
        discountKrw: 2000,
        orderTotalKrw: 18000,
      },
      { cardId: CARD_A, unavailableReason: why },
      {
        cardId: CARD_B,
        pointsKrw: 3200,
        discountKrw: 0,
        orderTotalKrw: 20000,
      },
    ],
  };
  await openWith(page, [
    offer(
      ready({
        conditions: combo,
        cardId: CARD_A,
        orderTotalKrw: 20000,
        chargeKrw: 18000,
      }),
    ),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  const total = card.getByTestId("purchase-choice-order-total");
  const commit = card.getByTestId("purchase-choice-commit");
  await expect(card.getByTestId("purchase-choice-discount")).toContainText(
    "-2,000원",
  );
  await expect(total).toHaveText("18,000원");
  await expect(card.getByTestId("purchase-choice-points")).toHaveCount(0);
  const blocked = card.getByTestId("purchase-choice-points-blocked");
  await expect(blocked).toContainText(why);
  await expect(blocked).toContainText(
    "다른카드 •••• 5678: 포인트 3,200원을 쓰면 주문 합계 20,000원, 카드 청구 16,800원",
  );
  await expect(commit).toHaveText("18,000원 구매 진행");
  await expect(card).not.toContainText("14,800원");

  await card.getByLabel("다른카드 •••• 5678").check();
  await expect(total).toHaveText("아직 확인하지 못했어요.");
  await expect(card.getByTestId("purchase-choice-charge")).toHaveCount(0);
  await expect(card.getByTestId("purchase-choice-discount")).toHaveCount(0);
  await expect(commit).toBeDisabled();
  let asked: unknown;
  await page.route(
    `**/api/product-offers/${OFFER_ID}/preview`,
    async (route) => {
      asked = route.request().postDataJSON();
      await route.fulfill({
        json: offer(
          choice({
            stage: "READING",
            revision: 5,
            candidateId: "mug",
            optionIds: ["white"],
            loading: true,
          }),
        ),
      });
    },
  );
  await clickAndWaitForResponse(
    page,
    card.getByTestId("purchase-choice-read-total"),
    "POST",
    /\/preview$/,
  );
  expect(asked).toEqual({
    revision: 4,
    candidateId: "mug",
    optionIds: ["white"],
    quantity: 1,
    pointsKrw: 0,
    cardId: CARD_B,
  });
  await expect(card).toContainText("결제 조건을 읽고 있어요");
});

test("카드 할인 뒤 합계보다 큰 포인트를 넣으면 쓸 수 있는 한도를 알리고 합계 읽기를 두지 않는다", async ({
  page,
}) => {
  await openWith(page, [
    offer(
      ready({
        conditions: {
          ...conditions,
          shippingKrw: 0,
          balanceKrw: 30000,
          usableKrw: 30000,
          combinations: [
            {
              cardId: CARD_A,
              pointsKrw: 0,
              discountKrw: 2000,
              orderTotalKrw: 18000,
            },
            { cardId: CARD_A, discountKrw: 2000, orderTotalKrw: 18000 },
          ],
        },
        cardId: CARD_A,
        orderTotalKrw: 20000,
        chargeKrw: 18000,
      }),
    ),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  await card.getByTestId("purchase-choice-points").fill("19000");
  await expect(card.getByTestId("purchase-choice-blocked")).toHaveText(
    "이 카드로는 포인트를 18,000원보다 적게 쓸 수 있어요.",
  );
  await expect(card.getByTestId("purchase-choice-order-total")).toHaveText(
    "포인트가 이 조합의 합계보다 많아요.",
  );
  await expect(card.getByTestId("purchase-choice-read-total")).toHaveCount(0);
  // 전액은 카드 없는 다른 조합이라 아직 읽지 않았다. 합계 읽기로 이어 갈 수 있다.
  await card.getByTestId("purchase-choice-points-all").click();
  await expect(card.getByTestId("purchase-choice-read-total")).toBeVisible();
  await expect(card.getByTestId("purchase-choice-order-total")).toHaveText(
    "아직 확인하지 못했어요.",
  );
  await card.getByTestId("purchase-choice-points").fill("17000");
  await expect(card.getByTestId("purchase-choice-commit")).toHaveText(
    "1,000원 구매 진행",
  );
});

test("고른 포인트 금액만 카드와 함께 쓸 수 없으면 입력을 남긴 채 까닭과 가능한 조합을 보이고 구매를 막는다 @both", async ({
  page,
}) => {
  const why = "3,200원은 카드 할인과 함께 쓸 수 없어요";
  await openWith(page, [
    offer(
      ready({
        conditions: {
          ...conditions,
          shippingKrw: 0,
          balanceKrw: 3200,
          usableKrw: 3200,
          combinations: [
            {
              cardId: CARD_A,
              pointsKrw: 0,
              discountKrw: 2000,
              orderTotalKrw: 18000,
            },
            { cardId: CARD_A, pointsKrw: 3200, unavailableReason: why },
            {
              cardId: CARD_B,
              pointsKrw: 3200,
              discountKrw: 0,
              orderTotalKrw: 20000,
            },
          ],
        },
        cardId: CARD_A,
        orderTotalKrw: 20000,
        chargeKrw: 18000,
      }),
    ),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  await card.getByTestId("purchase-choice-points-all").click();
  await expect(card.getByTestId("purchase-choice-points")).toHaveValue("3200");
  const conflict = card.getByTestId("purchase-choice-conflict");
  await expect(conflict).toContainText(why);
  await expect(conflict).toContainText(
    "포인트를 쓰지 않으면 주문 합계 18,000원, 카드 청구 18,000원",
  );
  await expect(conflict).toContainText(
    "다른카드 •••• 5678: 포인트 3,200원을 쓰면 주문 합계 20,000원, 카드 청구 16,800원",
  );
  await expect(card.getByTestId("purchase-choice-order-total")).toHaveText(
    "이 조합으로는 결제할 수 없어요.",
  );
  await expect(card.getByTestId("purchase-choice-read-total")).toHaveCount(0);
  await expect(card.getByTestId("purchase-choice-commit")).toBeDisabled();

  await card.getByLabel("다른카드 •••• 5678").check();
  await expect(conflict).toHaveCount(0);
  await expect(card.getByTestId("purchase-choice-commit")).toHaveText(
    "16,800원 구매 진행",
  );
});

test("승인한 금액보다 오르면 전후 금액을 보이고 확인을 받아 보낸다 @both", async ({
  page,
}) => {
  const change = {
    previousTotalKrw: 18900,
    previousChargeKrw: 18900,
    orderTotalKrw: 19400,
    chargeKrw: 19400,
  };
  await openWith(page, [
    offer(
      ready({
        stage: "PRICE",
        revision: 6,
        change,
        canCommit: false,
        canConfirmPrice: true,
        canPreview: false,
      }),
      { status: "CHOSEN" },
    ),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  await expect(card).toContainText("바뀐 금액을 확인해 주세요");
  await expect(card).toContainText(
    "금액이 올랐어요. 이 금액으로 결제할지 골라 주세요.",
  );
  await expect(card).not.toContainText("인증 없이");
  await expect(card.getByTestId("purchase-choice-summary")).toContainText(
    "주문 합계 18,900원 → 19,400원, 카드 청구 18,900원 → 19,400원",
  );
  await expect(card).toContainText(
    "금액이 올랐어요. 이 금액으로 결제할지 골라 주세요.",
  );
  await expect(card).not.toContainText("인증 없이 바로 결제되는");
  await expect(card.getByTestId("purchase-choice-price-accept")).toHaveText(
    "19,400원으로 결제",
  );
  await expect(card.getByTestId("purchase-choice-repick-options")).toHaveCount(
    0,
  );
  const sent = await answer(page, "confirm-price", () =>
    offer(ready({ stage: "CHOSEN", revision: 7, change, canCommit: false }), {
      status: "CHOSEN",
    }),
  );
  await clickAndWaitForResponse(
    page,
    card.getByTestId("purchase-choice-price-accept"),
    "POST",
    /\/confirm-price$/,
  );
  expect(sent).toEqual([{ revision: 6, accept: true }]);
  await expect(card).toContainText("구매를 맡겼어요");
});

test("맡긴 뒤 금액이 바뀐 카드는 전후 금액을 보인다", async ({ page }) => {
  const change = {
    previousTotalKrw: 18900,
    previousChargeKrw: 18900,
    orderTotalKrw: 18400,
    chargeKrw: 18400,
  };
  // 금액이 내린 결제는 서버가 변경만 기록하고 제출해 카드를 닫는다(`CLOSED`, `actionId`).
  const closedChange = {
    previousTotalKrw: 18900,
    previousChargeKrw: 18900,
    orderTotalKrw: 19400,
    chargeKrw: 19400,
  };
  await checkEach(page, [
    {
      name: "금액 변경만 알린 맡긴 카드는 확인 단추를 두지 않는다",
      offers: [
        offer(
          ready({
            stage: "CHOSEN",
            change,
            chargeKrw: 18400,
            canCommit: false,
          }),
          {
            status: "CHOSEN",
          },
        ),
      ],
      check: async (card) => {
        await expect(card.getByTestId("purchase-choice-summary")).toContainText(
          "18,900원 → 18,400원",
        );
        // 맡긴 뒤에는 한 번 눌러 맡긴 구매를 끝내는 다시 고르기 단추가 없다.
        await expect(
          card.getByTestId("purchase-choice-repick-options"),
        ).toHaveCount(0);
        await expect(card.getByTestId("purchase-choice-others")).toHaveCount(0);
        await expect(
          card.getByTestId("purchase-choice-price-accept"),
        ).toHaveCount(0);
      },
    },
    {
      name: "사람 확인 없이 금액이 바뀐 채 제출한 닫힌 카드도 전후 금액을 보인다",
      offers: [
        offer(
          ready({
            stage: "CLOSED",
            committed: true,
            change: closedChange,
            orderTotalKrw: 19400,
            chargeKrw: 19400,
            canCommit: false,
            canPreview: false,
            canCancel: false,
          }),
          {
            status: "CHOSEN",
            actionId: "2b3c4d5e-0000-4000-8000-0000000000c3",
          },
        ),
      ],
      check: async (card) => {
        await expect(card.getByTestId("purchase-choice-summary")).toContainText(
          "19,400원 구매를 맡겼어요",
        );
        await expect(card.getByTestId("purchase-choice-summary")).toContainText(
          "주문 합계 18,900원 → 19,400원, 카드 청구 18,900원 → 19,400원",
        );
        await expect(
          card.getByTestId("purchase-choice-price-accept"),
        ).toHaveCount(0);
      },
    },
  ]);
});

test("시간이 지난 선택은 다시 찾기와 그만두기만 두고 고르는 단추를 두지 않는다", async ({
  page,
}) => {
  await openWith(page, [
    offer(choice({ stage: "EXPIRED", canRetry: true, canPreview: false }), {
      status: "EXPIRED",
    }),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  await expect(card).toContainText("시간이 지났어요");
  // 시간이 지난 선택에서는 후보를 고르지 않고 다시 찾는다(스펙 REQ15).
  await expect(card.getByTestId("purchase-choice-pick")).toHaveCount(0);
  await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
  const sent = await answer(page, "retry", () =>
    offer(
      choice({
        stage: "CLOSED",
        canRetry: false,
        canCancel: false,
        canPreview: false,
      }),
      {
        status: "RETRIED",
      },
    ),
  );
  await clickAndWaitForResponse(
    page,
    card.getByTestId("purchase-choice-retry"),
    "POST",
    /\/retry$/,
  );
  expect(sent).toHaveLength(1);
  await expect(card.getByTestId("purchase-choice-retry")).toHaveCount(0);
});

test("그만두면 카드 단추가 꺼진다", async ({ page }) => {
  await openWith(page, [offer(ready())]);
  const card = page.getByTestId("purchase-choice-card");
  await answer(page, "cancel", () =>
    offer(
      ready({
        stage: "CLOSED",
        canCommit: false,
        canCancel: false,
        canPreview: false,
      }),
      {
        status: "CANCELLED",
      },
    ),
  );
  await clickAndWaitForResponse(
    page,
    card.getByTestId("purchase-choice-cancel"),
    "POST",
    /\/cancel$/,
  );
  await expect(card).toContainText("끝난 선택이에요");
  await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
  await expect(card.getByTestId("purchase-choice-cancel")).toHaveCount(0);
});

test("개정이 지난 카드로 누르면 다시 읽고 다시 고르라고 알리며 자동으로 다시 보내지 않는다 @both", async ({
  page,
}) => {
  const state = await openWith(page, [offer(ready())]);
  const card = page.getByTestId("purchase-choice-card");
  await card.getByLabel("합성카드 •••• 1234").check();
  let commits = 0;
  await page.route(
    `**/api/product-offers/${OFFER_ID}/commit-choice`,
    (route) => {
      commits += 1;
      return route.fulfill({
        status: 400,
        json: { code: "PRODUCT_OFFER_INVALID_CHOICE", message: "" },
      });
    },
  );
  const reads = state.reads;
  state.offers = [offer(ready({ revision: 5 }))];
  const refused = page.waitForResponse((response) =>
    new URL(response.url()).pathname.endsWith("/commit-choice"),
  );
  await card.getByTestId("purchase-choice-commit").click();
  expect((await refused).status()).toBe(400);
  await expect(card.getByRole("alert")).toHaveText(
    "선택 내용이 바뀌었어요. 지금 내용을 보고 다시 골라 주세요.",
  );
  await expect.poll(() => state.reads).toBeGreaterThan(reads);
  expect(commits).toBe(1);
  // 사람이 직접 고른 카드는 조건을 다시 읽어도 남는다(스펙 「카드와 포인트의 기본값」).
  await expect(card.getByLabel("합성카드 •••• 1234")).toBeChecked();
});

test("전환 전 이전 방식의 판매처 카드는 그대로 그리고 새 카드와 함께 있어도 섞이지 않는다", async ({
  page,
}) => {
  const old = {
    offerId: OLD_ID,
    status: "OPEN",
    expiresAt: FAR,
    rootExecutionId: null,
    snapshot: {
      v: 1,
      title: "합성 두유 24팩",
      image_url: null,
      last_purchase: null,
      compare_url: null,
      sellers: [
        {
          store: "가게A",
          url: "https://shop.example/a/1",
          price_krw: 18900,
          options: [],
          options_unknown: false,
          shipping: { fee_krw: 0, free_over_krw: null },
          regional_extra: false,
        },
      ],
      others: [],
      defaults: null,
    },
    choice: null,
    actionId: null,
  };
  await openWith(page, [old, offer(choice())]);
  await expect(page.getByTestId("product-offer-card")).toHaveCount(1);
  await expect(page.getByTestId("product-offer-choose")).toHaveText(
    "18,900원 · 주문서 준비",
  );
  await expect(page.getByTestId("purchase-choice-card")).toHaveCount(1);
  await expect(
    page
      .getByTestId("product-offer-card")
      .getByTestId("purchase-choice-commit"),
  ).toHaveCount(0);
});

/** 좌석은 여럿이고 관람권은 하나뿐인 영화 회차다. 옵션 사진과 배송비가 없다 */
const movie = (overrides: Record<string, unknown> = {}, soldOut = "") =>
  choice({
    stage: "OPTIONS",
    revision: 2,
    candidateId: "movie",
    candidates: [
      {
        id: "movie",
        title: "합성 영화 19:30",
        store: "합성극장",
        url: "https://cinema.example/showtimes/1",
        priceKrw: 15000,
        available: true,
        options: [
          { id: "g7", group: "좌석", label: "G7 가운데" },
          { id: "g8", group: "좌석", label: "G8 가운데" },
          { id: "h9", group: "좌석", label: "H9 통로" },
          { id: "adult", group: "관람권", label: "성인" },
        ].map((option) => ({
          ...option,
          extraKrw: 0,
          soldOut: option.id === soldOut,
        })),
      },
    ],
    recommendation: {
      candidateId: "movie",
      optionIds: ["g8", "adult"],
      reason: "화면 가운데 자리예요",
    },
    ...overrides,
  });

test("영화 좌석을 고르는 단계는 추천한 좌석과 하나뿐인 관람권을 골라 둔 채 열고 덜 골랐으면 무엇을 고를지 알린다 @both", async ({
  page,
}) => {
  // 카드를 열기 전부터 받아, 사람이 누르기 전에 나간 요청도 잡는다.
  const sent = await answer(page, "preview", () =>
    offer(
      movie({
        stage: "READING",
        revision: 3,
        optionIds: ["h9", "adult"],
        canPreview: false,
      }),
    ),
  );
  const pressed = page
    .getByTestId("purchase-choice-card")
    .locator('[data-testid="purchase-choice-option"][aria-pressed="true"]');
  const sameOffers = [offer(movie())];
  await checkEach(page, [
    {
      name: "사진이 하나도 없는 옵션 묶음은 사진 칸과 사진 안내 없이 작은 글자 단추로 보인다",
      offers: sameOffers,
      check: async (card) => {
        const seat = card.getByRole("button", { name: "G7 가운데" });
        await expect(seat).toBeVisible();
        await expect(card.getByTestId("purchase-choice-no-photo")).toHaveCount(
          0,
        );
        await expect(card).not.toContainText("사진 없음");
        await expect(card).not.toContainText("사진을 읽지 못한 옵션은");
        const box = (await seat.boundingBox())!;
        expect(box.height).toBeLessThanOrEqual(48);
        const overflow = await card.evaluate(
          (element) => element.scrollWidth > element.clientWidth,
        );
        expect(overflow).toBe(false);
      },
    },
    {
      name: "추천한 좌석과 하나뿐인 관람권은 골라진 채 열리고 단추를 누르기 전에는 아무것도 보내지 않는다",
      offers: sameOffers,
      check: async (card) => {
        const done = card.getByTestId("purchase-choice-options-done");
        await expect(pressed).toHaveText(["G8 가운데", "성인"]);
        await expect(done).toBeEnabled();
        await expect(
          card.getByTestId("purchase-choice-options-missing"),
        ).toHaveCount(0);
        expect(sent).toEqual([]);

        // 미리 고른 좌석을 바꿔도 관람권은 남고, 사람이 고른 값을 보낸다.
        await card.getByRole("button", { name: "H9 통로" }).click();
        await expect(pressed).toHaveText(["H9 통로", "성인"]);
        expect(sent).toEqual([]);
        await clickAndWaitForResponse(page, done, "POST", /\/preview$/);
        expect(sent).toEqual([
          {
            revision: 2,
            candidateId: "movie",
            optionIds: ["h9", "adult"],
            quantity: 1,
            pointsKrw: 0,
          },
        ]);
      },
    },
    {
      name: "추천한 좌석이 품절이면 고르지 않고 단추 바로 위에 좌석을 고르라고 알린다",
      offers: [offer(movie({}, "g8"))],
      check: async (card) => {
        const done = card.getByTestId("purchase-choice-options-done");
        const missing = card.getByTestId("purchase-choice-options-missing");
        await expect(pressed).toHaveText(["성인"]);
        await expect(done).toBeDisabled();
        await expect(missing).toHaveText("좌석을 골라 주세요");
        const [text, button] = [
          (await missing.boundingBox())!,
          (await done.boundingBox())!,
        ];
        expect(button.y - (text.y + text.height)).toBeGreaterThanOrEqual(0);
        expect(button.y - (text.y + text.height)).toBeLessThan(16);

        await card.getByRole("button", { name: "G7 가운데" }).click();
        await expect(missing).toHaveCount(0);
        await expect(done).toBeEnabled();
      },
    },
  ]);
});

test("배송이 없는 영화는 어느 단계에도 배송비가 없고, 배송비 0원과 모르는 배송비는 따로 알린다", async ({
  page,
}) => {
  const ticket = {
    id: "ticket",
    title: "합성 영화 19:30",
    store: "합성극장",
    url: "https://cinema.example/showtimes/1",
    priceKrw: 15000,
    noShipping: true,
    available: true,
    options: [],
  };
  const { shippingKrw: _, ...unknown } = { ...cup, id: "unknown" };
  const free = { ...conditions, shippingKrw: 0 };
  const last = (candidate: { id: string }) =>
    offer(
      ready({
        candidates: [candidate],
        candidateId: candidate.id,
        optionIds: [],
        conditions: free,
      }),
    );
  await checkEach(page, [
    {
      name: "후보 카드는 배송 없음, 0원, 모름을 다르게 보인다",
      offers: [offer(choice({ candidates: [ticket, cup, unknown] }))],
      check: async (card) => {
        const rows = card.getByTestId("purchase-choice-candidate");
        await expect(rows).toHaveCount(3);
        await expect(rows.nth(0)).toContainText("15,000원");
        await expect(rows.nth(0)).not.toContainText("배송");
        await expect(
          rows.nth(0).getByTestId("purchase-choice-included"),
        ).toHaveCount(0);
        await expect(rows.nth(1)).toContainText("무료배송");
        await expect(rows.nth(2)).toContainText("배송비는 아직 몰라요");
      },
    },
    {
      name: "예산을 넘는 배송 없는 후보는 배송비를 까닭으로 들지 않는다",
      offers: [offer(choice({ candidates: [ticket], budgetKrw: 10000 }))],
      check: async (card) => {
        await expect(card).toContainText("예산 10,000원을 넘어요");
        await expect(card).not.toContainText("배송");
      },
    },
    {
      name: "조건을 읽는 동안에도 배송비를 읽는다고 하지 않는다",
      offers: [
        offer(
          choice({
            stage: "READING",
            candidates: [ticket],
            candidateId: "ticket",
            canPreview: false,
          }),
        ),
      ],
      check: async (card) => {
        await expect(card).toContainText("포인트와 카드를 읽고 있어요");
        await expect(card).not.toContainText("배송비");
      },
    },
    {
      name: "마지막 확인 카드는 배송이 없으면 배송비 줄이 없다",
      offers: [last(ticket)],
      check: async (card) => {
        const terms = card.getByTestId("purchase-choice-terms");
        await expect(terms).toContainText("주문 합계");
        await expect(terms).not.toContainText("배송비");
      },
    },
    {
      name: "마지막 확인 카드는 배송비가 0원이면 무료라고 보인다",
      offers: [last(cup)],
      check: async (card) => {
        await expect(card.getByTestId("purchase-choice-terms")).toContainText(
          "배송비무료",
        );
      },
    },
  ]);
});

test("후보가 하나여도 조건을 읽은 뒤 옵션 다시 고르기로 같은 후보의 옵션 단계를 다시 연다", async ({
  page,
}) => {
  await openWith(page, [offer(ready({ candidates: [mug] }))]);
  const card = page.getByTestId("purchase-choice-card");
  await expect(card.getByTestId("purchase-choice-others")).toHaveCount(0);
  const sent = await answer(page, "preview", () =>
    offer(
      choice({
        stage: "OPTIONS",
        revision: 5,
        candidates: [mug],
        candidateId: "mug",
      }),
    ),
  );
  await clickAndWaitForResponse(
    page,
    card.getByTestId("purchase-choice-repick-options"),
    "POST",
    /\/preview$/,
  );
  expect(sent).toEqual([
    {
      revision: 4,
      candidateId: "mug",
      optionIds: [],
      quantity: 1,
      pointsKrw: 0,
    },
  ]);
  await expect(card.getByTestId("purchase-choice-option")).toHaveCount(3);
  await expect(card.getByTestId("purchase-choice-repick-options")).toHaveCount(
    0,
  );
});

test("오른 금액을 거절한 카드는 열어 둔 채 기한이 지나거나 지난 뒤 다시 열어도 거절 안내와 전후 금액을 보이고 카드를 다시 읽지 않는다", async ({
  page,
}) => {
  // 화면 시계를 고정하고 기한을 넘긴다(rule-59). 실제 시각에 기대지 않는다.
  const start = new Date("2026-12-16T03:00:00Z");
  await page.clock.install({ time: start });
  const soon = new Date(start.getTime() + 60_000).toISOString();
  const state = await openWith(page, [
    offer(
      ready({
        stage: "DECLINED",
        expiresAt: soon,
        change: {
          previousTotalKrw: 18900,
          previousChargeKrw: 18900,
          orderTotalKrw: 19400,
          chargeKrw: 19400,
        },
        canCommit: false,
        canPreview: false,
      }),
      { status: "CHOSEN" },
    ),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  const declined = async () => {
    await expect(card).toContainText("결제하지 않았어요");
    await expect(card).toContainText("비서가 이 구매를 마쳐요");
    await expect(card.getByTestId("purchase-choice-summary")).toContainText(
      "주문 합계 18,900원 → 19,400원, 카드 청구 18,900원 → 19,400원",
    );
    await expect(card).not.toContainText("시간이 지났어요");
  };
  await declined();
  const reads = state.reads;

  await page.clock.fastForward(61_000);
  await declined();
  expect(state.reads).toBe(reads);

  await page.reload();
  await declined();
});

test("열어 둔 카드의 기한이 화면에서 지나면 카드를 다시 읽어 서버가 주는 다시 찾기를 보인다", async ({
  page,
}) => {
  // 화면 시계를 고정하고, 대역 목록을 바꾼 뒤에만 기한을 넘긴다(rule-59). 실제 시각에 기대지 않는다.
  const start = new Date("2026-12-16T03:00:00Z");
  await page.clock.install({ time: start });
  const soon = new Date(start.getTime() + 60_000).toISOString();
  const state = await openWith(page, [offer(ready({ expiresAt: soon }))]);
  const card = page.getByTestId("purchase-choice-card");
  await expect(card).toContainText("결제 조건을 정해 주세요");
  const reads = state.reads;
  state.offers = [
    offer(
      ready({
        stage: "EXPIRED",
        expiresAt: soon,
        canRetry: true,
        canCommit: false,
        canPreview: false,
      }),
      { status: "EXPIRED" },
    ),
  ];
  await page.clock.fastForward(61_000);
  await expect(card).toContainText("시간이 지났어요");
  await expect.poll(() => state.reads).toBeGreaterThan(reads);
  await expect(card.getByTestId("purchase-choice-retry")).toBeVisible();
  await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
});

/** 옵션이 없는 후보 둘과 옵션이 있는 머그컵이다. 비교는 한 개를 살 때의 값이다 */
const benefits = (overrides: Record<string, unknown> = {}) =>
  choice({
    candidates: [cup, { ...cup, id: "plain", title: "합성 물컵" }, mug],
    requestedQuantity: 1,
    recommendation: {
      candidateId: "cup",
      optionIds: [],
      reason: "체감가가 가장 낮아요",
    },
    comparisons: [
      {
        title: cup.title,
        candidateId: "cup",
        optionIds: [],
        unitCount: 4,
        unitLabel: "개",
        expectedTotalKrw: 8900,
        discountKrw: 1000,
        expectedRewardKrw: 500,
        conditionalRewardKrw: 300,
        rewardConditions: "리뷰를 쓰면",
        consentCouponKrw: 700,
      },
      {
        title: "합성 물컵",
        candidateId: "plain",
        unitCount: 2,
        expectedTotalKrw: 9900,
        conditionalRewardKrw: 200,
        rewardConditions: "합성카드로 결제하면",
      },
      {
        title: mug.title,
        candidateId: "mug",
        optionIds: ["black"],
        expectedTotalKrw: 19400,
        expectedRewardKrw: 100,
      },
      {
        title: mug.title,
        candidateId: "mug",
        optionIds: ["white"],
        expectedTotalKrw: 18000,
        discountKrw: 900,
        expectedRewardKrw: 0,
      },
      {
        title: "합성 종이컵",
        store: "가게E",
        expectedTotalKrw: 12300,
        excludedReason: "낱개 가격이 더 비싸요",
      },
    ],
    ...overrides,
  });

test("후보마다 비교한 값을 보이고 읽지 못한 값은 지어내지 않는다 @both", async ({
  page,
}) => {
  const sameOffers = [offer(benefits())];
  await checkEach(page, [
    {
      name: "결제 예상액, 할인, 확인한 적립과 체감가를 보이고 조건부 적립과 받을 쿠폰은 따로 둔다",
      offers: sameOffers,
      check: async (card) => {
        const rows = card.getByTestId("purchase-choice-candidate");
        const first = rows.nth(0);
        await expect(first.getByTestId("purchase-choice-total")).toHaveText(
          "8,900원",
        );
        await expect(first.getByTestId("purchase-choice-unit")).toHaveText(
          "개당 2,225원",
        );
        await expect(first.getByTestId("purchase-choice-included")).toHaveText(
          "무료배송",
        );
        // 조건부 적립과 받을 예정인 쿠폰은 체감가에서 빼지 않는다.
        await expect(first.getByTestId("purchase-choice-reward")).toHaveText(
          "적립 500원을 빼면 8,400원인 셈이에요",
        );
        await expect(first.getByText("할인 1,000원 적용")).toBeHidden();
        await first.getByText("자세히", { exact: true }).click();
        await expect(first.getByText("할인 1,000원 적용")).toBeVisible();
        await expect(
          first.getByTestId("purchase-choice-conditional"),
        ).toHaveText("조건부 적립 300원 · 리뷰를 쓰면");
        await expect(
          first.getByTestId("purchase-choice-planned-coupon"),
        ).toHaveText(
          "고르면 가게B 소식 받기에 동의하고 쿠폰 700원을 받을 예정이에요",
        );
        const overflow = await card.evaluate(
          (element) => element.scrollWidth > element.clientWidth,
        );
        expect(overflow).toBe(false);
      },
    },
    {
      name: "할인이 없으면 할인을 적지 않고, 조건부 적립만 읽었으면 조건부 적립만 보이고 확인하지 못한 적립은 줄째 뺀다",
      offers: sameOffers,
      check: async (card) => {
        await card.getByText("다른 후보 2개 보기").click();
        const second = card.getByTestId("purchase-choice-candidate").nth(1);
        await second.getByText("자세히", { exact: true }).click();
        await expect(second.getByTestId("purchase-choice-included")).toHaveText(
          "무료배송",
        );
        await expect(second).not.toContainText("적립을 확인하지 못했어요");
        await expect(second.getByTestId("purchase-choice-reward")).toHaveCount(
          0,
        );
        await expect(
          second.getByTestId("purchase-choice-effective"),
        ).toHaveCount(0);
        await expect(
          second.getByTestId("purchase-choice-conditional"),
        ).toHaveText("조건부 적립 200원 · 합성카드로 결제하면");
      },
    },
    {
      name: "비교에서 뺀 상품은 접힌 목록에만 까닭과 함께 있다",
      offers: sameOffers,
      check: async (card) => {
        const summary = card.getByText("고를 수 없는 후보 1개 보기");
        const row = card.getByTestId("purchase-choice-unavailable");
        await expect(row).toBeHidden();
        await summary.click();
        await expect(row).toContainText("합성 종이컵");
        await expect(row).toContainText("12,300원");
        await expect(row).toContainText("낱개 가격이 더 비싸요");
      },
    },
    {
      name: "비교한 구성이 여럿이면 가장 싼 구성의 값과 이름을 보인다",
      offers: sameOffers,
      check: async (card) => {
        const row = card.getByTestId("purchase-choice-candidate").nth(2);
        await expect(
          row.getByTestId("purchase-choice-compared-name"),
        ).toHaveText("흰색 기준");
        await expect(row.getByTestId("purchase-choice-total")).toHaveText(
          "18,000원",
        );
        // 적립이 0원이면 적립을 뺀 값의 줄을 숨긴다.
        await expect(row.getByTestId("purchase-choice-reward")).toHaveCount(0);
      },
    },
    {
      name: "추천이 있으면 추천한 구성을 보인다",
      offers: [
        offer(
          benefits({
            recommendation: {
              candidateId: "mug",
              optionIds: ["black"],
              reason: "색이 오래 가요",
            },
          }),
        ),
      ],
      check: async (card) => {
        const row = card.getByTestId("purchase-choice-candidate").first();
        await expect(
          row.getByTestId("purchase-choice-compared-name"),
        ).toHaveText("검정 기준");
        await expect(row.getByTestId("purchase-choice-total")).toHaveText(
          "19,400원",
        );
      },
    },
    {
      name: "비교한 구성의 합계를 읽지 못했으면 그 구성의 추가 금액까지 더하고 예산도 그 금액으로 본다",
      offers: [
        offer(
          benefits({
            budgetKrw: 19000,
            comparisons: [
              { title: mug.title, candidateId: "mug", optionIds: ["black"] },
            ],
          }),
        ),
      ],
      check: async (card) => {
        await card.getByText("고를 수 없는 후보 1개 보기").click();
        const row = card
          .getByTestId("purchase-choice-unavailable")
          .filter({ hasText: mug.title });
        // 단가 15,900원, 배송비 3,000원에 검정의 추가 금액 500원을 더한다.
        await expect(row).toContainText("19,400원");
        await expect(row).toContainText("예산 19,000원을 넘어요");
        await expect(row.getByTestId("purchase-choice-pick")).toHaveCount(0);
      },
    },
  ]);
});

test("수량을 바꾸거나 비교하지 않은 옵션을 고르면 앞 조합의 금액과 체감가가 남지 않는다", async ({
  page,
}) => {
  // 비교는 흰색 한 개뿐이다. 검정은 비교하지 않았다.
  const comparisons = benefits()
    .comparisons.filter(
      (row) => !("optionIds" in row && row.optionIds?.includes("black")),
    )
    .map((row) =>
      row.candidateId === "mug" ? { ...row, expectedRewardKrw: 100 } : row,
    );
  await openWith(page, [
    offer(
      benefits({
        comparisons,
        budgetKrw: undefined,
        stage: "OPTIONS",
        revision: 2,
        candidateId: "mug",
      }),
    ),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  const chosen = card.getByTestId("purchase-choice-chosen-candidate");
  const tiles = card.getByTestId("purchase-choice-option");
  await tiles.nth(0).click();
  await expect(chosen.getByTestId("purchase-choice-total")).toHaveText(
    "18,000원",
  );
  await expect(chosen.getByTestId("purchase-choice-reward")).toHaveText(
    "적립 100원을 빼면 17,900원인 셈이에요",
  );
  // 비교하지 않은 검정은 단가와 추가 금액, 배송비로 계산한다.
  await tiles.nth(1).click();
  await expect(chosen.getByTestId("purchase-choice-total")).toHaveText(
    "19,400원",
  );
  await expect(chosen.getByTestId("purchase-choice-reward")).toHaveCount(0);
  await expect(chosen.getByTestId("purchase-choice-included")).toHaveText(
    "배송비 3,000원 포함",
  );

  await card.getByRole("button", { name: "수량 늘리기" }).click();
  await card.getByTestId("purchase-choice-others").click();
  const rows = card.getByTestId("purchase-choice-candidate");
  await expect(rows.getByTestId("purchase-choice-total")).toHaveText([
    "2개 19,800원",
    "2개 19,800원",
    "2개 35,800원",
  ]);
  await expect(rows.getByTestId("purchase-choice-effective")).toHaveCount(0);
  await expect(rows.getByTestId("purchase-choice-conditional")).toHaveCount(0);
  await expect(rows.getByTestId("purchase-choice-planned-coupon")).toHaveText(
    "고르면 가게B 소식 받기에 동의해요",
  );
  await expect(rows.getByTestId("purchase-choice-reward")).toHaveCount(0);
  await expect(card).not.toContainText("적립을 확인하지 못했어요");
  // 접힌 목록에도 앞 수량의 금액이 남지 않는다.
  await expect(
    card.getByTestId("purchase-choice-unavailable"),
  ).not.toContainText("12,300원");
});

test("다른 후보를 살펴보는 동안 결제 단추가 사라지고 고른 후보로 돌아가면 복구된다 @both", async ({
  page,
}) => {
  await openWith(page, [
    offer(
      ready({
        candidateId: cup.id,
        optionIds: [],
        recommendation: {
          candidateId: mug.id,
          optionIds: ["white"],
          reason: "합성 추천 이유",
        },
        orderTotalKrw: 9900,
        chargeKrw: 9900,
      }),
    ),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  const commit = card.getByTestId("purchase-choice-commit");
  const chosen = card.getByTestId("purchase-choice-chosen-candidate");
  await expect(chosen).toContainText(cup.title);
  await expect(commit).toHaveText("9,900원 구매 진행");
  await card.getByRole("button", { name: "다른 후보 보기" }).click();
  await expect(card.locator("[data-featured]")).toContainText(mug.title);
  await expect(commit).toHaveCount(0);
  await card.getByRole("button", { name: "고른 상품으로 돌아가기" }).click();
  await expect(chosen).toContainText(cup.title);
  await expect(commit).toHaveText("9,900원 구매 진행");
});

/** 주문서까지만 맡긴 일에서 주문서를 열지 못해 상품 금액만 읽은 카드다 */
const partlyPrepared = (overrides: Record<string, unknown> = {}) =>
  ready({
    intent: "PREPARE",
    conditions: {
      cardsSupported: false,
      cards: [],
      ready: false,
      failureReason: "주문서를 열지 못했어요.",
    },
    orderTotalKrw: 17000,
    chargeKrw: 17000,
    ...overrides,
  });

/** 포인트 2,000원과 합성카드를 비서가 미리 고른 마지막 카드다 */
const REASON = "기억한 카드와 포인트로 골랐어요";
const defaults = (
  terms: Record<string, unknown> = {},
  overrides: Record<string, unknown> = {},
) =>
  ready({
    pointsKrw: 2000,
    cardId: CARD_A,
    chargeKrw: 16900,
    conditions: {
      ...conditions,
      defaultReason: REASON,
      rewards: [
        {
          cardId: CARD_A,
          pointsKrw: 2000,
          expectedRewardKrw: 900,
          conditionalRewardKrw: 150,
          rewardConditions: "리뷰를 쓰면",
        },
        { cardId: CARD_B, pointsKrw: 2000, expectedRewardKrw: 400 },
        { pointsKrw: 0, expectedRewardKrw: 100 },
      ],
      ...terms,
    },
    ...overrides,
  });

test("기억한 카드와 포인트가 골라진 채 열리고 카드나 포인트를 바꾸면 그 조합의 적립만 보인다", async ({
  page,
}) => {
  await openWith(page, [offer(defaults())]);
  const card = page.getByTestId("purchase-choice-card");
  const effective = card.getByTestId("purchase-choice-effective");
  const reason = card.getByTestId("purchase-choice-default-reason");
  const points = card.getByTestId("purchase-choice-points");
  await expect(points).toHaveValue("2000");
  await expect(card.getByLabel("합성카드 •••• 1234")).toBeChecked();
  await expect(reason).toHaveText(REASON);
  // 체감가는 포인트를 쓰기 전 합계 18,900원에서 확인한 적립만 뺀다.
  await expect(effective).toHaveText("체감가 18,000원");
  await expect(card.getByTestId("purchase-choice-conditional")).toHaveText(
    "조건부 적립 150원. 리뷰를 쓰면",
  );

  // 카드는 그대로 두고 포인트만 바꿔도 고른 까닭이 사라진다.
  await points.fill("1000");
  await expect(card.getByLabel("합성카드 •••• 1234")).toBeChecked();
  await expect(reason).toHaveCount(0);
  await points.fill("2000");
  await expect(reason).toHaveText(REASON);

  await card.getByLabel("다른카드 •••• 5678").check();
  await expect(effective).toHaveText("체감가 18,500원");
  await expect(reason).toHaveCount(0);
  await expect(card.getByTestId("purchase-choice-conditional")).toHaveCount(0);

  // 읽지 않은 포인트 조합은 다른 줄로 짐작하지 않는다.
  await points.fill("1000");
  await expect(effective).toHaveCount(0);
  await expect(card.getByTestId("purchase-choice-reward")).toHaveCount(0);
  await expect(card).not.toContainText("적립을 확인하지 못했어요");
  // 포인트 0원은 어느 카드로나 받는 적립을 읽었다.
  await card.getByTestId("purchase-choice-points-none").click();
  await expect(effective).toHaveText("체감가 18,800원");

  // 보내는 값은 고른 포인트와 카드뿐이고 체감가나 적립은 없다.
  const sent = await answer(page, "commit-choice", () =>
    offer(defaults({}, { stage: "CHOSEN", canCommit: false }), {
      status: "CHOSEN",
    }),
  );
  await expect(card.getByTestId("purchase-choice-commit")).toHaveText(
    "18,900원 구매 진행",
  );
  await clickAndWaitForResponse(
    page,
    card.getByTestId("purchase-choice-commit"),
    "POST",
    /\/commit-choice$/,
  );
  expect(sent).toEqual([
    {
      revision: 4,
      candidateId: "mug",
      optionIds: ["white"],
      quantity: 1,
      pointsKrw: 0,
      cardId: CARD_B,
      intent: "BUY",
    },
  ]);
});

test("결제 조건 단계의 카드는 읽은 조건대로 포인트와 카드를 고르고, 정해지지 않으면 구매를 막는다 @both", async ({
  page,
}) => {
  const unknown = {
    ...conditions,
    balanceKrw: undefined,
    usableKrw: undefined,
    cards: [conditions.cards[0]],
  };
  const why = "합성카드가 없어 다음 순서인 다른카드로 골랐어요";
  await checkEach(page, [
    {
      name: "잔액을 읽지 못하면 포인트 없이 진행한다고 알리고 카드가 하나면 바로 누를 수 있다",
      offers: [offer(ready({ conditions: unknown }))],
      check: async (card) => {
        await expect(card).toContainText(
          "잔액을 읽지 못해 포인트 없이 진행해요.",
        );
        await expect(card.getByLabel("합성카드 •••• 1234")).toBeChecked();
        await expect(card.getByTestId("purchase-choice-commit")).toBeEnabled();
      },
    },
    {
      name: "주문서까지만 맡겼으면 단추는 주문서 준비이고 포인트와 카드를 고르지 않는다",
      offers: [offer(ready({ intent: "PREPARE" }))],
      check: async (card) => {
        await expect(card.getByTestId("purchase-choice-commit")).toHaveText(
          "주문서 준비",
        );
        await expect(card.getByTestId("purchase-choice-notice")).toContainText(
          "결제하지 않아요",
        );
        await expect(card.getByTestId("purchase-choice-points")).toHaveCount(0);
        await expect(
          card.getByTestId("purchase-choice-card-option"),
        ).toHaveCount(0);
      },
    },
    {
      name: "주문서까지만 맡긴 일에서 합계를 읽지 못했으면 읽은 금액으로 준비를 맡기고, 주문서를 열지 못할 때 할 일을 알린다",
      offers: [offer(partlyPrepared())],
      check: async (card) => {
        await expect(
          card.getByTestId("purchase-choice-order-total"),
        ).toContainText("17,000원");
        await expect(card.getByTestId("purchase-choice-partly")).toHaveText(
          /^주문서를 열지 못했어요\. 모르는 값이 있어도 주문서 준비를 맡길 수 있어요\. .*비서가 누르지 않아요.*직접 주문/,
        );
        await expect(card.getByTestId("purchase-choice-notice")).toContainText(
          "결제하지 않아요",
        );
        await expect(card.getByTestId("purchase-choice-blocked")).toHaveCount(
          0,
        );
        const commit = card.getByTestId("purchase-choice-commit");
        await expect(commit).toHaveText("주문서 준비");
        await expect(commit).toBeEnabled();
      },
    },
    {
      name: "주문서까지만 맡긴 일에서 금액을 하나도 읽지 못했으면 단추를 끄고 사용자가 할 일을 알린다",
      offers: [
        offer(
          partlyPrepared({
            orderTotalKrw: undefined,
            chargeKrw: undefined,
            canCommit: false,
          }),
        ),
      ],
      check: async (card) => {
        await expect(card.getByTestId("purchase-choice-commit")).toBeDisabled();
        await expect(card.getByTestId("purchase-choice-blocked")).toHaveText(
          "주문서를 열지 못했어요. 결제 조건을 다시 읽거나 상품 화면에서 직접 주문해 주세요.",
        );
        await expect(
          card.getByRole("button", { name: "결제 조건 다시 읽기" }),
        ).toBeEnabled();
      },
    },
    {
      name: "합계를 읽지 못한 채 주문서 준비를 맡긴 뒤에도 주문서를 열지 못할 때 할 일이 남는다",
      offers: [
        offer(
          partlyPrepared({
            stage: "CHOSEN",
            canCommit: false,
            canPreview: false,
            committed: true,
          }),
          { status: "CHOSEN" },
        ),
      ],
      check: async (card) => {
        await expect(card.getByTestId("purchase-choice-summary")).toContainText(
          /주문서 준비를 맡겼어요\. 결제하지 않아요\..*직접 주문/,
        );
      },
    },
    {
      name: "우선 카드가 없어 다음 순서 카드를 골랐으면 그 카드와 까닭을 보인다",
      offers: [
        offer(
          defaults(
            {
              cards: [conditions.cards[1]],
              defaultReason: why,
              discountKrw: 5000,
            },
            {
              cardId: CARD_B,
              requestedQuantity: 1,
              comparisons: benefits().comparisons,
            },
          ),
        ),
      ],
      check: async (card) => {
        await expect(card.getByLabel("다른카드 •••• 5678")).toBeChecked();
        await expect(
          card.getByTestId("purchase-choice-default-reason"),
        ).toHaveText(why);
        // 주문서에서 읽은 할인만 보이고 후보 때의 할인은 함께 두지 않는다.
        await expect(card.getByTestId("purchase-choice-terms")).toContainText(
          "-5,000원",
        );
        // 위쪽 상품 줄도 후보 때의 18,000원이 아니라 주문서에서 읽은 합계를 보인다.
        await expect(card.getByTestId("purchase-choice-total")).toHaveText(
          "18,900원",
        );
        await expect(card.getByTestId("purchase-choice-included")).toHaveCount(
          0,
        );
        await expect(card.getByTestId("purchase-choice-effective")).toHaveText(
          "체감가 18,500원",
        );
      },
    },
    {
      name: "포인트만 기억했고 카드가 하나뿐이면 포인트를 채우고 그 카드를 고른다",
      offers: [
        offer(
          defaults(
            {
              cards: [conditions.cards[0]],
              defaultReason: "기억한 대로 포인트를 채웠어요",
            },
            { cardId: undefined },
          ),
        ),
      ],
      check: async (card) => {
        await expect(card.getByTestId("purchase-choice-points")).toHaveValue(
          "2000",
        );
        await expect(card.getByLabel("합성카드 •••• 1234")).toBeChecked();
        await expect(
          card.getByTestId("purchase-choice-default-reason"),
        ).toHaveText("기억한 대로 포인트를 채웠어요");
        await expect(card.getByTestId("purchase-choice-commit")).toBeEnabled();
      },
    },
    {
      name: "비서가 카드를 비워 두면 카드가 하나뿐이어도 사람이 고를 때까지 구매 단추를 켜지 않는다",
      offers: [
        offer(
          defaults(
            {
              cards: [conditions.cards[0]],
              leaveCardEmpty: true,
              defaultReason: "기억이 서로 달라 카드를 비워 뒀어요",
            },
            { cardId: undefined },
          ),
        ),
      ],
      check: async (card) => {
        const commit = card.getByTestId("purchase-choice-commit");
        await expect(card.getByLabel("합성카드 •••• 1234")).not.toBeChecked();
        await expect(card.getByTestId("purchase-choice-blocked")).toHaveText(
          "결제할 카드를 골라 주세요.",
        );
        await expect(commit).toBeDisabled();
        await expect(
          card.getByTestId("purchase-choice-default-reason"),
        ).toHaveText("기억이 서로 달라 카드를 비워 뒀어요");
        await card.getByLabel("합성카드 •••• 1234").check();
        await expect(commit).toBeEnabled();
        await expect(
          card.getByTestId("purchase-choice-default-reason"),
        ).toHaveCount(0);
      },
    },
    {
      name: "합계와 결제수단을 다 읽지 못해도 읽은 금액이 있으면 모르는 값을 알리고 그 금액으로 구매를 맡긴다",
      offers: [
        offer(
          ready({
            conditions: {
              cardsSupported: false,
              cards: [],
              ready: false,
              failureReason: "주문서를 열지 못했어요.",
            },
            orderTotalKrw: 17000,
            chargeKrw: 17000,
          }),
        ),
      ],
      check: async (card) => {
        const terms = card.getByTestId("purchase-choice-terms");
        for (const name of ["배송지", "배송비", "결제수단"])
          await expect(terms).toContainText(`${name}확인하지 못했어요`);
        await expect(
          card.getByTestId("purchase-choice-order-total"),
        ).toContainText("17,000원");
        await expect(card.getByTestId("purchase-choice-partly")).toContainText(
          "주문서를 열지 못했어요. 모르는 값이 있어도",
        );
        await expect(terms).toContainText("읽은 금액");
        await expect(terms).not.toContainText("주문 합계");
        await expect(card).not.toContainText("주문 합계");
        await expect(
          card.getByTestId("purchase-choice-unread-warning"),
        ).toHaveText([
          "배송비를 확인하지 못했어요. 바로 결제되면 이 금액보다 더 나올 수 있어요. 배송비를 더하면 예산 20,000원을 넘을 수도 있어요.",
          "쇼핑몰에 기본으로 정해 둔 카드와 할부로 결제될 수 있어요.",
        ]);
        await expect(card.getByTestId("purchase-choice-charge")).toHaveCount(0);
        await expect(card.getByTestId("purchase-choice-blocked")).toHaveCount(
          0,
        );
        const commit = card.getByTestId("purchase-choice-commit");
        await expect(commit).toHaveText("17,000원 구매 진행");
        const sent = await answer(page, "commit-choice", () =>
          offer(choice({ stage: "CHOSEN", revision: 4, orderTotalKrw: 17000 })),
        );
        await commit.click();
        await expect.poll(() => sent.length).toBe(1);
        expect(sent[0]).toMatchObject({ pointsKrw: 0 });
        expect(sent[0]).not.toHaveProperty("cardId");
      },
    },
    {
      name: "읽은 상품 금액으로 승인할 수 없는 카드도 주문 합계라고 하지 않고 모르는 배송비와 배송지를 알린다",
      offers: [
        offer(
          ready({
            conditions: {
              cardsSupported: false,
              cards: [],
              ready: false,
              failureReason: "주문서를 열지 못했어요.",
            },
            orderTotalKrw: 21000,
            chargeKrw: 21000,
            canCommit: false,
          }),
        ),
      ],
      check: async (card) => {
        const terms = card.getByTestId("purchase-choice-terms");
        await expect(terms).toContainText("읽은 금액21,000원");
        for (const name of ["배송지", "배송비", "결제수단"])
          await expect(terms).toContainText(`${name}확인하지 못했어요`);
        await expect(card).not.toContainText("주문 합계");
        await expect(card.getByTestId("purchase-choice-partly")).toHaveCount(0);
        await expect(card.getByTestId("purchase-choice-commit")).toBeDisabled();
      },
    },
    {
      name: "다 읽지 못한 금액이 올라 다시 물을 때도 주문 합계라고 하지 않고 배송비를 모른다고 알린다",
      offers: [
        offer(
          choice({
            stage: "PRICE",
            conditions: {
              pointsSupported: false,
              cardsSupported: false,
              cards: [],
              ready: false,
            },
            orderTotalKrw: 17000,
            chargeKrw: 17000,
            change: {
              previousTotalKrw: 17000,
              previousChargeKrw: 17000,
              orderTotalKrw: 18000,
              chargeKrw: 18000,
              totalUnread: true,
            },
            canConfirmPrice: true,
          }),
        ),
      ],
      check: async (card) => {
        const summary = card.getByTestId("purchase-choice-summary");
        await expect(summary).toContainText("읽은 금액 17,000원 → 18,000원");
        await expect(summary).toContainText("배송비를 확인하지 못했어요.");
        await expect(card).not.toContainText("주문 합계");
      },
    },
    {
      name: "다 읽지 못한 채 승인한 뒤 읽은 주문 합계로 다시 물으면 주문 합계라고 하고 배송비를 모른다고 하지 않는다",
      offers: [
        offer(
          choice({
            stage: "PRICE",
            candidateId: "mug",
            optionIds: ["white"],
            conditions: {
              pointsSupported: false,
              cardsSupported: false,
              cards: [],
              ready: false,
            },
            orderTotalKrw: 17000,
            chargeKrw: 17000,
            change: {
              previousTotalKrw: 17000,
              previousChargeKrw: 17000,
              orderTotalKrw: 18000,
              chargeKrw: 18000,
            },
            canConfirmPrice: true,
          }),
        ),
      ],
      check: async (card) => {
        const summary = card.getByTestId("purchase-choice-summary");
        await expect(summary).toContainText(
          "읽은 금액 17,000원 → 주문 합계 18,000원",
        );
        await expect(card).not.toContainText("배송비를 확인하지 못했어요.");
        await expect(
          card.getByTestId("purchase-choice-chosen-candidate"),
        ).toContainText("읽은 금액17,000원");
      },
    },
    {
      name: "다 읽고 승인한 카드도 합계를 읽지 못한 금액으로 다시 물으면 주문 합계라고 하지 않고 계산한 금액이라고 알린다",
      offers: [
        offer(
          ready({
            stage: "PRICE",
            orderTotalKrw: 18900,
            chargeKrw: 18900,
            change: {
              previousTotalKrw: 18900,
              previousChargeKrw: 18900,
              orderTotalKrw: 19400,
              chargeKrw: 19400,
              totalUnread: true,
            },
            canConfirmPrice: true,
          }),
        ),
      ],
      check: async (card) => {
        const summary = card.getByTestId("purchase-choice-summary");
        await expect(summary).toContainText("읽은 금액 18,900원 → 19,400원");
        await expect(summary).toContainText("주문 합계를 읽지 못해");
        await expect(card).not.toContainText("배송비를 확인하지 못했어요.");
        await expect(
          card.getByTestId("purchase-choice-chosen-candidate"),
        ).toContainText("읽은 금액18,900원");
      },
    },
    {
      name: "주문 합계를 읽지 못하면 주문 합계와 청구액을 표시하지 않고 구매를 막는다",
      offers: [
        offer(
          ready({
            conditions: {
              pointsSupported: true,
              cardsSupported: false,
              cards: [],
              ready: false,
              failureReason: "주문서 화면을 읽지 못했어요.",
            },
            orderTotalKrw: undefined,
            chargeKrw: undefined,
            canCommit: false,
          }),
        ),
      ],
      check: async (card) => {
        await expect(card.getByTestId("purchase-choice-blocked")).toHaveText(
          "주문서 화면을 읽지 못했어요.",
        );
        await expect(
          card.getByTestId("purchase-choice-order-total"),
        ).toHaveCount(0);
        await expect(card.getByTestId("purchase-choice-charge")).toHaveCount(0);
        await expect(card.getByTestId("purchase-choice-total")).toHaveCount(0);
        await expect(card.getByTestId("purchase-choice-commit")).toBeDisabled();
        const sent = await answer(page, "preview", () =>
          offer(choice({ stage: "READING", revision: 4 })),
        );
        await card.getByRole("button", { name: "결제 조건 다시 읽기" }).click();
        await expect.poll(() => sent.length).toBe(1);
      },
    },
  ]);
});

test("어느 카드로나 받는 적립만 읽었으면 카드를 바꿔도 같은 체감가를 보이고, 적립을 읽지 못했으면 구매는 막지 않는다", async ({
  page,
}) => {
  const state = await openWith(page, [
    offer(defaults({ rewards: [{ pointsKrw: 2000, expectedRewardKrw: 100 }] })),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  const effective = card.getByTestId("purchase-choice-effective");
  await expect(effective).toHaveText("체감가 18,800원");
  await card.getByLabel("다른카드 •••• 5678").check();
  await expect(effective).toHaveText("체감가 18,800원");

  state.offers = [offer(defaults({ rewards: undefined }))];
  await page.reload();
  await expect(card.getByTestId("purchase-choice-terms")).toBeVisible();
  await expect(effective).toHaveCount(0);
  await expect(card).not.toContainText("적립을 확인하지 못했어요");
  await expect(card.getByTestId("purchase-choice-commit")).toBeEnabled();
});

test("수량을 바꿔 조건을 다시 읽어도 사람이 바꾼 카드는 남고 바꾸지 않은 포인트는 새 기본값을 따른다 @both", async ({
  page,
}) => {
  const state = await openWith(page, [offer(defaults())]);
  const card = page.getByTestId("purchase-choice-card");
  await card.getByLabel("다른카드 •••• 5678").check();
  await answer(page, "preview", () =>
    offer(
      choice({
        stage: "READING",
        revision: 5,
        candidateId: "mug",
        optionIds: ["white"],
        quantity: 2,
        loading: true,
        canPreview: false,
      }),
    ),
  );
  // 다시 읽은 조건은 카드 번호가 모두 새로 생긴다.
  const renewed = [
    { id: "2b3c4d5e-0000-4000-8000-0000000000a9", label: "합성카드 •••• 1234" },
    { id: "2b3c4d5e-0000-4000-8000-0000000000b9", label: "다른카드 •••• 5678" },
  ];
  await clickAndWaitForResponse(
    page,
    card.getByRole("button", { name: "수량 늘리기" }),
    "POST",
    /\/preview$/,
  );
  await expect(card).toContainText("결제 조건을 읽고 있어요");
  const next = (cards: typeof renewed, revision: number) =>
    offer(
      defaults(
        { cards, rewards: undefined },
        {
          revision,
          quantity: 2,
          pointsKrw: 3000,
          cardId: cards[0].id,
          orderTotalKrw: 34800,
          chargeKrw: 31800,
          budgetKrw: undefined,
        },
      ),
    );
  // 화면을 새로 열지 않고 카드 목록만 다시 읽게 한다. 지난 개정으로 누른 요청을 거절하면 목록을 다시 읽는다.
  state.offers = [next(renewed, 6)];
  await page.route(`**/api/product-offers/${OFFER_ID}/cancel`, (route) =>
    route.fulfill({
      status: 400,
      json: { code: "PRODUCT_OFFER_NOT_OPEN", message: "" },
    }),
  );
  await card.getByTestId("purchase-choice-cancel").click();
  await expect(card.getByLabel("다른카드 •••• 5678")).toBeChecked();
  await expect(card.getByTestId("purchase-choice-points")).toHaveValue("3000");

  // 고른 카드가 새 목록에 없으면 다른 카드를 대신 고르지 않고 비워 둔다.
  state.offers = [next([renewed[0]], 7)];
  await card.getByTestId("purchase-choice-cancel").click();
  await expect(card.getByLabel("다른카드 •••• 5678")).toHaveCount(0);
  await expect(card.getByLabel("합성카드 •••• 1234")).not.toBeChecked();
  await expect(card.getByTestId("purchase-choice-commit")).toBeDisabled();
});

test("비서가 동의한 판매처는 할인 아래와 카드에 상태대로 보이고 닫힌 카드에도 남는다", async ({
  page,
}) => {
  const consent = (tail: string, store: string, state: string) => ({
    id: `2b3c4d5e-0000-4000-8000-0000000000${tail}`,
    store,
    coupon: "1,000원 쿠폰",
    state,
  });
  const consents = [
    consent("d1", "가게A", "RECEIVED"),
    consent("d2", "가게B", "NOT_RECEIVED"),
    consent("d3", "가게C", "TRYING"),
  ];
  const texts = [
    "가게A 소식 받기에 동의하고 쿠폰을 받았어요 (1,000원 쿠폰)",
    "가게B 소식 받기에 동의했지만 쿠폰은 받지 못했어요 (1,000원 쿠폰)",
    "가게C 소식 받기에 동의했을 수 있어요",
  ];
  const state = await openWith(page, [
    offer(defaults({ discountKrw: 1000 }, { consents })),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  const lines = card.getByTestId("purchase-choice-consent");
  await expect(lines).toHaveText(texts);
  // 이번 주문의 할인 아래에는 이 판매처에서 받은 쿠폰만 둔다.
  await expect(
    card
      .getByTestId("purchase-choice-terms")
      .getByTestId("purchase-choice-consent"),
  ).toHaveText([texts[0]]);

  state.offers = [
    offer(
      choice({
        stage: "CANDIDATES",
        revision: 9,
        consents,
      }),
    ),
  ];
  await page.reload();
  await expect(lines).toHaveText(texts);
  state.offers = [
    offer(
      defaults(
        {},
        {
          stage: "CLOSED",
          consents,
          canCommit: false,
          canPreview: false,
          canCancel: false,
        },
      ),
      { status: "CANCELLED" },
    ),
  ];
  await page.reload();
  await expect(lines).toHaveText(texts);
});

test("같은 일에서 앞서 닫은 결제가 있으면 후보 카드에 그 결제를 알리고, 없으면 알림 줄을 두지 않는다", async ({
  page,
}) => {
  const closedNote =
    "앞서 「컵」 결제를 그만두셨어요. 같은 주문이 아닌지 확인해 주세요.";
  const state = await openWith(page, [
    offer(choice({ stage: "CANDIDATES", closedNote })),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  await expect(card.getByTestId("purchase-choice-closed-note")).toHaveText(
    closedNote,
  );

  state.offers = [offer(choice({ stage: "CANDIDATES" }))];
  await page.reload();
  await expect(card.getByTestId("purchase-choice-candidates")).toBeVisible();
  await expect(card.getByTestId("purchase-choice-closed-note")).toHaveCount(0);
});

test("화면에서 기한이 지났는데 서버가 아직 기한 지남을 주지 않아도 동의한 판매처 줄은 한 번 보인다", async ({
  page,
}) => {
  const start = new Date("2026-12-16T03:00:00Z");
  await page.clock.install({ time: start });
  const consents = [
    {
      id: "2b3c4d5e-0000-4000-8000-0000000000d1",
      store: "가게A",
      coupon: "1,000원 쿠폰",
      state: "RECEIVED",
    },
  ];
  const text = "가게A 소식 받기에 동의하고 쿠폰을 받았어요 (1,000원 쿠폰)";
  // 대역 서버는 기한이 지난 뒤 다시 읽어도 계속 READY 를 준다.
  const state = await openWith(page, [
    offer(
      defaults(
        { discountKrw: 1000 },
        {
          consents,
          expiresAt: new Date(start.getTime() + 60_000).toISOString(),
        },
      ),
    ),
  ]);
  const card = page.getByTestId("purchase-choice-card");
  const lines = card.getByTestId("purchase-choice-consent");
  await expect(
    card
      .getByTestId("purchase-choice-terms")
      .getByTestId("purchase-choice-consent"),
  ).toHaveText([text]);
  await expect(lines).toHaveText([text]);
  const reads = state.reads;
  await page.clock.fastForward(61_000);
  await expect.poll(() => state.reads).toBeGreaterThan(reads);
  await expect(card).toContainText("시간이 지났어요");
  await expect(card.getByTestId("purchase-choice-terms")).toHaveCount(0);
  await expect(lines).toHaveText([text]);
});

for (const way of Object.keys(LARGE_TEXT_WAYS) as LargeTextWay[])
  test(`${way}: 구매 고르기 카드의 후보, 옵션, 결제 조건 단추 글자가 360px 에서 잘리지 않고 가로로 넘치지 않는다`, async ({
    page,
  }) => {
    const card = page.getByTestId("purchase-choice-card");
    await servePhotos(page);
    // 사진이 있으면 옆의 단추 자리가 좁아진다. 후보와 고른 후보에도 사진을 두고 다 읽은 뒤 잰다.
    const candidates = [{ ...mug, imageUrl: PHOTO }, cup, pricey, elsewhere];
    const stages = {
      후보: choice({ candidates }),
      옵션: choice({ candidates, stage: "OPTIONS", candidateId: "mug" }),
      "결제 조건": ready({ candidates }),
    };
    for (const [name, stage] of Object.entries(stages)) {
      await openWith(page, [offer(stage)]);
      await expect(card.getByRole("button").first()).toBeVisible();
      await expect
        .poll(() =>
          card
            .getByTestId("product-offer-image")
            .evaluateAll(
              (images) =>
                images.length > 0 &&
                images.every(
                  (image) => (image as HTMLImageElement).naturalWidth > 0,
                ),
            ),
        )
        .toBe(true);
      expect.soft(await largeTextProblems(page, way), name).toEqual([]);
    }
  });

/** 금액을 모르는 회차다. 극장과 시각은 합성이다 */
const showtime = (group: string, time: string, available = true) => ({
  id: `${group}-${time}`,
  title: `합성 영화 ${time}`,
  store: group.split(",")[0],
  url: "https://shop.example/movie",
  noShipping: true,
  available,
  options: [],
  slotGroup: group,
  slotLabel: time,
});

test("한 묶음에 영화나 상영관이 여럿이면 단추에서 구분되고, 360px 폭에서도 긴 이름이 넘치지 않는다 @both", async ({
  page,
}) => {
  const group = "극장 A, 화요일";
  const long = "아주긴합성영화이름".repeat(6);
  const hall = "14:30 SYNTHETICPREMIUMLASERHALL".padEnd(70, "X");
  const candidates = [
    { ...showtime(group, "14:30 1관"), title: "합성 영화" },
    { ...showtime(group, "14:30 2관"), title: "다른 영화" },
    { ...showtime(group, hall), title: long },
    showtime("극장 B, 화요일", "14:30 1관"),
    showtime("극장 B, 화요일", "14:30 2관"),
  ];
  // 연 뒤에 폭을 바꾸면 자리 잡기 전의 화면을 잴 수 있어 먼저 정한다
  await page.setViewportSize({
    width: 360,
    height: page.viewportSize()!.height,
  });
  await openWith(page, [offer(choice({ candidates, quantity: 2 }))]);
  const card = page.getByTestId("purchase-choice-card");
  for (const name of [
    "합성 영화 14:30 1관",
    "다른 영화 14:30 2관",
    `${long} ${hall}`,
    "14:30 1관",
    "14:30 2관",
  ])
    await expect(card.getByRole("button", { name, exact: true })).toHaveCount(
      1,
    );
  await expect(
    card
      .getByTestId("purchase-choice-showtimes")
      .nth(1)
      .getByTestId("purchase-choice-showtime-name"),
  ).toHaveCount(0);
  expect(
    await card.evaluate((element) => {
      const spills = (node: Element) =>
        node.scrollWidth > node.clientWidth ||
        node.scrollHeight > node.clientHeight + 1;
      return {
        page: document.documentElement.scrollWidth > window.innerWidth,
        card: element.scrollWidth > element.clientWidth,
        buttons: [
          ...element.querySelectorAll(
            '[data-testid="purchase-choice-showtime"]',
          ),
        ].filter(spills).length,
      };
    }),
  ).toEqual({ page: false, card: false, buttons: 0 });
  expect(
    await touchProblems(page, '[data-testid="purchase-choice-card"]'),
  ).toEqual([]);
});

test("금액을 모르는 회차는 묶음마다 시간 단추로 보이고, 골라도 결제 단추 없이 자리와 금액을 찾는다 @both", async ({
  page,
}) => {
  const times = Array.from(
    { length: 9 },
    (_, index) => `${String(9 + index).padStart(2, "0")}:20`,
  );
  const candidates = [
    { ...cup, id: "visible", title: "합성 영화 15:00", noShipping: true },
    ...times.map((time) => showtime("극장 A, 화요일", time, time !== "11:20")),
    showtime("극장 B, 화요일", "14:30"),
  ];
  const picked = { candidates, quantity: 2, candidateId: candidates[1].id };
  let next = choice({
    ...picked,
    stage: "READING",
    revision: 2,
    loading: true,
    canPreview: false,
  });
  await openWith(page, [offer(choice({ candidates, quantity: 2 }))]);
  const card = page.getByTestId("purchase-choice-card");
  const groups = card.getByTestId("purchase-choice-showtimes");
  await expect(groups).toHaveCount(2);
  await expect(
    groups.nth(0).getByText("금액은 자리를 고르면 알려 드려요"),
  ).toHaveCount(1);
  await expect(card.getByTestId("purchase-choice-candidate")).toHaveCount(1);
  const buttons = groups.nth(0).getByTestId("purchase-choice-showtime");
  await expect(buttons).toHaveCount(times.length);
  await expect(buttons.nth(2)).toBeDisabled();
  await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
  await expect(groups.nth(0)).not.toContainText("원");
  // 폭을 바꾼 직후에는 화면이 자리 잡기 전이라 눌리는 크기가 0 으로 나올 수 있어 먼저 잰다
  expect(
    await touchProblems(page, '[data-testid="purchase-choice-card"]'),
  ).toEqual([]);
  const size = page.viewportSize()!;
  for (const width of [390, 1280]) {
    await page.setViewportSize({ width, height: size.height });
    expect(
      await card.evaluate(
        (element) =>
          element.scrollWidth > element.clientWidth ||
          document.documentElement.scrollWidth > window.innerWidth,
      ),
    ).toBe(false);
  }
  await page.setViewportSize(size);

  const sent = await answer(page, "preview", () => offer(next));
  await clickAndWaitForResponse(page, buttons.nth(0), "POST", /\/preview$/);
  expect(sent[0]).toEqual({
    revision: 1,
    candidateId: candidates[1].id,
    optionIds: [],
    quantity: 2,
    pointsKrw: 0,
  });
  await expect(card).toContainText("자리와 금액을 찾고 있어요");
  await expect(card.getByTestId("purchase-choice-slot")).toHaveText(
    "극장 A, 화요일 09:20",
  );
  await expect(card.getByTestId("purchase-choice-total")).toHaveCount(0);
  await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);

  next = choice({
    ...picked,
    stage: "READY",
    revision: 3,
    conditions: {
      cards: [],
      ready: false,
      failureReason: "좌석 화면을 읽지 못함",
    },
  });
  await openWith(page, [offer(next)]);
  await expect(card.getByTestId("purchase-choice-unread")).toHaveText(
    "좌석 화면을 읽지 못함",
  );
  await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
  await expect(card.getByTestId("purchase-choice-notice")).toHaveCount(0);
  await clickAndWaitForResponse(
    page,
    card.getByRole("button", { name: "자리와 금액 다시 읽기" }),
    "POST",
    /\/preview$/,
  );
  expect(sent[1]).toMatchObject({ revision: 3, candidateId: candidates[1].id });
});

test("띄어 쓴 회차만 다른 영화는 제목 끝 숫자를 남기고 단추에는 시각만 보인다", async ({
  page,
}) => {
  const candidates = ["11 시 50 분", "12 : 10"].map((time) => ({
    ...showtime("극장 A, 화요일", time),
    title: `합성 영화 2 ${time}`,
  }));
  await openWith(page, [offer(choice({ candidates }))]);
  const card = page.getByTestId("purchase-choice-card");
  await expect(card).toHaveText(/^합성 영화 2후보를 골라 주세요/);
  for (const { slotLabel } of candidates)
    await expect(
      card.getByRole("button", { name: slotLabel, exact: true }),
    ).toBeVisible();
});

test("영화 두 편의 회차를 고르기 전에는 카드 제목이 한 편의 이름이 아니라 물음이고, 고르면 그 회차의 이름이다 @both", async ({
  page,
}) => {
  const group = "극장 A, 화요일";
  const same = [showtime(group, "09:20"), showtime(group, "11:50")];
  const two = [same[0], { ...same[1], title: "다른 영화 11:50" }];
  const priced = (row: (typeof same)[number]) => ({ ...row, priceKrw: 15000 });
  const snapshot = { snapshot: { title: same[0].title } };
  // 카드의 글은 제목으로 시작하고 상태가 뒤따른다
  const title = (card: Locator, head: RegExp) => expect(card).toHaveText(head);
  await checkEach(page, [
    {
      name: "영화가 둘이면 묻는다",
      offers: [offer(choice({ candidates: two }), snapshot)],
      check: async (card) => {
        await title(card, /^어느 회차로 볼까요\?후보를 골라 주세요/);
      },
    },
    {
      name: "영화가 하나면 공통인 이름이다",
      offers: [offer(choice({ candidates: same }), snapshot)],
      check: async (card) => {
        await title(card, /^합성 영화후보를 골라 주세요/);
      },
    },
    {
      name: "금액을 모두 읽었어도 영화가 둘이면 묻는다",
      offers: [offer(choice({ candidates: two.map(priced) }), snapshot)],
      check: async (card) => {
        await title(card, /^어느 회차로 볼까요\?후보를 골라 주세요/);
      },
    },
    {
      name: "금액을 모두 읽었어도 영화가 하나면 공통인 이름이다",
      offers: [offer(choice({ candidates: same.map(priced) }), snapshot)],
      check: async (card) => {
        await title(card, /^합성 영화후보를 골라 주세요/);
      },
    },
    {
      name: "고른 뒤에는 고른 회차의 이름이다",
      offers: [
        offer(
          choice({
            candidates: two,
            candidateId: two[1].id,
            stage: "READING",
            loading: true,
          }),
          snapshot,
        ),
      ],
      check: (card) => title(card, /^다른 영화 11:50/),
    },
  ]);
});

test("좌석마다 금액이 다른 회차는 시간 단추 아래에 어느 좌석의 금액인지 보이고, 좌석을 고를 것이 없으면 보이지 않는다", async ({
  page,
}) => {
  const seats = ["앞자리", "뒷자리"].map((label, index) => ({
    id: label,
    group: "좌석",
    label,
    extraKrw: index * 1000,
    soldOut: false,
  }));
  const priced = (time: string, options: typeof seats) => ({
    ...showtime("극장 A, 화요일", time),
    priceKrw: 14000,
    options,
  });
  const seated = priced("09:20", seats);
  const plain = priced("11:50", []);
  await openWith(page, [
    offer(
      choice({
        candidates: [seated, plain],
        requestedQuantity: 1,
        comparisons: [
          ...seats.map(({ id, extraKrw }) => ({
            title: seated.title,
            candidateId: seated.id,
            optionIds: [id],
            expectedTotalKrw: 14000 + extraKrw,
          })),
          {
            title: plain.title,
            candidateId: plain.id,
            optionIds: [],
            configuration: "합성 구성",
            expectedTotalKrw: 14000,
          },
        ],
      }),
    ),
  ]);
  const group = page.getByTestId("purchase-choice-showtimes");
  await expect(group).toContainText("14,000원");
  await expect(group.getByTestId("purchase-choice-compared-name")).toHaveText([
    "앞자리 기준",
  ]);
});

test("회차를 고른 뒤 다른 후보를 펼쳐도 영화 이름이 남고, 돌아오면 고른 회차의 이름을 한 번만 보인다", async ({
  page,
}) => {
  const candidates = ["09:20", "11:50"].map((time) =>
    showtime("극장 A, 화요일", time),
  );
  const picked = {
    candidates,
    candidateId: candidates[0].id,
    quantity: 2,
    revision: 3,
  };
  const seats = ["앞자리", "뒷자리"].map((label) => ({
    id: label,
    group: "좌석",
    label,
    extraKrw: 0,
    soldOut: false,
  }));
  const browse = async (card: Locator) => {
    await card.getByRole("button", { name: "다른 후보 보기" }).click();
    await expect(card.getByTestId("purchase-choice-showtime")).toHaveCount(2);
    await expect(
      card.getByRole("heading", { name: "합성 영화", exact: true }),
    ).toBeVisible();
    await card.getByRole("button", { name: "고른 상품으로 돌아가기" }).click();
    await expect(card.getByTestId("purchase-choice-slot")).toBeVisible();
    await expect(card.getByTestId("purchase-choice-showtime")).toHaveCount(0);
  };
  await checkEach(page, [
    {
      name: "자리와 금액을 읽지 못한 회차에서 펼친다",
      offers: [
        offer(
          choice({
            ...picked,
            stage: "READY",
            conditions: { cards: [], ready: false },
          }),
        ),
      ],
      check: browse,
    },
    {
      name: "좌석을 고르는 단계에서 펼친다",
      offers: [
        offer(
          choice({
            ...picked,
            candidates: candidates.map((row) => ({
              ...row,
              priceKrw: 9000,
              options: seats,
            })),
            stage: "OPTIONS",
          }),
        ),
      ],
      check: browse,
    },
  ]);
});

for (const width of [360, 1280])
  test(`금액이 적힌 회차 카드는 ${width}px 폭에서 승인 단추 위와 맡긴 뒤에 극장, 날짜, 시각, 상영관을 한 번만 보인다`, async ({
    page,
  }) => {
    const slot = "합성극장 별관, 12월 29일 화요일 14:30 2관";
    const movie = {
      ...showtime("합성극장 별관, 12월 29일 화요일", "14:30 2관"),
      title: "합성 영화 14:30 2관",
      store: "합성예매",
      priceKrw: 15000,
    };
    const last = {
      candidates: [movie],
      candidateId: movie.id,
      optionIds: [],
      quantity: 2,
      budgetKrw: undefined,
      conditions: { ...conditions, shippingKrw: 0 },
      orderTotalKrw: 30000,
      chargeKrw: 30000,
    };
    // 연 뒤에 폭을 바꾸면 자리 잡기 전의 화면을 잴 수 있어 먼저 정한다
    await page.setViewportSize({ width, height: 800 });
    const shown = async (card: Locator) => {
      const line = card.getByTestId("purchase-choice-slot");
      await expect(line).toHaveText(slot);
      await expect(line).toBeVisible();
      await expect(card.getByText("합성 영화", { exact: true })).toBeVisible();
      expect(
        await card.evaluate(
          (element) =>
            element.scrollWidth > element.clientWidth ||
            document.documentElement.scrollWidth > window.innerWidth,
        ),
      ).toBe(false);
      return (await line.boundingBox())!;
    };
    await checkEach(page, [
      {
        name: "고를 수 있는 회차는 고르기 전에 영화 이름과 회차를 보인다",
        offers: [
          offer(
            choice({ candidates: [movie], quantity: 2, budgetKrw: undefined }),
            {
              snapshot: { title: movie.title },
            },
          ),
        ],
        check: async (card) => void (await shown(card)),
      },
      {
        name: "예산을 넘는 회차도 영화 이름과 극장, 날짜를 보이고 시간 단추는 누를 수 없다",
        offers: [
          offer(choice({ candidates: [movie], quantity: 2 }), {
            snapshot: { title: movie.title },
          }),
        ],
        check: async (card) => {
          const group = card.getByRole("group", {
            name: "합성극장 별관, 12월 29일 화요일",
          });
          await expect(
            group.getByText("합성 영화", { exact: true }),
          ).toBeVisible();
          await expect(
            group.getByRole("button", { name: "14:30 2관", exact: true }),
          ).toBeDisabled();
          await expect(group).toContainText("예산 20,000원을 넘어요");
          await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(
            0,
          );
        },
      },
      {
        name: "승인하기 전",
        offers: [offer(ready(last))],
        check: async (card) => {
          const line = await shown(card);
          const commit = card.getByTestId("purchase-choice-commit").first();
          await expect(commit).toBeVisible();
          expect(line.y + line.height).toBeLessThanOrEqual(
            (await commit.boundingBox())!.y,
          );
        },
      },
      {
        name: "맡긴 뒤",
        offers: [
          offer(
            ready({
              ...last,
              stage: "CHOSEN",
              canCommit: false,
              committed: true,
            }),
          ),
        ],
        check: async (card) => void (await shown(card)),
      },
    ]);
  });

for (const width of [360, 1280])
  test(`고른 회차와 승인할 회차가 다르면 ${width}px 폭에서 승인 단추 위에 두 회차를 함께 보이고, 서버가 알리지 않으면 보이지 않는다`, async ({
    page,
  }) => {
    const changedShowtime = {
      picked: "합성 영화 · 합성극장 별관, 12월 29일 화요일 14:30 2관",
      current: `${"아주긴합성영화이름".repeat(6)} · 합성극장 별관, 12월 29일 화요일 16:00 ${"SYNTHETICHALL".repeat(5)}`,
    };
    const movie = {
      ...showtime("합성극장 별관, 12월 29일 화요일", "16:00 3관"),
      priceKrw: 15000,
    };
    const last = {
      candidates: [movie],
      candidateId: movie.id,
      optionIds: [],
      quantity: 2,
      budgetKrw: undefined,
      conditions: { ...conditions, shippingKrw: 0 },
      orderTotalKrw: 30000,
      chargeKrw: 30000,
    };
    // 연 뒤에 폭을 바꾸면 자리 잡기 전의 화면을 잴 수 있어 먼저 정한다
    await page.setViewportSize({ width, height: 800 });
    await checkEach(page, [
      {
        name: "달라졌다",
        offers: [offer(ready({ ...last, changedShowtime }))],
        check: async (card) => {
          const notice = card.getByTestId("purchase-choice-changed-showtime");
          await expect(notice).toContainText("고른 회차와 달라요");
          await expect(notice).toContainText(
            `고른 회차: ${changedShowtime.picked}`,
          );
          await expect(notice).toContainText(
            `새 회차: ${changedShowtime.current}`,
          );
          const commit = card.getByTestId("purchase-choice-commit").first();
          await expect(commit).toBeVisible();
          const box = (await notice.boundingBox())!;
          expect(box.y + box.height).toBeLessThanOrEqual(
            (await commit.boundingBox())!.y,
          );
          expect(
            await card.evaluate(
              (element) =>
                element.scrollWidth > element.clientWidth ||
                document.documentElement.scrollWidth > window.innerWidth,
            ),
          ).toBe(false);
        },
      },
      {
        name: "그대로다",
        offers: [offer(ready(last))],
        check: async (card) => {
          await expect(
            card.getByTestId("purchase-choice-commit").first(),
          ).toBeVisible();
          await expect(
            card.getByTestId("purchase-choice-changed-showtime"),
          ).toHaveCount(0);
        },
      },
    ]);
  });
