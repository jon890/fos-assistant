import { randomUUID } from "node:crypto";
import { SCHEMAS } from "./api-contract.ts";
import type { Tossinvest } from "./client.ts";
import { validAccountSeq } from "./constants.ts";
import { orderSegment } from "./conditional-read-tools.ts";
import { officialFields } from "./official-response.ts";
import {
  CONDITIONAL_MODEL_SCHEMAS,
  CONDITIONAL_OPERATIONS,
  checkDetail,
  checkOcoPrice,
  conditionalBody,
  expireRange,
  type ConditionalDetail,
  type ConditionalTool,
  type ConditionalWrite,
} from "./conditional-body.ts";
import { canonicalDecimal, country, matches, reject } from "./trading-body.ts";
import { findRow, type JsonObject } from "./values.ts";

export const conditionalPath = (id: string) =>
  `/api/v1/conditional-orders/${orderSegment(id)}`;

/** 공개 조회 등록에 기대지 않는 현재 원주문 조회다. 공식 필드만 투영하고 null 과 부재를 보존한다. */
export async function readExpectedConditionalOrder(
  client: Tossinvest,
  id: string,
) {
  const envelope = await client.request(conditionalPath(id), { account: true });
  const detail = officialFields(
    envelope.result,
    SCHEMAS.ConditionalOrderDetailResponse,
  );
  checkDetail(detail);
  if (detail.conditionalOrderId !== id) reject();
  return detail;
}

/** OCO 의 현재가다. 값은 decimal 문자열 그대로 비교한다. */
export async function readLastPrice(client: Tossinvest, symbol: string) {
  const prices = await client.request("/api/v1/prices", {
    query: new URLSearchParams({ symbols: symbol }),
  });
  const row = findRow(prices.result, "symbol", symbol);
  if (typeof row?.lastPrice !== "string") reject();
  return row.lastPrice;
}

// normalization 은 종목, 수량, 이 경로 순서대로 실제 표기 변경만 남긴다.
const NORMALIZED_LEGS = [
  ["first", "triggerPrice"],
  ["first", "orderPrice"],
  ["second", "triggerPrice"],
  ["second", "orderPrice"],
] as const;

/** 세 도구의 모델 인자를 합친 정규화 전후의 값이다. 도구마다 필요한 칸은 schema 가 먼저 확인한다. */
type ConditionalInput = Partial<
  Pick<
    ConditionalWrite,
    "type" | "quantity" | "orderType" | "expireDate" | "first" | "second"
  >
> & {
  conditionalOrderId?: string;
  symbol?: string;
  confirmHighValueOrder?: boolean;
};

