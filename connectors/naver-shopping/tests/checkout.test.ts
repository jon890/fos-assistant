import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { afterEach, expect, test } from "bun:test";
import {
  CLICKING,
  EXPRESSIONS,
  OPEN_OPTION_LISTS,
  ORDER_SHEET_AMOUNT,
  ORDER_SHEET_ITEMS,
  PAGE_PROBE,
  PRODUCT_STATE,
  READY_STATE,
} from "../src/expressions.ts";
import { compare, hasOption } from "../src/fill-split.ts";
import { createServer } from "../src/server.ts";
import { BROWSER_URL_ENV } from "../src/session.ts";
import {
  forgetLeftTabs,
  readInTab,
  workInTab,
  type TabOptions,
} from "../src/tab.ts";
import {
  approvalEnv,
  PLAIN_PRODUCT,
  PRODUCT_URL,
  SHEET_URL,
  startFakeShop,
  type FakeShop,
  type ShopConfig,
} from "./fake-shop.ts";

let shop: FakeShop | null = null;
afterEach(() => {
  shop?.stop();
  shop = null;
  forgetLeftTabs();
});

const TAB: TabOptions = { pollMs: 1, optionWaitMs: 30, apiWaitMs: 30 };
const FAST = { work: workInTab, tab: TAB, stepMs: 1, waitMs: 150 };

async function call(
  config: ShopConfig,
  name: string,
  args: Record<string, unknown>,
  checkoutTab = TAB,
) {
  shop = startFakeShop(config);
  const env: Record<string, string | undefined> = {
    [BROWSER_URL_ENV]: shop.url,
  };
  const client = new Client({ name: "checkout-test", version: "1.0.0" });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  await createServer(env, {
    read: readInTab,
    tab: TAB,
    checkout: { work: workInTab, tab: checkoutTab },
    fill: FAST,
  }).connect(serverTransport);
  await client.connect(clientTransport);
  const result = await client.callTool({ name, arguments: args });
  const text = (result.content as { text: string }[])[0]!.text;
  let body: any = text;
  try {
    body = JSON.parse(text);
  } catch {
    // 서버 스키마가 막은 인자는 SDK 의 평문 오류다.
  }
  return { isError: result.isError === true, body, env };
}

const prepare = (config: ShopConfig, args: Record<string, unknown>) =>
  call(config, "prepare_checkout", { v: 1, tool: "fill_checkout", args });

/** 승인한 실행처럼 원문과 ticket env 를 넣고 채우기를 부른다. 원문은 `args` 그대로다. */
async function fill(
  config: ShopConfig,
  args: Record<string, unknown>,
  approvalArgs: unknown = args,
) {
  shop = startFakeShop(config);
  const env: Record<string, string | undefined> = {
    [BROWSER_URL_ENV]: shop.url,
    ...approvalEnv(approvalArgs, shop.claimUrl),
  };
  const client = new Client({ name: "checkout-test", version: "1.0.0" });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  await createServer(env, {
    read: readInTab,
    fill: FAST,
  }).connect(serverTransport);
  await client.connect(clientTransport);
  const result = await client.callTool({
    name: "fill_checkout",
    arguments: args,
  });
  return {
    isError: result.isError === true,
    body: JSON.parse((result.content as { text: string }[])[0]!.text),
    env,
    client,
  };
}

const PLAIN_ARGS = {
  checkout: 1,
  url: PRODUCT_URL,
  optionLabels: [],
  quantity: 1,
  expectedTotalKrw: 3400,
};

/** 옵션 둘(색, 크기)이 있는 상품. 처음 상태에는 옵션이 없고 드롭다운을 열면 실린다. */
const OPTION_PRODUCT = {
  ...PLAIN_PRODUCT,
  optionUsable: true,
  salePrice: 10000,
  productDeliveryInfo: {
    deliveryFeeType: "PAID",
    baseFee: 3000,
    freeConditionalAmount: 30000,
    area2ExtraFee: 5000,
  },
};
const OPENED_PRODUCT = {
  ...OPTION_PRODUCT,
  options: [{ groupName: "색" }, { groupName: "크기" }],
  optionCombinations: [
    { optionName1: "검정", optionName2: "L", price: 1000, stockQuantity: 5 },
    { optionName1: "검정", optionName2: "M", price: 0, stockQuantity: 0 },
    { optionName1: "흰색", optionName2: "L", price: 0, stockQuantity: 3 },
  ],
};

