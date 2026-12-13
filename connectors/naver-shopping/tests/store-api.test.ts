/**
 * 화면 크기와 상품 화면이 따로 부르는 요청의 응답으로 옵션과 적립을 읽는다(2026-12-01 실측의 꼴, 구조만).
 * 실제 네이버 화면이 아니고 상품 이름, 금액, 적립은 합성이다. 실제 주문과 결제는 하지 않는다.
 */
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { afterEach, beforeEach, expect, test } from "bun:test";
import {
  CLICKING,
  OPEN_OPTION_LISTS,
  PRODUCT_SCREEN_OPTIONS,
} from "../src/expressions.ts";
import { createServer } from "../src/server.ts";
import { BROWSER_URL_ENV } from "../src/session.ts";
import { parseBenefits } from "../src/store-api.ts";
import {
  forgetLeftTabs,
  readInTab,
  VIEWPORT,
  workInTab,
  type TabOptions,
} from "../src/tab.ts";
import {
  PLAIN_PRODUCT,
  PRODUCT_URL,
  startFakeShop,
  type FakeShop,
  type ShopConfig,
} from "./fake-shop.ts";

let shop: FakeShop | null = null;
let written: string[] = [];
const originalWrite = process.stderr.write;

beforeEach(() => {
  written = [];
  process.stderr.write = ((chunk: unknown) => {
    written.push(String(chunk));
    return true;
  }) as typeof process.stderr.write;
});

afterEach(() => {
  process.stderr.write = originalWrite;
  shop?.stop();
  shop = null;
  forgetLeftTabs();
});

/** 실측한 상태의 옵션 칸: `optionUsable` 참, `optionStandards` 빈 배열. 조합 칸은 없다. */
const OPTION_PRODUCT = {
  ...PLAIN_PRODUCT,
  salePrice: 20000,
  benefitsView: { discountedSalePrice: 18000 },
  optionUsable: true,
  optionStandards: [],
  productDeliveryInfo: { deliveryFeeType: "PAID", baseFee: 3000 },
};

/** 상품 요청 응답의 옵션 칸(한 단계 조합). 한 값은 품절이다. */
const PRODUCT_API = {
  options: [{ id: 1, optionType: "COMBINATION", groupName: "용량" }],
  optionCombinations: [
    { id: 11, optionName1: "합성 소", price: 0, stockQuantity: 5, regOrder: 1 },
    {
      id: 12,
      optionName1: "합성 대",
      price: 4000,
      stockQuantity: 0,
      regOrder: 2,
    },
  ],
  optionStandards: [],
  supplementProducts: [],
  stockQuantity: 5,
};

/** 넓은 화면에 그려진 드롭다운(값 글 끝에 추가 금액). 상품 요청 응답이 없을 때만 읽는다. */
const SCREEN = {
  required: [{ name: "용량", values: ["합성 소", "합성 대 (+4,000원)"] }],
  supplements: [],
};

/** 혜택 요청 응답. 기본 360 + 판매자 100 + 멤버십 720 + 리뷰 150 + 카드 540 = 1870 이 최대 적립이다. 페이머니·통장은 들지 않는다. */
function benefits(member: boolean | undefined) {
  const result = {
    pointAmountSummary: {
      totalExpectedPoint: 1870,
      adminExpectedPoint: 1770,
      sellerExpectedPoint: 100,
    },
    adminPoint: {
      purchasePoint: { pointKind: "BASE", pointValue: 2, calculatedPoint: 360 },
      reviewPoint: { totalExpectedPoint: 100 },
      membershipPoint: {
        pointKind: "MEMBERSHIP",
        pointValue: 4,
        calculatedPoint: 720,
      },
      nonMembershipCardPoint: {
        pointKind: "NAVER_HYUNDAI_PLCC",
        pointValue: 3,
        maxBenefitValue: 540,
      },
      paymoneyPoint: { pointKind: "PAY_MONEY", pointValue: 0.5 },
      bankbookPoint: { pointKind: "PAY_PASSBOOK", pointValue: 0.5 },
    },
    sellerPoint: {
      purchasePoint: { pointValue: 0, calculatedPoint: 100 },
      reviewPoint: { totalExpectedPoint: 50 },
    },
    ...(member === undefined
      ? {}
      : { userInfo: { isUserMembership: member, isShoppingJoin: true } }),
  };
  return { point: { pointResult: result } };
}

