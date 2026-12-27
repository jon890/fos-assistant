import { setTheme, shoot } from "./warm-screenshot.ts";
import type { Locator, Page, TestInfo } from "@playwright/test";
import {
  RESULT_RECEIPT_PROBE,
  SCRIPT_PAUSE_EVENT,
} from "../../../test/e2e/fake-hermes.ts";
import { contrast, parseRgb, readDrawnPair } from "./color.ts";
import {
  CONVERSATION_URL,
  conversationIdOf,
  expect,
  hermesBaseUrl,
  test,
} from "./fixtures.ts";
import { expectCorner, waitForStartComposer } from "./helpers.ts";
import { startNextCondition } from "./next-condition.ts";
import { asPage } from "./message-pages.ts";

// 대화 화면의 위 막대 얼굴, 말풍선, 작업 과정 알약, 입력창, 탭 바와 옆 막대를 본다(docs/features/chat/warm-companion/spec.md REQ9, REQ10, REQ11).
// 색 값은 박지 않고 그 밝기의 토큰과 비교하며, 글자 대비는 그려진 글자색과 바탕으로 계산한다.

const APP_NAME = "검사용 비서";

/** 가짜 Hermes 가 이 글에 이 답을 보내게 한다. 사건 사이에 멈춤을 두면 `releaseLongActivity` 까지 답이 돈다. */
async function script(
  input: string,
  output: string,
  events: Record<string, unknown>[] = [],
) {
  const response = await fetch((await hermesBaseUrl()) + "/__test/script", {
    method: "POST",
    body: JSON.stringify({ input, output, events }),
  });
  expect(response.ok).toBeTruthy();
}

/** 기본 대화를 연다. 휴대폰은 스펙이 정한 360px 로 본다. */
async function openRoom(page: Page, testInfo: TestInfo) {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  await waitForStartComposer(page);
}

async function send(page: Page, text: string) {
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
}

/** 보낸 글의 답이 끝나 복사 단추가 보일 때까지 기다린 뒤 그 답 줄을 돌려준다. */
async function answerOf(page: Page, text: string): Promise<Locator> {
  const answers = page.getByTestId("assistant-message");
  const before = await answers.count();
  await send(page, text);
  await expect(
    page.getByTestId("user-message").filter({ hasText: text }),
  ).toBeVisible();
  // 앞 답의 복사 단추를 새 답의 것으로 보지 않는다.
  await expect(answers).toHaveCount(before + 1, { timeout: 30_000 });
  const answer = answers.last();
  await expect(
    answer.getByRole("button", { name: "답 복사", exact: true }),
  ).toBeVisible({ timeout: 30_000 });
  return answer;
}

async function token(page: Page, name: string): Promise<string> {
  return page
    .locator("html")
    .evaluate(
      (html, variable) =>
        getComputedStyle(html).getPropertyValue(variable).trim(),
      name,
    );
}

/** 요소의 바탕이 그 밝기의 토큰 색과 같다. */
async function expectBackground(
  page: Page,
  element: Locator,
  tokenName: string,
) {
  const expected = parseRgb(await token(page, tokenName));
  await expect
    .poll(async () =>
      parseRgb(
        await element.evaluate(
          (node) => getComputedStyle(node).backgroundColor,
        ),
      ),
    )
    .toEqual(expected);
}

/** 부탁 상자 안의 카드다. 바탕과 테두리 없이 위의 얇은 선만 있다(ui-redesign 스펙 DECISION15). */
async function expectFlat(card: Locator) {
  await expect(card).toHaveCSS("background-color", "rgba(0, 0, 0, 0)");
  await expect(card).toHaveCSS("border-width", "1px 0px 0px");
  await expect(card).toHaveCSS("border-radius", "0px");
}

/** 두 밝기에서 글자가 그려진 바탕과 4.5:1 이상이다(스펙 REQ2). */
async function expectReadable(page: Page, texts: Locator[]) {
  for (const theme of ["light", "dark"] as const) {
    await setTheme(page, theme);
    for (const text of texts) {
      const { color, background } = await readDrawnPair(text);
      expect(
        contrast(color, background),
        `${theme}: 글자 ${color} / 바탕 ${background}`,
      ).toBeGreaterThanOrEqual(4.5);
    }
  }
  await setTheme(page, "light");
}

