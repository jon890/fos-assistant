import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";

type RouteContext = {
  params: Promise<{ conversationId: string }>;
};

const CURSORS = ["before", "after", "around", "aroundExecution"] as const;

/**
 * 대화 기록을 30개 단위로 나눠 읽는다(chat-paging 설계 「인터페이스와 데이터」). 인자는 많아야 하나이고 숫자만 넘긴다.
 * 응답은 `{ messages, hasOlder, hasNewer }` 다.
 */
export async function GET(request: Request, context: RouteContext) {
  const { conversationId } = await context.params;
  if (!isConversationId(conversationId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "대화 주소가 올바르지 않아요.",
      400,
    );
  }
  const params = new URL(request.url).searchParams;
  const given = CURSORS.filter((name) => params.has(name));
  if (
    given.length > 1 ||
    given.some((name) => !/^\d+$/.test(params.get(name)!))
  )
    return errorResponse(
      "VALIDATION_FAILED",
      "대화 기록을 읽는 위치가 올바르지 않아요.",
      400,
    );
  const result = await callContract(
    "get",
    "/api/v1/chat/conversations/{conversationId}/messages/page",
    {
      params: { conversationId },
      query: given.length ? { [given[0]]: params.get(given[0])! } : {},
    },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
