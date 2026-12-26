import type { Page, TestInfo } from "@playwright/test";
import { gapOf, installClock, settle, still } from "./card-place-view.ts";
import { expect, test } from "./fixtures.ts";
import { routeHandoffEvents } from "./helpers.ts";
import { HANDOFF, ID, STATE } from "./login-card-fixture.ts";
import { signInAsNewPerson } from "./new-person.ts";
import { taskCardFixture } from "./task-card-fixture.ts";

/*
 * 로그인 카드의 자리와 스크롤, 초점이 앱에서 이어지는지 본다. 근거는 docs/features/browser/in-chat-login/design.md 의 「자리를 옮겨도 남는 카드」
 * 다. 대화와 답은 실제로 만들고 넘기기, 카드 상태, 맡긴 일 목록만 대역한다. 따라가기와 멈추기 같은 화면 안의 판단은 앱을 열지 않는
 * card-place.spec.ts 가 보므로 그런 시나리오는 그쪽에 더한다.
 */

const OTHER = "0190f5b4-0000-7000-8000-0000000000ab";

type Task = ReturnType<typeof taskCardFixture>;
type Reply = { id: number; executionId: number };
type Shared = {
  conversationId: string;
  replies: Reply[];
  cookies: Awaited<ReturnType<ReturnType<Page["context"]>["cookies"]>>;
};
let shared: Shared | undefined;

/** 답이 둘이고 질문이 긴 대화를 새 사용자로 만든다. */
async function createConversation(
  page: Page,
  testInfo: TestInfo,
): Promise<Shared> {
  const agentCode = await signInAsNewPerson(page, testInfo, "cardplace");
  const text = Array.from({ length: 24 }, (_, line) => `${line}`).join("\n\n");
  let conversationId: string | undefined;
  for (let answer = 0; answer < 2; answer++) {
    const sent = await page.request.post("/api/chat", {
      data: { conversationId, text, agentCode },
    });
    expect(sent.ok()).toBeTruthy();
    ({ conversationId } = (await sent.json()) as { conversationId: string });
  }
  const read = await page.request.get(
    `/api/chat/conversations/${conversationId}/messages/page`,
  );
  const { messages } = (await read.json()) as {
    messages: (Reply & { role: string })[];
  };
  const replies = messages.filter((row) => row.role === "ASSISTANT");
  expect(replies).toHaveLength(2);
  return {
    conversationId: conversationId!,
    replies,
    cookies: await page.context().cookies(),
  };
}

/**
 * 읽기만 하는 대화 하나를 폭마다 한 번 만들어 함께 쓰고, 넘기기와 맡긴 일 목록은 테스트마다 대역한다. 이 대화에 글을 보내면 안 된다.
 * 공통 fixture 가 테스트마다 관리자의 기본 대화를 비우므로 이 파일만의 새 사용자로 들어온다. 없으면 만들므로 하나만 골라 돌려도 된다.
 * `scene` 을 바꾸고 `reread` 를 부르면 다시 읽는다. 넘기기는 `origin` 번째 답이 띄운 것이다.
 */
async function stage(
  page: Page,
  testInfo: TestInfo,
  { ids = [ID], origin = 1 } = {},
) {
  if (shared) await page.context().addCookies(shared.cookies);
  else shared = await createConversation(page, testInfo);
  const { conversationId, replies } = shared;
  const scene = { tasks: [] as Task[] };
  const posts: { id: string; body: unknown }[] = [];
  const base = `**/api/chat/conversations/${conversationId}`;
  const events = await routeHandoffEvents(page, conversationId);
  await page.route(`${base}/handoffs`, (route) =>
    route.fulfill({
      json: ids.map((handoffId) => ({
        ...HANDOFF,
        handoffId,
        originExecutionId: replies[origin].executionId,
      })),
    }),
  );
  await page.route(`${base}/tasks`, (route) =>
    route.fulfill({ json: { recheckAt: null, cards: scene.tasks } }),
  );
  await page.route("**/handoffs/*/login", (route) => {
    if (route.request().method() === "POST")
      posts.push({
        id: route.request().url().split("/").at(-2)!,
        body: route.request().postDataJSON(),
      });
    return route.fulfill({ json: STATE });
  });
  return {
    url: `/chat/${conversationId}`,
    noticeUrl: `/chat/${conversationId}?handoff=${conversationId}`,
    base,
    replies,
    scene,
    posts,
    reread: events.bump,
  };
}

/** 응답을 붙잡아 둔다. `release` 를 부르면 이어 간다. */
async function hold(page: Page, url: string) {
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(url, async (route) => {
    await held;
    await route.fallback();
  });
  return release;
}

function task(taskId: number, answer: Reply, extra: Partial<Task> = {}) {
  return taskCardFixture({
    taskId,
    answerExecutionId: answer.executionId,
    state: "NEEDS_ACTION",
    startedAt: "2026-12-24T01:00:00Z",
    handoffIds: [ID],
    ...extra,
  });
}