test("말풍선과 표, 결과 카드, 작업 과정 알약이 저마다 정한 색과 폭으로 놓인다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("사람 말풍선은 주색으로 오른쪽, 답 글은 흰 말풍선으로 왼쪽에 있고 표는 말풍선 밖 대화 폭이다", async () => {
    const input = `말풍선 검사 ${testInfo.project.name} ${Date.now()}`;
    await script(
      input,
      "결론부터 말하면 둘 다 괜찮아요.\n\n| 항목 | 값 |\n| --- | --- |\n| 가 | 1 |\n\n더 궁금하면 물어봐 주세요.",
    );
    await openRoom(page, testInfo);
    const answer = await answerOf(page, input);
    const user = page.getByTestId("user-message").filter({ hasText: input });

    await expectBackground(page, user, "--primary");
    const bubbles = answer.locator("[data-answer-bubble]");
    await expect(bubbles).toHaveCount(2);
    await expect(bubbles.first()).toHaveText("결론부터 말하면 둘 다 괜찮아요.");
    await expectBackground(page, bubbles.first(), "--card");
    // 표는 말풍선 밖 대화 폭이다.
    await expect(answer.locator("table")).toHaveCount(1);
    await expect(answer.locator("[data-answer-bubble] table")).toHaveCount(0);
    // 기본 비서 답 옆에는 얼굴과 이름표가 없다(REQ9).
    await expect(answer.getByTestId("answer-agent-name")).toHaveCount(0);
    await expect(answer.locator(":scope > .agent-avatar")).toHaveCount(0);

    // 사람 말풍선은 열의 오른쪽 끝, 답 말풍선은 왼쪽 끝에 붙는다.
    const body = (await answer.getByTestId("assistant-body").boundingBox())!;
    const userBox = (await user.boundingBox())!;
    const bubbleBox = (await bubbles.first().boundingBox())!;
    expect(
      Math.abs(userBox.x + userBox.width - (body.x + body.width)),
    ).toBeLessThan(2);
    expect(Math.abs(bubbleBox.x - body.x)).toBeLessThan(2);
    expect(bubbleBox.width).toBeLessThan(body.width);

    await expectReadable(page, [user.locator("p"), bubbles.first()]);
    await shoot(page, testInfo, "chat-bubbles");

    // 휴대폰에서 사람 말풍선을 길게 누르면 뜨는 메뉴는 말풍선의 주색 면 위 글자색을 물려받지 않는다.
    if (testInfo.project.name === "mobile") {
      const rect = (await user.boundingBox())!;
      await user.dispatchEvent("pointerdown", {
        pointerType: "touch",
        bubbles: true,
        clientX: rect.x + rect.width / 2,
        clientY: rect.y + rect.height / 2,
      });
      const items = page.getByTestId("reply-menu").getByRole("menuitem");
      await expect(items.first()).toBeVisible();
      await expectReadable(page, await items.all());
      // 뒤의 조건이 입력창을 쓰게 메뉴를 닫는다.
      await page.keyboard.press("Escape");
      await expect(items).toHaveCount(0);
    }
  });

  await test.step("결과 카드가 든 답은 결론 문장만 말풍선이고 카드는 말풍선 아래 대화 폭이다", async () => {
    const answer = await answerOf(page, RESULT_RECEIPT_PROBE);

    const card = answer.getByTestId("result-card");
    await expect(card).toBeVisible();
    await expect(
      answer.locator("[data-answer-bubble] [data-testid='result-card']"),
    ).toHaveCount(0);
    await expect(answer.locator("[data-answer-bubble]").first()).toContainText(
      "이번 달 올리브영에서 47,800원 썼어요.",
    );
    const bubbleBox = (await answer
      .locator("[data-answer-bubble]")
      .first()
      .boundingBox())!;
    const cardBox = (await card.boundingBox())!;
    expect(cardBox.y).toBeGreaterThan(bubbleBox.y + bubbleBox.height - 1);
    await expectFlat(card);
  });

  await test.step("답이 도는 동안 작업 과정은 청록 알약 한 줄이고 누르면 펼쳐지며 끝나면 접힌 줄이다", async () => {
    const input = `작업 과정 알약 검사 ${testInfo.project.name} ${Date.now()}`;
    await script(input, `${input} 답`, [
      { event: "tool.started", tool: "web_search", preview: "서울 날씨" },
      { event: SCRIPT_PAUSE_EVENT },
      {
        event: "tool.completed",
        tool: "web_search",
        duration: 0.3,
        error: false,
      },
    ]);
    let paused = 1;
    try {
      const answers = page.getByTestId("assistant-message");
      const before = await answers.count();
      await send(page, input);
      const live = page.locator(
        '[data-testid="activity-block"][data-mode="live"]',
      );
      const pill = live.getByTestId("activity-toggle");
      await expect(live).toHaveAttribute("data-pill", "");
      await expect(live.getByTestId("activity-current")).toContainText(
        "검색하고 있어요",
      );
      await expectBackground(page, pill, "--pill");
      const radius = await pill.evaluate((node) =>
        Number.parseFloat(getComputedStyle(node).borderTopLeftRadius),
      );
      expect(radius).toBeGreaterThanOrEqual(
        (await pill.boundingBox())!.height / 2 - 1,
      );
      await expectReadable(page, [
        live.getByTestId("activity-current"),
        live.getByTestId("activity-current-target"),
        live.getByTestId("activity-elapsed"),
      ]);
      await shoot(page, testInfo, "chat-activity-pill", live);

      await pill.click();
      await expect(pill).toHaveAttribute("aria-expanded", "true");
      await expect(live.getByTestId("activity-item")).toHaveCount(1);
      await pill.click();

      await hermes.releaseLongActivity();
      paused--;
      await expect(live).toHaveCount(0, { timeout: 30_000 });
      await expect(answers).toHaveCount(before + 1);
      await expect(
        page
          .getByTestId("assistant-message")
          .last()
          .getByRole("button", { name: "답 복사", exact: true }),
      ).toBeVisible({ timeout: 30_000 });
      const saved = page
        .getByTestId("assistant-message")
        .last()
        .locator('[data-testid="activity-block"][data-mode="saved"]');
      await expect(saved).toBeVisible();
      await expect(saved).not.toHaveAttribute("data-pill");
      await expectFlat(saved);
    } finally {
      for (; paused > 0; paused--) await hermes.releaseLongActivity();
    }
  });
});

