import {
  STEER_PROBE,
  STEER_UNREAD_PROBE,
} from "../../../test/e2e/fake-hermes.ts";
import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { advanceClockUntil, openStart } from "./helpers.ts";
import { CONTROL_PLANE_BASE_URL, JWT_SECRET, TEST_EMAIL } from "./settings.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/** 가짜 Hermes 의 판정 profile 이 방향 바꾸기로 답하는 표식이다(답 중 글 판단 설계 「검증 전략」). 표식이 없으면 새 요청이다 */
const STEER_MARK = " [[judge:steer]]";
/** 순수한 중지와, 멈춘 뒤 이어서 할 요청이 있는 중지 표식이다 */
const STOP_MARK = " [[judge:stop]]";
const STOP_THEN_MARK = " [[judge:stop+]]";
/** 도는 답을 보고 있는 다른 창은 실행 상태를 이 주기로 다시 읽는다. 가상 시계로 앞당긴다. 화면의 값과 같아야 한다. */
const OBSERVE_INTERVAL_MS = 3_000;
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
  const response = await request.put(MID_TURN_PATH, {
    headers: { Authorization: `Bearer ${await testToken()}` },
  });
  expect(response.ok()).toBeTruthy();
});

test.afterEach(async ({ request }) => {
  await request.delete(MID_TURN_PATH, {
    headers: { Authorization: `Bearer ${await testToken()}` },
  });
});

function composer(page: Page) {
  return page.getByTestId("composer-shell");
}

function messageBox(page: Page) {
  return page.getByRole("textbox", { name: "메시지" });
}

/** 끼운 글을 받는 실행을 붙잡아 둔 채 대화를 연다. 답이 도는 동안의 글을 보내려는 준비다 */
async function beginHeldSteerTurn(
  page: Page,
  hermes: { holdNextRun(): Promise<void>; waitForHeldRun(): Promise<void> },
  input = STEER_PROBE,
) {
  await hermes.holdNextRun();
  await openStart(page);
  await messageBox(page).fill(input);
  await composer(page).getByRole("button", { name: "보내기" }).click();
  await hermes.waitForHeldRun();
  await expect(page).toHaveURL(CONVERSATION_URL);
  await expect(
    composer(page).getByRole("button", { name: "중지" }),
  ).toBeEnabled();
}

async function sendText(page: Page, text: string) {
  await messageBox(page).fill(text);
  await composer(page).getByRole("button", { name: "보내기" }).click();
}

/** 그 글의 사용자 말풍선이 든 줄이다. 대기 말풍선은 뺀다 */
function userRow(page: Page, text: string) {
  return page.getByRole("listitem").filter({
    has: page.getByTestId("user-message").getByText(text, { exact: true }),
  });
}

/** 그 글의 대기 말풍선과 그 아래 판단 한 줄, 「지금 반영」 이다. 대기 말풍선들은 목록의 한 줄에 함께 있다 */
function queuedRow(page: Page, text: string) {
  return page.locator("[data-queued-id]").filter({
    has: page.getByTestId("queued-bubble").getByText(text, { exact: true }),
  });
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

test("답이 도는 중 방향 바꾸기로 판단한 입력창 글은 그 답 바로 위 「지금 답에 반영할게요」 말풍선이 된다", async ({
  page,
  hermes,
}) => {
  await beginHeldSteerTurn(page, hermes);

  const text = `창가로${STEER_MARK}`;
  await sendText(page, text);
  const bubble = userRow(page, text);
  await expect(bubble.getByTestId("steer-state")).toHaveText(
    "지금 답에 반영할게요",
  );
  await expect(bubble.getByTestId("steer-child-notice")).toHaveCount(0);
  // 받은 글은 대기 말풍선으로 남지 않는다. 입력창 위 상자도 없다.
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
  await expect(page.getByTestId("pending-queue")).toHaveCount(0);
  await expect(messageBox(page)).toHaveValue("");

  await hermes.releaseHeldRun();
  await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
    timeout: 30_000,
  });
  await expect(
    composer(page).getByRole("button", { name: "중지" }),
  ).toHaveCount(0, { timeout: 30_000 });
  // 이력을 다시 읽은 뒤에도 질문, 말풍선, 답 순서이고 상태가 남는다.
  expect(await rowOrder(page)).toEqual([
    `user-message:${STEER_PROBE}`,
    `user-message:${text}`,
    expect.stringMatching(/^assistant-message:/),
  ]);
  await expect(bubble.getByTestId("steer-state")).toHaveText(
    "지금 답에 반영할게요",
  );
  const answer = page.getByTestId("assistant-message").last();
  await expect(answer.getByRole("button", { name: "답 복사" })).toBeVisible();
  await expect(page.getByTestId("no-answer")).toHaveCount(0);

  await page.reload();
  await expect(bubble.getByTestId("steer-state")).toHaveText(
    "지금 답에 반영할게요",
  );
  expect(await rowOrder(page)).toHaveLength(3);
});

