import { z } from "zod";
import { TossinvestError, type UpstreamError } from "./errors.ts";
import { isObject, type JsonObject } from "./values.ts";
import { apiErrorCode, type Exchange } from "./transport.ts";
import { SYMBOL } from "./constants.ts";
import { operationFor } from "./api-contract.ts";

/** 함수 선언이라야 `if (!조건) reject();` 뒤에서 타입이 좁혀진다. */
export function reject(): never {
  throw new TossinvestError("TOSSINVEST_INVALID_INPUT");
}
/**
 * 값을 바꾸지 않는 schema 로 원문을 확인하고 그 타입으로 좁힌다.
 * parse 결과로 바꾸지 않아 승인한 원문의 칸 순서와 객체가 그대로 남는다.
 */
export const matches = <T extends z.ZodType>(
  schema: T,
  value: unknown,
): value is z.output<T> => schema.safeParse(value).success;
export const REJECTED = "TOSSINVEST_ORDER_REJECTED";
const AFTER_SEND = new Set([
  REJECTED,
  "TOSSINVEST_INVALID_INPUT",
  "TOSSINVEST_UNAUTHORIZED",
  "TOSSINVEST_IP_NOT_ALLOWED",
  "TOSSINVEST_FORBIDDEN",
  "TOSSINVEST_ACCOUNT_NOT_FOUND",
  "TOSSINVEST_OUTCOME_UNKNOWN",
]);
export const UNKNOWN = "TOSSINVEST_OUTCOME_UNKNOWN";
/** fetch가 시작된 뒤에는 명백한 거절만 FAILED로 보존한다. */
export function financialFailure(error: unknown, started: boolean): never {
  if (
    started &&
    !(error instanceof TossinvestError && AFTER_SEND.has(error.code))
  )
    throw new TossinvestError(UNKNOWN);
  throw error;
}
export const TRADE_OPERATIONS = {
  create_order: "CREATE",
  modify_order: "MODIFY",
  cancel_order: "CANCEL",
} as const;
export type TradeTool = keyof typeof TRADE_OPERATIONS;
export function financialOperation(method: "POST" | "DELETE", path: string) {
  const operation = operationFor(method, path);
  if (!["createOrder", "modifyOrder", "cancelOrder"].includes(operation.id))
    reject();
  return operation;
}
const text = z.string().min(1);
const decimal = text.max(30).regex(/^[0-9]+(?:\.[0-9]+)?$/);
const orderId = text.max(256).regex(/^[^\x00-\x1f\x7f-\x9f]+$/);
const orderType = z.enum(["LIMIT", "MARKET"]);
const side = z.enum(["BUY", "SELL"]);
const tif = z.enum(["DAY", "OPG", "CLS"]);
const quantities = {
  quantity: decimal.optional(),
  price: decimal.optional(),
};
export const MODEL_SCHEMAS = {
  create_order: z.strictObject({
    symbol: text.regex(SYMBOL),
    side,
    orderType,
    ...quantities,
    orderAmount: decimal.optional(),
    timeInForce: tif.optional(),
    confirmHighValueOrder: z.boolean().optional(),
  }),
  modify_order: z.strictObject({
    orderId,
    orderType,
    ...quantities,
    confirmHighValueOrder: z.literal(false).optional(),
  }),
  cancel_order: z.strictObject({ orderId }),
};
export const expectedSchema = z.strictObject({
  orderId,
  symbol: text.regex(SYMBOL),
  currency: z.enum(["KRW", "USD"]),
  side,
  quantity: decimal,
  orderAmount: decimal.nullable(),
  price: decimal.nullable(),
  orderType,
  timeInForce: tif,
  status: z.enum(["PENDING", "PARTIAL_FILLED"]),
  execution: z.strictObject({ filledQuantity: decimal }),
});
export type ExpectedOrder = z.output<typeof expectedSchema>;
const scope = { account_seq: text, market: text, currency: text };
export const EXECUTION_SCHEMAS = {
  create_order: z.strictObject({
    symbol: text.regex(SYMBOL),
    side,
    orderType,
    ...quantities,
    orderAmount: decimal.optional(),
    timeInForce: tif,
    clientOrderId: z.uuid(),
    confirmHighValueOrder: z.literal(true).optional(),
    ...scope,
  }),
  modify_order: z.strictObject({
    orderId,
    orderType,
    ...quantities,
    ...scope,
    expected_order: expectedSchema,
  }),
  cancel_order: z.strictObject({
    orderId,
    ...scope,
    expected_order: expectedSchema,
  }),
};

/** 숫자 변환 없이 decimal 표기만 정규화한다. */
export function canonicalDecimal(value: unknown, zero = false): string {
  if (typeof value !== "string" || !decimal.safeParse(value).success) reject();
  const [whole, fraction = ""] = (value as string).split(".");
  const integer = whole!.replace(/^0+(?=\d)/, "");
  const tail = fraction.replace(/0+$/, "");
  const normalized = integer + (tail ? `.${tail}` : "");
  if (!zero && normalized === "0") reject();
  return normalized;
}

