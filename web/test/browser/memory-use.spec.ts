import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

type Use = {
  executionId: number;
  memoryId: number;
  title: string;
  scope: "USER" | "GROUP";
  toolCallIds?: string[];
};

/**
 * 새 대화를 만들어 답 하나를 저장하고 그 공개 식별자와 답의 실행 번호를 돌려준다.
 *
 * <p>대화 제목은 사이드바 단추의 이름에 들어간다. 다른 spec 이 이름으로 찾는 낱말을 넣지 않는다.
 */
async function createConversation(page: Page, label: string) {
  const created = await page.request.post("/api/chat", {
    data: { text: `${label} ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const conversationId = ((await created.json()) as { conversationId: string })
    .conversationId;
  const { messages } = (await (
    await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    )
  ).json()) as { messages: { role: string; executionId: number | null }[] };
  const executionId = messages.find(
    (message) => message.role === "ASSISTANT",
  )?.executionId;
  expect(executionId).toBeTruthy();
  return { conversationId, executionId: executionId as number };
}

/**
 * 저장된 답에 도구 호출 요약을 붙인다. 참고한 기억은 작업 과정 블록 안에서만 보이므로 블록이 있어야 한다.
 */
async function withActivity(page: Page, conversationId: string) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Record<
        string,
        unknown
      >[];
      for (const turn of turns) {
        if (turn.role === "ASSISTANT") {
          turn.activity = {
            toolCount: 1,
            subagentCount: 0,
            durationMs: null,
            uses: [],
          };
        }
      }
      await route.fulfill({ response, json: asPage(turns) });
    },
  );
}

/** 도구 사건 한 쌍이다. 실제 응답처럼 호출 id 를 단다. */
function toolCall(
  sequence: number,
  toolName: string,
  toolCallId: string,
  completed: Record<string, unknown> = {},
) {
  const base = {
    toolName,
    subagentName: null,
    hermesSessionId: null,
    detail: null,
    model: null,
    inputTokens: null,
    outputTokens: null,
    occurredAt: "2026-12-01T00:00:01Z",
    toolCallId,
  };
  return [
    {
      ...base,
      sequence,
      eventType: "TOOL_STARTED",
      durationMs: null,
      failed: null,
    },
    {
      ...base,
      sequence: sequence + 1,
      eventType: "TOOL_COMPLETED",
      durationMs: 300,
      failed: false,
      ...completed,
    },
  ];
}

/**
 * 답의 실행 트리다. 기억을 두 번 읽고(`call-1`, `call-2`), 중계 도구로 플러그인 도구 하나를 부른다.
 */
async function withTree(page: Page, executionId: number) {
  await page.route(`**/api/usage/executions/${executionId}/tree`, (route) =>
    route.fulfill({
      json: {
        truncated: false,
        root: {
          truncated: false,
          executionId,
          agentCode: null,
          agentName: "기본",
          status: "SUCCEEDED",
          model: null,
          inputTokens: null,
          outputTokens: null,
          estimatedCostMicros: null,
          latencyMs: null,
          startedAt: "2026-12-01T00:00:00Z",
          events: [
            ...toolCall(1, "mcp__fos_assistant__memory_read", "call-1"),
            ...toolCall(3, "mcp__fos_assistant__memory_read", "call-2"),
            ...toolCall(5, "tool_call", "call-3", {
              calledToolName: "mcp__mail__read_message",
              connector: { service: "메일", title: "메일 읽기" },
            }),
          ],
          children: [],
        },
      },
    }),
  );
}

/** 작업 과정의 기억 줄이다. 순서대로 `call-1`, `call-2` 를 읽은 줄이다. */
function memoryLine(page: Page, index: number) {
  return page
    .getByTestId("activity-item")
    .filter({ hasText: "기억을 떠올렸어요" })
    .nth(index);
}

/** 대화 단위 SSE 를 사건 없이 붙잡아 둔다. */
async function holdEvents(page: Page, conversationId: string) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
}

/** 기억 기록은 비워 둔다. 작업 과정 블록 밖에는 참고한 기억 말고 볼 것이 없다. */
async function emptyCaptures(page: Page, conversationId: string) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/memory-captures`,
    (route: Route) => route.fulfill({ json: [] }),
  );
}

/** 첫 기억 줄이 「딸 이름」 을, 둘째 줄이 나머지 둘을 읽었다. */
function threeUses(executionId: number): Use[] {
  return [
    {
      executionId,
      memoryId: 12,
      title: "딸 이름",
      scope: "USER",
      toolCallIds: ["call-1"],
    },
    {
      executionId,
      memoryId: 40,
      title: "우리 집 규칙",
      scope: "GROUP",
      toolCallIds: ["call-2"],
    },
    {
      executionId,
      memoryId: 77,
      title: "경력 요약",
      scope: "USER",
      toolCallIds: ["call-2"],
    },
  ];
}

/** 대화가 그려졌는지 본다. 질문과 답이 모두 보여야 한다. */
async function waitForConversation(page: Page, label: string) {
  await expect(page.getByTestId("user-message")).toContainText(label);
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("읽은 기억은 답 아래에 따로 나열하지 않고 작업 과정의 기억 줄 아래에 보인다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    "참고 기억 검사 하나",
  );
  await holdEvents(page, conversationId);
  await withActivity(page, conversationId);
  await withTree(page, executionId);
  await emptyCaptures(page, conversationId);
  await page.route(
    `**/api/chat/conversations/${conversationId}/memory-uses*`,
    (route: Route) => route.fulfill({ json: threeUses(executionId) }),
  );
  await page.goto(`/chat/${conversationId}`);
  const block = page.getByTestId("activity-block");
  await expect(block).toBeVisible();
  // 답 아래의 접힌 단추는 없고, 접힌 머리 줄에도 개수가 붙지 않는다
  await expect(page.getByTestId("memory-uses-toggle")).toHaveCount(0);
  await expect(block.getByTestId("activity-toggle")).not.toContainText(
    "참고한 기억",
  );

  await block.getByTestId("activity-toggle").click();
  const group = block.getByTestId("activity-group-toggle");
  await expect(group).toContainText("기억 2개를 떠올렸어요");
  const collapsedUses = block.getByTestId("activity-memory-use");
  await expect(collapsedUses).toHaveCount(3);
  await expect(collapsedUses.nth(0)).toContainText("딸 이름");
  await expect(collapsedUses.nth(1)).toContainText("우리 집 규칙");
  await expect(collapsedUses.nth(2)).toContainText("경력 요약");
  await group.click();

  const first = memoryLine(page, 0).getByTestId("activity-memory-use");
  await expect(first).toHaveCount(1);
  await expect(first).toContainText("딸 이름");
  await expect(first).not.toContainText("그룹");
  const second = memoryLine(page, 1).getByTestId("activity-memory-use");
  await expect(second).toHaveCount(2);
  await expect(second.nth(0)).toContainText("우리 집 규칙");
  await expect(second.nth(0)).toContainText("그룹");
  await expect(second.nth(1)).toContainText("경력 요약");
  // 따로 모은 「참고한 기억」 절은 없다
  await expect(block).not.toContainText("참고한 기억");
  // 중계 도구 줄은 「찾은 도구」 대신 플러그인 이름을 보인다
  await expect(block.getByTestId("activity-scroll")).toContainText(
    "메일 · 메일 읽기",
  );
  await expect(block.getByTestId("activity-scroll")).not.toContainText(
    "찾은 도구를 썼어요",
  );
});

test("다른 실행의 줄만 있으면 기억 줄에 제목이 붙지 않는다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    "참고 기억 검사 다른 실행",
  );
  await holdEvents(page, conversationId);
  await withActivity(page, conversationId);
  await withTree(page, executionId);
  await emptyCaptures(page, conversationId);
  let served = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/memory-uses*`,
    (route: Route) => {
      served += 1;
      return route.fulfill({ json: threeUses(executionId + 1000) });
    },
  );
  await page.goto(`/chat/${conversationId}`);

  await waitForConversation(page, "참고 기억 검사 다른 실행");
  await expect.poll(() => served).toBeGreaterThan(0);
  await page.getByTestId("activity-toggle").click();
  await page.getByTestId("activity-group-toggle").click();
  await expect(memoryLine(page, 1)).toBeVisible();
  await expect(page.getByTestId("activity-memory-uses")).toHaveCount(0);
});

test("읽은 기억 목록을 읽지 못해도 대화가 보이고 기억 줄에 제목이 없다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    "참고 기억 검사 실패",
  );
  await holdEvents(page, conversationId);
  await withActivity(page, conversationId);
  await withTree(page, executionId);
  await emptyCaptures(page, conversationId);
  let served = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/memory-uses*`,
    (route: Route) => {
      served += 1;
      return route.fulfill({
        status: 500,
        json: { code: "INTERNAL_ERROR", message: "실패" },
      });
    },
  );
  await page.goto(`/chat/${conversationId}`);

  await waitForConversation(page, "참고 기억 검사 실패");
  await expect.poll(() => served).toBeGreaterThan(0);
  await page.getByTestId("activity-toggle").click();
  await page.getByTestId("activity-group-toggle").click();
  await expect(memoryLine(page, 1)).toBeVisible();
  await expect(page.getByTestId("activity-memory-uses")).toHaveCount(0);
});

