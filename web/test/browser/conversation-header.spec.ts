import { expect, setSession, test } from "./fixtures.ts";
import {
  archiveConversation,
  clearPrimary,
  relabelExecution,
  usePrimary,
} from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 기본 대화에서 기본 비서의 이름을 머리 줄과 답에 어떻게 표시하는지 본다(docs/features/connectors/chat-service-connection/spec.md 의 REQ13).
 *
 * <p>이름을 지은 기본 비서는 넓은 화면의 머리 줄에 이름을 보인다. 기본 비서의 답에서는 이름을 빼고 다른 에이전트와 보관함 대화의 답에는 이름을 보인다. 지난 `@` 맡김은
 * 화면으로 만들 수 없어 실행 하나를 test-support 경로로 다른 에이전트의 것으로 바꾼다.
 */

async function createAgent(page: Page, name: string): Promise<string> {
  const created = await page.request.post("/api/agents", { data: { name } });
  expect(created.status()).toBe(201);
  return ((await created.json()) as { code: string }).code;
}

test("기본 비서의 이름은 넓은 화면의 머리 줄에 보이고 기본 대화의 답에서는 빠진다", async ({
  page,
  context,
  isolatedMember,
}, testInfo) => {
  await setSession(context, isolatedMember);
  const chief = await createAgent(page, "이름 검사 비서");
  const shopper = await createAgent(page, "이름 검사 쇼핑");
  await usePrimary(isolatedMember.email, chief);
  try {
    const started = await page.request.post("/api/chat", {
      data: { text: "안녕", agentCode: chief },
    });
    expect(started.ok()).toBeTruthy();
    const { conversationId } = (await started.json()) as {
      conversationId: string;
    };
    const mentioned = await page.request.post("/api/chat", {
      data: { conversationId, text: "운동화 찾아줘" },
    });
    const { executionId } = (await mentioned.json()) as { executionId: number };
    await relabelExecution(isolatedMember.email, executionId, shopper);

    await page.goto(`/chat/${conversationId}`);
    const answers = page.getByTestId("assistant-message");
    await expect(answers).toHaveCount(2);
    await expect(answers.first().getByTestId("answer-agent-name")).toHaveCount(0);
    await expect(answers.first().getByTestId("agent-badge")).toHaveCount(0);
    await expect(answers.last().getByTestId("answer-agent-name")).toHaveText(
      "이름 검사 쇼핑",
    );
    if (testInfo.project.name !== "mobile") {
      await expect(page.getByTestId("conversation-status")).toHaveCount(1);
      await expect(page.getByTestId("header-assistant-name")).toBeVisible();
      await expect(page.getByTestId("header-assistant-name")).toHaveText("이름 검사 비서");
    }

    // 보관함 대화는 지금처럼 머리 줄과 답에 이름이 있다.
    await archiveConversation(conversationId, isolatedMember.email);
    await page.goto(`/chat/${conversationId}`);
    await expect(answers).toHaveCount(2);
    await expect(answers.first().getByTestId("answer-agent-name")).toHaveText(
      "이름 검사 비서",
    );
    await expect(page.getByTestId("conversation-status")).toHaveCount(0);
  } finally {
    await clearPrimary(isolatedMember.email);
    for (const code of [shopper, chief]) {
      const removed = await page.request.delete(`/api/agents/${code}`);
      expect(removed.status()).toBe(204);
    }
  }
});
