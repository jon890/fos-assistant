import { expect, test } from "./fixtures.ts";

const shellId = "01910000-0000-7000-8000-000000000001";
const deletedId = "01910000-0000-7000-8000-000000000002";
const backgroundId = "01910000-0000-7000-8000-000000000003";
const conversation = "01910000-0000-7000-8000-000000000014";
const recorded = {
  publicId: shellId,
  agentName: "도구 비서",
  conversationPublicId: conversation,
  executionId: 12,
  deletedConversation: false,
  kind: "SHELL",
  target: "실행 공간",
  summary: "실행 공간에서 명령을 실행했다",
  occurredAt: "2026-12-04T01:00:00Z",
  result: "DONE",
  rawErased: false,
  hasRaw: true,
};
const deleted = {
  ...recorded,
  publicId: deletedId,
  agentName: "메일 비서",
  conversationPublicId: null,
  executionId: null,
  deletedConversation: true,
  kind: "SEND",
  target: "이메일",
  summary: "메일을 보냈다",
  rawErased: true,
  hasRaw: false,
};
const background = {
  ...recorded,
  publicId: backgroundId,
  conversationPublicId: null,
  executionId: 15,
  kind: "SECRET",
  target: "로그인",
  summary: "저장한 로그인을 꺼냈다",
  result: null,
  hasRaw: false,
};
const agents = [
  { id: 3, name: "도구 비서" },
  { id: 4, name: "메일 비서" },
];

test("설정의 작업 기록에서 내역을 이어 보고 에이전트와 종류를 함께 고른다 @both", async ({
  page,
}) => {
  let rawRequests = 0;
  await page.route(/\/api\/work-log(?:\?.*)?$/, async (route) => {
    const query = new URL(route.request().url()).searchParams;
    const cursor = query.get("cursor");
    const agentId = query.get("agentId");
    const kind = query.get("kind");

    if (cursor === deletedId) {
      await route.fulfill({
        json: { items: [background], nextCursor: null, agents: [] },
      });
      return;
    }
    const items =
      kind === "SEND"
        ? agentId === "3"
          ? []
          : [deleted]
        : [recorded, deleted];
    await route.fulfill({
      json: { items, agents, nextCursor: kind ? null : deletedId },
    });
  });
  await page.route(`**/api/work-log/${shellId}/raw`, async (route) => {
    rawRequests++;
    await route.fulfill({
      json: { head: "<b>원문 예시</b>", bytes: 70_000, sha256: "a".repeat(64) },
    });
  });

  await page.goto("/todo");
  await page
    .getByTestId("todo-finished")
    .getByRole("link", { name: "작업 기록" })
    .click();
  await expect(page).toHaveURL(/\/settings\/work-log$/);
  const main = page.getByRole("main");
  await expect(main.getByRole("heading", { name: "작업 기록" })).toBeVisible();
  const rows = main.getByRole("article");
  await expect(rows).toHaveCount(2);
  await expect(
    rows.nth(0).getByRole("link", { name: "대화 보기" }),
  ).toHaveAttribute("href", `/chat/${conversation}`);
  await expect(
    rows.nth(0).getByRole("link", { name: "실행 기록 보기" }),
  ).toHaveAttribute("href", "/executions/12");
  await expect(rows.nth(1).getByText("지운 대화")).toBeVisible();
  await expect(rows.nth(1).getByText("원문 삭제됨")).toBeVisible();
  await expect(rows.nth(1).getByRole("link")).toHaveCount(0);
  expect(rawRequests).toBe(0);
  await rows.nth(0).getByRole("button", { name: "원문 보기" }).click();
  await expect(
    rows.nth(0).getByText("<b>원문 예시</b>", { exact: true }),
  ).toBeVisible();
  await expect(rows.nth(0).getByText("70,000바이트")).toBeVisible();
  await expect(rows.nth(0).getByText("a".repeat(64))).toBeVisible();
  expect(rawRequests).toBe(1);
  await expect
    .poll(() =>
      page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    )
    .toBe(true);
  await rows.nth(0).getByRole("button", { name: "원문 접기" }).click();
  await expect(
    rows.nth(0).getByText("<b>원문 예시</b>", { exact: true }),
  ).toHaveCount(0);

  await main.getByRole("button", { name: "더 보기" }).click();
  await expect(rows).toHaveCount(3);
  await expect(
    rows.nth(2).getByRole("link", { name: "실행 기록 보기" }),
  ).toHaveAttribute("href", "/executions/15");
  await expect(
    rows.nth(2).getByRole("link", { name: "대화 보기" }),
  ).toHaveCount(0);
  await expect(
    rows.nth(2).getByRole("button", { name: "원문 보기" }),
  ).toHaveCount(0);
  await expect(main.getByRole("button", { name: "더 보기" })).toHaveCount(0);

  await main.getByLabel("종류").selectOption("SEND");
  await expect(rows).toHaveCount(1);
  await expect(rows.first().getByText("메일을 보냈다")).toBeVisible();
  await main.getByLabel("에이전트").selectOption("3");
  await expect(main.getByText("조건에 맞는 작업 기록이 없어요.")).toBeVisible();
  await main.getByLabel("에이전트").selectOption("4");
  await expect(rows.first().getByText("메일을 보냈다")).toBeVisible();
});
