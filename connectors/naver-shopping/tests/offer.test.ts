/**
 * 상품 고르기 카드 원문(purchase-flow 설계 「PR3 상품 고르기 카드」). 상품 이름과 금액은 합성이다. 실제 네이버 화면을 열지 않는다.
 */
import { afterEach, expect, test } from "bun:test";
import { ToolError } from "../src/errors.ts";
import { prepareOffer } from "../src/offer.ts";
import { BROWSER_URL_ENV } from "../src/session.ts";
import { forgetLeftTabs } from "../src/tab.ts";
import type { ToolDeps } from "../src/tools.ts";
import shared from "../../../test/resources/offer-snapshot-v1.json";

const ENV = {
  [BROWSER_URL_ENV]: "http://127.0.0.1:9/gateway-token-0123456789",
};
const SELLER_A = "https://smartstore.naver.com/a/products/1";
const SELLER_B = "https://smartstore.naver.com/b/products/2";
const NOT_BUYABLE = "https://smartstore.naver.com/c/products/3";
const CATALOG = "https://search.shopping.naver.com/catalog/7";

const product = (name: string, store: string, salePrice: number) => ({
  name,
  channel: { channelName: store },
  salePrice,
  productStatusType: "SALE",
  optionUsable: true,
  productDeliveryInfo: {
    deliveryFeeType: "PAID",
    baseFee: 3000,
    freeConditionalAmount: 30000,
  },
  options: [{ groupName: "맛" }],
  optionCombinations: [
    { optionName1: "담백", price: 0, stockQuantity: 5 },
    { optionName1: "달콤", price: 500, stockQuantity: 0 },
  ],
});

const PAGES: Record<string, unknown> = {
  [SELLER_A]: {
    present: true,
    value: product("합성 두유 24팩", "가게A", 18900),
  },
  [SELLER_B]: {
    present: true,
    value: {
      ...product("합성 두유", "가게B", 17900),
      optionCombinations: [{ optionName1: "담백", price: 0, stockQuantity: 1 }],
    },
  },
  [NOT_BUYABLE]: {
    present: true,
    value: {
      ...product("합성 두유", "가게C", 16000),
      productStatusType: "SUSPENSION",
    },
  },
  [CATALOG]: [
    {
      nCatalogId: "7",
      productName: "합성 두유 묶음",
      lowestPrice: 15000,
      deliveryFee: 0,
    },
  ],
};

function reader() {
  const opened: string[] = [];
  const deps: ToolDeps = {
    read: async (_cdp, url, _expression, parse) => {
      opened.push(url);
      return parse(JSON.stringify(PAGES[url] ?? null));
    },
  };
  return { opened, deps };
}

afterEach(() => forgetLeftTabs());

test("판매처마다 상품 화면을 다시 읽어 가격, 옵션, 배송비를 담고 바로 살 수 없는 판매처는 가격과 링크만 담는다", async () => {
  const { opened, deps } = reader();
  const offer = await prepareOffer(
    ENV,
    {
      v: 1,
      title: "두유",
      sellers: [SELLER_A, SELLER_B, NOT_BUYABLE],
      compare_url: CATALOG,
      last_purchase: { amount_krw: 18000, paid_at: "2026.11.20" },
      defaults: { options: ["담백"], quantity: 2 },
    },
    deps,
  );
  expect(opened).toEqual([SELLER_A, SELLER_B, NOT_BUYABLE, CATALOG]);
  expect(offer).toEqual({
    v: 1,
    title: "합성 두유 24팩",
    image_url: null,
    last_purchase: { amount_krw: 18000, paid_at: "2026.11.20" },
    compare_url: CATALOG,
    sellers: [
      {
        store: "가게A",
        url: SELLER_A,
        price_krw: 18900,
        options: [
          {
            name: "맛",
            values: [
              { label: "담백", extra_krw: 0, sold_out: false },
              { label: "달콤", extra_krw: 500, sold_out: true },
            ],
          },
        ],
        options_unknown: false,
        shipping: { fee_krw: 3000, free_over_krw: 30000 },
        regional_extra: false,
      },
      {
        store: "가게B",
        url: SELLER_B,
        price_krw: 17900,
        options: [
          {
            name: "맛",
            values: [{ label: "담백", extra_krw: 0, sold_out: false }],
          },
        ],
        options_unknown: false,
        shipping: { fee_krw: 3000, free_over_krw: 30000 },
        regional_extra: false,
      },
    ],
    others: [{ store: "가게C", price_krw: 16000, url: NOT_BUYABLE }],
    defaults: { options: ["담백"], quantity: 2 },
  });
  // Control Plane 과 대시보드가 검사하는 사례 표의 칸과 같은 칸을 낸다.
  const sample = shared.cases[0].payload;
  expect(Object.keys(offer).sort()).toEqual(Object.keys(sample).sort());
  expect(Object.keys(offer.sellers[0]).sort()).toEqual(
    Object.keys(sample.sellers[0]).sort(),
  );
});

