import { afterEach, expect, spyOn, test } from "bun:test";
import {
  EXPRESSIONS,
  ORDER_HISTORY_STATE,
  PURCHASE_HISTORY_STATE,
} from "../src/expressions.ts";
import { findPurchases } from "../src/purchases.ts";
import { BROWSER_URL_ENV } from "../src/session.ts";
import type { ToolDeps } from "../src/tools.ts";
import { ORDER_HISTORY_URL, purchaseHistoryUrl } from "../src/urls.ts";

const ENV = {
  [BROWSER_URL_ENV]: "http://127.0.0.1:9/gateway-token-0123456789",
};
const PAID_AT = Date.UTC(2026, 5, 1, 3, 0, 0);
const PRODUCT_NO = "12345678901";

/** 결과로 나가면 안 되는 합성 값. 받는 사람, 주소, 주문번호, 결제 수단이다. */
const PRIVATE_TEXT = [
  "합성수령인",
  "합성시 합성구 합성로 1",
  "2026060100000001",
  "합성결제수단",
];

/** 결제 내역 항목 하나(2026-12-01 실측 칸 꼴의 합성 값). 실제 네이버 화면을 옮긴 것이 아니다. */
function item(extra: Record<string, unknown> = {}) {
  return {
    _id: "synthetic-id",
    serviceType: "ORDER",
    status: { name: "PURCHASE_CONFIRMED", text: "구매확정", color: "gray" },
    merchantNo: "1",
    merchantName: "합성 판매처",
    message: "합성",
    product: {
      no: PRODUCT_NO,
      name: "합성 영양제 90정",
      imgUrl: "https://example.invalid/i.png",
      infoUrl: `https://smartstore.naver.com/some-store/products/${PRODUCT_NO}`,
      price: 21_000,
      restAmount: 0,
      isGift: false,
    },
    buttons: [{ code: "x", text: "합성", url: "https://example.invalid/b" }],
    date: PAID_AT,
    productDetailUrl: `https://inflow.pay.naver.com/x?no=${PRODUCT_NO}`,
    orderDetailUrl: `https://orders.pay.naver.com/order/status/${PRIVATE_TEXT[2]}`,
    additionalData: {
      orderAmount: 24_000,
      orderNo: PRIVATE_TEXT[2],
      productOrderNo: PRIVATE_TEXT[2],
      orderQuantity: 2,
      paymentMethod: PRIVATE_TEXT[3],
      receiverName: PRIVATE_TEXT[0],
      address: PRIVATE_TEXT[1],
    },
    ...extra,
  };
}

/** `__NEXT_DATA__` 꼴. 검색 주소의 첫 페이지는 `totalPage` 대신 `nextCursor` 를 준다(2026-12-01 실측). */
function nextData(items: unknown[], queryName = "PAYMENT_LIST") {
  return {
    props: {
      pageProps: {
        dehydratedState: {
          queries: [
            {
              queryKey: ["MEMBER_PROFILE"],
              state: { data: { name: PRIVATE_TEXT[0] } },
            },
            {
              queryKey: [queryName, "합성"],
              state: {
                data: {
                  pages: [
                    {
                      type: "x",
                      success: true,
                      items,
                      itemCount: items.length,
                      nextCursor: "c",
                      keywords: ["합성"],
                    },
                  ],
                  pageParams: [{ keyword: "합성", page: "1" }],
                },
              },
            },
          ],
        },
      },
    },
  };
}

/** 고정 식을 가짜 `document` 로 돌린다. */
function runState(data: unknown, expression = PURCHASE_HISTORY_STATE) {
  const document = {
    getElementById: (id: string) =>
      id === "__NEXT_DATA__" && data !== undefined
        ? { textContent: JSON.stringify(data) }
        : null,
  };
  return new Function("document", `return ${expression};`)(document) as unknown;
}

/** 탭 읽기를 대신한다. 가짜 화면에서 고정 식이 낸 글을 `parse` 에 준다. */
function history(data: unknown) {
  const opened: { url: string; expression: string }[] = [];
  const deps: ToolDeps = {
    read: (async (
      _cdp: string,
      url: string,
      expression: string,
      parse: (raw: unknown) => unknown,
    ) => {
      opened.push({ url, expression });
      return parse(runState(data));
    }) as ToolDeps["read"],
  };
  return { opened, deps };
}

let stderr: ReturnType<typeof spyOn> | null = null;
afterEach(() => {
  stderr?.mockRestore();
  stderr = null;
});

test("검색어가 있으면 결제 내역 검색 주소 하나만 열고 스토어 주문을 화면 차례대로 돌려준다", async () => {
  const newer = item({ date: PAID_AT + 1_000 });
  const { opened, deps } = history(nextData([newer, item()]));
  const result = await findPurchases(ENV, "  영양제 ", deps);
  expect(opened).toEqual([
    {
      url: `${ORDER_HISTORY_URL}?keyword=${encodeURIComponent("영양제")}&page=1`,
      expression: PURCHASE_HISTORY_STATE,
    },
  ]);
  expect(EXPRESSIONS.has(PURCHASE_HISTORY_STATE)).toBe(true);
  expect(result).toEqual({
    query: "영양제",
    first_page_only: true,
    count: 2,
    purchases: [
      {
        title: "합성 영양제 90정",
        store: "합성 판매처",
        quantity: 2,
        amount_krw: 24_000,
        paid_at: new Date(PAID_AT + 1_000).toISOString(),
        url: `https://smartstore.naver.com/some-store/products/${PRODUCT_NO}`,
        status: "PURCHASE_CONFIRMED",
      },
      expect.objectContaining({ paid_at: new Date(PAID_AT).toISOString() }),
    ],
  });
});

