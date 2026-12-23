import { expect, test } from "./fixtures.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { fakeScreen, FRAME as SCREEN_FRAME } from "./fake-screen.ts";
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

/** 16x10 PNG 다. 카드가 그림 자리를 브라우저 화면 비율(여기서는 16:10)로 잡는지 본다. */
const WIDE_FRAME = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAABAAAAAKCAIAAAAy3EnLAAAAFElEQVR4nGMwTptJEmIY1TA0NQAA1RS/QZn22rUAAAAASUVORK5CYII=",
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

/** 저장된 답 가운데 `browsing` 의 실행 번호인 답(`"all"` 이면 모든 답)에 브라우저 도구를 쓴 작업 과정을 넣는다. */
async function routeBrowsingAnswers(
  page: Page,
  conversationId: string,
  browsing: number[] | "all",
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Turn[];
      await route.fulfill({
        response,
        json: asPage(
          turns.map((turn) =>
            turn.role === "ASSISTANT" &&
            (browsing === "all" ||
              browsing.includes(turn.executionId as number))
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
          ),
        ),
      });
    },
  );
}

async function routeCard(
  page: Page,
  conversationId: string,
  frame: { body: Buffer; contentType: string } = {
    body: FRAME,
    contentType: "image/jpeg",
  },
) {
  const frames: number[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-card`,
    (route) =>
      route.fulfill({
        json: { site: "news.example.com", live: true, changed: false },
      }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-frame`,
    (route) => {
      frames.push(Number(route.request().url().split("/").at(-2)));
      return route.fulfill({
        status: 200,
        contentType: frame.contentType,
        headers: { "Cache-Control": "no-store" },
        body: frame.body,
      });
    },
  );
  return frames;
}

