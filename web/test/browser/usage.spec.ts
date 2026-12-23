// 코드 규칙: rule-61. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import type { Page } from "../../node_modules/@playwright/test/index.js";
import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import { expect, setSession, test } from "./fixtures.ts";
import {
  clearPrimary,
  filledTierProvider,
  isolatedUser,
  readGroupModelTiers,
  saveGroupModelTiers,
  usePrimary,
  resetRoom,
} from "./helpers.ts";
import { CONTROL_PLANE_BASE_URL, JWT_SECRET, TEST_EMAIL } from "./settings.ts";

async function controlPlaneToken(): Promise<string> {
  return new SignJWT({ name: "브라우저 테스트" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(TEST_EMAIL)
    .setIssuedAt()
    .setExpirationTime("2m")
    .sign(new TextEncoder().encode(JWT_SECRET));
}

test("관리자 사용량 요약에 먼저 알리기 지표 절이 보인다", async ({ page }) => {
  await page.goto("/admin/usage");
  await expect(
    page.getByRole("heading", { name: "먼저 알리기" }),
  ).toBeVisible();
});

test("화면 폭에 맞춰 실행 기록을 카드나 표로 보인다 @both", async ({
  page,
}, testInfo) => {
  const response = await page.request.post("/api/chat", {
    data: { text: "사용량 화면 검사", agentCode: "browser" },
  });
  expect(response.ok()).toBeTruthy();
  await page.goto("/admin/usage?tab=executions");

  const cards = page.getByTestId("execution-cards");
  const table = page.getByTestId("execution-table");
  if (testInfo.project.name === "mobile") {
    await expect(cards).toBeVisible();
    await expect(table).toBeHidden();
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(390);
  } else {
    await expect(table).toBeVisible();
    await expect(cards).toBeHidden();
  }
  // 관리자는 provider id 원문 대신 표시 이름을 본다.
  const list = testInfo.project.name === "mobile" ? cards : table;
  await expect(list).toContainText("ChatGPT 구독");
  await expect(list).not.toContainText("openai-codex");
});

test("이번 달 합계와 가격을 찾지 못한 실행을 구분한다 @both", async ({
  page,
}, testInfo) => {
  const response = await page.request.post("/api/chat", {
    data: { text: "가격 없음 검사", agentCode: "browser" },
  });
  expect(response.ok()).toBeTruthy();
  const freeResponse = await page.request.post("/api/chat", {
    data: { text: "무료 모델 검사", agentCode: "browser" },
  });
  expect(freeResponse.ok()).toBeTruthy();
  await page.goto("/admin/usage");

  await expect(
    page.getByText("API 가격으로 계산한 금액", { exact: true }),
  ).toBeVisible();
  await expect(
    page.getByText("가격을 찾지 못한 실행", { exact: true }),
  ).toBeVisible();
  await page.goto("/admin/usage?tab=executions");
  const records = page.getByTestId(
    testInfo.project.name === "mobile" ? "execution-cards" : "execution-table",
  );
  await expect(records.getByText("가격 없음").first()).toBeVisible();
  await expect(records.getByText("0.0000 USD").first()).toBeVisible();
});

test("사건을 읽지 못해도 답은 남고 사용량에 관측 누락을 자식 수와 별도로 보인다", async ({
  page,
}) => {
  const token = await controlPlaneToken();
  const observationGaps = async (): Promise<number> => {
    const cost = await page.request.get(
      `${CONTROL_PLANE_BASE_URL}/api/v1/usage/monthly-cost`,
      {
        headers: { Authorization: `Bearer ${token}` },
      },
    );
    expect(cost.ok()).toBeTruthy();
    return ((await cost.json()) as { observationIncompleteExecutions: number })
      .observationIncompleteExecutions;
  };
  const gapsBefore = await observationGaps();
  const response = await page.request.post("/api/chat", {
    data: { text: "사건 스트림 실패 검사", agentCode: "browser" },
  });
  expect(response.ok()).toBeTruthy();
  const turn = (await response.json()) as { assistantText: string };
  expect(turn.assistantText).toContain("사건 스트림 실패 검사");
  expect(await observationGaps()).toBe(gapsBefore + 1);

  await page.goto("/admin/usage");

  await expect(page.getByText(/관측 범위 미확인/)).toBeVisible();
  await expect(
    page.getByText(/도우미 수와 빠진 금액은 알 수 없어요/),
  ).toBeVisible();
  await expect(
    page.getByText("관측된 도우미가 없어요.", { exact: true }),
  ).toHaveCount(0);
});

test("금액을 확인하지 못한 도우미 수를 요약에 보인다", async ({ page }) => {
  test.setTimeout(60_000);
  const response = await page.request.post("/api/chat/stream", {
    data: { text: "자식 완료 사건 없음 검사", agentCode: "browser" },
  });
  expect(response.ok()).toBeTruthy();
  // 부모가 끝나면 자식은 금액을 확인하기 전까지 세어진다. 재조회가 끝나기 전에도 건수에는 들어 있다.
  await expect(async () => {
    await page.goto("/admin/usage");
    await expect(
      page.getByText("금액을 확인하지 못한 도우미", { exact: true }),
    ).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 30_000 });
});

test("돌고 있는 실행은 시간과 금액 없이 보이고 완료 뒤에 끝난다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await hermes.holdNextRun();
  const chat = page.request.post("/api/chat", {
    data: { text: "진행 중 실행 검사", agentCode: "browser" },
  });
  try {
    await hermes.waitForHeldRun();

    await page.goto("/admin/usage?tab=executions");
    const records = page.getByTestId(
      testInfo.project.name === "mobile"
        ? "execution-cards"
        : "execution-table",
    );
    const running = records.getByText("실행 중", { exact: true });
    await expect(running).toBeVisible();
    const container =
      testInfo.project.name === "mobile"
        ? running.locator("xpath=ancestor::article")
        : running.locator("xpath=ancestor::tr");
    await expect(container.getByTestId("execution-duration")).toHaveText("");
    await expect(container.getByTestId("execution-cost")).toHaveText("");
  } finally {
    await hermes.releaseHeldRun();
  }
  expect((await chat).ok()).toBeTruthy();
});

test("고아 실행은 중간에 끊겼다고 보인다 @both", async ({ page }, testInfo) => {
  const response = await page.request.post("/api/chat", {
    data: { text: "고아 실행 검사", agentCode: "browser" },
  });
  expect(response.ok()).toBeTruthy();
  const orphan = await page.request.post(
    `${CONTROL_PLANE_BASE_URL}/api/v1/test-support/usage/last-execution/orphaned`,
    { headers: { Authorization: `Bearer ${await controlPlaneToken()}` } },
  );
  expect(orphan.ok()).toBeTruthy();
  await page.goto("/admin/usage?tab=executions");

  const records = page.getByTestId(
    testInfo.project.name === "mobile" ? "execution-cards" : "execution-table",
  );
  await expect(
    records.getByText("중간에 중단됨", { exact: true }).first(),
  ).toBeVisible();
});

for (const [tab, emptyText] of [
  ["executions", "아직 실행 기록이 없어요"],
  ["skills", "아직 부른 스킬이 없어요."],
]) {
  test(`관리자 ${tab} 탭에 기록이 없으면 빈 상태를 보인다`, async ({
    context,
    page,
  }, testInfo) => {
    const user = isolatedUser(testInfo, `empty-usage-${tab}`);
    const created = await page.request.post(
      `${CONTROL_PLANE_BASE_URL}/api/v1/test-support/usage/admin-user`,
      {
        headers: { Authorization: `Bearer ${await controlPlaneToken()}` },
        data: { email: user.email, displayName: user.name },
      },
    );
    expect(created.ok()).toBeTruthy();
    await setSession(context, user);
    await page.goto(`/admin/usage?tab=${tab}`);
    await expect(page.getByText(emptyText, { exact: true })).toBeVisible();
  });
}

test("막힌 모델로 실행하면 모델을 쓸 수 없다는 응답을 받는다 @both", async ({
  page,
  context,
  hermes,
  isolatedMember,
}) => {
  // 칸을 고르면 그 사용자의 기본 칸도 바뀐다. 관리자 세션의 기본 칸을 남기지 않도록 따로 만든 사용자로 고른다.
  const blockedProvider = await filledTierProvider(page, "HIGH");
  await setSession(context, isolatedMember);
  const agent = await page.request.post("/api/agents", {
    data: { name: "사용량 막힘 비서" },
  });
  expect(agent.status()).toBe(201);
  const { code: agentCode } = (await agent.json()) as { code: string };
  // 새 대화는 기본 비서로만 열린다(스펙 assistant-hub REQ4). 이 사용자는 허용 목록 없이 들어와 만든 에이전트를 기본 비서로 둔다.
  await usePrimary(isolatedMember.email, agentCode);
  try {
    const created = await page.request.post("/api/chat/conversations", {
      data: { agentCode },
    });
    expect(
      created.ok(),
      `빈 대화를 만들지 못했다: ${created.status()}`,
    ).toBeTruthy();
    const { conversationId } = (await created.json()) as {
      conversationId: string;
    };
    const chosen = await page.request.put(
      `/api/chat/conversations/${conversationId}/model-tier`,
      {
        data: { mode: "TIER", tier: "HIGH" },
      },
    );
    expect(chosen.ok(), `칸을 고르지 못했다: ${chosen.status()}`).toBeTruthy();

    await hermes.blockProvider(blockedProvider);
    try {
      const response = await page.request.post("/api/chat", {
        data: { conversationId, text: "사용량 막힘 검사" },
      });
      expect(response.ok()).toBeFalsy();
      expect(((await response.json()) as { code: string }).code).toBe(
        "PROVIDER_BLOCKED",
      );
    } finally {
      await hermes.clearBlockedProviders();
    }
  } finally {
    await clearPrimary(isolatedMember.email);
    const removed = await page.request.delete(`/api/agents/${agentCode}`);
    expect(removed.status()).toBe(204);
  }
});

/**
 * 공유 gateway 의 동시 실행 한도에 닿아 거절당한 실행을 보통 실패와 다르게 보이는지 본다.
 *
 * <p>같은 문구로 보이면 한도를 올려야 하는지 이 화면으로 판단할 수 없다.
 */
test("붐벼서 거절된 실행은 다른 실패와 다르게 보인다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await hermes.busy();
  try {
    const response = await page.request.post("/api/chat", {
      data: { text: "붐빔 화면 검사", agentCode: "browser" },
    });
    expect(response.status()).toBe(429);
  } finally {
    await hermes.clearBusy();
  }

  await page.goto("/admin/usage?tab=executions");
  const records = page.getByTestId(
    testInfo.project.name === "mobile" ? "execution-cards" : "execution-table",
  );
  await expect(
    records.getByText("요청이 많아 거절됨", { exact: true }).first(),
  ).toBeVisible();
});

