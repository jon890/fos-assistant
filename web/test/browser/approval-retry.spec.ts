import { conversationIdOf, expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

/**
 * 시스템이 실행하지 못한 승인의 대화 카드와 「다시 시도」, 「닫기」, 보드에서 들어온 `?retry=` 를 본다
 * (docs/features/agent/work-tree/spec.md 의 REQ8, DECISION17, design.md 의 「실행하지 못한 승인」).
 *
 * <p>대화와 답은 실제 Control Plane 과 가짜 Hermes 로 만든다. 승인 줄과 작업 트리, 확인 응답은 대역으로 준다. 어떤 줄이 실행하지 못한 승인이
 * 되는지와 확인 API 는 backend 통합 테스트(`WorkTreeServiceTest`, `ConnectorActionControllerTest`)가 본다. 휴대폰 폭은 360px 로 줄여 본다.
 */

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

const ACTION_ID = "0f0e0d0c-0b0a-4908-8706-0504030201c1";

type Sent = { text: string; reply: { messageId: number } | null };

/** 기본 대화에 질문 하나를 보내 답을 저장하고, 그 대화 번호와 답의 실행 번호, 메시지 번호를 돌려준다 */
async function roomWithAnswer(page: Page) {
  await page.goto("/new");
  await page
    .getByRole("textbox", { name: "메시지" })
    .fill(`실행하지 못한 승인 ${Date.now()}`);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0);
  const conversationId = conversationIdOf(page.url());
  const response = await page.request.get(
    `/api/chat/conversations/${conversationId}/messages/page`,
  );
  const { messages } = (await response.json()) as {
    messages: { id: number; role: string; executionId: number | null }[];
  };
  const answer = messages.find((message) => message.role === "ASSISTANT")!;
  return {
    conversationId,
    executionId: answer.executionId!,
    messageId: answer.id,
  };
}

function action(
  errorCode: string,
  rootExecutionId: number | null,
  acknowledgedAt: string | null = null,
) {
  return {
    actionId: ACTION_ID,
    connectorId: "demo-notes",
    toolName: "write_note",
    title: "메모 쓰기",
    risk: "WRITE",
    status: "REJECTED",
    argsJson: JSON.stringify({ title: "장보기" }),
    resultText: null,
    errorCode,
    createdAt: "2026-12-04T03:00:00Z",
    expiresAt: null,
    grantAllowed: true,
    hiddenArgs: false,
    conversationGrantAllowed: true,
    contentDraft: null,
    financial: null,
    acknowledgedAt,
    rootExecutionId,
  };
}

function waitingApproval(refusal: string, retry: boolean, chat: unknown) {
  return {
    key: `approval:${ACTION_ID}`,
    kind: "APPROVAL",
    column: "WAITING",
    title: "메모 쓰기",
    agent: null,
    changedAt: "2026-12-04T03:00:00Z",
    now: {
      wait: "APPROVAL",
      need: null,
      label: "메모 쓰기",
      progress: null,
      done: null,
      total: null,
      dueAt: null,
      refusal,
      retry,
    },
    steps: [],
    chat,
    elsewhere: false,
    ended: false,
    files: [],
  };
}

/**
 * 승인 줄, 작업 트리, 확인 API 를 대역한다. 확인하면 승인 줄이 확인한 줄로 바뀌고 작업 트리에서 빠진다. 보낸 글은 실제 서버로 보내고
 * 그 본문을 모은다.
 */
async function routeRetry(
  page: Page,
  errorCode: string,
  retry: boolean,
  place: { conversationId: string; executionId: number } | null,
) {
  const state = { acknowledged: 0, sent: [] as Sent[] };
  await page.route(
    "**/api/chat/conversations/*/connector-actions",
    (route: Route) =>
      route.fulfill({
        json: [
          action(
            errorCode,
            place?.executionId ?? null,
            state.acknowledged > 0 ? "2026-12-04T04:00:00Z" : null,
          ),
        ],
      }),
  );
  await page.route("**/api/work-tree", (route: Route) =>
    route.fulfill({
      json: {
        waiting:
          state.acknowledged > 0
            ? []
            : [
                waitingApproval(
                  errorCode,
                  retry,
                  place && { ...place, messageId: null, card: null },
                ),
              ],
        running: [],
      },
    }),
  );
  await page.route(
    `**/api/connector-actions/${ACTION_ID}/acknowledge`,
    (route: Route) => {
      state.acknowledged += 1;
      return route.fulfill({
        json: action(
          errorCode,
          place?.executionId ?? null,
          "2026-12-04T04:00:00Z",
        ),
      });
    },
  );
  await page.route("**/api/chat/stream", (route: Route) => {
    const body = route.request().postDataJSON() as Sent;
    state.sent.push({ text: body.text, reply: body.reply });
    return route.continue();
  });
  return state;
}

