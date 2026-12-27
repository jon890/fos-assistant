import { conversationIdOf, expect, test } from "./fixtures.ts";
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
  const users = page.getByTestId("user-message");
  const answers = page.getByTestId("assistant-message");
  const stop = page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "중지" });
  await openStart(page);

  await test.step("답 아래에 다시 생성 단추가 없고 사용자 메시지에는 수정 단추가 없다", async () => {
    await ask(page, "다시 생성 단추 없음 검사");
    const answer = answers.last();
    await expect(
      answer.getByRole("button", { name: "답 복사", exact: true }),
    ).toBeVisible();
    await expect(
      answer.getByRole("button", { name: "답 다시 만들기" }),
    ).toHaveCount(0);
    await expect(
      page.getByRole("button", { name: "다시 시도", exact: true }),
    ).toHaveCount(0);
    await expect(users).toHaveCount(1);
    await expect(users.getByRole("button", { name: "수정" })).toHaveCount(0);
  });

  await test.step("새 질문을 보내는 동안 이전 turn 을 계속 보이고, 답 없는 질문을 다시 시도하면 같은 질문에 답을 붙인다", async () => {
    await hermes.holdNextRun();
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("중지 조각 전 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();
    await expect(users).toHaveCount(2);
    await expect(answers.first()).toContainText("다시 생성 단추 없음 검사");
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
    // 답이 없는 질문에도 수정 단추가 없다.
    await expect(users.getByRole("button", { name: "수정" })).toHaveCount(0);
    await page.getByRole("button", { name: "다시 시도" }).click();
    await expect(answers).toHaveCount(2, { timeout: 30_000 });
    await expect(page.getByTestId("no-answer")).toHaveCount(0);
    await expect(users).toHaveCount(2);
    await expect(stop).toHaveCount(0, { timeout: 30_000 });
    await page.reload();
    await expect(users).toHaveCount(2);
    await expect(answers).toHaveCount(2);
  });

  await test.step("이미 다시 생성해 둔 답은 이전 판을 넘겨 볼 수 있다", async () => {
    if (testInfo.project.name !== "desktop") return;
    const conversationId = conversationIdOf(page.url());
    const response = await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    );
    expect(response.ok()).toBeTruthy();
    const { messages } = (await response.json()) as { messages: Row[] };
    const last = messages.findLast((message) => message.role === "ASSISTANT")!;
    // 기능을 없애기 전에 다시 생성으로 쌓인 판을 본뜬다. 새 판이 옛 답을 `replacesMessageId` 로 가리킨다.
    const rows: Row[] = [
      ...messages,
      {
        ...last,
        id: last.id + 1000,
        replacesMessageId: last.id,
        content: "다시 만든 답이에요",
      },
    ];
    await page.route(messagePages(conversationId), (route) =>
      route.fulfill({ json: sliceMessages(rows, route.request().url()) }),
    );
    await page.reload();
    const answer = answers.last();
    await expect(page.getByTestId("version-label")).toHaveText("2/2");
    await expect(answer).toContainText("다시 만든 답이에요");
    await page.getByRole("button", { name: "이전 답" }).last().click();
    await expect(page.getByTestId("version-label")).toHaveText("1/2");
    await expect(answer).not.toContainText("다시 만든 답이에요");
    await expect(
      answer.getByRole("button", { name: "답 다시 만들기" }),
    ).toHaveCount(0);
  });
});
