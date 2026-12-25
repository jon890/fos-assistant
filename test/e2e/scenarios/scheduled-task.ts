import { serviceLocalDateTime } from "../../../web/packages/shared/src/lib/service-time.ts";
/**
 * 예약 작업이 정한 시각에 발화해 작업 주인의 대화를 열고, 읽기 도구만 실행하고 쓰기 도구는 승인 카드 없이 거절하는지 본다.
 * 예약 작업은 바깥 서비스를 보기만 한다(docs/adr/ADR-20261203-unattended-tools.md).
 * 연결을 비공개 에이전트에 붙인 뒤 예약 작업으로 도구를 부른다. 끝에서 작업과 에이전트를 지우고 연결을 해제한다.
 */
import {
  call,
  expect,
  expectStatus,
  fail,
  history,
  step,
  usePrimaryTemporarily,
  type Context,
  type Scenario,
} from "../harness.ts";
import { CONNECTOR_TOOL_PROBE, DEMO_CONNECTOR } from "../fake-hermes.ts";
import { ConnectorSetup, useConnectorPolicy } from "../connector-support.ts";

type TaskView = { id: string; state: string; nextFireAt: string | null };
type TaskRunView = {
  id: string;
  status: string;
  reason: string | null;
  conversationId: string | null;
};
type Message = {
  id: number;
  role: "USER" | "ASSISTANT" | "SYSTEM";
  content: string;
};
type NotificationView = {
  kind: string;
  targetType: string | null;
  targetId: string | null;
};

const PREFIX = `mcp__${DEMO_CONNECTOR.mcp_server}__`;
const TITLE = "예약 메모";
/** 발화한 줄이 끝나기를 기다리는 상한이다. */
const RUN_TIMEOUT_MS = 60_000;

/** 지금부터 몇 초 뒤의 서비스 시간대의 시각을 시간대 없는 날짜와 시각(초까지)으로 쓴다. */
function serviceLocalDateTimeAfter(seconds: number): string {
  const at = new Date(Math.ceil((Date.now() + seconds * 1000) / 1000) * 1000);
  return serviceLocalDateTime(at);
}

async function runsOf(
  context: Context,
  taskId: string,
): Promise<TaskRunView[]> {
  return expectStatus(
    await call(context, `/tasks/${taskId}/runs`, { token: context.tokens.dad }),
    200,
    "발화 기록",
  ).json<TaskRunView[]>();
}

async function messagesOf(
  context: Context,
  conversationId: string,
): Promise<Message[]> {
  return await history<Message>(
    context,
    conversationId,
    context.tokens.dad,
    "예약 작업 대화의 이력",
  );
}

