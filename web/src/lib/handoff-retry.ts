import type { HandoffAction, HandoffNeed } from "./handoff.ts";

/**
 * 하위 작업의 막힌 주문서 준비 넘기기의 「다시 하기」 다(docs/features/connectors/purchase-flow/design.md 의 「막힌 넘기기의 다시 하기」,
 * 「PR7 카드 한 장(웹)」). 넘기기 카드가 이 단추를 보이고, 누르면 그 넘기기를 `RETRY` 로 닫는다.
 */

/** 「다시 하기」 단추다. 같은 판매처와 같은 값으로 주문서 준비를 처음부터 다시 한다 */
export const HANDOFF_RETRY: HandoffAction = {
  label: "다시 하기",
  outcome: "RETRY",
};

/**
 * 닫기가 거절됐을 때 카드에 보일 까닭이다. 「다시 하기」 는 준비 시간(30분)이 지나 같은 카드로 다시 할 수 없으면 서버가 거절하고 넘기기를
 * 열어 둔다. 그 카드는 시간 지남이라 상품 카드의 「다시 찾기」 로 새로 시작한다.
 */
export function handoffCloseError(
  action: HandoffAction,
  failed: { code?: string; message: string },
): string {
  if (action.outcome !== "RETRY") return failed.message;
  return failed.code === "PRODUCT_OFFER_NOT_OPEN"
    ? "준비 시간이 지나 같은 카드로 다시 할 수 없어요. 상품 카드의 「다시 찾기」로 새로 시작해 주세요."
    : failed.message || "다시 하지 못했어요. 잠시 뒤 다시 눌러 주세요.";
}

/**
 * 하위 작업 줄 안의 넘기기가 막힌 주문서 준비 넘기기로 보이는가. 그 넘기기는 예상하지 못한 화면(`UNEXPECTED_PAGE`)이고 그 줄에 고른 상품
 * 카드가 있다. 화면은 넘기기와 카드를 잇는 칸이 없어 이 둘로 「다시 하기」 를 보이고, 맞는지는 서버가 닫기에서 다시 본다(아니면 거절한다).
 */
export function preparationRetryable(
  need: HandoffNeed,
  lineOfferStatuses: readonly string[],
): boolean {
  return (
    need === "UNEXPECTED_PAGE" &&
    lineOfferStatuses.some((status) => status === "CHOSEN")
  );
}
