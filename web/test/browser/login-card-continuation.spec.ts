import { expect, test } from "./fixtures.ts";
import { STATE, cardWithLogin } from "./login-card-fixture.ts";

test("카드를 닫은 서버가 비서에게 넣은 이어 가기 글은 말풍선으로 보이지 않고 그 답이 앞 답에 붙으며, 새로 열어도 같다 @both", async ({
  page,
}) => {
  const { card, closes } = await cardWithLogin(
    page,
    { ...STATE, step: "HUMAN", fields: [] },
    [],
  );
  const written = page.getByTestId("user-message");
  const answers = page.getByTestId("assistant-message");
  await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();

  // 가짜 Hermes 는 받은 글을 답에 되돌려, 서버가 넣은 글로 이어 갔는지 답으로 안다
  await expect(answers).toHaveCount(2);
  await expect(answers.last()).toContainText(
    "로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
  );
  expect(closes).toEqual([{ outcome: "DONE" }]);
  await expect(written).toHaveCount(1);
  await expect(answers.last()).toHaveAttribute("data-continued", "");

  await page.reload();
  await expect(answers).toHaveCount(2);
  await expect(written).toHaveCount(1);
  await expect(written).toContainText("사이트에서 확인해 줘");
  await expect(answers.last()).toHaveAttribute("data-continued", "");
});

test("사람이 직접 쓴 같은 모양의 글은 말풍선으로 보인다", async ({ page }) => {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = await created.json();
  await page.goto(`/chat/${conversationId}`);
  const text = "로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.";
  await page.getByRole("textbox").fill(text);
  await page.getByRole("textbox").press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  await page.reload();
  await expect(page.getByTestId("user-message")).toHaveCount(2);
  await expect(page.getByTestId("user-message").last()).toContainText(text);
});