const TAB: TabOptions = { pollMs: 1, optionWaitMs: 40, apiWaitMs: 200 };

const diagnostics = () =>
  written
    .flatMap((chunk) => chunk.split("\n"))
    .filter((line) => line.includes("naver_shopping_diagnostic"))
    .map((line) => JSON.parse(line).naver_shopping_diagnostic);

async function call(
  config: ShopConfig,
  name: string,
  args: Record<string, unknown>,
  tab: TabOptions = TAB,
) {
  shop = startFakeShop(config);
  const client = new Client({ name: "store-api-test", version: "1.0.0" });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  await createServer(
    { [BROWSER_URL_ENV]: shop.url },
    {
      read: readInTab,
      tab,
      resolve: async (raw) => raw,
      checkout: { work: workInTab, tab, resolve: async (raw) => raw },
    },
  ).connect(serverTransport);
  await client.connect(clientTransport);
  const result = await client.callTool({ name, arguments: args });
  return {
    isError: result.isError === true,
    body: JSON.parse((result.content as { text: string }[])[0]!.text),
  };
}

const detail = (config: ShopConfig, tab: TabOptions = TAB) =>
  call(config, "get_product_detail", { url: PRODUCT_URL }, tab);

const methods = () => shop!.cdpLines().map((line) => line.method);
const clicks = () =>
  shop!.cdpLines().filter((line) => CLICKING.has(line.source ?? ""));

test("화면 크기를 걸지 않은 좁은 탭(780px)은 옵션 칸이 없어 옵션을 모르고, 진단 줄에 좁은 모양과 화면 크기를 남긴다(운영 실패 재현)", async () => {
  const { body } = await detail(
    { product: OPTION_PRODUCT, responsive: true, screenOptions: SCREEN },
    { ...TAB, wide: false },
  );
  expect(body.options_unknown).toBe(true);
  expect(methods()).not.toContain("Emulation.setDeviceMetricsOverride");
  expect(diagnostics()).toContainEqual({
    tool: "get_product_detail",
    stage: "parse.options",
    missing: [
      "api_not_loaded",
      "no_option_button",
      "layout_narrow",
      "viewport_780x900",
    ],
  });
  // 좁은 모양에는 열 드롭다운이 없어 열기 식은 누르지 못하고 거짓을 돌려준다.
  expect(shop!.count(OPEN_OPTION_LISTS)).toBe(1);
});

test("탭을 열자마자 이동 전에 화면 크기 1920×1080(배율 1, 모바일 아님)을 걸어 넓은 모양의 화면 드롭다운을 읽는다", async () => {
  const { body } = await detail({
    product: OPTION_PRODUCT,
    responsive: true,
    screenOptions: SCREEN,
  });
  expect(body.options_unknown).toBeUndefined();
  expect(body.options).toEqual([
    {
      name: "용량",
      values: [
        { label: "합성 소", extra_krw: 0, sold_out: null },
        { label: "합성 대", extra_krw: 4000, sold_out: null },
      ],
    },
  ]);
  const order = methods();
  const emulate = order.indexOf("Emulation.setDeviceMetricsOverride");
  expect(emulate).toBeGreaterThanOrEqual(0);
  expect(emulate).toBeLessThan(order.indexOf("Page.navigate"));
  expect(order.indexOf("Network.enable")).toBeLessThan(
    order.indexOf("Page.navigate"),
  );
  const sent = shop!
    .cdpLines()
    .find((line) => line.method === "Emulation.setDeviceMetricsOverride");
  expect(sent).toBeDefined();
  expect(VIEWPORT).toEqual({
    width: 1920,
    height: 1080,
    deviceScaleFactor: 1,
    mobile: false,
  });
  expect(clicks()).toHaveLength(0);
});

