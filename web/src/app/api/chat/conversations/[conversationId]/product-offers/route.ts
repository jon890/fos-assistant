import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";
import type { ProductOffer } from "@/lib/product-offer";
import {
  invalidProductOfferRequest,
  productOfferCall,
  productOfferResponse,
} from "@/lib/product-offer-route";

type Context = { params: Promise<{ conversationId: string }> };

/** 그 대화의 상품 고르기 카드를 읽는다. */
export async function GET(_: Request, { params }: Context) {
  const { conversationId } = await params;
  if (!isConversationId(conversationId)) return invalidProductOfferRequest();
  return productOfferResponse(
    await productOfferCall<ProductOffer[]>(
      () =>
        callContract(
          "get",
          "/api/v1/chat/conversations/{conversationId}/product-offers",
          { params: { conversationId } },
        ),
      "list",
    ),
  );
}
