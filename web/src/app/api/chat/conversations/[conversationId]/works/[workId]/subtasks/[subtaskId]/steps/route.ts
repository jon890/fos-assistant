import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { safeSubtaskSteps } from "@/lib/work-report";

type Context = {
  params: Promise<{
    conversationId: string;
    workId: string;
    subtaskId: string;
  }>;
};

const ID = /^[1-9][0-9]{0,18}$/;

/**
 * 큰 작업 카드 줄 하나의 작업 과정(마친 도구 호출)을 읽는다. 「작업 과정 보기」 를 펼칠 때 화면이 부른다(`docs/features/agent/multi-task-card/design.md` 의 「줄 읽기 API」).
 * 목적과 덧붙임은 서버가 가린 값이고 화면은 평문으로 그린다. 모양이 틀린 답은 502 다.
 */
export async function GET(_: Request, { params }: Context) {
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
      "get",
      "/api/v1/chat/conversations/{conversationId}/works/{workId}/subtasks/{subtaskId}/steps",
      { params: { conversationId, workId, subtaskId } },
    );
    if (!result.ok) return connectorActionResponse(result);
    const read = safeSubtaskSteps(result.data);
    return read === null ? failed() : NextResponse.json(read);
  } catch {
    return failed();
  }
}
