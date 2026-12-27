import type { Locator, Page, Route, TestInfo } from "@playwright/test";
import {
  ASK_CARD_PROBE,
  ASK_CHIPS_PROBE,
  ASK_QUICK_PROBE,
  ASK_ROWS_MULTI_PROBE,
  ASK_ROWS_PROBE,
} from "../../../test/e2e/fake-hermes.ts";
import { contrast, readDrawnPair } from "./color.ts";
import { conversationIdOf, expect, test } from "./fixtures.ts";
import { openStart, progressLine } from "./helpers.ts";
import { asPage } from "./message-pages.ts";
import { touchProblems } from "./touch-targets.ts";

// 답 글마다 어떤 카드가 되는지와 카드의 글은 test/unit/ask-card-view.test.ts 가 본다. 여기서는 고르고 보내기, 크기와 색, 실패와 다시 열기를 본다.

/** 기본 대기는 갈수록 드물게 다시 봐 0.3초에 뜬 카드를 0.8초에 알아챈다. 답을 여러 번 받는 spec 이라 촘촘히 본다. */
const soon = <T>(read: () => Promise<T>) =>
  expect.poll(read, { intervals: [50] });

/**
 * 열어 둔 대화에 대본 글을 보내고 답이 끝날 때까지 기다린 뒤 새 카드를 돌려준다. 카드는 답이 끝난 뒤에만 누를 수 있다.
 * 카드가 하나 늘어난 것을 먼저 봐 앞 카드를 잡지 않는다.
 */
async function askWith(page: Page, probe: string) {
  const cards = page.getByTestId("ask-card");
  const before = await cards.count();
  await page.getByRole("textbox", { name: "메시지" }).fill(probe);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  await soon(() => cards.count()).toBe(before + 1);
  await expectAnswerEnded(page);
  return cards.nth(before);
}

async function expectAnswerEnded(page: Page) {
  const stop = page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "중지" });
  await soon(() => stop.count()).toBe(0);
}

/** 마지막 내 메시지의 글이다. */
const lastSent = (page: Page) =>
  page.getByTestId("user-message").last().locator("p");

async function setTheme(page: Page, theme: "light" | "dark") {
  await page.evaluate((dark) => {
    document.documentElement.classList.toggle("dark", dark);
    for (const element of document.querySelectorAll("*"))
      (element as HTMLElement).style.transition = "none";
  }, theme === "dark");
}

/** 지금 밝기의 `--primary` 를 계산된 rgb 글로 읽는다. 색 값을 테스트에 박지 않고 토큰과 비교한다. */
async function primaryColor(page: Page) {
  return page.evaluate(() => {
    const probe = document.createElement("span");
    probe.style.color = "var(--primary)";
    document.body.append(probe);
    const color = getComputedStyle(probe).color;
    probe.remove();
    return color;
  });
}

/** 대화에 뜬 카드 모두를 두 폭과 두 밝기에서 `warm-` 사진 한 장씩으로 남긴다(warm-companion 설계 "스크린샷 기준"). */
async function shootCards(page: Page, testInfo: TestInfo) {
  const scroll = page.getByTestId("message-scroll");
  // 마우스 올림 바탕이 찍히지 않게 포인터를 카드 밖으로 옮긴다.
  await page.mouse.move(0, 0);
  for (const width of [360, 1280]) {
    await page.setViewportSize({ width, height: 1600 });
    for (const theme of ["light", "dark"] as const) {
      await setTheme(page, theme);
      // 폭을 바꾸면 화면이 다시 그려질 수 있어 찍힐 때까지 되풀이한다.
      await expect(async () => {
        await scroll.screenshot({
          path: testInfo.outputPath(`warm-ask-${width}-${theme}.png`),
        });
      }).toPass();
    }
  }
  await setTheme(page, "light");
  await page.setViewportSize({ width: 360, height: 780 });
}

/** 선택지와 「직접 입력」 칸의 높이다. 입력은 화면에서 감췄으므로 그것을 감싼 칸을 잰다. */
function optionBoxes(card: Locator) {
  return card
    .locator(
      '[data-testid="ask-option"], label:has([data-testid="ask-custom-choice"]), button[data-testid="ask-custom-choice"]',
    )
    .evaluateAll((nodes) =>
      nodes.map((node) => {
        const { top, height } = node.getBoundingClientRect();
        return { top, height };
      }),
    );
}

