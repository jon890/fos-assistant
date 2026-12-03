import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isPublicId } from "@/lib/conversation-id";
import { readJsonBody } from "@/lib/json-body";
import {
  productOfferCall,
  safeChoiceBody,
  safeOffer,
} from "@/lib/product-offer-route";

type Context = { params: Promise<{ offerId: string }> };

/** 판매처를 고른다. 본문의 판매처 번호, 옵션, 수량만 넘기고 금액은 넘기지 않는다. 서버가 카드 원문으로 다시 계산한다. */
export async function POST(request: Request, { params }: Context) {
  const { offerId } = await params;
  if (!isPublicId(offerId)) return invalidConnectorActionRequest();
  const read = await readJsonBody(request);
  if (!read.ok) return read.response;
  const choice = safeChoiceBody(read.body);
  if (choice === null) return invalidConnectorActionRequest();
  return connectorActionResponse(
    await productOfferCall(
      `/api/v1/product-offers/${offerId}/choose`,
      safeOffer,
      { method: "POST", body: choice },
    ),
  );
}