/**
 * 요청한 effort와 완료 뒤 보완된 profile 기본 강도가 실행 한 줄에 보이는지 본다.
 *
 * <p>다른 검사가 남긴 실행이 목록에 섞여 있으므로 응답의 실행 번호로 이 검사의 줄을 특정한다.
 */
test("실행 기록에 요청한 effort와 보완된 profile 기본 강도가 보인다 @both", async ({
  page,
}, testInfo) => {
  test.setTimeout(60_000);
  // 칸을 직접 고르면 관리자 세션의 기본 칸이 남는다. 되돌릴 수 있는 그룹 기본 칸으로 effort 를 정한다.
  const original = await readGroupModelTiers(page);
  const effortTier = original.tiers.find((it) => it.reasoningEffort === "high");
  expect(effortTier, "effort 가 high 인 칸이 없다").toBeTruthy();
  let byDefaultId: number;
  let withEffortId: number;
  try {
    // 칸을 모두 비우면 profile 의 기본 모델로 돌고 effort 를 보내지 않는다. 채운 칸이 하나라도 있으면 그 칸의 effort 로 돈다.
    await saveGroupModelTiers(
      page,
      original.tiers.map(({ tier }) => ({
        tier,
        provider: null,
        model: null,
        reasoningEffort: null,
      })),
      null,
    );
    const byDefault = await page.request.post("/api/chat", {
      data: {
        text: `기본 effort 표시 검사 ${testInfo.project.name}`,
        agentCode: "browser",
      },
    });
    expect(
      byDefault.ok(),
      `기본값 보내기가 실패했다: ${byDefault.status()}`,
    ).toBeTruthy();
    byDefaultId = ((await byDefault.json()) as { executionId: number })
      .executionId;

    await saveGroupModelTiers(page, original.tiers, effortTier!.tier);
    const withEffort = await page.request.post("/api/chat", {
      data: {
        text: `effort 표시 검사 ${testInfo.project.name}`,
        agentCode: "browser",
      },
    });
    expect(
      withEffort.ok(),
      `effort 를 정한 보내기가 실패했다: ${withEffort.status()}`,
    ).toBeTruthy();
    withEffortId = ((await withEffort.json()) as { executionId: number })
      .executionId;
  } finally {
    await saveGroupModelTiers(page, original.tiers, original.groupDefaultTier);
  }

  // 완료 직후에는 비어 있을 수 있다. 비동기 조회가 profile 기본 강도를 보완한 뒤 화면을 읽는다.
  await expect
    .poll(
      async () => {
        const response = await page.request.get(
          `/api/usage/executions/${byDefaultId}/tree`,
        );
        expect(response.ok()).toBeTruthy();
        const tree = (await response.json()) as {
          root: {
            reasoningEffort: string | null;
            reasoningEffortSource: string | null;
          };
        };
        return {
          effort: tree.root.reasoningEffort,
          source: tree.root.reasoningEffortSource,
        };
      },
      { timeout: 30_000 },
    )
    .toEqual({ effort: "medium", source: "PROFILE_DEFAULT" });

  await page.goto("/admin/usage?tab=executions");
  const rowOf = (executionId: number) => {
    const link = page.locator(`a[href="/admin/executions/${executionId}"]`);
    return testInfo.project.name === "mobile"
      ? link.locator("xpath=ancestor::article")
      : link.locator("xpath=ancestor::tr");
  };
  await expect(rowOf(withEffortId).getByTestId("execution-effort")).toHaveText(
    "high",
  );
  await expect(rowOf(byDefaultId).getByTestId("execution-effort")).toHaveText(
    "medium",
  );
});

