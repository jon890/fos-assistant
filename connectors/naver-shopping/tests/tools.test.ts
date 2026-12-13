import { afterEach, expect, test } from "bun:test";
import {
  CATALOG_STATE,
  PRODUCT_STATE,
  SEARCH_STATE,
} from "../src/expressions.ts";
import { BROWSER_URL_ENV } from "../src/session.ts";
import { forgetLeftTabs, readInTab } from "../src/tab.ts";
import { productDetail, searchProducts, type ToolDeps } from "../src/tools.ts";
import { startFakeBrowser, type FakeBrowser } from "./fake-browser.ts";

const ENV = {
  [BROWSER_URL_ENV]: "http://127.0.0.1:9/gateway-token-0123456789",
};

/** 탭 읽기를 대신한다. 연 주소와 식을 기록하고 정한 글을 돌려준다. */
function reader(answer: string | null) {
  const opened: { url: string; expression: string }[] = [];
  const deps: ToolDeps = {
    read: async (_cdp, url, expression, parse) => {
      opened.push({ url, expression });
      return parse(answer);
    },
  };
  return { opened, deps };
}

test("다른 쇼핑몰 주소는 탭을 열지 않고 바로 살 수 없다고 답한다", async () => {
  const { opened, deps } = reader(null);
  expect(
    await productDetail(ENV, "https://www.example-mall.com/p/1", deps),
  ).toEqual({
    kind: "external",
    url: "https://www.example-mall.com/p/1",
    buyable: false,
  });
  expect(opened).toHaveLength(0);
});

test("거절 주소는 탭을 열지 않고 입력 오류다", async () => {
  const { opened, deps } = reader(null);
  await expect(
    productDetail(ENV, "http://smartstore.naver.com/a/products/1", deps),
  ).rejects.toMatchObject({
    code: "NAVER_SHOPPING_INVALID_INPUT",
  });
  expect(opened).toHaveLength(0);
});

test("스토어 상품은 상품 식으로, 묶음은 묶음 식으로 정리한 주소를 한 번 연다", async () => {
  const store = reader(
    JSON.stringify({
      present: true,
      value: {
        name: "물티슈",
        salePrice: 1000,
        productStatusType: "SALE",
        productDeliveryInfo: { baseFee: 0 },
      },
    }),
  );
  const parsed = await productDetail(
    ENV,
    "https://smartstore.naver.com/a/products/1?x=1",
    store.deps,
  );
  expect(store.opened).toEqual([
    {
      url: "https://smartstore.naver.com/a/products/1",
      expression: PRODUCT_STATE,
    },
  ]);
  expect(parsed).toMatchObject({
    kind: "store",
    price_krw: 1000,
    naver_pay_buy: true,
  });

  const catalog = reader(
    JSON.stringify([
      { nCatalogId: "70", productName: "추천", lowestPrice: 100 },
      {
        nCatalogId: "7",
        productName: "묶음",
        lowestPrice: 9900,
        deliveryFee: 0,
      },
    ]),
  );
  expect(
    await productDetail(
      ENV,
      "https://search.shopping.naver.com/catalog/7",
      catalog.deps,
    ),
  ).toMatchObject({
    kind: "catalog",
    title: "묶음",
    lowest_price_krw: 9900,
    delivery_fee_krw: 0,
    sellers: [],
    offers_unknown: true,
  });
  expect(catalog.opened).toEqual([
    {
      url: "https://search.shopping.naver.com/catalog/7",
      expression: CATALOG_STATE,
    },
  ]);
});

