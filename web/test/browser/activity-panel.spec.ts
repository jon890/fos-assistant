import { CONVERSATION_ID, conversationIdOf, expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { waitForStartComposer } from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

const PNG_1X1 = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
  "base64",
);

async function send(page: Page, text: string) {
  await page.goto("/");
  await waitForStartComposer(page);
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
}

async function openSavedPanel(page: Page) {
  const block = page
    .locator('[data-testid="activity-block"][data-mode="saved"]')
    .last();
  await expect(block).toBeVisible({ timeout: 30_000 });
  await block.getByTestId("activity-toggle").click();
  await block.getByTestId("activity-open-panel").click();
  return page.getByTestId("activity-panel");
}

test("작업 과정 패널은 끝난 답마다 실행 트리를 보이고 읽기 실패 뒤 다시 읽으며 올린 사진을 지킨다 @both", async ({
  page,
}, testInfo) => {
  await test.step("끝난 답의 패널에서 실행 트리를 보고 단추와 Esc 로 닫는다", async () => {
    await send(page, "패널 검사");
    const panel = await openSavedPanel(page);
    await expect(panel.getByTestId("execution-tree")).toBeVisible();
    await expect(
      page
        .getByTestId("assistant-message")
        .last()
        .getByTestId("execution-tree-link"),
    ).toHaveCount(0);
    expect(
      await page.evaluate(
        () =>
          document.documentElement.scrollWidth -
          document.documentElement.clientWidth,
      ),
    ).toBeLessThanOrEqual(0);
    if (testInfo.project.name === "desktop") {
      await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
      // 떠 있는 비서와 「할 일」 원은 대화 열 위에만 있어 패널 머리를 덮지 않는다(assistant-presence 스펙 DECISION26).
      const panelBox = (await panel.boundingBox())!;
      const barBox = (await page.getByTestId("header-bar").boundingBox())!;
      expect(barBox.x + barBox.width).toBeLessThanOrEqual(panelBox.x + 1);
      const close = panel.getByRole("button", { name: "작업 과정 닫기" });
      const closeBox = (await close.boundingBox())!;
      const hitsClose = await close.evaluate(
        (node, [x, y]) => node.contains(document.elementFromPoint(x, y)),
        [
          closeBox.x + closeBox.width / 2,
          closeBox.y + closeBox.height / 2,
        ] as const,
      );
      expect(hitsClose).toBe(true);
    } else {
      // 좁은 폭의 패널은 옆에서 밀려 들어온다. 움직이는 동안 측정하면 폭이 390 보다 조금 작게 나오므로 멈춘 뒤에 측정한다.
      await panel.evaluate((element) =>
        Promise.all(
          element.getAnimations().map((animation) => animation.finished),
        ),
      );
      const bounds = await panel.boundingBox();
      expect(bounds?.width).toBeGreaterThanOrEqual(390);
    }
    await panel.getByRole("button", { name: "작업 과정 닫기" }).click();
    await expect(panel).toHaveCount(0);
    await page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last()
      .getByTestId("activity-open-panel")
      .click();
    await page.keyboard.press("Escape");
    await expect(panel).toHaveCount(0);
    await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
  });

  await test.step("패널은 트리의 첫 읽기만 실패하면 저절로 다시 읽고, 계속 실패하면 눌러서 다시 읽는다", async () => {
    await startNextCondition(page);
    await send(page, "패널 첫 읽기 실패 검사");
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });
    // 접힌 줄이 먼저 읽은 뒤 가로채야 패널의 읽기만 센다.
    await block.getByTestId("activity-toggle").click();
    await expect(block.getByTestId("activity-scroll")).toBeVisible();
    const panel = page.getByTestId("activity-panel");
    await test.step("첫 읽기만 실패", async () => {
      let calls = 0;
      await page.route("**/api/usage/executions/*/tree", (route) => {
        calls += 1;
        return calls === 1
          ? route.fulfill({ status: 502, body: "{}" })
          : route.continue();
      });
      await block.getByTestId("activity-open-panel").click();
      await expect(panel.getByTestId("execution-tree")).toBeVisible();
      await expect(
        panel.getByText("작업 과정을 불러오지 못했어요"),
      ).toHaveCount(0);
      expect(calls).toBe(2);
    });

    await test.step("계속 실패", async () => {
      // 계속 실패하면 오류를 보이고, 누르면 다시 읽는다.
      await page.unroute("**/api/usage/executions/*/tree");
      await page.reload();
      let failing = true;
      await page.route("**/api/usage/executions/*/tree", (route) =>
        failing ? route.fulfill({ status: 500, body: "{}" }) : route.continue(),
      );
      await openSavedPanel(page);
      await expect(
        panel.getByText("작업 과정을 불러오지 못했어요"),
      ).toBeVisible();
      failing = false;
      await panel.getByRole("button", { name: "다시 읽기" }).click();
      await expect(panel.getByTestId("execution-tree")).toBeVisible();
    });
  });

  await test.step("다른 답에서 열면 같은 패널이 그 답의 트리로 바뀐다", async () => {
    await startNextCondition(page);
    // 패널 옆에서 다른 답을 누를 수 있는 폭에서 검사한다
    if (testInfo.project.name !== "desktop") return;
    await send(page, "첫 번째 패널 검사");
    await expect(
      page.locator('[data-testid="activity-block"][data-mode="saved"]'),
    ).toHaveCount(1);
    // 첫 답이 끝난 뒤에 보낸다. 답이 오는 동안 보내면 대기 메시지로 쌓인다.
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("두 번째 패널 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    const blocks = page.locator(
      '[data-testid="activity-block"][data-mode="saved"]',
    );
    await expect(blocks).toHaveCount(2);
    await blocks.first().getByTestId("activity-toggle").click();
    await blocks.first().getByTestId("activity-open-panel").click();
    const panel = page.getByTestId("activity-panel");
    const firstHref = await panel
      .getByTestId("execution-tree-link")
      .getAttribute("href");
    await blocks.last().getByTestId("activity-toggle").click();
    await blocks.last().getByTestId("activity-open-panel").click();
    await expect(panel.getByTestId("execution-tree-link")).not.toHaveAttribute(
      "href",
      firstHref!,
    );
    await expect(panel.getByTestId("execution-tree")).toBeVisible();
  });

  await test.step("패널을 열고 닫아도 입력창에 올린 사진이 남는다", async () => {
    await startNextCondition(page);
    await send(page, "사진 유지 검사");
    await expect(
      page.locator('[data-testid="activity-block"][data-mode="saved"]'),
    ).toHaveCount(1);
    const uploaded = page.waitForResponse(
      (response) =>
        response.request().method() === "POST" &&
        new RegExp(
          `/api/chat/conversations/${CONVERSATION_ID}/attachments$`,
        ).test(response.url()),
    );
    await page
      .getByTestId("attachment-input")
      .setInputFiles([
        { name: "panel.png", mimeType: "image/png", buffer: PNG_1X1 },
      ]);
    const attachmentId = ((await (await uploaded).json()) as { id: number }).id;
    const conversationId = conversationIdOf(page.url());
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    const panel = await openSavedPanel(page);
    await expect(panel).toBeVisible();
    await panel.getByRole("button", { name: "작업 과정 닫기" }).click();
    await expect(page.getByTestId("attachment-previews")).toBeVisible();
    const attachment = await page.request.get(
      `/api/chat/conversations/${conversationId}/attachments/${attachmentId}`,
    );
    expect(attachment.ok()).toBeTruthy();
  });

  await test.step("중간 폭에서는 패널이 대화 위 오른쪽에 겹친다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.setViewportSize({ width: 800, height: 800 });
    await send(page, "중간 폭 검사");
    const panel = await openSavedPanel(page);
    // Sheet 는 오른쪽에서 밀려 들어온다. 움직임이 끝난 자리를 본다.
    await expect
      .poll(async () => {
        const box = await panel.boundingBox();
        return box ? box.x + box.width : Infinity;
      })
      .toBeLessThanOrEqual(800);
    const bounds = await panel.boundingBox();
    expect(bounds).not.toBeNull();
    expect(bounds!.width).toBeCloseTo(384, 0);
    expect(
      await page.evaluate(
        () =>
          document.documentElement.scrollWidth -
          document.documentElement.clientWidth,
      ),
    ).toBeLessThanOrEqual(0);
  });
});

