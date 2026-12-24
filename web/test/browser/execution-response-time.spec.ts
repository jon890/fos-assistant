import { expect, setSession, test } from "./fixtures.ts";

/**
 * 관리자 실행 상세의 응답 시간 절(응답 시간 추이 스펙 REQ12)을 본다.
 *
 * <p>왕복 보고는 가짜 Hermes 가 보내지 않으므로 트리와 응답 시간 조회를 가로채 만든다. 서버의 권한과 주인 경계는 백엔드 테스트가 본다.
 */

const AT = "2026-12-10T01:00:00.000Z";

function tree(executionId: number) {
  return {
    truncated: false,
    root: {
      truncated: false,
      executionId,
      agentCode: "응답-비서",
      agentName: "응답 비서",
      status: "SUCCEEDED",
      model: "example-model",
      inputTokens: 10,
      outputTokens: 20,
      estimatedCostMicros: 1000,
      latencyMs: 500,
      startedAt: AT,
      events: [
        {
          sequence: 1,
          eventType: "TOOL_COMPLETED",
          toolName: "web_search",
          subagentName: null,
          durationMs: 1200,
          detail: "검색했다",
          occurredAt: AT,
        },
      ],
      children: [],
    },
  };
}

/** 다른 에이전트에 맡긴 자식 실행이 하나 달린 트리다. */
function treeWithChild(rootId: number, childId: number) {
  const base = tree(rootId);
  return {
    ...base,
    root: {
      ...base.root,
      children: [
        {
          ...tree(childId).root,
          agentCode: "맡은-비서",
          agentName: "맡은 비서",
        },
      ],
    },
  };
}

function call(sequence: number, cacheReadTokens: number | null) {
  return {
    turn: 1,
    sequence,
    endedAt: AT,
    durationMs: 1000 * sequence,
    inputTokens: 123456,
    outputTokens: 789,
    cacheReadTokens,
    receivedAt: AT,
  };
}

/** 도구를 세 번 부르고 답한 turn 과, 끝 보고가 오지 않은 하위 에이전트 session 이다. */
const FULL = {
  executionId: 990,
  measured: true,
  preparation: {
    waitMs: 0,
    summaryMs: 250,
    saveMs: 12,
    contextMs: 30,
    memoryMs: 40,
    tierMs: 5,
    otherMs: 13,
    totalMs: 350,
  },
  sessions: [
    {
      sessionId: "fos-root-session-0001",
      child: false,
      complete: true,
      expectedCalls: 4,
      calls: [call(1, 0), call(2, 1500), call(3, 1600), call(4, 1700)],
    },
    {
      sessionId: "child-session-0002",
      child: true,
      complete: false,
      expectedCalls: null,
      calls: [call(1, null)],
    },
  ],
};

test("관리자 실행 상세에 준비 칸과 왕복 네 줄이 보이고 불완전 session 과 캐시 미보고가 구별된다 @both", async ({
  page,
}) => {
  await page.route("**/api/usage/executions/990/tree", (route) =>
    route.fulfill({ json: tree(990) }),
  );
  await page.route("**/api/admin/usage/executions/990/response-time", (route) =>
    route.fulfill({ json: FULL }),
  );
  await page.goto("/admin/executions/990");

  const section = page.getByTestId("execution-response-time");
  const prep = section.getByTestId("response-prep");
  await expect(prep).toContainText("기억 검색");
  await expect(prep).toContainText("40ms");
  await expect(prep).toContainText("대화 요약");
  await expect(prep).toContainText("250ms");
  await expect(prep).toContainText("350ms");

  const sessions = section.getByTestId("response-session");
  await expect(sessions).toHaveCount(2);
  const root = sessions.nth(0);
  await expect(root).toHaveAttribute("data-child", "false");
  await expect(root.getByTestId("response-call")).toHaveCount(4);
  await expect(root).toContainText("보고 완전");
  await expect(root.getByTestId("cache-unreported")).toHaveCount(0);

  const child = sessions.nth(1);
  await expect(child).toContainText("하위 에이전트");
  await expect(child).toContainText("끝 보고 없음");
  await expect(child.getByTestId("cache-unreported")).toHaveText("미보고");

  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth - window.innerWidth,
  );
  expect(overflow).toBeLessThanOrEqual(0);
});

test("기록이 생기기 전 실행은 기록 없음으로 보인다", async ({ page }) => {
  await page.route("**/api/usage/executions/991/tree", (route) =>
    route.fulfill({ json: tree(991) }),
  );
  await page.route("**/api/admin/usage/executions/991/response-time", (route) =>
    route.fulfill({
      json: {
        executionId: 991,
        measured: false,
        preparation: null,
        sessions: [],
      },
    }),
  );
  await page.goto("/admin/executions/991");

  await expect(page.getByTestId("response-time-none")).toContainText(
    "기록 없음",
  );
  await expect(page.getByTestId("response-prep")).toHaveCount(0);
});

