import { conversationIdOf, expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

/**
 * 시스템이 실행하지 못한 승인의 대화 카드와 「다시 시도」, 「닫기」, 보드에서 들어온 `?retry=` 를 본다
 * (docs/features/agent/work-tree/spec.md 의 REQ8, DECISION17, docs/features/admin/eval-screen-actions/design.md 의 「다시 시도」 와 REQ6).
 *
 * <p>대화와 답은 실제 Control Plane 과 가짜 Hermes 로 만든다. 승인 줄과 작업 트리, 확인 응답은 대역으로 준다. 「다시 시도」 는 화면이 글을 만들지 않고
 * 서버의 다시 시도 API 하나를 부르는지 본다. 그 API 의 대역은 서버가 하는 일처럼 다시 시도 글을 실제 대기 줄에 넣고 응답한다. 글 모양과 답장 대상,
 * 줄 닫기는 backend 테스트(`ApprovalRetryTextTest`, `ApprovalRetriesTest`)가 본다. 휴대폰 폭은 360px 로 줄여 본다.
 */

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

const ACTION_ID = "0f0e0d0c-0b0a-4908-8706-0504030201c1";

/** 다시 시도 API 가 받은 본문이다 */
type RetryCall = { conversationId: string };

/** 다시 시도 API 대역이 할 일이다. 서버처럼 글을 대기 줄에 넣거나, 다시 시도할 수 없다고 거절하거나, 실제 서버로 보낸다 */
type RetryServer =
  | { kind: "queue"; text: string; replyMessageId: number | null }
  | { kind: "refuse" }
  | { kind: "real" };

/** 기본 대화에 질문 하나를 보내 답을 저장하고, 그 대화 번호와 답의 실행 번호, 메시지 번호를 돌려준다 */
async function roomWithAnswer(page: Page) {
  await page.goto("/");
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
 * 승인 줄, 작업 트리, 확인 API, 다시 시도 API 를 대역한다. 확인하거나 다시 시도하면 승인 줄이 확인한 줄로 바뀌고 작업 트리에서 빠진다.
 * 화면이 글을 직접 보내는지 보려고 보통 보내기와 대기 줄 쓰기의 본문도 모은다.
 */
async function routeRetry(
  page: Page,
  errorCode: string,
  retry: boolean,
  place: { conversationId: string; executionId: number } | null,
  server: RetryServer = { kind: "refuse" },
) {
  const state = {
    acknowledged: 0,
    retried: 0,
    calls: [] as RetryCall[],
    sent: [] as unknown[],
  };
  const closed = () => state.acknowledged + state.retried > 0;
  const row = () =>
    action(
      errorCode,
      place?.executionId ?? null,
      closed() ? "2026-12-04T04:00:00Z" : null,
    );
  await page.route(
    "**/api/chat/conversations/*/connector-actions",
    (route: Route) => route.fulfill({ json: [row()] }),
  );
  await page.route("**/api/work-tree", (route: Route) =>
    route.fulfill({
      json: {
        waiting: closed()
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
      return route.fulfill({ json: row() });
    },
  );
  await page.route(
    `**/api/work-tree/approvals/${ACTION_ID}/retry`,
    async (route: Route) => {
      const call = route.request().postDataJSON() as RetryCall;
      state.calls.push(call);
      if (server.kind === "real") return route.continue();
      if (server.kind === "refuse")
        return route.fulfill({
          status: 409,
          json: {
            code: "CONNECTOR_ACTION_NOT_RETRYABLE",
            message:
              "이 승인은 지금 다시 시도할 수 없어요. 닫기를 눌러 주세요.",
          },
        });
      // 서버가 하는 일처럼 다시 시도 글을 그 대화의 실제 대기 줄에 넣는다. 쉬는 대화면 서버가 곧 그 글로 turn 을 연다.
      const queued = await page.request.post(
        `/api/chat/conversations/${call.conversationId}/pending`,
        {
          data: {
            text: server.text,
            steer: false,
            ...(server.replyMessageId === null
              ? {}
              : { replyMessageId: server.replyMessageId }),
          },
        },
      );
      expect(
        queued.ok(),
        `대기 줄에 넣지 못했다: ${queued.status()}`,
      ).toBeTruthy();
      const { added } = (await queued.json()) as { added: { id: number } };
      state.retried += 1;
      return route.fulfill({ json: { pendingId: added.id, action: row() } });
    },
  );
  // 화면이 스스로 보내는 글이다. 다시 시도 글은 서버가 넣으므로 비어 있어야 한다. 대역이 넣는 대기 글은 page.request 라 여기 걸리지 않는다.
  await page.route("**/api/chat/stream", (route: Route) => {
    state.sent.push(route.request().postDataJSON());
    return route.continue();
  });
  await page.route("**/api/chat/conversations/*/pending", (route: Route) => {
    if (route.request().method() === "POST")
      state.sent.push(route.request().postDataJSON());
    return route.continue();
  });
  return state;
}

test("다시 시도는 서버가 허락한 승인에만 있고 한 번만 보내며 거절되면 까닭을 보인다 @both", async ({
  page,
}, testInfo) => {
  await test.step("정책이 막은 승인 카드는 다시 시도 없이 닫기만 있고 닫으면 흐름에서 빠진다", async () => {
    const room = await roomWithAnswer(page);
    const state = await routeRetry(page, "policy_denied", false, room);
    await page.reload();

    const card = page.getByTestId("unexecuted-approval");
    await expect(card.getByTestId("unexecuted-reason")).toHaveText(
      "정책상 실행할 수 없어요",
    );
    await expect(card.getByRole("button", { name: "다시 시도" })).toHaveCount(
      0,
    );
    await card.getByRole("button", { name: "닫기" }).click();
    await expect(card).toHaveCount(0);
    expect(state.acknowledged).toBe(1);
    expect(state.sent).toEqual([]);
  });

  await test.step("그 일이 아직 돌고 있어 서버가 다시 시도를 막은 승인은 대화 카드에 닫기만 있다", async () => {
    await startNextCondition(page);
    const room = await roomWithAnswer(page);
    await routeRetry(page, "not_executable", false, room);
    // 「다시 시도」 를 보일지는 작업 트리 응답으로 정하므로 그 응답이 온 뒤에 본다(rule-59).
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
    await expect(card.getByRole("button", { name: "다시 시도" })).toHaveCount(
      0,
    );
  });

  await test.step("대화 카드의 다시 시도는 서버의 다시 시도 API 를 그 대화로 한 번 부르고, 서버가 넣은 다시 시도 글과 그 답이 보이며 카드가 닫힌다", async () => {
    await startNextCondition(page);
    const room = await roomWithAnswer(page);
    const text = `실행하지 못한 "메모 쓰기"(장보기)을 다시 해 줘`;
    const state = await routeRetry(page, "connection_changed", true, room, {
      kind: "queue",
      text,
      replyMessageId: room.messageId,
    });
    await page.reload();

    const card = page.getByTestId("unexecuted-approval");
    await expect(card).toBeVisible();
    await expect(card.getByTestId("unexecuted-reason")).toHaveText(
      "연결이 바뀌어 실행하지 않았어요",
    );
    await expect(card).toContainText("메모 쓰기");
    await expect(card.getByRole("button", { name: "닫기" })).toBeVisible();
    await card.getByRole("button", { name: "다시 시도" }).click();

    await expect(page.getByTestId("user-message").last()).toContainText(text);
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    await expect(card).toHaveCount(0);
    expect(state.calls).toEqual([{ conversationId: room.conversationId }]);
    // 글은 서버가 넣고 줄도 서버가 닫는다. 화면은 글을 보내지 않고 확인 API 도 부르지 않는다.
    expect(state.sent).toEqual([]);
    expect(state.acknowledged).toBe(0);
    // 다시 시도 글은 그 승인을 낸 답에 대한 답장이라 저장된 이력에서 그 답을 가리키는 인용 상자가 붙는다.
    await page.reload();
    // 인용 상자는 말풍선 위 형제라 그 메시지 줄에서 찾는다.
    const retried = page.locator("li[data-message-id]").filter({
      has: page.getByTestId("user-message").filter({ hasText: text }),
    });
    await expect(retried.getByTestId("reply-box")).toHaveCount(1);
    await retried.getByTestId("reply-box").click();
    await expect(
      page.locator(`[data-message-id="${room.messageId}"]`),
    ).toHaveAttribute("data-highlight", "true");
  });

  await test.step("보드의 다시 시도는 기본 대화로 가서 주소의 값을 지우고 그 기본 대화로 서버의 다시 시도 API 를 한 번 부른다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    const room = await roomWithAnswer(page);
    // 기본 대화 밖 승인이라 서버가 답장 없이 넣는다.
    const text = `실행하지 못한 "메모 쓰기"(장보기)을 다시 해 줘 가려지는 내용 없이`;
    const state = await routeRetry(page, "hidden_args", true, null, {
      kind: "queue",
      text,
      replyMessageId: null,
    });
    await page.goto("/todo");

    const board = page
      .getByTestId("todo-waiting")
      .locator(`[data-key="approval:${ACTION_ID}"]`);
    await expect(board.getByTestId("work-failed")).toContainText(
      "다 보이지 않는 내용이 있어 실행하지 않았어요",
    );
    await board.getByRole("link", { name: "다시 시도" }).click();

    await expect(page).toHaveURL(/\/chat\/[0-9a-f-]+$/);
    await expect(page.getByTestId("user-message").last()).toContainText(text);
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    expect(state.calls).toEqual([{ conversationId: room.conversationId }]);
    expect(state.sent).toEqual([]);
    expect(state.acknowledged).toBe(0);
    await expect(page.getByTestId("unexecuted-approval")).toHaveCount(0);
  });

  await test.step("서버가 다시 시도할 수 없다고 거절하면 카드에 닫기를 눌러 달라는 안내가 보이고 글이 가지 않으며 카드가 남는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    const room = await roomWithAnswer(page);
    const state = await routeRetry(page, "connection_changed", true, room, {
      kind: "refuse",
    });
    await page.reload();

    const card = page.getByTestId("unexecuted-approval");
    await card.getByRole("button", { name: "다시 시도" }).click();

    await expect(card).toContainText(
      "이 승인은 지금 다시 시도할 수 없어요. 닫기를 눌러 주세요.",
    );
    expect(state.calls).toEqual([{ conversationId: room.conversationId }]);
    expect(state.sent).toEqual([]);
    await expect(page.getByTestId("user-message")).toHaveCount(1);
    await expect(card.getByRole("button", { name: "닫기" })).toBeVisible();
  });

  await test.step("다시 시도 요청이 실제 서버까지 가서 그 승인을 찾지 못하면 다시 눌러 달라는 안내가 보이고 글이 가지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    const room = await roomWithAnswer(page);
    // 승인 줄은 대역이라 실제 서버에는 없다. 웹 서버 라우트를 거쳐 Control Plane 이 거절하는 길을 본다.
    const state = await routeRetry(page, "connection_changed", true, room, {
      kind: "real",
    });
    await page.reload();

    const card = page.getByTestId("unexecuted-approval");
    const answered = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname ===
        `/api/work-tree/approvals/${ACTION_ID}/retry`,
    );
    await card.getByRole("button", { name: "다시 시도" }).click();
    expect((await answered).status()).toBe(404);

    await expect(card).toContainText(
      "다시 해 달라는 글을 보내지 못했어요. 잠시 뒤 다시 눌러 주세요.",
    );
    expect(state.calls).toEqual([{ conversationId: room.conversationId }]);
    expect(state.sent).toEqual([]);
    await expect(page.getByTestId("user-message")).toHaveCount(1);
  });
});