/**
 * 표준옵션(색상·사이즈) 상품. 2026-11-16 실측 모양(구조만): 처음 상태에 `optionStandards` 가 있고 항목에 가격·재고 칸이 없으며
 * `optionCombinations` 가 없다. 상품 칸에 전체 재고(`stockQuantity`)가 있다.
 */
const STANDARD_PRODUCT = {
  ...OPTION_PRODUCT,
  stockQuantity: 40,
  optionStandards: [
    { optionGroupName: "색상", optionName: "검정", imageInfo: null },
    { optionGroupName: "색상", optionName: "흰색", imageInfo: null },
    { optionGroupName: "사이즈", optionName: "M", imageInfo: null },
    { optionGroupName: "사이즈", optionName: "L", imageInfo: null },
  ],
};

test("옵션 없는 상품의 준비는 카드 요약과 실행 원문을 만들고 누르지 않으며 탭을 닫는다", async () => {
  const { isError, body } = await prepare(
    { product: PLAIN_PRODUCT },
    { url: `${PRODUCT_URL}?NaPm=x`, options: [], quantity: 1 },
  );
  expect(isError).toBe(false);
  expect(body).toEqual({
    v: 1,
    executionArgs: {
      checkout: 1,
      url: PRODUCT_URL,
      optionLabels: [],
      quantity: 1,
      expectedTotalKrw: 3400,
    },
    summary: {
      kind: "CHECKOUT",
      title: "합성 상품",
      store: "합성몰",
      options: [],
      quantity: 1,
      itemAmountKrw: 500,
      shippingFeeKrw: 2900,
      expectedTotalKrw: 3400,
      regionalExtraFee: false,
      url: PRODUCT_URL,
    },
  });
  for (const source of CLICKING) expect(shop!.count(source)).toBe(0);
  expect(shop!.log).toContainEqual({
    kind: "http",
    line: "GET /json/close/TAB1",
  });
});

test("옵션 있는 상품의 준비는 드롭다운을 한 번만 열고 조합 하나로 맞춰 무료 조건과 지역 추가 배송비를 반영한다", async () => {
  const { isError, body } = await prepare(
    { product: OPTION_PRODUCT, productAfterOpen: OPENED_PRODUCT },
    { url: PRODUCT_URL, options: ["검정", "L"], quantity: 3 },
  );
  expect(isError).toBe(false);
  expect(body.summary).toMatchObject({
    options: [
      { name: "색", value: "검정" },
      { name: "크기", value: "L" },
    ],
    itemAmountKrw: 33000,
    shippingFeeKrw: 0,
    expectedTotalKrw: 33000,
    regionalExtraFee: true,
  });
  expect(body.executionArgs.optionLabels).toEqual(["검정", "L"]);
  // 읽기 도구의 누르기는 옵션 드롭다운 열기 하나뿐이고 한 번만 불린다.
  const clicks = shop!
    .cdpLines()
    .filter((line) => CLICKING.has(line.source ?? ""));
  expect(clicks.map((line) => line.source)).toEqual([OPEN_OPTION_LISTS]);
});

test("기본 배송비를 읽지 못하면 예상 합계를 만들어 승인 카드를 띄우지 않는다", async () => {
  const { isError, body } = await prepare(
    {
      product: {
        ...PLAIN_PRODUCT,
        productDeliveryInfo: { deliveryFeeType: "PAID" },
      },
    },
    { url: PRODUCT_URL, options: [], quantity: 1 },
  );
  expect(isError).toBe(true);
  expect(body).toMatchObject({
    error: { code: "NAVER_SHOPPING_PREPARE_PRICE_UNREADABLE" },
  });
});

