import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";

// 성공으로 끝났는데 답 글이 빈 turn 의 화면이다(docs/features/chat/answer-quality/spec.md 의 REQ21).
// 가짜 Hermes 는 「빈 답 다시 묻기 검사」 에 공백 답을 주고, 다시 묻는 run 에는 받은 글을 되돌려 준다.
// 「빈 답 두 번 검사」 는 다시 묻는 run 도 공백 답이다.

async function send(
  page: import("../../node_modules/@playwright/test/index.js").Page,
  text: string,
) {
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
  await expect(page).toHaveURL(CONVERSATION_URL);
}

test("답이 비면 한 번 다시 물은 답을 보이고 다시 묻는 글은 대화에 남기지 않는다", async ({
  page,
}) => {
  await openStart(page);
  await send(page, "빈 답 다시 묻기 검사");

  const answer = page.getByTestId("assistant-message").last();
  await expect(answer).toContainText("방금 한 일을 사용자에게 답해 줘", {
    timeout: 30_000,
  });
  await expect(page.getByTestId("turn-error")).toHaveCount(0);
  await expect(page.getByTestId("no-answer")).toHaveCount(0);

  // 새로 읽어도 질문 하나에 답 하나다
  await page.reload();
  await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
    timeout: 30_000,
  });
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  await expect(page.getByTestId("user-message")).not.toContainText(
    "방금 한 일을 사용자에게 답해 줘",
  );
});

test("다시 물어도 답이 비면 답을 만들지 못했다는 안내와 다시 시도를 보이고, 다시 시도는 같은 질문을 새로 돌린다", async ({
  page,
}) => {
  await openStart(page);
  await send(page, "빈 답 두 번 검사");

  await expect(page.getByTestId("turn-error")).toContainText(
    "답을 만들지 못했어요",
    { timeout: 30_000 },
  );
  await expect(page.getByTestId("assistant-message")).toHaveCount(0);
  const noAnswer = page.getByTestId("no-answer");
  await expect(noAnswer).toBeVisible();

  await noAnswer.getByRole("button", { name: "다시 시도" }).click();
  // 다시 돌린 질문도 두 번 비어 같은 안내로 끝난다. 사용자 메시지는 늘지 않는다
  await expect(page.getByTestId("turn-error")).toContainText(
    "답을 만들지 못했어요",
    { timeout: 30_000 },
  );
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0, { timeout: 30_000 });
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  await expect(page.getByTestId("no-answer")).toBeVisible();
});
