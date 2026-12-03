import { isOfferId, type ProductOffer } from "@/lib/product-offer";
import {
  invalidProductOfferRequest,
  productOfferCall,
  productOfferResponse,
} from "@/lib/product-offer-route";

type Context = { params: Promise<{ offerId: string }> };

/** 카드의 「취소」 다. turn 을 열지 않는다. */
export async function POST(_: Request, { params }: Context) {
  const { offerId } = await params;
  if (!isOfferId(offerId)) return invalidProductOfferRequest();
  return productOfferResponse(
    await productOfferCall<ProductOffer>(
      `/api/v1/product-offers/${offerId}/cancel`,
      "one",
      { method: "POST" },
    ),
  );
}
