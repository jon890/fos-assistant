import { errorResponse } from "@/lib/api-response";
import { forwardSecretBody } from "@/lib/forward-secret-body";
import { ACCOUNT_BODY_LIMIT } from "@/lib/saved-accounts";

/** 계좌를 더하거나 고치는 본문을 넘긴다. 거절된 까닭이 여럿이라 서버가 준 글을 그대로 보인다. 그 글에는 받은 값이 없다. */
export function forwardAccount(
  request: Request,
  method: "POST" | "PATCH",
  path: string,
): Promise<Response> {
  return forwardSecretBody(request, {
    method,
    path,
    limit: ACCOUNT_BODY_LIMIT,
    message: (fromServer) =>
      fromServer ?? "계좌를 저장하지 못했어요. 잠시 뒤 다시 해 주세요.",
  });
}

/** id 의 모양이 틀렸을 때의 답이다. 없는 계좌와 같다. */
export function accountNotFound(): Response {
  return errorResponse(
    "SAVED_ACCOUNT_NOT_FOUND",
    "저장한 계좌를 찾지 못했어요. 화면을 다시 열어 주세요.",
    404,
  );
}
