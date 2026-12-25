import type { Locator, Page } from "@playwright/test";
import { expect, test } from "./fixtures.ts";
import { routeHandoffEvents } from "./helpers.ts";
import { HANDOFF, ID, STATE } from "./login-card-fixture.ts";
import { openSheet } from "./login-input.ts";
import { taskCardFixture } from "./task-card-fixture.ts";

/*
 * 로그인 카드가 답 아래에서 맡긴 일 카드 안으로 자리를 옮길 때다. 근거는 docs/features/browser/in-chat-login/design.md 의
 * 「자리를 옮겨도 남는 카드」 다. 대화와 답은 실제로 만들고 넘기기, 카드 상태, 맡긴 일 목록만 대역한다.
 */

const OTHER = "0190f5b4-0000-7000-8000-0000000000ab";
const USER = "fos-test-user";
const SECRET = "fos-test-secret-Wb1";

type Scene = {
  /** 열린 넘기기 번호다 */
  handoffId: string;
  /** 참이면 맡긴 일 카드가 그 넘기기를 갖는다 */
  attached: boolean;
  state: object;
};

/** 답 아래에 펼친 로그인 카드를 준비한다. `scene` 을 바꾸고 `reread` 를 부르면 화면이 목록을 다시 읽는다. */
async function openCard(page: Page, state: object = STATE) {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  const scene: Scene = { handoffId: ID, attached: false, state };
  const posts: unknown[] = [];
  const base = `**/api/chat/conversations/${conversationId}`;
  const events = await routeHandoffEvents(page, conversationId);
  await page.route(`${base}/handoffs`, (route) =>
    route.fulfill({
      json: [
        {
          ...HANDOFF,
          handoffId: scene.handoffId,
          originExecutionId: executionId,
        },
      ],
    }),
  );
  await page.route(`${base}/tasks`, (route) =>
    route.fulfill({
      json: {
        recheckAt: null,
        cards: [
          taskCardFixture({
            taskId: executionId + 1000,
            answerExecutionId: executionId,
            state: scene.attached ? "NEEDS_ACTION" : "RUNNING",
            startedAt: "2026-12-24T01:00:00Z",
            handoffIds: scene.attached ? [scene.handoffId] : [],
          }),
        ],
      },
    }),
  );
  await page.route("**/handoffs/*/login", (route) => {
    if (route.request().method() === "POST")
      posts.push(route.request().postDataJSON());
    return route.fulfill({ json: scene.state });
  });
  await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
  const card = page.getByTestId("login-card");
  const inTask = page.getByTestId("task-card").getByTestId("login-card");
  await expect(card).toHaveAttribute("data-expanded", "true");
  await expect(page.getByTestId("task-card")).toBeVisible();
  await expect(inTask).toHaveCount(0);
  return { card, inTask, scene, posts, reread: events.bump };
}

function narrow(page: Page) {
  return (page.viewportSize()?.width ?? 1280) < 1024;
}

/** 칸이 있는 자리다. 좁은 화면은 전체 화면 입력창, 넓은 화면은 카드다. */
async function fieldsOf(page: Page, card: Locator) {
  return narrow(page) ? openSheet(page, card, "아이디") : card;
}

test("로그인 값을 넣는 중에 카드가 맡긴 일 카드 안으로 옮겨져도 넣던 값과 초점, 열린 입력창이 그대로 남는다 @both", async ({
  page,
}) => {
  const { card, inTask, scene, posts, reread } = await openCard(page);
  const fields = await fieldsOf(page, card);
  await fields.getByLabel("아이디").fill(USER);
  const password = fields.getByLabel("비밀번호");
  await password.fill(SECRET);
  await password.evaluate((input: HTMLInputElement) =>
    input.setSelectionRange(3, 5),
  );

  scene.attached = true;
  await reread();
  await expect(inTask).toHaveCount(1);
  await expect(card).toHaveCount(1);

  await expect(fields).toBeVisible();
  await expect(fields.getByLabel("아이디")).toHaveValue(USER);
  await expect(password).toHaveValue(SECRET);
  await expect(password).toBeFocused();
  expect(
    await password.evaluate((input: HTMLInputElement) => [
      input.selectionStart,
      input.selectionEnd,
    ]),
  ).toEqual([3, 5]);

  await test.step("값은 브라우저 저장소와 주소에 남기지 않는다", async () => {
    const kept = await page.evaluate(() =>
      JSON.stringify([
        { ...localStorage },
        { ...sessionStorage },
        location.href,
        history.state,
      ]),
    );
    expect(kept).not.toContain(SECRET);
  });

  await test.step("옮긴 카드에서 그대로 제출한다", async () => {
    await fields.getByRole("button", { name: "네이버로 로그인" }).click();
    await expect
      .poll(() => posts)
      .toEqual([{ username: USER, password: SECRET, site: "naver.com" }]);
  });
});