/** 보이는 칸이 손가락 화면에서는 44px 이상, 마우스 화면에서는 36px 이상이다. */
async function expectTallOptions(card: Locator) {
  const touch = await card
    .page()
    .evaluate(() => matchMedia("(pointer: coarse)").matches);
  const boxes = await optionBoxes(card);
  expect(boxes.length).toBeGreaterThan(1);
  for (const { height } of boxes)
    expect(height).toBeGreaterThanOrEqual(touch ? 44 : 36);
}

/** 칩이 카드 밖으로 넘치지 않고, 이름이 칩 밖으로 넘치지 않는다. */
async function expectInsideCard(card: Locator) {
  const overflowing = await card.evaluate((node) =>
    [node, ...node.querySelectorAll('[data-testid="ask-option"]')]
      .filter((box) => box.scrollWidth > box.clientWidth)
      .map((box) => box.textContent),
  );
  expect(overflowing).toEqual([]);
}

test("마우스로 누르는 1280px 의 칩은 낮은 단추이고 직접 입력이 같은 줄에 같은 높이로 이어진다", async ({
  page,
}) => {
  await openStart(page);
  const card = await askWith(page, ASK_QUICK_PROBE);
  const boxes = await optionBoxes(card);
  expect(boxes).toHaveLength(4);
  for (const { top, height } of boxes) {
    expect(height).toBeGreaterThanOrEqual(36);
    expect(height).toBeLessThanOrEqual(40);
    expect(Math.abs(top - boxes[0].top)).toBeLessThanOrEqual(1);
  }
  await expect(card.getByTestId("ask-custom-choice")).toHaveCSS(
    "border-top-style",
    "dashed",
  );

  await test.step("보이는 높이가 낮아도 누르는 자리는 44px 이고 줄이 바뀌어도 이웃을 덮지 않는다", async () => {
    // 목록 행 카드까지 두 모양을 함께 잰다.
    await askWith(page, ASK_ROWS_MULTI_PROBE);
    for (const width of [360, 1280]) {
      await page.setViewportSize({ width, height: 900 });
      await expect(card).toBeVisible();
      expect(
        await touchProblems(page, '[data-testid="ask-card"]'),
        `${width}px`,
      ).toEqual([]);
    }
  });

  await test.step("이름이 길면 칩 안에서 줄을 바꾼다", async () => {
    const label = card.getByTestId("ask-option").last().getByText("비빔밥");
    await label.evaluate((node) => {
      node.textContent = "띄어쓰기없이아주길게이어지는선택지이름".repeat(6);
    });
    for (const width of [1280, 360]) {
      await page.setViewportSize({ width, height: 900 });
      await expectInsideCard(card);
    }
  });
});

