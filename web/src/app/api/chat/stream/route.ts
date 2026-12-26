import { NextResponse } from "next/server";
import { requestControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { isConversationId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";
import { askFields, cardFields } from "@/lib/pending-messages";
import { safePlanChoices, safePlanWorkId } from "@/lib/work-plan";

export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const body = parsed.body as {
    conversationId?: string;
    text?: string;
    agentCode?: string;
    attachmentIds?: number[];
    reply?: {
      messageId: number;
      attachmentId?: number | null;
      imagePath?: string | null;
    } | null;
    planChoices?: unknown;
    planWorkId?: unknown;
    card?: unknown;
    originExecutionId?: unknown;
    button?: unknown;
    askMessageId?: unknown;
  };
  if (
    (!body.text || body.text.trim().length === 0) &&
    (body.attachmentIds?.length ?? 0) === 0
  ) {
    return errorResponse(
      "VALIDATION_FAILED",
      "보낼 내용을 입력해 주세요.",
      400,
    );
  }
  if (body.conversationId != null && !isConversationId(body.conversationId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "대화 주소가 올바르지 않아요.",
      400,
    );
  }

  const planChoices = safePlanChoices(body.planChoices);
  if (planChoices === null) {
    return errorResponse(
      "VALIDATION_FAILED",
      "고르던 조건의 모양이 올바르지 않아요.",
      400,
    );
  }

  const planWorkId = safePlanWorkId(body.planWorkId);
  if (planWorkId === null) {
    return errorResponse(
      "VALIDATION_FAILED",
      "고칠 계획의 번호가 올바르지 않아요.",
      400,
    );
  }

  const opened = await requestControlPlane("/api/v1/chat/messages/stream", {
    method: "POST",
    body: {
      conversationId: body.conversationId ?? null,
      text: body.text,
      agentCode: body.agentCode ?? null,
      attachmentIds: body.attachmentIds ?? [],
      // 답장으로 집은 것(스펙 chat-reference). Control Plane 이 이 대화의 것인지 검사한다
      reply: body.reply ?? null,
      // 계획 카드의 「고칠게요」 로 고르던 조건과 그 계획의 일 번호다(plan-preview design 「계획 고치기」)
      ...(planChoices === undefined ? {} : { planChoices }),
      ...(planWorkId === undefined ? {} : { planWorkId }),
      // 카드 단추가 만든 이어 가기 글이다. 화면이 그 말풍선을 그리지 않는다
      ...cardFields(body),
      // 질문 카드의 답이면 그 카드가 든 답의 번호다. 서버가 정말 그 카드의 답인지 확인한다
      ...askFields(body),
      // 제안의 「시작하기」 처럼 단추가 대신 넣은 글이다. 저장한 글에 표시만 남는다
      ...(body.button === true ? { button: true } : {}),
    },
  });
  if (!opened.ok) {
    return errorResponse(opened.code, opened.message, opened.status);
  }

  const upstream = opened.response;
  if (!upstream.ok || !upstream.body) {
    const payload = await upstream.json().catch(() => ({
      code: "INTERNAL_ERROR",
      message: "응답 연결을 열지 못했어요.",
    }));
    return NextResponse.json(payload, { status: upstream.status });
  }

  return new Response(upstream.body, {
    status: upstream.status,
    headers: {
      "Content-Type": "text/event-stream; charset=utf-8",
      "Cache-Control": "no-cache, no-transform",
      Connection: "keep-alive",
      "X-Accel-Buffering": "no",
    },
  });
}
