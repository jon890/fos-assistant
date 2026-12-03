import { expect, test } from "./fixtures.ts";
import type {
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";
import { clickAndWaitForResponse } from "./helpers.ts";

/**
 * 답 아래 상품 고르기 카드를 본다(docs/features/connectors/purchase-flow/spec.md 의 REQ3, REQ6).
 *
 * <p>실제 답을 만들고 카드 목록, 고르기, 취소, 사진을 route 로 바꿔 상태를 만든다. 카드 원문은 서비스 이름이 없는 합성 값이다.
 * 고르기 뒤 승인 카드를 여는 것과 취소가 turn 을 열지 않는 것은 서버 동작이라 Control Plane 의 `ProductOffersTest` 가 갖는다.
 */

const OFFER = "0190f5b4-0000-7000-8000-0000000000c1";
const ACTION = "0190f5b4-0000-7000-8000-0000000000c2";
const IMAGE = "https://img.example.test/soy.jpg";
const PIXEL = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
  "base64",
);

const SNAPSHOT = {
  v: 1,
  title: "합성 두유 24팩",
  image_url: IMAGE,
  last_purchase: { amount_krw: 18000, paid_at: "2026.11.20" },
  compare_url: "https://compare.example.test/catalog/7",
  sellers: [
    {
      store: "가게A",
      url: "https://shop-a.example.test/products/1",
      price_krw: 18900,
      options: [
        {
          name: "맛",
          values: [
            { label: "담백", extra_krw: 0, sold_out: false },
            { label: "달콤", extra_krw: 500, sold_out: false },
          ],
        },
      ],
      options_unknown: false,
      shipping: { fee_krw: 3000, free_over_krw: 30000 },
      regional_extra: false,
    },
    {
      store: "가게B",
      url: "https://shop-b.example.test/products/2",
      price_krw: 17900,
      options: [
        {
          name: "맛",
          values: [{ label: "담백", extra_krw: null, sold_out: null }],
        },
      ],
      options_unknown: false,
      shipping: { fee_krw: 0, free_over_krw: null },
      regional_extra: true,
    },
    {
      store: "가게C",
      url: "https://shop-c.example.test/products/3",
      price_krw: 17000,
      options: [],
      options_unknown: true,
      shipping: { fee_krw: 2500, free_over_krw: null },
      regional_extra: false,
    },
  ],
  others: [
    {
      store: "다른몰",
      price_krw: 16000,
      url: "https://other.example.test/p/1",
    },
  ],
  defaults: { options: ["담백"], quantity: 1 },
};

type Offer = Record<string, unknown>;

function offer(rootExecutionId: number, extra: Offer = {}): Offer {
  return {
    offerId: OFFER,
    status: "OPEN",
    expiresAt: new Date(Date.now() + 30 * 60_000).toISOString(),
    rootExecutionId,
    snapshot: SNAPSHOT,
    choice: null,
    actionId: null,
    ...extra,
  };
}

