import {
  accountCardResponse,
  accountCardTarget,
  type AccountCardContext,
} from "@/lib/account-card-route";
import { callContract } from "@/lib/control-plane";
import { forwardAccount } from "@/lib/saved-accounts-route";

/** 카드의 동작을 한 번 한다. 번호 넣기 카드와 이름표를 고친 저장할지 묻는 카드의 본문은 해석하지 않고 바이트로 넘기고, 나머지는 본문이 없다. */
export async function POST(request: Request, context: AccountCardContext) {
  const target = await accountCardTarget(request, context);
  if (target instanceof Response) return target;
  if (request.headers.has("content-type"))
    return forwardAccount(
      request,
      "POST",
      `/api/v1/chat/conversations/${target.conversationId}/account-cards/${target.cardId}/confirm`,
    );
  return accountCardResponse(
    await callContract(
      "post",
      "/api/v1/chat/conversations/{conversationId}/account-cards/{cardId}/confirm",
      { params: target },
    ),
  );
}
