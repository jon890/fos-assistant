/**
 * 연결을 붙인 일반 에이전트의 플러그인 도구 호출이 Control Plane 의 판정을 거치는지 전체 흐름으로 본다.
 *
 * <p>대역이 그 에이전트 profile 의 hook 처럼 도구 호출마다 판정을 묻고, 허용된 호출만 플러그인 서버에 닿은 것으로 친다.
 * 시작에서 연결을 등록하고 비공개 에이전트에 붙여 반영 완료까지 한 뒤, 끝에서 그 에이전트를 지우고 연결을 해제한다.
 */
import { call, expect, expectStatus, step, type Scenario } from "../harness.ts";
import {
  AGENDA_CONNECTOR,
  CONNECTOR_TOOL_PROBE,
  DEMO_CONNECTOR,
  type ConnectorToolCall,
} from "../fake-hermes.ts";
import {
  attach,
  ConnectorSetup,
  connectionPath,
  probeTool,
  useConnectorPolicy,
} from "../connector-support.ts";

const PREFIX = `mcp__${DEMO_CONNECTOR.mcp_server}__`;
const AGENDA_PREFIX = `mcp__${AGENDA_CONNECTOR.mcp_server}__`;
const NO_CONTEXT = "이 도구 호출의 실행 맥락을 확인하지 못해 실행하지 않았다.";