test("옵션은 상품 요청 응답의 조합에서 가격과 재고까지 읽고, 화면 드롭다운은 읽지도 누르지도 않는다. 다른 상품 번호의 응답은 쓰지 않는다", async () => {
  const { body } = await detail({
    product: OPTION_PRODUCT,
    responsive: true,
    productApi: PRODUCT_API,
    otherProductApi: {
      ...PRODUCT_API,
      options: [{ id: 9, groupName: "남의 옵션" }],
      optionCombinations: [{ id: 99, optionName1: "남의 값", price: 1 }],
    },
  });
  expect(body.options).toEqual([
    {
      name: "용량",
      values: [
        { label: "합성 소", extra_krw: 0, sold_out: false },
        { label: "합성 대", extra_krw: 4000, sold_out: true },
      ],
    },
  ]);
  // 추가 옵션을 보려고 화면 드롭다운을 한 번 읽기만 한다. 그려진 추가 옵션이 없으면 `supplements` 도 없다.
  expect(shop!.count(PRODUCT_SCREEN_OPTIONS)).toBe(1);
  expect(body.supplements).toBeUndefined();
  expect(clicks()).toHaveLength(0);
});

test("필수 옵션을 상품 요청 응답에서 읽어도 화면 드롭다운의 추가 옵션은 누르지 않고 함께 낸다. 상태에 상품이 없어 응답이 상품 전체여도 같다", async () => {
  for (const [product, productApi] of [
    [OPTION_PRODUCT, PRODUCT_API],
    [null, API_ONLY_PRODUCT],
  ] as const) {
    const { body } = await detail({
      product,
      productApi,
      screenOptions: {
        required: SCREEN.required,
        supplements: [{ name: "함께 사요", values: ["합성 받침 (+2,000원)"] }],
      },
    });
    expect(body.options[0].values[1]).toEqual({
      label: "합성 대",
      extra_krw: 4000,
      sold_out: true,
    });
    expect(body.supplements).toEqual([
      {
        name: "함께 사요",
        values: [{ label: "합성 받침", extra_krw: 2000, sold_out: null }],
      },
    ]);
    expect(clicks()).toHaveLength(0);
    shop!.stop();
  }
});

test("주문서 준비도 상품 요청 응답의 조합으로 고른 옵션의 추가 금액과 품절을 맞춘다", async () => {
  const config: ShopConfig = {
    product: OPTION_PRODUCT,
    responsive: true,
    productApi: PRODUCT_API,
  };
  const prepared = await call(config, "prepare_checkout", {
    v: 1,
    tool: "fill_checkout",
    args: { url: PRODUCT_URL, options: ["합성 소"], quantity: 2 },
  });
  expect(prepared.body.summary.itemAmountKrw).toBe(36000);
  expect(prepared.body.summary.expectedTotalKrw).toBe(39000);
  shop!.stop();
  const soldOut = await call(config, "prepare_checkout", {
    v: 1,
    tool: "fill_checkout",
    args: { url: PRODUCT_URL, options: ["합성 대"], quantity: 1 },
  });
  expect(soldOut.body).toEqual({
    error: { code: "NAVER_SHOPPING_SOLD_OUT" },
  });
});

test("멤버십 회원이면 기본·판매자·멤버십 적립을 꼭 받는 적립으로 더해 체감가를 내고, 나머지는 조건과 함께 따로 보인다", async () => {
  const { body } = await detail({
    product: OPTION_PRODUCT,
    productApi: PRODUCT_API,
    benefitsApi: benefits(true),
  });
  expect(body.price_krw).toBe(18000);
  expect(body.benefits).toEqual({
    sure_points_krw: 1180,
    sure: [
      { kind: "naver_pay_purchase", amount_krw: 360, rate_percent: 2 },
      { kind: "seller_purchase", amount_krw: 100, rate_percent: 0 },
      { kind: "membership", amount_krw: 720, rate_percent: 4 },
    ],
    conditional: [
      {
        kind: "review",
        amount_krw: 150,
        rate_percent: null,
        condition: "리뷰를 쓰면 받는다",
      },
      {
        kind: "card",
        amount_krw: 540,
        rate_percent: 3,
        condition: "네이버 현대카드로 결제하면 받는다",
      },
      {
        kind: "pay_money",
        amount_krw: null,
        rate_percent: 0.5,
        condition: "네이버페이 머니로 결제하면 받는다",
      },
      {
        kind: "bankbook",
        amount_krw: null,
        rate_percent: 0.5,
        condition: "네이버페이 통장으로 결제하면 받는다",
      },
    ],
    max_points_krw: 1870,
    membership: true,
  });
  expect(body.effective_price_krw).toBe(18000 - 1180);
});

