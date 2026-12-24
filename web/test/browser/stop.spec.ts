import {
  CONVERSATION_ID,
  CONVERSATION_URL,
  conversationIdOf,
  expect,
  test,
} from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import { waitForViewTransition, waitForStartComposer } from "./helpers.ts";

const PNG_1X1 = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
  "base64",
);

async function beginHeldTurn(page: Page, text: string) {
  await page.goto("/");
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
}

// 취소 응답은 비어 있으므로 중지된 답을 확인하려면 먼저 조각을 받아야 한다.
async function waitForAnswerFragment(page: Page) {
  await expect(page.getByTestId("assistant-message")).toContainText(
    "화면에서만",
    {
      timeout: 30_000,
    },
  );
}

test("중지 단추는 만들던 답을 남기고 실패하면 다시 누를 수 있으며 열린 패널을 먼저 닫는다", async ({
  page,
  hermes,
  context,
}) => {
  await test.step("답을 만드는 동안 중지 단추를 보이고 중지한 답을 남긴다", async () => {
    await hermes.holdNextRun();
    await beginHeldTurn(page, "중지 화면 검사");
    await hermes.waitForHeldRun();
    await waitForAnswerFragment(page);
    const stop = page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "중지" });
    await expect(stop).toBeVisible();
    // 답이 오는 동안에도 보내기는 중지 옆에 그대로 있다.
    await expect(
      page
        .getByTestId("composer-shell")
        .getByRole("button", { name: "보내기" }),
    ).toBeVisible();
    await expect(page.getByRole("button", { name: "답 복사" })).toHaveCount(0);
    await stop.click();
    await expect(page.getByTestId("stopped-mark")).toBeVisible({
      timeout: 30_000,
    });
    await expect(stop).toHaveCount(0);
    await page.reload();
    await expect(page.getByTestId("stopped-mark")).toBeVisible();
  });

  await test.step("중지 요청 실패 뒤에는 다시 중지할 수 있다", async () => {
    await startNextCondition(page);
    await hermes.holdNextRun();
    await beginHeldTurn(page, "중지 재시도 검사");
    await hermes.waitForHeldRun();
    await waitForAnswerFragment(page);
    await page.route("**/api/chat/executions/*/stop", (route) =>
      route.fulfill({
        status: 503,
        contentType: "application/json",
        body: JSON.stringify({
          code: "HERMES_UNAVAILABLE",
          message: "중지하지 못했다",
        }),
      }),
    );
    const stop = page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "중지" });
    await stop.click();
    await expect(stop).toBeEnabled();
    await page.unroute("**/api/chat/executions/*/stop");
    await stop.click();
    await expect(page.getByTestId("stopped-mark")).toBeVisible({
      timeout: 30_000,
    });
  });

  await test.step("남긴 답이 없으면 사용자 메시지 아래에 안내를 보인다", async () => {
    await startNextCondition(page);
    await hermes.holdNextRun();
    await beginHeldTurn(page, "중지 조각 전 검사");
    await hermes.waitForHeldRun();
    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "중지" })
      .click();
    await expect(page.getByTestId("no-answer")).toBeVisible({
      timeout: 30_000,
    });
    await expect(page.getByTestId("assistant-message")).toHaveCount(0);
    await page.reload();
    await expect(page.getByTestId("no-answer")).toBeVisible();
  });

  await test.step("작업 과정 패널을 닫는 Esc 가 중지보다 먼저다", async () => {
    await startNextCondition(page);
    await hermes.holdNextRun();
    let stopRequests = 0;
    await page.route("**/api/chat/executions/*/stop", async (route) => {
      stopRequests += 1;
      await route.fallback();
    });
    await page.goto("/");
    await waitForStartComposer(page);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("중지 패널 Esc 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();
    await waitForAnswerFragment(page);
    const block = page.locator(
      '[data-testid="activity-block"][data-mode="live"]',
    );
    await expect(block).toBeVisible();
    await block.getByTestId("activity-toggle").click();
    await block.getByTestId("activity-open-panel").click();
    await expect(page.getByTestId("activity-panel")).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByTestId("activity-panel")).toHaveCount(0);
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

  await test.step("답과 코드 블록의 원문을 복사한다", async () => {
    await startNextCondition(page);
    await context.grantPermissions(["clipboard-read", "clipboard-write"]);
    await page.goto("/");
    await page.getByRole("textbox", { name: "메시지" }).fill("코드 블록 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    const answerCopy = page.getByRole("button", { name: "답 복사" }).last();
    await expect(answerCopy).toBeVisible({ timeout: 30_000 });
    await answerCopy.click();
    await expect(answerCopy).toHaveText("복사됨");
    await expect
      .poll(() => page.evaluate(() => navigator.clipboard.readText()))
      .toContain("public class Greeting");
    const codeCopy = page.getByRole("button", { name: "코드 복사" }).first();
    await codeCopy.click();
    await expect
      .poll(() => page.evaluate(() => navigator.clipboard.readText()))
      .toContain("public class Greeting");
  });
});

test("답을 만드는 동안 Esc 로 멈추고 보낸 사진은 내 메시지에 남는다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("실행 중 보낸 사진은 내 메시지에 남고 다음 사진을 고를 수 없다", async () => {
    await page.goto("/");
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
        { name: "running.png", mimeType: "image/png", buffer: PNG_1X1 },
      ]);
    const attachmentId = ((await (await uploaded).json()) as { id: number }).id;
    const conversationId = conversationIdOf(page.url());
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    await hermes.holdNextRun();
    await page.getByRole("textbox", { name: "메시지" }).fill("사진 중지 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();
    await waitForAnswerFragment(page);
    await expect(page.getByTestId("attachment-input")).toBeDisabled();
    await expect(
      page.getByRole("button", { name: "사진 첨부" }),
    ).toBeDisabled();
    // 꺼진 「＋」 자리를 눌러도 메뉴가 열리지 않는다.
    const attachBox = await page
      .getByRole("button", { name: "사진 첨부" })
      .boundingBox();
    expect(attachBox).not.toBeNull();
    await page.mouse.click(
      attachBox!.x + attachBox!.width / 2,
      attachBox!.y + attachBox!.height / 2,
    );
    // 열림 상태가 그려질 두 frame 을 보낸 뒤 본다.
    await page.evaluate(
      () =>
        new Promise((done) =>
          requestAnimationFrame(() => requestAnimationFrame(done)),
        ),
    );
    await expect(page.getByRole("menu")).toHaveCount(0);
    await expect(page.getByTestId("attachment-previews")).toHaveCount(0);
    const sentPhoto = page.getByTestId("user-message").getByRole("img");
    await expect(sentPhoto).toBeVisible();
    await expect(page.getByRole("button", { name: "사진 지우기" })).toHaveCount(
      0,
    );
    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "중지" })
      .click();
    await expect(page.getByTestId("stopped-mark")).toBeVisible({
      timeout: 30_000,
    });
    await expect(sentPhoto).toBeVisible();
    await expect(page.getByTestId("attachment-input")).toBeEnabled();
    await expect(page.getByRole("button", { name: "사진 첨부" })).toBeEnabled();
    const attachment = await page.request.get(
      `/api/chat/conversations/${conversationId}/attachments/${attachmentId}`,
    );
    expect(attachment.ok()).toBeTruthy();
  });

  await test.step("입력칸에 초점이 있어도 Esc 로 답을 중지한다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await hermes.holdNextRun();
    await beginHeldTurn(page, "중지 입력 Esc 검사");
    await hermes.waitForHeldRun();
    await waitForAnswerFragment(page);
    // 대역이 실행을 받은 뒤에도 화면은 `started` 사건을 받아야 실행 번호를 안다. 그전의 Esc 는 멈출 실행이 없다.
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toBeEnabled();
    await page.getByRole("textbox", { name: "메시지" }).focus();
    await page.keyboard.press("Escape");
    await expect(page.getByTestId("stopped-mark")).toBeVisible({
      timeout: 30_000,
    });
  });

  await test.step("중지에 마우스를 올려 풀이가 열려 있어도 첫 Esc 로 답을 중지한다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await hermes.holdNextRun();
    await beginHeldTurn(page, "중지 풀이 Esc 검사");
    await hermes.waitForHeldRun();
    await expect(page).toHaveURL(CONVERSATION_URL);
    const stop = page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "중지" });
    await expect(stop).toBeEnabled();
    await waitForViewTransition(page);
    await stop.hover();
    await expect(page.getByRole("tooltip")).toHaveText("중지");
    await page.keyboard.press("Escape");
    await expect(page.getByRole("tooltip")).toHaveCount(0);
    // 멈춘 답은 받은 조각이 있으면 중지 표시를, 없으면 답이 없다는 안내를 남긴다. 어느 쪽이든 멈춘 것이다.
    await expect(
      page
        .getByTestId("stopped-mark")
        .or(page.getByTestId("no-answer"))
        .first(),
    ).toBeVisible({ timeout: 30_000 });
  });

  await test.step("닫히는 중인 풀이가 남아 있어도 Esc 로 답을 중지한다", async () => {
    await startNextCondition(page);
    // 마우스를 올려 여는 풀이는 넓은 화면에서만 확인한다
    if (testInfo.project.name !== "desktop") return;
    await page.emulateMedia({ reducedMotion: "no-preference" });
    await hermes.holdNextRun();
    await beginHeldTurn(page, "닫히는 풀이 Esc 검사");
    await hermes.waitForHeldRun();
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toBeEnabled();
    // 보내기 단추에서 남은 풀이가 사라진 뒤 대상 풀이를 연다.
    await page.mouse.move(600, 300);
    await expect(page.getByRole("tooltip")).toHaveCount(0);
    // 실행 중에 글을 쓰면 다음 메시지로 보낼 수 있어 「보내기」 가 켜진다. 그 풀이를 연다.
    const composer = page.getByRole("textbox", { name: "메시지" });
    await composer.fill("다음에 보낼 글");
    const send = page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "보내기", exact: true });
    await expect(send).toBeEnabled();
    await send.hover();
    const tooltip = page.getByRole("tooltip", {
      name: "보내기",
      exact: true,
    });
    await expect(tooltip).toBeVisible();
    const content = page.locator('[data-slot="tooltip-content"]').filter({
      hasText: "보내기",
    });
    // 이 풀이의 닫히는 움직임만 늘려 닫힌 채 남아 있는 동안 Esc 를 누른다.
    await content.evaluate((element: HTMLElement) => {
      element.style.animationDuration = "5s";
    });
    await page.mouse.move(600, 300, { steps: 10 });
    await expect(content).toHaveAttribute("data-state", "closed");
    await expect(content).toBeVisible();
    await page.getByRole("textbox", { name: "메시지" }).focus();
    await page.keyboard.press("Escape");
    await expect(
      page
        .getByTestId("stopped-mark")
        .or(page.getByTestId("no-answer"))
        .first(),
    ).toBeVisible({ timeout: 30_000 });
  });
});
