import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { safeBrowserCard } from "@/lib/browser-card-api";

type Context = {
  params: Promise<{ conversationId: string; executionId: string }>;
};

/** 답 안 브라우저 카드가 보일 탭이다(chat-service-connection 설계의 「PR5 브라우저 카드」). 저장하지 않는 응답이다. */
export async function GET(_: Request, { params }: Context) {
  const { conversationId, executionId } = await params;
  if (!isConversationId(conversationId) || !/^\d{1,18}$/.test(executionId))
    return invalidConnectorActionRequest();
  try {
    const result = await callContract(
      "get",
      "/api/v1/chat/conversations/{conversationId}/executions/{executionId}/browser-card",
      { params: { conversationId, executionId } },
    );
    if (!result.ok) return connectorActionResponse(result);
    return NextResponse.json(safeBrowserCard(result.data), {
      headers: { "Cache-Control": "no-store" },
    });
  } catch {
    return connectorActionResponse({
      ok: false,
      status: 502,
      code: "INTERNAL_ERROR",
      message: "",
    });
  }
}
