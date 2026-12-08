import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { isConversationId } from "@/lib/conversation-id";
import { safeTaskCards } from "@/lib/task-card";

type Context = { params: Promise<{ conversationId: string }> };

/** 그 대화의 맡긴 일 카드를 읽는다. 카드는 이 응답으로만 그린다. 모양이 틀린 카드는 버린다. */
export async function GET(_: Request, { params }: Context) {
  const { conversationId } = await params;
  if (!isConversationId(conversationId)) return invalidConnectorActionRequest();
  try {
    const result = await callContract(
      "get",
      "/api/v1/chat/conversations/{conversationId}/tasks",
      { params: { conversationId } },
    );
    if (!result.ok) return connectorActionResponse(result);
    return NextResponse.json(safeTaskCards(result.data));
  } catch {
    return connectorActionResponse({
      ok: false,
      status: 502,
      code: "INTERNAL_ERROR",
      message: "",
    });
  }
}