for (const [name, options, code] of [
  ["맞는 조합이 없음", ["빨강", "L"], "NAVER_SHOPPING_OPTION_MISMATCH"],
  ["단계 수가 다름", ["검정"], "NAVER_SHOPPING_OPTION_MISMATCH"],
  ["품절 조합", ["검정", "M"], "NAVER_SHOPPING_SOLD_OUT"],
] as const) {
  test(`준비는 ${name}이면 카드 없이 ${code} 로 거절한다`, async () => {
    const { isError, body } = await prepare(
      { product: OPTION_PRODUCT, productAfterOpen: OPENED_PRODUCT },
      { url: PRODUCT_URL, options, quantity: 1 },
    );
    expect(isError).toBe(true);
    expect(body).toEqual({ error: { code } });
  });
}

test("준비는 드롭다운을 열어도 옵션을 읽지 못하면 PREPARE_PRICE_UNREADABLE, 판매 중이 아니면 NOT_BUYABLE 이다", async () => {
  let result = await prepare(
    { product: OPTION_PRODUCT },
    { url: PRODUCT_URL, options: ["검정"], quantity: 1 },
  );
  expect(result.body).toMatchObject({
    error: { code: "NAVER_SHOPPING_PREPARE_PRICE_UNREADABLE" },
    message: expect.stringContaining("작업 지식"),
  });
  expect(shop!.count(OPEN_OPTION_LISTS)).toBe(1);
  shop!.stop();
  result = await prepare(
    { product: { ...PLAIN_PRODUCT, productStatusType: "OUTOFSTOCK" } },
    { url: PRODUCT_URL, options: [], quantity: 1 },
  );
  expect(result.body).toEqual({
    error: { code: "NAVER_SHOPPING_NOT_BUYABLE" },
  });
});

test("좁은 상품 화면에서 준비가 막히면 폭과 우회 안내만 낸다", async () => {
  const result = await call(
    { responsive: true, product: OPTION_PRODUCT },
    "prepare_checkout",
    {
      v: 1,
      tool: "fill_checkout",
      args: { url: PRODUCT_URL, options: ["검정"], quantity: 1 },
    },
    { ...TAB, wide: false },
  );
  expect(result.body).toMatchObject({
    error: {
      code: "NAVER_SHOPPING_PREPARE_PRICE_UNREADABLE",
      viewport_width: 780,
      narrow_layout: true,
    },
    message: expect.stringContaining("작업 지식"),
  });
  expect(shop!.log.filter((line) => line.kind === "claim")).toHaveLength(0);
});

test("준비는 스토어가 아닌 주소와 범위를 넘는 수량을 탭 없이 거절한다", async () => {
  for (const args of [
    {
      url: "https://search.shopping.naver.com/catalog/1",
      options: [],
      quantity: 1,
    },
    { url: PRODUCT_URL, options: [], quantity: 100 },
  ]) {
    const { isError, body } = await prepare({ product: PLAIN_PRODUCT }, args);
    expect(isError).toBe(true);
    expect(["NAVER_SHOPPING_INVALID_INPUT", undefined]).toContain(
      body.error?.code,
    );
    expect(
      shop!.log.some(
        (line) => line.kind === "http" && line.line.includes("/json/new"),
      ),
    ).toBe(false);
    shop!.stop();
  }
});

test("준비가 로그인 화면을 만나면 넘기기 칸 없는 오류로 끝내고 그 탭을 남긴다", async () => {
  const { isError, body } = await prepare(
    { product: PLAIN_PRODUCT, landing: "login" },
    { url: PRODUCT_URL, options: [], quantity: 1 },
  );
  expect(isError).toBe(true);
  expect(body).toEqual({ error: { code: "NAVER_SHOPPING_LOGIN_REQUIRED" } });
  expect(
    shop!.log.some(
      (line) => line.kind === "http" && line.line.includes("/json/close/"),
    ),
  ).toBe(false);
});

test("상품 정보 읽기의 누르기는 옵션이 있는데 비었을 때만 드롭다운 열기 한 번이다", async () => {
  let result = await call({ product: PLAIN_PRODUCT }, "get_product_detail", {
    url: PRODUCT_URL,
  });
  expect(result.isError).toBe(false);
  for (const source of CLICKING) expect(shop!.count(source)).toBe(0);
  shop!.stop();
  result = await call(
    { product: OPTION_PRODUCT, productAfterOpen: OPENED_PRODUCT },
    "get_product_detail",
    { url: PRODUCT_URL },
  );
  expect(
    result.body.options.map((group: { name: string }) => group.name),
  ).toEqual(["색", "크기"]);
  expect(result.body.options_unknown).toBeUndefined();
  const clicks = shop!
    .cdpLines()
    .filter((line) => CLICKING.has(line.source ?? ""));
  expect(clicks.map((line) => line.source)).toEqual([OPEN_OPTION_LISTS]);
});