test("멤버십 회원이 아니거나 회원인지 모르면 멤버십 적립은 조건부 적립이고 체감가에 넣지 않는다", async () => {
  for (const member of [false, undefined]) {
    const { body } = await detail({
      product: OPTION_PRODUCT,
      productApi: PRODUCT_API,
      benefitsApi: benefits(member),
    });
    expect(body.benefits.sure_points_krw).toBe(460);
    expect(body.benefits.membership).toBe(member ?? null);
    expect(
      body.benefits.conditional.find(
        (point: { kind: string }) => point.kind === "membership",
      ),
    ).toEqual({
      kind: "membership",
      amount_krw: 720,
      rate_percent: 4,
      condition:
        member === false
          ? "네이버플러스 멤버십 회원이면 받는다"
          : "네이버플러스 멤버십 회원이면 받는다(회원인지 확인하지 못했다)",
    });
    expect(body.effective_price_krw).toBe(18000 - 460);
    shop!.stop();
  }
});

test("혜택 요청 응답이 오지 않으면 적립과 체감가는 null 이고 진단 줄에 그 까닭만 남긴다", async () => {
  const result = await detail({ product: PLAIN_PRODUCT });
  expect(result).toMatchObject({
    isError: false,
    body: { benefits: null, effective_price_krw: null },
  });
  expect(diagnostics()).toEqual([
    {
      tool: "get_product_detail",
      stage: "parse.benefits",
      missing: ["benefits_not_loaded"],
    },
  ]);
});

test("적립 결과나 기본 구매 적립 금액이 없는 응답은 적립을 지어내지 않는다", () => {
  expect(parseBenefits(undefined)).toBeNull();
  expect(parseBenefits({ point: { pointResult: null } })).toBeNull();
  expect(
    parseBenefits({ point: { pointResult: { adminPoint: {} } } }),
  ).toBeNull();
  // `optimalDiscountResult.pointResult` 도 같은 꼴이라 `point` 가 없으면 그것을 읽는다.
  const fallback = parseBenefits({
    optimalDiscountResult: benefits(true).point,
  });
  expect(fallback?.sure_points_krw).toBe(1180);
});

/**
 * 상태에 상품 칸이 없는 화면에서 상품 요청 응답만 상품을 갖는 꼴(2026-12-13 실측, 구조만). 이름과 금액은 합성이다.
 * 실측 응답은 `PRODUCT` 의 칸 이름을 그대로 쓰고, `id` 가 주소의 상품 번호, `productNo` 는 다른 번호였다.
 */
const API_ONLY_PRODUCT = {
  id: "123",
  productNo: "987",
  name: "합성 반팔",
  dispName: "합성 반팔",
  channel: { channelName: "합성몰" },
  salePrice: 11000,
  benefitsView: { discountedSalePrice: 4900 },
  productStatusType: "SALE",
  optionUsable: true,
  productDeliveryInfo: { deliveryFeeType: "PAID", baseFee: 2500 },
  // 옵션 칸과 상품 재고(`stockQuantity`)는 옵션 테스트의 응답과 같다.
  ...PRODUCT_API,
};

/** 옵션 없는 브랜드스토어 상품의 응답(무료 배송, 지역 추가 배송비 있음). */
const API_ONLY_PLAIN = {
  id: "123",
  productNo: "987",
  name: "합성 생수",
  channel: { channelName: "합성 공식스토어" },
  salePrice: 17500,
  benefitsView: { discountedSalePrice: 12600 },
  productStatusType: "SALE",
  optionUsable: false,
  stockQuantity: 100,
  productDeliveryInfo: {
    deliveryFeeType: "FREE",
    baseFee: 0,
    area2ExtraFee: 5000,
  },
};

const BRAND_URL = "https://brand.naver.com/shop/products/123";

