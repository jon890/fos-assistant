import { isConversationId } from "@/lib/conversation-id";
import { readJsonBody } from "@/lib/json-body";
import { forwardPending, invalidPendingRequest } from "@/lib/pending-route";
import { askFields, cardFields } from "@/lib/pending-messages";
import { safePlanChoices, safePlanWorkId } from "@/lib/work-plan";

type RouteContext = {
  params: Promise<{ conversationId: string }>;
};

/** 이 대화에 쌓인 대기 메시지와 멈춰 두었는지를 읽는다. */
export async function GET(_request: Request, context: RouteContext) {
  const { conversationId } = await context.params;
  if (!isConversationId(conversationId)) return invalidPendingRequest();
  return forwardPending(
    `/api/v1/chat/conversations/${conversationId}/pending`,
    { method: "GET" },
  );
}

/**
 * 답이 오는 동안 보낸 글을 대기 메시지로 더한다. 글과 입력창 글인지(`steer`), 지난 선택 카드의 답이 가리킨 메시지 번호, 계획 카드의
 * 「고칠게요」 로 고르던 조건(`planChoices`)과 그 계획의 일 번호(`planWorkId`), 단추가 만든 글인지(`card`, `button`)와 카드 글이 온 실행,
 * 질문 카드의 답이면 그 카드가 든 답의 번호(`askMessageId`)만 넘긴다.
 */
export async function POST(request: Request, context: RouteContext) {
  const { conversationId } = await context.params;
  if (!isConversationId(conversationId)) return invalidPendingRequest();
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const planChoices = safePlanChoices(parsed.body.planChoices);
  const planWorkId = safePlanWorkId(parsed.body.planWorkId);
  if (planChoices === null || planWorkId === null)
    return invalidPendingRequest();
  return forwardPending(
    `/api/v1/chat/conversations/${conversationId}/pending`,
    {
      method: "POST",
      body: {
        text: parsed.body.text,
        steer: parsed.body.steer === true,
        ...(Number.isSafeInteger(parsed.body.replyMessageId) &&
        (parsed.body.replyMessageId as number) > 0
          ? { replyMessageId: parsed.body.replyMessageId }
          : {}),
        ...(planChoices === undefined ? {} : { planChoices }),
        ...(planWorkId === undefined ? {} : { planWorkId }),
        ...cardFields(parsed.body),
        ...askFields(parsed.body),
        ...(parsed.body.button === true ? { button: true } : {}),
      },
    },
  );
}