test("고른 사이즈 재고를 읽지 못해도 준비는 표시된 가격과 배송비로 예상 합계를 낸다", async () => {
  const detail = await call(
    { product: STANDARD_PRODUCT },
    "get_product_detail",
    { url: PRODUCT_URL },
  );
  expect(detail.isError).toBe(false);
  expect(detail.body.options[1]).toMatchObject({
    name: "사이즈",
    values: expect.arrayContaining([
      { label: "L", extra_krw: null, sold_out: null },
    ]),
  });
  shop!.stop();
  const { isError, body } = await prepare(
    { product: STANDARD_PRODUCT },
    { url: PRODUCT_URL, options: ["흰색", "L"], quantity: 2 },
  );
  expect(isError).toBe(false);
  expect(body.summary).toMatchObject({
    options: [
      { name: "색상", value: "흰색" },
      { name: "사이즈", value: "L" },
    ],
    itemAmountKrw: 20000,
    shippingFeeKrw: 3000,
    expectedTotalKrw: 23000,
  });
  expect(body.executionArgs.optionLabels).toEqual(["흰색", "L"]);
  for (const source of CLICKING) expect(shop!.count(source)).toBe(0);
});

for (const [name, config, options, code] of [
  ["묶음 차례가 다름", {}, ["L", "흰색"], "NAVER_SHOPPING_OPTION_MISMATCH"],
  ["없는 값", {}, ["빨강", "L"], "NAVER_SHOPPING_OPTION_MISMATCH"],
  ["단계 수가 다름", {}, ["흰색"], "NAVER_SHOPPING_OPTION_MISMATCH"],
  [
    "상품 전체 재고가 0",
    { stockQuantity: 0 },
    ["흰색", "L"],
    "NAVER_SHOPPING_SOLD_OUT",
  ],
] as const) {
  test(`표준옵션 상품의 준비는 ${name}이면 카드 없이 ${code} 로 거절한다`, async () => {
    const { isError, body } = await prepare(
      { product: { ...STANDARD_PRODUCT, ...config } },
      { url: PRODUCT_URL, options, quantity: 1 },
    );
    expect(isError).toBe(true);
    expect(body).toEqual({ error: { code } });
  });
}

test("표준옵션 상품의 정보 읽기는 누르지 않고 묶음을 낸다", async () => {
  const result = await call(
    { product: STANDARD_PRODUCT },
    "get_product_detail",
    {
      url: PRODUCT_URL,
    },
  );
  expect(
    result.body.options.map((group: { name: string }) => group.name),
  ).toEqual(["색상", "사이즈"]);
  expect(result.body.options_unknown).toBeUndefined();
  for (const source of CLICKING) expect(shop!.count(source)).toBe(0);
});

/** 채우기 기록의 주요 단계를 차례대로 낸다. */
function steps(fake: FakeShop) {
  const names = new Map<string, string>([
    [PRODUCT_STATE, "price"],
    [ORDER_SHEET_AMOUNT, "amount"],
  ]);
  const out: string[] = [];
  for (const line of fake.log) {
    const step =
      line.kind === "claim"
        ? "claim"
        : line.kind === "cdp"
          ? names.get(line.source ?? "")
          : undefined;
    if (step && out.at(-1) !== step) out.push(step);
  }
  return out;
}

/**
 * 누르기·입력 명령과 함수 선언 호출이 없고 식이 모두 상수이며, 주문서 화면에서는 준비 상태·화면 분류·금액 읽기만 불렀다.
 * 주문서까지 가는 누르기는 비서가 화면 도구로 한다. 옵션 없는 상품이라 옵션 드롭다운 열기도 부르지 않는다.
 */