export const scheduledTaskScenario: Scenario = {
  name: "예약 작업",

  async run(context) {
    useConnectorPolicy(context);
    const setup = new ConnectorSetup(context, context.tokens.dad);
    let taskId: string | undefined;
    let failed = false;
    try {
      step(
        "시험 플러그인을 등록하고 비공개 에이전트에 붙여 반영 완료까지 한다",
      );
      const agent = await setup.attachedAgent("예약 시험 비서");

      step(
        "연결을 붙인 그 에이전트로 읽기와 쓰기 도구를 부르는 한 번 도는 작업을 3초 뒤로 만든다",
      );
      // 작업은 기본 비서로 돈다(스펙 assistant-hub REQ7). 연결을 붙인 에이전트를 잠시 dad 의 기본 비서로 둔다.
      await usePrimaryTemporarily(context, context.tokens.dad, agent.code);
      const readTool = `${PREFIX}list_scopes`;
      const writeTool = `${PREFIX}write_note`;
      const argsJson = JSON.stringify({ text: "예약으로 남길 글" });
      const instruction = `${CONNECTOR_TOOL_PROBE}\n${readTool} {}\n${writeTool} ${argsJson}`;
      const created = expectStatus(
        await call(context, "/tasks", {
          method: "POST",
          token: context.tokens.dad,
          body: {
            title: TITLE,
            instruction,
            schedule: { type: "ONCE", fireAt: serviceLocalDateTimeAfter(3) },
          },
        }),
        200,
        "작업 만들기",
      ).json<TaskView>();
      taskId = created.id;
      expect(
        created.nextFireAt !== null,
        `다음 실행 시각이 없다: ${JSON.stringify(created)}`,
      );

      step("발화한 줄이 SUCCEEDED 가 되기를 기다린다");
      const deadline = Date.now() + RUN_TIMEOUT_MS;
      let finished: TaskRunView | undefined;
      let last: TaskRunView[] = [];
      while (finished === undefined && Date.now() < deadline) {
        last = await runsOf(context, taskId);
        finished = last.find((run) => run.status === "SUCCEEDED");
        if (finished === undefined) {
          const ended = last.find(
            (run) => run.status === "FAILED" || run.status === "SKIPPED",
          );
          if (ended !== undefined)
            fail(`발화가 성공하지 않고 끝났다: ${JSON.stringify(ended)}`);
          await new Promise((resolve) => setTimeout(resolve, 200));
        }
      }
      if (finished === undefined) {
        fail(
          `${RUN_TIMEOUT_MS / 1000}초 안에 발화가 SUCCEEDED 가 되지 않았다: ${JSON.stringify(last)}`,
        );
      }
      const conversationId = finished.conversationId;
      expect(
        conversationId !== null,
        `발화 줄에 대화가 없다: ${JSON.stringify(finished)}`,
      );

      step(
        "예약 실행은 읽기 도구만 실행하고, 쓰기 도구는 승인 카드 없이 거절한다",
      );
      const calls = context.hermes
        .connectorToolCalls()
        .filter((entry) => entry.profile === agent.profile);
      expect(
        JSON.stringify(calls) ===
          JSON.stringify([
            {
              profile: agent.profile,
              hermesTool: readTool,
              argsJson: "{}",
              via: "hook",
            },
          ]),
        `예약 실행이 읽기 도구 한 번만 실행하지 않았다: ${JSON.stringify(calls)}`,
      );
      const actions = expectStatus(
        await call(
          context,
          `/chat/conversations/${conversationId}/connector-actions`,
          { token: context.tokens.dad },
        ),
        200,
        "승인 카드 목록",
      ).json<unknown[]>();
      expect(
        actions.length === 0,
        `예약 쓰기 호출이 승인 카드를 남겼다: ${JSON.stringify(actions)}`,
      );

      step("알림 목록에 예약 실행이 끝났다는 알림이 있다");
      const notifications = expectStatus(
        await call(context, "/notifications?limit=100", {
          token: context.tokens.dad,
        }),
        200,
        "알림 목록",
      )
        .json<{ items: NotificationView[] }>()
        .items.filter(
          (item) =>
            item.targetType === "CONVERSATION" &&
            item.targetId === conversationId,
        );
      expect(
        notifications.some((item) => item.kind === "TASK_SUCCEEDED"),
        "예약 실행 완료 알림이 없다",
      );
      expect(
        !notifications.some((item) => item.kind === "APPROVAL_REQUESTED"),
        "예약 실행에 승인 요청 알림이 생겼다",
      );

      const messages = await messagesOf(context, conversationId!);
      expect(
        JSON.stringify(
          messages
            .slice(0, 2)
            .map((message) => [message.role, message.content]),
        ) ===
          JSON.stringify([
            ["SYSTEM", `예약 작업 「${TITLE}」 을 시작했어요`],
            ["USER", instruction],
          ]),
        `예약 실행의 알림 줄과 지시가 다르다: ${JSON.stringify(messages)}`,
      );
      const answers = messages.filter(
        (message) => message.role === "ASSISTANT",
      );
      expect(
        answers.length === 1,
        `예약 실행에 에이전트 답변이 한 번 남지 않았다: ${JSON.stringify(messages)}`,
      );
      // 판정 서버에 닿지 못해도 도구는 막힌다. 할 일로 제안하라는 거절인지까지 봐야 보기만 하는 기준이 막은 것이다.
      expect(
        answers[0]!.content.includes(`${writeTool}: block `) &&
          answers[0]!.content.includes("follow_up_propose"),
        `예약 쓰기 호출이 할 일로 제안하라는 거절을 받지 않았다: ${answers[0]!.content}`,
      );

      step("발화 기록은 여전히 한 줄이다");
      const runs = await runsOf(context, taskId);
      expect(
        runs.length === 1,
        `발화 기록이 한 줄이 아니다: ${JSON.stringify(runs)}`,
      );
    } catch (error) {
      failed = true;
      throw error;
    } finally {
      // 어디서 실패해도 작업과 에이전트와 연결을 되돌린다. 정리가 실패해도 원래 실패를 가리지 않는다.
      let taskCleanupError: unknown;
      try {
        if (taskId !== undefined) {
          expectStatus(
            await call(context, `/tasks/${taskId}`, {
              method: "DELETE",
              token: context.tokens.dad,
            }),
            204,
            "작업 지우기",
          );
        }
      } catch (cleanupError) {
        taskCleanupError = cleanupError;
      }
      await setup.cleanUp(failed);
      if (taskCleanupError !== undefined && !failed) throw taskCleanupError;
    }
  },
};
