/** 스트림 조각은 화면에만 쓰고, 최종 상태의 답과 실행 기록을 저장하는지 본다. */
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
import { DAD_BINDING } from "./binding.ts";
import {
  SUBAGENT_PROVIDER_PROBE,
  TOOL_DETAIL_SECRETS,
} from "../fake-hermes.ts";
import { type ChildUsageObservation } from "../fake-hermes/state.ts";

type ChatEvent = {
  type: "delta" | "tool" | "subagent" | "done" | "error";
  text?: string;
  goal?: string;
  model?: string;
  inputTokens?: number;
  outputTokens?: number;
  conversationId?: string;
  messageId?: number;
  executionId?: number;
};

type Message = {
  id: number;
  role: "USER" | "ASSISTANT";
  content: string;
  executionId: number | null;
  activity: {
    toolCount: number;
    subagentCount: number;
    durationMs: number | null;
  } | null;
};
type Execution = { id: number; conversationId: string; status: string };

type ExecutionEventView = {
  sequence: number;
  eventType: string;
  toolName: string | null;
  subagentName: string | null;
  model: string | null;
  inputTokens: number | null;
  outputTokens: number | null;
  durationMs: number | null;
  failed: boolean | null;
  detail: string | null;
  hermesSessionId: string | null;
  occurredAt: string;
  subagentUsageStatus: string | null;
};
type ExecutionNode = {
  truncated: boolean;
  executionId: number;
  status: string;
  agentCode: string;
  requestReceivedAt: string | null;
  submittedAt: string | null;
  firstDeltaAt: string | null;
  finishedAt: string | null;
  events: ExecutionEventView[];
  children: ExecutionNode[];
};
type ExecutionTree = { root: ExecutionNode; truncated: boolean };

/** 사용자 본문과 도구 내용을 제외하고, 실패한 단계와 마지막 트리의 수치를 남긴다. */
export function childUsageDiagnostic(
  tree: ExecutionTree | undefined,
  fixture: ChildUsageObservation | undefined,
): string {
  const completed =
    tree?.root.events.filter(
      (item) => item.eventType === "SUBAGENT_COMPLETED",
    ) ?? [];
  const successfulGets =
    fixture?.requests.filter((request) => request.status === 200) ?? [];
  const phase =
    fixture === undefined
      ? "fixture 등록 없음"
      : tree?.root.finishedAt == null
        ? "부모 종료 저장 없음"
        : !tree.root.events.some(
              (item) => item.eventType === "SUBAGENT_STARTED",
            )
          ? "자식 시작 저장 없음"
          : fixture.requests.length === 0
            ? "첫 session GET 없음"
            : successfulGets.length === 0
              ? "정상 session GET 없음"
              : !successfulGets.some((request) => request.endedAt !== null)
                ? successfulGets.length === 1
                  ? "두 번째 정상 session GET 없음"
                  : "자식 종료 응답 없음"
                : completed.length === 0
                  ? "종료 응답 뒤 완료 사건 저장 없음"
                  : completed.length > 1
                    ? "완료 사건 중복"
                    : "완료 사건 값 확인";
  const node = (value: ExecutionNode): unknown => ({
    executionId: value.executionId,
    status: value.status,
    truncated: value.truncated,
    finishedAt: value.finishedAt,
    events: value.events.map((event) => ({
      sequence: event.sequence,
      eventType: event.eventType,
      occurredAt: event.occurredAt,
      hermesSessionId: event.hermesSessionId,
      subagentUsageStatus: event.subagentUsageStatus,
      inputTokens: event.inputTokens,
      outputTokens: event.outputTokens,
      durationMs: event.durationMs,
      failed: event.failed,
    })),
    children: value.children.map(node),
  });
  return JSON.stringify({
    phase,
    fixture: fixture ?? null,
    lastTree:
      tree === undefined
        ? null
        : { truncated: tree.truncated, root: node(tree.root) },
  });
}
type MonthlyCostView = {
  estimatedCostMicros: number;
  pricedSubagents: number;
  unpricedSubagents: number;
};