async function createAnswer(page: Page) {
  const created = await page.request.post("/api/chat", {
    data: { text: "두유 사 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return (await created.json()) as {
    conversationId: string;
    executionId: number;
  };
}

/** 카드 목록과 고르기, 취소, 사진을 바꾼다. 고르기와 취소의 본문을 차례로 남긴다. */
async function routeOffers(
  page: Page,
  conversationId: string,
  listed: Offer,
  answers: { choose?: Offer; cancel?: Offer } = {},
  image: "ok" | "broken" = "ok",
) {
  const posts: { kind: string; body: unknown }[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/product-offers`,
    (route) => route.fulfill({ json: [listed] }),
  );
  await page.route(`**/api/product-offers/${OFFER}/*`, (route: Route) => {
    const kind = route.request().url().split("/").at(-1) ?? "";
    posts.push({ kind, body: route.request().postDataJSON() });
    const answer = kind === "choose" ? answers.choose : answers.cancel;
    return route.fulfill({ json: answer ?? listed });
  });
  await page.route(IMAGE, (route) =>
    image === "ok"
      ? route.fulfill({ status: 200, contentType: "image/png", body: PIXEL })
      : route.abort(),
  );
  return posts;
}

test("답 아래 카드가 사진, 지난 구매, 판매처별 단추를 보이고 옵션과 수량을 바꾸면 단추 금액이 바뀐다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(page);
  const posts = await routeOffers(page, conversationId, offer(executionId), {
    choose: offer(executionId, {
      status: "CHOSEN",
      actionId: ACTION,
      choice: {
        seller: 0,
        store: "가게A",
        options: ["달콤"],
        quantity: 2,
        total_krw: 38800,
      },
    }),
  });

  await page.goto(`/chat/${conversationId}`);
  // 카드는 그 답 바로 아래, 답 묶음 밖에 그린다.
  const card = page.getByTestId("product-offer-card");
  await expect(card).toHaveAttribute("data-card-frame", "");
  await expect(card).toContainText("합성 두유 24팩");
  await expect(card.getByTestId("offer-image")).toBeVisible();
  await expect(card.getByTestId("offer-last-purchase")).toHaveText(
    "지난 구매 18,000원, 2026.11.20",
  );
  await expect(card.getByRole("link", { name: "가격 비교 보기" })).toBeVisible();
  // 미리 고른 값이 골라져 있다.
  await expect(card.getByTestId("offer-option")).toHaveValue("담백");
  await expect(card.getByTestId("offer-quantity")).toHaveValue("1");

  const buttons = card.getByTestId("offer-choose");
  // 옵션을 모르는 판매처는 단추 없이 링크만 있다.
  await expect(buttons).toHaveCount(2);
  await expect(card.getByTestId("offer-seller-link")).toHaveCount(1);
  await expect(buttons.nth(0)).toHaveText("가게A 21,900원");
  await expect(buttons.nth(1)).toHaveText("가게B 17,900원");
  await expect(card).toContainText("지역 추가 배송비 별도");
  await expect(card).toContainText("옵션 추가 금액은 주문서에서 확인돼요");
  await expect(card.getByTestId("offer-other")).toContainText("다른몰");

  await card.getByTestId("offer-option").selectOption("달콤");
  await card.getByTestId("offer-quantity").selectOption("2");
  // 상품 금액이 무료 조건 이상이라 배송비가 빠진다. 그 판매처에 없는 값이면 단추가 꺼진다.
  await expect(buttons.nth(0)).toHaveText("가게A 38,800원");
  await expect(buttons.nth(1)).toBeDisabled();
  await expect(buttons.nth(1)).toHaveText("가게B에서는 고를 수 없어요");

  await clickAndWaitForResponse(
    page,
    buttons.nth(0),
    "POST",
    /\/api\/product-offers\/[^/]+\/choose$/,
  );
  // 금액은 보내지 않는다.
  expect(posts).toEqual([
    { kind: "choose", body: { seller: 0, options: { 맛: "달콤" }, quantity: 2 } },
  ]);
  await expect(card).toContainText("가게A를 골랐어요");
  await expect(buttons.nth(0)).toBeDisabled();
  await expect(card.getByTestId("offer-cancel")).toHaveCount(0);
});

test("「취소」 는 취소 요청만 보내고 단추를 끈다", async ({ page }) => {
  const { conversationId, executionId } = await createAnswer(page);
  const posts = await routeOffers(page, conversationId, offer(executionId), {
    cancel: offer(executionId, { status: "CANCELLED" }),
  });

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("product-offer-card");
  await expect(card.getByTestId("offer-choose").first()).toBeEnabled();
  await clickAndWaitForResponse(
    page,
    card.getByTestId("offer-cancel"),
    "POST",
    /\/api\/product-offers\/[^/]+\/cancel$/,
  );
  await expect(card).toContainText("취소했어요");
  for (const button of await card.getByTestId("offer-choose").all())
    await expect(button).toBeDisabled();
  expect(posts.map((post) => post.kind)).toEqual(["cancel"]);
});

test("360px 화면에서 수명이 지난 카드는 단추가 꺼지고 다시 찾아 달라고 하며, 사진을 못 읽으면 자리를 비운다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 360, height: 740 });
  const { conversationId, executionId } = await createAnswer(page);
  const posts = await routeOffers(
    page,
    conversationId,
    offer(executionId, { expiresAt: new Date(Date.now() - 1_000).toISOString() }),
    {},
    "broken",
  );

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("product-offer-card");
  await expect(card).toContainText("다시 찾아 달라고 말씀해 주세요");
  await expect(card.getByTestId("offer-image")).toHaveCount(0);
  await expect(card.getByTestId("offer-cancel")).toHaveCount(0);
  for (const button of await card.getByTestId("offer-choose").all())
    await expect(button).toBeDisabled();
  // 카드가 화면 폭을 넘지 않는다.
  const box = await card.boundingBox();
  expect(box && box.x + box.width).toBeLessThanOrEqual(360);
  expect(posts).toEqual([]);
});
