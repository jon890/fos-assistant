import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { isPublicId } from "@/lib/conversation-id";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = {
  params: Promise<{ id: string; answerExecutionId: string }>;
};

/** 대화에서 시작했다고 잘못 내린 제안을 다시 띄운다. 본문이 없다. 답의 번호는 그 제안을 내린 답의 루트 실행 번호(양의 정수)다. */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { id, answerExecutionId } = await params;
  if (!isPublicId(id) || !/^[1-9][0-9]{0,17}$/.test(answerExecutionId))
    return errorResponse(
      "VALIDATION_FAILED",
      "할 일 식별자가 올바르지 않아요.",
      400,
    );
  const result = await callContract(
    "post",
    "/api/v1/follow-ups/{id}/chat-starts/{answerExecutionId}/undo",
    { params: { id, answerExecutionId } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
