import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { ToolError } from "../src/errors.ts";
import { checkOfferInput, prepareOffer, type OfferDeps } from "../src/offer.ts";
import { MissingFields } from "../src/parse-product.ts";
import type { StoreRead } from "../src/product-read.ts";
import { BROWSER_URL_ENV } from "../src/session.ts";
import { validOffer } from "./offer-shape.ts";

/**
 * 상품 고르기 카드 도구(purchase-flow 설계 「PR3 상품 고르기 카드」). 탭 읽기를 바꿔 끼워 판매처마다 다시 읽은 값으로 카드 원문을
 * 만드는지, 원문이 대시보드와 Control Plane 의 모양 검사와 같은 키를 갖는지 본다. 상품 이름과 금액은 합성이다.
 */
const ENV = { [BROWSER_URL_ENV]: "http://127.0.0.1:9/relay" };
const A = "https://smartstore.naver.com/a/products/1";
const B = "https://smartstore.naver.com/b/products/2";
const C = "https://brand.naver.com/c/products/3";
const CATALOG = "https://search.shopping.naver.com/catalog/7";

/** 대시보드와 Control Plane 이 같은 판정을 내는 사례 표다. */
const CASES = JSON.parse(
  readFileSync(
    new URL("../../../test/resources/offer-snapshot-v1.json", import.meta.url),
    "utf8",
  ),
).cases as { name: string; valid: boolean; payload: unknown }[];

test("모양 검사 도우미는 사례 표의 모든 사례에서 대시보드, Control Plane 과 같은 판정을 낸다", () => {
  for (const item of CASES)
    expect({ name: item.name, valid: validOffer(item.payload) }).toEqual({
      name: item.name,
      valid: item.valid,
    });
});

type Product = Partial<StoreRead["product"]>;

function store(url: string, product: Product): StoreRead {
  return {
    value: null,
    product: {
      kind: "store",
      url,
      title: "합성 두유 24팩 판매처 이름",
      store: "가게",
      price_krw: 18900,
      options: [],
      supplements: undefined,
      shipping: { fee_krw: 3000, free_over_krw: 30000, regional_extra: false },
      naver_pay_buy: true,
      ...product,
    } as StoreRead["product"],
  };
}

/** 주소마다 정한 상품을 돌려주는 탭 읽기다. 함수면 던진다. 읽은 주소를 차례로 남긴다. */
function reader(pages: Record<string, StoreRead | (() => never)>) {
  const seen: string[] = [];
  const read = (async (_cdp: string, url: string) => {
    seen.push(url);
    const page = pages[url];
    if (typeof page === "function") page();
    if (!page) throw new ToolError("NAVER_SHOPPING_NOT_FOUND");
    return page;
  }) as unknown as OfferDeps["read"];
  return { read, seen };
}

const catalog = (async () => ({
  kind: "catalog",
  url: CATALOG,
  title: "합성 두유 24팩",
  image_url: "https://shop-phinf.example.net/a.jpg",
  sellers: [
    {
      store: "가게A",
      price_krw: 18900,
      shipping_fee_krw: 0,
      naver_pay_buy: true,
      delivery_badge: null,
      url: A,
    },
    {
      store: "다른몰",
      price_krw: 16000,
      shipping_fee_krw: null,
      naver_pay_buy: false,
      delivery_badge: null,
      url: "https://www.example-mall.com/p/1",
    },
    {
      store: "평문몰",
      price_krw: 15000,
      shipping_fee_krw: null,
      naver_pay_buy: false,
      delivery_badge: null,
      url: "http://plain.example.com/p/1",
    },
  ],
})) as unknown as OfferDeps["detail"];

