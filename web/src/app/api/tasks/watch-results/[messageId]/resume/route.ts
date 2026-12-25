import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

type RouteContext = { params: Promise<{ messageId: string }> };

/** 지켜보기 결과 메시지의 「이어서 하기」 다. 요청자는 세션이 정하고 메시지 번호만 넘긴다(condition-watch 설계 「이어서 하기」) */
export async function POST(_request: Request, context: RouteContext) {
  const { messageId } = await context.params;
  if (!/^\d{1,18}$/.test(messageId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "메시지 번호가 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract(
    "post",
    "/api/v1/tasks/watch-results/{messageId}/resume",
    { params: { messageId: Number(messageId) } },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
