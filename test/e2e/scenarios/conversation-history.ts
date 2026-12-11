/** 대화 한 줄과 메시지 이력을 사용자의 소유권과 함께 검사한다. */
import {
  call,
  expect,
  expectStatus,
  history,
  step,
  type Scenario,
} from "../harness.ts";

type Turn = { conversationId: string };
type Message = {
  role: "USER" | "ASSISTANT";
  content: string;
  senderName: string | null;
};

export const conversationHistoryScenario: Scenario = {
  name: "대화 이력",

  async run(context) {
    step("대화 목록 경로는 GET을 받지 않는다");
    expectStatus(
      await call(context, "/chat/conversations", { token: context.tokens.dad }),
      405,
      "제거한 대화 목록",
    );

    step("메시지는 보낸 순서대로 오고 사용자 이름을 포함한다");
    const room = expectStatus(
      await call(context, "/chat/messages", {
        method: "POST",
        token: context.tokens.dad,
        body: { text: "기본 대화에 보낸 글", agentCode: "dad" },
      }),
      200,
      "기본 대화에 보내기",
    ).json<Turn>();
    const messages = await history<Message>(
      context,
      room.conversationId,
      context.tokens.dad,
      "메시지 이력 조회",
    );
    // 기본 대화에는 앞 시나리오의 글이 남아 있을 수 있어 끝의 두 줄을 본다.
    const [asked, answered] = messages.slice(-2);
    expect(
      asked?.role === "USER" &&
        asked.content === "기본 대화에 보낸 글" &&
        asked.senderName === "dad@example.com",
      `사용자 메시지의 순서나 이름이 다르다: ${JSON.stringify(asked)}`,
    );
    expect(
      answered?.role === "ASSISTANT" && answered.senderName === null,
      `비서 메시지의 순서나 이름이 다르다: ${JSON.stringify(answered)}`,
    );

    step("다른 사용자는 메시지 이력을 읽지 못한다");
    const refused = expectStatus(
      await call(
        context,
        `/chat/conversations/${room.conversationId}/messages/page`,
        {
          token: context.tokens.kid,
        },
      ),
      404,
      "남의 메시지 이력 조회",
    );
    expect(
      refused.json<{ code: string }>().code === "CONVERSATION_NOT_FOUND",
      `기대한 오류 코드가 아니다: ${refused.body}`,
    );
  },
};
