import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
  isActionId,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { readJsonBody } from "@/lib/json-body";

type Context = {
  params: Promise<{ conversationId: string; handoffId: string }>;
};

/**
 * 넘겨받은 화면을 펼치거나 접었다고 알린다. 본문은 `{"state": "OPENED" | "FOLDED"}` 만 받아 그대로 넘긴다. 결제 넘기기를 펼치면 서버가 결제 화면이
 * 만료됐는지 한 번 판단한다(`docs/features/connectors/payment-handoff/design.md` 의 「화면 판단(REQ1)」). 답은 본문 없는 204 다.
 */
export async function POST(request: Request, { params }: Context) {
  const { conversationId, handoffId } = await params;
  const read = await readJsonBody(request);
  if (!read.ok) return read.response;
  const state = read.body.state;
  if (
    !isConversationId(conversationId) ||
    !isActionId(handoffId) ||
    (state !== "OPENED" && state !== "FOLDED")
  )
    return invalidConnectorActionRequest();
  try {
    const result = await callContract(
      "post",
      "/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/view",
      { params: { conversationId, handoffId }, body: { state } },
    );
    if (!result.ok) return connectorActionResponse(result);
    return new NextResponse(null, { status: 204 });
  } catch {
    return connectorActionResponse({
      ok: false,
      status: 502,
      code: "INTERNAL_ERROR",
      message: "",
    });
  }
}
