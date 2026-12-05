/**
 * 주문서 채우기의 진단 줄(design.md 「채우기 진단」). 단계마다 실패를 만들어 그 단계 이름과 오류 이름이 나오는지,
 * 줄에 주소, ticket, 화면 글이 섞이지 않는지 본다.
 */
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { afterEach, beforeEach, expect, test } from "bun:test";
import { OPEN_LAYER_OPTION } from "../src/expressions.ts";
import { createServer } from "../src/server.ts";
import { BROWSER_URL_ENV } from "../src/session.ts";
import { forgetLeftTabs, readInTab, workInTab } from "../src/tab.ts";
import {
  approvalEnv,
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

const TAB = { pollMs: 1, optionWaitMs: 30, apiWaitMs: 30 };

const PLAIN_ARGS = {
  checkout: 1,
  url: PRODUCT_URL,
  optionLabels: [] as string[],
  quantity: 1,
  expectedTotalKrw: 3400,
};

/** 옵션 둘이 있는 상품. 처음 상태에는 옵션이 없고 드롭다운을 열면 실린다. */
const OPTION_PRODUCT = {
  ...PLAIN_PRODUCT,
  optionUsable: true,
  salePrice: 10000,
  productDeliveryInfo: { deliveryFeeType: "PAID", baseFee: 3000 },
};
const OPENED_PRODUCT = {
  ...OPTION_PRODUCT,
  options: [{ groupName: "색" }, { groupName: "크기" }],
  optionCombinations: [
    { optionName1: "검정", optionName2: "L", price: 1000, stockQuantity: 5 },
  ],
};
const OPTION_ARGS = {
  ...PLAIN_ARGS,
  optionLabels: ["검정", "L"],
  expectedTotalKrw: 14000,
};

/** 승인한 실행처럼 채우기를 부르고 결과와 env 의 ticket 을 돌려준다. */
async function fill(
  config: ShopConfig,
  args: Record<string, unknown> = PLAIN_ARGS,
  approvalArgs: unknown = args,
  work: typeof workInTab = workInTab,
) {
  shop = startFakeShop(config);
  const approval = approvalEnv(approvalArgs, shop.claimUrl);
  const env: Record<string, string | undefined> = {
    [BROWSER_URL_ENV]: shop.url,
    ...approval,
  };
  const client = new Client({ name: "fill-diagnostic", version: "1.0.0" });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  await createServer(env, {
    read: readInTab,
    fill: { work, tab: TAB, stepMs: 1, waitMs: 150 },
  }).connect(serverTransport);
  await client.connect(clientTransport);
  const result = await client.callTool({
    name: "fill_checkout",
    arguments: args,
  });
  return {
    body: JSON.parse((result.content as { text: string }[])[0]!.text),
    ticket: approval.FOS_APPROVAL_TICKET,
  };
}

/** 실행 시각 낱말의 모양(UTC `yyyymmdd.hhmmss`). */
const RUN_TIME = /^[0-9]{8}\.[0-9]{6}$/;

/** ticket 의 발급 식별자에서 `-` 를 뺀 연결 키. Control Plane 실행 줄의 `ticket_id` 를 16진수로 읽은 값과 같다. */
function runOf(ticket: string) {
  const payload = JSON.parse(
    Buffer.from(ticket.split(".")[0]!, "base64url").toString("utf8"),
  );
  return (payload.ticketId as string).replaceAll("-", "");
}

/** 채우기가 남긴 진단 줄의 `[stage, code]`. code 가 없으면 단계만 싣는다. */
function stages() {
  return written
    .flatMap((chunk) => chunk.split("\n"))
    .filter(Boolean)
    .map((line) => JSON.parse(line).naver_shopping_diagnostic)
    .filter((entry) => entry?.tool === "fill_checkout")
    .map((entry) =>
      "code" in entry ? [entry.stage, entry.code] : [entry.stage],
    );
}

/** 마지막 줄. 끝난 단계와 오류 이름이다. */
const last = () => stages().at(-1);

test("끝까지 가면 단계마다 한 줄을 남기고 done 으로 끝난다", async () => {
  const { body } = await fill(
    {
      product: OPTION_PRODUCT,
      productAfterOpen: OPENED_PRODUCT,
      layerOptions: 2,
      layerValues: ["검정", "L"],
      amounts: { total: 14000, summary: 14000 },
    },
    OPTION_ARGS,
  );
  expect(body.status).toBe("ORDER_SHEET_READY");
  expect(stages()).toEqual([
    ["approval"],
    ["tab"],
    ["login"],
    ["price"],
    ["buy_ready"],
    ["claim"],
    ["pre_buy"],
    ["buy"],
    ["layer"],
    ["buy_now"],
    ["sheet"],
    ["done"],
  ]);
});

for (const [name, config, args, approvalArgs, expected] of [
  [
    "실행 원문이 인자와 다름",
    { product: PLAIN_PRODUCT },
    PLAIN_ARGS,
    { ...PLAIN_ARGS, expectedTotalKrw: 1 },
    ["approval.failed", "naver_shopping_claim_rejected"],
  ],
  [
    "새 탭을 열지 못함",
    { product: PLAIN_PRODUCT, newTabStatus: 502 },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["tab.failed", "naver_shopping_browser_unreachable"],
  ],
  [
    "다시 계산한 금액이 승인보다 큼",
    { product: { ...PLAIN_PRODUCT, salePrice: 600 } },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["price.failed", "naver_shopping_price_changed"],
  ],
  [
    "claim 이 거절됨",
    { product: PLAIN_PRODUCT, claimStatus: 409 },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["claim.failed", "naver_shopping_claim_rejected"],
  ],
  [
    "누르기 전 탭 목록을 읽지 못함",
    { product: PLAIN_PRODUCT, listStatus: 502 },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["pre_buy.failed", "naver_shopping_browser_unreachable"],
  ],
  [
    "누르기 전부터 바로구매가 보임",
    { product: PLAIN_PRODUCT, buyNowOnProduct: true },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["pre_buy.failed", "naver_shopping_checkout_failed"],
  ],
  [
    "구매하기 단추가 끝내 그려지지 않음",
    { product: PLAIN_PRODUCT, noBuyButton: true },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["buy_ready.failed", "naver_shopping_buy_button_unreadable"],
  ],
  [
    "claim 뒤 구매하기 단추가 눌리지 않음",
    { product: PLAIN_PRODUCT, pressBuyFails: true },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["buy.failed", "naver_shopping_checkout_failed"],
  ],
  [
    "구매하기 뒤 층도 주문서도 없음",
    { product: PLAIN_PRODUCT, buy: "nothing" },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["buy.unknown", "not_seen"],
  ],
  [
    "층에서 옵션을 고르지 못함",
    {
      product: OPTION_PRODUCT,
      productAfterOpen: OPENED_PRODUCT,
      layerOptions: 2,
      layerValues: ["검정"],
    },
    OPTION_ARGS,
    OPTION_ARGS,
    ["layer.failed", "naver_shopping_checkout_failed"],
  ],
  [
    "옵션을 고른 뒤에도 바로구매가 막혀 있음",
    { product: PLAIN_PRODUCT, buyNowDisabled: true },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["layer.failed", "naver_shopping_checkout_failed"],
  ],
  [
    "바로구매 뒤 주문서가 열리지 않음",
    { product: PLAIN_PRODUCT, buyNow: "nothing" },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["buy_now.unknown", "sheet_not_seen"],
  ],
  [
    "주문서 금액을 읽지 못함",
    { product: PLAIN_PRODUCT, amounts: { total: null, summary: null } },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["sheet.unknown", "amount_unread"],
  ],
  [
    "주문서 금액 식이 CDP 오류로 끝남",
    { product: PLAIN_PRODUCT, amountError: true },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["sheet.unknown", "naver_shopping_unavailable"],
  ],
] as const) {
  test(`${name}이면 끝 줄이 ${expected.join(" ")} 이다`, async () => {
    await fill(config as ShopConfig, args, approvalArgs);
    expect(last()).toEqual([...expected]);
    // 끝 줄은 한 번만 남는다.
    expect(
      stages().filter(([stage]) => /\.(failed|unknown)$|^done$/.test(stage)),
    ).toHaveLength(1);
  });
}

test("알 수 없는 예외는 예외 종류 이름만 남기고 메시지를 싣지 않는다", async () => {
  const work = (async () => {
    throw new TypeError(`${PRODUCT_URL} 합성 상품`);
  }) as typeof workInTab;
  const { body } = await fill(
    { product: PLAIN_PRODUCT },
    PLAIN_ARGS,
    PLAIN_ARGS,
    work,
  );
  expect(body).toEqual({ error: { code: "NAVER_SHOPPING_UNAVAILABLE" } });
  // 채우기의 끝 줄 뒤에 도구 공통 guard 가 선언하지 않은 예외의 `unknown` 줄을 하나 더한다.
  expect(stages().slice(-2)).toEqual([
    ["tab.failed", "typeerror"],
    ["unknown", "typeerror"],
  ]);
  expect(written.join("")).not.toContain("합성");
});

test("구매 단추 대기 실패에 화면 모양과 크기를 남긴다. 채우기 탭도 FHD 크기를 건다", async () => {
  const { ticket } = await fill({
    product: PLAIN_PRODUCT,
    responsive: true,
    noBuyButton: true,
  });
  const entry = written
    .flatMap((chunk) => chunk.split("\n"))
    .filter(Boolean)
    .map((line) => JSON.parse(line).naver_shopping_diagnostic)
    .find((line) => line?.stage === "buy_ready.failed");
  expect(entry).toEqual({
    tool: "fill_checkout",
    stage: "buy_ready.failed",
    code: "naver_shopping_buy_button_unreadable",
    missing: ["layout_unknown", "viewport_1920x1080"],
    at: expect.stringMatching(RUN_TIME),
    run: runOf(ticket),
    options: "0",
    quantity: "1",
    product: expect.stringMatching(/^[0-9a-f]{16}$/),
  });
});

/** 채우기 줄 전체. */
function fillEntries() {
  return written
    .flatMap((chunk) => chunk.split("\n"))
    .filter(Boolean)
    .map((line) => JSON.parse(line).naver_shopping_diagnostic)
    .filter((entry) => entry?.tool === "fill_checkout");
}

test("모든 채우기 줄에 같은 실행 시각을, 승인 대조 뒤의 줄에는 Control Plane 의 ticket_id 와 같은 연결 키를 싣는다", async () => {
  const { ticket } = await fill({ product: PLAIN_PRODUCT });
  const entries = fillEntries();
  expect(entries.at(-1).stage).toBe("done");
  const times = new Set(entries.map((entry) => entry.at));
  expect(times.size).toBe(1);
  expect([...times][0]).toMatch(RUN_TIME);
  expect(entries[0]).not.toHaveProperty("run");
  for (const entry of entries.slice(1)) expect(entry.run).toBe(runOf(ticket));
});

for (const [name, config, args, reason, shape] of [
  [
    "층에 옵션 묶음도 드롭다운도 없음",
    { product: OPTION_PRODUCT, productAfterOpen: OPENED_PRODUCT },
    OPTION_ARGS,
    "option_form_missing",
    "lists_0",
  ],
  [
    "드롭다운에 고를 값이 없음",
    {
      product: OPTION_PRODUCT,
      productAfterOpen: OPENED_PRODUCT,
      layerOptions: 2,
      layerValues: ["검정"],
    },
    OPTION_ARGS,
    "list_missing",
    "lists_2",
  ],
  [
    "드롭다운 목록이 끝내 접혀 있음",
    {
      product: OPTION_PRODUCT,
      productAfterOpen: OPENED_PRODUCT,
      layerOptions: 2,
      layerValues: ["검정", "L"],
      layerOpensAfter: 99,
    },
    OPTION_ARGS,
    "list_closed",
    "list_collapsed",
  ],
  [
    "수량 칸이 없는데 수량이 2",
    { product: PLAIN_PRODUCT, quantityInput: false },
    { ...PLAIN_ARGS, quantity: 2, expectedTotalKrw: 6800 },
    "quantity_none",
    "quantities_0",
  ],
  [
    "바로구매가 끝내 막혀 있음",
    { product: PLAIN_PRODUCT, buyNowDisabled: true },
    PLAIN_ARGS,
    "buy_now_blocked",
    "buy_now_blocked",
  ],
] as const) {
  test(`층 단계에서 ${name}이면 멈춘 지점 ${reason} 과 층의 모양을 남긴다`, async () => {
    await fill(config as ShopConfig, args);
    const end = fillEntries().at(-1);
    expect(end.stage).toBe("layer.failed");
    expect(end.code).toBe("naver_shopping_checkout_failed");
    expect(end.reason).toBe(reason);
    // 입력의 모양만 남는다. 옵션 글과 주소는 남지 않는다.
    expect(end.options).toBe(String(args.optionLabels.length));
    expect(end.quantity).toBe(String(args.quantity));
    expect(end.product).toMatch(/^[0-9a-f]{16}$/);
    expect(end.missing).toContain("scope_layer");
    expect(end.missing).toContain(shape);
    expect(
      end.missing.some((word: string) => word.startsWith("viewport_")),
    ).toBe(true);
  });
}

test("드롭다운에서 멈추면 층의 모양 뒤에 목록이 펼쳐졌는지와 보이는 값 수를 남기고 다시 열기는 한 번뿐이다", async () => {
  await fill(
    {
      product: OPTION_PRODUCT,
      productAfterOpen: OPENED_PRODUCT,
      layerOptions: 2,
      layerValues: ["흰색"],
    },
    OPTION_ARGS,
  );
  let end = fillEntries().at(-1);
  expect(end.reason).toBe("list_missing");
  expect(end.missing.slice(-2)).toEqual(["list_expanded", "list_values_1"]);
  shop!.stop();
  forgetLeftTabs();
  written = [];
  await fill(
    {
      product: OPTION_PRODUCT,
      productAfterOpen: OPENED_PRODUCT,
      layerOptions: 2,
      layerValues: ["검정", "L"],
      layerOpensAfter: 99,
    },
    OPTION_ARGS,
  );
  end = fillEntries().at(-1);
  expect(end.reason).toBe("list_closed");
  expect(end.missing.slice(-2)).toEqual(["list_collapsed", "list_values_0"]);
  expect(shop!.count(OPEN_LAYER_OPTION)).toBe(2);
});

test("진단 줄에 주소, ticket, 화면 글이 섞이지 않는다", async () => {
  const runs: Array<[ShopConfig, Record<string, unknown>]> = [
    [{ product: PLAIN_PRODUCT }, PLAIN_ARGS],
    [{ product: PLAIN_PRODUCT, listStatus: 502 }, PLAIN_ARGS],
    [{ product: PLAIN_PRODUCT, buy: "nothing" }, PLAIN_ARGS],
    [
      {
        product: OPTION_PRODUCT,
        productAfterOpen: OPENED_PRODUCT,
        layerOptions: 2,
        layerValues: ["검정"],
      },
      OPTION_ARGS,
    ],
  ];
  for (const [config, args] of runs) {
    const { ticket } = await fill(config, args);
    const text = written.join("");
    for (const secret of [
      ticket,
      ticket.split(".")[0]!,
      shop!.url,
      shop!.claimUrl,
      PRODUCT_URL,
      "naver.com",
      "://",
      "합성",
      "검정",
    ])
      expect(text).not.toContain(secret);
    shop?.stop();
    shop = null;
    forgetLeftTabs();
    written = [];
  }
});
