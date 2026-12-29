/**
 * 구독형 바인딩의 실행도 API 가격으로 환산해 기록하고 합계를 내는지 본다.
 *
 * <p>건수는 시나리오가 돌기 전에 고정한 시각 이후로 센다. 추천과 날짜 변경 요약은
 * 사용량 API 에 입력이 없어, 합성 실행기가 받은 입력 표지로 수를 센다. 순서만으로
 * 어느 행이 요약인지 정하지 않는다. 월 합계는 서비스 시간대에 그 달에 시작했고
 * 아직 실행 중이 아닌 실행과 비교한다.
 */
import {
  call,
  expect,
  expectStatus,
  step,
  type Response,
  type Scenario,
} from "../harness.ts";
import {
  ROOM_SUMMARY_MARK,
  STARTER_MARK,
} from "../fake-hermes/scenario-fixtures.ts";
import { DAD_BINDING } from "./binding.ts";
import {
  countMarks,
  detachedAccountingError,
  finishedInMonth,
  inCountedWindow,
  serviceMonth,
  USAGE_SERVICE_ZONE,
} from "./usage-window.ts";
import { ADDRESS_TURNS, agentAddressScenario } from "./agent-address.ts";
import { CHAT_TURNS, chatScenario } from "./chat.ts";
import { MEMORY_CONTEXT_TURNS, memoryScenario } from "./memory.ts";
import {
  SKILL_COMMAND_TURNS,
  SKILL_READ_TURNS,
  skillsScenario,
} from "./skills.ts";
import { STARTER_RUNS, startersScenario } from "./starters.ts";

/**
 * 실행 한 번의 환산 금액이다.
 *
 * <p>fake Hermes 는 실제 Hermes 처럼 model 자리에 profile 이름을 넣고 provider 를 주지 않는다.
 * 그래서 기록에 남는 것은 바인딩의 `openai-codex` 와 `example-model` 다.
 *
 * <p>입력 120 중 80 이 캐시이고 출력이 40 이다. 표본 카탈로그의 `example-model` 단가로 환산하면
 * `40 × 5 + 80 × 0.5 + 40 × 30` 이 되어 1440 마이크로 달러다.
 */
const MICROS_PER_RUN = 1440;
const HELD_RUN_TIMEOUT_MS = 5_000;
/** 사용량 목록을 한 번에 읽는 건수다. 이 수에 닿으면 앞선 실행이 잘렸을 수 있다. */
const EXECUTION_PAGE = 50;
const USAGE_MARKS = { starter: STARTER_MARK, summary: ROOM_SUMMARY_MARK };
/** 추천 질문을 만든 실행도 같은 바인딩으로 돌아 같은 금액이 남는다. */
const COMPLETED_TURNS =
  CHAT_TURNS +
  MEMORY_CONTEXT_TURNS +
  ADDRESS_TURNS +
  STARTER_RUNS +
  SKILL_READ_TURNS +
  SKILL_COMMAND_TURNS;

type ExecutionView = {
  id: number;
  conversationId: string | null;
  startedAt: string;
  agentCode: string;
  agentName: string;
  provider: string | null;
  model: string | null;
  costMode: string;
  status: string;
  contextChars: number;
  estimatedCostMicros: number | null;
  costCurrency: string | null;
  pricingVersion: string | null;
};

type MonthlyCostView = {
  month: string;
  currency: string;
  estimatedCostMicros: number;
  pricedExecutions: number;
  unpricedExecutions: number;
  actualCostMicros: number;
  subscriptionExecutions: number;
  totalExecutions: number;
};

