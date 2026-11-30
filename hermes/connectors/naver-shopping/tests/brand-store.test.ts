/**
 * 상태에 옵션이 없고 화면 드롭다운에만 필수 옵션과 추가 옵션이 있는 브랜드스토어 상품(2026-11-29 운영 실패의 꼴, 구조만).
 * 실제 네이버 화면이 아니고 상품 이름과 금액은 합성이다. 실제 주문과 결제는 하지 않는다.
 */
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { afterEach, expect, test } from "bun:test";
import { CLICKING, PRODUCT_SCREEN_OPTIONS } from "../src/expressions.ts";
import { createServer } from "../src/server.ts";
import { BROWSER_URL_ENV } from "../src/session.ts";
import { forgetLeftTabs, readInTab, workInTab } from "../src/tab.ts";
import {
  PLAIN_PRODUCT,
  startFakeShop,
  type FakeShop,
  type ShopConfig,
} from "./fake-shop.ts";

const BRAND_URL = "https://brand.naver.com/brand_a/products/4713";
const SHORT_URL = "https://naver.me/AbC123";

let shop: FakeShop | null = null;
afterEach(() => {
  shop?.stop();
  shop = null;
  forgetLeftTabs();
});

/** 실측한 상태의 옵션 칸: `optionUsable` 참, `optionStandards` 빈 배열, 추가 옵션 사용 참. 조합 칸은 없다. */
const BRAND_PRODUCT = {
  ...PLAIN_PRODUCT,
  name: "합성 접착겔",
  salePrice: 9900,
  optionUsable: true,
  optionStandards: [],
  supplementProductUsable: true,
  productDeliveryInfo: { deliveryFeeType: "PAID", baseFee: 3000 },
};

/** 필수 옵션 묶음 하나(값 하나)와 추가 옵션 묶음 하나(값 셋). 단추 글과 값 글이 다르다(실측). */
const SCREEN = {
  required: [{ name: "합성 접착겔 1m", values: ["합성겔 1m"] }],
  supplements: [
    {
      name: "함께 쓰면 좋아요",
      values: [
        "[3+1] 합성겔 2m (+12,900원)",
        "합성 후크 5개입 (+7,900원)",
        "합성 제거제 (+8,900원)",
      ],
    },
  ],
};

const TAB = { pollMs: 1, optionWaitMs: 30 };

async function call(
  config: ShopConfig,
  name: string,
  args: Record<string, unknown>,
) {
  shop = startFakeShop(config);
  const resolved: unknown[] = [];
  const resolve = async (raw: unknown) => {
    resolved.push(raw);
    return raw === SHORT_URL ? `${BRAND_URL}?NaPm=x` : raw;
  };
  const client = new Client({ name: "brand-test", version: "1.0.0" });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  await createServer(
    { [BROWSER_URL_ENV]: shop.url },
    {
      read: readInTab,
      tab: TAB,
      resolve,
      checkout: { work: workInTab, tab: TAB, resolve },
    },
  ).connect(serverTransport);
  await client.connect(clientTransport);
  const result = await client.callTool({ name, arguments: args });
  const body = JSON.parse((result.content as { text: string }[])[0]!.text);
  return { isError: result.isError === true, body, resolved };
}

const prepare = (config: ShopConfig, args: Record<string, unknown>) =>
  call(config, "prepare_checkout", { v: 1, tool: "fill_checkout", args });

const clicks = () =>
  shop!.cdpLines().filter((line) => CLICKING.has(line.source ?? ""));

