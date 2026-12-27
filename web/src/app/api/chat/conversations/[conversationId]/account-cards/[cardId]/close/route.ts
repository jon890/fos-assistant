import {
  accountCardResponse,
  accountCardTarget,
  type AccountCardContext,
} from "@/lib/account-card-route";
import { callContract } from "@/lib/control-plane";

/** 하지 않고 카드를 닫는다. */
export async function POST(request: Request, context: AccountCardContext) {
  const target = await accountCardTarget(request, context);
  if (target instanceof Response) return target;
  return accountCardResponse(
    await callContract(
      "post",
      "/api/v1/chat/conversations/{conversationId}/account-cards/{cardId}/close",
      { params: target },
    ),
  );
}