test("상태는 있는데 상품이 없으면 없는 상품, 상태가 없으면 바뀐 화면이다", async () => {
  await expect(
    productDetail(
      ENV,
      "https://smartstore.naver.com/a/products/1",
      reader(JSON.stringify({ present: true, value: null })).deps,
    ),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_NOT_FOUND" });
  await expect(
    productDetail(
      ENV,
      "https://smartstore.naver.com/a/products/1",
      reader(null).deps,
    ),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_PRODUCT_READ_FAILED" });
});

test("상품을 못 찾으면 값 없이 찾던 칸, 후보 칸, 상태 최상위 칸 이름을 진단 줄로 남긴다", async () => {
  const lines: string[] = [];
  const original = process.stderr.write;
  process.stderr.write = ((chunk: unknown) => {
    lines.push(String(chunk));
    return true;
  }) as typeof process.stderr.write;
  const keys = Array.from({ length: 12 }, (_, i) => `stateKey${i}`);
  try {
    await expect(
      productDetail(
        ENV,
        "https://smartstore.naver.com/a/products/1",
        reader(
          JSON.stringify({
            present: true,
            value: null,
            keys,
            candidates: ["productDetail.A", "비밀 이름"],
          }),
        ).deps,
      ),
    ).rejects.toMatchObject({ code: "NAVER_SHOPPING_NOT_FOUND" });
  } finally {
    process.stderr.write = original;
  }
  const entries = lines.map(
    (line) =>
      (
        JSON.parse(line) as {
          naver_shopping_diagnostic: Record<string, unknown>;
        }
      ).naver_shopping_diagnostic,
  );
  expect(entries).toEqual([
    {
      tool: "get_product_detail",
      stage: "parse.not_found",
      missing: ["simple_product_for_detail_page", "candidate.product_detail.a"],
      state_keys: "12",
    },
    {
      tool: "get_product_detail",
      stage: "parse.not_found.keys",
      missing: keys.slice(0, 10).map((_, i) => `state_key${i}`),
    },
    {
      tool: "get_product_detail",
      stage: "parse.not_found.keys",
      missing: ["state_key10", "state_key11"],
    },
  ]);
  expect(lines.join("")).not.toContain("비밀");
});

test("검색은 검색어 하나로 첫 페이지를 한 번 읽고, 목록이 없으면 바뀐 화면이다", async () => {
  const ok = reader("[]");
  expect(await searchProducts(ENV, "  물티슈  ", ok.deps)).toEqual({
    query: "물티슈",
    count: 0,
    products: [],
  });
  expect(ok.opened).toHaveLength(1);
  expect(ok.opened[0]!.expression).toBe(SEARCH_STATE);
  await expect(
    searchProducts(ENV, "물티슈", reader(null).deps),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_SEARCH_READ_FAILED" });
});

test("빈 검색어, 100자를 넘는 검색어, 제어 문자는 탭을 열지 않고 입력 오류다", async () => {
  for (const query of ["   ", "가".repeat(101), "a\nb"]) {
    const { opened, deps } = reader("[]");
    await expect(searchProducts(ENV, query, deps)).rejects.toMatchObject({
      code: "NAVER_SHOPPING_INVALID_INPUT",
    });
    expect(opened).toHaveLength(0);
  }
});

let browser: FakeBrowser | null = null;
afterEach(() => {
  forgetLeftTabs();
  browser?.stop();
});

test("가짜 브라우저로 검색 도구를 끝까지 부르면 결과를 읽고 연 탭을 닫는다", async () => {
  browser = startFakeBrowser({
    state: JSON.stringify([
      {
        productName: "물티슈",
        salePrice: 9900,
        mallName: "가게",
        productUrl: { pcUrl: "https://smartstore.naver.com/a/products/1" },
      },
    ]),
  });
  const result = await searchProducts(
    { [BROWSER_URL_ENV]: browser.url },
    "물티슈",
    { read: readInTab, tab: { pollMs: 1 } },
  );
  expect(result.count).toBe(1);
  expect(browser.http).toContain("GET /json/close/tab-1");
});

test("가짜 브라우저로 상세를 읽다 칸이 없으면 화면 우회 코드로 끝난다", async () => {
  browser = startFakeBrowser({ state: JSON.stringify({ present: false }) });
  await expect(
    productDetail(
      { [BROWSER_URL_ENV]: browser.url },
      "https://smartstore.naver.com/a/products/1",
      { read: readInTab, tab: { pollMs: 1 } },
    ),
  ).rejects.toMatchObject({
    code: "NAVER_SHOPPING_PRODUCT_READ_FAILED",
    handoff: null,
  });
  expect(browser.http.some((line) => line.includes("/json/close/"))).toBe(true);
});

/** 판매처 응답을 받아 둔 탭을 흉내 낸다. 고른 주소와 기다린 시간을 기록한다. */
function catalogPage(body: string | null) {
  const asked: { matches: boolean }[] = [];
  const page = {
    apiWaitMs: 1,
    response: async (want: (url: URL) => boolean) => {
      asked.push({
        matches: want(
          new URL("https://search.shopping.naver.com/api/catalog/7/products"),
        ),
      });
      return body;
    },
  };
  const deps: ToolDeps = {
    read: async (_cdp, _url, _expression, parse) =>
      parse(
        JSON.stringify([
          { nCatalogId: "7", productName: "묶음", lowestPrice: 9900 },
        ]),
        page as never,
      ),
  };
  return { asked, deps };
}

test("가격비교 상품은 탭이 받아 둔 그 묶음의 판매처 응답에서 판매처 목록을 읽는다", async () => {
  const { asked, deps } = catalogPage(
    JSON.stringify({
      products: [
        {
          mallName: "합성 스토어",
          price: 9900,
          deliveryFee: 0,
          productUrl: "https://smartstore.naver.com/s/products/1",
        },
      ],
    }),
  );
  const parsed = await productDetail(
    ENV,
    "https://search.shopping.naver.com/catalog/7",
    deps,
  );
  expect(asked).toEqual([{ matches: true }]);
  expect(parsed).toMatchObject({
    kind: "catalog",
    sellers: [
      {
        store: "합성 스토어",
        price_krw: 9900,
        naver_pay_buy: true,
        url: "https://smartstore.naver.com/s/products/1",
      },
    ],
  });
  expect(parsed).not.toHaveProperty("offers_unknown");
});

test("판매처 응답이 오지 않으면 빈 sellers 와 offers_unknown 이다", async () => {
  const parsed = await productDetail(
    ENV,
    "https://search.shopping.naver.com/catalog/7",
    catalogPage(null).deps,
  );
  expect(parsed).toMatchObject({ sellers: [], offers_unknown: true });
});
