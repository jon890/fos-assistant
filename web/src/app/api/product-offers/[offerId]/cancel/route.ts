import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isPublicId } from "@/lib/conversation-id";
import { productOfferCall, safeOffer } from "@/lib/product-offer-route";

type Context = { params: Promise<{ offerId: string }> };

/** 카드를 취소한다. 서버는 승인 줄과 turn 을 만들지 않는다. */
export async function POST(_: Request, { params }: Context) {
  const { offerId } = await params;
  if (!isPublicId(offerId)) return invalidConnectorActionRequest();
  return connectorActionResponse(
    await productOfferCall(
      `/api/v1/product-offers/${offerId}/cancel`,
      safeOffer,
      { method: "POST" },
    ),
  );
}
