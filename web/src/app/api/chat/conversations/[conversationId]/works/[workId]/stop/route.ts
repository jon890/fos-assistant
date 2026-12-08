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
  params: Promise<{ conversationId: string; workId: string }>;
};

/**
 * 일 카드 하나를 그만둔다. 일 번호는 양의 정수다. 본문은 보내지 않는다.
 * 답은 맡긴 일 카드의 그만두기와 같은 모양이다(`docs/features/agent/multi-task-card/design.md` 의 「그만두기」). 모양이 틀린 답은 502 다.
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, workId } = await params;
  if (!isConversationId(conversationId) || !/^[1-9][0-9]{0,18}$/.test(workId))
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
      "/api/v1/chat/conversations/{conversationId}/works/{workId}/stop",
      { params: { conversationId, workId } },
    );
    if (!result.ok) return connectorActionResponse(result);
    const stop = safeTaskStop(result.data);
    return stop === null ? failed() : NextResponse.json(stop);
  } catch {
    return failed();
  }
}