test("기억했어요 줄에서 되돌리면 읽은 기억 목록을 다시 읽는다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    "참고 기억 검사 되돌리기",
  );
  await holdEvents(page, conversationId);
  await withActivity(page, conversationId);
  await withTree(page, executionId);
  const state = {
    captures: [
      {
        id: 1,
        memoryId: 12,
        executionId,
        answerExecutionId: executionId,
        kind: "CREATED",
        status: "ACCEPTED",
        title: "딸 이름",
        content: "딸 이름은 하늘이에요.",
        alwaysInject: false,
        revision: 1,
        createdAt: "2026-10-07T12:00:00Z",
      },
    ],
    uses: threeUses(executionId),
  };
  await page.route(
    `**/api/chat/conversations/${conversationId}/memory-captures`,
    (route: Route) => route.fulfill({ json: state.captures }),
  );
  let usesRequests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/memory-uses*`,
    (route: Route) => {
      usesRequests += 1;
      return route.fulfill({ json: state.uses });
    },
  );
  await page.route("**/api/memory-captures/*/undo", (route: Route) => {
    state.captures = [];
    state.uses = state.uses.filter((use) => use.memoryId !== 12);
    return route.fulfill({ status: 204 });
  });
  await page.goto(`/chat/${conversationId}`);

  await page.getByTestId("activity-toggle").click();
  await expect(page.getByTestId("activity-memory-use")).toHaveCount(3);
  const before = usesRequests;
  await page.getByTestId("memory-capture-undo").click();

  await expect(page.getByTestId("memory-captures")).toHaveCount(0);
  await expect.poll(() => usesRequests).toBeGreaterThan(before);
  await expect(page.getByTestId("activity-memory-use")).toHaveCount(2);
});

test("제목은 글자 그대로 보인다 @both", async ({ page }) => {
  const { conversationId, executionId } = await createConversation(
    page,
    "참고 기억 검사 평문",
  );
  await holdEvents(page, conversationId);
  await withActivity(page, conversationId);
  await withTree(page, executionId);
  await emptyCaptures(page, conversationId);
  await page.route(
    `**/api/chat/conversations/${conversationId}/memory-uses*`,
    (route: Route) =>
      route.fulfill({
        json: [
          {
            executionId,
            memoryId: 5,
            title: "<b>굵게</b>",
            scope: "USER",
          },
        ],
      }),
  );
  await page.goto(`/chat/${conversationId}`);

  await page.getByTestId("activity-toggle").click();

  const item = page.getByTestId("activity-memory-use");
  await expect(item).toContainText("<b>굵게</b>");
  await expect(item.locator("b")).toHaveCount(0);
});

test("기억 줄의 틀림 단추는 그 답과 기억을 보내고 고치는 길을 보인다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    "참고 기억 검사 단추",
  );
  await holdEvents(page, conversationId);
  await withActivity(page, conversationId);
  await withTree(page, executionId);
  await emptyCaptures(page, conversationId);
  await page.route(
    `**/api/chat/conversations/${conversationId}/memory-uses*`,
    (route: Route) => route.fulfill({ json: threeUses(executionId) }),
  );
  const sent: unknown[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/memory-uses/reactions`,
    (route: Route) => {
      sent.push(route.request().postDataJSON());
      return route.fulfill({ status: 204, body: "" });
    },
  );
  await page.goto(`/chat/${conversationId}`);
  await page
    .getByTestId("activity-block")
    .getByTestId("activity-toggle")
    .click();

  const first = page.getByTestId("activity-memory-use").nth(0);
  await first.getByRole("button", { name: "딸 이름 기억: 틀림" }).click();

  await expect(first.getByTestId("memory-use-feedback-sent")).toContainText(
    "틀림으로 남겼어요",
  );
  await expect(
    first.getByRole("link", { name: "기억 화면에서 고치기" }),
  ).toHaveAttribute("href", "/memory?memory=12");
  expect(sent).toEqual([{ executionId, memoryId: 12, reaction: "WRONG" }]);
  // 다른 항목의 단추는 그대로 남는다
  await expect(
    page
      .getByTestId("activity-memory-use")
      .nth(1)
      .getByRole("button", { name: "우리 집 규칙 기억: 관련 없음" }),
  ).toBeVisible();
});