/** 부모 실행 하나의 환산 금액이다. 입력 120 중 80 이 캐시이고 출력이 40 이라 `40 × 5 + 80 × 0.5 + 40 × 30` 이다. */
const PARENT_RUN_MICROS = 1440;
/**
 * 자식 하나의 환산 금액이다. 표본 가격표에서 부모 바인딩과 다른 `anthropic` 의 `example-model-large` 단가로
 * 일반 입력과 cache write 110 × 15, cache read 50 × 1.5, 출력 20 × 75 를 더한다.
 */
const CHILD_RUN_MICROS = 3225;

async function monthlyCost(
  context: Parameters<Scenario["run"]>[0],
): Promise<MonthlyCostView> {
  return expectStatus(
    await call(context, "/usage/monthly-cost", { token: context.tokens.dad }),
    200,
    "합계 조회",
  ).json<MonthlyCostView>();
}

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

async function assertSaved(
  context: Parameters<Scenario["run"]>[0],
  done: ChatEvent,
  expected: string,
  withActivity = false,
) {
  expect(done.conversationId !== undefined, "done 에 대화 번호가 없다");
  const messages = await history<Message>(
    context,
    done.conversationId,
    context.tokens.dad,
    "스트림 대화 이력 조회",
  );
  const assistant = messages.find((message) => message.id === done.messageId);
  const storedContent = assistant?.content;
  expect(
    storedContent === expected,
    "최종 상태의 답이 대역이 반환한 글과 다르다",
  );
  expect(
    assistant?.executionId === done.executionId,
    "저장된 메시지와 실행 기록이 연결되지 않았다",
  );
  if (withActivity) {
    expect(assistant?.activity?.toolCount === 2, "답의 도구 수가 다르다");
    expect(
      (assistant?.activity?.subagentCount ?? 0) >= 1,
      "답의 하위 에이전트 수가 없다",
    );
  }

  const executions = expectStatus(
    await call(context, "/usage/executions?limit=20", {
      token: context.tokens.dad,
    }),
    200,
    "스트림 실행 기록 조회",
  ).json<Execution[]>();
  expect(
    executions.some(
      (execution) =>
        execution.id === done.executionId &&
        execution.conversationId === done.conversationId &&
        execution.status === "SUCCEEDED",
    ),
    "스트림 실행 기록이 남지 않았다",
  );
}

