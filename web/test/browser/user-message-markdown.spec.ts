import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import { loadThemePacks } from "../../scripts/generate-theme-packs.mts";
import { contrast, readDrawnPair } from "./color.ts";
import { expect, test } from "./fixtures.ts";
import { asPage } from "./message-pages.ts";
import { setTheme, shoot } from "./warm-screenshot.ts";

// 내 말풍선의 마크다운에서 브라우저가 있어야 보이는 색 대비와 넘침, 복사를 본다. 글의 모양은 user-message-markdown.test.ts 가 본다.

const WIDE = "가로로 넘겨야 다 보이는 아주 긴 칸".replaceAll(" ", "_");
const SOURCE = [
  "# 주말 나들이 준비",
  "**먼저 볼 것**은 [안내 글](https://example.com/guide) 과 `checklist` 다.",
  "줄을 하나만 바꿔도 여기서 바뀐다.",
  "",
  "- 돗자리",
  "- 물병",
  "  - 두 개",
  "",
  "1) 아침에 출발",
  "2) 점심은 도시락",
  "그다음은 가서 정하자",
  "",
  "> 비 오면 미루자고 했어",
  "",
  "---",
  "",
  "| 장소 | 걸리는 시간 | 메모 |",
  "| --- | --- | --- |",
  `| [공원](https://example.com/park) | 30분 | ${WIDE} |`,
  "",
  "```",
  `const plan = "${WIDE}_${WIDE}";`,
  "```",
].join("\n");

/** 저장된 사용자 메시지의 글을 바꿔 대화를 연다. */
async function openWith(page: Page, content: string): Promise<Locator> {
  const created = await page.request.post("/api/chat", {
    data: { text: "내 말풍선 모양 검사", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route) => {
      const response = await route.fetch();
      const messages = (await response.json()).messages as {
        role: string;
        content: string;
      }[];
      messages.find((message) => message.role === "USER")!.content = content;
      await route.fulfill({ response, json: asPage(messages) });
    },
  );
  await page.goto(`/chat/${conversationId}`);
  const bubble = page.getByTestId("user-message").first();
  await expect(bubble.locator("h1")).toHaveText("주말 나들이 준비");
  return bubble;
}

/** 선의 색과 그 선이 놓인 말풍선 바탕의 대비다. */
async function lineContrast(line: Locator, side: "top" | "left") {
  const color = await line.evaluate(
    (node, name) =>
      getComputedStyle(node).getPropertyValue(`border-${name}-color`),
    side,
  );
  return contrast(color, (await readDrawnPair(line)).background);
}

test("내 말풍선의 마크다운이 모든 색 팩과 밝기에서 읽히고, 넓은 표와 코드는 안에서 넘기며, 복사는 원문이다 @both", async ({
  context,
  page,
}, testInfo) => {
  await context.grantPermissions(["clipboard-read", "clipboard-write"]);
  const bubble = await openWith(page, SOURCE);

  await test.step("글자와 선이 제 바탕에서 읽힌다", async () => {
    const texts = [
      "h1",
      "strong",
      "p a",
      "p code",
      "ul li",
      "ol li",
      "blockquote",
      "th",
      "td a",
      "td >> nth=1",
      "pre code",
    ].map((selector) => [selector, bubble.locator(selector).first()] as const);
    const original = await page.locator("html").getAttribute("data-theme-pack");
    for (const { name } of await loadThemePacks())
      for (const theme of ["light", "dark"] as const) {
        await page
          .locator("html")
          .evaluate((html, pack) => (html.dataset.themePack = pack), name);
        await setTheme(page, theme);
        for (const [selector, text] of texts) {
          const { color, background } = await readDrawnPair(text);
          expect(
            contrast(color, background),
            `${name} ${theme} ${selector}: ${color} / ${background}`,
          ).toBeGreaterThanOrEqual(4.5);
        }
        for (const [selector, side] of [
          ["blockquote", "left"],
          ["hr", "top"],
        ] as const)
          expect(
            await lineContrast(bubble.locator(selector), side),
            `${name} ${theme} ${selector} 의 선`,
          ).toBeGreaterThanOrEqual(3);
      }
    await page
      .locator("html")
      .evaluate((html, pack) => (html.dataset.themePack = pack!), original);
    await setTheme(page, "light");
  });

  await test.step("넓은 표와 코드는 말풍선 안에서 가로로 넘긴다", async () => {
    const box = (await bubble.boundingBox())!;
    for (const area of [
      bubble.locator("div:has(> table)"),
      bubble.locator("pre"),
    ]) {
      const inner = (await area.boundingBox())!;
      expect(inner.x).toBeGreaterThanOrEqual(box.x);
      expect(inner.x + inner.width).toBeLessThanOrEqual(box.x + box.width);
      await expect(area).toHaveCSS("overflow-x", "auto");
    }
    const overflows = (node: Element) => node.scrollWidth > node.clientWidth;
    expect(await bubble.locator("pre").evaluate(overflows)).toBe(true);
    if (testInfo.project.name === "mobile")
      expect(await bubble.locator("div:has(> table)").evaluate(overflows)).toBe(
        true,
      );
    expect(await page.locator("html").evaluate(overflows)).toBe(false);
  });

  await test.step("복사는 원문 그대로다", async () => {
    // 휴대폰에서는 단추가 화면 낭독기용으로만 있어 키보드로 누른다.
    await page
      .getByRole("button", { name: "메시지 복사", exact: true })
      .first()
      .press("Enter");
    await expect
      .poll(() => page.evaluate(() => navigator.clipboard.readText()))
      .toBe(SOURCE);
  });

  await shoot(page, testInfo, "user-markdown", bubble);
});