async function openLivePanel(page: Page) {
  const block = page.locator(
    '[data-testid="activity-block"][data-mode="live"]',
  );
  await expect(block).toBeVisible();
  await block.getByTestId("activity-toggle").click();
  await block.getByTestId("activity-open-panel").click();
  const panel = page.getByTestId("activity-panel");
  await expect(panel).toBeVisible();
  return panel;
}

test("도는 중 패널은 끝나면 트리로 바뀌고 Esc 는 패널을 먼저 닫은 뒤에만 답을 멈춘다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("도는 중 패널은 사건을 보이고 끝나면 같은 자리에서 트리로 바뀐다", async () => {
    await hermes.holdNextRun();
    let released = false;
    try {
      await send(page, "패널 진행 검사");
      await hermes.waitForHeldRun();
      const block = page.locator(
        '[data-testid="activity-block"][data-mode="live"]',
      );
      await expect(block).toBeVisible();
      await block.getByTestId("activity-toggle").click();
      await block.getByTestId("activity-open-panel").click();
      const panel = page.getByTestId("activity-panel");
      const timeline = panel.getByRole("list", { name: "작업 과정" });
      await expect(timeline.locator('[data-kind="tool"]')).toHaveCount(2);
      await expect(panel.getByTestId("execution-tree")).toHaveCount(0);
      await hermes.releaseHeldRun();
      released = true;
      await expect(panel.getByTestId("execution-tree")).toBeVisible({
        timeout: 30_000,
      });
      await expect(timeline).toHaveCount(0);
      await expect(panel.getByTestId("execution-tree-link")).toBeVisible();
      expect(
        await page.evaluate(
          () =>
            document.documentElement.scrollWidth -
            document.documentElement.clientWidth,
        ),
      ).toBeLessThanOrEqual(0);
    } finally {
      if (!released) await hermes.releaseHeldRun();
    }
  });

  await test.step("좁은 폭에서 도는 중 패널을 Esc 로 닫으면 패널만 닫히고 답은 계속 흐른다", async () => {
    await startNextCondition(page);
    // 패널이 Sheet 로 덮는 폭에서 검사한다
    if (testInfo.project.name !== "mobile") return;
    await hermes.holdNextRun();
    let released = false;
    try {
      await send(page, "좁은 폭 패널 Esc 검사");
      await hermes.waitForHeldRun();
      const panel = await openLivePanel(page);
      await expect(
        page.getByRole("dialog", { name: "작업 과정" }),
      ).toBeVisible();
      await expect(
        page.getByRole("button", { name: "작업 과정 닫기" }),
      ).toHaveCount(1);
      await page.keyboard.press("Escape");
      await expect(panel).toHaveCount(0);
      await expect(
        page
          .getByTestId("composer-shell")
          .getByRole("button", { name: "중지" }),
      ).toBeEnabled();
      await hermes.releaseHeldRun();
      released = true;
      await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
        timeout: 30_000,
      });
      await expect(page.getByTestId("stopped-mark")).toHaveCount(0);
    } finally {
      if (!released) await hermes.releaseHeldRun();
    }
  });

  await test.step("넓은 폭에서 패널을 Esc 로 닫고 한 번 더 누르면 답이 멈춘다", async () => {
    await startNextCondition(page);
    // 패널이 대화 옆에 붙는 폭에서 검사한다
    if (testInfo.project.name !== "desktop") return;
    await hermes.holdNextRun();
    let stopRequests = 0;
    await page.route("**/api/chat/executions/*/stop", async (route) => {
      stopRequests += 1;
      await route.fallback();
    });
    await send(page, "넓은 폭 패널 Esc 검사");
    await hermes.waitForHeldRun();
    const panel = await openLivePanel(page);
    await expect(
      page.getByRole("complementary", { name: "작업 과정" }),
    ).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(panel).toHaveCount(0);
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toBeEnabled();
    await page.keyboard.press("Escape");
    await expect(page.getByTestId("stopped-mark")).toBeVisible({
      timeout: 30_000,
    });
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
    expect(stopRequests, "두 번째 Esc 가 실행 중지 요청을 한 횟수").toBe(1);
  });
});

