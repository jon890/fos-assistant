import { forwardControlPlane } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";

type Context = {
  params: Promise<{ conversationId: string; executionId: string }>;
};

/**
 * 답 안 브라우저 카드의 작은 그림이다(chat-service-connection 설계의 「PR5 브라우저 카드」). 본문을 그대로 옮기고 저장하지 않는다.
 * 그림이 없으면 204 다.
 */
export async function GET(_: Request, { params }: Context) {
  const { conversationId, executionId } = await params;
  if (!isConversationId(conversationId) || !/^\d{1,18}$/.test(executionId))
    return invalidConnectorActionRequest();
  const result = await forwardControlPlane(
    `/api/v1/chat/conversations/${conversationId}/executions/${executionId}/browser-frame`,
    { method: "GET" },
  );
  if (!result.ok) return connectorActionResponse(result);
  const upstream = result.response;
  if (
    upstream.status !== 200 ||
    upstream.headers.get("Content-Type") !== "image/jpeg"
  ) {
    await upstream.body?.cancel();
    return new Response(null, {
      status: upstream.ok ? 204 : upstream.status,
      headers: { "Cache-Control": "no-store" },
    });
  }
  return new Response(upstream.body, {
    status: 200,
    headers: { "Content-Type": "image/jpeg", "Cache-Control": "no-store" },
  });
}
