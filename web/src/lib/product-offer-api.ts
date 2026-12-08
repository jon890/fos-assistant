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
