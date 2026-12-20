import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { readJsonBody } from "@/lib/json-body";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { safeTaskCard } from "@/lib/task-card";
import { safeStartBody } from "@/lib/work-plan";

type Context = {
  params: Promise<{ conversationId: string; workId: string }>;
};

/**
 * 계획 카드의 시작 단추(「조건 보내기」, 「진행하기」)다. 본문은 `{plannedAt, choices}` 만 받아 넘긴다. 답은 바뀐 일 카드이고, 계획이 바뀌었거나 접혔으면
 * Control Plane 의 409 코드를 그대로 넘긴다. 화면은 그때 카드를 다시 읽는다(`docs/features/agent/plan-preview/design.md` 의 「시작하기」).
 * 모양이 틀린 답은 502 다.
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, workId } = await params;
  const read = await readJsonBody(request);
  if (!read.ok) return read.response;
  const body = safeStartBody(read.body);
  if (
    !isConversationId(conversationId) ||
    !/^[1-9][0-9]{0,18}$/.test(workId) ||
    body === null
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
      "/api/v1/chat/conversations/{conversationId}/works/{workId}/start",
      { params: { conversationId, workId }, body },
    );
    if (!result.ok) return connectorActionResponse(result);
    const card = safeTaskCard(result.data);
    return card === null ? failed() : NextResponse.json(card);
  } catch {
    return failed();
  }
}