test("판매처마다 다시 읽은 값으로 카드 원문을 만들고, 바로 살 수 없는 판매처와 가격비교의 나머지 판매처는 링크로만 넣는다", async () => {
  const { read, seen } = reader({
    [A]: store(A, {
      store: "가게A",
      options: [
        {
          name: "맛",
          values: [
            { label: "담백", extra_krw: 0, sold_out: false },
            { label: "달콤", extra_krw: 500, sold_out: null },
          ],
        },
      ],
    }),
    [B]: store(B, { store: "가게B", price_krw: 17000, naver_pay_buy: false }),
  });
  const offer = await prepareOffer(
    ENV,
    {
      title: "모델이 짐작한 이름",
      sellers: [A, `${B}?nl-query=x`],
      compare_url: CATALOG,
      last_purchase: { amount_krw: 18000, paid_at: "2026.11.20" },
      defaults: { options: ["담백"], quantity: 2 },
    },
    { read, detail: catalog },
  );
  expect(seen).toEqual([A, B]);
  expect(validOffer(offer)).toBe(true);
  expect(offer.title).toBe("합성 두유 24팩");
  expect(offer.image_url).toBe("https://shop-phinf.example.net/a.jpg");
  expect(offer.sellers).toEqual([
    {
      store: "가게A",
      url: A,
      price_krw: 18900,
      options: [
        {
          name: "맛",
          values: [
            { label: "담백", extra_krw: 0, sold_out: false },
            { label: "달콤", extra_krw: 500, sold_out: null },
          ],
        },
      ],
      options_unknown: false,
      shipping: { fee_krw: 3000, free_over_krw: 30000 },
      regional_extra: false,
    },
  ]);
  // 평문 주소의 판매처는 화면이 링크로 그리지 않으므로 넣지 않는다.
  expect(offer.others).toEqual([
    { store: "가게B", price_krw: 17000, url: B },
    {
      store: "다른몰",
      price_krw: 16000,
      url: "https://www.example-mall.com/p/1",
    },
  ]);
  expect(offer.last_purchase).toEqual({
    amount_krw: 18000,
    paid_at: "2026.11.20",
  });
  expect(offer.defaults).toEqual({ options: ["담백"], quantity: 2 });
});

test("옵션을 읽지 못했거나 묶음이 셋을 넘으면 그 판매처는 고를 수 없는 판매처다", async () => {
  const groups = ["색", "크기", "길이", "무늬"].map((name) => ({
    name,
    values: [{ label: "하나", extra_krw: null, sold_out: null }],
  }));
  const { read } = reader({
    [A]: store(A, { options: [], options_unknown: true }),
    [B]: store(B, { options: groups }),
  });
  const offer = await prepareOffer(
    ENV,
    { title: "합성 두유", sellers: [A, B] },
    { read },
  );
  expect(validOffer(offer)).toBe(true);
  expect(offer.title).toBe("합성 두유 24팩 판매처 이름");
  expect(offer.compare_url).toBeNull();
  expect(offer.image_url).toBeNull();
  for (const seller of offer.sellers) {
    expect(seller.options_unknown).toBe(true);
    expect(seller.options).toEqual([]);
  }
});

test("한 판매처 안에 묶음 이름이 겹치면 고를 수 없는 판매처다", async () => {
  const twice = ["색", "색"].map((name) => ({
    name,
    values: [{ label: "빨강", extra_krw: 0, sold_out: false }],
  }));
  const { read } = reader({ [A]: store(A, { options: twice }) });
  const offer = await prepareOffer(
    ENV,
    { title: "합성 두유", sellers: [A] },
    { read },
  );
  expect(offer.sellers[0]!.options_unknown).toBe(true);
  expect(offer.sellers[0]!.options).toEqual([]);
  expect(validOffer(offer)).toBe(true);
});