/** 공식 StockInfo.market과 currency가 모두 맞아야 시장을 정한다. */
export function country(market: unknown, currency: unknown): "KR" | "US" {
  if (
    ["KOSPI", "KOSDAQ", "KR_ETC"].includes(String(market)) &&
    currency === "KRW"
  )
    return "KR";
  if (
    ["NYSE", "NASDAQ", "AMEX", "US_ETC"].includes(String(market)) &&
    currency === "USD"
  )
    return "US";
  return reject();
}
function priceCheck(price: unknown, region: string) {
  const value = canonicalDecimal(price);
  const [integer, fraction = ""] = value.split(".");
  const scale = region === "KR" ? 0 : integer === "0" ? 4 : 2;
  if (fraction.length > scale) reject();
}

/** 정정과 취소의 대상이 승인한 원주문과 같은 주문, 같은 통화인지 확인한다. */
function targetCheck(
  args: z.output<(typeof EXECUTION_SCHEMAS)["modify_order" | "cancel_order"]>,
) {
  if (
    args.orderId !== args.expected_order.orderId ||
    args.currency !== args.expected_order.currency
  )
    reject();
}

/** 승인 후에는 기본값이나 값을 보충하지 않고 공식 본문의 칸만 고른다. */
export function tradingBody(tool: TradeTool, args: unknown): JsonObject {
  if (tool === "cancel_order") {
    if (!matches(EXECUTION_SCHEMAS.cancel_order, args)) reject();
    country(args.market, args.currency);
    targetCheck(args);
    return {};
  }
  if (tool === "modify_order") {
    if (!matches(EXECUTION_SCHEMAS.modify_order, args)) reject();
    const region = country(args.market, args.currency);
    targetCheck(args);
    if ((args.orderType === "LIMIT") !== Object.hasOwn(args, "price")) reject();
    if (args.price !== undefined) priceCheck(args.price, region);
    // 금액 원주문의 LIMIT 전환은 현재 표시 값·소비 계약으로 표현할 수 없다.
    if (args.expected_order.orderAmount !== null && args.orderType === "LIMIT")
      reject();
    if (
      !(
        region === "KR"
          ? ["DAY", "OPG"]
          : args.orderType === "LIMIT"
            ? ["DAY", "CLS"]
            : ["DAY"]
      ).includes(args.expected_order.timeInForce)
    )
      reject();
    if ((region === "KR") !== Object.hasOwn(args, "quantity")) reject();
    if (
      args.quantity !== undefined &&
      canonicalDecimal(args.quantity).includes(".")
    )
      reject();
    return { orderType: args.orderType, ...pick(args, ["quantity", "price"]) };
  }
  if (!matches(EXECUTION_SCHEMAS[tool], args)) reject();
  const region = country(args.market, args.currency);
  if ((args.orderType === "LIMIT") !== Object.hasOwn(args, "price")) reject();
  if (args.price !== undefined) priceCheck(args.price, region);
  if (Object.hasOwn(args, "quantity") === Object.hasOwn(args, "orderAmount"))
    reject();
  if (
    !(
      region === "KR"
        ? ["DAY", "OPG"]
        : args.orderType === "LIMIT"
          ? ["DAY", "CLS"]
          : ["DAY"]
    ).includes(args.timeInForce)
  )
    reject();
  if (args.orderAmount !== undefined) {
    canonicalDecimal(args.orderAmount);
    if (
      region !== "US" ||
      args.orderType !== "MARKET" ||
      args.timeInForce !== "DAY"
    )
      reject();
    return pick(args, [
      "symbol",
      "side",
      "orderType",
      "orderAmount",
      "clientOrderId",
      "confirmHighValueOrder",
    ]);
  }
  const value = canonicalDecimal(args.quantity);
  if (
    value.includes(".") &&
    !(
      region === "US" &&
      args.orderType === "MARKET" &&
      args.side === "SELL" &&
      value.split(".")[1]!.length <= 6
    )
  )
    reject();
  return pick(args, [
    "symbol",
    "side",
    "orderType",
    "quantity",
    "price",
    "timeInForce",
    "clientOrderId",
    "confirmHighValueOrder",
  ]);
}
const pick = (args: JsonObject, fields: string[]): JsonObject =>
  Object.fromEntries(
    fields
      .filter((key) => Object.hasOwn(args, key))
      .map((key) => [key, args[key]]),
  );

