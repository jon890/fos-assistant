import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { safeTaskStop } from "@/lib/task-card";

type Context = {
  params: Promise<{ conversationId: string; taskId: string }>;
};

/**
 * 맡긴 일 카드 하나를 그만둔다. 카드 번호는 그 카드의 기준 실행 번호(양의 정수)다. 본문은 보내지 않는다.
 * 답은 `docs/features/chat/single-chat-ui/design.md` 의 「그만두기(PR4)」 가 갖는다. 모양이 틀린 답은 502 다.
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, taskId } = await params;
  if (!isConversationId(conversationId) || !/^[1-9][0-9]{0,18}$/.test(taskId))
    return invalidConnectorActionRequest();
  const failed = () =>
    connectorActionResponse({
      ok: false,
      status: 502,
      code: "INTERNAL_ERROR",
      message: "",
    });
  try {
    const result = await callContract(
      "post",
      "/api/v1/chat/conversations/{conversationId}/tasks/{taskId}/stop",
      { params: { conversationId, taskId } },
    );
    if (!result.ok) return connectorActionResponse(result);
    const stop = safeTaskStop(result.data);
    return stop === null ? failed() : NextResponse.json(stop);
  } catch {
    return failed();
  }
}
