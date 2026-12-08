import { NextResponse } from "next/server";
import { callContract, forwardControlPlane } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";

type RouteContext = {
  params: Promise<{ conversationId: string; attachmentId: string }>;
};

function badId() {
  return errorResponse(
    "VALIDATION_FAILED",
    "대화 주소나 첨부 파일 번호가 올바르지 않아요.",
    400,
  );
}

/**
 * 사진이나 문서 본문을 그대로 흘려보낸다. 지워졌으면 Control Plane 이 410 을 준다. 문서는 Control Plane 이 단 내려받기 머리
 * (`Content-Disposition`, `X-Content-Type-Options`)를 그대로 넘긴다.
 */
export async function GET(_request: Request, context: RouteContext) {
  const { conversationId, attachmentId } = await context.params;
  if (!isConversationId(conversationId) || !/^\d+$/.test(attachmentId))
    return badId();

  const opened = await forwardControlPlane(
    `/api/v1/chat/conversations/${conversationId}/attachments/${attachmentId}`,
    { method: "GET" },
  );
  if (!opened.ok) {
    return errorResponse(opened.code, opened.message, opened.status);
  }

  const upstream = opened.response;
  if (!upstream.ok || !upstream.body) {
    const payload = await upstream.json().catch(() => ({
      code: "INTERNAL_ERROR",
      message: "사진을 불러오지 못했어요.",
    }));
    return NextResponse.json(payload, { status: upstream.status });
  }

  const headers: Record<string, string> = {
    "Content-Type":
      upstream.headers.get("content-type") ?? "application/octet-stream",
    "Cache-Control": upstream.headers.get("cache-control") ?? "private",
  };
  for (const name of ["content-disposition", "x-content-type-options"]) {
    const value = upstream.headers.get(name);
    if (value) headers[name] = value;
  }
  return new Response(upstream.body, { status: upstream.status, headers });
}

export async function DELETE(_request: Request, context: RouteContext) {
  const { conversationId, attachmentId } = await context.params;
  if (!isConversationId(conversationId) || !/^\d+$/.test(attachmentId))
    return badId();

  const result = await callContract(
    "delete",
    "/api/v1/chat/conversations/{conversationId}/attachments/{attachmentId}",
    { params: { conversationId, attachmentId } },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return new NextResponse(null, { status: 204 });
}
