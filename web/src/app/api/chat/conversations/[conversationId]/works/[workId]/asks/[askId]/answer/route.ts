import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import {
  safeAnswersBody,
  safeAskAnswer,
  validOptionIndexes,
} from "@/lib/delegated-ask";
import { readJsonBody } from "@/lib/json-body";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = {
  params: Promise<{ conversationId: string; workId: string; askId: string }>;
};

const ID = /^[1-9][0-9]{0,18}$/;

/**
 * 일 카드 안의 질문 카드에 답한다. 일과 질문 번호는 양의 정수다. 답과 질문별로 고른 선택지 번호를 검사해 넘긴다.
 * 답은 `{askId, state, answers}` 이고, 이미 답했거나 끝난 일이면 Control Plane 의 409 코드를 그대로 넘긴다
 * (`docs/features/agent/delegated-ask/design.md` 의 「답하기」). 모양이 틀린 답은 502 다.
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { conversationId, workId, askId } = await params;
  const read = await readJsonBody(request);
  if (!read.ok) return read.response;
  const answers = safeAnswersBody(read.body.answers);
  if (
    !isConversationId(conversationId) ||
    !ID.test(workId) ||
    !ID.test(askId) ||
    answers === null
  )
    return invalidConnectorActionRequest();
  const selectedOptionIndexes = read.body.selectedOptionIndexes;
  if (
    selectedOptionIndexes !== undefined &&
    !validOptionIndexes(selectedOptionIndexes, answers.length)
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
      "/api/v1/chat/conversations/{conversationId}/works/{workId}/asks/{askId}/answer",
      {
        params: { conversationId, workId, askId },
        body: { answers, selectedOptionIndexes },
      },
    );
    if (!result.ok) return connectorActionResponse(result);
    const answer = safeAskAnswer(result.data);
    return answer === null ? failed() : NextResponse.json(answer);
  } catch {
    return failed();
  }
}
