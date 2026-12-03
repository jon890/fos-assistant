import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { productOfferCall, safeOffers } from "@/lib/product-offer-route";

type Context = { params: Promise<{ conversationId: string }> };

/** 그 대화의 상품 고르기 카드를 읽는다. 대화의 상품 고르기 카드는 이 응답으로만 그린다. */
export async function GET(_: Request, { params }: Context) {
  const { conversationId } = await params;
  if (!isConversationId(conversationId)) return invalidConnectorActionRequest();
  return connectorActionResponse(
    await productOfferCall(
      `/api/v1/chat/conversations/${conversationId}/product-offers`,
      safeOffers,
    ),
  );
}
