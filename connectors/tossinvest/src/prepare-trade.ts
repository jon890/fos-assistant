import { randomUUID } from "node:crypto";
import type { Tossinvest } from "./client.ts";
import { validAccountSeq } from "./constants.ts";
import {
  MODEL_SCHEMAS,
  TRADE_OPERATIONS,
  canonicalDecimal,
  country,
  expectedOrder,
  matches,
  reject,
  tradingBody,
  type TradeTool,
} from "./trading-body.ts";
import { findRow, type JsonObject } from "./values.ts";

/** 세 도구의 모델 인자를 합친 정규화 전후의 값이다. 도구마다 필요한 칸은 schema 가 먼저 확인한다. */
type TradeInput = Partial<
  Record<
    | "orderId"
    | "symbol"
    | "side"
    | "orderType"
    | "timeInForce"
    | "quantity"
    | "orderAmount"
    | "price",
    string
  >
> & { confirmHighValueOrder?: boolean };

const NORMALIZED_LABELS = {
  symbol: "종목 변경",
  timeInForce: "주문 유효 시간 변경",
  quantity: "수량 변경",
  orderAmount: "주문 금액 변경",
  price: "가격 변경",
};

export const orderPath = (id: string) =>
  `/api/v1/orders/${encodeURIComponent(id)}`;

/** 공개 get_order 등록에 기대지 않는 내부 원주문 조회다. */
export async function readExpectedOrder(client: Tossinvest, id: string) {
  const response = await client.request(orderPath(id), { account: true });
  const expected = expectedOrder(response.result);
  if (expected.orderId !== id) reject();
  return expected;
}

