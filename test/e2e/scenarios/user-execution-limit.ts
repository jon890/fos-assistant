/**
 * 사용자 한 명의 동시 실행 한도를 지키는지 재고, 한도마다 처리량과 응답 시간을 출력한다.
 *
 * <p>가짜 Hermes 가 모든 요청의 수락과 거절을 확인할 때까지 새 실행을 붙잡도록 하고, 한 사용자가 한도보다 2 개 많은 대화를 한꺼번에 보낸다.
 * 같은 순간 다른 사용자가 하나를 보내 한 사용자의 한도가 다른 사용자를 막지 않는지도 본다.
 * 보류하는 시간에는 요청 판정을 기다린 시간이 포함된다. 글 본문은 합성 글이고 출력하지 않는다.
 *
 * <p>기본 한도 하나만 잰다. `E2E_MEASURE_USER_LIMITS=2,6` 처럼 주면 그 한도들을 더 잰다.
 */
import {
  call,
  clearPrimary,
  expect,
  expectStatus,
  history,
  seedConversation,
  step,
  usePrimary,
  type Context,
  type Scenario,
} from "../harness.ts";

/** 설정의 기본값이다. 이 값은 환경 변수를 주지 않고 잰다. */
const DEFAULT_LIMIT = 5;
const LIMIT_ENV = "ASSISTANT_USER_EXECUTION_MAX_RUNNING";
const ADMISSION_TIMEOUT_MS = 30_000;
/** 한도보다 몇 개 많이 보내는가 */
const OVERFLOW = 2;

type AgentView = { code: string };
type AdminAgentView = { code: string; hermesProfile: string };
type Execution = { id: number; status: string };
type Failure = { code: string };
type Timed = { status: number; body: string; elapsedMs: number };

function measuredLimits(): number[] {
  const extra = (process.env.E2E_MEASURE_USER_LIMITS ?? "")
    .split(",")
    .map((value) => value.trim())
    .filter((value) => value.length > 0)
    .map(Number);
  for (const limit of extra) {
    expect(
      Number.isInteger(limit) && limit >= 2,
      `E2E_MEASURE_USER_LIMITS 의 값이 2 이상의 정수가 아니다: ${limit}`,
    );
  }
  return [
    DEFAULT_LIMIT,
    ...extra.filter((limit) => limit !== DEFAULT_LIMIT),
  ].filter((limit, index, all) => all.indexOf(limit) === index);
}

function percentile(sorted: number[], fraction: number): number {
  return sorted[
    Math.min(sorted.length - 1, Math.floor(sorted.length * fraction))
  ]!;
}

async function send(
  context: Context,
  token: string,
  text: string,
  conversationId: string,
): Promise<Timed> {
  const startedAt = performance.now();
  const response = await call(context, "/chat/messages", {
    method: "POST",
    token,
    body: { text, conversationId },
  });
  return {
    status: response.status,
    body: response.body,
    elapsedMs: performance.now() - startedAt,
  };
}

async function messageCount(
  context: Context,
  token: string,
  conversationId: string,
): Promise<number> {
  return (await history<unknown>(context, conversationId, token, "대화 메시지"))
    .length;
}

/**
 * 보낼 대화를 미리 만든다. 사람이 보낼 수 있는 대화는 기본 대화 하나라, 한 사용자가 여러 대화에서 함께 보내는 상황은 test-support 가
 * 그 에이전트를 잠시 기본 비서로 둔 기본 대화를 여럿 만들어 흉내 낸다. 러너가 시나리오 끝에 되돌리며 이 대화들을 접는다.
 */
async function conversationsFor(
  context: Context,
  token: string,
  agentCode: string,
  count: number,
): Promise<string[]> {
  const ids: string[] = [];
  for (let index = 0; index < count; index++)
    ids.push(await seedConversation(context, token, agentCode));
  return ids;
}