test("대화의 실행하지 못한 승인 카드는 까닭과 다시 시도, 닫기를 보이고, 다시 시도는 그 답에 답장으로 다시 해 달라는 글을 보낸 뒤 카드를 닫는다", async ({
  page,
}) => {
  const room = await roomWithAnswer(page);
  const state = await routeRetry(page, "connection_changed", true, room);
  await page.reload();

  const card = page.getByTestId("unexecuted-approval");
  await expect(card).toBeVisible();
  await expect(card.getByTestId("unexecuted-reason")).toHaveText(
    "연결이 바뀌어 실행하지 않았어요",
  );
  await expect(card).toContainText("메모 쓰기");
  await expect(card.getByRole("button", { name: "닫기" })).toBeVisible();
  await card.getByRole("button", { name: "다시 시도" }).click();

  await expect(page.getByTestId("user-message").last()).toContainText(
    `실행하지 못한 "메모 쓰기"(장보기)을 다시 해 줘`,
  );
  await expect(card).toHaveCount(0);
  expect(state.acknowledged).toBe(1);
  expect(state.sent).toEqual([
    {
      text: `실행하지 못한 "메모 쓰기"(장보기)을 다시 해 줘`,
      reply: expect.objectContaining({ messageId: room.messageId }),
    },
  ]);
});

test("정책이 막은 승인 카드는 다시 시도 없이 닫기만 있고 닫으면 흐름에서 빠진다", async ({
  page,
}) => {
  const room = await roomWithAnswer(page);
  const state = await routeRetry(page, "policy_denied", false, room);
  await page.reload();

  const card = page.getByTestId("unexecuted-approval");
  await expect(card.getByTestId("unexecuted-reason")).toHaveText(
    "정책상 실행할 수 없어요",
  );
  await expect(card.getByRole("button", { name: "다시 시도" })).toHaveCount(0);
  await card.getByRole("button", { name: "닫기" }).click();
  await expect(card).toHaveCount(0);
  expect(state.acknowledged).toBe(1);
  expect(state.sent).toEqual([]);
});

test("보드의 다시 시도는 기본 대화로 가서 주소의 값을 지우고 가려진 글로 막힌 승인을 가려지는 내용 없이 다시 해 달라고 한 번 보낸다", async ({
  page,
}) => {
  await roomWithAnswer(page);
  // 기본 대화 밖 승인이라 답장 없이 보낸다.
  const state = await routeRetry(page, "hidden_args", true, null);
  await page.goto("/todo");

  const board = page
    .getByTestId("todo-waiting")
    .locator(`[data-key="approval:${ACTION_ID}"]`);
  await expect(board.getByTestId("work-failed")).toContainText(
    "다 보이지 않는 내용이 있어 실행하지 않았어요",
  );
  await board.getByRole("link", { name: "다시 시도" }).click();

  await expect(page).toHaveURL(/\/chat\/[0-9a-f-]+$/);
  await expect(page.getByTestId("user-message").last()).toContainText(
    `실행하지 못한 "메모 쓰기"(장보기)을 다시 해 줘 가려지는 내용 없이`,
  );
  await expect.poll(() => state.acknowledged).toBe(1);
  expect(state.sent).toEqual([
    {
      text: `실행하지 못한 "메모 쓰기"(장보기)을 다시 해 줘 가려지는 내용 없이`,
      reply: null,
    },
  ]);
  await expect(page.getByTestId("unexecuted-approval")).toHaveCount(0);
});

test("그 일이 아직 돌고 있어 서버가 다시 시도를 막은 승인은 대화 카드에 닫기만 있다", async ({
  page,
}) => {
  const room = await roomWithAnswer(page);
  await routeRetry(page, "not_executable", false, room);
  // 「다시 시도」 를 보일지는 작업 트리 응답으로 정하므로 그 응답이 온 뒤에 본다(rule-60).
  const tree = page.waitForResponse(
    (response) => new URL(response.url()).pathname === "/api/work-tree",
  );
  await page.reload();
  await tree;

  const card = page.getByTestId("unexecuted-approval");
  await expect(card.getByTestId("unexecuted-reason")).toHaveText(
    "실행하지 못했어요",
  );
  await expect(card.getByRole("button", { name: "닫기" })).toBeVisible();
  await expect(card.getByRole("button", { name: "다시 시도" })).toHaveCount(0);
});
