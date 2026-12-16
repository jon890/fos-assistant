import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { readJsonBody } from "@/lib/json-body";
import { isOfferId, type ProductOffer } from "@/lib/product-offer";
import { safeConfirmBody } from "@/lib/last-choice";
import {
  invalidProductOfferRequest,
  productOfferCall,
  productOfferResponse,
} from "@/lib/product-offer-route";

type Context = { params: Promise<{ offerId: string }> };

/**
 * 인증 없는 즉시 결제에서 오른 금액의 확인이다. 개정과 수락 여부만 받는다.
 */
export async function POST(request: Request, { params }: Context) {
  // 사람이 누른 단추만 받는다. 다른 출처의 요청은 Control Plane 을 부르기 전에 막는다.
  const crossOrigin = rejectCrossOrigin(request);
  if (crossOrigin) return crossOrigin;
  const { offerId } = await params;
  if (!isOfferId(offerId)) return invalidProductOfferRequest();
  const parsed = await readJsonBody(request);
  const body = parsed.ok ? safeConfirmBody(parsed.body) : null;
  if (!body) return invalidProductOfferRequest();
  return productOfferResponse(
    await productOfferCall<ProductOffer>(
      () =>
        callContract("post", "/api/v1/product-offers/{offerId}/confirm-price", {
          params: { offerId },
          body,
        }),
      "one",
    ),
  );
}