export const connectorPolicyScenario: Scenario = {
  name: "플러그인 도구 정책",

  async run(context) {
    useConnectorPolicy(context);
    const setup = new ConnectorSetup(context, context.tokens.dad);
    let failed = false;
    try {
      step(
        "시험 플러그인을 등록하고 비공개 에이전트에 붙여 반영 완료까지 한다",
      );
      const agent = await setup.attachedAgent("메모 정책 비서");
      const agentCode = agent.code;
      const profile = agent.profile;
      const token = context.tokens.dad;
      const probe = (tool: string, args = "{}") =>
        probeTool(context, token, agentCode, tool, args);
      expect(
        (context.hermes.profileEnv(profile).MCP_FOS_ASSISTANT_API_KEY ?? "") !==
          "",
        "붙인 에이전트 profile 의 env 에 MCP 토큰이 없다. hook 이 판정을 물을 때 쓰는 토큰이다",
      );
      const mine = (): ConnectorToolCall[] =>
        context.hermes
          .connectorToolCalls()
          .filter((entry) => entry.profile === profile);
      expect(
        mine().length === 0,
        `호출하기 전인데 플러그인 서버에 닿은 호출이 있다: ${JSON.stringify(mine())}`,
      );

      step("승인이 없는 읽기 도구는 허용되어 플러그인 서버에 닿는다");
      const { answer: listed } = await probe(`${PREFIX}list_scopes`);
      expect(listed === "allow", `list_scopes 가 허용되지 않았다: ${listed}`);
      expect(
        JSON.stringify(mine()) ===
          JSON.stringify([
            {
              profile,
              hermesTool: `${PREFIX}list_scopes`,
              argsJson: "{}",
              via: "hook",
            },
          ]),
        `list_scopes 호출 하나만 닿아야 한다: ${JSON.stringify(mine())}`,
      );

      step("일반 쓰기는 승인 카드 없이 플러그인 서버에 한 번 닿는다");
      for (const [name, argsJson] of [
        ["write_note", JSON.stringify({ text: "안녕", tags: ["가", "나"] })],
        ["purge_notes", "{}"],
      ]) {
        const hermesTool = `${PREFIX}${name}`;
        const start = mine().length;
        const turn = await probe(hermesTool, argsJson);
        expect(
          turn.answer === "allow",
          `${name} 호출이 허용되지 않았다: ${turn.answer}`,
        );
        expect(
          JSON.stringify(mine().slice(start)) ===
            JSON.stringify([{ profile, hermesTool, argsJson, via: "hook" }]),
          `${name} 호출이 플러그인 서버에 한 번 닿지 않았다: ${JSON.stringify(mine().slice(start))}`,
        );
        const actions = expectStatus(
          await call(
            context,
            `/chat/conversations/${turn.conversationId}/connector-actions`,
            { token },
          ),
          200,
          "쓰기 호출 대화의 승인 카드 목록",
        ).json<unknown[]>();
        expect(
          actions.length === 0,
          `${name} 호출이 승인 카드를 남겼다: ${JSON.stringify(actions)}`,
        );
      }

      step("선언하지 않은 도구와 다른 서버 도구는 실행하지 않는다");
      const reached = mine().length;
      for (const tool of [`${PREFIX}hidden_tool`, "mcp__other__list_scopes"]) {
        const { answer } = await probe(tool);
        expect(
          answer.startsWith("block ") &&
            answer.slice("block ".length).trim() !== "",
          `${tool} 호출이 막히지 않았다: ${answer}`,
        );
        expect(
          !answer.includes("정책을 확인하지 못했다"),
          `${tool} 호출의 정책 판정에 실패했다: ${answer}`,
        );
      }
      expect(
        mine().length === reached,
        `막힌 호출이 플러그인 서버에 닿았다: ${JSON.stringify(mine())}`,
      );

      step("연결 둘을 붙이면 두 서버의 도구가 각자의 연결로 판정된다");
      await setup.connect(AGENDA_CONNECTOR.id);
      await attach(context, context.tokens.dad, agentCode, AGENDA_CONNECTOR.id);
      const reachedBeforeAgenda = mine().length;
      const { answer: agendaRead } = await probe(`${AGENDA_PREFIX}list_events`);
      const { answer: demoRead } = await probe(`${PREFIX}list_scopes`);
      expect(
        agendaRead === "allow" && demoRead === "allow",
        `두 서버의 읽기 도구가 모두 허용되지 않았다: ${agendaRead} / ${demoRead}`,
      );
      const { answer: agendaWrite } = await probe(
        `${AGENDA_PREFIX}add_event`,
        JSON.stringify({ title: "검사 일정" }),
      );
      expect(
        agendaWrite === "allow",
        `둘째 연결의 쓰기 호출이 허용되지 않았다: ${agendaWrite}`,
      );
      expect(
        JSON.stringify(
          mine()
            .slice(reachedBeforeAgenda)
            .map((entry) => [entry.hermesTool, entry.via]),
        ) ===
          JSON.stringify([
            [`${AGENDA_PREFIX}list_events`, "hook"],
            [`${PREFIX}list_scopes`, "hook"],
            [`${AGENDA_PREFIX}add_event`, "hook"],
          ]),
        `두 서버의 호출이 각자의 서버에 닿지 않았다: ${JSON.stringify(mine().slice(reachedBeforeAgenda))}`,
      );
      step(
        "둘째 연결을 해제하면 그 서버의 도구만 줄 없이 막히고 첫째 서버의 도구는 그대로 허용된다",
      );
      expectStatus(
        await call(context, connectionPath(AGENDA_CONNECTOR.id), {
          method: "DELETE",
          token: context.tokens.dad,
        }),
        200,
        "둘째 연결 해제",
      );
      setup.forget(AGENDA_CONNECTOR.id);
      const reachedAfterAgenda = mine().length;
      const { answer: agendaGone } = await probe(`${AGENDA_PREFIX}list_events`);
      expect(
        agendaGone === `block ${NO_CONTEXT}`,
        `해제한 연결의 도구가 줄 없이 막히지 않았다: ${agendaGone}`,
      );
      const { answer: demoStill } = await probe(`${PREFIX}list_scopes`);
      expect(
        demoStill === "allow",
        `남은 연결의 도구가 허용되지 않았다: ${demoStill}`,
      );
      expect(
        JSON.stringify(
          mine()
            .slice(reachedAfterAgenda)
            .map((entry) => entry.hermesTool),
        ) === JSON.stringify([`${PREFIX}list_scopes`]),
        `해제한 연결의 호출이 플러그인 서버에 닿았다: ${JSON.stringify(mine().slice(reachedAfterAgenda))}`,
      );
    } catch (error) {
      failed = true;
      throw error;
    } finally {
      // 어디서 실패해도 에이전트와 연결을 되돌린다. 정리가 실패해도 원래 실패를 가리지 않는다.
      await setup.cleanUp(failed);
    }
  },
};
