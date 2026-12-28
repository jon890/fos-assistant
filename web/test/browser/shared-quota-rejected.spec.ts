import { expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";
import { startNextCondition } from "./next-condition.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 하루 한도를 다 써 거절된 보내기다(하루 한도 스펙 REQ4). 서버의 판정은 백엔드 테스트가 보고, 여기서는 보내기 응답만 대역한다.
 */

const PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
  "base64",
);
const EXHAUSTED = {
  code: "SHARED_QUOTA_EXHAUSTED",
  message: "server raw message",
};
const NOTICE =
  "오늘 공용 사용량을 다 썼어요. 내일 0시부터 다시 쓸 수 있어요. 질문 카드가 있으면 카드의 단추로 답해 이어 갈 수 있어요.";

const input = (page: Page) => page.getByRole("textbox", { name: "메시지" });
const send = (page: Page) =>
  page.getByTestId("composer-shell").getByRole("button", { name: "보내기" });
const dock = (page: Page) => page.getByTestId("composer-dock");
const connect = (page: Page) =>
  dock(page).getByRole("link", { name: "AI 구독 연결" });

/** 사용자가 넣을 수 있는 구독 목록을 대역한다 */
async function serveSubscriptions(page: Page, offered: boolean) {
  await page.route("**/api/ai-subscriptions", (route) =>
    route.fulfill({
      json: offered
        ? [
            {
              provider: "personal-sub",
              name: "개인 구독",
              offered: true,
              howTo: null,
              notices: [],
              credential: null,
            },
          ]
        : [],
    }),
  );
}

test("하루 한도로 거절되면 쓴 글과 첨부가 입력창에 돌아오고 다시 채워지는 때와 구독을 연결하는 길을 알린다 @both", async ({
  page,
}) => {
  await test.step("글만 보낸 것은 입력창에 돌아오고, 기다리는 동안 쓴 글도 남는다", async () => {
    await serveSubscriptions(page, true);
    await openStart(page);
    const release = Promise.withResolvers<void>();
    await page.route("**/api/chat/stream", async (route) => {
      await release.promise;
      await route.fulfill({ status: 409, json: EXHAUSTED });
    });
    await input(page).fill("한도를 넘긴 글");
    await send(page).click();
    await expect(input(page)).toHaveValue("");
    await input(page).fill("그사이 쓴 글");
    release.resolve();

    await expect(dock(page)).toContainText(NOTICE);
    await expect(input(page)).toHaveValue("한도를 넘긴 글\n그사이 쓴 글");
    await expect(page.getByTestId("user-message")).toHaveCount(0);
    // 되돌린 글을 잃지 않게 새 탭으로 연다.
    await expect(connect(page)).toHaveAttribute(
      "href",
      "/settings/ai-subscription",
    );
    await expect(connect(page)).toHaveAttribute("target", "_blank");
    await expect(connect(page)).toBeInViewport();
    await expect(dock(page)).not.toContainText("$");
  });

  await test.step("사진을 붙인 글은 사진과 함께 돌아오고 그대로 다시 보낼 수 있다", async () => {
    await startNextCondition(page);
    await serveSubscriptions(page, false);
    await openStart(page);
    const sent: number[][] = [];
    await page.route("**/api/chat/stream", (route) => {
      const body = route.request().postDataJSON() as {
        attachmentIds: number[];
      };
      sent.push(body.attachmentIds);
      if (sent.length > 1) return route.continue();
      // 스트림을 연 뒤 시작 전에 온 거절도 같은 길로 되돌린다.
      return route.fulfill({
        headers: { "Content-Type": "text/event-stream; charset=utf-8" },
        body: `data: ${JSON.stringify({ type: "error", ...EXHAUSTED })}\n\n`,
      });
    });
    await page
      .getByTestId("attachment-input")
      .setInputFiles([{ name: "a.png", mimeType: "image/png", buffer: PNG }]);
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    await input(page).fill("사진을 봐 주세요");
    await send(page).click();

    await expect(dock(page)).toContainText(NOTICE);
    await expect(input(page)).toHaveValue("사진을 봐 주세요");
    await expect(
      page.getByTestId("attachment-previews").locator("> div"),
    ).toHaveCount(1);
    await expect(page.getByTestId("user-message")).toHaveCount(0);
    // 넣을 수 있는 구독이 없으면 갈 곳이 없어 길을 보이지 않는다.
    await expect(connect(page)).toHaveCount(0);

    await send(page).click();
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await expect(page.getByTestId("message-attachment")).toHaveCount(1);
    await expect(input(page)).toHaveValue("");
    expect(sent[0]).toHaveLength(1);
    expect(sent[1]).toEqual(sent[0]);
  });
});
