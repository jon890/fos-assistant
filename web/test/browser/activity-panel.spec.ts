import { CONVERSATION_ID, conversationIdOf, expect, test } from "./fixtures.ts";
import { openRoom, openStart, waitForStartComposer } from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";
import { TEST_EMAIL } from "./settings.ts";

/**
 * 작업 과정 패널을 여닫고 다시 읽는 것과 답이 도는 동안의 패널을 본다.
 * 줄마다 보이는 글과 원본, 모델을 감추는 것은 `test/node/activity-timeline.test.ts` 가 서버 없이 본다.
 */

const PNG_1X1 = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
  "base64",
);

const TREE = "**/api/usage/executions/*/tree";

async function send(page: Page, text: string) {
  await openStart(page);
  await waitForStartComposer(page);
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
}

/** 기본 대화에 글마다 답을 하나씩 저장한 뒤 그 대화를 연다. */
async function openAnswered(page: Page, ...texts: string[]) {
  const conversationId = await openRoom(TEST_EMAIL);
  for (const text of texts) {
    const sent = await page.request.post("/api/chat", {
      data: { conversationId, text, agentCode: "browser" },
    });
    expect(sent.ok(), `답을 만들지 못했다: ${sent.status()}`).toBeTruthy();
  }
  await page.goto(`/chat/${conversationId}`);
  await expect(savedBlocks(page)).toHaveCount(texts.length);
}

function savedBlocks(page: Page) {
  return page.locator('[data-testid="activity-block"][data-mode="saved"]');
}

function stopButton(page: Page) {
  return page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "중지" });
}

/** 화면이 가로로 넘친 px 다. */
function overflow(page: Page) {
  return page.evaluate(
    () =>
      document.documentElement.scrollWidth -
      document.documentElement.clientWidth,
  );
}