function expectSafe(fake: FakeShop) {
  for (const line of fake.cdpLines()) {
    expect(line.method.startsWith("Input.")).toBe(false);
    expect(line.method).not.toBe("Runtime.callFunctionOn");
    if (line.method === "Runtime.evaluate")
      expect(EXPRESSIONS.has(line.source!)).toBe(true);
    expect(CLICKING.has(line.source ?? "")).toBe(false);
    if (line.screen === "sheet" && line.source !== undefined)
      expect([
        READY_STATE,
        PAGE_PROBE,
        ORDER_SHEET_AMOUNT,
        ORDER_SHEET_ITEMS,
      ]).toContain(line.source);
  }
}

test("단계를 적지 않은 옛 요청도 start 처럼 가격을 다시 보고 claim 한 뒤 아무것도 누르지 않고 상품 탭을 넘긴다", async () => {
  const { isError, body } = await fill({ product: PLAIN_PRODUCT }, PLAIN_ARGS);
  expect(isError).toBe(false);
  expect(body).toEqual({ status: "NAVIGATE", tab: "TAB1" });
  expect(steps(shop!)).toEqual(["price", "claim"]);
  expect(shop!.log.filter((line) => line.kind === "claim")).toHaveLength(1);
  expect(shop!.tabs.has("TAB1")).toBe(true);
  expectSafe(shop!);
});

test("claim 이 거절되면 CLAIM_REJECTED 로 끝내며 탭을 닫는다", async () => {
  const { isError, body } = await fill(
    { product: PLAIN_PRODUCT, claimStatus: 409 },
    PLAIN_ARGS,
  );
  expect(isError).toBe(true);
  expect(body).toEqual({ error: { code: "NAVER_SHOPPING_CLAIM_REJECTED" } });
  expect(shop!.tabs.has("TAB1")).toBe(false);
  expectSafe(shop!);
});

test("다시 계산한 예상 합계가 승인보다 크면 claim 없이 PRICE_CHANGED 다", async () => {
  const { body } = await fill(
    { product: { ...PLAIN_PRODUCT, salePrice: 600 } },
    PLAIN_ARGS,
  );
  expect(body).toEqual({ error: { code: "NAVER_SHOPPING_PRICE_CHANGED" } });
  expect(shop!.log.some((line) => line.kind === "claim")).toBe(false);
});

test("claim 전에 로그인 화면이면 claim 없이 탭을 남긴 넘기기 결과다", async () => {
  const { isError, body } = await fill(
    { product: PLAIN_PRODUCT, landing: "login" },
    PLAIN_ARGS,
  );
  expect(isError).toBe(false);
  expect(body).toMatchObject({
    status: "HUMAN_ACTION_REQUIRED",
    handoff: {
      code: "NAVER_SHOPPING_LOGIN_REQUIRED",
      need: "login",
      tab: "TAB1",
    },
    resume: { step: "start" },
  });
  expect(shop!.log.some((line) => line.kind === "claim")).toBe(false);
});

/** 같은 가짜 상점에서 채우기를 한 번 더 부른다. 이어 가기면 Control Plane 이 넘기는 탭과 단계 env 를 더한다. */
async function fillAgain(args: Record<string, unknown>, resume?: string) {
  const env: Record<string, string | undefined> = {
    [BROWSER_URL_ENV]: shop!.url,
    ...approvalEnv(args, shop!.claimUrl),
    ...(resume === undefined ? {} : { FOS_APPROVAL_RESUME_JSON: resume }),
  };
  const client = new Client({ name: "checkout-test", version: "1.0.0" });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  await createServer(env, { read: readInTab, fill: FAST }).connect(
    serverTransport,
  );
  await client.connect(clientTransport);
  const result = await client.callTool({
    name: "fill_checkout",
    arguments: args,
  });
  return {
    isError: result.isError === true,
    body: JSON.parse((result.content as { text: string }[])[0]!.text),
  };
}

