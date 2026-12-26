import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import { expect, setSession, test } from "./fixtures.ts";
import { clearPrimary, usePrimary, resetRoom } from "./helpers.ts";
import { NO_TOOL_CALL_PROBE } from "../../../test/e2e/fake-hermes.ts";
import { CONTROL_PLANE_BASE_URL, JWT_SECRET, TEST_EMAIL } from "./settings.ts";

async function controlPlaneToken(email = TEST_EMAIL): Promise<string> {
  return new SignJWT({ name: "브라우저 테스트" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(email)
    .setIssuedAt()
    .setExpirationTime("2m")
    .sign(new TextEncoder().encode(JWT_SECRET));
}

/** 방금 만든 실행 중 가장 최근 것의 번호를 읽는다. */
async function lastExecutionId(
  page: import("../../node_modules/@playwright/test/index.js").Page,
  email = TEST_EMAIL,
): Promise<number> {
  const token = await controlPlaneToken(email);
  const response = await page.request.get(
    `${CONTROL_PLANE_BASE_URL}/api/v1/usage/executions?limit=1`,
    {
      headers: { Authorization: `Bearer ${token}` },
    },
  );
  expect(response.ok()).toBeTruthy();
  const [execution] = (await response.json()) as { id: number }[];
  return execution.id;
}

/**
 * 깊이 `depth` 짜리 가짜 트리를 만든다.
 *
 * <p>가짜 Hermes 로는 깊은 트리를 만들 수 없어 서버 응답을 가로채 만든다. 도구 이름은 화면에서 사람 말로
 * 바뀌므로, 긴 글자는 상세에 넣어 좁은 화면에서 가로로 미는지 본다. 상세를 줄에 그리는 도구는 검색과
 * 사진 보기뿐이라 검색 도구로 만든다.
 */
function deepTreeFixture(depth: number) {
  function node(level: number) {
    return {
      truncated: false,
      executionId: 900 + level,
      agentCode: `깊은-에이전트-${level}`,
      agentName: `아주 길고 긴 하위 에이전트 이름을 넣어 가로 폭을 시험하는 자리 ${level}`,
      status: "SUCCEEDED",
      provider: "openai-codex",
      model: "example-model",
      inputTokens: 10,
      cachedInputTokens: 4,
      outputTokens: 20,
      estimatedCostMicros: 1000,
      latencyMs: 500,
      startedAt: new Date().toISOString(),
      reasoningEffort: "medium",
      reasoningEffortSource: "PROFILE_DEFAULT",
      modelTier: "BALANCED",
      requestReceivedAt: "2026-10-01T00:00:00.000Z",
      submittedAt: "2026-10-01T00:00:00.100Z",
      firstDeltaAt: "2026-10-01T00:00:00.300Z",
      finishedAt: "2026-10-01T00:00:01.000Z",
      events: [
        {
          sequence: 1,
          eventType: "TOOL_STARTED",
          toolName: "web_search",
          subagentName: null,
          durationMs: null,
          detail: `매우-길게-적은-도구-상세-가로로-넘치는지-확인하는-자리-${level}`,
          occurredAt: new Date().toISOString(),
        },
        {
          sequence: 2,
          eventType: "TOOL_COMPLETED",
          toolName: "web_search",
          subagentName: null,
          durationMs: 1234,
          detail: `매우-길게-적은-도구-상세-가로로-넘치는지-확인하는-자리-${level} 아주 길고 긴 상세 설명 문자열을 넣어서 좁은 화면에서도 가로로 넘치지 않는지 시험한다`,
          occurredAt: new Date().toISOString(),
        },
      ],
      children: level + 1 < depth ? [node(level + 1)] : [],
    };
  }
  return { root: node(0), truncated: false };
}

/**
 * 자식 노드가 있는 실행에 `SUBAGENT_STARTED` 사건도 함께 담은 트리다.
 *
 * <p>자식은 Memory 제안 실행처럼 하위 에이전트와 무관하게 달릴 수 있다. 그런 자식이 있어도
 * `SUBAGENT_STARTED` 줄이 사라지면 안 된다는 것을 이 트리로 확인한다.
 */
function treeWithChildAndSubagentFixture(
  usageStatus: "WAITING" | "RECORDED" | "UNCONFIRMED" | null = null,
  /** 이름 없는 도우미는 Control Plane 이 이름 칸을 Hermes 의 id 로 채운다. */
  subagentName: string | null = null,
) {
  return {
    truncated: false,
    root: {
      truncated: false,
      executionId: 950,
      agentCode: "부모-에이전트",
      agentName: "부모 에이전트",
      status: "SUCCEEDED",
      model: "example-model",
      inputTokens: 10,
      outputTokens: 20,
      estimatedCostMicros: 1000,
      latencyMs: 500,
      startedAt: new Date().toISOString(),
      events: [
        {
          sequence: 1,
          eventType: "SUBAGENT_STARTED",
          toolName: null,
          subagentName,
          durationMs: null,
          detail: "하위 에이전트가 찾기 시작했다",
          occurredAt: new Date().toISOString(),
          subagentUsageStatus: usageStatus,
        },
        {
          sequence: 2,
          eventType: "SUBAGENT_COMPLETED",
          toolName: null,
          subagentName,
          durationMs: null,
          detail: "하위 에이전트가 찾기를 마쳤다",
          occurredAt: new Date().toISOString(),
        },
      ],
      children: [
        {
          truncated: false,
          executionId: 951,
          agentCode: "자식-에이전트",
          agentName: "Memory 제안 실행",
          status: "SUCCEEDED",
          model: "example-model",
          inputTokens: 5,
          outputTokens: 5,
          estimatedCostMicros: 500,
          latencyMs: 200,
          startedAt: new Date().toISOString(),
          events: [],
          children: [],
        },
      ],
    },
  };
}

/**
 * 노드 하나짜리 트리다. `treeTruncated` 와 `nodeTruncated` 를 따로 받아
 * 트리 전체가 잘린 것과 그 노드 아래가 잘린 것을 가르는 화면 판정을 확인하는 데 쓴다.
 */
function singleNodeTreeFixture({
  treeTruncated,
  nodeTruncated,
}: {
  treeTruncated: boolean;
  nodeTruncated: boolean;
}) {
  return {
    truncated: treeTruncated,
    root: {
      truncated: nodeTruncated,
      executionId: 970,
      agentCode: "단일-에이전트",
      agentName: "단일 에이전트",
      status: "SUCCEEDED",
      model: "example-model",
      inputTokens: 10,
      outputTokens: 20,
      estimatedCostMicros: 1000,
      latencyMs: 500,
      startedAt: new Date().toISOString(),
      events: [
        {
          sequence: 1,
          eventType: "TOOL_STARTED",
          toolName: "fake-tool",
          subagentName: null,
          durationMs: null,
          detail: "시작",
          occurredAt: new Date().toISOString(),
        },
        {
          sequence: 2,
          eventType: "TOOL_COMPLETED",
          toolName: "fake-tool",
          subagentName: null,
          durationMs: 100,
          detail: null,
          occurredAt: new Date().toISOString(),
        },
      ],
      children: [],
    },
  };
}

const RAW_COMMAND = "ls-원본-명령";
const RAW_RESULT =
  '{"output":"terminal-raw-result-아주-길게-적어-좁은-화면에서-가로로-넘치는지-확인하는-자리-0123456789-0123456789-0123456789"}';

/** `terminal` 도구를 쓴 실행 하나짜리 트리다. 명령과 결과는 사람 말이 아니라 줄에 그리지 않는 원본이다. */
function terminalTreeFixture() {
  const event = (sequence: number, eventType: string, detail: string) => ({
    sequence,
    eventType,
    toolName: "terminal",
    subagentName: null,
    hermesSessionId: null,
    detail,
    model: null,
    inputTokens: null,
    outputTokens: null,
    durationMs: eventType === "TOOL_COMPLETED" ? 2_100 : null,
    failed: eventType === "TOOL_COMPLETED" ? false : null,
    occurredAt: new Date().toISOString(),
  });
  return {
    truncated: false,
    root: {
      truncated: false,
      executionId: 980,
      agentCode: "terminal-agent-code",
      agentName: "명령 비서",
      status: "SUCCEEDED",
      model: "example-model",
      inputTokens: 10,
      outputTokens: 20,
      estimatedCostMicros: 1000,
      latencyMs: 2_500,
      startedAt: new Date().toISOString(),
      children: [],
      events: [
        event(1, "TOOL_STARTED", RAW_COMMAND),
        event(2, "TOOL_COMPLETED", RAW_RESULT),
      ],
    },
  };
}

/**
 * 실행 번호마다 정한 트리를 돌려준다. 적지 않은 번호는 실제 서버가 답한다. 주소의 번호로 조건을 고르므로 한 테스트에서 여러 조건을 차례로 연다.
 */
async function serveTrees(
  page: import("../../node_modules/@playwright/test/index.js").Page,
  trees: Record<number, unknown>,
) {
  await page.route("**/api/usage/executions/*/tree", (route) => {
    const id = Number(
      new URL(route.request().url()).pathname.split("/").at(-2),
    );
    return id in trees ? route.fulfill({ json: trees[id] }) : route.fallback();
  });
}

/** 화면이 가로로 넘친 폭이다. 0 이하면 넘치지 않는다. */
async function overflowWidth(
  page: import("../../node_modules/@playwright/test/index.js").Page,
) {
  return page.evaluate(
    () =>
      document.documentElement.scrollWidth -
      document.documentElement.clientWidth,
  );
}

/** 실은 문맥 셋을 담은 트리다. 셋째는 화면이 모르는 출처다. */
function contextSourcesFixture() {
  const tree = deepTreeFixture(1);
  return {
    ...tree,
    root: {
      ...tree.root,
      contextSources: [
        {
          source: "MEMORY_ALWAYS",
          ref: "memory:9101",
          bodyMode: "INLINE",
          freshness: "FRESH",
        },
        {
          source: "MEMORY_INDEX",
          ref: "memory:9102",
          bodyMode: "TITLE_ONLY",
          freshness: "STALE",
        },
        {
          source: "SOMETHING_NEW",
          ref: "memory:9103",
          bodyMode: "OMITTED",
          freshness: "UNKNOWN",
        },
      ],
    },
  };
}

test("관리자는 도우미 줄에서 이름과 목표, 사용량 확인 상태를 보고 자식 노드가 있어도 그 줄이 사라지지 않는다", async ({
  page,
}) => {
  await serveTrees(page, {
    950: treeWithChildAndSubagentFixture(),
    951: treeWithChildAndSubagentFixture("WAITING"),
    952: treeWithChildAndSubagentFixture("UNCONFIRMED"),
    953: treeWithChildAndSubagentFixture(null, "sa-950"),
  });
  const eventRows = page.getByTestId("execution-event-row");

  await test.step("자식 노드가 있어도 도우미 줄이 남는다", async () => {
    await page.goto("/admin/executions/950");
    const tree = page.getByTestId("execution-tree");
    await expect(tree).toBeVisible();
    await expect(tree.locator("[data-testid=execution-node]")).toHaveCount(2);
    await expect(tree.getByText("도우미: ", { exact: false })).toHaveCount(1);
  });

  await test.step("사용량을 확인하는 중이면 실패로 보이지 않는다", async () => {
    await page.goto("/admin/executions/951");
    await expect(eventRows.filter({ hasText: "수치 확인 중" })).toHaveCount(1);
    await expect(page.getByText("실패", { exact: true })).toHaveCount(0);
  });

  await test.step("사용량을 확인하지 못했으면 미확인으로 보인다", async () => {
    await page.goto("/admin/executions/952");
    await expect(eventRows.filter({ hasText: "사용량 미확인" })).toHaveCount(1);
  });

  await test.step("id 로 채워진 이름과 목표를 함께 본다", async () => {
    await page.goto("/admin/executions/953");
    await expect(eventRows).toHaveText(
      "도우미: sa-950 · 하위 에이전트가 찾기 시작했다",
    );
  });
});

/** 「모델 → 도구 → 같은 초에 만든 두 도우미의 모델 → 모델」 차례로 돌고, 맡긴 자식 실행이 모델을 한 번 부른 트리다. */
function modelCallsFixture() {
  const at = (second: number) =>
    new Date(Date.UTC(2026, 0, 1, 0, 0, second)).toISOString();
  const call = (endedAt: string, durationMs: number, sessionId?: string) => ({
    sessionId: sessionId ?? "fos-root",
    child: sessionId !== undefined,
    subagentName: null,
    endedAt,
    durationMs,
    inputTokens: 12345,
    cacheReadTokens: sessionId === undefined ? 10000 : null,
    outputTokens: 678,
  });
  const tool = (sequence: number, second: number, durationMs?: number) => ({
    sequence,
    eventType: durationMs === undefined ? "TOOL_STARTED" : "TOOL_COMPLETED",
    toolName: "web_search",
    durationMs: durationMs ?? null,
    detail: null,
    occurredAt: at(second),
  });
  const node = {
    truncated: false,
    executionId: 955,
    agentName: "부모 비서",
    status: "SUCCEEDED",
    model: "example-model",
    inputTokens: 10,
    outputTokens: 20,
    latencyMs: 500,
    startedAt: at(0),
    modelCalls: [
      call(at(2), 2000),
      call(at(6), 1000, "20260101_000004_6c460e"),
      call(at(7), 3000, "20260101_000004_a91b2f"),
      call(at(9), 4000),
    ],
    modelCallsMissing: true,
    events: [
      tool(1, 3),
      tool(2, 4, 1200),
      { ...tool(3, 5, 0), durationMs: null },
    ],
  };
  const child = {
    ...node,
    executionId: 956,
    agentName: "맡은 비서",
    modelCalls: [],
    modelCallsMissing: false,
    events: [],
    children: [],
  };
  return { truncated: false, root: { ...node, children: [child] } };
}

test("관리자 실행 상세는 모델 호출을 도구 줄 사이에 시각 순서로 끼우고 노드마다 요약과 빠진 기록을 보인다 @both", async ({
  page,
}) => {
  await serveTrees(page, { 955: modelCallsFixture() });
  await page.goto("/admin/executions/955");

  const root = page.getByTestId("execution-node").first();
  await expect(
    root.locator(
      '[data-testid="execution-model-call"], [data-testid="execution-event-row"]',
    ),
  ).toHaveText([
    "모델 응답 · 2.0초 · 입력 12,345 · 캐시 10,000 · 출력 678",
    /1\.2초/,
    /모름/,
    "도우미 …4_6c460e · 모델 응답 · 1.0초 · 입력 12,345 · 캐시 미보고 · 출력 678",
    "도우미 …4_a91b2f · 모델 응답 · 3.0초 · 입력 12,345 · 캐시 미보고 · 출력 678",
    "모델 응답 · 4.0초 · 입력 12,345 · 캐시 10,000 · 출력 678",
  ]);
  // 기록이 없는 자식 노드는 부모의 요약에 더해지지 않고 없다는 한 줄만 보인다.
  await expect(page.getByTestId("execution-node-model-calls")).toHaveText([
    "모델 호출 4번 · 모델 시간 합 10.0초 · 도구 시간 합 1.2초 (모름 1개 제외) · 가장 느린 호출 4.0초",
    "모델 호출 기록이 없어요",
  ]);
  await expect(page.getByTestId("execution-node-calls-missing")).toHaveCount(1);
  expect(await overflowWidth(page)).toBeLessThanOrEqual(0);
});

test("관리자 실행 상세는 모델과 단계, 실은 문맥, 잘린 기록 안내를 보이고 품질 실행은 평가 실행 조회로 그린다", async ({
  page,
}) => {
  await serveTrees(page, {
    900: deepTreeFixture(1),
    901: contextSourcesFixture(),
    970: singleNodeTreeFixture({ treeTruncated: true, nodeTruncated: false }),
    971: singleNodeTreeFixture({ treeTruncated: true, nodeTruncated: true }),
  });

  await test.step("실제 모델, 단계, 기본 강도와 기록된 시각이 보인다", async () => {
    await page.goto("/admin/executions/900");

    await expect(
      page.getByText("ChatGPT 구독 · example-model", { exact: true }),
    ).toBeVisible();
    await expect(page.getByText("openai-codex")).toHaveCount(0);
    await expect(page.getByText("균형", { exact: true })).toBeVisible();
    await expect(
      page.getByText("기본값 medium", { exact: true }),
    ).toBeVisible();
    await expect(page.getByTestId("execution-timing")).toContainText(
      "요청 수신",
    );
    await expect(
      page.getByTestId("execution-node-runtime").first(),
    ).toContainText("균형");
  });

  await test.step("실은 문맥의 출처와 본문 상태가 보인다", async () => {
    await page.goto("/admin/executions/901");

    const sources = page.getByTestId("execution-context-sources");
    await expect(sources).toBeVisible();
    const rows = sources.getByRole("listitem");
    await expect(rows).toHaveCount(3);
    await expect(rows.nth(0)).toHaveText(/기억\(항상\)\s*memory:9101\s*본문$/);
    await expect(rows.nth(1)).toContainText("기억(제목만)");
    await expect(rows.nth(1)).toContainText("제목만");
    await expect(rows.nth(1)).toContainText("오래됨");
    // 모르는 출처 이름은 원문 그대로 그린다.
    await expect(rows.nth(2)).toContainText("SOMETHING_NEW");
    await expect(rows.nth(2)).toContainText("자리가 없어 뺐어요");
    await expect(rows.nth(2)).toContainText("시각 모름");
  });

  await test.step("트리가 위쪽에서 잘렸으면 루트 위에 안내가 보인다", async () => {
    await page.goto("/admin/executions/970");

    await expect(page.getByTestId("execution-tree-truncated-above")).toHaveText(
      "위쪽 기록이 없어 이곳이 첫 실행이 아닐 수 있어요",
    );
    await expect(page.getByText("이전 실행은 표시되지 않아요")).toHaveCount(0);
  });

  // 위쪽 안내를 언제나 그리는 잘못을 막는 짝이다.
  await test.step("노드 아래가 잘린 것이면 같은 말을 두 번 하지 않는다", async () => {
    await page.goto("/admin/executions/971");

    await expect(
      page.getByTestId("execution-tree-truncated-above"),
    ).toHaveCount(0);
    await expect(page.getByText("이전 실행은 표시되지 않아요")).toHaveCount(1);
  });

  await test.step("품질 실행 상세는 평가 실행 조회로 트리를 그린다", async () => {
    await page.route("**/api/admin/quality/executions/980/tree", (route) =>
      route.fulfill({ json: terminalTreeFixture() }),
    );
    const treeResponse = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname ===
        "/api/admin/quality/executions/980/tree",
    );
    await page.goto("/admin/quality/executions/980");
    expect((await treeResponse).ok()).toBeTruthy();
    await expect(
      page.getByRole("heading", { name: "명령 비서" }),
    ).toBeVisible();
    await expect(page.getByTestId("execution-tree")).toBeVisible();
  });

  await test.step("품질 실행 상세의 뒤로 가기와 골라진 탭은 실행을 연 탭이다", async () => {
    for (const [path, tab, back] of [
      ["/admin/quality/executions/980", "실행 기록", "/admin/quality/runs"],
      [
        "/admin/quality/deploy-checks/executions/980",
        "배포 뒤 확인",
        "/admin/quality/deploy-checks",
      ],
    ] as const) {
      await page.goto(path);
      await expect(page.getByTestId("execution-tree")).toBeVisible();
      await expect(page.locator('[data-slot="page-back"]')).toHaveText(tab);
      await expect(page.locator('[data-slot="page-back"]')).toHaveAttribute(
        "href",
        back,
      );
      await expect(
        page.locator(`a[aria-current="page"][href="${back}"]`),
      ).toHaveText(tab);
    }
  });
});

test("실제로 돈 실행의 상세에 도구와 도우미 사건이 한 줄씩 보이고, 사건이 없거나 붐벼서 실패한 실행은 그 안내가 보인다", async ({
  page,
  hermes,
}) => {
  await test.step("이어 받는 경로의 도구 사건 둘과 도우미 사건이 각각 한 줄이다", async () => {
    const response = await page.request.post("/api/chat/stream", {
      data: { text: "실행 트리 검사", agentCode: "browser" },
    });
    expect(response.ok()).toBeTruthy();
    const id = await lastExecutionId(page);

    await page.goto(`/admin/executions/${id}`);
    const tree = page.getByTestId("execution-tree");
    await expect(tree).toBeVisible();
    await expect(tree.locator('[data-tool="fake-tool"]')).toHaveCount(1);
    await expect(tree.locator('[data-tool="fake-reader"]')).toHaveCount(1);
    await expect(tree.locator('[data-tool="fake-tool"]')).toContainText(
      "도구를 썼어요",
    );
    await expect(tree.locator('[data-tool="fake-reader"]')).toContainText(
      "도구를 썼어요",
    );
    await expect(tree.getByText("도구: ", { exact: false })).toHaveCount(0);
    await expect(tree.getByText("도우미: ", { exact: false })).toHaveCount(1);
    await expect(tree.getByText("끝나지 않음")).toHaveCount(0);
  });

  await test.step("한 번에 받는 경로도 도구 사건이 각각 한 줄이다", async () => {
    const response = await page.request.post("/api/chat", {
      data: { text: "실행 트리 검사", agentCode: "browser" },
    });
    expect(response.ok()).toBeTruthy();
    const id = await lastExecutionId(page);

    await page.goto(`/admin/executions/${id}`);
    const tree = page.getByTestId("execution-tree");
    await expect(tree).toBeVisible();
    await expect(tree.locator('[data-tool="fake-tool"]')).toHaveCount(1);
    await expect(tree.locator('[data-tool="fake-reader"]')).toHaveCount(1);
  });

  await test.step("사건이 없으면 기록된 작업이 없다고 보이고 요약은 그대로다", async () => {
    const response = await page.request.post("/api/chat", {
      data: { text: NO_TOOL_CALL_PROBE, agentCode: "browser" },
    });
    expect(response.ok()).toBeTruthy();
    const id = await lastExecutionId(page);

    await page.goto(`/admin/executions/${id}`);
    await expect(
      page.getByText("기록된 작업이 없어요", { exact: true }),
    ).toBeVisible();
    await expect(page.getByText("성공", { exact: true })).toBeVisible();
  });

  await test.step("붐벼서 실패하면 안내 문구와 오류 코드를 함께 본다", async () => {
    await hermes.busy();
    try {
      const response = await page.request.post("/api/chat", {
        data: { text: "실행 트리 붐빔 검사", agentCode: "browser" },
      });
      expect(response.status()).toBe(429);
    } finally {
      await hermes.clearBusy();
    }
    const id = await lastExecutionId(page);

    await page.goto(`/admin/executions/${id}`);
    const row = page.getByTestId("execution-event-row");
    await expect(row).toHaveText(
      "실행 실패: 지금 요청이 많아요. 잠시 뒤 다시 보내 주세요. (HERMES_BUSY)",
    );
    // 머리 요약의 내부 값도 그대로 보인다.
    await expect(page.getByText("입력 토큰", { exact: true })).toBeVisible();
    await expect(page.getByText("환산 금액", { exact: true })).toBeVisible();
  });
});

test("관리자 실행 상세는 깊은 트리와 펼친 원본에서도 가로로 넘치지 않고, 원본은 원본 보기를 눌러야 보인다 @both", async ({
  page,
}) => {
  await serveTrees(page, {
    900: deepTreeFixture(5),
    980: terminalTreeFixture(),
  });

  await test.step("깊이 다섯인 트리가 가로로 넘치지 않는다", async () => {
    await page.goto("/admin/executions/900");
    await expect(page.getByTestId("execution-node")).toHaveCount(5);
    expect(await overflowWidth(page)).toBeLessThanOrEqual(0);
  });

  await test.step("도구 결과의 원본은 눌러야 보인다", async () => {
    await page.goto("/admin/executions/980");

    const terminal = page
      .getByTestId("execution-tree")
      .locator('[data-tool="terminal"]');
    await expect(terminal).toContainText("작업을 했어요");
    await expect(terminal.getByText(RAW_RESULT)).toBeHidden();
    await expect(terminal.getByText(RAW_COMMAND)).toHaveCount(0);

    const raw = terminal.getByTestId("activity-raw");
    await expect(raw).toHaveCount(1);
    await raw.getByText("원본 보기").click();
    await expect(terminal.getByText(RAW_RESULT)).toBeVisible();
    await expect(raw).toContainText("terminal");
    // 펼친 원본이 좁은 폭에서도 화면을 가로로 밀지 않는다.
    expect(await overflowWidth(page)).toBeLessThanOrEqual(0);
  });
});

/**
 * `MEMBER` 역할 사용자의 실행 상세에는 오류 코드, 모델, 토큰, 금액, 도구 결과의 원본이 없어야 한다.
 *
 * <p>씨 뿌린 에이전트는 관리자 소유의 비공개라, 전용 사용자로 로그인해 자기 에이전트를 만들고 그것으로 실행을 만든다.
 * mobile 과 desktop 이 같은 Control Plane 을 쓰므로 project 마다 다른 사용자다. 만든 에이전트는 검사가 끝나면 지운다.
 */
test.describe("MEMBER 역할 사용자의 실행 상세", () => {
  const AGENT_NAME = "심부름 비서";

  function memberOf(projectName: string) {
    return {
      email: `tree-member-${projectName}@example.com`,
      name: "실행 상세 보는 사용자",
    };
  }

  async function createAgent(
    page: import("../../node_modules/@playwright/test/index.js").Page,
  ): Promise<string> {
    const created = await page.request.post("/api/agents", {
      data: { name: AGENT_NAME },
    });
    expect(
      created.status(),
      `에이전트를 만들지 못했다: ${created.status()}`,
    ).toBe(201);
    const code = ((await created.json()) as { code: string }).code;
    // 새 대화는 기본 비서로만 열린다(스펙 assistant-hub REQ4). 이 사용자는 허용 목록 없이 들어와 만든 에이전트를 기본 비서로 둔다.
    const me = (await (await page.request.get("/api/me")).json()) as {
      email: string;
    };
    await usePrimary(me.email, code);
    return code;
  }

  test.beforeEach(async ({ context, page }, testInfo) => {
    await setSession(context, memberOf(testInfo.project.name));
    expect((await page.request.get("/api/me")).ok()).toBeTruthy();
    // 검사마다 지운 에이전트의 기본 대화를 이어 쓰지 않게 새 기본 대화로 시작한다.
    await resetRoom(memberOf(testInfo.project.name).email);
  });

  test.afterEach(async ({ context, page }, testInfo) => {
    await setSession(context, memberOf(testInfo.project.name));
    // 기본 비서는 지울 수 없어 먼저 없앤다.
    await clearPrimary(memberOf(testInfo.project.name).email);
    const response = await page.request.get("/api/agents");
    const mine = (
      (await response.json()) as { code: string; ownedByMe: boolean }[]
    ).filter((agent) => agent.ownedByMe);
    for (const agent of mine) {
      const deleted = await page.request.delete(`/api/agents/${agent.code}`);
      expect(
        deleted.status(),
        `검사가 만든 에이전트 ${agent.code} 를 지우지 못했다`,
      ).toBe(204);
    }
  });

  test("오류 코드, 모델, 토큰, 금액, 실은 문맥, 도우미 id, 도구 결과의 원본이 어디에도 없다 @both", async ({
    page,
    hermes,
  }, testInfo) => {
    const agentCode = await createAgent(page);
    await test.step("붐벼서 실패한 실행은 안내 문구만 보인다", async () => {
      await hermes.busy();
      try {
        const response = await page.request.post("/api/chat", {
          data: { text: "붐빔 상세 검사", agentCode },
        });
        expect(response.status()).toBe(429);
      } finally {
        await hermes.clearBusy();
      }
      const id = await lastExecutionId(
        page,
        memberOf(testInfo.project.name).email,
      );

      await page.goto(`/executions/${id}`);
      await expect(page.getByTestId("execution-event-row")).toHaveText(
        "실행 실패: 지금 요청이 많아요. 잠시 뒤 다시 보내 주세요.",
      );
      const main = page.getByRole("main");
      await expect(main).not.toContainText("HERMES_BUSY");
      // 제목과 머리 요약에는 에이전트 이름, 상태, 고른 단계, 걸린 시간만 남는다.
      await expect(page.getByRole("heading", { level: 1 })).toHaveText(
        AGENT_NAME,
      );
      await expect(main).not.toContainText(agentCode);
      await expect(main.locator("dt")).toHaveText([
        "에이전트",
        "상태",
        "단계",
        "걸린 시간",
      ]);
      // 걸린 시간은 밀리초로 보이지 않는다.
      await expect(main.locator("dl")).not.toContainText("ms");
    });

    await test.step("자기 실행에 도구 결과의 원본을 펼치는 자리가 없다", async () => {
      const sent = await page.request.post("/api/chat/stream", {
        data: { text: "원본 가림 검사", agentCode },
      });
      expect(sent.ok(), `대화를 보내지 못했다: ${sent.status()}`).toBeTruthy();
      await sent.text();
      const id = await lastExecutionId(
        page,
        memberOf(testInfo.project.name).email,
      );

      await page.goto(`/executions/${id}`);
      const tree = page.getByTestId("execution-tree");
      await expect(tree.locator('[data-tool="fake-tool"]')).toContainText(
        "도구를 썼어요",
      );
      await expect(page.getByTestId("activity-raw")).toHaveCount(0);
    });

    // 실제 실행을 다 본 뒤에 정한 트리를 돌려준다. 앞에 두면 실제 실행 번호와 겹칠 수 있다.
    await serveTrees(page, {
      901: contextSourcesFixture(),
      953: treeWithChildAndSubagentFixture(null, "sa-950"),
      980: terminalTreeFixture(),
    });

    await test.step("원본과 모델이 응답에 와도 그리지 않는다", async () => {
      await page.goto("/executions/980");

      const terminal = page
        .getByTestId("execution-tree")
        .locator('[data-tool="terminal"]');
      await expect(terminal).toContainText("작업을 했어요");
      await expect(page.getByTestId("activity-raw")).toHaveCount(0);
      await expect(page.getByText(RAW_RESULT)).toHaveCount(0);
      // 에이전트 코드와 모델은 응답에 있어도 그리지 않는다.
      await expect(page.getByRole("main")).not.toContainText(
        "terminal-agent-code",
      );
      await expect(page.getByRole("main")).not.toContainText("example-model");
      // 트리가 준 걸린 시간 2.5초는 초 단위로만 보인다.
      await expect(page.getByRole("main").locator("dl")).not.toContainText(
        "ms",
      );
      await expect(page.getByRole("main").locator("dl dd").last()).toHaveText(
        "2초",
      );
    });

    await test.step("단계와 걸린 시간만 본다", async () => {
      await page.goto("/executions/901");

      await expect(page.getByText("균형", { exact: true })).toBeVisible();
      // 관리자가 아니면 걸린 시간을 초 단위로만 본다. 1초가 안 되면 「1초 미만」 이다.
      await expect(page.getByText("1초 미만", { exact: true })).toBeVisible();
      await expect(page.getByText("500ms", { exact: false })).toHaveCount(0);
      await expect(
        page.getByText("ChatGPT 구독 · example-model", { exact: true }),
      ).toHaveCount(0);
      await expect(
        page.getByText("기본값 medium", { exact: true }),
      ).toHaveCount(0);
      await expect(page.getByText("입력 토큰", { exact: true })).toHaveCount(0);
      await expect(page.getByText("환산 금액", { exact: true })).toHaveCount(0);
      await expect(page.getByTestId("execution-timing")).toHaveCount(0);
      await expect(page.getByTestId("execution-node-runtime")).toHaveCount(0);
      await expect(page.getByTestId("execution-node-tokens")).toHaveCount(0);
      // 응답에 실은 문맥이 있어도 그리지 않는다.
      await expect(page.getByTestId("execution-context-sources")).toHaveCount(
        0,
      );
      await expect(page.getByText("memory:9101")).toHaveCount(0);
    });

    await test.step("도우미 줄에서 목표만 보고 id 는 보지 않는다", async () => {
      await page.goto("/executions/953");
      const row = page.getByTestId("execution-event-row");
      await expect(row).toHaveText("도우미: 하위 에이전트가 찾기 시작했다");
      await expect(page.getByRole("main")).not.toContainText("sa-");
    });
  });
});
