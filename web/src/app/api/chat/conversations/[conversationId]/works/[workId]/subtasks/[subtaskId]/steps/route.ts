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
/** 마지막 줄만 읽을 때의 줄 수다. 서버가 1부터 20 사이로 맞춘다 */
const LAST = /^[1-9][0-9]?$/;

/**
 * 큰 작업 카드 줄 하나의 작업 과정(마친 도구 호출)을 읽는다. 「작업 과정 보기」 를 펼칠 때 화면이 부른다(`docs/features/agent/multi-task-card/design.md` 의 「줄 읽기 API」).
 * 목적과 덧붙임은 서버가 가린 값이고 화면은 평문으로 그린다. 모양이 틀린 답은 502 다.
 * `last` 를 주면 마지막 그 줄만 읽는다. 진행 중 카드의 최근 세 줄이 쓴다(`docs/features/agent/work-in-view/design.md` 의 "최근 세 줄").
 */
export async function GET(request: Request, { params }: Context) {
  const { conversationId, workId, subtaskId } = await params;
  const last = new URL(request.url).searchParams.get("last");
  if (
    !isConversationId(conversationId) ||
    !ID.test(workId) ||
    !ID.test(subtaskId) ||
    (last !== null && !LAST.test(last))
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
      {
        params: { conversationId, workId, subtaskId },
        query: { last: last === null ? undefined : Number(last) },
      },
    );
    if (!result.ok) return connectorActionResponse(result);
    const read = safeSubtaskSteps(result.data);
    return read === null ? failed() : NextResponse.json(read);
  } catch {
    return failed();
  }
}
