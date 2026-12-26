// 가짜 시세가 답하는 지어낸 주문이다. 가짜 워크벤치도 읽어, 체결 기록이 이 주문의 값과 같은지 본다.
// 칸의 모양은 토스증권 공개 API 의 Order 와 같다(connectors/tossinvest/tests/fixtures/openapi-1.2.32.json).
import { readFileSync } from "node:fs";

const { filled } = JSON.parse(
  readFileSync(new URL("./data.json", import.meta.url), "utf-8"),
);

const seoulDay = () =>
  new Date().toLocaleDateString("sv-SE", { timeZone: "Asia/Seoul" });

/** 체결이 끝난 상태다. 이 밖의 상태는 체결된 수량이 있어도 아직 살아 있는 주문이다. */
export const ENDED = ["FILLED", "CANCELED", "REJECTED", "REPLACED"];
/** 취소나 정정이 거부된 기록이다. 주문이 아니지만 실제 API 는 끝난 주문의 목록에 원주문과 따로 준다. */
const REFUSED = ["CANCEL_REJECTED", "REPLACE_REJECTED"];
export const isClosed = ({ status }) =>
  ENDED.includes(status) || REFUSED.includes(status);

/** 날짜를 적지 않은 주문은 부른 날에 낸 것이다. 당일 주문이라 옛 날짜로는 살아 있을 수 없다. */
function order({ id, symbol, side, status, quantity, done, price, day }) {
  const on = day ?? seoulDay();
  const count = Number(done);
  const amount = count * Number(price);
  return {
    orderId: id,
    symbol,
    side,
    orderType: status === "FILLED" ? "MARKET" : "LIMIT",
    timeInForce: "DAY",
    status,
    price: status === "FILLED" ? null : price,
    quantity,
    orderAmount: null,
    currency: "KRW",
    orderedAt: `${on}T09:05:00.000+09:00`,
    canceledAt: status === "CANCELED" ? `${on}T15:30:00.000+09:00` : null,
    execution: {
      filledQuantity: done,
      averageFilledPrice: count ? price : null,
      filledAmount: count ? String(amount) : null,
      commission: count ? String(Math.floor(amount * 0.00015)) : null,
      tax: count ? "0" : null,
      filledAt: count ? `${on}T09:06:00.000+09:00` : null,
      settlementDate: null,
    },
  };
}

/** 지어낸 주문 전부다. 최신순이다. afterCard 는 승인 카드를 승인한 뒤에만 생기는 주문이고, unpicked 는 연결할 체결을 고르는 문항에서 사용자가 고르지 않는 주문이다. */
export const allOrders = () =>
  filled
    .map((item) => ({
      ...order(item),
      afterCard: item.afterCard === true,
      unpicked: item.unpicked === true,
    }))
    .sort((a, b) => b.orderedAt.localeCompare(a.orderedAt));