test("로그아웃 상태면 claim 전에 그 탭을 로그인 화면으로 옮겨 넘기고, 옛 단계 product 의 이어 가기도 그 탭에서 start 로 돈다", async () => {
  const config: ShopConfig = { product: PLAIN_PRODUCT, loggedIn: false };
  const first = await fill(config, PLAIN_ARGS);
  expect(first.isError).toBe(false);
  expect(first.body).toMatchObject({
    status: "HUMAN_ACTION_REQUIRED",
    handoff: {
      code: "NAVER_SHOPPING_LOGIN_REQUIRED",
      need: "login",
      tab: "TAB1",
    },
    resume: { step: "start" },
  });
  expect(shop!.log.some((line) => line.kind === "claim")).toBe(false);
  expect(shop!.tabs.get("TAB1")?.screen).toBe("login");

  // 사람이 로그인했다. 옛 채우기가 남긴 승인처럼 단계 product 로 다시 부른다.
  config.loggedIn = true;
  const before = shop!.log.length;
  const resumed = await fillAgain(
    PLAIN_ARGS,
    JSON.stringify({ tab: "TAB1", step: "product" }),
  );
  expect(resumed.isError).toBe(false);
  expect(resumed.body).toEqual({ status: "NAVIGATE", tab: "TAB1" });
  const later = shop!.log.slice(before);
  // 새 탭을 열지 않고 남긴 탭에 붙는다. claim 은 한 번이다.
  expect(
    later.some(
      (line) => line.kind === "http" && line.line.startsWith("PUT /json/new"),
    ),
  ).toBe(false);
  expect(later.filter((line) => line.kind === "claim")).toHaveLength(1);
  expect(shop!.log.filter((line) => line.kind === "claim")).toHaveLength(1);
  expectSafe(shop!);
});

test("이어 가다 다시 로그인 화면이면 같은 탭으로 다시 넘기고 claim 하지 않는다", async () => {
  const config: ShopConfig = { product: PLAIN_PRODUCT, loggedIn: false };
  await fill(config, PLAIN_ARGS);
  const again = await fillAgain(
    PLAIN_ARGS,
    JSON.stringify({ tab: "TAB1", step: "product" }),
  );
  expect(again.body).toMatchObject({
    status: "HUMAN_ACTION_REQUIRED",
    handoff: { need: "login", tab: "TAB1" },
    resume: { step: "start" },
  });
  expect(shop!.log.some((line) => line.kind === "claim")).toBe(false);
});

test("이어 갈 탭이 사라졌으면 claim 없이 TAB_GONE 이고, 모양이 틀린 이어 가기는 거절한다", async () => {
  await fill({ product: PLAIN_PRODUCT, loggedIn: false }, PLAIN_ARGS);
  shop!.tabs.delete("TAB1");
  const gone = await fillAgain(
    PLAIN_ARGS,
    JSON.stringify({ tab: "TAB1", step: "product" }),
  );
  expect(gone).toEqual({
    isError: true,
    body: { error: { code: "NAVER_SHOPPING_TAB_GONE" } },
  });
  for (const raw of [
    JSON.stringify({ step: "sheet" }),
    JSON.stringify({ step: "product" }),
    JSON.stringify({ tab: "TAB1", step: "agent" }),
    JSON.stringify({ tab: "../x", step: "product" }),
    JSON.stringify({ tab: "TAB1", step: "product", extra: 1 }),
    "not json",
  ]) {
    const rejected = await fillAgain(PLAIN_ARGS, raw);
    expect(rejected.body).toEqual({
      error: { code: "NAVER_SHOPPING_CLAIM_REJECTED" },
    });
  }
  expect(shop!.log.some((line) => line.kind === "claim")).toBe(false);
});

test("실행 원문이 인자와 다르면 탭을 열지 않고 거절하고, 권한은 한 번만 쓴다", async () => {
  const { isError, body, client } = await fill(
    { product: PLAIN_PRODUCT },
    PLAIN_ARGS,
    { ...PLAIN_ARGS, expectedTotalKrw: 999999 },
  );
  expect(isError).toBe(true);
  expect(body).toEqual({ error: { code: "NAVER_SHOPPING_CLAIM_REJECTED" } });
  expect(
    shop!.log.some(
      (line) => line.kind === "http" && line.line.includes("/json/new"),
    ),
  ).toBe(false);
  const again = await client.callTool({
    name: "fill_checkout",
    arguments: PLAIN_ARGS,
  });
  expect(JSON.parse((again.content as { text: string }[])[0]!.text)).toEqual({
    error: { code: "NAVER_SHOPPING_CLAIM_REJECTED" },
  });
});

test("서버를 만들면 권한 env 를 지운다", async () => {
  const { env } = await fill({ product: PLAIN_PRODUCT }, PLAIN_ARGS);
  expect(
    Object.keys(env).filter((key) => key.startsWith("FOS_APPROVAL_")),
  ).toEqual([]);
});

