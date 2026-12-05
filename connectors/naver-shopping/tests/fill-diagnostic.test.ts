/**
 * 주문서 채우기의 진단 줄(design.md 「채우기 진단」). 단계마다 실패를 만들어 그 단계 이름과 오류 이름이 나오는지,
 * 줄에 주소, ticket, 화면 글이 섞이지 않는지 본다.
 */
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { afterEach, beforeEach, expect, test } from "bun:test";
import { createServer } from "../src/server.ts";
import { BROWSER_URL_ENV } from "../src/session.ts";
import { forgetLeftTabs, readInTab, workInTab } from "../src/tab.ts";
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

/**
 * 승인한 실행처럼 채우기를 부르고 결과와 env 의 ticket 을 돌려준다. `resume` 을 주면 이어 가기 단계 env 를 더하고,
 * 그 단계가 `sheet` 면 비서가 주문서까지 간 것처럼 TAB1 을 주문서 탭으로 둔다.
 */
async function fill(
  config: ShopConfig,
  args: Record<string, unknown> = PLAIN_ARGS,
  approvalArgs: unknown = args,
  work: typeof workInTab = workInTab,
  resume?: { tab?: string; step: string },
) {
  shop = startFakeShop(config);
  if (resume?.step === "sheet")
    shop.tabs.set("TAB1", {
      id: "TAB1",
      screen: "sheet",
      href: SHEET_URL,
      quantity: 1,
    });
  const approval = approvalEnv(approvalArgs, shop.claimUrl);
  const env: Record<string, string | undefined> = {
    [BROWSER_URL_ENV]: shop.url,
    ...approval,
    ...(resume ? { FOS_APPROVAL_RESUME_JSON: JSON.stringify(resume) } : {}),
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

const SHEET = { tab: "TAB1", step: "sheet" };

test("start 는 단계마다 한 줄을 남기고 done 으로 끝난다", async () => {
  const { body } = await fill(
    { product: OPTION_PRODUCT, productAfterOpen: OPENED_PRODUCT },
    OPTION_ARGS,
  );
  expect(body.status).toBe("NAVIGATE");
  expect(stages()).toEqual([
    ["approval"],
    ["tab"],
    ["login"],
    ["price"],
    ["claim"],
    ["done"],
  ]);
});

test("sheet 는 승인 대조, 탭, 주문서 단계 줄을 남기고 done 으로 끝난다", async () => {
  const { body } = await fill(
    { product: PLAIN_PRODUCT, amounts: { total: 3300, summary: 3300 } },
    PLAIN_ARGS,
    PLAIN_ARGS,
    workInTab,
    SHEET,
  );
  expect(body.status).toBe("ORDER_SHEET_READY");
  expect(stages()).toEqual([["approval"], ["tab"], ["sheet"], ["done"]]);
});

for (const [name, config, args, approvalArgs, expected, resume] of [
  [
    "실행 원문이 인자와 다름",
    { product: PLAIN_PRODUCT },
    PLAIN_ARGS,
    { ...PLAIN_ARGS, expectedTotalKrw: 1 },
    ["approval.failed", "naver_shopping_claim_rejected"],
    undefined,
  ],
  [
    "새 탭을 열지 못함",
    { product: PLAIN_PRODUCT, newTabStatus: 502 },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["tab.failed", "naver_shopping_browser_unreachable"],
    undefined,
  ],
  [
    "다시 계산한 금액이 승인보다 큼",
    { product: { ...PLAIN_PRODUCT, salePrice: 600 } },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["price.failed", "naver_shopping_price_changed"],
    undefined,
  ],
  [
    "claim 이 거절됨",
    { product: PLAIN_PRODUCT, claimStatus: 409 },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["claim.failed", "naver_shopping_claim_rejected"],
    undefined,
  ],
  [
    "주문서 금액을 읽지 못함",
    { product: PLAIN_PRODUCT, amounts: { total: null, summary: null } },
    PLAIN_ARGS,
    PLAIN_ARGS,
    ["sheet.unknown", "amount_unread"],
    SHEET,
  ],
] as const) {
  test(`${name}이면 끝 줄이 ${expected.join(" ")} 이다`, async () => {
    await fill(config as ShopConfig, args, approvalArgs, workInTab, resume);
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

/** 채우기 줄 전체. */
function fillEntries() {
  return written
    .flatMap((chunk) => chunk.split("\n"))
    .filter(Boolean)
    .map((line) => JSON.parse(line).naver_shopping_diagnostic)
    .filter((entry) => entry?.tool === "fill_checkout");
}

test("모든 채우기 줄에 같은 실행 시각을, 승인 대조 뒤의 줄에는 Control Plane 의 ticket_id 와 같은 연결 키를, 끝 줄에는 입력의 모양을 싣는다", async () => {
  const { ticket } = await fill({ product: PLAIN_PRODUCT });
  const entries = fillEntries();
  expect(entries.at(-1)).toEqual({
    tool: "fill_checkout",
    stage: "done",
    missing: [],
    at: expect.stringMatching(RUN_TIME),
    run: runOf(ticket),
    options: "0",
    quantity: "1",
    product: expect.stringMatching(/^[0-9a-f]{16}$/),
  });
  const times = new Set(entries.map((entry) => entry.at));
  expect(times.size).toBe(1);
  expect([...times][0]).toMatch(RUN_TIME);
  expect(entries[0]).not.toHaveProperty("run");
  for (const entry of entries.slice(1)) expect(entry.run).toBe(runOf(ticket));
});

test("진단 줄에 주소, ticket, 화면 글이 섞이지 않는다", async () => {
  const runs: Array<
    [ShopConfig, Record<string, unknown>, { step: string } | undefined]
  > = [
    [{ product: PLAIN_PRODUCT }, PLAIN_ARGS, undefined],
    [{ product: PLAIN_PRODUCT, newTabStatus: 502 }, PLAIN_ARGS, undefined],
    [
      { product: OPTION_PRODUCT, productAfterOpen: OPENED_PRODUCT },
      OPTION_ARGS,
      undefined,
    ],
    [
      { product: OPTION_PRODUCT, amounts: { total: null, summary: null } },
      OPTION_ARGS,
      SHEET,
    ],
  ];
  for (const [config, args, resume] of runs) {
    const { ticket } = await fill(config, args, args, workInTab, resume);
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
