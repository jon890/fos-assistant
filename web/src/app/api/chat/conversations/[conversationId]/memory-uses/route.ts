import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";

type Context = { params: Promise<{ conversationId: string }> };

/** 그 대화의 답마다 그 실행이 본문을 받은 기억을 읽는다. 답 아래의 「참고한 기억」 줄은 이 응답으로만 그린다. */
export async function GET(request: Request, { params }: Context) {
  const { conversationId } = await params;
  if (!isConversationId(conversationId))
    return errorResponse(
      "VALIDATION_FAILED",
      "대화 번호가 올바르지 않아요.",
      400,
    );
  // 실행 번호 목록(chat-paging 설계 「기억 사용」)은 숫자와 쉼표만 넘긴다. 없으면 대화 전체다.
  const executionIds = new URL(request.url).searchParams.get("executionIds");
  if (executionIds !== null && !/^\d+(,\d+)*$/.test(executionIds))
    return errorResponse(
      "VALIDATION_FAILED",
      "실행 번호가 올바르지 않아요.",
      400,
    );
  const result = await callContract(
    "get",
    "/api/v1/chat/conversations/{conversationId}/memory-uses",
    {
      params: { conversationId },
      query: { executionIds: executionIds ?? undefined },
    },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