test.describe("360px 의 선택 카드 모양", () => {
  // 손가락으로 누르는 화면이라야 보이는 높이도 44px 다.
  test.use({ hasTouch: true, isMobile: true });

  test.beforeEach(async ({ page }) => {
    await page.setViewportSize({ width: 360, height: 780 });
  });

  test("360px 의 선택 카드는 이모지, 설명, 여러 개 고르기마다 맞는 모양으로 보인다", async ({
    page,
  }, testInfo) => {
    await openStart(page);
    await test.step("이모지가 모두 있는 하나 고르기는 칩이고 추천을 맨 앞에 골라 둔다", async () => {
      const card = await askWith(page, ASK_QUICK_PROBE);
      await expectTallOptions(card);

      const options = card.getByTestId("ask-option");
      await expect(
        options.first().getByTestId("ask-option-check"),
      ).toBeVisible();
      // 고른 칸은 색과 함께 주색 테두리로도 구분된다.
      const primary = await primaryColor(page);
      await expect(options.first()).toHaveCSS("border-top-color", primary);
      await expectInsideCard(card);

      for (const theme of ["light", "dark"] as const) {
        await setTheme(page, theme);
        for (const target of [
          options.first().getByText("돈가스"),
          options.first().getByTestId("ask-recommended"),
        ]) {
          const { color, background } = await readDrawnPair(target);
          expect(
            contrast(color, background),
            `${theme}: 글자 ${color} / 바탕 ${background}`,
          ).toBeGreaterThanOrEqual(4.5);
        }
      }
      await setTheme(page, "light");
    });

    await test.step("설명이 있는 여러 개 고르기는 목록 행이고 고른 줄 끝에 체크 표시를 둔다", async () => {
      const card = await askWith(page, ASK_ROWS_MULTI_PROBE);
      await expectTallOptions(card);
      await card.getByRole("checkbox", { name: "우산" }).check();
      const umbrella = card
        .getByTestId("ask-option")
        .filter({ hasText: "우산" });
      await expect(umbrella.getByTestId("ask-option-check")).toBeVisible();
      await expect(
        card
          .getByTestId("ask-option")
          .filter({ hasText: "모자" })
          .getByTestId("ask-option-check"),
      ).toHaveCount(0);
      await expect(card.getByTestId("ask-submit")).toHaveText(
        "다 골랐어요 (1개)",
      );
    });

    await test.step("여러 개 고르기는 칩이고 고른 수를 보내기 단추에 보인다", async () => {
      const card = await askWith(page, ASK_CHIPS_PROBE);
      await expectTallOptions(card);
      const submit = card.getByTestId("ask-submit");
      await expect(submit).toBeDisabled();
      await card.getByRole("checkbox", { name: "우유" }).check();
      await card.getByRole("checkbox", { name: "두부" }).check();
      await expect(submit).toHaveText("다 골랐어요 (2개)");
      await expect(
        card
          .getByTestId("ask-option")
          .filter({ hasText: "우유" })
          .getByTestId("ask-option-check"),
      ).toBeVisible();
      // 두 모양의 카드가 함께 떠 있을 때 한 번 찍는다.
      await shootCards(page, testInfo);
      await submit.click();
      await expect(
        page.getByTestId("user-message").last().locator("p"),
      ).toHaveText("장보기: 우유, 두부");
    });
  });
});