/** 그 사용자의 루트 실행이 모두 끝날 때까지 기다린다. */
async function waitUntilIdle(context: Context, token: string): Promise<void> {
  const deadline = Date.now() + 30_000;
  while (Date.now() < deadline) {
    const executions = expectStatus(
      await call(context, "/usage/executions?limit=50", { token }),
      200,
      "실행 기록",
    ).json<Execution[]>();
    if (!executions.some((execution) => execution.status === "RUNNING")) return;
    await new Promise((done) => setTimeout(done, 200));
  }
  expect(false, "30초 안에 실행 중인 실행이 끝나지 않았다");
}

async function measure(
  context: Context,
  limit: number,
  aunt: { agentCode: string; profile: string },
  kidAgentCode: string,
): Promise<void> {
  const sent = limit + OVERFLOW;
  step(`한도 ${limit}: 이모가 ${sent} 개를 한꺼번에 보낸다`);
  await waitUntilIdle(context, context.tokens.aunt);
  await waitUntilIdle(context, context.tokens.kid);
  const auntConversations = await conversationsFor(
    context,
    context.tokens.aunt,
    aunt.agentCode,
    sent,
  );
  const [kidConversation] = await conversationsFor(
    context,
    context.tokens.kid,
    kidAgentCode,
    1,
  );
  const prefix = `부하 측정 ${limit}-`;
  const release = context.hermes.holdRuns(prefix);
  let responded = 0;
  let released = false;
  const sendTracked = async (
    token: string,
    conversationId: string,
    suffix: string,
  ) => {
    const result = await send(context, token, prefix + suffix, conversationId);
    responded++;
    return result;
  };
  const replies = Promise.all([
    ...auntConversations.map((conversationId, index) =>
      sendTracked(context.tokens.aunt, conversationId, String(index + 1)),
    ),
    sendTracked(context.tokens.kid, kidConversation!, "kid"),
  ]);
  const waitForDecisions = async () => {
    const deadline = performance.now() + ADMISSION_TIMEOUT_MS;
    // 수락한 요청은 Hermes 에서 보류 중이고, 거절한 요청은 HTTP 응답을 돌려준다.
    while (
      !released &&
      context.hermes.runConcurrency().held + responded < sent + 1
    ) {
      expect(
        performance.now() < deadline,
        `30초 안에 한도 ${limit} 의 요청 판정이 끝나지 않았다`,
      );
      await new Promise((done) => setTimeout(done, 20));
    }
  };
  try {
    // 다른 사용자 요청이 먼저 실패해도 바로 전달하고 보류를 푼다.
    await Promise.race([replies, waitForDecisions()]);
  } finally {
    released = true;
    release();
  }
  const all = await replies;
  const results = all.slice(0, sent);
  const kid = all[sent]!;

  const accepted = results.filter((result) => result.status === 200);
  const rejected = results.filter((result) => result.status !== 200);
  expect(
    accepted.length === limit,
    `한도 ${limit} 에서 받아들여진 수가 다르다: ${accepted.length} (${results.map((result) => result.status).join(",")})`,
  );
  expect(
    rejected.length === OVERFLOW &&
      rejected.every((result) => result.status === 409),
    `넘친 요청이 모두 409 로 거절되지 않았다: ${rejected.map((result) => result.status).join(",")}`,
  );
  for (const result of rejected) {
    const code = (JSON.parse(result.body) as Failure).code;
    expect(
      code === "USER_BUSY",
      `거절 본문의 code 가 USER_BUSY 가 아니다: ${code}`,
    );
  }

  step(
    `한도 ${limit}: 거절된 요청은 그 대화에 아무것도 남기지 않고 다른 사용자의 요청은 받아들여진다`,
  );
  for (const [index, result] of results.entries()) {
    if (result.status === 200) continue;
    const left = await messageCount(
      context,
      context.tokens.aunt,
      auntConversations[index]!,
    );
    expect(left === 0, `거절된 요청의 대화에 메시지가 ${left} 개 남았다`);
  }
  expect(kid.status === 200, `다른 사용자의 요청이 거절됐다: ${kid.status}`);

  const concurrency = context.hermes.runConcurrency();
  const auntMax = concurrency.maxByProfile[aunt.profile] ?? 0;
  expect(
    auntMax === limit,
    `한 사용자의 동시 실행 수가 한도와 다르다: ${auntMax} !== ${limit}`,
  );

  step(`한도 ${limit}: 모두 끝난 뒤 하나를 더 보내면 받아들여진다`);
  await waitUntilIdle(context, context.tokens.aunt);
  const acceptedConversation =
    auntConversations[results.findIndex((result) => result.status === 200)]!;
  const after = await send(
    context,
    context.tokens.aunt,
    `부하 측정 ${limit}-뒤`,
    acceptedConversation,
  );
  expect(after.status === 200, `자리가 돌아오지 않았다: ${after.status}`);

  const acceptedMs = accepted
    .map((result) => result.elapsedMs)
    .sort((a, b) => a - b);
  const rejectedMaxMs = Math.max(...rejected.map((result) => result.elapsedMs));
  console.log(
    `   측정 한도=${limit} 보냄=${sent} 받아들여짐=${accepted.length} 거절=${rejected.length}` +
      ` 이모 동시 최댓값=${auntMax} 전체 동시 최댓값=${concurrency.maxTotal}` +
      ` 받아들여진 응답 ms 최소=${Math.round(acceptedMs[0]!)} 중앙값=${Math.round(percentile(acceptedMs, 0.5))}` +
      ` 최대=${Math.round(acceptedMs[acceptedMs.length - 1]!)} 거절 응답 ms 최대=${Math.round(rejectedMaxMs)}`,
  );
}

