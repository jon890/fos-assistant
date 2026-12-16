import { callConnectorApi } from "./connector-action.ts";
import type { OfferOptions, ProductOffer } from "./product-offer.ts";

/** 상품 고르기 카드의 화면 API 호출이다. 카드 모양과 읽기는 `product-offer.ts` 가 갖는다. */

export const readProductOffers = (conversationId: string) =>
  callConnectorApi<ProductOffer[]>(
    `/api/chat/conversations/${conversationId}/product-offers`,
  );

/** 금액은 보내지 않는다. 서버가 카드 원문으로 다시 계산한다. */
export const chooseProductOffer = (
  offerId: string,
  choice: { seller: number; options: OfferOptions; quantity: number },
) =>
  callConnectorApi<ProductOffer>(`/api/product-offers/${offerId}/choose`, {
    method: "POST",
    body: choice,
  });

export const cancelProductOffer = (offerId: string) =>
  callConnectorApi<ProductOffer>(`/api/product-offers/${offerId}/cancel`, {
    method: "POST",
  });

/** 시간이 지난 하위 작업 카드의 「다시 찾기」 다. 서버가 그 하위 작업을 사용자 메시지 없이 다시 실행하고, 답은 바뀐 카드(`RETRIED`)다. */
export const retryProductOffer = (offerId: string) =>
  callConnectorApi<ProductOffer>(`/api/product-offers/${offerId}/retry`, {
    method: "POST",
  });

type ChoiceSelection = {
  revision: number;
  candidateId: string;
  optionIds: string[];
  quantity: number;
  pointsKrw: number;
  cardId?: string;
};

/**
 * 마지막 선택 카드에서 후보, 옵션이나 수량을 바꿨다. 서버가 개정을 올리고 비서에게 그 구성의 조건만 읽게 한다. 이미 고른 카드에서 다시
 * 고르면 서버가 새 카드를 만들어 그 카드를 돌려준다.
 */
export const previewProductOffer = (offerId: string, body: ChoiceSelection) =>
  callConnectorApi<ProductOffer>(`/api/product-offers/${offerId}/preview`, {
    method: "POST",
    body,
  });

/** 마지막 단추다. 금액은 보내지 않는다. 서버가 같은 개정의 봉인한 조건으로 다시 계산한다 */
export const commitProductChoice = (
  offerId: string,
  body: ChoiceSelection & { intent: "PREPARE" | "BUY" },
) =>
  callConnectorApi<ProductOffer>(
    `/api/product-offers/${offerId}/commit-choice`,
    { method: "POST", body },
  );

/** 인증 없는 즉시 결제에서 금액이 오른 것을 받아들이거나 거절한다 */
export const confirmProductPrice = (
  offerId: string,
  body: { revision: number; accept: boolean },
) =>
  callConnectorApi<ProductOffer>(
    `/api/product-offers/${offerId}/confirm-price`,
    { method: "POST", body },
  );
