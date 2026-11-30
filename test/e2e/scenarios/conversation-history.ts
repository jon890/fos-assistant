/** 대화 목록과 메시지 이력을 사용자의 소유권과 함께 검사한다. */
import { call, expect, expectStatus, step, type Scenario } from "../harness.ts";

type Turn = { conversationId: string };
type Conversation = { id: string; title: string };
type Message = { role: "USER" | "ASSISTANT"; content: string; senderName: string | null };

export const conversationHistoryScenario: Scenario = {
  name: "대화 이력",

  async run(context) {
    step("대화 없이 두 번 보내면 같은 기본 대화에 쌓이고 대화 목록에는 나오지 않는다");
    const older = expectStatus(
      await call(context, "/chat/messages", {
        method: "POST",
        token: context.tokens.dad,
        body: { text: "첫 번째 질문", agentCode: "dad" },
      }),
      200,
      "첫 번째 질문",
    ).json<Turn>();
    const latest = expectStatus(
      await call(context, "/chat/messages", {
        method: "POST",
        token: context.tokens.dad,
        body: { text: "두 번째 질문", agentCode: "dad" },
      }),
      200,
      "두 번째 질문",
    ).json<Turn>();
    expect(older.conversationId === latest.conversationId, "대화 없이 보낸 두 글이 다른 대화에 남았다");
    const room = expectStatus(
      await call(context, "/chat/conversations/room", { token: context.tokens.dad }),
      200,
      "기본 대화 조회",
    ).json<Conversation>();
    expect(room.id === latest.conversationId, "대화 없이 보낸 글이 기본 대화가 아닌 곳에 남았다");
    const conversations = expectStatus(
      await call(context, "/chat/conversations", { token: context.tokens.dad }),
      200,
      "대화 목록 조회",
    ).json<{ items: Conversation[]; nextCursor: string | null }>().items;
    expect(!conversations.some((conversation) => conversation.id === room.id), "기본 대화가 대화 목록에 나왔다");

    step("메시지는 보낸 순서대로 오고 사용자 이름을 포함한다");
    const messages = expectStatus(
      await call(context, `/chat/conversations/${latest.conversationId}/messages`, {
        token: context.tokens.dad,
      }),
      200,
      "메시지 이력 조회",
    ).json<Message[]>();
    // 기본 대화에는 앞 시나리오의 글도 쌓여 있다. 이 시나리오가 보낸 마지막 두 쌍만 본다.
    const mine = messages.slice(-4);
    expect(
      mine.map((message) => message.role).join(",") === "USER,ASSISTANT,USER,ASSISTANT",
      `메시지 순서가 다르다: ${JSON.stringify(mine.map((message) => message.role))}`,
    );
    expect(
      mine[0]?.content === "첫 번째 질문" &&
        mine[2]?.content === "두 번째 질문" &&
        mine[2].senderName === "dad@example.com",
      `사용자 메시지의 순서나 이름이 다르다: ${JSON.stringify(mine[2])}`,
    );
    expect(
      mine[3]?.senderName === null,
      `비서 메시지의 이름이 다르다: ${JSON.stringify(mine[3])}`,
    );

    step("다른 사용자는 메시지 이력을 읽지 못한다");
    const refused = expectStatus(
      await call(context, `/chat/conversations/${latest.conversationId}/messages`, {
        token: context.tokens.kid,
      }),
      404,
      "남의 메시지 이력 조회",
    );
    expect(
      refused.json<{ code: string }>().code === "CONVERSATION_NOT_FOUND",
      `기대한 오류 코드가 아니다: ${refused.body}`,
    );
  },
};
