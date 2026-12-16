import { expect, setSession, test } from "./fixtures.ts";
import { clearPrimary, relabelExecution, usePrimary } from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 기본 대화에서 기본 비서의 이름을 그리지 않는 것을 본다(docs/features/connectors/chat-service-connection/spec.md 의 REQ13).
 *
 * <p>기본 대화의 머리 줄, 기본 비서의 답, 맡김 줄의 앞 이름이 빠지고, 다른 에이전트의 답에는 이름이 보인다. 지난 `@` 맡김은
 * 화면으로 만들 수 없어 실행 하나를 test-support 경로로 다른 에이전트의 것으로 바꾼다.
 */

async function createAgent(page: Page, name: string): Promise<string> {
  const created = await page.request.post("/api/agents", { data: { name } });
  expect(created.status()).toBe(201);
  return ((await created.json()) as { code: string }).code;
}

test("기본 비서의 답에는 이름표가 없고 다른 에이전트의 답에는 이름이 보인다 @both", async ({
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
    expect(mentioned.ok()).toBeTruthy();
    const { executionId } = (await mentioned.json()) as { executionId: number };
    await relabelExecution(isolatedMember.email, executionId, shopper);

    const history = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname ===
          `/api/chat/conversations/${conversationId}/messages/page` &&
        response.ok(),
    );
    await page.goto(`/chat/${conversationId}`);
    await (await history).finished();
    const answers = page.getByTestId("assistant-message");
    await expect(answers).toHaveCount(2);
    await expect(answers.first().getByTestId("answer-agent-name")).toHaveCount(
      0,
    );
    await expect(answers.first().locator(":scope > .agent-avatar")).toHaveCount(
      0,
    );
    await expect(answers.last().getByTestId("answer-agent-name")).toHaveText(
      "이름 검사 쇼핑",
    );
    // `@` 맡김 답 옆 이름표는 원 배지가 아니라 맡은 에이전트의 움직이지 않는 젤리다(assistant-presence spec REQ6).
    await expect(
      answers.last().locator(":scope > .agent-avatar svg"),
    ).toHaveAttribute("data-motion", "still");
    // 기본 대화 화면 어디에도 지금 대화하는 에이전트를 밝히는 "에이전트 비서" 표시가 없다(서비스 연결 스펙 REQ13).
    await expect(page.getByText("에이전트 비서")).toHaveCount(0);
    if (testInfo.project.name !== "mobile") {
      await expect(page.getByTestId("header-presence")).toHaveCount(1);
      // 넓은 화면 머리 줄은 가운데에 지은 이름을 보이고, 에이전트 이름 줄은 없다(assistant-presence spec REQ3).
      await expect(page.getByTestId("header-assistant-name")).toHaveText(
        "이름 검사 비서",
      );
      await expect(page.getByTestId("conversation-agent-name")).toBeHidden();
    }
  } finally {
    await clearPrimary(isolatedMember.email);
    for (const code of [shopper, chief]) {
      const removed = await page.request.delete(`/api/agents/${code}`);
      expect(removed.status()).toBe(204);
    }
  }
});

test("대화와 에이전트 목록을 읽는 동안 머리 줄은 '등록된 에이전트가 없어요' 를 그리지 않는다 @both", async ({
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

    // 대화 한 줄을 확인하는 동안과, 확인한 뒤 에이전트 목록을 기다리는 동안을 각각 본다.
    const rowPath = `/api/chat/conversations/${conversationId}`;
    let releaseRow = () => {};
    let releaseAgents = () => {};
    const rowGate = new Promise<void>((resolve) => {
      releaseRow = resolve;
    });
    const agentsGate = new Promise<void>((resolve) => {
      releaseAgents = resolve;
    });
    await page.route(
      (url) => url.pathname === rowPath,
      async (route) => {
        await rowGate;
        await route.continue();
      },
    );
    await page.route(
      (url) => url.pathname === "/api/agents",
      async (route) => {
        await agentsGate;
        await route.continue();
      },
    );

    const rowRequested = page.waitForRequest(
      (request) => new URL(request.url()).pathname === rowPath,
    );
    try {
      await page.goto(`/chat/${conversationId}`);
      await rowRequested;
      await expect(page.getByTestId("assistant-message")).toHaveCount(0);
      await expect(page.getByText("등록된 에이전트가 없어요")).toHaveCount(0);

      releaseRow();
      await expect(page.getByTestId("assistant-message")).toHaveCount(1);
      await expect(page.getByText("등록된 에이전트가 없어요")).toHaveCount(0);
      await expect(page.getByTestId("conversation-agent-name")).toHaveCount(0);
    } finally {
      releaseRow();
      releaseAgents();
    }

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
