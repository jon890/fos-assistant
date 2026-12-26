import type { Locator, Page, TestInfo } from "@playwright/test";
import {
  ASK_CARD_PROBE,
  ASK_CHIPS_PROBE,
  ASK_QUICK_PROBE,
  ASK_ROWS_MULTI_PROBE,
  ASK_ROWS_PROBE,
} from "../../../test/e2e/fake-hermes.ts";
import { contrast, readDrawnPair } from "./color.ts";
import { conversationIdOf, expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { openStart, progressLine } from "./helpers.ts";
import { asPage } from "./message-pages.ts";

/** 대본 글을 보내고 답이 끝날 때까지 기다린다. 카드는 답이 끝난 뒤에만 누를 수 있다. */
async function askWith(page: Page, probe: string) {
  await page.getByRole("textbox", { name: "메시지" }).fill(probe);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  await expect(page.getByTestId("ask-card").last()).toBeVisible();
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0);
  return page.getByTestId("ask-card").last();
}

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

/** 두 폭과 두 밝기에서 카드를 찍어 `warm-` 사진으로 남긴다(warm-companion 설계 "스크린샷 기준"). */
async function shootCard(
  page: Page,
  card: Locator,
  testInfo: TestInfo,
  name: string,
) {
  // 마우스 올림 바탕이 찍히지 않게 포인터를 카드 밖으로 옮긴다.
  await page.mouse.move(0, 0);
  for (const width of [360, 1280]) {
    await page.setViewportSize({ width, height: 900 });
    for (const theme of ["light", "dark"] as const) {
      await setTheme(page, theme);
      // 폭을 바꾸면 패널이 다시 그려질 수 있어, 카드가 다시 붙은 뒤 찍힐 때까지 되풀이한다.
      await expect(card).toBeVisible();
      await expect(async () => {
        await card.screenshot({
          path: testInfo.outputPath(`warm-ask-${name}-${width}-${theme}.png`),
        });
      }).toPass();
    }
  }
  await setTheme(page, "light");
  await page.setViewportSize({ width: 360, height: 780 });
}

/** 선택지와 「직접 입력」 칸이 모두 44px 이상이다. 입력은 화면에서 감췄으므로 그것을 감싼 칸을 잰다. */
async function expectTallOptions(card: Locator) {
  const heights = await card
    .locator(
      '[data-testid="ask-option"], label:has([data-testid="ask-custom-choice"]), button[data-testid="ask-custom-choice"]',
    )
    .evaluateAll((nodes) =>
      nodes.map((node) => node.getBoundingClientRect().height),
    );
  expect(heights.length).toBeGreaterThan(1);
  for (const height of heights) expect(height).toBeGreaterThanOrEqual(44);
}