test("질문 카드에서 고르거나 직접 입력해 답하고 답한 카드는 한 줄로 줄며 누르면 원래 질문을 펼친다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  await openStart(page);

  // 직접 입력 없이 고른 답의 전송 문구("식당 이름: 행복담\n먹은 메뉴: 국밥")는 아래 「보낸 답이 전송에 실패하면」 테스트가 본다.
  await test.step("한 줄을 누르면 대화 흐름의 카드로 가고, 고른 답을 다음 메시지로 보낸다", async () => {
    const card = await askWith(page, ASK_CARD_PROBE);
    // 묻는 카드는 대화 흐름에만 있다(chat-flow-only spec DECISION6). 한 줄은 대화의 그 카드로 간다.
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    const summary = progressLine(page);
    await expect(summary).toHaveText("확인할 일 1건");
    await summary.click();
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    await expect(
      page.getByTestId("message-scroll").getByTestId("ask-card"),
    ).toHaveCount(1);
    await expect(card).toBeInViewport();

    const submit = card.getByTestId("ask-submit");
    await expect(submit).toBeDisabled();
    await card.getByRole("radio", { name: /행복한 담벼락/ }).check();
    await expect(submit).toBeDisabled();
    await expectReadableDescription(card);
    await card.getByRole("radio", { name: "행복담" }).check();
    await card.getByRole("checkbox", { name: "국밥" }).check();
    await card.getByRole("checkbox", { name: "직접 입력" }).check();
    await card
      .getByRole("textbox", { name: "먹은 메뉴 직접 입력" })
      .fill("만두");
    await submit.click();

    await expect(lastSent(page)).toHaveText(
      "식당 이름: 행복담\n먹은 메뉴: 국밥, 만두",
    );
    // 답이 온 뒤 지난 카드에도 고른 답이 남고 누를 수 없다.
    await soon(() => page.getByTestId("assistant-message").count()).toBe(2);
    await expect(summary).toHaveCount(0);
    await expectFolded(card, "행복담 / 국밥, 만두");
    await expectAnswerEnded(page);
  });

  await test.step("빠른 답 카드는 누르면 바로 보내고 답한 카드는 한 줄로 줄며, 누르면 누를 수 없는 원래 질문을 펼친다", async () => {
    const answered = await askWith(page, ASK_QUICK_PROBE);
    await answered
      .getByTestId("ask-option")
      .filter({ hasText: "비빔밥" })
      .click();

    // 보내는 글은 지금 형식이고 이모지가 없다.
    await expect(lastSent(page)).toHaveText("점심: 비빔밥");
    await soon(() => page.getByTestId("assistant-message").count()).toBe(4);
    await expect(answered).toHaveAttribute("data-state", "answered");
    const answeredLine = answered.getByTestId("ask-answered");
    await expect(answeredLine).toContainText("비빔밥");
    // 원래 질문과 선택지는 접혀 있고, 카드는 누를 수 있는 높이의 한 줄이다.
    await expect(answered.getByText("무엇을 먹을까?")).toHaveCount(0);
    const folded = await answered.boundingBox();
    expect(folded?.height ?? 0).toBeGreaterThanOrEqual(44);
    expect(folded?.height ?? 0).toBeLessThanOrEqual(56);

    await answeredLine.click();
    await expect(answeredLine).toHaveAttribute("aria-expanded", "true");
    await expect(answered.getByText("무엇을 먹을까?")).toBeVisible();
    const past = answered.getByTestId("ask-past-option");
    await expect(past.filter({ hasText: "비빔밥" })).toHaveAttribute(
      "data-chosen",
      "true",
    );
    await expect(past.filter({ hasText: "돈가스" })).toHaveAttribute(
      "data-chosen",
      "false",
    );
    // 펼친 선택지는 글이다. 누를 것은 접는 줄 하나뿐이다.
    await expect(answered.getByRole("button")).toHaveCount(1);
    await expect(answered.locator("input, label, fieldset")).toHaveCount(0);

    await answeredLine.click();
    await expect(past).toHaveCount(0);
    await expectAnswerEnded(page);
  });

  await test.step("설명이 있으면 목록 행이고 빠른 답의 직접 입력은 옆 단추로 보낸다", async () => {
    const card = await askWith(page, ASK_ROWS_PROBE);
    await expectTallOptions(card);

    await card.getByTestId("ask-custom-choice").click();
    await expect(card.getByTestId("ask-custom-choice")).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    const customSubmit = card.getByTestId("ask-custom-submit");
    await expect(customSubmit).toBeDisabled();
    const box = await customSubmit.boundingBox();
    expect(box?.height ?? 0).toBeGreaterThanOrEqual(44);
    await card.getByRole("textbox", { name: "출발 직접 입력" }).fill("저녁에");
    await customSubmit.click();
    await expect(
      page.getByTestId("user-message").last().locator("p"),
    ).toHaveText("출발: 저녁에");
    await expect(card).toHaveAttribute("data-state", "answered");
    await soon(() => page.getByTestId("assistant-message").count()).toBe(6);
    await expectAnswerEnded(page);
  });

  await test.step("새로 고쳐도 고른 답이 남고, 카드와 사용자 답 사이에 알림 줄이 끼어도 답한 카드로 보인다", async () => {
    await insertNoticeAfter(page, "점심을 골라 줘");
    await page.reload();
    await expect(page.getByText("맡긴 일의 결과가 왔어요")).toBeVisible();
    const cards = page.getByTestId("ask-card");
    await expectFolded(cards.nth(0), "행복담 / 국밥, 만두");
    await expectFolded(cards.nth(1), "비빔밥");
    await expectFolded(cards.nth(2), "저녁에");
  });
});

/** 답한 카드가 고른 답 한 줄로 줄고 누를 것이 없는지 본다. */
async function expectFolded(card: Locator, chosen: string) {
  await expect(card).toHaveAttribute("data-state", "answered");
  await expect(card.getByTestId("ask-answered")).toContainText(chosen);
  await expect(card.getByTestId("ask-submit")).toHaveCount(0);
  await expect(card.locator("input")).toHaveCount(0);
}

/**
 * 두 밝기에서 고른 선택지의 설명 글자가 옅은 주색 바탕과 대비 4.5 이상이다. 보조 글자는 그 위에서 4.1:1 이라 foreground-soft 로
 * 쓴다(docs/features/chat/warm-companion/design.md DECISION13).
 */
