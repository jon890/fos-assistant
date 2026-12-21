/** 이미 답을 받은 질문의 다시 시도 요청을 거절하는지 검사한다. */
import {
  call,
  expect,
  expectStatus,
  history,
  step,
  type Response,
  type Scenario,
} from "../harness.ts";
import { readEventStream } from "../../../web/src/lib/stream.ts";

type ChatEvent = {
  type: string;
  code?: string;
  conversationId?: string;
  messageId?: number;
};

type Message = {
  id: number;
  role: "USER" | "ASSISTANT";
  content: string;
  replacesMessageId: number | null;
};

async function events(response: Response): Promise<ChatEvent[]> {
  const received: ChatEvent[] = [];
  await readEventStream<ChatEvent>(
    new globalThis.Response(response.body, {
      headers: { "Content-Type": "text/event-stream" },
    }),
    (event) => received.push(event),
  );
  return received;
}

async function stream(
  context: Parameters<Scenario["run"]>[0],
  body: Record<string, unknown>,
  description: string,
): Promise<ChatEvent[]> {
  return events(
    expectStatus(
      await call(context, "/chat/messages/stream", {
        method: "POST",
        token: context.tokens.dad,
        body,
      }),
      200,
      description,
    ),
  );
}

export const regenerateScenario: Scenario = {
  name: "답 없는 질문만 다시 시도",

  async run(context) {
    step("이미 답을 받은 질문은 다시 시도할 수 없다");
    const question = "다시 시도 거절 검사 질문";
    const originalEvents = await stream(
      context,
      { text: question, agentCode: "dad" },
      "원래 스트림 대화",
    );
    const original = originalEvents.at(-1);
    expect(
      original?.type === "done" &&
        original.conversationId !== undefined &&
        original.messageId !== undefined,
      `원래 대화의 done 사건이 다르다: ${JSON.stringify(original)}`,
    );

    const before = await history<Message>(
      context,
      original.conversationId,
      context.tokens.dad,
      "다시 시도 전 메시지 조회",
    );
    const retryEvents = await events(
      expectStatus(
        await call(
          context,
          `/chat/conversations/${original.conversationId}/regenerate/stream`,
          { method: "POST", token: context.tokens.dad },
        ),
        200,
        "답을 받은 질문 다시 시도",
      ),
    );
    const rejected = retryEvents.at(-1);
    expect(
      rejected?.type === "error" && rejected.code === "MESSAGE_NOT_LATEST",
      `답을 받은 질문의 다시 시도가 거절되지 않았다: ${JSON.stringify(rejected)}`,
    );
    expect(
      retryEvents.every((event) => event.type !== "started"),
      "새 실행을 시작했다",
    );
    const after = await history<Message>(
      context,
      original.conversationId,
      context.tokens.dad,
      "다시 시도 뒤 메시지 조회",
    );
    expect(
      JSON.stringify(
        after.map(({ id, role, content, replacesMessageId }) => ({
          id,
          role,
          content,
          replacesMessageId,
        })),
      ) ===
        JSON.stringify(
          before.map(({ id, role, content, replacesMessageId }) => ({
            id,
            role,
            content,
            replacesMessageId,
          })),
        ),
      "다시 시도가 기존 대화 이력을 변경했다",
    );

    step("다른 사용자는 다시 시도할 수 없다");
    const denied = expectStatus(
      await call(
        context,
        `/chat/conversations/${original.conversationId}/regenerate/stream`,
        { method: "POST", token: context.tokens.kid },
      ),
      404,
      "남의 대화 다시 시도",
    ).json<{ code: string }>();
    expect(
      denied.code === "CONVERSATION_NOT_FOUND",
      `남의 대화 오류가 다르다: ${denied.code}`,
    );
  },
};