const TAB_LABELS = ["요약", "실행 기록", "스킬", "설정별 사용량", "응답 시간"];

function usageTabs(page: Page) {
  return page.getByRole("navigation", { name: "사용량 탭" });
}

test("관리자 영역의 사용량에는 모든 탭이 보이고 주소의 tab 값이 고른 탭이 된다", async ({
  page,
}) => {
  const prefetchedTabs: string[] = [];
  page.on("request", (request) => {
    const url = new URL(request.url());
    if (
      url.pathname === "/admin/usage" &&
      url.searchParams.has("tab") &&
      request.headers()["next-router-prefetch"] === "1"
    ) {
      prefetchedTabs.push(url.searchParams.get("tab")!);
    }
  });
  await page.goto("/admin/usage");
  for (const label of TAB_LABELS) {
    await expect(
      usageTabs(page).getByRole("link", { name: label, exact: true }),
    ).toBeVisible();
  }
  await expect(
    usageTabs(page).getByRole("link", { name: "요약", exact: true }),
  ).toHaveAttribute("aria-current", "page");

  await page.goto("/admin/usage?tab=skills");
  await expect(
    usageTabs(page).getByRole("link", { name: "스킬", exact: true }),
  ).toHaveAttribute("aria-current", "page");
  await expect(
    usageTabs(page).getByRole("link", { name: "요약", exact: true }),
  ).not.toHaveAttribute("aria-current", "page");

  // 모르는 값은 요약으로 본다.
  await page.goto("/admin/usage?tab=nothing");
  await expect(
    usageTabs(page).getByRole("link", { name: "요약", exact: true }),
  ).toHaveAttribute("aria-current", "page");

  await usageTabs(page)
    .getByRole("link", { name: "실행 기록", exact: true })
    .click();
  // 고른 집계만 읽고 주소와 탭 표시가 함께 바뀌어야 한다.
  await expect(page).toHaveURL(/\/admin\/usage\?tab=executions$/, {
    timeout: 15_000,
  });
  await expect(
    usageTabs(page).getByRole("link", { name: "실행 기록", exact: true }),
  ).toHaveAttribute("aria-current", "page");
  expect(prefetchedTabs).toEqual([]);
});

