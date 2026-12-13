import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";

type Context = { params: Promise<{ conversationId: string }> };

export async function GET(_: Request, { params }: Context) {
  const { conversationId } = await params;
  if (!isConversationId(conversationId)) return invalidConnectorActionRequest();
  return connectorActionResponse(
    await callContract(
      "get",
      "/api/v1/chat/conversations/{conversationId}/login/site-changes",
      { params: { conversationId } },
    ),
  );
}