test("바로 살 판매처가 하나도 없으면 카드를 만들지 않는다", async () => {
  const { deps } = reader();
  await expect(
    prepareOffer(ENV, { v: 1, title: "두유", sellers: [NOT_BUYABLE] }, deps),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_NOT_BUYABLE" });
});

test("판매처 자리에 가격비교 주소나 9곳 이상이 오면 화면을 열지 않고 입력 오류다", async () => {
  const { opened, deps } = reader();
  await expect(
    prepareOffer(ENV, { v: 1, title: "두유", sellers: [CATALOG] }, deps),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_INVALID_INPUT" });
  await expect(
    prepareOffer(
      ENV,
      { v: 1, title: "두유", sellers: Array(9).fill(SELLER_A) },
      deps,
    ),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_INVALID_INPUT" });
  await expect(
    prepareOffer(
      ENV,
      {
        v: 1,
        title: "두유",
        sellers: [SELLER_A],
        defaults: { options: [], quantity: 100 },
      },
      deps,
    ),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_INVALID_INPUT" });
  expect(opened).toEqual([]);
});

test("읽는 시간 예산이 지나면 남은 판매처와 가격비교 화면을 읽지 않고 읽은 곳까지만 담는다", async () => {
  const { opened, deps } = reader();
  const offer = await prepareOffer(
    ENV,
    {
      v: 1,
      title: "두유",
      sellers: [NOT_BUYABLE, SELLER_A, SELLER_B],
      compare_url: CATALOG,
    },
    deps,
    -1,
  );
  expect(opened).toEqual([NOT_BUYABLE, SELLER_A]);
  expect(offer.sellers.map((seller) => seller.store)).toEqual(["가게A"]);
  expect(offer.compare_url).toBeNull();
});

test("읽는 중인 화면도 남은 예산까지만 기다리고 그 사이 읽은 판매처로 카드를 낸다", async () => {
  const waits: Record<string, number | undefined> = {};
  const deps: ToolDeps = {
    read: async (_cdp, url, _expression, parse, tab) => {
      waits[url] = tab?.timeoutMs;
      if (url === SELLER_B) {
        // 느린 화면이다. 탭 읽기처럼 받은 시간 한도가 지나면 일시 장애로 끝난다.
        await new Promise((resolve) => setTimeout(resolve, tab?.timeoutMs));
        throw new ToolError("NAVER_SHOPPING_UNAVAILABLE");
      }
      return parse(JSON.stringify(PAGES[url] ?? null));
    },
  };
  const offer = await prepareOffer(
    ENV,
    {
      v: 1,
      title: "두유",
      sellers: [SELLER_A, SELLER_B],
      compare_url: CATALOG,
    },
    deps,
    30,
  );
  expect(waits[SELLER_A]).toBeGreaterThan(30);
  expect(waits[SELLER_B]).toBeLessThanOrEqual(30);
  expect(waits[CATALOG]).toBeUndefined();
  expect(offer.sellers.map((seller) => seller.store)).toEqual(["가게A"]);
  expect(offer.compare_url).toBeNull();
});

test("읽은 판매처가 없는데 한도까지 화면을 읽지 못하면 일시 장애로 끝난다", async () => {
  const deps: ToolDeps = {
    read: async (_cdp, _url, _expression, _parse, tab) => {
      await new Promise((resolve) => setTimeout(resolve, tab?.timeoutMs));
      throw new ToolError("NAVER_SHOPPING_UNAVAILABLE");
    },
  };
  await expect(
    prepareOffer(
      ENV,
      { v: 1, title: "두유", sellers: [SELLER_A] },
      deps,
      10,
      20,
    ),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_UNAVAILABLE" });
});