/** prepare만 정규화·기본값·UUID를 만든다. 승인 뒤 같은 과정을 되풀이하지 않는다. */
export async function prepareTrade(
  client: Tossinvest,
  tool: TradeTool,
  raw: unknown,
) {
  const schema = MODEL_SCHEMAS[tool];
  if (!schema || !matches(schema, raw)) reject();
  const input: TradeInput = { ...raw };
  if (
    tool !== "cancel_order" &&
    (input.orderType === "LIMIT") !== Object.hasOwn(input, "price")
  )
    reject();
  if (
    tool === "create_order" &&
    Object.hasOwn(input, "quantity") === Object.hasOwn(input, "orderAmount")
  )
    reject();
  if (input.confirmHighValueOrder !== true) delete input.confirmHighValueOrder;
  const normalization: Array<{
    field: keyof typeof NORMALIZED_LABELS;
    before: string | null;
    after: string;
  }> = [];
  const normalize = (field: keyof typeof NORMALIZED_LABELS, after: string) => {
    if (input[field] !== after)
      normalization.push({ field, before: input[field] ?? null, after });
    input[field] = after;
  };
  if (tool === "create_order") {
    normalize("symbol", (input.symbol ?? reject()).toUpperCase());
    normalize("timeInForce", input.timeInForce ?? "DAY");
  }
  for (const field of ["quantity", "orderAmount", "price"] as const)
    if (Object.hasOwn(input, field))
      normalize(field, canonicalDecimal(input[field]));

  const account = client.env.TOSSINVEST_ACCOUNT_SEQ;
  if (!account || !validAccountSeq(account)) reject();
  const original =
    tool === "create_order"
      ? null
      : await readExpectedOrder(client, input.orderId ?? reject());
  const symbol = original?.symbol ?? input.symbol ?? reject();
  const [accounts, stocks] = await Promise.all([
    client.request("/api/v1/accounts"),
    client.request("/api/v1/stocks", {
      query: new URLSearchParams({ symbols: symbol }),
    }),
  ]);
  const accountRow = findRow(accounts.result, "accountSeq", account);
  const stock = findRow(stocks.result, "symbol", symbol);
  if (!accountRow || !stock) reject();
  const { market, currency } = stock;
  const { accountNo } = accountRow;
  if (
    typeof market !== "string" ||
    typeof currency !== "string" ||
    typeof accountNo !== "string"
  )
    reject();
  country(market, currency);
  if (original && original.currency !== currency) reject();
  const digits = accountNo.replace(/\D/g, "");
  if (digits.length < 4) reject();
  const scope = {
    account_seq: account,
    market,
    currency,
  };
  const executionArgs: JsonObject =
    tool === "create_order"
      ? { ...input, clientOrderId: randomUUID(), ...scope }
      : { ...input, ...scope, expected_order: original };
  tradingBody(tool, executionArgs);

  const originalDisplay =
    original === null
      ? null
      : {
          orderId: original.orderId,
          symbol: original.symbol,
          market,
          currency: original.currency,
          side: original.side,
          quantity: original.quantity,
          orderAmount: original.orderAmount,
          price: original.price,
          orderType: original.orderType,
          timeInForce: original.timeInForce,
          status: original.status,
          filledQuantity: original.execution.filledQuantity,
        };
  const display = tool === "cancel_order" ? original! : input;
  const summary = {
    account: digits.slice(-4),
    symbol,
    market,
    currency,
    side: original?.side ?? input.side,
    quantity: display.quantity ?? original?.quantity ?? null,
    orderAmount: display.orderAmount ?? original?.orderAmount ?? null,
    price: display.price ?? null,
    orderType: display.orderType,
    timeInForce: original?.timeInForce ?? input.timeInForce,
    operation: TRADE_OPERATIONS[tool],
    orderId: original?.orderId ?? null,
    original: originalDisplay,
    normalization,
  };
  if (client.env.TOSSINVEST_ACCOUNT_SEQ !== account) reject();
  const rows: { label: string; value: string; ref?: string }[] = [
    { label: "계좌 끝자리", value: summary.account },
  ];
  const addRow = (
    label: string,
    value: string | null | undefined,
    ref?: string,
    rendered = value,
  ) => {
    if (value == null || rendered == null) return;
    rows.push({
      label,
      value: rendered,
      ...(ref && executionArgs[ref] === value ? { ref } : {}),
    });
  };
  addRow("종목", symbol, "symbol");
  addRow("시장", market, "market");
  addRow("통화", currency, "currency");
  addRow(
    "구분",
    summary.side,
    "side",
    summary.side === "BUY" ? "매수 (BUY)" : "매도 (SELL)",
  );
  addRow(
    "주문 유형",
    summary.orderType,
    "orderType",
    summary.orderType === "LIMIT" ? "지정가 (LIMIT)" : "시장가 (MARKET)",
  );
  addRow("주문 유효 시간", summary.timeInForce, "timeInForce");
  addRow("수량", summary.quantity, "quantity");
  addRow("주문 금액", summary.orderAmount, "orderAmount");
  addRow("가격", summary.price, "price");
  if (summary.orderId && summary.orderId.length <= 100) {
    addRow("주문 번호", summary.orderId, "orderId");
  } else if (summary.orderId) {
    const first = Array.from(summary.orderId).slice(0, 40).join("");
    const last = Array.from(summary.orderId).slice(-8).join("");
    addRow("주문 번호", `${first}…${last}`);
  }
  addRow("원주문 상태", originalDisplay?.status ?? null);
  addRow("체결 수량", originalDisplay?.filledQuantity ?? null);
  for (const { field, before, after } of normalization) {
    addRow(NORMALIZED_LABELS[field], `${before ?? "입력 생략"} → ${after}`);
  }
  const notices =
    input.confirmHighValueOrder === true
      ? [
          {
            tone: "warning",
            text: "1억원 이상 주문 동의를 함께 보내요",
            consent: "confirmHighValueOrder",
          },
        ]
      : [];
  const title =
    tool === "create_order"
      ? "주문"
      : tool === "cancel_order"
        ? "주문 취소"
        : "주문 정정";
  return {
    v: 1,
    executionArgs,
    summary: { ...summary, display: { title, rows, notices } },
  };
}