test("모델이 스킬을 읽은 대화는 스킬 탭에 보이고 누르면 그 대화로 가며 실행 기록 줄에 스킬 이름이 붙는다 @both", async ({
  page,
}, testInfo) => {
  const skillRow = () =>
    page
      .getByTestId("skill-usage-list")
      .locator("li")
      .filter({ hasText: "브라우저 비서" });
  const countBefore = async (): Promise<number> => {
    const response = await page.request.get(
      `${CONTROL_PLANE_BASE_URL}/api/v1/usage/skills`,
      {
        headers: { Authorization: `Bearer ${await controlPlaneToken()}` },
      },
    );
    expect(response.ok()).toBeTruthy();
    const rows = (await response.json()) as {
      agentCode: string;
      skillName: string;
      count: number;
    }[];
    return (
      rows.find(
        (row) => row.agentCode === "browser" && row.skillName === "shopping",
      )?.count ?? 0
    );
  };

  // 두 폭의 검사가 같은 에이전트를 쓰므로 앞 검사가 남긴 횟수를 기준으로 한 번 늘었는지 본다.
  const before = await countBefore();
  // 스킬 읽기 사건은 스트리밍 경로로만 흘러 들어온다. 응답을 다 받으면 실행이 끝난 것이다.
  const sent = await page.request.post("/api/chat/stream", {
    data: { text: "스킬 읽기 검사", agentCode: "browser" },
  });
  expect(
    sent.ok(),
    `스킬을 읽는 대화가 실패했다: ${sent.status()}`,
  ).toBeTruthy();
  await sent.text();
  const latest = await page.request.get(
    `${CONTROL_PLANE_BASE_URL}/api/v1/usage/executions?limit=1`,
    {
      headers: { Authorization: `Bearer ${await controlPlaneToken()}` },
    },
  );
  expect(latest.ok()).toBeTruthy();
  const [{ id: executionId, conversationId }] = (await latest.json()) as {
    id: number;
    conversationId: string;
  }[];

  await page.goto("/admin/usage?tab=skills");
  const row = skillRow().filter({ hasText: "shopping" });
  await expect(row.getByText(`${before + 1}회`, { exact: true })).toBeVisible();
  await row.getByRole("link").click();
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));

  await page.goto("/admin/usage?tab=executions");
  const link = page.locator(`a[href="/admin/executions/${executionId}"]`);
  const executionRow =
    testInfo.project.name === "mobile"
      ? link.locator("xpath=ancestor::article")
      : link.locator("xpath=ancestor::tr");
  await expect(executionRow.getByTestId("execution-skills")).toHaveText(
    "스킬 shopping",
  );
});

