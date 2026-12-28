/** 남의 에이전트가 보이지 않는 것과 관리 권한을 검사한다. */
import { call, expect, expectStatus, step, type Scenario } from "../harness.ts";

type AgentView = { code: string };

export const agentsScenario: Scenario = {
  name: "에이전트 권한",

  async run(context) {
    step("남의 개인 에이전트는 사용할 수 있는 목록에 없다");
    const privateList = expectStatus(
      await call(context, "/agents", { token: context.tokens.kid }),
      200,
      "member 에이전트 목록",
    ).json<AgentView[]>();
    expect(
      privateList.every((agent) => agent.code !== "dad"),
      "남의 개인 에이전트가 목록에 보인다",
    );

    step("member는 관리 경로로 에이전트를 바꾸지 못한다");
    expectStatus(
      await call(context, "/admin/agents/dad", {
        method: "PATCH",
        token: context.tokens.kid,
        body: { enabled: false },
      }),
      403,
      "member의 에이전트 변경",
    );

    step("사용 중지한 에이전트는 실행할 수 없다");
    expectStatus(
      await call(context, "/admin/agents/dad", {
        method: "PATCH",
        token: context.tokens.dad,
        body: {
          enabled: false,
          ownerEmail: "dad@example.com",
        },
      }),
      200,
      "에이전트 사용 중지",
    );
    const disabled = expectStatus(
      await call(context, "/chat/messages", {
        method: "POST",
        token: context.tokens.dad,
        body: { text: "실행되면 안 돼", agentCode: "dad" },
      }),
      409,
      "사용 중지 에이전트 실행",
    );
    expect(
      disabled.json<{ code: string }>().code === "AGENT_DISABLED",
      "사용 중지 오류 코드가 다르다",
    );
    expectStatus(
      await call(context, "/admin/agents/dad", {
        method: "PATCH",
        token: context.tokens.dad,
        body: {
          enabled: true,
          ownerEmail: "dad@example.com",
        },
      }),
      200,
      "에이전트 사용 복원",
    );
  },
};
