import { expect, test } from "./fixtures.ts";
import type {
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

/**
 * 답 안 브라우저 카드와 상태 줄을 본다(docs/features/connectors/chat-service-connection/spec.md 의 REQ9, REQ10, REQ11).
 *
 * <p>저장된 답의 작업 과정에 브라우저 도구를 넣고, 카드 탭과 그림 응답, 열린 넘기기를 route 로 바꿔 상태를 만든다. 그림 요청은 횟수만 센다.
 */

const TAB = "TAB123";
const FRAME = Buffer.from(
  "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/wAALCAABAAEBAREA/8QAFAABAAAAAAAAAAAAAAAAAAAACf/EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEAAD8AKp//2Q==",
  "base64",
);

type Turn = Record<string, unknown>;

async function createAnswer(page: Page, text: string, conversationId?: string) {
  const created = await page.request.post("/api/chat", {
    data: conversationId
      ? { conversationId, text }
      : { text, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return (await created.json()) as {
    conversationId: string;
    executionId: number;
  };
}

/** 저장된 답 가운데 `browsing` 의 실행 번호인 답에 브라우저 도구를 쓴 작업 과정을 넣는다. */
async function routeBrowsingAnswers(
  page: Page,
  conversationId: string,
  browsing: number[],
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Turn[];
      await route.fulfill({
        response,
        json: asPage(turns.map((turn) =>
          turn.role === "ASSISTANT" &&
          browsing.includes(turn.executionId as number)
            ? {
                ...turn,
                activity: {
                  toolCount: 3,
                  subagentCount: 0,
                  durationMs: 1000,
                  uses: [
                    {
                      kind: "TOOL",
                      toolName: "mcp__fos__browser_page_act",
                      site: "saved.example.com",
                    },
                    {
                      kind: "TOOL",
                      toolName: "mcp__fos__browser_page_act",
                      site: "saved.example.com",
                    },
                    {
                      kind: "TOOL",
                      toolName: "mcp__fos__browser_page_read",
                      site: "saved.example.com",
                    },
                  ],
                },
              }
            : turn,
        )),
      });
    },
  );
}

async function routeCard(page: Page, conversationId: string) {
  const frames: number[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-card`,
    (route) =>
      route.fulfill({
        json: { tabId: TAB, site: "news.example.com", live: true },
      }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-frame`,
    (route) => {
      frames.push(Number(route.request().url().split("/").at(-2)));
      return route.fulfill({
        status: 200,
        contentType: "image/jpeg",
        headers: { "Cache-Control": "no-store" },
        body: FRAME,
      });
    },
  );
  return frames;
}

test("브라우저 도구를 쓴 답에만 카드가 생기고, 끝난 카드는 사이트 이름만 보이고 그림을 부르지 않는다", async ({
  page,
}) => {
  const first = await createAnswer(page, "뉴스 사이트 읽어 줘");
  const second = await createAnswer(page, "고마워", first.conversationId);
  await routeBrowsingAnswers(page, first.conversationId, [first.executionId]);
  const frames = await routeCard(page, first.conversationId);

  await page.goto(`/chat/${first.conversationId}`);
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(2);
  const card = answers.first().getByTestId("browser-card");
  await expect(card).toHaveCount(1);
  // 끝난 카드의 이름은 저장된 작업 과정의 사이트에서 읽는다.
  await expect(card).toContainText("saved.example.com");
  await expect(card.getByTestId("browser-card-state")).toHaveAttribute(
    "data-state",
    "done",
  );
  await expect(card).toContainText("끝났어요");
  await expect(card.getByTestId("browser-card-frame")).toHaveCount(0);
  await expect(answers.last().getByTestId("browser-card")).toHaveCount(0);
  // 카드는 답 아래 카드의 공통 틀을 쓴다(REQ11).
  await expect(card).toHaveAttribute("data-card-frame", "");
  // 끝난 카드뿐이면 상태 줄이 없다.
  await expect(page.getByTestId("status-line")).toHaveCount(0);
  expect(frames).toEqual([]);
  expect(second.executionId).not.toBe(first.executionId);
});

test("마지막 답의 로그인 카드가 열려 있으면 카드는 기다리는 중이고 그림을 받으며, 상태 줄은 「로그인을 기다리는 중」 이고 누르면 그 카드로 간다", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 확인해 줘",
  );
  await routeBrowsingAnswers(page, conversationId, [executionId]);
  const frames = await routeCard(page, conversationId);
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: [
          {
            handoffId: "0190f5b4-0000-7000-8000-0000000000ab",
            connectorId: "naver-shopping",
            connectorTitle: "네이버 쇼핑",
            need: "LOGIN",
            tab: TAB,
            createdAt: "2026-11-10T00:00:00Z",
            originExecutionId: executionId,
          },
        ],
      }),
  );

  await page.goto(`/chat/${conversationId}`);
  const answer = page.getByTestId("assistant-message").last();
  const card = answer.getByTestId("browser-card");
  await expect(card.getByTestId("browser-card-state")).toHaveAttribute(
    "data-state",
    "waiting",
  );
  await expect(card.getByTestId("browser-card-image")).toBeVisible();
  expect(frames.every((id) => id === executionId)).toBe(true);
  // 로그인 카드와 브라우저 카드가 같은 틀이다(REQ11).
  await expect(answer.getByTestId("login-card")).toHaveAttribute(
    "data-card-frame",
    "",
  );

  const status =
    testInfo.project.name === "mobile"
      ? page.getByRole("banner").getByTestId("status-line")
      : page.getByTestId("conversation-status").getByTestId("status-line");
  await expect(status).toHaveText("로그인을 기다리는 중");
  if (testInfo.project.name === "mobile") {
    await expect(page.getByTestId("top-bar-title")).toBeHidden();
    // 상태 줄이 보이는 동안 이름만 숨고 얼굴은 남는다(agent-avatar spec DECISION20).
    await expect(page.getByRole("banner").getByTestId("assistant-face")).toBeVisible();
  } else {
    // 검사 사용자의 기본 비서는 「브라우저 비서」 로 지은 이름이다. 상태 줄이 보이는 동안은 그 줄이 이름 자리를 쓰고 얼굴은 남는다(agent-avatar spec REQ2, DECISION20).
    await expect(page.getByTestId("header-assistant-name")).toBeHidden();
    await expect(page.getByTestId("header-assistant-face")).toBeVisible();
  }
  await status.click();
  await expect(card).toBeInViewport();
});

test("앞 답의 열린 카드는 상태 줄에 보이지 않는다", async ({ page }) => {
  const first = await createAnswer(page, "사이트에서 확인해 줘");
  await createAnswer(page, "다른 질문", first.conversationId);
  await routeBrowsingAnswers(page, first.conversationId, [first.executionId]);
  await routeCard(page, first.conversationId);
  await page.route(
    `**/api/chat/conversations/${first.conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: [
          {
            handoffId: "0190f5b4-0000-7000-8000-0000000000ac",
            connectorId: "naver-shopping",
            connectorTitle: "네이버 쇼핑",
            need: "UNEXPECTED_PAGE",
            tab: TAB,
            createdAt: "2026-11-10T00:00:00Z",
            originExecutionId: first.executionId,
          },
        ],
      }),
  );

  await page.goto(`/chat/${first.conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .first()
    .getByTestId("browser-card");
  await expect(card.getByTestId("browser-card-state")).toHaveAttribute(
    "data-state",
    "waiting",
  );
  await expect(page.getByTestId("status-line")).toHaveCount(0);
});
