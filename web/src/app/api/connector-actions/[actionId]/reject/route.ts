import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import {
  connectorActionCall,
  connectorActionResponse,
  invalidConnectorActionRequest,
  isActionId,
} from "@/lib/connector-action-route";
import type { ConnectorAction } from "@/lib/connector-action";

type Context = { params: Promise<{ actionId: string }> };

export async function POST(request: Request, { params }: Context) {
  const crossOrigin = rejectCrossOrigin(request);
  if (crossOrigin) return crossOrigin;
  const { actionId } = await params;
  if (!isActionId(actionId)) return invalidConnectorActionRequest();
  return connectorActionResponse(
    await connectorActionCall<ConnectorAction>(
      () =>
        callContract("post", "/api/v1/connector-actions/{actionId}/reject", {
          params: { actionId },
        }),
      "action",
    ),
  );
}
