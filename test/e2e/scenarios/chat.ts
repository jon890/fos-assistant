// 코드 규칙: rule-47, rule-49. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
/** 대화 한 번이 Hermes 까지 갔다 오고, 남의 대화는 읽히지 않는 것을 본다. */
import { call, expect, expectStatus, step, type Scenario } from "../harness.ts";
import { ASK_GUIDE_HEADER } from "../fake-hermes.ts";
import { DAD_BINDING } from "./binding.ts";

/** 대화 두 번을 보낸다. 사용량 시나리오가 그 횟수로 합계를 검사한다. */
export const CHAT_TURNS = 2;

type Turn = {
  conversationId: string;
  executionId: number;
  assistantText: string;
};

export const chatScenario: Scenario = {
  name: "대화",

  async run(context) {
    step("보낸 문장이 Hermes 까지 간다");
    const question = "오늘 저녁 뭐 먹을까?";
    const legacyRequestField = ["work", "spaceCode"].join("");
    const first = expectStatus(
      await call(context, "/chat/messages", {
        method: "POST",
        token: context.tokens.dad,
        body: {
          text: question,
          [legacyRequestField]: "ignored",
          agentCode: "dad",
        },
      }),
      200,
      "첫 대화",
    ).json<Turn>();
    expect(
      first.assistantText.includes(question),
      `보낸 문장이 Hermes 까지 가지 않았다: ${first.assistantText}`,
    );

    step("대화 실행의 instructions 에 묻는 형식 안내가 붙는다");
    const instructions = context.hermes.lastSubmittedInstructions() ?? "";
    expect(
      instructions.includes(ASK_GUIDE_HEADER),
      "Hermes 요청에 묻는 형식 안내가 없다",
    );
    expect(
      instructions.includes("<ask>"),
      "묻는 형식 안내에 <ask> 예시가 없다",
    );
    expect(
      instructions.includes("GFM") && instructions.includes("| --- | --- |"),
      "Hermes 요청에 공통 표 지침이 없다",
    );
    expect(
      !first.assistantText.includes(ASK_GUIDE_HEADER),
      "대역이 형식 안내를 답에 되돌려 줬다",
    );

    step("같은 대화를 이어서 보낸다");
    const next = expectStatus(
      await call(context, "/chat/messages", {
        method: "POST",
        token: context.tokens.dad,
        body: {
          conversationId: first.conversationId,
          text: "재료는 뭐가 필요해?",
          agentCode: "missing",
        },
      }),
      200,
      "이어지는 대화",
    ).json<Turn>();
    expect(
      next.conversationId === first.conversationId,
      "이어 보낸 메시지가 다른 대화로 갔다",
    );
    expect(
      next.assistantText.includes(`profile ${DAD_BINDING.profileName}`),
      "이어지는 대화가 처음 에이전트를 유지하지 않았다",
    );

    step("다른 사용자는 그 대화를 읽지 못한다");
    expectStatus(
      await call(
        context,
        `/chat/conversations/${first.conversationId}/messages/page`,
        {
          token: context.tokens.kid,
        },
      ),
      404,
      "남의 대화 조회",
    );
  },
};