test("짧은 주소의 상품 정보는 푼 브랜드스토어 주소를 열고, 화면 드롭다운에서 필수 옵션과 추가 옵션을 나눠 누르지 않고 읽는다", async () => {
  const { isError, body, resolved } = await call(
    { product: BRAND_PRODUCT, screenOptions: SCREEN },
    "get_product_detail",
    { url: SHORT_URL },
  );
  expect(isError).toBe(false);
  expect(resolved).toEqual([SHORT_URL]);
  expect(body.url).toBe(BRAND_URL);
  expect(body.options).toEqual([
    {
      name: "합성 접착겔 1m",
      values: [{ label: "합성겔 1m", extra_krw: 0, sold_out: null }],
    },
  ]);
  expect(body.options_unknown).toBeUndefined();
  expect(body.supplements).toEqual([
    {
      name: "함께 쓰면 좋아요",
      values: [
        { label: "[3+1] 합성겔 2m", extra_krw: 12900, sold_out: null },
        { label: "합성 후크 5개입", extra_krw: 7900, sold_out: null },
        { label: "합성 제거제", extra_krw: 8900, sold_out: null },
      ],
    },
  ]);
  expect(shop!.count(PRODUCT_SCREEN_OPTIONS)).toBe(1);
  expect(clicks()).toHaveLength(0);
});

for (const [name, options] of [
  ["옵션 글이 비었으면", []],
  ["하나뿐인 값 글을 주면", ["합성겔 1m"]],
  ["드롭다운 단추 글을 주면", ["합성 접착겔 1m"]],
] as const) {
  test(`필수 옵션 값이 하나뿐인 상품의 준비는 ${name} 그 값으로 카드를 만들고 추가 옵션은 고르지 않는다`, async () => {
    const { isError, body } = await prepare(
      { product: BRAND_PRODUCT, screenOptions: SCREEN },
      { url: SHORT_URL, options, quantity: 2 },
    );
    expect(isError).toBe(false);
    expect(body.executionArgs).toEqual({
      checkout: 1,
      url: BRAND_URL,
      optionLabels: ["합성겔 1m"],
      quantity: 2,
      expectedTotalKrw: 22800,
    });
    expect(body.summary).toMatchObject({
      options: [{ name: "합성 접착겔 1m", value: "합성겔 1m" }],
      itemAmountKrw: 19800,
      shippingFeeKrw: 3000,
      expectedTotalKrw: 22800,
      url: BRAND_URL,
    });
    expect(clicks()).toHaveLength(0);
  });
}

test("화면 드롭다운의 값이 여럿이면 옵션 글로 하나를 고르고 표시된 추가 금액을 더한다", async () => {
  const screen = {
    required: [{ name: "길이", values: ["1m", "2m (+5,000원)", "3m (품절)"] }],
    supplements: [],
  };
  let result = await prepare(
    { product: BRAND_PRODUCT, screenOptions: screen },
    { url: BRAND_URL, options: ["2m"], quantity: 1 },
  );
  expect(result.body.summary).toMatchObject({
    options: [{ name: "길이", value: "2m" }],
    itemAmountKrw: 14900,
    expectedTotalKrw: 17900,
  });
  shop!.stop();
  for (const options of [[], ["추가 옵션 값"], ["합성 후크 5개입"]]) {
    result = await prepare(
      { product: BRAND_PRODUCT, screenOptions: screen },
      { url: BRAND_URL, options, quantity: 1 },
    );
    expect(result.body).toEqual({
      error: { code: "NAVER_SHOPPING_OPTION_MISMATCH" },
    });
    shop!.stop();
  }
});

test("화면 드롭다운으로 옵션을 읽은 상품도 판매 중 상태에 전체 재고가 0 이면 품절로 카드를 만들지 않는다", async () => {
  const { isError, body } = await prepare(
    {
      product: { ...BRAND_PRODUCT, stockQuantity: 0 },
      screenOptions: SCREEN,
    },
    { url: SHORT_URL, options: [], quantity: 1 },
  );
  expect(isError).toBe(true);
  expect(body).toEqual({ error: { code: "NAVER_SHOPPING_SOLD_OUT" } });
  expect(clicks()).toHaveLength(0);
});

test("화면 드롭다운의 다음 단계 값이 비어 있으면 지금처럼 드롭다운을 한 번 열어 보고 OPTIONS_UNKNOWN 이다", async () => {
  const { body } = await prepare(
    {
      product: BRAND_PRODUCT,
      screenOptions: {
        required: [
          { name: "색", values: ["검정"] },
          { name: "길이", values: [] },
        ],
        supplements: [],
      },
    },
    { url: BRAND_URL, options: ["검정", "1m"], quantity: 1 },
  );
  expect(body).toEqual({ error: { code: "NAVER_SHOPPING_OPTIONS_UNKNOWN" } });
  expect(clicks()).toHaveLength(1);
});