test("카드가 자리를 옮기며 로그인 사이트가 바뀌면 비밀번호를 비우고, 다른 로그인 카드로 바뀌면 모두 비운다 @both", async ({
  page,
}) => {
  const { card, inTask, scene, posts, reread } = await openCard(page);
  const fields = await fieldsOf(page, card);
  await fields.getByLabel("아이디").fill(USER);
  await fields.getByLabel("비밀번호").fill(SECRET);

  await test.step("사이트가 바뀌면 아이디만 남는다", async () => {
    scene.attached = true;
    scene.state = { ...STATE, site: "example.com", siteName: "example.com" };
    await reread();
    await expect(inTask).toHaveCount(1);
    await expect(card).toContainText("example.com 로그인");
    await expect(fields.getByLabel("비밀번호")).toHaveValue("");
    await expect(fields.getByLabel("아이디")).toHaveValue(USER);
  });

  await test.step("다른 넘기기의 카드는 빈 칸으로 새로 그리고 입력창도 닫혀 있다", async () => {
    await fields.getByLabel("비밀번호").fill(SECRET);
    scene.handoffId = OTHER;
    await reread();
    await expect(
      page.locator(`[data-handoff-card="${OTHER}"][data-expanded="true"]`),
    ).toHaveCount(1);
    await expect(page.locator(`[data-handoff-card="${ID}"]`)).toHaveCount(0);
    await expect(card.getByLabel("아이디")).toHaveValue("");
    await expect(card.getByLabel("비밀번호")).toHaveValue("");
    if (narrow(page))
      await expect(page.getByTestId("login-sheet")).toBeHidden();
    expect(posts).toEqual([]);
  });
});

test("도메인이 긴 사이트의 로그인 카드는 맡긴 일 카드 안에서 틀을 넘지 않고 도메인 끝까지 보인다 @both", async ({
  page,
}) => {
  const site = "haneulsijang-online-grocery-mall.co.kr";
  const { card, inTask, scene, reread } = await openCard(page, {
    ...STATE,
    site,
    siteName: site,
  });
  scene.attached = true;
  await reread();
  await expect(inTask).toHaveCount(1);

  const fits = async () => {
    const frame = await page.getByTestId("task-card").boundingBox();
    const box = await card.boundingBox();
    expect(box!.x + box!.width).toBeLessThanOrEqual(frame!.x + frame!.width);
    expect(
      await page
        .getByTestId("message-scroll")
        .evaluate((element) => element.scrollWidth - element.clientWidth),
    ).toBe(0);
  };
  /** 글이 말줄임으로 잘리지 않았는지 본다. */
  const whole = async (title: Locator) => {
    await expect(title).toContainText(site);
    expect(
      await title.evaluate(
        (element) => element.scrollWidth - element.clientWidth,
      ),
    ).toBeLessThanOrEqual(0);
  };

  await test.step("펼친 카드", async () => {
    await fits();
    await whole(card.getByRole("heading"));
    await whole(card.getByRole("button", { name: site }));
  });
  if (narrow(page))
    await test.step("전체 화면 입력창", async () => {
      const sheet = await openSheet(page, card, "아이디");
      await whole(sheet.getByRole("heading"));
      await sheet.getByRole("button", { name: "닫기" }).click();
    });
  await test.step("새로 열어 접힌 카드", async () => {
    await page.reload();
    await expect(card).toHaveAttribute("data-expanded", "false");
    await fits();
    await whole(card.getByText(`${site} 로그인하기`));
  });
});
