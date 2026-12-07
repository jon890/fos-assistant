import { STEER_PROBE } from "../../../test/e2e/fake-hermes.ts";
import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { CONTROL_PLANE_BASE_URL, JWT_SECRET, TEST_EMAIL } from "./settings.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/** 가짜 Hermes 의 판정 profile 이 방향 바꾸기로 답하는 표식이다(답 중 글 판단 설계 「검증 전략」). */
const STEER_MARK = " [[judge:steer]]";
const MID_TURN_PATH = `${CONTROL_PLANE_BASE_URL}/api/v1/test-support/mid-turn/me`;

async function testToken(): Promise<string> {
  return new SignJWT({ name: "브라우저 검사 사용자" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(TEST_EMAIL)
    .setIssuedAt()
    .setExpirationTime("2m")
    .sign(new TextEncoder().encode(JWT_SECRET));
}

// 서버는 답 중 글 판단을 끈 채 뜬다. 이 검사만 테스트 지원 경로로 켜고 끝나면 끈다. 판정 대역의 기본 답은 새 요청이라
// 그 사이 다른 검사의 대기 글도 지금처럼 답이 끝난 뒤 간다.
test.beforeEach(async ({ request }) => {
  const response = await request.put(MID_TURN_PATH, { headers: { Authorization: `Bearer ${await testToken()}` } });
  expect(response.ok()).toBeTruthy();
});

test.afterEach(async ({ request }) => {
  await request.delete(MID_TURN_PATH, { headers: { Authorization: `Bearer ${await testToken()}` } });
});

function composer(page: Page) {
  return page.getByTestId("composer-shell");
}

function messageBox(page: Page) {
  return page.getByRole("textbox", { name: "메시지" });
}

/** 대화 줄의 사용자 말풍선과 답을 화면 순서대로 「역할:글」 로 읽는다. */
async function rowOrder(page: Page): Promise<string[]> {
  return page
    .locator("[data-testid='user-message'], [data-testid='assistant-message']")
    .evaluateAll((rows) =>
      // 사용자 말풍선은 보낸 시각을 함께 담으므로 글 단락만 읽는다.
      rows.map(
        (row) =>
          `${row.getAttribute("data-testid")}:${(row.querySelector("p")?.textContent ?? "").trim()}`,
      ),
    );
}

test("답이 도는 중 방향 바꾸기로 판단한 입력창 글은 그 답 바로 위 「전달됨」 말풍선이 된다", async ({
  page,
  hermes,
}) => {
  await hermes.holdNextRun();
  await page.goto("/new");
  await messageBox(page).fill(STEER_PROBE);
  await composer(page).getByRole("button", { name: "보내기" }).click();
  await hermes.waitForHeldRun();
  await expect(page).toHaveURL(CONVERSATION_URL);
  await expect(composer(page).getByRole("button", { name: "중지" })).toBeEnabled();

  await messageBox(page).fill(`창가로${STEER_MARK}`);
  await composer(page).getByRole("button", { name: "보내기" }).click();
  const bubble = page
    .getByRole("listitem")
    .filter({ has: page.getByTestId("user-message").getByText(`창가로${STEER_MARK}`) });
  await expect(bubble.getByTestId("steer-state")).toHaveText("전달됨");
  await expect(bubble.getByTestId("steer-child-notice")).toHaveCount(0);
  // 받은 글은 대기 칸에 남지 않는다. 대기 칸과 말풍선이 다른 자리라 헷갈리지 않는다.
  await expect(page.getByTestId("pending-item")).toHaveCount(0);
  await expect(messageBox(page)).toHaveValue("");

  await hermes.releaseHeldRun();
  await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
    timeout: 30_000,
  });
  await expect(composer(page).getByRole("button", { name: "중지" })).toHaveCount(
    0,
    { timeout: 30_000 },
  );
  // 이력을 다시 읽은 뒤에도 질문, 말풍선, 답 순서이고 상태가 남는다.
  expect(await rowOrder(page)).toEqual([
    `user-message:${STEER_PROBE}`,
    `user-message:창가로${STEER_MARK}`,
    expect.stringMatching(/^assistant-message:/),
  ]);
  await expect(bubble.getByTestId("steer-state")).toHaveText("전달됨");
  const answer = page.getByTestId("assistant-message").last();
  await expect(answer.getByRole("button", { name: "답 복사" })).toBeVisible();
  await expect(page.getByTestId("no-answer")).toHaveCount(0);

  await page.reload();
  await expect(bubble.getByTestId("steer-state")).toHaveText("전달됨");
  expect(await rowOrder(page)).toHaveLength(3);
});