test("왕복이 모자란 session 은 받은 수와 예상 수를 보이고, 응답 시간 조회가 실패해도 트리는 그대로다", async ({
  page,
}) => {
  await page.route("**/api/usage/executions/992/tree", (route) =>
    route.fulfill({ json: tree(992) }),
  );
  await page.route("**/api/admin/usage/executions/992/response-time", (route) =>
    route.fulfill({
      json: {
        executionId: 992,
        measured: true,
        preparation: null,
        sessions: [
          {
            sessionId: "fos-root",
            child: false,
            complete: false,
            expectedCalls: 3,
            calls: [call(1, 0), call(3, 0)],
          },
        ],
      },
    }),
  );
  await page.goto("/admin/executions/992");

  await expect(page.getByTestId("response-session")).toContainText(
    "받은 왕복 2 / 예상 3",
  );
  await expect(page.getByTestId("response-prep-empty")).toContainText(
    "제출하지 못해",
  );

  await page.route("**/api/usage/executions/993/tree", (route) =>
    route.fulfill({ json: tree(993) }),
  );
  await page.route("**/api/admin/usage/executions/993/response-time", (route) =>
    route.fulfill({
      status: 500,
      json: { code: "INTERNAL_ERROR", message: "x" },
    }),
  );
  await page.goto("/admin/executions/993");
  await expect(
    page.getByTestId("execution-response-time").getByRole("alert"),
  ).toHaveText("응답 시간을 불러오지 못했어요.");
  await expect(page.getByTestId("execution-tree")).toBeVisible();
});

test("품질 실행 상세는 평가 실행의 응답 시간 조회로 왕복을 그린다", async ({
  page,
}) => {
  await page.route("**/api/admin/quality/executions/994/tree", (route) =>
    route.fulfill({ json: tree(994) }),
  );
  const responseTime = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname ===
      "/api/admin/quality/executions/994/response-time",
  );
  await page.route(
    "**/api/admin/quality/executions/994/response-time",
    (route) => route.fulfill({ json: { ...FULL, executionId: 994 } }),
  );
  await page.goto("/admin/quality/executions/994");

  expect((await responseTime).ok()).toBeTruthy();
  await expect(
    page.getByTestId("response-session").first().getByTestId("response-call"),
  ).toHaveCount(4);
});

test("MEMBER 의 일반 실행 상세는 응답 시간 조회를 부르지 않는다", async ({
  context,
  page,
}) => {
  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });
  let called = false;
  await page.route("**/api/admin/usage/executions/*/response-time", (route) => {
    called = true;
    return route.fulfill({ json: FULL });
  });
  await page.route("**/api/usage/executions/995/tree", (route) =>
    route.fulfill({ json: tree(995) }),
  );
  await page.goto("/executions/995");

  await expect(page.getByTestId("execution-tree")).toBeVisible();
  await expect(page.getByTestId("execution-response-time")).toHaveCount(0);
  expect(called).toBe(false);
});

test("관리자 실행 상세의 트리에서 맡긴 실행을 누르면 그 실행의 상세와 응답 시간으로 간다", async ({
  page,
}) => {
  await page.route("**/api/usage/executions/*/tree", (route) =>
    route.fulfill({ json: treeWithChild(996, 997) }),
  );
  await page.route("**/api/admin/usage/executions/*/response-time", (route) => {
    const id = Number(new URL(route.request().url()).pathname.split("/")[5]);
    return route.fulfill({ json: { ...FULL, executionId: id } });
  });
  await page.goto("/admin/executions/996");

  const links = page.getByTestId("execution-node-link");
  await expect(links).toHaveCount(1);
  await expect(links).toHaveAttribute("href", "/admin/executions/997");
  const childResponse = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname ===
      "/api/admin/usage/executions/997/response-time",
  );
  await links.click();
  await expect(page).toHaveURL(/\/admin\/executions\/997$/);
  expect((await childResponse).ok()).toBeTruthy();
  await expect(page.getByRole("heading", { name: "맡은 비서" })).toBeVisible();
  // 열린 실행은 링크가 아니고, 부모로 돌아가는 링크가 생긴다
  await expect(page.getByTestId("execution-node-link")).toHaveAttribute(
    "href",
    "/admin/executions/996",
  );
});

test("품질 실행 상세의 트리 링크는 품질 상세로 열고 MEMBER 의 실행 상세에는 링크가 없다 @both", async ({
  context,
  page,
}) => {
  await page.route("**/api/admin/quality/executions/998/tree", (route) =>
    route.fulfill({ json: treeWithChild(998, 999) }),
  );
  await page.route(
    "**/api/admin/quality/executions/998/response-time",
    (route) => route.fulfill({ json: { ...FULL, executionId: 998 } }),
  );
  await page.goto("/admin/quality/executions/998");
  await expect(page.getByTestId("execution-node-link")).toHaveAttribute(
    "href",
    "/admin/quality/executions/999",
  );

  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });
  await page.route("**/api/usage/executions/998/tree", (route) =>
    route.fulfill({ json: treeWithChild(998, 999) }),
  );
  await page.goto("/executions/998");
  await expect(page.getByTestId("execution-tree")).toBeVisible();
  await expect(page.getByTestId("execution-node-link")).toHaveCount(0);
});