const RAW_COMMAND = "ls-원본-명령";
const RAW_RESULT = '{"output":"terminal-raw-result"}';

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
 * `MEMBER` 역할 사용자의 작업 과정에는 금액, 모델, effort, 문맥 글자 수 같은 내부 값이 없어야 한다.
 *
 * <p>씨 뿌린 에이전트는 관리자 소유의 비공개라, 전용 사용자로 로그인해 자기 에이전트를 만들고 그것으로 실행을 만든다.
 * mobile 과 desktop 이 같은 Control Plane 을 쓰므로 project 마다 다른 사용자다. 만든 에이전트는 검사가 끝나면 지운다.
 */
test.describe("MEMBER 역할 사용자의 작업 과정", () => {
  const AGENT_NAME = "숙제 비서";

  function memberOf(projectName: string) {
    return {
      email: `usage-member-${projectName}@example.com`,
      name: "사용량 보는 사용자",
    };
  }

  test.beforeEach(async ({ context, page }, testInfo) => {
    await setSession(context, memberOf(testInfo.project.name));
    expect((await page.request.get("/api/me")).ok()).toBeTruthy();
    // 검사마다 지운 에이전트의 기본 대화를 이어 쓰지 않게 새 기본 대화로 시작한다.
    await resetRoom(memberOf(testInfo.project.name).email);
  });

  test.afterEach(async ({ context, page }, testInfo) => {
    await setSession(context, memberOf(testInfo.project.name));
    const response = await page.request.get("/api/agents");
    const mine = (
      (await response.json()) as { code: string; ownedByMe: boolean }[]
    ).filter((agent) => agent.ownedByMe);
    // 기본 비서는 지울 수 없어 먼저 없앤다.
    await clearPrimary(memberOf(testInfo.project.name).email);
    for (const agent of mine) {
      const deleted = await page.request.delete(`/api/agents/${agent.code}`);
      expect(
        deleted.status(),
        `검사가 만든 에이전트 ${agent.code} 를 지우지 못했다`,
      ).toBe(204);
    }
  });

  test("사용자 사용량 주소와 탭은 404이고 설정에는 사용량 링크가 없다", async ({
    page,
  }) => {
    for (const suffix of [
      "",
      "?tab=executions",
      "?tab=skills",
      "?tab=fingerprints",
      "/executions",
    ]) {
      const response = await page.goto(`/usage${suffix}`);
      expect(response?.status()).toBe(404);
      await expect(
        page.getByRole("navigation", { name: "사용량 탭" }),
      ).toHaveCount(0);
    }
    await page.goto("/settings");
    await expect(
      page.getByRole("link", { name: "사용량", exact: true }),
    ).toHaveCount(0);
  });

  test("대화의 작업 과정과 실행 상세에 내부 값이 없다 @both", async ({
    page,
  }, testInfo) => {
    const created = await page.request.post("/api/agents", {
      data: { name: AGENT_NAME },
    });
    expect(
      created.status(),
      `에이전트를 만들지 못했다: ${created.status()}`,
    ).toBe(201);
    const agentCode = ((await created.json()) as { code: string }).code;
    // 새 대화는 기본 비서로만 열린다(스펙 assistant-hub REQ4). 이 사용자는 허용 목록 없이 들어와 만든 에이전트를 기본 비서로 둔다.
    await usePrimary(memberOf(testInfo.project.name).email, agentCode);

    const sent = await page.request.post("/api/chat", {
      data: { text: "실행 상세 가림 검사", agentCode },
    });
    expect(sent.ok()).toBeTruthy();
    const { executionId } = (await sent.json()) as { executionId: number };

    // 원본이 있는 `terminal` 도구의 트리를 미리 걸어 둔다. 답이 끝나며 저장 모드 블록이 트리를 먼저 읽을 수 있다.
    await page.route("**/api/usage/executions/*/tree", (route) =>
      route.fulfill({ json: terminalTreeFixture() }),
    );
    // 대화에서 보내야 도구 사건이 실린 실행이 생긴다.
    await page.goto("/");
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("사용량 가림 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    // 앞서 API 로 보낸 글과 같은 기본 대화에 답이 하나 더 붙는다. 두 답이 다 그려진 뒤 마지막 블록을 본다.
    await expect(page.getByTestId("assistant-message")).toHaveCount(2, {
      timeout: 30_000,
    });
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });
    // 가짜 도구는 줄에 그릴 원본이 없어 관리자에게도 원본 자리가 생기지 않는다.
    // 원본이 있는 `terminal` 도구의 트리로 바꿔야 역할에 따라 가리는지 드러난다.
    // 답이 끝날 때 펼친 채 남을 수 있어, 접혀 있을 때만 누른다. 펼친 블록을 누르면 접힌다.
    // 이력을 다시 읽어 답의 임시 번호가 진짜 번호로 바뀌면 블록이 새로 그려져 접힌다. 그때는 다시 펼친다.
    const toggle = block.getByTestId("activity-toggle");
    await expect(async () => {
      if ((await toggle.getAttribute("aria-expanded")) !== "true")
        await toggle.click();
      // 도구 줄은 보이지만 도구 결과의 원본을 펼치는 자리는 없다.
      await expect(block.locator('[data-tool="terminal"]')).toBeVisible({
        timeout: 2_000,
      });
    }).toPass({ timeout: 20_000 });
    await expect(page.getByTestId("activity-raw")).toHaveCount(0);
    await expect(block.getByText(RAW_RESULT)).toHaveCount(0);
    await page.unroute("**/api/usage/executions/*/tree");

    await page.goto(`/executions/${executionId}`);
    await expect(
      page.getByRole("heading", { name: AGENT_NAME, exact: true }),
    ).toBeVisible();
    await expect(
      page.getByRole("navigation", { name: "설정 메뉴" }),
    ).toHaveCount(0);
    // 칸을 고르지 않은 대화는 fixtures 가 채운 첫 칸(Instant)의 모델인 `example-fast` 로 돈다.
    for (const hidden of ["USD", "example-fast", "effort"]) {
      await expect(page.getByRole("main")).not.toContainText(hidden);
    }
    await expect(page.getByTestId("execution-context-sources")).toHaveCount(0);
  });
});
