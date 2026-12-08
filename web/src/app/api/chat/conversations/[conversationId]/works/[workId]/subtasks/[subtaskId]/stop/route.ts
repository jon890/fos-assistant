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
  params: Promise<{
    conversationId: string;
    workId: string;
    subtaskId: string;
  }>;
};

const ID = /^[1-9][0-9]{0,18}$/;

/**
 * 큰 작업 카드의 하위 작업 줄 하나와 그 뒤에 이어지는 줄을 그만둔다. 일과 줄 번호는 양의 정수다. 본문은 보내지 않는다.
 * 답은 일 그만두기와 같은 모양이고 카드는 그만둔 뒤의 그 일 카드다(`docs/features/agent/multi-task-card/design.md` 의 「그만두기」).
 * 모양이 틀린 답은 502 다.
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, workId, subtaskId } = await params;
  if (
    !isConversationId(conversationId) ||
    !ID.test(workId) ||
    !ID.test(subtaskId)
  )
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
      "/api/v1/chat/conversations/{conversationId}/works/{workId}/subtasks/{subtaskId}/stop",
      { params: { conversationId, workId, subtaskId } },
    );
    if (!result.ok) return connectorActionResponse(result);
    const stop = safeTaskStop(result.data);
    return stop === null ? failed() : NextResponse.json(stop);
  } catch {
    return failed();
  }
}