test("새 요청으로 판단한 글은 「답이 끝나면 할게요」 로 기다리다 「지금 반영」 을 누른 글만 도는 답 위로 옮겨 가고, 다른 창에도 같이 보인다", async ({
  page,
  context,
  hermes,
}) => {
  await page.clock.install();
  await beginHeldSteerTurn(page, hermes);
  const other = await context.newPage();
  await other.goto(page.url());
  await expect(other.getByTestId("user-message")).toHaveCount(1);

  for (const text of ["내일 날씨는?", "검정으로 바꿔 줘"]) {
    await sendText(page, text);
    for (const window of [page, other])
      await expect(
        queuedRow(window, text).getByTestId("queued-line"),
      ).toContainText("답이 끝나면 할게요");
  }
  // 판단을 거친 글은 판단 한 줄만 붙고 「답이 끝나면 읽어요」 는 붙지 않는다.
  await expect(page.getByTestId("queued-status")).toHaveCount(0);
  await expect(
    queuedRow(page, "내일 날씨는?").getByRole("button", { name: "지금 반영" }),
  ).toBeVisible();

  await queuedRow(page, "검정으로 바꿔 줘")
    .getByRole("button", { name: "지금 반영" })
    .click();
  for (const window of [page, other]) {
    await expect(
      userRow(window, "검정으로 바꿔 줘").getByTestId("steer-state"),
    ).toHaveText("지금 답에 반영할게요");
    await expect(window.getByTestId("queued-bubble")).toHaveCount(1);
  }

  // 누르지 않은 글은 답이 끝나면 단추가 사라지고 다음 차례로 간다.
  await hermes.releaseHeldRun();
  await advanceClockUntil(
    other,
    OBSERVE_INTERVAL_MS,
    async () =>
      (await other.getByTestId("assistant-message").count()) === 2 &&
      (await composer(other).getByRole("button", { name: "중지" }).count()) ===
        0,
    "다른 창이 다시 읽은 답 둘과 끝난 차례",
  );
  for (const window of [page, other]) {
    await expect(window.getByTestId("assistant-message")).toHaveCount(2, {
      timeout: 30_000,
    });
    await expect(
      composer(window).getByRole("button", { name: "중지" }),
    ).toHaveCount(0, { timeout: 30_000 });
    await expect(window.getByRole("button", { name: "지금 반영" })).toHaveCount(
      0,
    );
    await expect(window.getByTestId("queued-bubble")).toHaveCount(0);
    expect(await rowOrder(window)).toEqual([
      `user-message:${STEER_PROBE}`,
      "user-message:검정으로 바꿔 줘",
      expect.stringMatching(/^assistant-message:/),
      "user-message:내일 날씨는?",
      expect.stringMatching(/^assistant-message:/),
    ]);
  }
  await other.close();
});