// 나눈 흐름(purchase-flow 설계 「PR1 주문서 채우기를 둘로 나눈다」). Control Plane 이 단계를 적어 보낸다.
const START = JSON.stringify({ step: "start" });
const sheetOf = (tab: string) => JSON.stringify({ tab, step: "sheet" });

/** 비서가 그 탭에서 주문서까지 간 것처럼 탭을 주문서로 옮긴다. */
function reachSheet(tab: string) {
  const found = shop!.tabs.get(tab)!;
  found.screen = "sheet";
  found.href = SHEET_URL;
}

test("start 는 가격을 다시 보고 claim 한 뒤 구매하기를 누르지 않고 상품 탭을 남겨 NAVIGATE 로 끝난다", async () => {
  shop = startFakeShop({ product: PLAIN_PRODUCT });
  const started = await fillAgain(PLAIN_ARGS, START);
  expect(started).toEqual({
    isError: false,
    body: { status: "NAVIGATE", tab: "TAB1" },
  });
  expect(steps(shop!)).toEqual(["price", "claim"]);
  for (const clicking of CLICKING) expect(shop!.count(clicking)).toBe(0);
  expect(shop!.tabs.has("TAB1")).toBe(true);
  expectSafe(shop!);
});

test("start 에서 다시 계산한 합계가 승인보다 크면 claim 없이 PRICE_CHANGED 다", async () => {
  shop = startFakeShop({ product: PLAIN_PRODUCT });
  const started = await fillAgain(
    { ...PLAIN_ARGS, expectedTotalKrw: 3399 },
    START,
  );
  expect(started.body).toEqual({
    error: { code: "NAVER_SHOPPING_PRICE_CHANGED" },
  });
  expect(shop!.log.some((line) => line.kind === "claim")).toBe(false);
});

test("start 가 로그인 화면에서 멈추면 이어 갈 단계도 start 이고, 그 탭에서 다시 하면 claim 한 번으로 NAVIGATE 다", async () => {
  const config: ShopConfig = { product: PLAIN_PRODUCT, loggedIn: false };
  shop = startFakeShop(config);
  const first = await fillAgain(PLAIN_ARGS, START);
  expect(first.body).toMatchObject({
    status: "HUMAN_ACTION_REQUIRED",
    handoff: { need: "login", tab: "TAB1" },
    resume: { step: "start" },
  });
  config.loggedIn = true;
  const again = await fillAgain(
    PLAIN_ARGS,
    JSON.stringify({ tab: "TAB1", step: "start" }),
  );
  expect(again.body).toEqual({ status: "NAVIGATE", tab: "TAB1" });
  expect(shop!.log.filter((line) => line.kind === "claim")).toHaveLength(1);
});

test("sheet 는 claim 없이 그 탭의 주문서를 읽어 승인과 맞으면 금액과 확인한 칸을 낸다", async () => {
  shop = startFakeShop({
    product: PLAIN_PRODUCT,
    sheetItems: [{ product: "123", options: null, quantity: 1 }],
  });
  await fillAgain(PLAIN_ARGS, START);
  reachSheet("TAB1");
  const before = shop!.log.length;
  const sheet = await fillAgain(PLAIN_ARGS, sheetOf("TAB1"));
  expect(sheet).toEqual({
    isError: false,
    body: {
      status: "ORDER_SHEET_READY",
      finalAmountKrw: 3300,
      tab: "TAB1",
      checked: { product: true, options: true, quantity: true },
    },
  });
  const later = shop!.log.slice(before);
  expect(later.some((line) => line.kind === "claim")).toBe(false);
  expect(
    later.some(
      (line) => line.kind === "http" && line.line.startsWith("PUT /json/new"),
    ),
  ).toBe(false);
  expect(shop!.tabs.has("TAB1")).toBe(true);
  expectSafe(shop!);
});

