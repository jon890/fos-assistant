import { expect, setSession, test } from "./fixtures.ts";
import {
  archiveConversation,
  clearPrimary,
  relabelExecution,
  usePrimary,
} from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 기본 대화에서 기본 비서의 이름을 그리지 않는 것을 본다(docs/features/connectors/chat-service-connection/spec.md 의 REQ13).
 *
 * <p>기본 대화의 머리 줄, 기본 비서의 답, 맡김 줄의 앞 이름이 빠지고, 다른 에이전트의 답과 보관함 대화는 그대로다. 지난 `@` 맡김은
 * 화면으로 만들 수 없어 실행 하나를 test-support 경로로 다른 에이전트의 것으로 바꾼다.
 */

async function createAgent(page: Page, name: string): Promise<string> {
  const created = await page.request.post("/api/agents", { data: { name } });
  expect(created.status()).toBe(201);
  return ((await created.json()) as { code: string }).code;
}

test("기본 대화는 기본 비서의 이름표와 이름을 그리지 않고 다른 에이전트의 답과 보관함 대화는 이름을 그린다", async ({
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
      await expect(page.getByTestId("header-presence")).toHaveCount(1);
      // 넓은 화면 머리 줄은 가운데에 지은 이름을 보이고, 에이전트 이름 줄은 없다(assistant-presence spec REQ3).
      await expect(page.getByTestId("header-assistant-name")).toHaveText("이름 검사 비서");
      await expect(page.getByTestId("conversation-agent-name")).toBeHidden();
    }

    // 보관함 대화는 지금처럼 머리 줄과 답에 이름이 있다.
    await archiveConversation(conversationId, isolatedMember.email);
    await page.goto(`/chat/${conversationId}`);
    await expect(answers).toHaveCount(2);
    await expect(answers.first().getByTestId("answer-agent-name")).toHaveText(
      "이름 검사 비서",
    );
    await expect(page.getByTestId("header-presence")).toHaveCount(0);
  } finally {
    await clearPrimary(isolatedMember.email);
    for (const code of [shopper, chief]) {
      const removed = await page.request.delete(`/api/agents/${code}`);
      expect(removed.status()).toBe(204);
    }
  }
});

test("대화와 에이전트 목록을 읽는 동안 머리 줄은 '등록된 에이전트가 없어요' 를 그리지 않는다", async ({
  page,
  context,
  isolatedMember,
}, testInfo) => {
  await setSession(context, isolatedMember);
  const chief = await createAgent(page, "로딩 검사 비서");
  await usePrimary(isolatedMember.email, chief);
  try {
    const started = await page.request.post("/api/chat", {
      data: { text: "안녕", agentCode: chief },
    });
    expect(started.ok()).toBeTruthy();
    const { conversationId } = (await started.json()) as {
      conversationId: string;
    };

    // 대화 줄(목록과 한 줄)과 에이전트 목록 응답을 붙잡아, 대화 화면이 아직 그 대화의 에이전트를 모르는 상태를 만든다.
    let release = () => {};
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const held = (url: URL) =>
      url.pathname === "/api/agents" ||
      url.pathname === "/api/chat/conversations" ||
      url.pathname === `/api/chat/conversations/${conversationId}`;
    await page.route(held, async (route) => {
      await gate;
      await route.continue();
    });

    await page.goto(`/chat/${conversationId}`);
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await expect(page.getByText("등록된 에이전트가 없어요")).toHaveCount(0);
    await expect(page.getByTestId("conversation-agent-name")).toHaveCount(0);

    release();
    // 다 읽은 뒤 기본 대화는 이름 줄 대신 가운데 비서 묶음을 둔다. 휴대폰은 위 막대가 같은 묶음을 보인다.
    if (testInfo.project.name !== "mobile") {
      await expect(page.getByTestId("header-presence")).toHaveCount(1);
    }
    await expect(page.getByText("등록된 에이전트가 없어요")).toHaveCount(0);
  } finally {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await clearPrimary(isolatedMember.email);
    const removed = await page.request.delete(`/api/agents/${chief}`);
    expect(removed.status()).toBe(204);
  }
});
