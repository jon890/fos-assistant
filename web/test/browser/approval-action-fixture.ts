import { readFileSync } from "node:fs";

/** 승인 카드 테스트가 함께 쓰는 합성 승인 줄이다. 브라우저 테스트와 단위 테스트가 같은 줄을 그린다. */

export const ACTION_ID = "0f0e0d0c-0b0a-4908-8706-050403020100";
export const TOOL_NAME = "write_note";
const PRODUCED_CATALOG = JSON.parse(
  readFileSync(
    new URL(
      "../../../test/resources/connector-argument-catalog.json",
      import.meta.url,
    ),
    "utf8",
  ),
);
export const MASKED_DTO = JSON.parse(
  readFileSync(
    new URL(
      "../../../test/resources/connector-argument-masked-action.json",
      import.meta.url,
    ),
    "utf8",
  ),
);

export type Action = Record<string, unknown> & { status: string };

export function action(overrides: Record<string, unknown> = {}): Action {
  return {
    actionId: ACTION_ID,
    connectorId: "demo-notes",
    toolName: TOOL_NAME,
    title: "메모 쓰기",
    risk: "WRITE",
    status: "PENDING",
    argsJson: JSON.stringify({ title: "장보기", count: 3 }),
    resultText: null,
    errorCode: null,
    createdAt: "2026-09-30T12:00:00Z",
    expiresAt: "2026-10-01T12:00:00Z",
    grantAllowed: true,
    hiddenArgs: false,
    ...overrides,
  };
}

/** 라벨 만들기 승인 줄이다. 운영에서 본 모양처럼 값이 빈 인자와 원 이름 인자를 함께 싣는다. */
export function labelAction(
  index: number,
  name: string,
  overrides: Record<string, unknown> = {},
): Action {
  return action({
    actionId: `0f0e0d0c-0b0a-4908-8706-0504030201${String(index).padStart(2, "0")}`,
    connectorId: "gmail",
    toolName: "create_label",
    title: "라벨 만들기",
    argsJson: JSON.stringify({
      name,
      label_list_visibility: "labelShow",
      message_list_visibility: "show",
      background_color: "",
      text_color: "",
    }),
    ...overrides,
  });
}

export const LABELS = ["업무", "가족", "영수증", "뉴스레터"];

/** 합성 값으로 만든 금융 요약이다. */
export function financial(overrides: Record<string, unknown> = {}) {
  return {
    available: true,
    accountSeq: "7",
    operation: "CREATE",
    symbol: "TESTCO",
    market: "US",
    currency: "USD",
    side: "BUY",
    quantity: null,
    orderAmount: "12.5",
    price: null,
    orderType: "MARKET",
    timeInForce: "DAY",
    orderId: null,
    normalization: [],
    ...overrides,
  };
}

export function financialAction(
  index: number,
  overrides: Record<string, unknown> = {},
): Action {
  return action({
    actionId: `0f0e0d0c-0b0a-4908-8706-0504030202${String(index).padStart(2, "0")}`,
    connectorId: "tossinvest",
    toolName: "create_order",
    title: "주문 넣기",
    risk: "FINANCIAL",
    grantAllowed: false,
    conversationGrantAllowed: false,
    argsJson: JSON.stringify({ v: 1, tool: "create_order" }),
    financial: financial(),
    ...overrides,
  });
}

/** 주문서 준비 줄(구매)의 카드 요약. 합성 값이다. */
export function checkout(overrides: Record<string, unknown> = {}) {
  return {
    available: true,
    title: "합성 상품",
    store: "합성몰",
    options: [{ name: "색", value: "검정" }],
    quantity: 2,
    itemAmountKrw: 22000,
    shippingFeeKrw: 3000,
    expectedTotalKrw: 25000,
    regionalExtraFee: false,
    url: "https://smartstore.naver.com/shop/products/1",
    ...overrides,
  };
}

export function checkoutAction(
  overrides: Record<string, unknown> = {},
): Action {
  return action({
    actionId: "0f0e0d0c-0b0a-4908-8706-050403020399",
    connectorId: "naver-shopping",
    toolName: "fill_checkout",
    title: "주문서 채우기",
    risk: "PURCHASE",
    grantAllowed: false,
    conversationGrantAllowed: false,
    argsJson: JSON.stringify({ checkout: 1 }),
    checkout: checkout(),
    ...overrides,
  });
}

/** 메일 플러그인이 선언한 인자 이름이다. 실제 Python 카탈로그가 낸 값이다. */
export const MAIL_LABELS = PRODUCED_CATALOG.find(
  (entry: { id: string }) => entry.id === "gmail",
).tools.send_message.arg_labels;