export const userExecutionLimitScenario: Scenario = {
  name: "사용자 동시 실행 한도 측정",

  async run(context) {
    const limits = measuredLimits();

    step("이모의 에이전트와 그 profile 을 찾고 아이가 쓸 에이전트를 만든다");
    const auntAgents = expectStatus(
      await call(context, "/agents", { token: context.tokens.aunt }),
      200,
      "이모의 에이전트 목록",
    ).json<AgentView[]>();
    expect(auntAgents.length >= 1, "이모의 에이전트가 없다");
    const auntAgent = auntAgents[0]!;
    const profile = expectStatus(
      await call(context, "/admin/agents", { token: context.tokens.dad }),
      200,
      "관리 목록",
    )
      .json<AdminAgentView[]>()
      .find((agent) => agent.code === auntAgent.code)?.hermesProfile;
    expect(profile !== undefined, "이모의 에이전트 profile 을 찾지 못했다");
    const kidAgent = expectStatus(
      await call(context, "/agents", {
        method: "POST",
        token: context.tokens.kid,
        body: { name: "부하 측정 도우미" },
      }),
      201,
      "아이의 에이전트 만들기",
    ).json<AgentView>();
    // 새 대화는 기본 비서로만 열린다(스펙 assistant-hub REQ4). 아이는 허용 목록 없이 들어와 기본 비서가 없다.
    await usePrimary(context, context.tokens.kid, kidAgent.code);

    const originalLimit = process.env[LIMIT_ENV];
    try {
      for (const limit of limits) {
        const override = limit === DEFAULT_LIMIT ? undefined : String(limit);
        if (process.env[LIMIT_ENV] !== override) {
          if (override === undefined) delete process.env[LIMIT_ENV];
          else process.env[LIMIT_ENV] = override;
          await context.restartControlPlane();
        }
        await measure(
          context,
          limit,
          { agentCode: auntAgent.code, profile: profile! },
          kidAgent.code,
        );
      }
    } finally {
      if (process.env[LIMIT_ENV] !== originalLimit) {
        if (originalLimit === undefined) delete process.env[LIMIT_ENV];
        else process.env[LIMIT_ENV] = originalLimit;
        await context.restartControlPlane();
      }
      // 기본 비서는 지울 수 없어 먼저 기본 비서를 없앤다.
      await clearPrimary(context, context.tokens.kid);
      await call(context, `/agents/${kidAgent.code}`, {
        method: "DELETE",
        token: context.tokens.kid,
      });
    }
  },
};
