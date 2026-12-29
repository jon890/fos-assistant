import type { Page } from "@playwright/test";
import { ASK_QUICK_PROBE } from "../../../test/e2e/fake-hermes.ts";
import { conversationIdOf, expect, test } from "./fixtures.ts";
import { openStart, advanceClockUntil } from "./helpers.ts";
import { asPage } from "./message-pages.ts";

/** 빠른 답 카드를 받고 답이 끝나기를 기다린다 */
async function askWith(page: Page, probe: string) {
  await page.getByRole("textbox", { name: "메시지" }).fill(probe);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  await expect(page.getByTestId("ask-card").last()).toBeVisible();
  await expect(stopButton(page)).toHaveCount(0);
}

function stopButton(page: Page) {
  return page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "중지" });
}

async function sendText(page: Page, text: string) {
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "보내기" })
    .click();
}

// 휴대폰 폭(mobile)과 넓은 화면(desktop)은 설정의 두 프로젝트가 나눠 돈다.
test("새 답이 와도 지난 카드는 열려 있고 답하면 인용 상자가 붙은 답장으로 가며 새로 고쳐도 답함이다 @both", async ({
  page,
}) => {
  await openStart(page);
  await askWith(page, ASK_QUICK_PROBE);
  await sendText(page, "그냥 다른 이야기");
  await expect(page.getByTestId("assistant-message")).toHaveCount(2);

  const past = page.getByTestId("ask-card").first();
  await expect(past).toHaveAttribute("data-state", "open");
  // 답이 도는 동안 누르면 대기 저장으로 간다. 여기서는 답장으로 가는 길을 본다.
  await expect(stopButton(page)).toHaveCount(0);
  const request = page.waitForRequest("**/api/chat/stream");
  await past.getByTestId("ask-option").filter({ hasText: "비빔밥" }).click();
  const body = (await request).postDataJSON();
  expect(body.askMessageId).toBe(body.reply.messageId);

  await expect(page.getByTestId("user-message").last().locator("p")).toHaveText(
    "점심: 비빔밥",
  );
  const quote = page.getByTestId("reply-box").last();
  await expect(quote).toContainText("무엇을 먹을까?");
  await expect(page.getByTestId("assistant-message")).toHaveCount(3);
  await expect(past).toHaveAttribute("data-state", "answered");
  await expect(past.getByTestId("ask-answered")).toContainText("비빔밥");

  await page.reload();
  const restored = page.getByTestId("ask-card").first();
  await expect(restored).toHaveAttribute("data-state", "answered");
  await expect(page.getByTestId("reply-box").last()).toContainText(
    "무엇을 먹을까?",
  );
  // 인용 상자를 누르면 원래 답 본문 위가 아니라 카드 자리로 가서 잠시 표시한다.
  await page.getByTestId("reply-box").last().click();
  await expect(restored).toHaveAttribute("data-highlight", "true");
  await expect(restored).toBeInViewport();
});

test("답이 도는 동안 지난 카드에 답하면 인용 상자가 붙은 대기 말풍선이 되고 취소하면 카드가 다시 열린다", async ({
  page,
  hermes,
}) => {
  await openStart(page);
  await askWith(page, ASK_QUICK_PROBE);
  await hermes.holdNextRun();
  await sendText(page, "다른 일도 맡길게");
  await hermes.waitForHeldRun();
  await expect(stopButton(page)).toBeEnabled();

  const past = page.getByTestId("ask-card").first();
  await expect(past).toHaveAttribute("data-state", "open");
  await past.getByTestId("ask-option").filter({ hasText: "김치찌개" }).click();

  const queued = page.getByTestId("queued-bubble");
  await expect(queued.locator("p")).toHaveText("점심: 김치찌개");
  await expect(page.getByTestId("queued-status")).toHaveText(
    "답이 끝나면 읽어요",
  );
  await expect(page.getByTestId("reply-box").last()).toContainText(
    "무엇을 먹을까?",
  );
  await expect(past).toHaveAttribute("data-state", "answered");

  // 휴대폰의 취소 단추는 화면 낭독기용이라 초점을 두고 누른다.
  const cancel = page.getByRole("button", { name: "보내기 취소" });
  await cancel.focus();
  await cancel.press("Enter");
  await expect(queued).toHaveCount(0);
  await expect(past).toHaveAttribute("data-state", "open");
  // 카드의 답은 입력창으로 돌아오지 않는다. 카드에서 다시 고른다.
  await expect(page.getByRole("textbox", { name: "메시지" })).toHaveValue("");

  await hermes.releaseHeldRun();
  await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });
});