test("검색어가 없으면 결제 내역 주소를 그대로 열고 query 는 null 이다", async () => {
  const { opened, deps } = history(nextData([item()]));
  const result = await findPurchases(ENV, undefined, deps);
  expect(opened.map((open) => open.url)).toEqual([ORDER_HISTORY_URL]);
  expect(purchaseHistoryUrl(null)).toBe(ORDER_HISTORY_URL);
  expect(result).toMatchObject({ query: null, count: 1 });
});

test("빈칸뿐이거나 100자를 넘거나 줄바꿈이 든 검색어는 화면을 열지 않고 입력 오류다", async () => {
  for (const query of ["   ", "가".repeat(101), "영양\n제"]) {
    const { opened, deps } = history(nextData([item()]));
    await expect(findPurchases(ENV, query, deps)).rejects.toMatchObject({
      code: "NAVER_SHOPPING_INVALID_INPUT",
    });
    expect(opened).toEqual([]);
  }
});

test("결과와 고정 식이 꺼낸 글에 주문번호, 받는 사람, 주소, 결제 수단이 없다", async () => {
  const data = nextData([item()]);
  const raw = String(runState(data));
  const result = JSON.stringify(
    await findPurchases(ENV, "영양제", history(data).deps),
  );
  for (const value of PRIVATE_TEXT) {
    expect(raw).not.toContain(value);
    expect(result).not.toContain(value);
  }
  expect(Object.keys(JSON.parse(raw)[0]).sort()).toEqual([
    "amounts",
    "date",
    "productUrl",
    "quantity",
    "serviceType",
    "status",
    "store",
    "title",
  ]);
});

test("주문 확인의 식은 여전히 상품명과 판매처를 꺼내지 않는다", () => {
  const raw = String(runState(nextData([item()]), ORDER_HISTORY_STATE));
  expect(raw).not.toContain("합성 영양제");
  expect(raw).not.toContain("합성 판매처");
});

test("ORDER 가 아닌 결제는 빼고, 스토어가 아닌 상품 주소는 null, 읽지 못한 수량과 금액은 null 이다", async () => {
  const simple = item({
    serviceType: "SIMPLE_PAYMENT",
    product: { ...item().product, infoUrl: "https://shop.example/1" },
  });
  const odd = item({
    product: {
      ...item().product,
      infoUrl: "https://booking.naver.com/x/1",
      price: undefined,
    },
    additionalData: { orderAmount: "모름", orderQuantity: 0 },
    status: { name: "결제완료" },
  });
  const priceOnly = item({
    additionalData: { orderQuantity: 1 },
  });
  const result = await findPurchases(
    ENV,
    "영양제",
    history(nextData([simple, odd, priceOnly])).deps,
  );
  expect(result.purchases).toEqual([
    expect.objectContaining({
      url: null,
      quantity: null,
      amount_krw: null,
      status: null,
    }),
    expect.objectContaining({ quantity: 1, amount_krw: 21_000 }),
  ]);
});

test("브랜드스토어 상품 주소는 조회 글을 떼고 넣고, 상품명과 판매처의 제어 문자는 뺀다", async () => {
  const brand = item({
    merchantName: "합성\u0007판매처",
    product: {
      ...item().product,
      name: "합성\n영양제",
      infoUrl: `https://brand.naver.com/some-brand/products/${PRODUCT_NO}?NaPm=x`,
    },
  });
  const result = await findPurchases(
    ENV,
    "영양제",
    history(nextData([brand])).deps,
  );
  expect(result.purchases[0]).toMatchObject({
    title: "합성 영양제",
    store: "합성 판매처",
    url: `https://brand.naver.com/some-brand/products/${PRODUCT_NO}`,
  });
});

test("검색 결과가 없으면 빈 목록이다", async () => {
  expect(
    await findPurchases(ENV, "없는낱말", history(nextData([])).deps),
  ).toEqual({
    query: "없는낱말",
    first_page_only: true,
    count: 0,
    purchases: [],
  });
});

test("결제 목록 칸이 없거나 주문을 하나도 읽지 못하면 PAGE_CHANGED 이고 진단 줄에 칸 이름만 남긴다", async () => {
  stderr = spyOn(process.stderr, "write").mockImplementation(() => true);
  for (const data of [undefined, nextData([item()], "OTHER"), { props: {} }]) {
    await expect(
      findPurchases(ENV, "영양제", history(data).deps),
    ).rejects.toMatchObject({ code: "NAVER_SHOPPING_PAGE_CHANGED" });
  }
  const broken = item({ date: "어제" });
  await expect(
    findPurchases(ENV, "영양제", history(nextData([broken])).deps),
  ).rejects.toMatchObject({ code: "NAVER_SHOPPING_PAGE_CHANGED" });
  const lines = stderr.mock.calls
    .map((call: unknown[]) => String(call[0]))
    .join("");
  expect(lines).toContain('"tool":"find_shopping_purchases"');
  expect(lines).toContain('"missing":["purchases"]');
  expect(lines).toContain('"missing":["purchase_item"]');
  expect(lines).not.toContain("영양제");
  expect(lines).not.toContain("합성");
});
