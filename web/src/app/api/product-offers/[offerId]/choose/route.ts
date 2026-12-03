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

type Context = { params: Promise<{ offerId: string }> };

/** 판매처 단추다. 금액은 받지 않고 서버가 카드 원문으로 다시 계산한다. */
export async function POST(request: Request, { params }: Context) {
  const { offerId } = await params;
  if (!isOfferId(offerId)) return invalidProductOfferRequest();
  const parsed = await readJsonBody(request);
  const choice = parsed.ok ? safeOfferChoice(parsed.body) : null;
  if (!choice) return invalidProductOfferRequest();
  return productOfferResponse(
    await productOfferCall<ProductOffer>(
      `/api/v1/product-offers/${offerId}/choose`,
      "one",
      { method: "POST", body: choice },
    ),
  );
}
