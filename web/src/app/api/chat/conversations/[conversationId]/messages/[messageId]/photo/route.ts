import { NextResponse } from "next/server";
import { forwardControlPlane } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";

type RouteContext = {
  params: Promise<{ conversationId: string; messageId: string }>;
};

/** 화면 결과 블록 파서의 주소 상한과 같다. 넘는 주소는 Control Plane 에 보내지 않는다 */
const MAX_URL = 2000;

/**
 * 비서 답의 결과 항목 사진을 Control Plane 이 받아 둔 그대로 흘려보낸다. 휴대폰이 쇼핑몰에 직접 닿지 않는다.
 * 그 답에 없는 주소는 404, 보이는 기간이 지난 답은 410, 받지 못한 사진은 422 다(result-photo 스펙).
 */
export async function GET(request: Request, context: RouteContext) {
  const { conversationId, messageId } = await context.params;
  const url = new URL(request.url).searchParams.get("url") ?? "";
  if (
    !isConversationId(conversationId) ||
    !/^\d+$/.test(messageId) ||
    !url.startsWith("https://") ||
    url.length > MAX_URL
  ) {
    return errorResponse(
      "VALIDATION_FAILED",
      "사진 주소가 올바르지 않아요.",
      400,
    );
  }

  const opened = await forwardControlPlane(
    `/api/v1/chat/conversations/${conversationId}/messages/${messageId}/photo?url=${encodeURIComponent(url)}`,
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
    "X-Content-Type-Options": "nosniff",
  };
  const policy = upstream.headers.get("content-security-policy");
  if (policy) headers["Content-Security-Policy"] = policy;
  return new Response(upstream.body, { status: upstream.status, headers });
}
