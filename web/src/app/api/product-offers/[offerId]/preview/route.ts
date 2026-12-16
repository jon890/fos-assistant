import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { readJsonBody } from "@/lib/json-body";
import { isOfferId, type ProductOffer } from "@/lib/product-offer";
import { safePreviewBody } from "@/lib/last-choice";
import {
  invalidProductOfferRequest,
  productOfferCall,
  productOfferResponse,
} from "@/lib/product-offer-route";

type Context = { params: Promise<{ offerId: string }> };

/**
 * 마지막 선택 카드의 후보, 옵션, 수량 바꾸기다. 서버가 개정을 올리고 그 구성의 조건만 읽게 한다. 주문하거나 결제하지 않는다.
 */
export async function POST(request: Request, { params }: Context) {
  // 사람이 누른 단추만 받는다. 다른 출처의 요청은 Control Plane 을 부르기 전에 막는다.
  const crossOrigin = rejectCrossOrigin(request);
  if (crossOrigin) return crossOrigin;
  const { offerId } = await params;
  if (!isOfferId(offerId)) return invalidProductOfferRequest();
  const parsed = await readJsonBody(request);
  const body = parsed.ok ? safePreviewBody(parsed.body) : null;
  if (!body) return invalidProductOfferRequest();
  return productOfferResponse(
    await productOfferCall<ProductOffer>(
      () =>
        callContract("post", "/api/v1/product-offers/{offerId}/preview", {
          params: { offerId },
          body,
        }),
      "one",
    ),
  );
}