export const streamingScenario: Scenario = {
  name: "대화 스트리밍",

  async run(context) {
    step("keepalive 를 건너뛰고 delta 여러 개와 tool, done 을 받는다");
    const question = "스트림 정본 검사";
    const response = expectStatus(
      await call(context, "/chat/messages/stream", {
        method: "POST",
        token: context.tokens.dad,
        body: { text: question, agentCode: "dad" },
      }),
      200,
      "스트림 대화",
    );
    const received = await events(response);
    for (const secret of TOOL_DETAIL_SECRETS) {
      expect(
        !response.body.includes(secret),
        "SSE에 도구 비밀값이나 UUID 원문이 있다",
      );
    }
    expect(
      response.body.includes("[가림]") && response.body.includes("[항목 1]"),
      "SSE에 가린 도구 내용이 없다",
    );
    expect(
      received.filter((item) => item.type === "delta").length === 2,
      "delta 두 개를 받지 못했다",
    );
    // 가짜 Hermes 가 도구 쌍 둘과 하위 에이전트 쌍 하나를 보낸다.
    expect(
      received.filter((item) => item.type === "tool").length === 4,
      "도구 사건을 받지 못했다",
    );
    expect(
      received.filter((item) => item.type === "subagent").length === 2,
      "하위 에이전트 사건을 받지 못했다",
    );
    expect(
      received.every((item) => item.type !== (":" as ChatEvent["type"])),
      "keepalive 가 사건에 섞였다",
    );
    const done = received.at(-1);
    expect(
      done?.type === "done",
      `마지막 사건이 done 이 아니다: ${JSON.stringify(done)}`,
    );

    const streamed = received
      .filter((item) => item.type === "delta")
      .map((item) => item.text)
      .join("");
    const saved = context.hermes.lastSubmittedOutput();
    expect(
      saved?.endsWith(question) === true,
      "대역 응답이 사용자가 보낸 글로 끝나지 않는다",
    );
    expect(
      streamed !== saved,
      "스트림 조각과 저장할 답이 달라야 검사가 성립한다",
    );
    await assertSaved(context, done!, saved!, true);

    step("하위 에이전트의 목표와 모델과 토큰을 중계하고 저장한다");
    const rich = await events(
      expectStatus(
        await call(context, "/chat/messages/stream", {
          method: "POST",
          token: context.tokens.dad,
          body: { text: "하위 에이전트 칸 검사", agentCode: "dad" },
        }),
        200,
        "하위 에이전트 스트림",
      ),
    );
    const completed = rich.filter((item) => item.type === "subagent").at(-1);
    expect(
      completed?.goal === "숙소 후보를 조사한다",
      "하위 에이전트 목표가 중계되지 않았다",
    );
    expect(
      completed?.model === "z-ai/glm-5.2",
      "하위 에이전트 모델이 중계되지 않았다",
    );
    expect(
      completed?.inputTokens === 12300 && completed.outputTokens === 410,
      "하위 에이전트 토큰이 중계되지 않았다",
    );
    const richDone = rich.at(-1)!;
    const richTree = expectStatus(
      await call(context, `/usage/executions/${richDone.executionId}/tree`, {
        token: context.tokens.dad,
      }),
      200,
      "하위 에이전트 실행 트리",
    ).json<ExecutionTree>();
    const savedSubagent = richTree.root.events.find(
      (item) => item.eventType === "SUBAGENT_COMPLETED",
    );
    expect(
      savedSubagent?.model === "z-ai/glm-5.2",
      "하위 에이전트 모델이 저장되지 않았다",
    );
    expect(
      savedSubagent?.inputTokens === 12300 &&
        savedSubagent.outputTokens === 410,
      "하위 에이전트 토큰이 저장되지 않았다",
    );
    const timings = [
      richTree.root.requestReceivedAt,
      richTree.root.submittedAt,
      richTree.root.firstDeltaAt,
      richTree.root.finishedAt,
    ];
    expect(
      timings.every((value) => value !== null),
      "스트림 실행의 네 시각을 기록하지 못했다",
    );
    const timingValues = timings.map((value) => Date.parse(value!));
    expect(
      timingValues.every(
        (value, index) =>
          Number.isFinite(value) &&
          (index === 0 || value >= timingValues[index - 1]!),
      ),
      "실행 시각의 순서가 뒤집혔다",
    );

    const unpricedBefore = (await monthlyCost(context)).unpricedSubagents;
    for (const text of [
      "자식 늦은 완료 검사",
      "자식 완료 사건 없음 검사",
      "압축 뒤 자식 완료 검사",
    ]) {
      step(`${text}: 부모 종료 뒤 session 사용량을 보완한다`);
      const previousChildren = new Set(
        context.hermes
          .childUsageObservations()
          .map((child) => child.childSessionId),
      );
      let lastTree: ExecutionTree | undefined;
      const fixture = () =>
        context.hermes
          .childUsageObservations()
          .find((child) => !previousChildren.has(child.childSessionId));
      try {
        const receivedChild = await events(
          expectStatus(
            await call(context, "/chat/messages/stream", {
              method: "POST",
              token: context.tokens.dad,
              body: { text, agentCode: "dad" },
            }),
            200,
            text,
          ),
        );
        const doneChild = receivedChild.at(-1)!;
        let recordedChild: ExecutionEventView | undefined;
        const deadline = Date.now() + 20000;
        while (Date.now() < deadline) {
          lastTree = expectStatus(
            await call(
              context,
              `/usage/executions/${doneChild.executionId}/tree`,
              {
                token: context.tokens.dad,
              },
            ),
            200,
            "비동기 자식 실행 트리",
          ).json<ExecutionTree>();
          // 첫 정상 GET이 null 종료 시각을 받은 것을 관찰한 뒤에만 늦은 자식을 끝낸다.
          const observedChild = fixture();
          if (
            text === "자식 늦은 완료 검사" &&
            observedChild?.requests.some((request) => request.status === 200)
          ) {
            context.hermes.releaseChildUsage(observedChild.childSessionId);
          }
          const completedChildren = lastTree.root.events.filter(
            (item) => item.eventType === "SUBAGENT_COMPLETED",
          );
          expect(
            completedChildren.length <= 1,
            "자식 완료가 중복으로 기록됐다",
          );
          recordedChild = completedChildren.at(0);
          if (recordedChild !== undefined) break;
          await new Promise((resolve) => setTimeout(resolve, 250));
        }
        expect(
          recordedChild?.inputTokens === 160 &&
            recordedChild.outputTokens === 20,
          "session의 일반 입력과 cache read/write를 합산하지 못했다",
        );
        expect(
          recordedChild?.durationMs === 2500,
          "자식 session의 종료 시각으로 시간을 계산하지 못했다",
        );
        expect(
          recordedChild?.failed === null,
          "agent_close만으로 자식의 성공을 추정했다",
        );
        expect(
          recordedChild?.subagentName?.startsWith("sa-") === true,
          "이름이 없는 자식의 subagent_id를 표시 이름으로 보존하지 못했다",
        );
      } catch (error) {
        throw new Error(
          `${error instanceof Error ? error.message : String(error)}; ${childUsageDiagnostic(lastTree, fixture())}`,
        );
      }
    }

    step(
      "대시보드에서 읽은 provider 와 session 의 모델로 자식 금액을 합계에 한 번만 더한다",
    );
    const unpricedAfter = (await monthlyCost(context)).unpricedSubagents;
    expect(
      unpricedAfter - unpricedBefore === 3,
      `대시보드가 provider 를 주지 않은 자식 3건이 가격 미확인으로 세어지지 않았다: ${unpricedBefore} -> ${unpricedAfter}`,
    );
    const costBefore = await monthlyCost(context);
    const receivedPriced = await events(
      expectStatus(
        await call(context, "/chat/messages/stream", {
          method: "POST",
          token: context.tokens.dad,
          body: { text: SUBAGENT_PROVIDER_PROBE, agentCode: "dad" },
        }),
        200,
        SUBAGENT_PROVIDER_PROBE,
      ),
    );
    expect(
      receivedPriced.at(-1)?.type === "done",
      "자식 provider 확인 검사가 done 으로 끝나지 않았다",
    );
    let costAfter = costBefore;
    const pricedDeadline = Date.now() + 20000;
    while (Date.now() < pricedDeadline) {
      costAfter = await monthlyCost(context);
      if (costAfter.pricedSubagents > costBefore.pricedSubagents) break;
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
    expect(
      costAfter.pricedSubagents === costBefore.pricedSubagents + 1,
      `금액을 확인한 자식이 1건 늘지 않았다: ${costBefore.pricedSubagents} -> ${costAfter.pricedSubagents}`,
    );
    expect(
      costAfter.estimatedCostMicros - costBefore.estimatedCostMicros ===
        PARENT_RUN_MICROS + CHILD_RUN_MICROS,
      `합계 증가분이 부모 ${PARENT_RUN_MICROS} 와 자식 ${CHILD_RUN_MICROS} 의 합이 아니다: ` +
        `${costAfter.estimatedCostMicros - costBefore.estimatedCostMicros}`,
    );
    // 재조회 주기(5초)를 한 번 넘겨도 같은 자식을 다시 더하지 않는다.
    await new Promise((resolve) => setTimeout(resolve, 6000));
    const costLater = await monthlyCost(context);
    expect(
      costLater.pricedSubagents === costAfter.pricedSubagents &&
        costLater.estimatedCostMicros === costAfter.estimatedCostMicros,
      `다시 조회한 뒤 같은 자식이 두 번 더해졌다: ${JSON.stringify(costAfter)} -> ${JSON.stringify(costLater)}`,
    );

    step("Hermes 이벤트 스트림이 중간에 끝나도 최종 답과 실행 기록을 남긴다");
    const interrupted = await events(
      expectStatus(
        await call(context, "/chat/messages/stream", {
          method: "POST",
          token: context.tokens.dad,
          body: { text: "스트림 중단 검사", agentCode: "dad" },
        }),
        200,
        "중단된 스트림 대화",
      ),
    );
    expect(
      interrupted.filter((item) => item.type === "delta").length === 1,
      "중단 전 delta 를 받지 못했다",
    );
    const interruptedDone = interrupted.at(-1);
    expect(
      interruptedDone?.type === "done",
      "중단 뒤 최종 상태를 읽어 done 을 보내지 않았다",
    );
    const interruptedOutput = context.hermes.lastSubmittedOutput();
    expect(
      interruptedOutput?.endsWith("스트림 중단 검사") === true,
      "중단된 스트림의 대역 응답이 사용자가 보낸 글로 끝나지 않는다",
    );
    await assertSaved(context, interruptedDone!, interruptedOutput!);

    step("실행 하나를 트리로 조회하면 사건이 순서대로 들어 있다");
    const tree = expectStatus(
      await call(context, `/usage/executions/${done!.executionId}/tree`, {
        token: context.tokens.dad,
      }),
      200,
      "실행 트리 조회",
    ).json<ExecutionTree>();

    const savedTool = tree.root.events.find(
      (event) => event.toolName === "fake-tool",
    );
    expect(
      savedTool?.detail?.includes("[가림]") === true,
      "저장된 도구 내용에 가리기 표시가 없다",
    );
    expect(
      savedTool?.detail?.includes("12000") === true,
      "도구 내용의 일반 금액이 사라졌다",
    );
    for (const secret of TOOL_DETAIL_SECRETS) {
      expect(
        !JSON.stringify(tree).includes(secret),
        "실행 트리 API에 도구 비밀값이나 UUID 원문이 있다",
      );
    }

    expect(
      tree.root.executionId === done!.executionId,
      "물어본 실행이 루트로 나오지 않았다",
    );
    expect(tree.truncated === false, "자를 것이 없는데 트리가 잘렸다고 나왔다");
    expect(
      tree.root.truncated === false,
      "자를 것이 없는데 노드가 잘렸다고 나왔다",
    );
    // Memory 제안이 꺼져 있어 이 실행에는 자식이 달리지 않는다. 켜면 제안 실행이 자식이 된다.
    expect(
      tree.root.children.length === 0,
      "자식이 없는데 children 이 비어 있지 않다",
    );

    const sequences = tree.root.events.map((event) => event.sequence);
    expect(
      sequences.every(
        (sequence, index) => index === 0 || sequences[index - 1]! < sequence,
      ),
      `사건이 순서대로 나오지 않았다: ${sequences.join(",")}`,
    );
    expect(
      tree.root.events[0]?.eventType === "RUN_STARTED",
      "첫 사건이 RUN_STARTED 가 아니다",
    );
    // 가짜 Hermes 가 `fake-tool` 과 `fake-reader` 를 쌍으로 보낸다.
    const toolNames = tree.root.events.map((event) => event.toolName);
    expect(
      toolNames.includes("fake-tool"),
      "도구 사건이 가짜 Hermes 가 보낸 이름으로 들어 있지 않다",
    );
    expect(
      toolNames.includes("fake-reader"),
      "두 번째 도구 사건이 들어 있지 않다",
    );

    step("남의 토큰으로 같은 번호를 물으면 없는 것과 같은 오류다");
    const stolen = expectStatus(
      await call(context, `/usage/executions/${done!.executionId}/tree`, {
        token: context.tokens.kid,
      }),
      404,
      "남의 실행 트리 조회",
    ).json<{ code: string }>();
    expect(
      stolen.code === "EXECUTION_NOT_FOUND",
      `오류 코드가 다르다: ${stolen.code}`,
    );
  },
};