test("카드의 답에는 카드의 답이라는 표시와 그 카드가 든 답의 번호가 붙고 입력창에 직접 쓴 글에는 붙지 않는다 @both", async ({
  page,
  hermes,
}) => {
  type Sent = { text: string; askMessageId?: number; cardAnswer?: boolean };
  const streamed: Sent[] = [];
  const queued: Sent[] = [];
  page.on("request", (request) => {
    if (request.method() !== "POST") return;
    const path = new URL(request.url()).pathname;
    if (path === "/api/chat/stream") streamed.push(request.postDataJSON());
    else if (path.endsWith("/pending")) queued.push(request.postDataJSON());
  });
  await openStart(page);
  await askWith(page, ASK_QUICK_PROBE);
  const cards = page.getByTestId("ask-card");
  const answers = page.getByTestId("assistant-message");
  const pick = (card: number, label: string) =>
    cards
      .nth(card)
      .getByTestId("ask-option")
      .filter({ hasText: label })
      .click();

  await test.step("마지막 카드의 답은 답장 없이 번호만 붙는다", async () => {
    await pick(0, "비빔밥");
    await expect(answers).toHaveCount(2);
    await expect(stopButton(page)).toHaveCount(0);
    expect(streamed).toHaveLength(2);
    expect(streamed[0]).not.toHaveProperty("askMessageId");
    expect(streamed[0]).not.toHaveProperty("cardAnswer");
    expect(streamed[1]).toMatchObject({
      text: "점심: 비빔밥",
      reply: null,
      cardAnswer: true,
    });
    expect(streamed[1].askMessageId).toBeGreaterThan(0);
  });

  await test.step("답이 도는 동안의 답은 대기 저장에 붙고, 직접 쓴 글에는 붙지 않는다", async () => {
    await askWith(page, ASK_QUICK_PROBE);
    await expect(cards).toHaveCount(2);
    await hermes.holdNextRun();
    await sendText(page, "다른 일도 맡길게");
    await hermes.waitForHeldRun();
    await expect(stopButton(page)).toBeEnabled();
    // 대기 말풍선은 사건으로 저장 응답보다 먼저 보일 수 있고, 응답을 받기 전의 다음 보내기는 받지 않는다
    const saved = page.waitForResponse(
      (response) =>
        response.request().method() === "POST" &&
        new URL(response.url()).pathname.endsWith("/pending"),
    );
    await pick(1, "김치찌개");
    await expect(page.getByTestId("queued-bubble")).toHaveCount(1);
    await (await saved).finished();
    await sendText(page, "점심: 김치찌개");
    await expect.poll(() => queued.length).toBe(2);
    expect(queued[0]).toMatchObject({
      text: "점심: 김치찌개",
      cardAnswer: true,
    });
    expect(queued[0].askMessageId).toBeGreaterThan(streamed[1].askMessageId!);
    expect(queued[1]).not.toHaveProperty("askMessageId");
    expect(streamed.at(-1)).not.toHaveProperty("askMessageId");
    await hermes.releaseHeldRun();
    await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });
  });
});

test("답이 저장된 지 하루가 지난 카드는 흐려지고 닫힌 까닭을 보인다", async ({
  page,
}) => {
  await openStart(page);
  await askWith(page, ASK_QUICK_PROBE);
  const conversationId = conversationIdOf(page.url());
  const dayAgo = new Date(Date.now() - 25 * 60 * 60 * 1000).toISOString();
  // 저장 시각을 25시간 전으로 바꾼다. 기기 시계를 돌리면 서버 시각 차이에 상쇄되어 닫힘이 보이지 않는다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Record<
        string,
        unknown
      >[];
      await route.fulfill({
        response,
        json: asPage(
          turns.map((turn) =>
            turn.role === "ASSISTANT" ? { ...turn, createdAt: dayAgo } : turn,
          ),
        ),
      });
    },
  );
  await page.reload();

  const closed = page.getByTestId("ask-card").first();
  await expect(closed).toHaveAttribute("data-state", "closed");
  await expect(closed.getByTestId("ask-closed")).toHaveText(
    "하루가 지나 닫힌 카드예요",
  );
  await expect(closed.getByTestId("ask-option").first()).toBeDisabled();
});

const DINNER_ASK = [
  "<ask>",
  '<question header="저녁">저녁은 무엇을 먹을까?</question>',
  '<option emoji="🍜">국수</option>',
  '<option emoji="🍣">초밥</option>',
  "</ask>",
].join("\n");