test.describe("360px 의 선택 카드 모양", () => {
  test.beforeEach(async ({ page }) => {
    await page.setViewportSize({ width: 360, height: 780 });
  });

  test("360px 의 선택 카드는 이모지, 설명, 여러 개 고르기마다 맞는 모양으로 보인다 @both", async ({
    page,
  }, testInfo) => {
    await test.step("설명이 있으면 목록 행이고 빠른 답의 직접 입력은 옆 단추로 보낸다", async () => {
      await openStart(page);
      const card = await askWith(page, ASK_ROWS_PROBE);
      await expect(card.getByTestId("ask-options")).toHaveAttribute(
        "data-layout",
        "rows",
      );
      await expectTallOptions(card);
      await expect(card.getByTestId("ask-option").first()).toContainText(
        "점심 먹고",
      );
      await expect(card.getByTestId("ask-option").first()).toContainText(
        "느긋하게 준비해요",
      );
      await shootCard(page, card, testInfo, "rows");

      await card.getByTestId("ask-custom-choice").click();
      await expect(card.getByTestId("ask-custom-choice")).toHaveAttribute(
        "aria-pressed",
        "true",
      );
      const customSubmit = card.getByTestId("ask-custom-submit");
      await expect(customSubmit).toBeDisabled();
      const box = await customSubmit.boundingBox();
      expect(box?.height ?? 0).toBeGreaterThanOrEqual(44);
      await card
        .getByRole("textbox", { name: "출발 직접 입력" })
        .fill("저녁에");
      await customSubmit.click();
      await expect(
        page.getByTestId("user-message").last().locator("p"),
      ).toHaveText("출발: 저녁에");
      await expect(page.getByTestId("ask-card").first()).toHaveAttribute(
        "data-state",
        "answered",
      );
      await expect(
        page.getByTestId("ask-card").first().getByTestId("ask-answered"),
      ).toContainText("저녁에");
    });

    await test.step("이모지가 모두 있는 하나 고르기는 타일이고 추천을 맨 앞에 골라 둔다", async () => {
      if (testInfo.project.name !== "desktop") return;
      await startNextCondition(page);
      await openStart(page);
      const card = await askWith(page, ASK_QUICK_PROBE);
      await expect(card.getByTestId("ask-options")).toHaveAttribute(
        "data-layout",
        "tiles",
      );
      await expectTallOptions(card);

      const options = card.getByTestId("ask-option");
      await expect(options).toHaveCount(3);
      // 추천이 맨 앞이고 "추천" 표시와 함께 골라져 있다.
      await expect(options.first()).toContainText("돈가스");
      await expect(options.first()).toContainText("추천");
      await expect(options.first()).toHaveAttribute("aria-pressed", "true");
      await expect(
        options.first().getByTestId("ask-option-check"),
      ).toBeVisible();
      await expect(options.nth(1)).toHaveAttribute("aria-pressed", "false");
      await expect(options.nth(1).getByTestId("ask-option-check")).toHaveCount(
        0,
      );
      // 고른 칸은 색과 함께 주색 테두리로도 구분된다.
      const primary = await primaryColor(page);
      await expect(options.first()).toHaveCSS("border-top-color", primary);
      // 타일이 셋이면 마지막 타일이 두 칸을 채운다.
      const widths = await options.evaluateAll((nodes) =>
        nodes.map((node) => node.getBoundingClientRect().width),
      );
      expect(widths[2]).toBeGreaterThan(widths[0] * 1.8);
      // 빠른 답 카드에는 보내기 단추가 없다.
      await expect(card.getByTestId("ask-submit")).toHaveCount(0);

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
      await shootCard(page, card, testInfo, "tiles");
    });

    await test.step("여러 개 고르기는 칩이고 고른 수를 보내기 단추에 보인다", async () => {
      if (testInfo.project.name !== "desktop") return;
      await startNextCondition(page);
      await openStart(page);
      const card = await askWith(page, ASK_CHIPS_PROBE);
      await expect(card.getByTestId("ask-options")).toHaveAttribute(
        "data-layout",
        "chips",
      );
      await expectTallOptions(card);
      const submit = card.getByTestId("ask-submit");
      await expect(submit).toHaveText("다 골랐어요 (0개)");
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
      await shootCard(page, card, testInfo, "chips");
      await submit.click();
      await expect(
        page.getByTestId("user-message").last().locator("p"),
      ).toHaveText("장보기: 우유, 두부");
    });

    await test.step("설명이 있는 여러 개 고르기는 목록 행이고 고른 줄 끝에 체크 표시를 둔다", async () => {
      if (testInfo.project.name !== "desktop") return;
      await startNextCondition(page);
      await openStart(page);
      const card = await askWith(page, ASK_ROWS_MULTI_PROBE);
      await expect(card.getByTestId("ask-options")).toHaveAttribute(
        "data-layout",
        "rows",
      );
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
  });
});

test("질문 카드에서 고르거나 입력창으로 답하고 답한 카드는 한 줄로 줄며 누르면 원래 질문을 펼친다 @both", async ({
  page,
}, testInfo) => {
  // 직접 입력 없이 고른 답의 전송 문구("식당 이름: 행복담\n먹은 메뉴: 국밥")는 아래 「보낸 답이 전송에 실패하면」 테스트가 본다.
  await test.step("답 끝의 질문을 카드로 그리고, 한 줄을 누르면 그 카드로 가며, 고른 답을 다음 메시지로 보낸다", async () => {
    await openStart(page);
    await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
    await page.getByRole("button", { name: "보내기", exact: true }).click();
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);

    // 묻는 카드는 대화 흐름에만 있다(chat-flow-only spec DECISION6). 한 줄은 대화의 그 카드로 간다.
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    const summary = progressLine(page);
    await expect(summary).toHaveText("확인할 일 1건");
    await summary.click();
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    const card = page.getByTestId("message-scroll").getByTestId("ask-card");
    await expect(card).toHaveCount(1);
    await expect(card).toBeInViewport();
    await expect(page.getByTestId("assistant-message").last()).toContainText(
      "두 가지만 알려 줘",
    );
    // 태그가 글자로 새지 않는다.
    await expect(
      page.getByTestId("assistant-message").last(),
    ).not.toContainText("<question");

    const submit = card.getByTestId("ask-submit");
    await expect(submit).toBeDisabled();
    await card.getByRole("radio", { name: "행복담" }).check();
    await expect(submit).toBeDisabled();
    await card.getByRole("checkbox", { name: "국밥" }).check();
    await card.getByRole("checkbox", { name: "직접 입력" }).check();
    await card
      .getByRole("textbox", { name: "먹은 메뉴 직접 입력" })
      .fill("만두");
    await submit.click();

    await expect(
      page.getByTestId("user-message").last().locator("p"),
    ).toHaveText("식당 이름: 행복담\n먹은 메뉴: 국밥, 만두");
    // 답이 온 뒤 지난 카드에도 고른 답이 남고 누를 수 없다.
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    await expect(summary).toHaveCount(0);
    await expect(card.getByTestId("ask-submit")).toHaveCount(0);
    await expect(card.getByTestId("ask-answered")).toContainText(
      "행복담 / 국밥, 만두",
    );
    await expect(card.locator("input")).toHaveCount(0);

    await page.reload();
    const restored = page.getByTestId("ask-card");
    await expect(restored.getByTestId("ask-answered")).toContainText(
      "행복담 / 국밥, 만두",
    );
  });

  await test.step("두 밝기에서 고른 선택지의 설명 글자가 옅은 주색 바탕과 대비 4.5 이상이다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    // 고른 선택지는 옅은 주색 바탕이다. 보조 글자는 그 위에서 4.1:1 이라 foreground-soft 로 쓴다(docs/features/chat/warm-companion/design.md DECISION13).
    await openStart(page);
    await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
    await page.getByRole("button", { name: "보내기", exact: true }).click();
    const card = page.getByTestId("ask-card");
    await card.getByRole("radio", { name: /행복한 담벼락/ }).check();
    const option = card
      .getByTestId("ask-option")
      .filter({ hasText: "행복한 담벼락" });
    const description = option.getByText("사진의 간판 글자");
    await expect(description).toBeVisible();

    for (const theme of ["light", "dark"] as const) {
      await option.evaluate((node, dark) => {
        document.documentElement.classList.toggle("dark", dark);
        for (const element of [node, ...node.querySelectorAll("*")])
          (element as HTMLElement).style.transition = "none";
      }, theme === "dark");
      const { color, background } = await readDrawnPair(description);
      expect(
        contrast(color, background),
        `${theme}: 설명 글자 ${color} / 바탕 ${background}`,
      ).toBeGreaterThanOrEqual(4.5);
    }
  });

  await test.step("카드 대신 입력창으로 답해도 된다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await openStart(page);
    const composer = page.getByRole("textbox", { name: "메시지" });
    await composer.fill(ASK_CARD_PROBE);
    await page.getByRole("button", { name: "보내기", exact: true }).click();
    await expect(page.getByTestId("ask-card")).toBeVisible();
    // 블록이 닫히면 답이 끝나기 전에도 카드가 보인다. 답이 끝나 중지 단추가 사라진 뒤에 입력한다.
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);

    await composer.fill("잘 모르겠어");
    await page.getByRole("button", { name: "보내기", exact: true }).click();

    await expect(
      page.getByTestId("user-message").last().locator("p"),
    ).toHaveText("잘 모르겠어");
    // 입력창으로 한 답은 화면이 알아보지 않아 카드는 하루 동안 열려 있다(open-ask-cards 스펙 DECISION6).
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    await expect(page.getByTestId("ask-card")).toHaveAttribute(
      "data-state",
      "open",
    );
    await expect(
      page.getByTestId("ask-card").getByRole("radio", { name: "행복담" }),
    ).not.toBeChecked();
  });

  await test.step("빠른 답 카드는 누르면 바로 보내고 답한 카드는 한 줄로 줄며, 누르면 누를 수 없는 원래 질문을 펼친다", async () => {
    await startNextCondition(page);
    const original = page.viewportSize();
    if (testInfo.project.name === "mobile")
      await page.setViewportSize({ width: 360, height: 780 });
    await openStart(page);
    const card = await askWith(page, ASK_QUICK_PROBE);
    await card.getByTestId("ask-option").filter({ hasText: "비빔밥" }).click();

    // 보내는 글은 지금 형식이고 이모지가 없다.
    await expect(
      page.getByTestId("user-message").last().locator("p"),
    ).toHaveText("점심: 비빔밥");
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    const answered = page.getByTestId("ask-card").first();
    await expect(answered).toHaveAttribute("data-state", "answered");
    const answeredLine = answered.getByTestId("ask-answered");
    await expect(answeredLine).toContainText("선택했어요");
    await expect(answeredLine).toContainText("비빔밥");
    await expect(answered.getByTestId("ask-answered-name")).toHaveText("점심");
    // 원래 질문과 선택지는 접혀 있고, 카드는 누를 수 있는 높이의 한 줄이다.
    await expect(answered.getByText("무엇을 먹을까?")).toHaveCount(0);
    const folded = await answered.boundingBox();
    expect(folded?.height ?? 0).toBeGreaterThanOrEqual(44);
    expect(folded?.height ?? 0).toBeLessThanOrEqual(56);
    await page.screenshot({ path: testInfo.outputPath("ask-answered.png") });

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
    await page.screenshot({
      path: testInfo.outputPath("ask-answered-open.png"),
    });

    await answeredLine.click();
    await expect(past).toHaveCount(0);
    // 다음 단계는 원래 폭에서 확인한다
    if (original) await page.setViewportSize(original);
  });

  await test.step("카드와 사용자 답 사이에 알림 줄이 끼어도 답한 카드로 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await openStart(page);
    const card = await askWith(page, ASK_QUICK_PROBE);
    await card
      .getByTestId("ask-option")
      .filter({ hasText: "김치찌개" })
      .click();
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    const conversationId = conversationIdOf(page.url());

    // 번호를 열 배로 벌려 카드 답과 사용자 답 사이에 알림 줄 하나를 끼운다.
    await page.route(
      `**/api/chat/conversations/${conversationId}/messages/page*`,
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
        const cardAnswer = spread.find((turn) => turn.role === "ASSISTANT")!;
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
    await page.reload();
    await expect(page.getByText("맡긴 일의 결과가 왔어요")).toBeVisible();
    const restored = page.getByTestId("ask-card").first();
    await expect(restored).toHaveAttribute("data-state", "answered");
    await expect(restored.getByTestId("ask-answered")).toContainText(
      "김치찌개",
    );
  });
});

