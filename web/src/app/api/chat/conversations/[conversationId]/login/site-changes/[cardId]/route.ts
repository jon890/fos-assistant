import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
  isActionId,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { readJsonBody } from "@/lib/json-body";

type Context = { params: Promise<{ conversationId: string; cardId: string }> };

export async function POST(request: Request, { params }: Context) {
  const { conversationId, cardId } = await params;
  const read = await readJsonBody(request);
  if (!read.ok) return read.response;
  const choice = read.body.choice;
  if (
    !isConversationId(conversationId) ||
    !isActionId(cardId) ||
    (choice !== "SWITCH" && choice !== "KEEP")
  )
    return invalidConnectorActionRequest();
  return connectorActionResponse(
    await callContract(
      "post",
      "/api/v1/chat/conversations/{conversationId}/login/site-changes/{cardId}",
      { params: { conversationId, cardId }, body: { choice } },
    ),
  );
}