export const usageCostScenario: Scenario = {
  name: "사용량과 환산 비용",
  // 이 시나리오들이 남긴 실행 수를 `COMPLETED_TURNS` 로 센다.
  needs: [
    agentAddressScenario,
    startersScenario,
    skillsScenario,
    memoryScenario,
    chatScenario,
  ],

  async run(context) {
    step("실행마다 바인딩의 provider 와 모델이 남는다");
    const executions = expectStatus(
      await call(context, `/usage/executions?limit=${EXECUTION_PAGE}`, {
        token: context.tokens.dad,
      }),
      200,
      "사용량 조회",
    ).json<ExecutionView[]>();
    // 목록이 한 페이지에 다 담겨야 월 합계와 같은 실행을 본다. 잘리면 앞선 실행이 빠진다.
    expect(
      executions.length < EXECUTION_PAGE,
      `사용량 목록이 ${EXECUTION_PAGE}건이라 이번 달의 앞선 실행이 잘렸을 수 있다: ${executions.length}`,
    );
    // 시작에 고정한 구간만 시나리오 건수에 넣는다. 추천과 요약 수는 입력 표지로 센다.
    const windowed = inCountedWindow(executions, context.countedFrom);
    const marks = countMarks(context.hermes.runInputs(), USAGE_MARKS);
    const detached = windowed.filter(
      (execution) => execution.conversationId === null,
    ).length;
    const accounting = detachedAccountingError(detached, marks, STARTER_RUNS);
    expect(accounting === null, accounting ?? "추천과 요약 수가 맞다");
    const scenarioCount = windowed.length - marks.summaries;
    expect(
      scenarioCount === COMPLETED_TURNS,
      `실행 ${COMPLETED_TURNS}건을 기대했는데 시나리오 실행 ${scenarioCount}건, 날 바뀜 요약 ${marks.summaries}건, 목록 ${executions.length}건이다`,
    );
    for (const execution of windowed) {
      expect(
        execution.agentCode === "dad" && execution.agentName === "Dad",
        `사용량에 에이전트가 담기지 않았다: ${execution.agentCode} / ${execution.agentName}`,
      );
      expect(
        execution.provider === DAD_BINDING.provider &&
          execution.model === DAD_BINDING.model,
        `바인딩의 provider 와 모델이 기록되지 않았다: ${execution.provider} / ${execution.model}`,
      );
      expect(
        typeof execution.contextChars === "number",
        "사용량 응답에 contextChars 가 없다",
      );
    }

    step("구독형 바인딩의 실행도 API 가격으로 환산해 적는다");
    for (const execution of windowed) {
      expect(
        execution.costMode === "SUBSCRIPTION",
        `구독형 바인딩이 아니다: ${execution.costMode}`,
      );
      expect(
        execution.estimatedCostMicros === MICROS_PER_RUN,
        `환산 금액이 ${MICROS_PER_RUN} 이 아니다: ${execution.estimatedCostMicros}`,
      );
      expect(
        execution.costCurrency === "USD",
        `통화가 USD 가 아니다: ${execution.costCurrency}`,
      );
      expect(
        execution.pricingVersion?.startsWith("models.dev@") === true,
        `가격표를 적지 않았다: ${execution.pricingVersion}`,
      );
    }
    const windowMicros = windowed.reduce(
      (sum, execution) => sum + (execution.estimatedCostMicros ?? 0),
      0,
    );
    const scenarioMicros = windowMicros - marks.summaries * MICROS_PER_RUN;
    expect(
      scenarioMicros === MICROS_PER_RUN * COMPLETED_TURNS,
      `시나리오 합계가 ${MICROS_PER_RUN * COMPLETED_TURNS} 이 아니다: ${scenarioMicros}`,
    );

    step(
      "이번 달 합계는 그 달에 시작했고 아직 실행 중이 아닌 실행의 저장된 금액을 더한 값이다",
    );
    const askedAt = new Date().toISOString();
    const monthly = expectStatus(
      await call(context, "/usage/monthly-cost", { token: context.tokens.dad }),
      200,
      "합계 조회",
    ).json<MonthlyCostView>();
    expectServiceMonth(monthly.month, askedAt, new Date().toISOString());
    // 월 API 는 검사 시작 전의 같은 달 실행도 포함한다. 목록에 보이면 기준에 넣는다.
    expectMonthly(monthly, executions);

    step("이 시나리오의 실행은 전부 구독 경로라 실제 청구액이 없다");
    expect(
      monthly.actualCostMicros === 0,
      `구독 경로만 있는데 실제 청구액이 0 이 아니다: ${monthly.actualCostMicros}`,
    );

    step(
      "돌고 있는 실행은 목록에 보이지만 가격을 찾지 못한 실행으로 세지 않는다",
    );
    const pendingController = new AbortController();
    let pendingTurn: Promise<Response> | undefined;
    try {
      context.hermes.holdNextRun();
      pendingTurn = call(context, "/chat/messages", {
        method: "POST",
        token: context.tokens.dad,
        body: { text: "실행 중 상태 검사", agentCode: "dad" },
        signal: pendingController.signal,
      });
      await waitForHeldRun(context);

      const running = expectStatus(
        await call(context, `/usage/executions?limit=${EXECUTION_PAGE}`, {
          token: context.tokens.dad,
        }),
        200,
        "실행 중 사용량 조회",
      ).json<ExecutionView[]>();
      expect(
        running.some((execution) => execution.status === "RUNNING"),
        "RUNNING 실행이 목록에 없다",
      );

      const runningAskedAt = new Date().toISOString();
      const whileRunning = expectStatus(
        await call(context, "/usage/monthly-cost", {
          token: context.tokens.dad,
        }),
        200,
        "실행 중 합계 조회",
      ).json<MonthlyCostView>();
      expectServiceMonth(
        whileRunning.month,
        runningAskedAt,
        new Date().toISOString(),
      );
      expect(
        whileRunning.unpricedExecutions === 0,
        `RUNNING 실행이 가격 미확인으로 세어졌다: ${JSON.stringify(whileRunning)}`,
      );
      expectMonthly(whileRunning, running);
    } finally {
      context.hermes.releaseHeldRun();
      if (pendingTurn !== undefined) {
        const response = await waitForPendingTurn(
          pendingTurn,
          pendingController,
        );
        expectStatus(response, 200, "유지했던 대화");
      }
    }
  },
};