test("질문 카드의 답을 보내다 실패하거나 응답이 늦어도 다시 누를 수 있고 두 번 보내지 않는다", async ({
  page,
}) => {
  await test.step("대기 줄이 멈춘 동안 고른 카드의 답은 입력창 글처럼 대기 말풍선이 된다", async () => {
    await openStart(page);
    await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
    await page.getByRole("button", { name: "보내기", exact: true }).click();
    const card = page.getByTestId("ask-card");
    await expect(card).toBeVisible();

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

  await test.step("보낸 답이 전송에 실패하면 카드를 다시 누를 수 있다", async () => {
    await startNextCondition(page);
    await openStart(page);
    await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
    await page.getByRole("button", { name: "보내기", exact: true }).click();
    const card = page.getByTestId("ask-card");
    await expect(card).toBeVisible();
    // 답이 끝난 뒤에 누른다. 답이 오는 동안 누른 답은 대기 메시지로 쌓여 아래에서 실패시킬 요청을 지나지 않는다.
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);

    const conversationId = conversationIdOf(page.url());
    let sends = 0;
    let fallbackSends = 0;
    page.on("request", (request) => {
      if (
        request.method() === "POST" &&
        new URL(request.url()).pathname === "/api/chat"
      )
        fallbackSends++;
    });
    // Chromium 153에서는 마지막 times: 1 route를 해제하는 동안 바로 뒤의 복구 조회가 유실될 수 있다.
    // 첫 송신만 실패시키고 route는 유지해 실제 running·이력 조회와 사용자 재시도를 검사한다.
    await page.route("**/api/chat/stream", (route) => {
      sends++;
      if (sends > 1) return route.continue();
      return route.fulfill({
        status: 503,
        contentType: "application/json",
        body: JSON.stringify({ code: "HERMES_UNAVAILABLE", message: "down" }),
      });
    });
    await card.getByRole("radio", { name: "행복담" }).check();
    await card.getByRole("checkbox", { name: "국밥" }).check();
    await card.getByTestId("ask-submit").click();

    // 실패한 답이 치워지면 카드가 다시 마지막 답의 카드가 된다. 고른 것도 그대로 남는다.
    await expect(card.getByTestId("ask-submit")).toBeEnabled();
    await expect(card.getByRole("radio", { name: "행복담" })).toBeChecked();
    await expect(card.getByRole("checkbox", { name: "국밥" })).toBeChecked();
    await expect(page.getByTestId("user-message")).toHaveCount(1);
    expect(conversationIdOf(page.url())).toBe(conversationId);
    expect(sends).toBe(1);
    expect(fallbackSends).toBe(0);
    const beforeRetry = await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    );
    expect(beforeRetry.ok()).toBeTruthy();
    expect(
      (await beforeRetry.json()).messages.map(
        (message: { role: string }) => message.role,
      ),
    ).toEqual(["USER", "ASSISTANT"]);
    await card.getByTestId("ask-submit").click();
    await expect(
      page.getByTestId("user-message").last().locator("p"),
    ).toHaveText("식당 이름: 행복담\n먹은 메뉴: 국밥");
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    await expect(card.getByTestId("ask-submit")).toHaveCount(0);
    expect(sends).toBe(2);
    expect(fallbackSends).toBe(0);
  });

  await test.step("수락한 카드 답의 응답이 유실되면 저장된 답을 복구하고 다시 보내지 않는다", async () => {
    await startNextCondition(page);
    await openStart(page);
    await page.getByRole("textbox", { name: "메시지" }).fill(ASK_CARD_PROBE);
    await page.getByRole("button", { name: "보내기", exact: true }).click();
    const card = page.getByTestId("ask-card");
    await expect(card).toBeVisible();
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
    const conversationId = conversationIdOf(page.url());
    let sends = 0;
    let fallbackSends = 0;
    page.on("request", (request) => {
      if (
        request.method() === "POST" &&
        new URL(request.url()).pathname === "/api/chat"
      )
        fallbackSends++;
    });
    await page.route("**/api/chat/stream", async (route) => {
      sends++;
      // 실제 BFF와 backend가 카드 답을 저장하고 실행을 끝낸 뒤 중계 응답만 잃게 한다.
      const accepted = await route.fetch();
      expect(accepted.ok()).toBeTruthy();
      await route.fulfill({
        status: 503,
        contentType: "application/json",
        body: "{}",
      });
    });
    const draft = page.getByRole("textbox", { name: "메시지" });
    await draft.fill("이어 쓸 글");
    await card.getByRole("radio", { name: "행복담" }).check();
    await card.getByRole("checkbox", { name: "국밥" }).check();
    await card.getByTestId("ask-submit").click();
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
    await expect(card.getByTestId("ask-submit")).toHaveCount(0);
    await expect(card.getByTestId("ask-answered")).toContainText(
      "행복담 / 국밥",
    );
    await expect(card.locator("input")).toHaveCount(0);
    await expect(draft).toHaveValue("이어 쓸 글");
    expect(conversationIdOf(page.url())).toBe(conversationId);
    expect(sends).toBe(1);
    expect(fallbackSends).toBe(0);
    const history = await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    );
    expect(history.ok()).toBeTruthy();
    expect(
      (await history.json()).messages.map(
        (message: { role: string }) => message.role,
      ),
    ).toEqual(["USER", "ASSISTANT", "USER", "ASSISTANT"]);
    const pending = await page.request.get(
      `/api/chat/conversations/${conversationId}/pending`,
    );
    expect(pending.ok()).toBeTruthy();
    expect((await pending.json()).items).toHaveLength(0);
  });

  await test.step("빠른 답을 보내다 실패하면 카드를 다시 누를 수 있다", async () => {
    await startNextCondition(page);
    await openStart(page);
    const card = await askWith(page, ASK_QUICK_PROBE);
    let sends = 0;
    await page.route("**/api/chat/stream", (route) => {
      sends++;
      if (sends > 1) return route.continue();
      return route.fulfill({
        status: 503,
        contentType: "application/json",
        body: JSON.stringify({ code: "HERMES_UNAVAILABLE", message: "down" }),
      });
    });
    await card.getByTestId("ask-option").filter({ hasText: "비빔밥" }).click();

    // 실패한 답이 치워지면 카드가 다시 열리고 누른 선택지가 골라진 채 남는다.
    await expect(card).toHaveAttribute("data-state", "open");
    await expect(
      card.getByTestId("ask-option").filter({ hasText: "비빔밥" }),
    ).toHaveAttribute("aria-pressed", "true");
    await expect(page.getByTestId("user-message")).toHaveCount(1);
    await card.getByTestId("ask-option").filter({ hasText: "비빔밥" }).click();
    await expect(
      page.getByTestId("user-message").last().locator("p"),
    ).toHaveText("점심: 비빔밥");
    expect(sends).toBe(2);
  });
});