/** 이력의 첫 답에 카드 하나를 더 붙이고 저장 시각을 바꾼다. 카드가 둘인 답과 기한을 서버를 고치지 않고 만든다 */
async function rewriteFirstAnswer(page: Page, createdAt?: string) {
  const conversationId = conversationIdOf(page.url());
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Record<
        string,
        unknown
      >[];
      const first = turns.findIndex((turn) => turn.role === "ASSISTANT");
      await route.fulfill({
        response,
        json: asPage(
          turns.map((turn, index) =>
            index === first
              ? {
                  ...turn,
                  content: `${turn.content as string}\n\n${DINNER_ASK}`,
                  ...(createdAt ? { createdAt } : {}),
                }
              : turn,
          ),
        ),
      });
    },
  );
  await page.reload();
}

test("한 답에 카드가 둘이면 둘 다 눌러지고, 화면을 연 채 기한이 오면 새로 고치지 않아도 닫힌다", async ({
  page,
}) => {
  // 기한이 지나는 순간은 가상 시계로 앞당긴다. 두 카드가 열린 것을 본 뒤에 시계를 움직인다.
  await page.clock.install();
  await openStart(page);
  await askWith(page, ASK_QUICK_PROBE);
  // 기한까지 1분 남은 답으로 만든다. 열린 두 카드를 확인하는 동안 기한이 지나지 않을 만큼 넉넉하다.
  await rewriteFirstAnswer(
    page,
    new Date(Date.now() - 24 * 60 * 60 * 1000 + 60_000).toISOString(),
  );

  const cards = page.getByTestId("ask-card");
  await expect(cards).toHaveCount(2);
  await expect(cards.nth(0)).toHaveAttribute("data-state", "open");
  await expect(cards.nth(1)).toHaveAttribute("data-state", "open");
  await advanceClockUntil(
    page,
    15_000,
    async () => (await cards.nth(0).getAttribute("data-state")) === "closed",
    "기한이 지나 닫힌 카드",
  );
  await expect(cards.nth(1)).toHaveAttribute("data-state", "closed");
  await expect(cards.nth(0).getByTestId("ask-closed")).toHaveText(
    "하루가 지나 닫힌 카드예요",
  );
});

test("답이 도는 동안 지난 카드 둘과 입력창 글을 보내면 말풍선 셋 가운데 앞 둘만 인용 상자를 갖고, 한 차례로 간 뒤 새로 고쳐도 그대로다", async ({
  page,
  hermes,
}) => {
  await openStart(page);
  await askWith(page, ASK_QUICK_PROBE);
  await rewriteFirstAnswer(page);
  await hermes.holdNextRun();
  await sendText(page, "다른 일도 맡길게");
  await hermes.waitForHeldRun();
  await expect(stopButton(page)).toBeEnabled();

  const cards = page.getByTestId("ask-card");
  await cards
    .nth(0)
    .getByTestId("ask-option")
    .filter({ hasText: "비빔밥" })
    .click();
  await expect(page.getByTestId("queued-bubble")).toHaveCount(1);
  await cards
    .nth(1)
    .getByTestId("ask-option")
    .filter({ hasText: "초밥" })
    .click();
  await expect(page.getByTestId("queued-bubble")).toHaveCount(2);
  await sendText(page, "우산도 챙겨 줘");
  await expect(page.getByTestId("queued-bubble")).toHaveCount(3);

  const queued = page.locator("[data-queued-id]");
  await expect(queued.nth(0).getByTestId("reply-box")).toContainText(
    "무엇을 먹을까?",
  );
  await expect(queued.nth(1).getByTestId("reply-box")).toContainText(
    "저녁은 무엇을 먹을까?",
  );
  await expect(queued.nth(2).getByTestId("reply-box")).toHaveCount(0);
  await expect(cards.nth(0)).toHaveAttribute("data-state", "answered");
  await expect(cards.nth(1)).toHaveAttribute("data-state", "answered");

  await hermes.releaseHeldRun();
  await expect(page.getByTestId("assistant-message")).toHaveCount(3, {
    timeout: 30_000,
  });
  await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });

  await page.reload();
  const row = page.getByTestId("user-message").last();
  // 앞 두 질문과 한 차례로 합친 행의 나눈 말풍선 셋이다.
  await expect(page.getByTestId("user-message")).toHaveCount(5);
  const quotes = page.getByTestId("reply-box");
  await expect(quotes).toHaveCount(2);
  await expect(quotes.nth(0)).toContainText("무엇을 먹을까?");
  await expect(quotes.nth(1)).toContainText("저녁은 무엇을 먹을까?");
  await expect(row).toContainText("우산도 챙겨 줘");
  await expect(page.getByTestId("ask-card").nth(0)).toHaveAttribute(
    "data-state",
    "answered",
  );
  await expect(page.getByTestId("ask-card").nth(1)).toHaveAttribute(
    "data-state",
    "answered",
  );
});
