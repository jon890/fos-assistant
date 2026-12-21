import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { keepValidRows } from "@/lib/control-plane-log";
import { isConversationId } from "@/lib/conversation-id";
import { safeHandoff } from "@/lib/handoff";

type Context = { params: Promise<{ conversationId: string }> };

/** 그 대화의 닫힌 로그인과 열린 화면 넘기기를 읽는다. 대화의 넘기기 카드는 이 응답으로만 그린다. 모양이 틀린 줄은 버리고 버린 수를 로그에 남긴다. */
export async function GET(request: Request, { params }: Context) {
  const { conversationId } = await params;
  if (!isConversationId(conversationId)) return invalidConnectorActionRequest();
  const path = `/api/v1/chat/conversations/${conversationId}/handoffs`;
  try {
    // 배포 전에 연 탭은 새 종료 사유를 모른다. 새 탭만 결과를 요청한다.
    const results = request.headers.get("X-Include-Login-Results") === "true";
    const result = await callContract(
      "get",
      "/api/v1/chat/conversations/{conversationId}/handoffs",
      {
        params: { conversationId },
        query: {
          includeClosedLogins: true,
          ...(results ? { includeLoginResults: true } : {}),
        },
      },
    );
    if (!result.ok) return connectorActionResponse(result);
    const rows: unknown[] = Array.isArray(result.data) ? result.data : [];
    return NextResponse.json(keepValidRows(rows, safeHandoff, path));
  } catch {
    return connectorActionResponse({
      ok: false,
      status: 502,
      code: "INTERNAL_ERROR",
      message: "",
    });
  }
}
