import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { readJsonBody } from "@/lib/json-body";
import {
  isOfferId,
  safeOfferChoice,
  type ProductOffer,
} from "@/lib/product-offer";
import {
  invalidProductOfferRequest,
  productOfferCall,
  productOfferResponse,
} from "@/lib/product-offer-route";

const PURCHASE_APPROVAL_HEADER = "X-Fos-Purchase-Approval";

type Context = { params: Promise<{ offerId: string }> };

/**
 * 판매처 단추다. 금액은 받지 않고 서버가 카드 원문으로 다시 계산한다.
 * 이 화면은 최종 구매 승인 카드를 그리므로 그 사실을 머리글로 알린다. 서버가 기능을 열어 둔 연결에서만 새 주문서 준비를 고른다.
 */
export async function POST(request: Request, { params }: Context) {
  // 사람이 누른 판매처 단추만 받는다. 다른 출처의 요청은 Control Plane 을 부르기 전에 막는다.
  const crossOrigin = rejectCrossOrigin(request);
  if (crossOrigin) return crossOrigin;
  const { offerId } = await params;
  if (!isOfferId(offerId)) return invalidProductOfferRequest();
  const parsed = await readJsonBody(request);
  const choice = parsed.ok ? safeOfferChoice(parsed.body) : null;
  if (!choice) return invalidProductOfferRequest();
  return productOfferResponse(
    await productOfferCall<ProductOffer>(
      () =>
        callContract("post", "/api/v1/product-offers/{offerId}/choose", {
          params: { offerId },
          body: choice,
          headers: { [PURCHASE_APPROVAL_HEADER]: "1" },
        }),
      "one",
    ),
  );
}
