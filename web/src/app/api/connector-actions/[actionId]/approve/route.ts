import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import {
  connectorActionCall,
  connectorActionResponse,
  invalidConnectorActionRequest,
  isActionId,
} from "@/lib/connector-action-route";
import type { ConnectorAction } from "@/lib/connector-action";
import { readJsonBody } from "@/lib/json-body";

type Context = { params: Promise<{ actionId: string }> };

/** 기존 카드의 동작을 한 번 승인한다. */
export async function POST(request: Request, { params }: Context) {
  const crossOrigin = rejectCrossOrigin(request);
  if (crossOrigin) return crossOrigin;
  const { actionId } = await params;
  if (!isActionId(actionId)) return invalidConnectorActionRequest();
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return invalidConnectorActionRequest();
  if (
    parsed.body.grant != null ||
    (parsed.body.conversationGrant ?? false) !== false
  ) {
    return invalidConnectorActionRequest();
  }
  return connectorActionResponse(
    await connectorActionCall<ConnectorAction>(
      () =>
        callContract("post", "/api/v1/connector-actions/{actionId}/approve", {
          params: { actionId },
          body: {},
        }),
      "action",
    ),
  );
}