test("답 조각 전에 그만해라고 보내면 그 글에만 멈췄어요가 남고 새로 고쳐도 비서 답이나 다시 시도가 생기지 않는다", async ({
  page,
  hermes,
}) => {
  await beginHeldSteerTurn(page, hermes, STEER_UNREAD_PROBE);
  const text = `그만해${STOP_MARK}`;
  await sendText(page, text);

  async function expectStoppedWithoutAnswer() {
    await expect(userRow(page, text).getByTestId("steer-state")).toHaveText(
      "멈췄어요",
      { timeout: 30_000 },
    );
    await expect(
      composer(page).getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
    await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
    await expect(page.getByTestId("assistant-message")).toHaveCount(0);
    await expect(page.getByTestId("no-answer")).toHaveCount(0);
    await expect(page.getByRole("button", { name: "다시 시도" })).toHaveCount(
      0,
    );
  }

  await expectStoppedWithoutAnswer();
  await page.reload();
  await expectStoppedWithoutAnswer();
});

test("그만해 글은 답을 멈추고 멈춘 답 아래에 「멈췄어요」 로 남으며, 기다리던 글은 멈춰 뒀어요로 남아 보내기를 누르면 다음 차례로 간다", async ({
  page,
  hermes,
}) => {
  await beginHeldSteerTurn(page, hermes);
  await expect(page.getByTestId("assistant-message")).toContainText(
    STEER_PROBE,
  );
  await sendText(page, "창가로");
  await expect(page.getByTestId("queued-line")).toContainText(
    "답이 끝나면 할게요",
  );
  const stop = `그만해${STOP_MARK}`;
  await sendText(page, stop);

  const release = page.getByTestId("pending-release");
  const expectStopped = async () => {
    await expect(page.getByTestId("stopped-mark")).toBeVisible({
      timeout: 30_000,
    });
    await expect(userRow(page, stop).getByTestId("steer-state")).toHaveText(
      "멈췄어요",
    );
    await expect(release).toBeVisible({ timeout: 30_000 });
    await expect(
      composer(page).getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
    // 비서에게 보내지 않은 글이라 마지막 줄이어도 「답을 받지 못했어요」 와 「다시 시도」 를 그리지 않는다.
    await expect(page.getByTestId("no-answer")).toHaveCount(0);
    await expect
      .poll(() => rowOrder(page))
      .toEqual([
        `user-message:${STEER_PROBE}`,
        expect.stringMatching(/^assistant-message:/),
        `user-message:${stop}`,
      ]);
    // 중지 글은 대기 말풍선으로 남지 않는다. 기다리던 글만 남는다.
    await expect(page.getByTestId("queued-bubble")).toHaveCount(1);
    await expect(page.getByTestId("queued-bubble")).toContainText("창가로");
  };
  await expectStopped();
  await page.reload();
  await expectStopped();
  await expect(release).toHaveAccessibleName("멈춘 메시지 보내기");
  await expect(page.getByTestId("queued-status")).toContainText("멈춰 뒀어요");
  await expect(page.getByRole("button", { name: "보내기 취소" })).toHaveCount(
    1,
  );

  // 입력창의 새 글로 푸는 길은 chat-send-loss.test.ts 가 본다.
  await release.click();
  await expect(page.getByTestId("user-message").locator("p")).toHaveText(
    [STEER_PROBE, stop, "창가로"],
    { timeout: 30_000 },
  );
  await expect(page.getByTestId("assistant-message")).toHaveCount(2, {
    timeout: 30_000,
  });
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
});

test("멈춘 뒤 할 요청이 있는 중지 글은 답을 멈추고 그 글로 다음 차례를 열며, 그 말풍선 아래에 「멈췄어요」 가 남는다", async ({
  page,
  hermes,
}) => {
  await beginHeldSteerTurn(page, hermes);
  await expect(page.getByTestId("assistant-message")).toContainText(
    STEER_PROBE,
  );

  const text = `그만하고 대신 노트북 찾아 줘${STOP_THEN_MARK}`;
  await sendText(page, text);
  await expect(page.getByTestId("stopped-mark")).toBeVisible({
    timeout: 30_000,
  });
  await expect(page.getByTestId("assistant-message")).toHaveCount(2, {
    timeout: 30_000,
  });
  const row = userRow(page, text);
  await expect(row.getByTestId("part-line")).toHaveText("멈췄어요");
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0);

  await page.reload();
  await expect(row.getByTestId("part-line")).toHaveText("멈췄어요");
  expect(await rowOrder(page)).toEqual([
    `user-message:${STEER_PROBE}`,
    expect.stringMatching(/^assistant-message:/),
    `user-message:${text}`,
    expect.stringMatching(/^assistant-message:/),
  ]);
});