/** prepare 만 정규화와 UUID 를 만든다. 승인 뒤 같은 과정을 되풀이하지 않는다. */
export async function prepareConditionalTrade(
  client: Tossinvest,
  tool: ConditionalTool,
  raw: unknown,
) {
  const schema = CONDITIONAL_MODEL_SCHEMAS[tool];
  if (!schema || !matches(schema, raw)) reject();
  const input: ConditionalInput = structuredClone(raw);
  if (
    tool !== "create_conditional_order" ||
    input.confirmHighValueOrder !== true
  )
    delete input.confirmHighValueOrder;
  const normalization: Array<{
    field: string;
    before: string | null;
    after: string;
  }> = [];
  const normalized = (field: string, before: string, after: string) => {
    if (before !== after) normalization.push({ field, before, after });
    return after;
  };
  const { symbol: rawSymbol, quantity } = input;
  if (rawSymbol !== undefined)
    input.symbol = normalized("symbol", rawSymbol, rawSymbol.toUpperCase());
  if (quantity !== undefined)
    input.quantity = normalized(
      "quantity",
      quantity,
      canonicalDecimal(quantity),
    );
  for (const [name, key] of NORMALIZED_LEGS) {
    const holder = input[name];
    const before = holder?.[key];
    if (!holder || before === undefined) continue;
    holder[key] = normalized(
      `${name}.${key}`,
      before,
      canonicalDecimal(before),
    );
  }
  // 만료일을 말하지 않은 만들기는 가장 긴 기간을 넣고 카드에 보인다(spec DECISION32). 기록은 목록의 맨 끝이다.
  if (
    tool === "create_conditional_order" &&
    !Object.hasOwn(input, "expireDate")
  ) {
    input.expireDate = expireRange().limit;
    normalization.push({
      field: "expireDate",
      before: null,
      after: input.expireDate,
    });
  }

  const account = client.env.TOSSINVEST_ACCOUNT_SEQ;
  if (!account || !validAccountSeq(account)) reject();
  const create = tool === "create_conditional_order";
  const original = create
    ? null
    : await readExpectedConditionalOrder(
        client,
        input.conditionalOrderId ?? reject(),
      );
  const symbol = original?.symbol ?? input.symbol ?? reject();
  const [accounts, stocks, lastPrice] = await Promise.all([
    client.request("/api/v1/accounts"),
    client.request("/api/v1/stocks", {
      query: new URLSearchParams({ symbols: symbol }),
    }),
    tool !== "cancel_conditional_order" && input.type === "OCO"
      ? readLastPrice(client, symbol)
      : null,
  ]);
  const accountRow = findRow(accounts.result, "accountSeq", account);
  const stock = findRow(stocks.result, "symbol", symbol);
  if (!accountRow || !stock) reject();
  const { market, currency } = stock;
  const { accountNo } = accountRow;
  if (typeof currency !== "string" || typeof accountNo !== "string") reject();
  const region = country(market, currency);
  const digits = accountNo.replace(/\D/g, "");
  if (digits.length < 4) reject();
  const scope = {
    account_seq: account,
    market,
    currency,
  };
  const executionArgs: JsonObject = create
    ? { ...input, ...scope, clientOrderId: randomUUID() }
    : { ...input, ...scope, expected_conditional_order: original };
  conditionalBody(tool, executionArgs);
  if (lastPrice !== null) checkOcoPrice(input, lastPrice);

  // 취소는 원주문의 조회 leg 를 표시한다. 유효기간 부재는 표시에서만 null 이다.
  const shown = tool === "cancel_conditional_order" ? original! : input;
  const summary = {
    orderKind: "CONDITIONAL",
    account: digits.slice(-4),
    operation: CONDITIONAL_OPERATIONS[tool],
    conditionalOrderId: original?.conditionalOrderId ?? null,
    symbol,
    market: region,
    currency,
    type: shown.type,
    quantity: shown.quantity,
    orderType: shown.orderType,
    expireDate: shown.expireDate ?? null,
    first: shown.first,
    second: shown.second ?? null,
    original,
    normalization,
    display: conditionalDisplay(
      tool,
      shown,
      symbol,
      normalization,
      region,
      currency,
      input.confirmHighValueOrder === true,
    ),
  };
  if (client.env.TOSSINVEST_ACCOUNT_SEQ !== account) reject();
  return { v: 1, executionArgs, summary };
}

const TYPE_LABELS: Record<string, string> = {
  SINGLE: "한 조건",
  OCO: "둘 중 먼저 닿는 쪽",
  OTO: "사고 나서 팔기",
};

const STATUS_LABELS: Record<string, string> = {
  WATCHING: "감시 중",
  PAUSED: "일시 중지",
  ORDERING: "주문 중",
  ORDERED: "주문됨",
  COMPLETED: "완료",
  EXPIRED: "만료",
  HOLDING: "대기 중",
  CANCELED: "취소됨",
};

/** 카드에 보일 조건이다. 취소는 조회한 원주문이라 상태와 목표 수익률이 있고, 나머지는 모델 인자다. */
type ShownLeg = Pick<ConditionalDetail["first"], "orderSide"> &
  Partial<ConditionalDetail["first"]>;
type ShownCondition = Partial<
  Pick<
    ConditionalDetail,
    "type" | "status" | "quantity" | "orderType" | "expireDate"
  >
> & { first?: ShownLeg; second?: ShownLeg | null };

