/** 대화 이름과 삭제 경계, 시작 사건을 실제 HTTP 경로로 확인한다. */
import {
  call,
  expect,
  expectStatus,
  step,
  type Response,
  type Scenario,
} from "../harness.ts";
import { readEventStream } from "../../../web/src/lib/stream.ts";

type Turn = { conversationId: string };
type ChatEvent = {
  type: string;
  conversationId?: string;
  executionId?: number;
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

export const conversationManageScenario: Scenario = {
  name: "대화 관리",

  async run(context) {
    step(
      "지난 대화는 이름을 바꾸지 못하고, 지운 대화는 조회와 메시지와 보내기에서 빠진다",
    );
    // 사람이 보내는 대화는 기본 대화 하나라 지울 지난 대화는 테스트 지원 API 로 만든다. 기본 대화는 지우지 못한다.
    const id = expectStatus(
      await call(context, "/test-support/chat/non-room-conversations", {
        method: "POST",
        token: context.tokens.dad,
        body: { agentCode: "dad", title: "관리할 대화", check: false },
      }),
      200,
      "관리할 대화 생성",
    ).json<Turn>().conversationId;

    const renamed = expectStatus(
      await call(context, `/chat/conversations/${id}`, {
        method: "PATCH",
        token: context.tokens.dad,
        body: { title: "  바뀐 제목  " },
      }),
      400,
      "대화 이름 바꾸기",
    );
    expect(
      renamed.json<{ code: string }>().code === "VALIDATION_FAILED",
      `이름 바꾸기가 거절되지 않았다: ${renamed.body}`,
    );
    expectStatus(
      await call(context, `/chat/conversations/${id}`, {
        method: "DELETE",
        token: context.tokens.kid,
      }),
      404,
      "남의 대화 삭제",
    );
    expectStatus(
      await call(context, `/chat/conversations/${id}`, {
        method: "DELETE",
        token: context.tokens.dad,
      }),
      204,
      "대화 삭제",
    );

    expectStatus(
      await call(context, `/chat/conversations/${id}`, {
        token: context.tokens.dad,
      }),
      404,
      "지운 대화 조회",
    );
    expectStatus(
      await call(context, `/chat/conversations/${id}/messages/page`, {
        token: context.tokens.dad,
      }),
      404,
      "지운 대화 메시지",
    );
    expectStatus(
      await call(context, "/chat/messages", {
        method: "POST",
        token: context.tokens.dad,
        body: { conversationId: id, text: "다시 보내기", agentCode: "dad" },
      }),
      404,
      "지운 대화로 보내기",
    );

    step("스트림은 실행을 만든 직후 대화 번호를 먼저 보낸다");
    const received = await events(
      expectStatus(
        await call(context, "/chat/messages/stream", {
          method: "POST",
          token: context.tokens.dad,
          body: { text: "시작 사건 검사", agentCode: "dad" },
        }),
        200,
        "시작 사건 스트림",
      ),
    );
    expect(
      received[0]?.type === "started",
      `첫 사건이 started 가 아니다: ${received[0]?.type}`,
    );
    const done = received.at(-1);
    expect(
      done?.type === "done",
      `마지막 사건이 done 이 아니다: ${done?.type}`,
    );
    expect(
      received[0]?.conversationId === done?.conversationId,
      "started 와 done 의 대화 번호가 다르다",
    );
    expect(
      received[0]?.executionId === done?.executionId,
      "started 와 done 의 실행 번호가 다르다",
    );
  },
};
