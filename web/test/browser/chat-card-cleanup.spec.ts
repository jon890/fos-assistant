import { expect, test } from "./fixtures.ts";
import { action } from "./approval-action-fixture.ts";
import { LARGE_TEXT_WAYS, largeTextProblems } from "./large-text.ts";
import type { LargeTextWay } from "./large-text.ts";
import { horizontalOverflow } from "./screens.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 대화의 카드는 고르거나 다음 일을 정하는 데 쓰는 글만 보이고, 글 뒤의 면은 불투명하다
 * (docs/features/platform/ui-redesign/spec.md 의 REQ1, REQ10).
 */

const uuid = (index: number) => `0f0e0d0c-0b0a-4908-8706-05040302030${index}`;

/** 고친 카드 넷이 모두 있는 대화를 연다. */
async function openCards(page: Page) {
  const created = await page.request.post("/api/chat", {
    data: { text: `카드 정리 검사 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = (await created.json()) as {
    conversationId: string;
    executionId: number;
  };

  // 답장 상자가 있는 메시지를 하나 만든다
  await page.goto(`/chat/${conversationId}`);
  const answer = page.getByTestId("assistant-message").first();
  await answer.hover();
  await answer.getByRole("button", { name: "답장", exact: true }).click();
  await page.getByRole("textbox", { name: "메시지" }).fill("짧게 다시 써 줘");
  await page.getByRole("button", { name: "보내기" }).click();
  await expect(page.getByTestId("assistant-message")).toHaveCount(2);

  const chat = `**/api/chat/conversations/${conversationId}`;
  await page.route(`${chat}/events`, async () => {
    await new Promise(() => {});
  });
  const unnamed = (index: number, title: string) =>
    action({
      actionId: uuid(index),
      connectorId: "calendar",
      toolName: "create_event",
      title: "이름 없는 동작",
      argsJson: JSON.stringify({ title }),
    });
  await page.route(`${chat}/connector-actions`, (route) =>
    route.fulfill({
      json: [
        action({ actionId: uuid(1), status: "EXECUTING" }),
        unnamed(2, "병원 예약"),
        unnamed(3, "장보기"),
      ],
    }),
  );
  await page.route(`${chat}/login/site-changes`, (route) =>
    route.fulfill({
      json: [
        {
          cardId: "0190f5b4-0000-7000-8000-0000000000aa",
          originExecutionId: executionId,
          site: "네이버",
          tasks: ["쿠팡 주문 내역 찾기", "배송일 확인"],
          state: "OPEN",
          expiresAt: new Date(Date.now() + 86400000).toISOString(),
        },
      ],
    }),
  );
  await page.reload();
}

test("고친 카드는 실제 폭에서 모두 보이고 가로로 넘치지 않는다 @both", async ({
  page,
}) => {
  await openCards(page);
  for (const id of [
    "approval-card",
    "approval-group",
    "reply-box",
    "site-change-card",
  ])
    await expect(page.getByTestId(id)).toBeVisible();
  expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);
});

test("실행 중인 승인 카드는 확인을 부탁하지 않고, 묶음 제목과 답장 상자, 사이트 변경 카드가 규칙대로 보이며 글자를 키워도 넘치지 않는다", async ({
  page,
}) => {
  await openCards(page);

  await test.step("실행 중인 승인 카드는 상태 글만 보인다", async () => {
    const card = page.getByTestId("approval-card");
    await expect(card).toContainText("실행하는 중이에요");
    await expect(card).not.toContainText("내용을 확인해 주세요");
  });

  await test.step("제목을 선언하지 않은 묶음은 한 장의 카드처럼 도구 이름을 보인다", async () => {
    const group = page.getByTestId("approval-group");
    await expect(group.getByRole("heading")).toHaveText("create_event");
    await expect(
      group.getByRole("button", { name: "create_event 2건 펼치기" }),
    ).toBeVisible();
  });

  await test.step("답장 상자의 바탕은 불투명하다", async () => {
    const alpha = await page.getByTestId("reply-box").evaluate((box) => {
      const canvas = document.createElement("canvas");
      canvas.width = canvas.height = 1;
      const pen = canvas.getContext("2d")!;
      pen.fillStyle = getComputedStyle(box).backgroundColor;
      pen.fillRect(0, 0, 1, 1);
      return pen.getImageData(0, 0, 1, 1).data[3];
    });
    expect(alpha).toBe(255);
  });

  await test.step("사이트 변경 카드의 그만둘 일은 주색이 아니라 본문 글자색이다", async () => {
    const card = page.getByTestId("site-change-card");
    const color = (element: Element) => getComputedStyle(element).color;
    const tasks = card.getByText("쿠팡 주문 내역 찾기, 배송일 확인을");
    const title = card.getByText("네이버로 로그인할까요?");
    expect(await tasks.evaluate(color)).toBe(await title.evaluate(color));
  });

  await test.step("360px 에서 글자를 키워도 넘치거나 단추 글자가 잘리지 않는다", async () => {
    for (const way of Object.keys(LARGE_TEXT_WAYS) as LargeTextWay[])
      expect.soft(await largeTextProblems(page, way), way).toEqual([]);
  });
});