/** 그 답이 띄운 열린 넘기기(로그인 밖) 하나를 돌려준다. `open()` 이 거짓이면 빈 목록이다. */
async function routeHandoff(
  page: Page,
  conversationId: string,
  executionId: number,
  open: () => boolean = () => true,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: !open()
          ? []
          : [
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

test("끝난 답을 다시 열면 요청 카드가 없고 그림을 부르지 않는다 @both", async ({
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

test("마지막 답의 로그인 카드가 열려 있으면 요청 카드 자리에 로그인 카드만 보이고, 상태 줄은 「로그인을 기다리는 중」 이고 누르면 그 카드로 간다 @both", async ({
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
    await expect(
      page.getByRole("banner").getByTestId("assistant-face"),
    ).toBeVisible();
  } else {
    await expect(page.getByTestId("header-assistant-name")).toHaveText(
      "브라우저 비서",
    );
    await expect(page.getByTestId("header-assistant-face")).toBeVisible();
  }
  await status.click();
  await expect(card).toBeInViewport();
});

test("앞 답의 열린 넘기기는 그 답의 요청 카드 자리에 보이고 상태 줄에는 보이지 않는다 @both", async ({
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

/** 처음 본 요청 카드의 실행 번호와 접기 시작을 기록한다. 접는 움직임은 짧아 끝난 뒤 읽지 않고 시작을 기록한다(test/browser/README.md 의 「독립성과 대기」). */
async function watchRequestCards(page: Page) {
  await page.addInitScript(() => {
    const seen = window as unknown as {
      requestCards?: string[];
      requestCardClosing?: boolean;
    };
    seen.requestCards = [];
    new MutationObserver(() => {
      for (const card of document.querySelectorAll<HTMLElement>(
        "[data-request-card]",
      )) {
        const id = card.dataset.requestCard ?? "";
        if (!seen.requestCards?.includes(id)) seen.requestCards?.push(id);
        if (card.dataset.closing === "true") seen.requestCardClosing = true;
      }
    }).observe(document, {
      subtree: true,
      childList: true,
      attributes: true,
      attributeFilter: ["data-closing"],
    });
  });
  return () =>
    page.evaluate(() => {
      const seen = window as unknown as {
        requestCards?: string[];
        requestCardClosing?: boolean;
      };
      return {
        cards: seen.requestCards ?? [],
        closing: seen.requestCardClosing === true,
      };
    });
}

test("넘기기를 마치면 이어 간 답은 카드를 새로 만들지 않고, 처음 요청 카드가 이어 간 답까지 끝난 뒤 접히며 사라진다 @both", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 확인해 줘",
  );
  // 이어 간 답도 브라우저를 쓴 답으로 만든다. 묶이지 않으면 그 답 아래에 카드가 따로 생기거나 처음 카드가 기다림을 마칠 때까지 남는다.
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId);
  let open = true;
  await routeHandoff(page, conversationId, executionId, () => open);
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs/*/close`,
    (route) => {
      open = false;
      return route.fulfill({ json: { result: "CONTINUE" } });
    },
  );
  const watched = await watchRequestCards(page);

  await page.goto(`/chat/${conversationId}`);
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(1);
  await answers
    .first()
    .getByTestId("request-card")
    .getByRole("button", { name: "다 했어요" })
    .click();
  // 「다 했어요」 가 보낸 이어 가는 글에 비서가 답한다(DECISION97).
  await expect(answers).toHaveCount(2);
  await expect(page.getByTestId("request-card")).toHaveCount(0);
  const seen = await watched();
  expect(seen.cards).toEqual([String(executionId)]);
  expect(seen.closing).toBe(true);
  await expect(answers.last().getByTestId("request-card")).toHaveCount(0);
  await expect(page.getByTestId("browser-card")).toHaveCount(0);
  await expect(page.locator("main")).not.toContainText("끝났어요");
});

test("맡긴 일의 로그인 카드는 그 일 카드 안에 보이고 맡긴 답 아래에 요청 카드를 따로 두지 않는다 @both", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "쇼핑 담당에게 맡겨 줘",
  );
  const handoffId = "0190f5b4-0000-7000-8000-0000000000ad";
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: [
          {
            handoffId,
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
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route) =>
      route.fulfill({
        json: {
          cards: [
            taskCardFixture({
              taskId: executionId + 1000,
              answerExecutionId: executionId,
              state: "NEEDS_ACTION",
              agent: {
                code: "shopping",
                name: "쇼핑 담당",
                icon: null,
                color: null,
              },
              startedAt: "2026-11-29T00:00:00Z",
              handoffIds: [handoffId],
            }),
          ],
          recheckAt: null,
        },
      }),
  );

  await page.goto(`/chat/${conversationId}`);
  const task = page.getByTestId("task-card");
  await expect(task.getByTestId("login-card")).toHaveCount(1);
  // 일 카드가 그 요청의 카드라 맡긴 답 아래에 요청 카드와 로그인 카드가 따로 뜨지 않는다(DECISION100).
  await expect(page.getByTestId("request-card")).toHaveCount(0);
  await expect(page.getByTestId("login-card")).toHaveCount(1);
});

test("비서가 브라우저를 쓰는 동안 카드의 그림은 카드 폭을 꽉 채우고 브라우저 화면 비율대로 높이를 잡는다 @both", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 읽어 줘",
  );
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId, {
    body: WIDE_FRAME,
    contentType: "image/png",
  });
  // 답이 끝난 뒤 승인한 화면 조작이 도는 중이라 카드는 일하는 중으로 열려 있다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) =>
      route.fulfill({
        json: [
          {
            actionId: "0190f5b4-0000-7000-8000-0000000000ad",
            connectorId: "browser",
            toolName: "browser_page_act",
            title: "화면 조작",
            risk: "WRITE",
            status: "EXECUTING",
            argsJson: "{}",
            resultText: null,
            errorCode: null,
            createdAt: "2026-12-07T00:00:00Z",
            expiresAt: "2026-12-08T00:00:00Z",
            grantAllowed: false,
            hiddenArgs: false,
            rootExecutionId: executionId,
          },
        ],
      }),
  );

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("browser-card");
  await expect(card.getByTestId("browser-card-image")).toBeVisible();
  const frame = card.getByTestId("browser-card-frame");
  // 그림을 받은 뒤 그림 비율(16:10)로 높이가 바뀌기를 기다린다.
  await expect
    .poll(async () => {
      const box = await frame.boundingBox();
      return box ? Math.round((box.width / box.height) * 100) / 100 : 0;
    })
    .toBeCloseTo(1.6, 1);
  const [frameBox, cardBox] = await Promise.all([
    frame.boundingBox(),
    card.boundingBox(),
  ]);
  // 카드 안쪽 여백(양쪽 12px)과 테두리만 빼고 폭을 꽉 채운다.
  expect(cardBox!.width - frameBox!.width).toBeLessThanOrEqual(28);
});

test("그 답이 본 화면이 다른 작업으로 바뀌면 카드는 그림 대신 「화면이 다른 작업으로 바뀌었어요」 를 보이고 눌러도 원격 화면을 열지 않는다 @both", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 읽어 줘",
  );
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId);
  let changed = false;
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-card`,
    (route) =>
      route.fulfill({
        json: { site: "news.example.com", live: !changed, changed },
      }),
  );
  // 답이 끝난 뒤 승인한 화면 조작이 도는 중이라 카드는 일하는 중으로 열려 있다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) =>
      route.fulfill({
        json: [
          {
            actionId: "0190f5b4-0000-7000-8000-0000000000ae",
            connectorId: "browser",
            toolName: "browser_page_act",
            title: "화면 조작",
            risk: "WRITE",
            status: "EXECUTING",
            argsJson: "{}",
            resultText: null,
            errorCode: null,
            createdAt: "2026-12-07T00:00:00Z",
            expiresAt: "2026-12-08T00:00:00Z",
            grantAllowed: false,
            hiddenArgs: false,
            rootExecutionId: executionId,
          },
        ],
      }),
  );

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("browser-card");
  const frame = card.getByTestId("browser-card-frame");
  await expect(card.getByTestId("browser-card-image")).toBeVisible();
  await expect(frame).toBeEnabled();
  await expect(card.getByTestId("browser-card-changed")).toHaveCount(0);

  // 카드는 2초마다 상태를 다시 읽는다. 다음 읽기부터 화면이 바뀌었다고 답한다.
  changed = true;
  await expect(card.getByTestId("browser-card-changed")).toHaveText(
    "화면이 다른 작업으로 바뀌었어요",
    { timeout: 10_000 },
  );
  await expect(card.getByTestId("browser-card-image")).toHaveCount(0);
  await expect(frame).toBeDisabled();
  await expect(page.getByTestId("browser-card-screen")).toHaveCount(0);
});

test("답 안 브라우저 카드의 보기 화면은 얇은 줄에 「비서가 쓰는 중이에요: 일 이름」 과 「닫기」, 「직접 할게요」 를 두고, 가져간 뒤에는 「돌려주기」 로 바뀌며, Esc 는 묻지 않고 닫고 일 이름 링크로 간 뒤 뒤로 가기는 앞 대화로 간다 @both", async ({
  page,
}, testInfo) => {
  const mobile = testInfo.project.name === "mobile";
  const fake = await fakeScreen(page);
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 읽어 줘",
  );
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId);
  const calls: { path: string; body: string | null }[] = [];
  for (const path of ["takeover", "give-back"])
    await page.route(`**/api/browser/${path}`, (route) => {
      calls.push({ path, body: route.request().postData() });
      return route.fulfill({ status: 204 });
    });
  // 답이 끝난 뒤 승인한 화면 조작이 도는 중이라 카드는 일하는 중으로 열려 있다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) =>
      route.fulfill({
        json: [
          {
            actionId: "0190f5b4-0000-7000-8000-0000000000af",
            connectorId: "browser",
            toolName: "browser_page_act",
            title: "화면 조작",
            risk: "WRITE",
            status: "EXECUTING",
            argsJson: "{}",
            resultText: null,
            errorCode: null,
            createdAt: "2026-12-07T00:00:00Z",
            expiresAt: "2026-12-08T00:00:00Z",
            grantAllowed: false,
            hiddenArgs: false,
            rootExecutionId: executionId,
          },
        ],
      }),
  );
  // 일 이름이 가리키는 다른 대화다. 테스트 사용자는 기본 대화 하나뿐이라 번호만 두고, 그 대화 읽기는 잠깐 실패로 답해
  // 없는 대화를 기본 대화로 돌려보내는 길을 타지 않게 한다.
  const other = { conversationId: "0190f5b4-0000-7000-8000-0000000000fe" };
  await page.route(
    `**/api/chat/conversations/${other.conversationId}`,
    (route) => route.fulfill({ status: 503, json: { code: "UNAVAILABLE" } }),
  );
  const work = {
    label: "쿠폰 찾기",
    conversationId: other.conversationId,
    handoffId: null,
  };

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("browser-card");
  await expect(card.getByTestId("browser-card-image")).toBeVisible();
  await card.getByTestId("browser-card-frame").click();
  const screen = page.getByTestId("browser-card-screen");
  await expect(screen).toBeVisible();
  await fake.push([
    ["frame", { data: SCREEN_FRAME, width: 400, height: 600 }],
    ["owner", { owner: "AGENT", human: null, work, more: 0 }],
  ]);
  const line = screen.getByTestId("screen-bar-line");
  const actions = screen.getByTestId("screen-bar-actions");
  // 도구 줄 없이 한 줄과 두 단추만 둔다(handoff-screen 스펙 REQ8)
  await expect(line).toHaveText("비서가 쓰는 중이에요: 쿠폰 찾기");
  await expect(screen.getByLabel("주소")).toHaveCount(0);
  await expect(
    actions.getByRole("button", { name: "닫기", exact: true }),
  ).toBeVisible();
  await expect(
    actions.getByRole("button", { name: "직접 할게요", exact: true }),
  ).toBeVisible();
  await expect(screen.getByRole("button", { name: "키보드" })).toHaveCount(0);

  // 보기 전용 화면을 누르면 묻고, Esc 는 묻지 않고 화면을 닫는다
  await screen.getByRole("img", { name: "내 브라우저 화면" }).click();
  await expect(screen.getByTestId("takeover-confirm")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(screen).toHaveCount(0);
  expect(calls).toEqual([]);
  // 접으면 초점은 화면을 연 그림 단추로 돌아간다
  await expect(card.getByTestId("browser-card-frame")).toBeFocused();

  // 다시 열어 가져가면 「직접 하는 중이에요」 와 「돌려주기」 로 바뀌고 휴대폰은 그림 단추가 보인다
  await card.getByTestId("browser-card-frame").click();
  await expect(screen).toBeVisible();
  await fake.push([
    ["frame", { data: SCREEN_FRAME, width: 400, height: 600 }],
    ["owner", { owner: "AGENT", human: null, work, more: 0 }],
  ]);
  await actions
    .getByRole("button", { name: "직접 할게요", exact: true })
    .click();
  await expect.poll(() => calls.map((call) => call.path)).toEqual(["takeover"]);
  await fake.push([
    ["owner", { owner: "HUMAN", human: "TAKEN", work: null, more: 0 }],
  ]);
  await expect(line).toHaveText("직접 하는 중이에요");
  await expect(
    actions.getByRole("button", { name: "돌려주기", exact: true }),
  ).toBeVisible();
  await expect(screen.getByRole("button", { name: "키보드" })).toHaveCount(
    mobile ? 1 : 0,
  );
  await expect(
    screen.getByRole("button", { name: "휴대폰에서 붙여넣기" }),
  ).toHaveCount(mobile ? 1 : 0);
  // 닫아도 돌려주지 않는다. 사람이 쥔 채로 남는다
  await page.keyboard.press("Escape");
  await expect(screen).toHaveCount(0);
  expect(calls.map((call) => call.path)).toEqual(["takeover"]);

  // 일 이름 링크로 다른 대화에 간 뒤 뒤로 가기 한 번은 앞 대화로 간다(이력 칸이 새 대화를 도로 빼지 않는다)
  await card.getByTestId("browser-card-frame").click();
  await expect(screen).toBeVisible();
  await fake.push([
    ["frame", { data: SCREEN_FRAME, width: 400, height: 600 }],
    ["owner", { owner: "AGENT", human: null, work, more: 0 }],
  ]);
  await line.getByRole("link", { name: "쿠폰 찾기" }).click();
  await expect(page).toHaveURL(new RegExp(`/chat/${other.conversationId}$`));
  await page.goBack();
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
});

test("답 안 브라우저 카드의 보기 화면도 한 줄 아래에 지금 화면의 사이트 주소를 작게 보이고, 화면 사건을 따라 바뀌며 정하지 못하면 「주소를 확인할 수 없어요」 를 보인다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 읽어 줘",
  );
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId);
  // 답이 끝난 뒤 승인한 화면 조작이 도는 중이라 카드는 일하는 중으로 열려 있다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) =>
      route.fulfill({
        json: [
          {
            actionId: "0190f5b4-0000-7000-8000-0000000000b0",
            connectorId: "browser",
            toolName: "browser_page_act",
            title: "화면 조작",
            risk: "WRITE",
            status: "EXECUTING",
            argsJson: "{}",
            resultText: null,
            errorCode: null,
            createdAt: "2026-12-07T00:00:00Z",
            expiresAt: "2026-12-08T00:00:00Z",
            grantAllowed: false,
            hiddenArgs: false,
            rootExecutionId: executionId,
          },
        ],
      }),
  );
  const work = { label: "쿠폰 찾기", conversationId, handoffId: null };

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("browser-card");
  await expect(card.getByTestId("browser-card-image")).toBeVisible();
  await card.getByTestId("browser-card-frame").click();
  const screen = page.getByTestId("browser-card-screen");
  await expect(screen).toBeVisible();
  await fake.push([
    ["frame", { data: SCREEN_FRAME, width: 400, height: 600 }],
    ["owner", { owner: "AGENT", human: null, work, more: 0 }],
  ]);
  const bar = screen.getByTestId("screen-bar");
  await expect(bar.getByTestId("screen-bar-line")).toHaveText(
    "비서가 쓰는 중이에요: 쿠폰 찾기",
  );
  // 첫 화면 사건 전에는 비워 둔다. 열 때마다 「주소를 확인할 수 없어요」 가 깜박이지 않게 한다(handoff-screen 설계 「웹의 비서 글(4번)」)
  await expect(bar.getByTestId("screen-bar-site")).toHaveCount(0);

  const page1 = {
    title: "쿠폰",
    url: "https://shop.example.com/coupons",
    attached: false,
  };
  await fake.push([["screen", { ...page1, site: "example.com" }]]);
  await expect(bar.getByTestId("screen-bar-site")).toHaveText("example.com");
  // 비서 글이 없는 화면이라 넘기기 종류와 「비서의 안내」 는 붙지 않는다
  await expect(bar.getByTestId("screen-bar-kind")).toHaveCount(0);
  await expect(bar.getByTestId("screen-bar-guide-label")).toHaveCount(0);

  // 비서가 다른 사이트로 옮겨 가면 주소도 따라 바뀐다(스펙 DECISION30)
  await fake.push([
    [
      "screen",
      {
        title: "결제",
        url: "https://pay.example.org/",
        attached: false,
        site: "example.org",
      },
    ],
  ]);
  await expect(bar.getByTestId("screen-bar-site")).toHaveText("example.org");

  // 서버가 등록 도메인을 정하지 못하면 같은 자리에 대신하는 글을 보인다(설계 DECISION10)
  await fake.push([
    [
      "screen",
      { title: "내부", url: "http://intranet/", attached: false, site: null },
    ],
  ]);
  await expect(bar.getByTestId("screen-bar-site")).toHaveText(
    "주소를 확인할 수 없어요",
  );
});

test("보기 화면의 한 줄과 단추는 owner 사건을 따라 바뀌고, 사람이 쥐지 않은 동안 누름은 원격에 가지 않으며, 부탁받은 일의 「다 했어요」 와 늦게 온 돌려주기 응답을 다룬다 @both", async ({
  page,
}) => {
  // 없앤 「내 브라우저」 화면의 위 띠 테스트를 보기 화면의 얇은 줄로 옮겼다(handoff-screen 설계 2번, browser-lock 스펙 REQ1)
  const fake = await fakeScreen(page);
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 읽어 줘",
  );
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId);
  const finished: string[] = [];
  await page.route("**/api/handoffs/*/finish", (route) => {
    finished.push(new URL(route.request().url()).pathname);
    // 두 번째는 다른 곳에서 먼저 마쳐 없는 카드다
    return finished.length > 1
      ? route.fulfill({
          status: 404,
          json: { code: "CONVERSATION_NOT_FOUND", message: "" },
        })
      : route.fulfill({ json: { result: "CONTINUE", siteName: null } });
  });
  let releaseGiveBack: () => void = () => {};
  const givenBack = new Promise<void>((resolve) => (releaseGiveBack = resolve));
  await page.route("**/api/browser/give-back", async (route) => {
    await givenBack;
    await route.fulfill({ status: 204 });
  });
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) =>
      route.fulfill({
        json: [
          {
            actionId: "0190f5b4-0000-7000-8000-0000000000b0",
            connectorId: "browser",
            toolName: "browser_page_act",
            title: "화면 조작",
            risk: "WRITE",
            status: "EXECUTING",
            argsJson: "{}",
            resultText: null,
            errorCode: null,
            createdAt: "2026-12-07T00:00:00Z",
            expiresAt: "2026-12-08T00:00:00Z",
            grantAllowed: false,
            hiddenArgs: false,
            rootExecutionId: executionId,
          },
        ],
      }),
  );
  const card = "0190f5b4-0000-7000-8000-0000000000c1";
  const mice = () => fake.inputs.filter((input) => input.type === "mouse");

  await page.goto(`/chat/${conversationId}`);
  const browserCard = page.getByTestId("browser-card");
  await browserCard.getByTestId("browser-card-frame").click();
  const screen = page.getByTestId("browser-card-screen");
  await expect(screen).toBeVisible();
  const image = screen.getByRole("img", { name: "내 브라우저 화면" });
  const line = screen.getByTestId("screen-bar-line");
  const actions = screen.getByTestId("screen-bar-actions");
  const quick = { timeout: 2_000 };

  // 승인한 작업 중이면 「닫기」 만 있고 눌러도 묻지 않는다
  await fake.push([
    ["frame", { data: SCREEN_FRAME, width: 400, height: 600 }],
    [
      "owner",
      {
        owner: "APPROVED",
        human: null,
        work: { label: "결제", conversationId: null, handoffId: null },
        more: 0,
      },
    ],
  ]);
  await expect(line).toHaveText(
    "승인한 작업을 마무리하는 중이에요: 결제",
    quick,
  );
  await expect(actions.getByRole("button")).toHaveText(["닫기"]);
  await image.click();
  await expect(screen.getByTestId("takeover-confirm")).toHaveCount(0);

  // 아무도 쓰지 않으면 보기 전용이고, 누르면 묻기만 하고 원격에 보내지 않는다
  await fake.push([
    ["owner", { owner: "NONE", human: null, work: null, more: 0 }],
  ]);
  await expect(line).toHaveText("보기 전용이에요", quick);
  await expect(
    actions.getByRole("button", { name: "직접 할게요", exact: true }),
  ).toBeVisible();
  await image.click();
  const confirm = screen.getByTestId("takeover-confirm");
  await expect(confirm).toContainText("직접 하는 동안 에이전트는 기다려요.");
  await confirm.getByRole("button", { name: "계속 볼게요" }).click();
  await expect(confirm).toHaveCount(0);
  expect(mice()).toEqual([]);

  // 부탁받은 일이면 「다 했어요」 가 그 카드를 마치고, 이미 마친 일이면 문장으로 알린다
  await fake.push([
    [
      "owner",
      {
        owner: "HUMAN",
        human: "HANDED",
        work: { label: "쿠팡 로그인", conversationId: null, handoffId: card },
        more: 1,
      },
    ],
  ]);
  await expect(line).toHaveText(
    "비서가 부탁한 일을 하는 중이에요: 쿠팡 로그인 외 1건",
    quick,
  );
  const done = actions.getByRole("button", { name: "다 했어요", exact: true });
  await done.click();
  await expect.poll(() => finished).toEqual([`/api/handoffs/${card}/finish`]);
  await done.click();
  await expect(screen.getByRole("alert")).toContainText("이미 마친 일이에요.");

  // 가져온 차례면 누름이 원격으로 간다
  await fake.push([
    ["owner", { owner: "HUMAN", human: "TAKEN", work: null, more: 0 }],
  ]);
  await expect(line).toHaveText("직접 하는 중이에요", quick);
  await image.click();
  await expect.poll(() => mice().length).toBeGreaterThan(0);

  // 돌려주기 응답보다 이어 간 일의 owner 사건이 먼저 오면 그 사건의 줄을 덮지 않는다
  await actions.getByRole("button", { name: "돌려주기", exact: true }).click();
  await fake.push([
    [
      "owner",
      {
        owner: "AGENT",
        human: null,
        work: {
          label: "깃허브 이슈 등록",
          conversationId: null,
          handoffId: null,
        },
        more: 0,
      },
    ],
  ]);
  await expect(line).toHaveText(
    "비서가 쓰는 중이에요: 깃허브 이슈 등록",
    quick,
  );
  releaseGiveBack();
  await expect(
    actions.getByRole("button", { name: "직접 할게요", exact: true }),
  ).toBeEnabled();
  await expect(line).toHaveText("비서가 쓰는 중이에요: 깃허브 이슈 등록");
});