function loginOf(page: Page, id = ID) {
  return page.locator(`[data-handoff-card="${id}"]`);
}

test("로그인 카드가 이미 기다리는 긴 대화를 열면 다른 목록보다 넘기기를 늦게 읽어도 카드가 끝까지 보인다 @both", async ({
  page,
}, testInfo) => {
  await installClock(page);
  const { url, base, scene, replies } = await stage(page, testInfo);
  scene.tasks = [
    task(900_001, replies[0], { state: "RUNNING", handoffIds: [] }),
  ];
  // 카드가 놓인 뒤 다른 목록이 와서 맨 아래를 다시 맞추면 결함이 가려진다. 넘기기를 맨 뒤에 준다
  const release = await hold(page, `${base}/handoffs`);
  await page.goto(url);
  await expect(page.getByTestId("task-card")).toHaveCount(1);
  // 맨 아래를 따라가는 중으로 보는 거리(100px) 안이다
  await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(100);
  // 입력창 위의 맡긴 일 줄은 조건이 400ms 이어진 뒤 나타나 목록의 창을 줄인다. 그것까지 끝난 뒤에 놓는다
  await page.clock.runFor(500);
  await expect(page.getByTestId("work-strip")).toBeVisible();
  await still(page);
  release();

  const card = loginOf(page);
  await expect(card).toContainText("네이버 로그인하기");
  await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(1);
  await expect(card).toBeInViewport({ ratio: 1 });
});

test("알림으로 간 로그인 카드가 늦게 온 맡긴 일 목록 때문에 뒤로 옮겨져도 화면에 보인다 @both", async ({
  page,
}, testInfo) => {
  await installClock(page);
  const { noticeUrl, base, scene, replies } = await stage(page, testInfo, {
    origin: 0,
  });
  scene.tasks = [
    task(900_001, replies[0], {
      movedAt: "2026-12-24T02:00:00Z",
      movedAfterMessageId: replies[1].id,
    }),
  ];
  const release = await hold(page, `${base}/tasks`);
  await page.goto(noticeUrl);
  const card = loginOf(page);
  await expect(
    page.locator(`[data-message-id="${replies[0].id}"]`).locator(card),
  ).toBeInViewport();
  await expect(card).toHaveAttribute("data-expanded", "true");

  release();
  const moved = page.locator("[data-moved-card]").locator(card);
  await expect(moved).toHaveCount(1);
  await settle(page);
  await expect(moved).toBeInViewport({ ratio: 0.9 });
});

test("로그인 카드 둘에 값을 넣고 함께 옮겨도 치던 칸의 초점이 남고, 값이 섞이지 않으며 누른 카드의 값만 그 넘기기로 보낸다", async ({
  page,
}, testInfo) => {
  const { url, scene, replies, posts, reread } = await stage(page, testInfo, {
    ids: [OTHER, ID],
  });
  await page.goto(url);
  const values = {
    [OTHER]: { username: "second-user", password: "second-secret-Wb1" },
    [ID]: { username: "first-user", password: "first-secret-Wb1" },
  };
  for (const [id, value] of Object.entries(values)) {
    const card = loginOf(page, id);
    await card.getByRole("button", { name: "로그인하기" }).click();
    await card.getByLabel("아이디").fill(value.username);
    await card.getByLabel("비밀번호").fill(value.password);
  }
  // 나중에 넣은 카드는 화면 밖의 앞 답으로, 다른 카드는 마지막 답의 맡긴 일 카드로 옮긴다
  scene.tasks = [
    task(900_001, replies[0]),
    task(900_002, replies[1], { handoffIds: [OTHER] }),
  ];
  await reread();
  await expect(
    page.getByTestId("task-card").getByTestId("login-card"),
  ).toHaveCount(2);
  await test.step("치던 칸의 초점이 남고 그 칸이 보인다", async () => {
    const password = loginOf(page).getByLabel("비밀번호");
    await expect(password).toBeInViewport({ ratio: 1 });
    await expect(password).toBeFocused();
  });
  await test.step("두 카드의 값이 섞이지 않는다", async () => {
    for (const [id, value] of Object.entries(values)) {
      const card = loginOf(page, id);
      await expect(card.getByLabel("아이디")).toHaveValue(value.username);
      await expect(card.getByLabel("비밀번호")).toHaveValue(value.password);
    }
  });
  await test.step("누른 카드의 값만 그 넘기기로 보낸다", async () => {
    await loginOf(page, OTHER)
      .getByRole("button", { name: "네이버로 로그인" })
      .click();
    await expect
      .poll(() => posts)
      .toEqual([{ id: OTHER, body: { ...values[OTHER], site: "naver.com" } }]);
    await expect(loginOf(page).getByLabel("비밀번호")).toHaveValue(
      values[ID].password,
    );
  });
});
