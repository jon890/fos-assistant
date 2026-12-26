// 하루 정리로 지운 첨부를 보내면 그 파일만 빼고 안내한 뒤 글과 나머지 첨부를 보낸다(attachment 스펙 REQ7).
import { expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

const PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
  "base64",
);
const photo = (name: string) => ({ name, mimeType: "image/png", buffer: PNG });
const NOTICE = "올린 지 하루가 지나 빠진 파일이에요. 다시 올려 주세요";

const send = (page: Page) =>
  page.getByTestId("composer-shell").getByRole("button", { name: "보내기" });
const input = (page: Page) => page.getByRole("textbox", { name: "메시지" });

/**
 * 사진 두 장(old.png, new.png)을 고른 순서로 올린다. 보내는 첨부 번호도 고른 순서라 첫 요청의 첫 번호가 old.png 다.
 */
async function uploadTwo(page: Page): Promise<void> {
  await page
    .getByTestId("attachment-input")
    .setInputFiles([photo("old.png"), photo("new.png")]);
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
}

/** 스트림 보내기를 `started` 전 `ATTACHMENT_GONE` 사건으로 거절한다. 실제 서버가 거절하는 모양이다. */
function rejectGoneByEvent(route: Route, goneAttachmentIds: number[]) {
  const event = {
    type: "error",
    code: "ATTACHMENT_GONE",
    message: "attachment gone",
    goneAttachmentIds,
  };
  return route.fulfill({
    status: 200,
    headers: { "Content-Type": "text/event-stream; charset=utf-8" },
    body: `data: ${JSON.stringify(event)}\n\n`,
  });
}

const sentIds = (route: Route) =>
  (route.request().postDataJSON() as { attachmentIds: number[] }).attachmentIds;

test("하루 지나 지운 사진은 빼고 안내한 뒤 글과 남은 사진을 한 번 다시 보낸다", async ({
  page,
}) => {
  await openStart(page);
  await uploadTwo(page);
  const requests: number[][] = [];
  await page.route("**/api/chat/stream", (route) => {
    requests.push(sentIds(route));
    if (requests.length === 1)
      return rejectGoneByEvent(route, [requests[0][0]]);
    return route.continue();
  });

  await input(page).fill("남은 사진만 봐 주세요");
  await send(page).click();

  await expect(page.getByTestId("attachment-notice")).toHaveText(NOTICE);
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  expect(requests).toHaveLength(2);
  expect(requests[0]).toHaveLength(2);
  expect(requests[1]).toEqual([requests[0][1]]);
  const sent = page.getByTestId("user-message");
  await expect(sent).toContainText("남은 사진만 봐 주세요");
  await expect(sent.getByTestId("message-attachment")).toHaveCount(1);
  await expect(sent.getByTestId("message-attachment")).toHaveAttribute(
    "alt",
    "new.png",
  );
});

test("다시 보낸 요청이 또 거절되면 일반 실패로 멈추고 뺀 사진은 되돌리지 않는다", async ({
  page,
}) => {
  await openStart(page);
  await uploadTwo(page);
  const requests: number[][] = [];
  await page.route("**/api/chat/stream", (route) => {
    requests.push(sentIds(route));
    // 두 번째 요청에서는 남은 사진도 지워졌다고 답한다. 화면은 다시 빼지 않는다
    return rejectGoneByEvent(
      route,
      requests.length === 1 ? [requests[0][0]] : [requests[0][1]],
    );
  });

  await input(page).fill("또 거절되는 메시지");
  await send(page).click();

  const message = page.getByTestId("user-message");
  await expect(
    message.getByRole("button", { name: "다시 보내기" }),
  ).toBeVisible();
  await expect(page.getByTestId("attachment-notice")).toHaveText(NOTICE);
  await expect(message.getByTestId("outgoing-attachment")).toHaveCount(1);
  await expect(message.getByRole("img", { name: "new.png" })).toBeVisible();
  expect(requests).toHaveLength(2);
});

test("다시 보내기를 기다리던 메시지도 지운 사진을 빼고 보낸다", async ({
  page,
}) => {
  await openStart(page);
  await uploadTwo(page);
  const requests: number[][] = [];
  await page.route("**/api/chat/stream", (route) => {
    requests.push(sentIds(route));
    if (requests.length === 1)
      return route.fulfill({
        status: 400,
        contentType: "application/json",
        body: JSON.stringify({
          code: "INTERNAL_ERROR",
          message: "메시지를 보내지 못했어요.",
        }),
      });
    // 다시 보내기는 HTTP 410 으로 거절한다. 스트림을 열기 전 거절도 같은 길로 뺀다
    if (requests.length === 2)
      return route.fulfill({
        status: 410,
        contentType: "application/json",
        body: JSON.stringify({
          code: "ATTACHMENT_GONE",
          message: "attachment gone",
          goneAttachmentIds: [requests[0][0]],
        }),
      });
    return route.continue();
  });

  await input(page).fill("나중에 다시 보낼 메시지");
  await send(page).click();
  await page
    .getByTestId("user-message")
    .getByRole("button", { name: "다시 보내기" })
    .click();

  await expect(page.getByTestId("attachment-notice")).toHaveText(NOTICE);
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  expect(requests.at(-1)).toEqual([requests[0][1]]);
  expect(requests).toHaveLength(3);
  await expect(
    page.getByTestId("user-message").getByTestId("message-attachment"),
  ).toHaveCount(1);
});
