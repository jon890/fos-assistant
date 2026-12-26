import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import {
  openStart,
  clickAndWaitForResponse,
  waitForViewTransition,
} from "./helpers.ts";
import { messagePages, sliceMessages } from "./message-pages.ts";

type Row = Record<string, unknown> & {
  id: number;
  replacesMessageId: number | null;
};

async function ask(
  page: import("../../node_modules/@playwright/test/index.js").Page,
  text: string,
) {
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
  await expect(page.getByTestId("assistant-message").last()).toBeVisible({
    timeout: 30_000,
  });
  // 답이 끝난 뒤에 돌려준다. 답이 오는 동안 이어 보낸 글은 대기 메시지로 쌓인다.
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0, { timeout: 30_000 });
}

test("답은 다시 생성하지 않고 이전 판을 넘겨 보며 답 없는 질문만 다시 시도한다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("답 아래에 다시 생성 단추가 없다", async () => {
    await openStart(page);
    await ask(page, "다시 생성 단추 없음 검사");
    const answer = page.getByTestId("assistant-message").last();
    await expect(
      answer.getByRole("button", { name: "답 복사", exact: true }),
    ).toBeVisible();
    await expect(
      answer.getByRole("button", { name: "답 다시 만들기" }),
    ).toHaveCount(0);
    await expect(
      page.getByRole("button", { name: "다시 시도", exact: true }),
    ).toHaveCount(0);
  });

  await test.step("답 없는 질문을 다시 시도해 같은 질문에 답을 붙인다", async () => {
    await startNextCondition(page);
    await hermes.holdNextRun();
    await openStart(page);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("중지 조각 전 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();
    await expect(page).toHaveURL(CONVERSATION_URL);
    const stop = page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "중지" });
    await expect(stop).toBeEnabled();
    await waitForViewTransition(page);
    await clickAndWaitForResponse(
      page,
      stop,
      "POST",
      /\/api\/chat\/executions\/\d+\/stop$/,
    );
    await expect(page.getByTestId("no-answer")).toBeVisible({
      timeout: 30_000,
    });
    await page.getByRole("button", { name: "다시 시도" }).click();
    await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
      timeout: 30_000,
    });
    await expect(page.getByTestId("no-answer")).toHaveCount(0);
    await expect(page.getByTestId("user-message")).toHaveCount(1);
    await page.reload();
    await expect(page.getByTestId("user-message")).toHaveCount(1);
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  });

  await test.step("이미 다시 생성해 둔 답은 이전 판을 넘겨 볼 수 있다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await openStart(page);
    await ask(page, "이전 판 넘기기 검사");
    await expect(page).toHaveURL(CONVERSATION_URL);
    const conversationId = new URL(page.url()).pathname.split("/").at(-1)!;
    const response = await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    );
    expect(response.ok()).toBeTruthy();
    const { messages } = (await response.json()) as { messages: Row[] };
    const first = messages.find((message) => message.role === "ASSISTANT")!;
    // 기능을 없애기 전에 다시 생성으로 쌓인 판을 본뜬다. 새 판이 옛 답을 `replacesMessageId` 로 가리킨다.
    const rows: Row[] = [
      ...messages,
      {
        ...first,
        id: first.id + 1000,
        replacesMessageId: first.id,
        content: "다시 만든 답이에요",
      },
    ];
    await page.route(messagePages(conversationId), (route) =>
      route.fulfill({ json: sliceMessages(rows, route.request().url()) }),
    );
    await page.reload();
    const answer = page.getByTestId("assistant-message").last();
    await expect(page.getByTestId("version-label")).toHaveText("2/2");
    await expect(answer).toContainText("다시 만든 답이에요");
    await page.getByRole("button", { name: "이전 답" }).last().click();
    await expect(page.getByTestId("version-label")).toHaveText("1/2");
    await expect(answer).not.toContainText("다시 만든 답이에요");
    await expect(
      answer.getByRole("button", { name: "답 다시 만들기" }),
    ).toHaveCount(0);
  });

  await test.step("사용자 메시지에는 수정 단추가 없다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await openStart(page);
    await ask(page, "첫 질문");
    await ask(page, "둘째 질문");
    await expect(
      page.getByTestId("user-message").getByRole("button", { name: "수정" }),
    ).toHaveCount(0);
  });

  await test.step("새 질문을 보내는 동안 이전 turn 을 계속 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await openStart(page);
    await ask(page, "이전 turn 유지 검사");
    await hermes.holdNextRun();
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("새 질문 대기 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();
    await expect(page.getByTestId("user-message")).toHaveCount(2);
    await expect(page.getByTestId("assistant-message").first()).toContainText(
      "이전 turn 유지 검사",
    );
    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "중지" })
      .click();
  });
});