async function expectReadableDescription(card: Locator) {
  const option = card
    .getByTestId("ask-option")
    .filter({ hasText: "행복한 담벼락" });
  const description = option.getByText("사진의 간판 글자");
  await expect(description).toBeVisible();
  for (const theme of ["light", "dark"] as const) {
    await setTheme(card.page(), theme);
    const { color, background } = await readDrawnPair(description);
    expect(
      contrast(color, background),
      `${theme}: 설명 글자 ${color} / 바탕 ${background}`,
    ).toBeGreaterThanOrEqual(4.5);
  }
  await setTheme(card.page(), "light");
}

/** 대화 기록의 번호를 열 배로 벌려 `question` 이 든 답과 그 카드에 한 답 사이에 알림 줄 하나를 끼운다. */
async function insertNoticeAfter(page: Page, question: string) {
  await page.route(
    `**/api/chat/conversations/${conversationIdOf(page.url())}/messages/page*`,
    async (route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Record<
        string,
        unknown
      >[];
      const spread = turns.map((turn) => ({
        ...turn,
        id: (turn.id as number) * 10,
        replacesMessageId:
          typeof turn.replacesMessageId === "number"
            ? turn.replacesMessageId * 10
            : null,
      }));
      const cardAnswer = spread.find(
        (turn) =>
          turn.role === "ASSISTANT" && String(turn.content).includes(question),
      )!;
      const notice = {
        ...cardAnswer,
        id: (cardAnswer.id as number) + 5,
        role: "SYSTEM",
        content: "맡긴 일의 결과가 왔어요",
        executionId: null,
        activity: null,
        status: null,
        notice: {
          kind: "CONNECTOR_RECONNECT_REQUIRED",
          targetType: "CONNECTIONS",
          targetId: null,
        },
      };
      const at = spread.indexOf(cardAnswer) + 1;
      await route.fulfill({
        response,
        json: asPage([...spread.slice(0, at), notice, ...spread.slice(at)]),
      });
    },
  );
}