test("한 곳을 읽지 못하면 빼고, 한 곳도 읽지 못하면 첫 오류 코드로 거절한다", async () => {
  const missing = () => {
    throw new MissingFields(["price"]);
  };
  const some = reader({ [A]: missing, [B]: store(B, {}) });
  const offer = await prepareOffer(
    ENV,
    { title: "합성 두유", sellers: [A, B] },
    { read: some.read },
  );
  expect(offer.sellers.map((seller) => seller.url)).toEqual([B]);
  expect(validOffer(offer)).toBe(true);

  const none = reader({ [A]: missing });
  await expect(
    prepareOffer(
      ENV,
      { title: "합성 두유", sellers: [A] },
      { read: none.read },
    ),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_PAGE_CHANGED" });

  const notBuyable = reader({ [A]: store(A, { naver_pay_buy: false }) });
  await expect(
    prepareOffer(
      ENV,
      { title: "합성 두유", sellers: [A] },
      { read: notBuyable.read },
    ),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_NOT_BUYABLE" });
});

test("사람이 풀 화면을 만나면 다음 판매처를 읽지 않고 넘기기 칸 없는 오류로 끝낸다", async () => {
  const captcha = () => {
    throw new ToolError("NAVER_SHOPPING_CAPTCHA", {
      need: "captcha",
      tab: "T1",
    });
  };
  const { read, seen } = reader({ [A]: captcha, [B]: store(B, {}) });
  const error = await prepareOffer(
    ENV,
    { title: "합성 두유", sellers: [A, B] },
    { read },
  ).catch((caught) => caught);
  expect(seen).toEqual([A]);
  expect(error).toBeInstanceOf(ToolError);
  expect(error.code).toBe("NAVER_SHOPPING_CAPTCHA");
  expect(error.handoff).toBeNull();
});

test("앞 판매처를 읽은 뒤 사람이 풀 화면을 만나면 가격비교 화면을 열지 않아 남긴 탭을 닫지 않는다", async () => {
  let compared = false;
  const captcha = () => {
    throw new ToolError("NAVER_SHOPPING_CAPTCHA", {
      need: "captcha",
      tab: "T1",
    });
  };
  const { read, seen } = reader({ [A]: store(A, {}), [B]: captcha });
  const offer = await prepareOffer(
    ENV,
    { title: "합성 두유", sellers: [A, B, C], compare_url: CATALOG },
    {
      read,
      detail: (async () => {
        compared = true;
        throw new Error("열지 않는다");
      }) as unknown as OfferDeps["detail"],
    },
  );
  expect(seen).toEqual([A, B]);
  expect(compared).toBe(false);
  expect(offer.sellers.map((seller) => seller.url)).toEqual([A]);
});

test("시간 예산이 지나면 남은 판매처와 가격비교 화면을 읽지 않는다", async () => {
  let compared = false;
  const slow = (async (_cdp: string, url: string) => {
    await Bun.sleep(30);
    return store(url, {});
  }) as unknown as OfferDeps["read"];
  const offer = await prepareOffer(
    ENV,
    { title: "합성 두유", sellers: [A, B, C], compare_url: CATALOG },
    {
      read: slow,
      detail: (async () => {
        compared = true;
        throw new Error("읽지 않는다");
      }) as unknown as OfferDeps["detail"],
      budgetMs: 20,
      limitMs: 60_000,
    },
  );
  expect(offer.sellers.map((seller) => seller.url)).toEqual([A]);
  expect(compared).toBe(false);
});

test("입력은 바로 사는 주소 1~8곳과 가격비교 주소만 받는다", () => {
  const bad = [
    { title: "두유", sellers: [] },
    { title: "두유", sellers: [CATALOG] },
    { title: "두유", sellers: ["https://www.example-mall.com/p/1"] },
    { title: "두유", sellers: [A], compare_url: B },
    { title: " ", sellers: [A] },
    { title: "두유", sellers: [A], defaults: { options: [], quantity: 100 } },
    {
      title: "두유",
      sellers: [A],
      last_purchase: { amount_krw: -1, paid_at: "어제" },
    },
    {
      title: "두유",
      sellers: Array.from(
        { length: 9 },
        (_, index) => `https://smartstore.naver.com/a/products/${index + 1}`,
      ),
    },
  ];
  for (const input of bad)
    expect(() => checkOfferInput(input as never)).toThrow(ToolError);
  expect(checkOfferInput({ title: "두유", sellers: [A, `${A}?x=1`] })).toEqual({
    title: "두유",
    sellers: [A],
    compare_url: null,
    last_purchase: null,
    defaults: null,
  });
});
