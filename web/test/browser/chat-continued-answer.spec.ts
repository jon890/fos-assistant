import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type { Page, Route, TestInfo } from "../../node_modules/@playwright/test/index.js";
import { asPage, messagePages } from "./message-pages.ts";

/**
 * 로그인을 마친 뒤 이어 간 답을 앞 답에 붙여 그리는지 본다(multi-task-card 스펙 REQ10, 설계 「비서의 먼저 로그인(PR4)」).
 *
 * <p>서버가 이어 가는 turn 을 열고 `continuesMessageId` 를 적는 것은 backend 의 `ConnectorHandoffEndpointTest` 가 본다.
 * 여기서는 그 모양의 줄을 이력 응답 끝에 더해 화면이 내 메시지 없이 같은 답 아래에 붙여 그리는 것만 본다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };

async function signInAsNewPerson(page: Page, testInfo: TestInfo) {
  const profile = `contans${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
  const person = { email: `${profile}@example.com`, name: "이어짐 사람" };
  await setSession(page.context(), ADMIN);
  const added = await page.request.post("/api/admin/people", {
    data: { email: person.email, displayName: person.name, hermesProfile: profile },
  });
  expect(added.ok(), `사람을 더하지 못했다: ${added.status()} ${await added.text()}`).toBeTruthy();
  await setSession(page.context(), person);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
}

test("로그인 뒤 이어 간 답은 내 메시지 없이 앞 답 바로 아래에 머리 줄 없이 붙는다", async ({ page }, testInfo) => {
  await signInAsNewPerson(page, testInfo);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const roomId = new URL(page.url()).pathname.split("/").at(-1)!;
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("주문 목록 정리해 줘");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);

  await page.route(messagePages(roomId), async (route: Route) => {
    const response = await route.fetch();
    const turns = (await response.json()).messages as Record<string, unknown>[];
    const answer = turns.findLast((turn) => turn.role === "ASSISTANT")!;
    await route.fulfill({
      response,
      json: asPage([
        ...turns,
        {
          ...answer,
          id: 9_000_000_040,
          content: "로그인을 마쳐서 이어서 정리했어요",
          replacesMessageId: null,
          continuesMessageId: answer.id,
        },
      ]),
    });
  });
  await page.reload();

  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(2);
  const [first, continued] = [answers.nth(0), answers.nth(1)];
  await expect(continued).toContainText("로그인을 마쳐서 이어서 정리했어요");
  await expect(continued).toHaveAttribute("data-continued", "");
  await expect(first).not.toHaveAttribute("data-continued", "");
  // 내 메시지는 처음 보낸 하나뿐이고, 이어진 답에는 이름표와 이름, 보낸 시각 줄이 없다
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  await expect(continued.getByTestId("answer-agent-name")).toHaveCount(0);
  await expect(continued.locator("time")).toHaveCount(0);

  // 앞 답 바로 아래에 붙는다. 보통 답 사이 간격(1.5rem)보다 좁다
  const above = await first.boundingBox();
  const below = await continued.boundingBox();
  expect(above && below).toBeTruthy();
  const gap = below!.y - (above!.y + above!.height);
  expect(gap).toBeGreaterThanOrEqual(0);
  expect(gap).toBeLessThan(16);
  // 좁은 화면에서도 가로로 넘치지 않는다
  const width = page.viewportSize()!.width;
  expect(below!.x + below!.width).toBeLessThanOrEqual(width);
});