test("질문 카드의 답을 보내다 실패하거나 응답이 늦어도 다시 누를 수 있고 두 번 보내지 않는다", async ({
  page,
}) => {
  await openStart(page);
  const conversationId = conversationIdOf(page.url());
  const sent = page.getByTestId("user-message");
  const answers = page.getByTestId("assistant-message");
  let fallbackSends = 0;
  page.on("request", (request) => {
    if (
      request.method() === "POST" &&
      new URL(request.url()).pathname === "/api/chat"
    )
      fallbackSends++;
  });
  const roles = async () => {
    const history = await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    );
    expect(history.ok()).toBeTruthy();
    return (await history.json()).messages.map(
      (message: { role: string }) => message.role,
    );
  };
  /** 저장하지 않고 실패한 송신이다. */
  const down = (route: Route) =>
    route.fulfill({
      status: 503,
      contentType: "application/json",
      body: JSON.stringify({ code: "HERMES_UNAVAILABLE", message: "down" }),
    });

  await test.step("보낸 답이 전송에 실패하면 카드를 다시 누를 수 있고, 다시 보낸 답의 응답이 유실되면 저장된 답을 복구하고 또 보내지 않는다", async () => {
    // 답이 끝난 뒤에 누른다. 답이 오는 동안 누른 답은 대기 메시지로 쌓여 아래에서 실패시킬 요청을 지나지 않는다.
    const card = await askWith(page, ASK_CARD_PROBE);
    let sends = 0;
    // Chromium 153에서는 마지막 times: 1 route를 해제하는 동안 바로 뒤의 복구 조회가 유실될 수 있어 route는 유지한다.
    await page.route("**/api/chat/stream", async (route) => {
      sends++;
      if (sends === 1) return down(route);
      // 실제 BFF와 backend가 카드 답을 저장하고 실행을 끝낸 뒤 중계 응답만 잃게 한다.
      const accepted = await route.fetch();
      expect(accepted.ok()).toBeTruthy();
      await route.fulfill({
        status: 503,
        contentType: "application/json",
        body: "{}",
      });
    });
    await card.getByRole("radio", { name: "행복담" }).check();
    await card.getByRole("checkbox", { name: "국밥" }).check();
    await card.getByTestId("ask-submit").click();

    // 실패한 답이 치워지면 카드가 다시 마지막 답의 카드가 된다. 고른 것도 그대로 남는다.
    await soon(async () => sends).toBe(1);
    await expect(card.getByTestId("ask-submit")).toBeEnabled();
    await expect(card.getByRole("radio", { name: "행복담" })).toBeChecked();
    await expect(card.getByRole("checkbox", { name: "국밥" })).toBeChecked();
    await expect(sent).toHaveCount(1);
    expect(conversationIdOf(page.url())).toBe(conversationId);
    expect(sends).toBe(1);
    expect(fallbackSends).toBe(0);
    expect(await roles()).toEqual(["USER", "ASSISTANT"]);

    const draft = page.getByRole("textbox", { name: "메시지" });
    await draft.fill("이어 쓸 글");
    await card.getByTestId("ask-submit").click();
    await expect(lastSent(page)).toHaveText(
      "식당 이름: 행복담\n먹은 메뉴: 국밥",
    );
    await soon(() => answers.count()).toBe(2);
    await expectAnswerEnded(page);
    await expectFolded(card, "행복담 / 국밥");
    await expect(draft).toHaveValue("이어 쓸 글");
    expect(conversationIdOf(page.url())).toBe(conversationId);
    expect(sends).toBe(2);
    expect(fallbackSends).toBe(0);
    expect(await roles()).toEqual(["USER", "ASSISTANT", "USER", "ASSISTANT"]);
    const pending = await page.request.get(
      `/api/chat/conversations/${conversationId}/pending`,
    );
    expect(pending.ok()).toBeTruthy();
    expect((await pending.json()).items).toHaveLength(0);
    await page.unroute("**/api/chat/stream");
  });

  await test.step("빠른 답을 보내다 실패하면 카드를 다시 누를 수 있다", async () => {
    const card = await askWith(page, ASK_QUICK_PROBE);
    let sends = 0;
    await page.route("**/api/chat/stream", (route) => {
      sends++;
      return sends === 1 ? down(route) : route.continue();
    });
    const chosen = card.getByTestId("ask-option").filter({ hasText: "비빔밥" });
    await chosen.click();

    // 실패한 답이 치워지면 카드가 다시 열리고 누른 선택지가 골라진 채 남는다.
    await soon(async () => sends).toBe(1);
    await expect(sent).toHaveCount(3);
    await expect(card).toHaveAttribute("data-state", "open");
    await expect(chosen).toHaveAttribute("aria-pressed", "true");
    await expect(chosen).toBeEnabled();
    await chosen.click();
    await expect(lastSent(page)).toHaveText("점심: 비빔밥");
    await soon(() => answers.count()).toBe(4);
    await expectAnswerEnded(page);
    expect(sends).toBe(2);
    await page.unroute("**/api/chat/stream");
  });

  await test.step("대기 줄이 멈춘 동안 고른 카드의 답은 입력창 글처럼 대기 말풍선이 된다", async () => {
    const card = await askWith(page, ASK_CARD_PROBE);

    // 멈춘 대기 줄을 응답 대역으로 둔다. 카드의 답은 입력창의 보내기와 같은 대기 경로로 간다(instant-bubble 스펙 REQ7).
    const held = {
      id: 91_000_001,
      text: "멈춘 글",
      createdAt: new Date().toISOString(),
    };
    const items = [held];
    await page.route("**/api/chat/conversations/*/pending", async (route) => {
      if (route.request().method() === "GET")
        return route.fulfill({ json: { held: true, items } });
      const { text } = route.request().postDataJSON() as { text: string };
      const added = {
        id: 91_000_002,
        text,
        createdAt: new Date().toISOString(),
      };
      items.push(added);
      return route.fulfill({ status: 201, json: { held: true, items, added } });
    });
    await page.reload();
    await expect(page.getByTestId("queued-bubble").locator("p")).toHaveText([
      "멈춘 글",
    ]);

    await card.getByRole("radio", { name: "행복담" }).check();
    await card.getByRole("checkbox", { name: "국밥" }).check();
    await card.getByTestId("ask-submit").click();

    await expect(page.getByTestId("queued-bubble").locator("p")).toHaveText([
      "멈춘 글",
      "식당 이름: 행복담\n먹은 메뉴: 국밥",
    ]);
    await expect(page.getByTestId("queued-status")).toHaveCount(1);
    await expect(page.getByTestId("queued-status")).toContainText(
      "멈춰 뒀어요",
    );
  });
});