test("끝난 답의 작업 과정 패널은 실행 트리를 보이고 단추와 Esc 로 닫힌다 @both", async ({
  page,
}, testInfo) => {
  await openAnswered(page, "패널 검사");
  const block = savedBlocks(page);
  const panel = page.getByTestId("activity-panel");
  await block.getByTestId("activity-toggle").click();
  await block.getByTestId("activity-open-panel").click();
  await expect(panel.getByTestId("execution-tree")).toBeVisible();
  await expect(
    page.getByTestId("assistant-message").getByTestId("execution-tree-link"),
  ).toHaveCount(0);
  expect(await overflow(page)).toBeLessThanOrEqual(0);
  const close = panel.getByRole("button", { name: "작업 과정 닫기" });
  if (testInfo.project.name === "desktop") {
    await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
    // 떠 있는 비서와 「할 일」 원은 대화 열 위에만 있어 패널 머리를 덮지 않는다(assistant-presence 스펙 DECISION26).
    const panelBox = (await panel.boundingBox())!;
    const barBox = (await page.getByTestId("header-bar").boundingBox())!;
    expect(barBox.x + barBox.width).toBeLessThanOrEqual(panelBox.x + 1);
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
  await close.click();
  await expect(panel).toHaveCount(0);
  await block.getByTestId("activity-open-panel").click();
  await expect(panel).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(panel).toHaveCount(0);
  await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
});

test("패널은 트리의 첫 읽기만 실패하면 저절로 다시 읽고, 계속 실패하면 눌러서 다시 읽는다", async ({
  page,
}) => {
  // 저절로 다시 읽기 전의 1초를 기다리지 않고 시계를 넘긴다.
  await page.clock.install();
  await openAnswered(page, "패널 다시 읽기 검사");
  const block = savedBlocks(page);
  // 접힌 줄이 먼저 읽은 뒤 가로채야 패널의 읽기만 센다.
  await block.getByTestId("activity-toggle").click();
  await expect(block.getByTestId("activity-scroll")).toBeVisible();
  let calls = 0;
  let failures = 1;
  await page.route(TREE, (route) => {
    calls += 1;
    return calls <= failures
      ? route.fulfill({ status: 502, body: "{}" })
      : route.continue();
  });
  const panel = page.getByTestId("activity-panel");
  const open = async () => {
    calls = 0;
    const failed = page.waitForResponse(TREE);
    await block.getByTestId("activity-open-panel").click();
    await (await failed).finished();
    await page.clock.runFor(1_000);
  };

  await open();
  await expect(panel.getByTestId("execution-tree")).toBeVisible();
  await expect(panel.getByText("작업 과정을 불러오지 못했어요")).toHaveCount(0);
  expect(calls).toBe(2);
  await panel.getByRole("button", { name: "작업 과정 닫기" }).click();
  await expect(panel).toHaveCount(0);

  failures = 2;
  await open();
  await expect(panel.getByText("작업 과정을 불러오지 못했어요")).toBeVisible();
  expect(calls).toBe(2);
  await panel.getByRole("button", { name: "다시 읽기" }).click();
  await expect(panel.getByTestId("execution-tree")).toBeVisible();
});

test("다른 답에서 열면 같은 패널이 그 답의 트리로 바뀌고, 여닫아도 올린 사진이 남으며, 중간 폭에서는 대화 위에 겹친다", async ({
  page,
}) => {
  await openAnswered(page, "첫 패널 검사", "두 번째 패널 검사");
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
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);

  const panel = page.getByTestId("activity-panel");
  const [first, last] = [savedBlocks(page).first(), savedBlocks(page).last()];
  await first.getByTestId("activity-toggle").click();
  await first.getByTestId("activity-open-panel").click();
  const link = panel.getByTestId("execution-tree-link");
  const firstHref = await link.getAttribute("href");
  await last.getByTestId("activity-toggle").click();
  await last.getByTestId("activity-open-panel").click();
  await expect(link).not.toHaveAttribute("href", firstHref!);
  await expect(panel.getByTestId("execution-tree")).toBeVisible();

  await panel.getByRole("button", { name: "작업 과정 닫기" }).click();
  await expect(panel).toHaveCount(0);
  await expect(page.getByTestId("attachment-previews")).toBeVisible();
  const attachment = await page.request.get(
    `/api/chat/conversations/${conversationIdOf(page.url())}/attachments/${attachmentId}`,
  );
  expect(attachment.ok()).toBeTruthy();

  await page.setViewportSize({ width: 800, height: 800 });
  await last.getByTestId("activity-open-panel").click();
  // Sheet 는 오른쪽에서 밀려 들어온다. 움직임이 끝난 자리를 본다.
  await expect
    .poll(async () => {
      const box = await panel.boundingBox();
      return box ? box.x + box.width : Infinity;
    })
    .toBeLessThanOrEqual(800);
  expect((await panel.boundingBox())!.width).toBeCloseTo(384, 0);
  expect(await overflow(page)).toBeLessThanOrEqual(0);
  // 겹치는 패널은 넓은 화면과 다른 자리에 그린다. 그쪽을 여닫아도 입력창은 다시 만들어지지 않는다.
  await panel.getByRole("button", { name: "작업 과정 닫기" }).click();
  await expect(panel).toHaveCount(0);
  await expect(page.getByTestId("attachment-previews")).toBeVisible();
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

test("도는 중 패널은 Esc 로 패널만 닫히고, 다시 열면 답이 끝날 때 같은 자리에서 트리로 바뀐다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await hermes.holdNextRun();
  let released = false;
  try {
    await send(page, "패널 진행 검사");
    await hermes.waitForHeldRun();
    const panel = await openLivePanel(page);
    // 좁은 폭은 Sheet 로 덮고 넓은 폭은 대화 옆에 붙는다.
    await expect(
      page.getByRole(
        testInfo.project.name === "mobile" ? "dialog" : "complementary",
        { name: "작업 과정" },
      ),
    ).toBeVisible();
    await expect(
      page.getByRole("button", { name: "작업 과정 닫기" }),
    ).toHaveCount(1);
    const timeline = panel.getByRole("list", { name: "작업 과정" });
    await expect(timeline.locator('[data-kind="tool"]')).toHaveCount(2);
    await expect(panel.getByTestId("execution-tree")).toHaveCount(0);

    await page.keyboard.press("Escape");
    await expect(panel).toHaveCount(0);
    await expect(stopButton(page)).toBeEnabled();

    await page
      .locator('[data-testid="activity-block"][data-mode="live"]')
      .getByTestId("activity-open-panel")
      .click();
    await expect(timeline).toBeVisible();
    await hermes.releaseHeldRun();
    released = true;
    await expect(panel.getByTestId("execution-tree")).toBeVisible({
      timeout: 30_000,
    });
    await expect(timeline).toHaveCount(0);
    await expect(panel.getByTestId("execution-tree-link")).toBeVisible();
    expect(await overflow(page)).toBeLessThanOrEqual(0);
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await expect(page.getByTestId("stopped-mark")).toHaveCount(0);
  } finally {
    if (!released) await hermes.releaseHeldRun();
  }
});

test("넓은 폭에서 패널을 Esc 로 닫고 한 번 더 누르면 답이 멈춘다", async ({
  page,
  hermes,
}) => {
  await hermes.holdNextRun();
  let stopRequests = 0;
  await page.route("**/api/chat/executions/*/stop", async (route) => {
    stopRequests += 1;
    await route.fallback();
  });
  await send(page, "넓은 폭 패널 Esc 검사");
  await hermes.waitForHeldRun();
  const panel = await openLivePanel(page);
  await page.keyboard.press("Escape");
  await expect(panel).toHaveCount(0);
  await expect(stopButton(page)).toBeEnabled();
  expect(stopRequests, "첫 Esc 는 패널만 닫는다").toBe(0);
  await page.keyboard.press("Escape");
  await expect(page.getByTestId("stopped-mark")).toBeVisible({
    timeout: 30_000,
  });
  await expect(stopButton(page)).toHaveCount(0);
  expect(stopRequests, "두 번째 Esc 가 실행 중지 요청을 한 횟수").toBe(1);
});

test("완료 사건이 없는 도우미는 새로 열어도 결과를 받지 못함이고, 사용자가 중지한 답에서는 중지됨이며, 긴 줄도 휴대폰 폭을 넘치지 않는다", async ({
  page,
}) => {
  await page.route(TREE, (route) => route.fulfill({ json: lostHelperTree() }));
  // 흐름에서는 루트 실행이 끝난 뒤 중지할 수 있어 답의 취소 상태도 읽어야 한다.
  let cancelled = false;
  await page.route(
    "**/api/chat/conversations/*/messages/page*",
    async (route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages;
      for (const turn of turns)
        if (cancelled && turn.role === "ASSISTANT") turn.status = "CANCELLED";
      await route.fulfill({ response, json: asPage(turns) });
    },
  );
  await openAnswered(page, "완료 누락 검사");
  const helper = savedBlocks(page).locator('[data-kind="subagent"]');
  await savedBlocks(page).getByTestId("activity-toggle").click();
  await expect(helper).toHaveAttribute("data-state", "result-missing");

  cancelled = true;
  await page.setViewportSize({ width: 390, height: 844 });
  await page.reload();
  await savedBlocks(page).getByTestId("activity-toggle").click();
  await expect(helper).toHaveAttribute("data-state", "stopped");
  expect(await overflow(page)).toBeLessThanOrEqual(0);
});

/** 검색 한 번과, 시작 사건만 있고 완료 사건이 없는 도우미가 있는 실행이다. */
function lostHelperTree() {
  const event = (sequence: number, fields: Record<string, unknown>) => ({
    sequence,
    toolName: null,
    subagentName: null,
    hermesSessionId: null,
    detail: null,
    model: null,
    inputTokens: null,
    outputTokens: null,
    durationMs: null,
    failed: null,
    occurredAt: "2026-09-28T00:00:01Z",
    ...fields,
  });
  const query = `제주 3월 날씨 ${"https://example.com/".repeat(8)}`;
  const search = {
    toolName: "web_search",
    detail: query,
    shownDetail: query,
  };
  return {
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
        event(1, { eventType: "TOOL_STARTED", ...search }),
        event(2, { eventType: "TOOL_COMPLETED", failed: false, ...search }),
        event(3, {
          eventType: "SUBAGENT_STARTED",
          hermesSessionId: "child-session",
          detail: "이름 없이 자료를 찾는 하위 에이전트",
          model: "child-model",
        }),
      ],
    },
  };
}
