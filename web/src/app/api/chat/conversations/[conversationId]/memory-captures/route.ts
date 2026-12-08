import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";

type Context = { params: Promise<{ conversationId: string }> };

/** 그 대화에서 에이전트가 남긴 기억 기록을 읽는다. 답 아래의 기억 줄은 이 응답으로만 그린다. */
export async function GET(_: Request, { params }: Context) {
  const { conversationId } = await params;
  if (!isConversationId(conversationId))
    return errorResponse(
      "VALIDATION_FAILED",
      "대화 번호가 올바르지 않아요.",
      400,
    );
  const result = await callContract(
    "get",
    "/api/v1/chat/conversations/{conversationId}/memory-captures",
    { params: { conversationId } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
