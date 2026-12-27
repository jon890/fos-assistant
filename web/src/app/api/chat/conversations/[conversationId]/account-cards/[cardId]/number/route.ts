import {
  accountCardResponse,
  accountCardTarget,
  type AccountCardContext,
} from "@/lib/account-card-route";
import { callContract } from "@/lib/control-plane";

/** 답을 기다리는 새 번호 전체를 본인에게 준다. 미리 읽기와 캐시, 주소 기록에 남지 않도록 POST 이고 저장하지 말라고 알린다. */
export async function POST(request: Request, context: AccountCardContext) {
  const target = await accountCardTarget(request, context);
  if (target instanceof Response) return target;
  return accountCardResponse(
    await callContract(
      "post",
      "/api/v1/chat/conversations/{conversationId}/account-cards/{cardId}/number",
      { params: target },
    ),
  );
}