/**
 * 재조회에서는 거래 의도와 체결 수량을 보존하고 표시용 부가 필드는 제외한다.
 *
 * 지정가 주문의 `orderAmount` 도 부가 필드로 본다. 공식 문서(1.2.24, 1.2.28)는 금액 시장가 주문 밖에서 null 이라 적지만,
 * 실제 응답은 지정가 수량 주문에도 가격×수량을 채운다. 지정가 주문의 의도는 `price` 와 `quantity` 가 갖는다.
 * 금액 주문은 시장가로만 낼 수 있어 시장가 주문의 값은 그대로 둔다.
 */
export function expectedOrder(order: unknown): ExpectedOrder {
  if (!isObject(order)) reject();
  const projected = {
    ...pick(order, [
      "orderId",
      "symbol",
      "currency",
      "side",
      "quantity",
      "orderType",
      "timeInForce",
      "status",
    ]),
    orderAmount:
      order.orderType === "LIMIT" ? null : (order.orderAmount ?? null),
    price: order.price ?? null,
    execution: {
      filledQuantity: isObject(order.execution)
        ? order.execution.filledQuantity
        : undefined,
    },
  };
  if (!matches(expectedSchema, projected)) reject();
  canonicalDecimal(projected.execution.filledQuantity, true);
  canonicalDecimal(projected.quantity);
  if ((projected.orderType === "LIMIT") !== (projected.price !== null))
    reject();
  if (projected.price !== null) canonicalDecimal(projected.price);
  if (projected.orderAmount !== null) {
    canonicalDecimal(projected.orderAmount);
    if (projected.orderType !== "MARKET") reject();
  }
  return projected;
}

// 1.2.24의 operation별 명백한 거절 코드다. 알 수 없는 코드와 처리 중 응답은 UNKNOWN이다.
const TERMINAL = new Set([
  "already-filled",
  "already-canceled",
  "already-modified",
  "already-rejected",
]);
const UNAUTHORIZED = [
  "invalid-token",
  "expired-token",
  "token-revoked",
  "login-user-not-found",
];
const FORBIDDEN = ["forbidden", "ip-not-allowed", "edge-blocked"];
const REJECTIONS: Record<string, Record<number, string[]>> = {
  createOrder: {
    400: [
      "account-header-required",
      "confirm-high-value-required",
      "invalid-request",
    ],
    401: UNAUTHORIZED,
    403: FORBIDDEN,
    422: [
      "account-restricted",
      "amount-order-outside-regular-hours",
      "fractional-quantity-outside-regular-hours",
      "idempotency-key-conflict",
      "insufficient-buying-power",
      "investor-exchange-not-integrated",
      "market-not-supported-for-stock",
      "max-order-amount-exceeded",
      "order-hours-closed",
      "order-type-not-allowed",
      "prerequisite-required",
      "price-out-of-range",
      "stock-restricted",
    ],
  },
  modifyOrder: {
    400: [
      "account-header-required",
      "confirm-high-value-required",
      "invalid-request",
      "us-modify-quantity-not-supported",
    ],
    401: UNAUTHORIZED,
    403: FORBIDDEN,
    404: ["account-not-found", "order-not-found"],
    422: [
      "account-restricted",
      "investor-exchange-not-integrated",
      "max-order-amount-exceeded",
      "modify-restricted",
      "order-hours-closed",
      "prerequisite-required",
    ],
  },
  cancelOrder: {
    400: ["account-header-required"],
    401: UNAUTHORIZED,
    403: FORBIDDEN,
    404: ["order-not-found"],
    422: ["cancel-restricted", "order-hours-closed"],
  },
};
/** 공식 ErrorResponse.error 모양이 아니면 undefined 다. */
function officialError(data: unknown): UpstreamError | undefined {
  if (!isObject(data) || !isObject(data.error)) return undefined;
  const { requestId, message, code, data: detail } = data.error;
  if (
    typeof requestId !== "string" ||
    typeof message !== "string" ||
    typeof code !== "string" ||
    !(detail === undefined || detail === null || isObject(detail))
  )
    return undefined;
  return { code, message, data: detail ?? undefined };
}

export function financialResult(
  operationId: string,
  response: Exchange,
): JsonObject {
  const data = isObject(response.data) ? response.data : {};
  if (!response.ok) {
    const error = officialError(data);
    const rejected =
      error !== undefined &&
      (REJECTIONS[operationId]?.[response.status]?.includes(error.code) ||
        (response.status === 409 &&
          ["modifyOrder", "cancelOrder"].includes(operationId) &&
          TERMINAL.has(error.code)));
    const code = rejected
      ? response.status === 401 ||
        response.status === 403 ||
        error.code === "account-not-found"
        ? apiErrorCode(response)
        : REJECTED
      : UNKNOWN;
    throw new TossinvestError(code, undefined, error);
  }
  const orderId = isObject(data.result) ? data.result.orderId : undefined;
  if (
    response.status !== 200 ||
    typeof orderId !== "string" ||
    !orderId ||
    orderId.length > 256
  )
    throw new TossinvestError(UNKNOWN);
  return data;
}
