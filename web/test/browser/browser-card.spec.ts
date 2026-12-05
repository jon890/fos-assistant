import { expect, test } from "./fixtures.ts";
import type {
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

/**
 * 답 안 요청 카드와 상태 줄을 본다(docs/features/connectors/chat-service-connection/spec.md 의 REQ9, REQ10, REQ11 과 DECISION97 부터 DECISION99).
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

/** 그 답이 띄운 열린 넘기기(로그인 밖) 하나를 돌려준다. */
async function routeHandoff(
  page: Page,
  conversationId: string,
  executionId: number,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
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
            originExecutionId: executionId,
          },
        ],
      }),
  );
}

test("끝난 답을 다시 열면 요청 카드가 없고 그림을 부르지 않는다", async ({
  page,
}) => {
  const first = await createAnswer(page, "뉴스 사이트 읽어 줘");
  const second = await createAnswer(page, "고마워", first.conversationId);
  await routeBrowsingAnswers(page, first.conversationId, [first.executionId]);
  const frames = await routeCard(page, first.conversationId);

  await page.goto(`/chat/${first.conversationId}`);
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(2);
  // 브라우저를 쓴 답도 끝났으면 "끝났어요" 와 사이트 이름 한 줄을 남기지 않는다(DECISION99).
  await expect(answers.first().getByTestId("request-card")).toHaveCount(0);
  await expect(page.getByTestId("browser-card")).toHaveCount(0);
  await expect(answers.first()).not.toContainText("saved.example.com");
  await expect(page.getByTestId("status-line")).toHaveCount(0);
  expect(frames).toEqual([]);
  expect(second.executionId).not.toBe(first.executionId);
});

test("마지막 답의 로그인 카드가 열려 있으면 요청 카드 자리에 로그인 카드만 보이고, 상태 줄은 「로그인을 기다리는 중」 이고 누르면 그 카드로 간다", async ({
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
  const card = answer.getByTestId("request-card");
  await expect(card).toHaveCount(1);
  // 로그인 카드가 그림 대신 그 자리에 보이고 브라우저 그림 카드가 나란히 뜨지 않는다(DECISION98).
  await expect(card.getByTestId("login-card")).toHaveAttribute(
    "data-card-frame",
    "",
  );
  await expect(answer.getByTestId("browser-card")).toHaveCount(0);
  expect(frames).toEqual([]);

  const status =
    testInfo.project.name === "mobile"
      ? page.getByRole("banner").getByTestId("status-line")
      : page.getByTestId("header-presence").getByTestId("status-line");
  await expect(status).toHaveText("로그인을 기다리는 중");
  // 상태 줄은 이름 아래 한 줄을 쓰고 얼굴과 이름은 남는다(assistant-presence spec DECISION10).
  // 검사 사용자의 기본 비서는 「브라우저 비서」 로 지은 이름이다.
  if (testInfo.project.name === "mobile") {
    await expect(page.getByTestId("top-bar-title")).toHaveText("브라우저 비서");
    await expect(page.getByRole("banner").getByTestId("assistant-face")).toBeVisible();
  } else {
    await expect(page.getByTestId("header-assistant-name")).toHaveText("브라우저 비서");
    await expect(page.getByTestId("header-assistant-face")).toBeVisible();
  }
  await status.click();
  await expect(card).toBeInViewport();
});

test("앞 답의 열린 넘기기는 그 답의 요청 카드 자리에 보이고 상태 줄에는 보이지 않는다", async ({
  page,
}) => {
  const first = await createAnswer(page, "사이트에서 확인해 줘");
  await createAnswer(page, "다른 질문", first.conversationId);
  await routeBrowsingAnswers(page, first.conversationId, [first.executionId]);
  await routeCard(page, first.conversationId);
  await routeHandoff(page, first.conversationId, first.executionId);

  await page.goto(`/chat/${first.conversationId}`);
  const answer = page.getByTestId("assistant-message").first();
  const card = answer.getByTestId("request-card");
  await expect(card.getByTestId("handoff-card")).toBeVisible();
  await expect(answer.getByTestId("browser-card")).toHaveCount(0);
  await expect(page.getByTestId("status-line")).toHaveCount(0);
});

test("사람 몫을 마치면 요청 카드가 접히며 사라지고 끝났다는 줄을 남기지 않는다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 확인해 줘",
  );
  await routeBrowsingAnswers(page, conversationId, [executionId]);
  await routeCard(page, conversationId);
  await routeHandoff(page, conversationId, executionId);
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs/*/close`,
    (route) => route.fulfill({ json: { result: "RESUMED" } }),
  );
  // 접는 움직임은 짧아 끝난 뒤 읽지 않고 시작을 기록한다(test/browser/README.md 의 「독립성과 대기」).
  await page.addInitScript(() => {
    const seen = window as unknown as { requestCardClosing?: boolean };
    new MutationObserver(() => {
      if (document.querySelector('[data-request-card][data-closing="true"]'))
        seen.requestCardClosing = true;
    }).observe(document, {
      subtree: true,
      childList: true,
      attributes: true,
      attributeFilter: ["data-closing"],
    });
  });

  await page.goto(`/chat/${conversationId}`);
  const answer = page.getByTestId("assistant-message").last();
  const card = answer.getByTestId("request-card");
  await card.getByRole("button", { name: "다 했어요" }).click();
  await expect(answer.getByTestId("request-card")).toHaveCount(0);
  expect(
    await page.evaluate(
      () =>
        (window as unknown as { requestCardClosing?: boolean })
          .requestCardClosing,
    ),
  ).toBe(true);
  await expect(answer).not.toContainText("끝났어요");
  await expect(answer.getByTestId("browser-card")).toHaveCount(0);
});
