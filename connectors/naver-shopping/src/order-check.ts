import { createHash } from "node:crypto";
import { logDiagnostic, ToolError } from "./errors.ts";
import { ORDER_HISTORY_STATE } from "./expressions.ts";
import { PAID_ORDER_STATUSES } from "./fields.ts";
import {
  matchOrder,
  mismatchReason,
  ORDER_MESSAGES,
  OrdersChanged,
  parsePaymentContext,
  readOrders,
  type OrderCheck,
} from "./parse-orders.ts";
import { browserUrl, type Env } from "./session.ts";
import { readInTab, type TabOptions } from "./tab.ts";
import { ORDER_HISTORY_URL } from "./urls.ts";
import { parseJson } from "./values.ts";

export const ORDER_CHECK_TOOL = "check_shopping_order";

export type OrderCheckDeps = { read: typeof readInTab; tab?: TabOptions };
const DEFAULT_DEPS: OrderCheckDeps = { read: readInTab };

/**
 * 결제 화면을 넘긴 뒤의 주문을 결제 내역에서 확인한다. 넘긴 시각과 금액, 상품 주소는 모델 인자가 아니라 fos-ctx 가 넣은
 * `_fos_payment` 에서만 읽는다. 맥락이 없으면 화면을 열지 않는다. 여는 주소는 상수 `ORDER_HISTORY_URL` 하나다.
 */
export async function checkOrder(
  env: Env,
  payment: unknown,
  deps: OrderCheckDeps = DEFAULT_DEPS,
): Promise<OrderCheck> {
  const context = parsePaymentContext(payment);
  if (context === null)
    return {
      status: "NO_PAYMENT_HANDOFF",
      message: ORDER_MESSAGES.NO_PAYMENT_HANDOFF,
    };
  const cdpUrl = browserUrl(env);
  // 읽기는 탭 안에서 한다. 칸이 없으면 탭을 남긴 예상 밖 화면 넘기기가 된다.
  return deps.read(
    cdpUrl,
    ORDER_HISTORY_URL,
    ORDER_HISTORY_STATE,
    (raw) => {
      try {
        const orders = readOrders(parseJson(raw) ?? null);
        const result = matchOrder(orders, context);
        // 진단 줄에는 결과 낱말과 까닭 낱말만 싣는다. 금액, 시각, 상품 번호는 싣지 않는다.
        const reason = mismatchReason(orders, context);
        logDiagnostic(
          ORDER_CHECK_TOOL,
          `match.${result.status.toLowerCase()}`,
          reason === null ? [] : [reason],
        );
        return result;
      } catch (error) {
        if (!(error instanceof OrdersChanged)) throw error;
        logDiagnostic(ORDER_CHECK_TOOL, "parse", [error.field]);
        throw new ToolError("NAVER_SHOPPING_PAGE_CHANGED");
      }
    },
    deps.tab,
  );
}

/** 승인한 결제의 주문을 찾을 때 Control Plane 이 넘기는 값. 모델 인자가 아니라 봉인한 승인값과 결제 권한을 쓴 시각이다. */
export type PaidOrderQuery = {
  document: string;
  checkoutRef: string;
  product: string;
  chargeKrw: number;
  sinceMs: number;
};

/**
 * 결제 인증을 넘긴 뒤 같은 주문이 결제 내역에 생겼는지 읽기 전용으로 확인한다(구매 흐름 설계 「인증 뒤 주문 확인」).
 * 결제 권한을 쓴 시각 이후, 같은 상품 번호, 청구 금액이 모두 맞고 결제가 끝난 상태(`PAID_ORDER_STATUSES`)인 주문만 `CONFIRMED` 다. 못 찾거나 금액이 다르거나 칸을 읽지 못하면
 * `UNKNOWN` 이고, Control Plane 이 결과 모름으로 두고 다시 결제하지 않는다. 주문번호는 읽지 않고 상품 번호와 주문 시각으로 만든 참조를 준다.
 */
export async function confirmPaidOrder(
  env: Env,
  query: PaidOrderQuery,
  deps: OrderCheckDeps = DEFAULT_DEPS,
): Promise<
  | {
      status: "CONFIRMED";
      document: string;
      checkoutRef: string;
      orderRef: string;
    }
  | { status: "UNKNOWN" }
> {
  const context = {
    handedOffAtMs: query.sinceMs,
    finalAmountKrw: query.chargeKrw,
    expectedTotalKrw: query.chargeKrw,
    productNo: query.product,
  };
  const found = await deps.read(
    browserUrl(env),
    ORDER_HISTORY_URL,
    ORDER_HISTORY_STATE,
    (raw) => {
      try {
        const orders = readOrders(parseJson(raw) ?? null);
        const reason = mismatchReason(orders, context);
        const result = matchOrder(orders, context);
        logDiagnostic(
          ORDER_CONFIRM_TOOL,
          `confirm.match.${result.status.toLowerCase()}`,
          reason === null ? [] : [reason],
        );
        return result;
      } catch (error) {
        if (!(error instanceof OrdersChanged)) throw error;
        logDiagnostic(ORDER_CONFIRM_TOOL, "confirm.parse", [error.field]);
        return null;
      }
    },
    deps.tab,
  );
  if (
    found === null ||
    typeof found !== "object" ||
    !("status" in found) ||
    found.status !== "CONFIRMED" ||
    // 상품, 시각, 금액이 맞아도 결제가 끝난 상태로 읽혀야 확인이다. 취소나 미결제, 읽지 못한 상태는 결과 모름이다
    found.order.status === null ||
    !PAID_ORDER_STATUSES.has(found.order.status)
  )
    return { status: "UNKNOWN" };
  const orderRef = createHash("sha256")
    .update(`${query.product}\n${found.order.ordered_at}`, "utf8")
    .digest("hex");
  return {
    status: "CONFIRMED",
    document: query.document,
    checkoutRef: query.checkoutRef,
    orderRef,
  };
}

/** 주문 확인을 부르는 도구 이름(`PURCHASE_READ_TOOL`). 그 모듈이 이 파일을 가져오므로 글로 둔다. */
const ORDER_CONFIRM_TOOL = "prepare_purchase";
