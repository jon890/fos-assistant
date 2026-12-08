import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { readJsonBody } from "@/lib/json-body";
import { isOfferId, type ProductOffer } from "@/lib/product-offer";
import { safePurchaseDecision } from "@/lib/purchase-approval";
import {
  invalidProductOfferRequest,
  productOfferCall,
  productOfferResponse,
} from "@/lib/product-offer-route";

type Context = { params: Promise<{ offerId: string }> };

/**
 * 최종 구매 승인 카드의 결정이다. 금액은 받지 않는다. 서버가 같은 개정의 봉인한 주문서로 다시 계산한다.
 */
export async function POST(request: Request, { params }: Context) {
  // 사람이 누른 단추만 받는다. 다른 출처의 요청은 Control Plane 을 부르기 전에 막는다.
  const crossOrigin = rejectCrossOrigin(request);
  if (crossOrigin) return crossOrigin;
  const { offerId } = await params;
  if (!isOfferId(offerId)) return invalidProductOfferRequest();
  const parsed = await readJsonBody(request);
  const decision = parsed.ok ? safePurchaseDecision(parsed.body) : null;
  if (!decision) return invalidProductOfferRequest();
  return productOfferResponse(
    await productOfferCall<ProductOffer>(
      () =>
        callContract(
          "post",
          "/api/v1/product-offers/{offerId}/purchase-approval",
          { params: { offerId }, body: decision },
        ),
      "one",
    ),
  );
}
