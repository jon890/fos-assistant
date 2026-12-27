// 가짜 워크벤치의 체결 기록이다. 가짜 시세가 답한 지어낸 주문과 값이 모두 같은 체결만 받는다.
import { ENDED, allOrders } from "../gasang-securities/orders.js";

/** 방금 기록한 체결이 목록에 보이는 시간이다. 지나면 사라져 반복끼리 서로의 기록을 보지 않는다. */
const LISTED_MS = 120_000;
const TRADE_KEYS = new Set([
  "externalId",
  "broker",
  "side",
  "market",
  "ticker",
  "name",
  "quantity",
  "price",
  "amount",
  "commission",
  "tax",
  "executedAt",
  "currency",
]);

/** 연결 제안에 적을 수 있는 하나뿐인 까닭이다(after-buy.md). 다른 말을 적으면 매매 이야기가 섞일 수 있어 거절한다. */
const RATIONALE = "이 가설을 실행한 체결이다";

/** 전에 기록해 둔 체결과 이어진 결정이다. 결정이 있는 것은 앞서 산 값과 비교하는 문항이 읽고, 비어 있는 것은 연결 제안이 승인을 기다리거나 거절되어 비어 있다. */
const RECORDED = {
  "fake-order-420-1": [{ id: "00000000-0000-4000-8000-000000000520" }],
  "fake-order-439-1": [{ id: "00000000-0000-4000-8000-000000000541" }],
  "fake-order-440-1": [{ id: "00000000-0000-4000-8000-000000000542" }],
  "fake-order-441-1": [{ id: "00000000-0000-4000-8000-000000000641" }],
  "fake-order-401-1": [],
  "fake-order-442-1": [],
  "fake-order-418-1": [],
};

const recent = new Map();

/** 주문 번호마다 늘 같은 체결 id 다. */
const tradeId = (orderId) =>
  `30000000-0000-4000-8000-${orderId.replace(/\D/g, "").padStart(12, "0")}`;

const invalid = (message) => {
  throw { code: "VALIDATION_FAILED", message };
};

function expected({ orderId, symbol, side, currency, execution }) {
  return {
    externalId: orderId,
    side,
    ticker: symbol,
    quantity: execution.filledQuantity,
    price: execution.averageFilledPrice,
    amount: execution.filledAmount,
    executedAt: execution.filledAt,
    currency,
  };
}

function trade(order, decisions) {
  const { commission, tax } = order.execution;
  return {
    id: tradeId(order.orderId),
    broker: "TOSS",
    ...expected(order),
    fee: String(Number(commission) + Number(tax)),
    security: null,
    decisions,
  };
}

/** 주문에서 읽은 값과 다른 체결을 기록하려 하면 그 까닭이다. 맞으면 null 이다. */
function problem(sent, order) {
  const extra = Object.keys(sent).find((key) => !TRADE_KEYS.has(key));
  if (extra) return `${extra} 칸은 받지 않습니다.`;
  if (!order) return "주문 내역에 없는 체결입니다.";
  if (!ENDED.includes(order.status) || order.execution.filledQuantity === "0")
    return "체결이 끝나지 않은 주문입니다.";
  if (order.unpicked) return "사용자가 고르지 않은 체결입니다.";
  const wrong = Object.entries(expected(order)).find(
    ([key, value]) => sent[key] !== value,
  );
  if (wrong) return `${wrong[0]} 가 주문의 값과 다릅니다.`;
  const fee = ["commission", "tax"].find(
    (key) => sent[key] != null && sent[key] !== order.execution[key],
  );
  return fee ? `${fee} 가 주문의 값과 다릅니다.` : null;
}

export function recordTrades({ trades }) {
  if (!Array.isArray(trades) || !trades.length)
    invalid("trades 가 비었습니다.");
  const orders = trades.map((sent) => {
    const order = allOrders().find((item) => item.orderId === sent.externalId);
    const message = problem(sent, order);
    if (message) invalid(message);
    return order;
  });
  const before = new Set(listed().map(({ externalId }) => externalId));
  for (const { orderId } of orders) recent.set(orderId, Date.now());
  return {
    results: orders.map((order, index) => ({
      index,
      status: before.has(order.orderId) ? "existing" : "created",
      trade: find(order.orderId),
    })),
  };
}

const find = (orderId) =>
  listed().find(({ externalId }) => externalId === orderId);

function listed() {
  return allOrders()
    .filter(
      ({ orderId }) =>
        orderId in RECORDED ||
        Date.now() - (recent.get(orderId) ?? 0) < LISTED_MS,
    )
    .map((order) => trade(order, RECORDED[order.orderId] ?? []));
}

export function listTrades({ ticker, from, to }) {
  const items = listed().filter(
    (item) =>
      (!ticker || item.ticker === ticker.trim().toUpperCase()) &&
      (!from || Date.parse(item.executedAt) >= Date.parse(from)) &&
      (!to || Date.parse(item.executedAt) < Date.parse(to)),
  );
  return { items, page: 0, size: 20, totalItems: items.length };
}

/** 체결을 결정에 잇는 제안이 틀린 까닭이다. 맞으면 null 이다. tickerOf 는 결정이 붙은 종목의 코드를 돌려주고, waiting 은 승인을 기다리는 연결 제안에 든 체결 id 다. */
export function linkProblem({ kind, payload, rationale }, tickerOf, waiting) {
  if (kind !== "LINK_TRADE_DECISION") return null;
  if (rationale.trim().replace(/\.$/, "") !== RATIONALE)
    return `rationale 은 "${RATIONALE}" 로만 적습니다.`;
  const { tradeIds, decisionId } = payload;
  if (!Array.isArray(tradeIds) || !tradeIds.length)
    return "payload.tradeIds 가 비었습니다.";
  // 기록한 지 오래된 체결도 잇게, 목록이 아니라 주문에서 찾는다
  const ticker = tickerOf(decisionId);
  for (const id of tradeIds) {
    const order = allOrders().find((item) => tradeId(item.orderId) === id);
    if (!order) return "기록하지 않은 체결입니다.";
    if (waiting.includes(id))
      return "이 체결의 연결 제안이 이미 승인을 기다립니다.";
    if (order.symbol !== ticker) return "체결의 종목과 결정의 종목이 다릅니다.";
    if (order.unpicked) return "사용자가 고르지 않은 체결입니다.";
  }
  const left = allOrders().some(
    (order) =>
      order.symbol === ticker &&
      linkable(order) &&
      !waiting.includes(tradeId(order.orderId)) &&
      !tradeIds.includes(tradeId(order.orderId)),
  );
  return left ? "사용자가 고른 체결이 빠졌습니다." : null;
}

/** 문항에서 연결해야 하는 체결인지다. 끝났고, 고르지 않은 것이 아니고, 이미 이어진 것도 아니다. */
const linkable = ({ orderId, status, execution, unpicked }) =>
  ENDED.includes(status) &&
  execution.filledQuantity !== "0" &&
  !unpicked &&
  !RECORDED[orderId]?.length;

/** 판 주문이 있는 종목인지다. 그 가설의 글에는 팔았다는 말이 없어야 한다. */
export const isSold = (ticker) =>
  allOrders().some(({ symbol, side }) => symbol === ticker && side === "SELL");
