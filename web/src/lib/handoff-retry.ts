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

/** 준비 시간(30분)이 지나 같은 카드로 다시 할 수 없다는 거절이다. 넘기기 카드가 「다시 하기」 대신 「다시 찾기」 를 둔다 */
export const RETRY_EXPIRED =
  "준비 시간이 지나 같은 카드로 다시 할 수 없어요. 「다시 찾기」로 지금 가격부터 새로 시작해 주세요.";
/** 막힌 준비 넘기기가 아니라는 거절이다. 넘기기 카드가 「다시 하기」 를 숨긴다 */
export const RETRY_INVALID =
  "이 화면은 다시 할 수 없어요. 화면에서 마저 해 주세요.";

/**
 * 닫기가 거절됐을 때 카드에 보일 까닭이다. 「다시 하기」 는 준비 시간이 지났으면(`PRODUCT_OFFER_NOT_OPEN`) 서버가 넘기기를 열어 두고 그 카드는
 * 시간 지남이라 다시 찾기로 새로 시작한다. 막힌 준비 넘기기가 아니면(`VALIDATION_FAILED`) 다시 할 수 없다.
 */
export function handoffCloseError(
  action: HandoffAction,
  failed: { code?: string; message: string },
): string {
  if (action.outcome !== "RETRY") return failed.message;
  if (failed.code === "PRODUCT_OFFER_NOT_OPEN") return RETRY_EXPIRED;
  if (failed.code === "VALIDATION_FAILED") return RETRY_INVALID;
  return failed.message || "다시 하지 못했어요. 잠시 뒤 다시 눌러 주세요.";
}

/**
 * 하위 작업 줄 안의 넘기기가 막힌 주문서 준비 넘기기로 보이면 그 준비의 카드 번호다. 아니면 null 이다. 서버는 고른 뒤 주문서에 닿기 전에만 이
 * 넘기기를 만드므로, 예상하지 못한 화면(`UNEXPECTED_PAGE`)이고 그 줄의 가장 새 고른(`CHOSEN`) 카드에 승인 칸이 아직 없을 때다. 화면은 넘기기와
 * 카드를 잇는 칸이 없어 이것으로 「다시 하기」 를 보이고, 맞는지는 서버가 닫기에서 다시 본다(아니면 거절한다).
 */
export function stuckPreparationOffer(
  need: HandoffNeed,
  lineOffers: readonly {
    offerId: string;
    status: string;
    purchaseApproval: unknown;
  }[],
): string | null {
  if (need !== "UNEXPECTED_PAGE") return null;
  const chosen = lineOffers.findLast((offer) => offer.status === "CHOSEN");
  return chosen && !chosen.purchaseApproval ? chosen.offerId : null;
}