function conditionalDisplay(
  tool: ConditionalTool,
  shown: ShownCondition,
  symbol: string,
  normalization: Array<{
    field: string;
    before: string | null;
    after: string;
  }>,
  region: string,
  currency: string,
  consented: boolean,
) {
  if (!shown.type || !shown.quantity) reject();
  const cancel = tool === "cancel_conditional_order";
  const prefix = cancel ? "expected_conditional_order." : "";
  const rows: Array<{ label: string; value: string; ref?: string }> = [];
  const add = (label: string, value: string, ref?: string) => {
    rows.push(ref ? { label, value, ref: prefix + ref } : { label, value });
  };
  const symbolRef =
    tool === "modify_conditional_order"
      ? "expected_conditional_order.symbol"
      : "symbol";
  add(`종목 (${region})`, symbol, symbolRef);
  add("조건 종류", `${TYPE_LABELS[shown.type]} (${shown.type})`, "type");
  add("수량 (주)", shown.quantity, "quantity");
  // 기본 만료일은 따로 행을 두지 않고 만료일 행에 밝힌다. 표기 변경 행과 합쳐 16행 상한을 넘지 않게 한다.
  const defaulted = normalization.some((change) => change.before === null);
  add(
    "만료일",
    shown.expireDate
      ? defaulted
        ? `기본값 1년 (${shown.expireDate})`
        : shown.expireDate
      : "없음",
    shown.expireDate ? "expireDate" : undefined,
  );
  if (cancel && shown.status)
    add("지금 상태", STATUS_LABELS[shown.status] ?? shown.status);
  let triggered = false;
  for (const [index, key] of (["first", "second"] as const).entries()) {
    const leg = shown[key];
    if (!leg) continue;
    const condition = `조건 ${index + 1}`;
    const side = leg.orderSide === "BUY" ? "매수" : "매도";
    add(`${condition} 방향`, `${side} (${leg.orderSide})`, `${key}.orderSide`);
    if (leg.type === "PROFIT_RATE") {
      add(
        `${condition} 목표 수익률 (%)`,
        leg.targetProfitRate ?? "없음",
        leg.targetProfitRate == null ? undefined : `${key}.targetProfitRate`,
      );
    } else {
      add(
        `${condition} 감시가 (${currency})`,
        leg.triggerPrice ?? "없음",
        leg.triggerPrice == null ? undefined : `${key}.triggerPrice`,
      );
    }
    if (shown.orderType === "MARKET") {
      add(`${condition} 주문가`, "시장가");
    } else {
      add(
        `${condition} 주문가 (${currency})`,
        leg.orderPrice ?? "없음",
        leg.orderPrice == null ? undefined : `${key}.orderPrice`,
      );
    }
    if (cancel && leg.status) {
      add(`${condition} 상태`, STATUS_LABELS[leg.status] ?? leg.status);
      triggered ||= leg.status === "ORDERING" || leg.status === "ORDERED";
    }
  }
  for (const change of normalization) {
    if (change.before === null) continue;
    const labels: Record<string, string> = {
      symbol: "종목",
      quantity: "수량",
      "first.triggerPrice": "조건 1 감시가",
      "first.orderPrice": "조건 1 주문가",
      "second.triggerPrice": "조건 2 감시가",
      "second.orderPrice": "조건 2 주문가",
    };
    add(
      `${labels[change.field]} 표기 변경`,
      `${change.before} → ${change.after}`,
    );
  }
  const notices: Array<{ tone: string; text: string; consent?: string }> = [
    {
      tone: "warning",
      text: cancel
        ? "취소하면 토스가 이 조건을 더 감시하지 않아요"
        : "이 가격에 닿으면 토스가 나중에 자동으로 주문해요",
    },
  ];
  // 공통 검사는 실행 원문의 동의 참에 이 경고가 있어야 준비를 받는다(manifest consent_args).
  if (consented)
    notices.push({
      tone: "warning",
      text: "1억원 이상 주문 동의를 함께 보내요",
      consent: "confirmHighValueOrder",
    });
  if (triggered) {
    notices.push({
      tone: "info",
      text: "이미 나간 주문은 이 취소로 함께 취소되지 않을 수 있어요. 주문 내역에서 따로 확인해 주세요",
    });
  }
  const title = cancel
    ? "조건주문 취소"
    : tool === "modify_conditional_order"
      ? "조건주문 변경"
      : "조건주문 만들기";
  return { title, rows, notices };
}
