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

/** 결과를 모르는 줄을 확인했다고 적는다. 거절과 같은 응답 정제를 거친다. */
export async function POST(request: Request, { params }: Context) {
  const crossOrigin = rejectCrossOrigin(request);
  if (crossOrigin) return crossOrigin;
  const { actionId } = await params;
  if (!isActionId(actionId)) return invalidConnectorActionRequest();
  return connectorActionResponse(
    await connectorActionCall<ConnectorAction>(
      () =>
        callContract(
          "post",
          "/api/v1/connector-actions/{actionId}/acknowledge",
          {
            params: { actionId },
          },
        ),
      "action",
    ),
  );
}