/** 합계의 달이 요청을 보내기 전이나 받은 뒤의 서비스 달인지 본다. */
function expectServiceMonth(
  month: string,
  askedAt: string,
  answeredAt: string,
): void {
  const allowed = new Set([
    serviceMonth(askedAt, USAGE_SERVICE_ZONE),
    serviceMonth(answeredAt, USAGE_SERVICE_ZONE),
  ]);
  expect(allowed.has(month), `합계의 달이 요청 전후 달이 아니다: ${month}`);
}

/**
 * 이번 달 합계가, 그 달에 시작했고 아직 실행 중이 아닌 실행의 건수와 금액과 같은지 본다.
 *
 * <p>목록에 있는 실행만 기준에 넣는다. 이 시나리오는 자식 실행의 별도 금액이 없다.
 */
function expectMonthly(
  monthly: MonthlyCostView,
  executions: readonly ExecutionView[],
): void {
  const finished = finishedInMonth(
    executions,
    monthly.month,
    USAGE_SERVICE_ZONE,
  );
  const expected = MICROS_PER_RUN * finished.length;
  expect(
    monthly.estimatedCostMicros === expected &&
      monthly.pricedExecutions === finished.length,
    `합계가 이번 달 실행 ${finished.length}건의 ${expected} 이 아니다: ${JSON.stringify(monthly)}`,
  );
  expect(
    monthly.unpricedExecutions === 0,
    `가격을 찾지 못한 실행이 있다: ${JSON.stringify(monthly)}`,
  );
  expect(
    monthly.currency === "USD",
    `합계의 통화가 USD 가 아니다: ${monthly.currency}`,
  );
  expect(
    monthly.totalExecutions ===
      monthly.pricedExecutions + monthly.unpricedExecutions,
    `실행 건수가 가격을 찾은 것과 찾지 못한 것의 합이 아니다: ${JSON.stringify(monthly)}`,
  );
  expect(
    monthly.subscriptionExecutions === finished.length,
    `구독 경로 실행 수가 이번 달 ${finished.length}건이 아니다: ${monthly.subscriptionExecutions}`,
  );
}

async function waitForPendingTurn(
  pendingTurn: Promise<Response>,
  controller: AbortController,
): Promise<Response> {
  let timeout: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      pendingTurn,
      new Promise<never>((_, reject) => {
        timeout = setTimeout(() => {
          controller.abort();
          reject(
            new Error(
              `보류 실행 요청이 ${HELD_RUN_TIMEOUT_MS}ms 안에 끝나지 않았다`,
            ),
          );
        }, HELD_RUN_TIMEOUT_MS);
      }),
    ]);
  } finally {
    if (timeout !== undefined) clearTimeout(timeout);
  }
}

async function waitForHeldRun(
  context: Parameters<Scenario["run"]>[0],
): Promise<void> {
  let timeout: ReturnType<typeof setTimeout> | undefined;
  try {
    await Promise.race([
      context.hermes.waitForHeldRun(),
      new Promise<never>((_, reject) => {
        timeout = setTimeout(
          () =>
            reject(
              new Error(
                `Hermes 가 ${HELD_RUN_TIMEOUT_MS}ms 안에 보류 실행을 받지 못했다`,
              ),
            ),
          HELD_RUN_TIMEOUT_MS,
        );
      }),
    ]);
  } finally {
    if (timeout !== undefined) clearTimeout(timeout);
  }
}
