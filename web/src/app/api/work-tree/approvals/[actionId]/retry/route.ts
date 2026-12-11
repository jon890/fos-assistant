import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { isPublicId } from "@/lib/conversation-id";
import { readJsonBody } from "@/lib/json-body";
import {
  connectorActionCall,
  connectorActionResponse,
  invalidConnectorActionRequest,
  isActionId,
} from "@/lib/connector-action-route";
import type { ApprovalRetryResult } from "@/lib/connector-action-retry";

type Context = { params: Promise<{ actionId: string }> };

/**
 * 실행하지 못한 승인의 「다시 시도」 다(eval-screen-actions 설계 「다시 시도」). 본문은 `{ conversationId }` 하나이고, 다시 시도 글과 답장 대상은
 * Control Plane 이 만든다. 응답은 넣은 대기 글 번호와 닫은 승인 줄이며 승인 줄은 다른 승인 경로와 같은 정제를 거친다.
 */
export async function POST(request: Request, { params }: Context) {
  const crossOrigin = rejectCrossOrigin(request);
  if (crossOrigin) return crossOrigin;
  const { actionId } = await params;
  if (!isActionId(actionId)) return invalidConnectorActionRequest();
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const conversationId = parsed.body.conversationId;
  if (typeof conversationId !== "string" || !isPublicId(conversationId))
    return invalidConnectorActionRequest();
  return connectorActionResponse(
    await connectorActionCall<ApprovalRetryResult>(
      () =>
        callContract("post", "/api/v1/work-tree/approvals/{actionId}/retry", {
          params: { actionId },
          body: { conversationId },
        }),
      "retry",
    ),
  );
}