test("작업 과정 줄은 결과를 받지 못한 도우미와 맡긴 에이전트를 알리고 원본과 모델은 보이지 않는다 @both", async ({
  page,
}) => {
  await test.step("완료 사건이 없는 자식은 결과를 받지 못함으로, 사용자가 중지한 답에서는 중지됨으로 보인다", async () => {
    const goal = "이름 없이 자료를 찾는 하위 에이전트";
    await page.route("**/api/usage/executions/*/tree", (route) =>
      route.fulfill({
        json: {
          truncated: false,
          root: {
            truncated: false,
            executionId: 950,
            agentCode: "browser",
            agentName: "비서",
            status: "SUCCEEDED",
            model: "example-model",
            inputTokens: 10,
            outputTokens: 20,
            estimatedCostMicros: null,
            latencyMs: 500,
            startedAt: "2026-09-28T00:00:00Z",
            children: [],
            events: [
              {
                sequence: 1,
                eventType: "SUBAGENT_STARTED",
                toolName: null,
                subagentName: null,
                hermesSessionId: "child-session",
                detail: goal,
                model: "child-model",
                inputTokens: null,
                outputTokens: null,
                durationMs: null,
                failed: null,
                occurredAt: "2026-09-28T00:00:01Z",
              },
            ],
          },
        },
      }),
    );
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await test.step("완료 사건 누락", async () => {
      await send(page, "완료 누락 검사");
      await expect(block).toBeVisible({ timeout: 30_000 });
      await block.getByTestId("activity-toggle").click();
      const item = block.locator('[data-kind="subagent"]');
      await expect(item).toHaveAttribute("data-state", "result-missing");
      await expect(item).toContainText(goal);
      await expect(item).toContainText("결과를 받지 못함");
      await expect(item).toContainText("도우미");
      // 도우미의 모델과 토큰은 대화에 그리지 않는다.
      await expect(item).not.toContainText("child-model");
      await expect(item).not.toContainText("입력 ");
      await expect(item).not.toContainText("출력 ");
      await block.getByTestId("activity-open-panel").click();
      const panel = page.getByTestId("activity-panel");
      await expect(
        panel.getByText(`도우미: ${goal}`, { exact: true }),
      ).toBeVisible();
      await expect(panel).not.toContainText("이름 없음");
      await page.reload();
      await expect(block).toBeVisible();
      await block.getByTestId("activity-toggle").click();
      await expect(block.locator('[data-kind="subagent"]')).toHaveAttribute(
        "data-state",
        "result-missing",
      );
    });

    await test.step("사용자가 중지함", async () => {
      // 흐름에서는 루트 실행이 끝난 뒤 중지할 수 있어 답의 취소 상태도 읽어야 한다.
      await page.route(
        "**/api/chat/conversations/*/messages/page*",
        async (route) => {
          const response = await route.fetch();
          const turns = (await response.json()).messages;
          for (const turn of turns)
            if (turn.role === "ASSISTANT") turn.status = "CANCELLED";
          await route.fulfill({ response, json: asPage(turns) });
        },
      );
      await page.reload();
      await expect(block).toBeVisible();
      await block.getByTestId("activity-toggle").click();
      const stopped = block.locator('[data-kind="subagent"]');
      await expect(stopped).toHaveAttribute("data-state", "stopped");
      await expect(stopped).toContainText(goal);
      await expect(stopped).toContainText("중지됨");
    });
  });

  await test.step("ADMIN 역할도 대화 화면의 도구 줄에는 원본 보기가 없고, 맡기기 줄은 맡은 에이전트 이름으로 보인다", async () => {
    await startNextCondition(page);
    const raw = '{"output":"terminal-raw-result"}';
    const query = "제주 3월 날씨";
    const event = (
      sequence: number,
      eventType: string,
      toolName: string,
      detail: string | null,
      delegatedAgentName: string | null = null,
    ) => ({
      sequence,
      eventType,
      toolName,
      subagentName: null,
      hermesSessionId: null,
      detail,
      model: null,
      inputTokens: null,
      outputTokens: null,
      durationMs: eventType === "TOOL_COMPLETED" ? 2_100 : null,
      failed: eventType === "TOOL_COMPLETED" ? false : null,
      occurredAt: "2026-09-28T00:00:01Z",
      delegatedAgentName,
    });
    const delegate = "mcp__fos__agent_delegate";
    await page.route("**/api/usage/executions/*/tree", (route) =>
      route.fulfill({
        json: {
          truncated: false,
          root: {
            truncated: false,
            executionId: 960,
            agentCode: "browser",
            agentName: "비서",
            status: "SUCCEEDED",
            model: "example-model",
            inputTokens: 10,
            outputTokens: 20,
            estimatedCostMicros: null,
            latencyMs: 500,
            startedAt: "2026-09-28T00:00:00Z",
            children: [],
            events: [
              event(1, "TOOL_STARTED", "terminal", "ls"),
              event(2, "TOOL_COMPLETED", "terminal", raw),
              event(3, "TOOL_STARTED", "web_search", query),
              event(4, "TOOL_COMPLETED", "web_search", query),
              event(5, "TOOL_STARTED", "mcp__ledger__query", "select"),
              event(6, "TOOL_COMPLETED", "mcp__ledger__query", raw),
              event(
                7,
                "TOOL_STARTED",
                "mcp__fos_assistant__task_knowledge_read",
                '{"site":"naver-shopping"}',
              ),
              event(
                8,
                "TOOL_COMPLETED",
                "mcp__fos_assistant__task_knowledge_read",
                "네이버 쇼핑 · 막히는 곳과 우회",
              ),
              event(9, "TOOL_STARTED", delegate, null, "커리어"),
              event(10, "TOOL_COMPLETED", delegate, null, "커리어"),
              event(11, "TOOL_STARTED", delegate, null),
              event(12, "TOOL_COMPLETED", delegate, null),
            ],
          },
        },
      }),
    );
    await send(page, "원본 보기 검사");
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });
    await block.getByTestId("activity-toggle").click();

    const terminal = block.locator('[data-tool="terminal"]');
    await expect(terminal).toContainText("작업을 했어요");
    await expect(terminal).toContainText("2초");
    // 검색어는 사람 말이라 줄에 바로 보인다.
    await expect(
      block.locator('[data-tool="web_search"]').getByText(query),
    ).toBeVisible();
    await expect(
      block.locator('[data-tool="web_search"]').getByTestId("activity-raw"),
    ).toHaveCount(0);
    // 표에 없는 MCP 도구는 이름 원문을 줄에 그리지 않는다.
    const connected = block.locator('[data-tool="mcp__ledger__query"]');
    await expect(connected).toContainText("연결된 서비스를 썼어요");
    await expect(connected.getByText("mcp__ledger__query")).toBeHidden();

    // 원본은 응답에 와도 대화 화면에는 그리지 않는다. 관리자 영역의 실행 상세에서만 펼친다.
    await expect(page.getByTestId("activity-raw")).toHaveCount(0);
    await expect(page.getByText(raw)).toHaveCount(0);
    expect(
      await page.evaluate(
        () =>
          document.documentElement.scrollWidth -
          document.documentElement.clientWidth,
      ),
    ).toBeLessThanOrEqual(0);

    // 맡기기 줄은 Control Plane 이 정한 이름을 보이고, 이름을 모르면 「다른 에이전트」 다.
    const delegated = block.locator(`[data-tool="${delegate}"]`);
    await expect(delegated).toHaveCount(2);
    await expect(delegated.nth(0)).toContainText("커리어에게 맡겼어요");
    await expect(delegated.nth(1)).toContainText("다른 에이전트에게 맡겼어요");
  });
});
