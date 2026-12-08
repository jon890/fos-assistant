import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { isOfferId, type ProductOffer } from "@/lib/product-offer";
import {
  invalidProductOfferRequest,
  productOfferCall,
  productOfferResponse,
} from "@/lib/product-offer-route";

type Context = { params: Promise<{ offerId: string }> };

/** 카드의 「취소」 다. turn 을 열지 않는다. */
export async function POST(request: Request, { params }: Context) {
  // 사람이 누른 단추만 받는다. 다른 출처의 요청은 Control Plane 을 부르기 전에 막는다.
  const crossOrigin = rejectCrossOrigin(request);
  if (crossOrigin) return crossOrigin;
  const { offerId } = await params;
  if (!isOfferId(offerId)) return invalidProductOfferRequest();
  return productOfferResponse(
    await productOfferCall<ProductOffer>(
      () =>
        callContract("post", "/api/v1/product-offers/{offerId}/cancel", {
          params: { offerId },
        }),
      "one",
    ),
  );
}
