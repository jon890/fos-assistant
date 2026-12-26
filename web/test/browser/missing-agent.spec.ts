import { expect, test } from "./fixtures.ts";
import { openAddMenu } from "./helpers.ts";
import { asPage } from "./message-pages.ts";

const MISSING_ID = "0b1c2d3e-4f50-4a6b-8c7d-9e0f1a2b3c4d";

test("에이전트 행이 없는 기본 대화에는 다른 에이전트의 모델과 사진 단추를 주지 않는다", async ({
  page,
}) => {
  await page.route(`**/api/chat/conversations/${MISSING_ID}`, (route) =>
    route.fulfill({
      json: {
        id: MISSING_ID,
        title: "에이전트 행이 없는 대화",
        agentCode: null,
        agentName: null,
        purpose: "ROOM",
        writable: true,
      },
    }),
  );
  await page.route(`**/api/chat/conversations/${MISSING_ID}/running`, (route) =>
    route.fulfill({
      json: { running: false, executionId: null, startedAt: null },
    }),
  );
  await page.route(
    `**/api/chat/conversations/${MISSING_ID}/messages/page*`,
    (route) => route.fulfill({ json: asPage([]) }),
  );

  // 에이전트 목록이 대화 한 줄보다 늦게 도착하게 붙든다. 빈 코드가 첫 에이전트의 코드로 채워지는 경쟁을 만든다.
  let releaseAgents: () => void = () => {};
  const agentsHeld = new Promise<void>((resolve) => {
    releaseAgents = resolve;
  });
  await page.route("**/api/agents", async (route) => {
    await agentsHeld;
    await route.continue();
  });

  await page.goto(`/chat/${MISSING_ID}`);

  await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible({
    timeout: 15_000,
  });

  const agentsLoaded = page.waitForResponse(
    (response) => new URL(response.url()).pathname === "/api/agents",
  );
  releaseAgents();
  await (await agentsLoaded).finished();
  // 응답을 받은 뒤 화면이 다시 그려질 시간을 준다. 그 전에는 사진 단추가 없다는 확인이 그리기 전에 통과한다.
  await page.evaluate(
    () =>
      new Promise<void>((resolve) => {
        requestAnimationFrame(() => requestAnimationFrame(() => resolve()));
      }),
  );

  await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
  await openAddMenu(page);
  await expect(page.getByTestId("model-tier-picker")).toHaveAttribute(
    "data-disabled",
  );
  await expect(page.getByRole("menuitem", { name: "사진" })).toHaveCount(0);
});