test("상태에 상품 칸이 없으면 화면이 받은 상품 요청 응답에서 이름, 가격, 배송비, 옵션 조합을 읽고 아무것도 누르지 않는다(2026-12-13 실측 재현)", async () => {
  const { isError, body } = await detail({
    product: null,
    productApi: API_ONLY_PRODUCT,
    otherProductApi: { ...API_ONLY_PLAIN, id: "9123", name: "남의 상품" },
  });
  expect(isError).toBe(false);
  expect(body.title).toBe("합성 반팔");
  expect(body.store).toBe("합성몰");
  expect(body.price_krw).toBe(4900);
  expect(body.shipping).toEqual({
    fee_krw: 2500,
    free_over_krw: null,
    regional_extra: false,
  });
  expect(body.options).toEqual([
    {
      name: "용량",
      values: [
        { label: "합성 소", extra_krw: 0, sold_out: false },
        { label: "합성 대", extra_krw: 4000, sold_out: true },
      ],
    },
  ]);
  expect(body.options_unknown).toBeUndefined();
  expect(clicks()).toHaveLength(0);
  expect(shop!.count(OPEN_OPTION_LISTS)).toBe(0);
});

test("브랜드스토어의 옵션 없는 상품도 상태에 상품이 없으면 상품 요청 응답으로 읽는다(무료 배송, 지역 추가 배송비)", async () => {
  const { isError, body } = await call(
    { product: null, productApi: API_ONLY_PLAIN },
    "get_product_detail",
    { url: BRAND_URL },
  );
  expect(isError).toBe(false);
  expect(body.title).toBe("합성 생수");
  expect(body.price_krw).toBe(12600);
  expect(body.options).toEqual([]);
  expect(body.shipping).toEqual({
    fee_krw: 0,
    free_over_krw: null,
    regional_extra: true,
  });
  expect(body.naver_pay_buy).toBe(true);
});

test("상태에 상품이 없고 그 상품 번호의 응답도 없으면 다른 상품의 응답을 쓰지 않고 상품 없음으로 끝난다", async () => {
  const { body } = await detail({
    product: null,
    otherProductApi: { ...API_ONLY_PLAIN, id: "9123" },
  });
  expect(body).toEqual({ error: { code: "NAVER_SHOPPING_NOT_FOUND" } });
  expect(
    diagnostics().some(
      (line: { stage: string }) => line.stage === "parse.not_found",
    ),
  ).toBe(true);
});

test("응답에도 옵션이 없으면 화면 드롭다운으로 넘어가고, 드롭다운을 연 뒤 상태가 계속 비어도 상품 없음이 아니라 옵션 미확인으로 끝난다", async () => {
  const noOptions = {
    ...API_ONLY_PRODUCT,
    options: [],
    optionCombinations: [],
  };
  const fromScreen = await detail({
    product: null,
    productApi: noOptions,
    screenOptions: SCREEN,
  });
  expect(fromScreen.body.options[0].values[1]).toEqual({
    label: "합성 대",
    extra_krw: 4000,
    sold_out: null,
  });
  shop!.stop();
  const unknown = await detail({ product: null, productApi: noOptions });
  expect(unknown.body.title).toBe("합성 반팔");
  expect(unknown.body.options_unknown).toBe(true);
  expect(diagnostics()).toContainEqual({
    tool: "get_product_detail",
    stage: "parse.options",
    missing: ["api_not_loaded", "options_not_loaded"],
  });
});

test("주문서 준비도 상태에 상품이 없으면 상품 요청 응답의 가격과 조합으로 금액을 맞춘다", async () => {
  const { body } = await call(
    { product: null, productApi: API_ONLY_PRODUCT },
    "prepare_checkout",
    {
      v: 1,
      tool: "fill_checkout",
      args: { url: PRODUCT_URL, options: ["합성 대"], quantity: 1 },
    },
  );
  expect(body).toEqual({ error: { code: "NAVER_SHOPPING_SOLD_OUT" } });
  shop!.stop();
  const prepared = await call(
    { product: null, productApi: API_ONLY_PRODUCT },
    "prepare_checkout",
    {
      v: 1,
      tool: "fill_checkout",
      args: { url: PRODUCT_URL, options: ["합성 소"], quantity: 2 },
    },
  );
  expect(prepared.body.summary.itemAmountKrw).toBe(9800);
  expect(prepared.body.summary.expectedTotalKrw).toBe(12300);
});