test("짧은 주소의 목적지가 스토어 상품이 아니면 탭을 열지 않는다", async () => {
  const { body } = await call(
    { product: BRAND_PRODUCT },
    "get_product_detail",
    { url: "https://naver.me/Other1" },
  );
  expect(body).toEqual({
    kind: "external",
    url: "https://naver.me/Other1",
    buyable: false,
  });
  expect(shop!.cdpLines()).toHaveLength(0);
});

/** 속성 선택자만 아는 작은 가짜 DOM. 실제 네이버 화면을 옮긴 것이 아니고, 실측한 구조(단추와 값 목록이 한 묶음 안)만 흉내 낸다. */
type Node = {
  attrs: Record<string, string>;
  children: Node[];
  text?: string;
  parentElement: Node | null;
  readonly textContent: string;
  querySelectorAll(selector: string): Node[];
  querySelector(selector: string): Node | null;
};

function el(attrs: Record<string, string>, ...children: (Node | string)[]) {
  const node: Node = {
    attrs,
    children: [],
    parentElement: null,
    get textContent(): string {
      return (
        (node.text ?? "") + node.children.map((c) => c.textContent).join("")
      );
    },
    querySelectorAll(selector) {
      const wanted = [...selector.matchAll(/\[([a-z-]+)="([^"]*)"\]/g)];
      const out: Node[] = [];
      const visit = (n: Node) => {
        for (const child of n.children) {
          if (wanted.every(([, key, value]) => child.attrs[key!] === value))
            out.push(child);
          visit(child);
        }
      };
      visit(node);
      return out;
    },
    querySelector(selector) {
      return node.querySelectorAll(selector)[0] ?? null;
    },
  };
  for (const child of children) {
    const c =
      typeof child === "string"
        ? Object.assign(el({}), { text: child })
        : child;
    c.parentElement = node;
    node.children.push(c);
  }
  return node;
}

const dropdown = (area: string, title: string, values: string[]) =>
  el(
    {},
    el({}, title),
    el(
      { role: "button", "aria-haspopup": "listbox", "data-shp-area-id": area },
      title,
    ),
    el(
      {},
      ...values.map((v) =>
        el({}, el({ role: "option", "data-shp-area-id": area }, v)),
      ),
    ),
  );

function runScreen(body: Node, hostname = "brand.naver.com") {
  const document = {
    body,
    querySelectorAll: (s: string) => body.querySelectorAll(s),
  };
  return new Function(
    "document",
    "location",
    `return ${PRODUCT_SCREEN_OPTIONS};`,
  )(document, { hostname });
}

test("화면 옵션 식은 필수와 추가 드롭다운을 data-shp-area-id 로 나누고 두 벌 그린 묶음은 한 번만 센다", () => {
  const box = () =>
    el(
      {},
      dropdown("optselect", "합성 접착겔 1m", ["합성겔 1m", " Glass \n  1m "]),
      dropdown("addedoptselect", "함께 쓰면 좋아요", ["합성 후크 (+7,900원)"]),
    );
  const body = el({}, box(), box());
  expect(JSON.parse(runScreen(body))).toEqual({
    required: [{ name: "합성 접착겔 1m", values: ["합성겔 1m", "Glass 1m"] }],
    supplements: [
      { name: "함께 쓰면 좋아요", values: ["합성 후크 (+7,900원)"] },
    ],
  });
  expect(runScreen(body, "www.example.com")).toBeNull();
});

test("화면 옵션 식은 한 묶음에 같은 갈래 단추가 둘이면 어느 값인지 몰라 그 갈래를 null 로 둔다", () => {
  const area = "optselect";
  const button = (name: string) =>
    el(
      { role: "button", "aria-haspopup": "listbox", "data-shp-area-id": area },
      name,
    );
  const body = el(
    {},
    el(
      {},
      button("색"),
      button("길이"),
      el({}, el({ role: "option", "data-shp-area-id": area }, "검정")),
    ),
  );
  expect(JSON.parse(runScreen(body))).toEqual({
    required: null,
    supplements: [],
  });
});
