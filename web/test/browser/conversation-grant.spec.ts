import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

const ACTION_ID = "1f0e0d0c-0b0a-4908-8706-050403020100";

type Action = Record<string, unknown> & { status: string };

function action(overrides: Record<string, unknown> = {}): Action {
  return {
    actionId: ACTION_ID,
    connectorId: "demo-notes",
    toolName: "write_note",
    title: "메모 쓰기",
    risk: "WRITE",
    status: "PENDING",
    argsJson: JSON.stringify({ title: "장보기" }),
    resultText: null,
    errorCode: null,
    createdAt: "2026-09-30T12:00:00Z",
    expiresAt: "2026-10-01T12:00:00Z",
    grantAllowed: true,
    hiddenArgs: false,
    conversationGrantAllowed: true,
    ...overrides,
  };
}

/** 승인 줄 읽기를 대역한 대화를 연다. 사건 연결은 붙잡아 둬 다시 읽기를 테스트가 정한다. */
async function openWith(page: Page, label: string, first: Action[]) {
  const created = await page.request.post("/api/chat", {
    data: { text: `${label} ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  const state = { actions: first };
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route: Route) => route.fulfill({ json: state.actions }),
  );
  await page.goto(`/chat/${conversationId}`);
  return { conversationId, state };
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("밖으로 나가는 동작과 가려진 내용이 있는 줄에는 이 대화에서 계속 허용 단추가 없다 @both", async ({
  page,
}) => {
  const { state } = await openWith(page, "대화 허락 불가", [
    action({ conversationGrantAllowed: false, grantAllowed: false }),
  ]);
  await expect(page.getByTestId("approval-approve")).toBeVisible();
  await expect(page.getByTestId("approval-conversation-grant")).toHaveCount(0);

  state.actions = [action({ hiddenArgs: true, grantAllowed: false })];
  await page.reload();
  await expect(page.getByTestId("approval-hidden-args")).toBeVisible();
  await expect(page.getByTestId("approval-conversation-grant")).toHaveCount(0);
});

test("대화 허락을 받을 수 있는 줄이어도 이 대화에서 계속 허용 단추를 보이지 않는다 @both", async ({
  page,
}) => {
  await openWith(page, "대화 허락 가능", [action()]);
  await expect(page.getByTestId("approval-approve")).toBeVisible();
  await expect(page.getByTestId("approval-conversation-grant")).toHaveCount(0);
});