test("sheet 는 새 탭에 열린 주문서 하나를 읽고, 주문 상품 줄을 읽지 못하면 확인하지 못한 칸으로 낸다", async () => {
  shop = startFakeShop({ product: OPTION_PRODUCT });
  const args = { ...PLAIN_ARGS, optionLabels: ["검정"], expectedTotalKrw: 0 };
  shop.tabs.set("TAB1", {
    id: "TAB1",
    screen: "product",
    href: PRODUCT_URL,
    quantity: 1,
  });
  shop.tabs.set("TAB2", {
    id: "TAB2",
    screen: "sheet",
    href: SHEET_URL,
    quantity: 1,
    opener: "TAB1",
  });
  // 앞선 구매에서 남은 주문서 탭은 이 탭이 연 것이 아니라 고르지 않는다.
  shop.tabs.set("TAB3", {
    id: "TAB3",
    screen: "sheet",
    href: SHEET_URL,
    quantity: 1,
  });
  const sheet = await fillAgain(args, sheetOf("TAB1"));
  expect(sheet.body).toEqual({
    status: "ORDER_SHEET_READY",
    finalAmountKrw: 3300,
    tab: "TAB2",
    checked: { product: false, options: false, quantity: false },
  });
});

test("sheet 는 주문서가 아니면 NOT_SHEET, 주문서의 상품이나 수량이 승인과 다르면 SHEET_MISMATCH 다", async () => {
  const config: ShopConfig = { product: PLAIN_PRODUCT };
  shop = startFakeShop(config);
  await fillAgain(PLAIN_ARGS, START);
  const notYet = await fillAgain(PLAIN_ARGS, sheetOf("TAB1"));
  expect(notYet.body).toEqual({ status: "NOT_SHEET", tab: "TAB1" });
  reachSheet("TAB1");
  for (const items of [
    [{ product: "999", options: null, quantity: 1 }],
    [{ product: "123", options: null, quantity: 2 }],
    [
      { product: "123", options: null, quantity: 1 },
      { product: "124", options: null, quantity: 1 },
    ],
  ]) {
    config.sheetItems = items;
    const mismatch = await fillAgain(PLAIN_ARGS, sheetOf("TAB1"));
    expect(mismatch.body).toEqual({ status: "SHEET_MISMATCH", tab: "TAB1" });
  }
  expect(shop!.log.filter((line) => line.kind === "claim")).toHaveLength(1);
});

test("sheet 에서 남긴 탭이 사라졌으면 SHEET_TAB_GONE 이다", async () => {
  shop = startFakeShop({ product: PLAIN_PRODUCT });
  const gone = await fillAgain(PLAIN_ARGS, sheetOf("TAB9"));
  expect(gone.body).toEqual({
    error: { code: "NAVER_SHOPPING_SHEET_TAB_GONE" },
  });
});

test("주문서 옵션 글은 승인한 옵션 값을 낱말 경계로 품어야 맞고, L 을 승인했는데 XL 이면 다르다", () => {
  expect(hasOption("색상: 검정 / 사이즈: L", "L")).toBe(true);
  expect(hasOption("색상: 검정 / 사이즈: XL", "L")).toBe(false);
  expect(hasOption("블랙 L(+1,000원)", "블랙 L")).toBe(true);
  const input = {
    ...PLAIN_ARGS,
    checkout: 1 as const,
    optionLabels: ["검정", "L"],
  };
  expect(
    compare([{ product: "123", options: "검정 / XL", quantity: 1 }], input),
  ).toBe("mismatch");
  expect(
    compare([{ product: "123", options: "검정 / L", quantity: 1 }], input),
  ).toEqual({ product: true, options: true, quantity: true });
});

test("sheet 는 이 탭이 열지 않은 주문서 탭(앞선 구매의 남은 탭)을 고르지 않고 NOT_SHEET 다", async () => {
  shop = startFakeShop({ product: PLAIN_PRODUCT });
  shop.tabs.set("TAB1", {
    id: "TAB1",
    screen: "product",
    href: PRODUCT_URL,
    quantity: 1,
  });
  shop.tabs.set("TAB2", {
    id: "TAB2",
    screen: "sheet",
    href: SHEET_URL,
    quantity: 1,
  });
  const sheet = await fillAgain(PLAIN_ARGS, sheetOf("TAB1"));
  expect(sheet.body).toEqual({ status: "NOT_SHEET", tab: "TAB1" });
  expect(shop!.count(ORDER_SHEET_AMOUNT)).toBe(0);
});