test("기본 대화의 위 막대와 탭, 입력창, 버전 넘기기가 정한 모양으로 보인다 @both", async ({
  page,
}, testInfo) => {
  await test.step("휴대폰 기본 대화 위 막대 가운데에 얼굴과 비서 이름이 있고 골라진 탭에만 알약이 있으며 입력창은 떠 있는 둥근 상자다", async () => {
    await openRoom(page, testInfo);
    // 새 대화 화면에서는 위 막대 가운데가 비므로 메시지가 있는 대화로 만든다(assistant-presence 스펙 DECISION21).
    await answerOf(page, `위 막대 검사 ${testInfo.project.name}`);
    const shell = page.getByTestId("composer-shell");
    await expectCorner(shell, "top-left", "2xl");
    await shell.getByRole("textbox", { name: "메시지" }).focus();
    await expect(shell).toHaveCSS("outline-width", "2px");
    await expect(shell).toHaveCSS("outline-offset", "2px");
    expect(
      await shell.evaluate((node) => getComputedStyle(node).boxShadow),
    ).not.toBe("none");

    if (testInfo.project.name !== "mobile") {
      // 넓은 화면은 위 막대가 없어 그 얼굴이 보이지 않고, 위쪽 메뉴의 골라진 곳이 알약이다.
      await expect(page.getByTestId("assistant-face")).toBeHidden();
      const menu = page.getByRole("navigation", { name: "주요 화면" });
      const current = menu.locator('[aria-current="page"]');
      await expect(current).toHaveAttribute("data-selected-pill", "");
      await expectBackground(page, current, "--primary-soft");
      await expect(menu.locator("[data-selected-pill]")).toHaveCount(1);
      await expectReadable(page, [current]);
      await shoot(page, testInfo, "chat-menu", menu, [1280]);
      return;
    }

    const header = page.getByRole("banner").first();
    const face = header.getByTestId("assistant-face");
    await expect(face).toBeVisible();
    // 검사용 기본 비서는 이름을 지어 두어 앱 이름 대신 그 이름이 얼굴 아래에 보인다(agent-avatar spec DECISION24, assistant-presence spec REQ1).
    // 이름을 짓기 전("비서")이면 앱 이름인 것은 test/node/assistant-name.test.ts 가 본다.
    await expect(header.getByTestId("top-bar-title")).not.toHaveText(APP_NAME);
    await expect(header.getByTestId("top-bar-title")).not.toBeEmpty();
    const faceBox = (await face.boundingBox())!;
    const titleBox = (await header.getByTestId("top-bar-title").boundingBox())!;
    // 이름 알약은 얼굴 아래쪽에 8px 겹쳐 붙는다(assistant-presence spec DECISION26).
    expect(Math.round(faceBox.y + faceBox.height - titleBox.y)).toBe(8);

    const tabs = page.locator("nav[data-tab-bar]");
    const links = tabs.getByRole("link");
    await expect(links).toHaveCount(4);
    for (const link of await links.all()) {
      const height = (await link.boundingBox())!.height;
      expect(height, "탭 높이").toBeGreaterThanOrEqual(44);
      // 초점 테두리가 알약처럼 둥글게 그려지도록 탭 모서리가 둥글다.
      const radius = await link.evaluate((node) =>
        Number.parseFloat(getComputedStyle(node).borderTopLeftRadius),
      );
      expect(radius, "탭 모서리").toBeGreaterThanOrEqual(height / 2 - 1);
    }
    await expect(tabs.locator("[data-selected-pill]")).toHaveCount(1);
    const selected = tabs.locator("[data-selected-pill]");
    await expect(selected).toHaveAttribute("aria-current", "page");
    await expectBackground(page, selected, "--primary-soft");
    await expectReadable(page, [selected]);
    await shoot(page, testInfo, "chat-shell");

    // 할 일 화면의 위 막대에는 얼굴이 없다(DECISION8).
    await page.goto("/todo");
    await expect(page.locator("main").first()).toHaveAttribute(
      "aria-busy",
      "false",
    );
    await expect(
      page.getByRole("banner").first().getByTestId("top-bar-title"),
    ).toBeVisible();
    await expect(page.getByTestId("assistant-face")).toHaveCount(0);
  });

  await test.step("사람 말풍선 안의 버전 넘기기는 주색 면 위 글자색이다", async () => {
    await startNextCondition(page);
    const input = `버전 넘기기 검사 ${testInfo.project.name} ${Date.now()}`;
    await openRoom(page, testInfo);
    await answerOf(page, input);
    const conversationId = conversationIdOf(page.url());

    // 번호를 열 배로 벌려 방금 보낸 질문 뒤에 그 질문을 대신한 두 번째 버전을 끼운다.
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
        const asked = spread.findLast(
          (turn) => turn.role === "USER" && turn.content === input,
        );
        if (!asked) return route.fulfill({ response });
        const edited = {
          ...asked,
          id: asked.id + 1,
          replacesMessageId: asked.id,
          content: `${input} 고침`,
        };
        const at = spread.indexOf(asked) + 1;
        await route.fulfill({
          response,
          json: asPage([...spread.slice(0, at), edited, ...spread.slice(at)]),
        });
      },
    );
    await page.reload();
    const user = page
      .getByTestId("user-message")
      .filter({ hasText: `${input} 고침` });
    const switcher = user.getByTestId("version-switcher");
    await expect(switcher.getByTestId("version-label")).toHaveText("2/2");
    await expectReadable(page, [
      switcher.getByTestId("version-label"),
      switcher.getByRole("button", { name: "이전 답" }),
    ]);
    await shoot(page, testInfo, "chat-version", user);
  });
});
