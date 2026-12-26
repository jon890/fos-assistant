import type { Locator, Page, TestInfo } from "@playwright/test";
import { expect, test } from "./fixtures.ts";
import { routeHandoffEvents } from "./helpers.ts";
import { HANDOFF, ID, STATE } from "./login-card-fixture.ts";
import { script, send, signInAsNewPerson } from "./new-person.ts";
import { taskCardFixture } from "./task-card-fixture.ts";

/*
 * 로그인 카드가 놓이거나 옮겨질 때의 스크롤과 초점이다. 근거는 docs/features/browser/in-chat-login/design.md 의 「자리를 옮겨도 남는 카드」
 * 다. 대화와 답은 실제로 만들고 넘기기, 카드 상태, 맡긴 일 목록만 대역한다.
 *
 * 긴 대화를 읽기만 하는 테스트는 `readOnlyConversation` 하나를 함께 쓴다. 글을 보내는 테스트는 `longConversation` 으로 따로 만든다.
 * 화면이 정해진 시간 뒤에 멈추는 것은 `page.clock` 으로 그 시간을 진행해 확인한다.
 */

const OTHER = "0190f5b4-0000-7000-8000-0000000000ab";
const SECRET = "fos-test-secret-Wb1";

const SIMPLE_AUTH = {
  site: "gov.kr",
  siteName: "정부24",
  step: "FORM",
  apps: [{ id: "app-naver", name: "네이버" }],
  fields: [{ kind: "name", label: "이름", secret: false, options: [] }],
  saved: false,
};
const CONNECTION = {
  connectorId: "career",
  connectorTitle: "커리어",
  status: "READY",
  saved: false,
  available: true,
  oauth: null,
  fields: [
    {
      key: "token",
      label: "접속 토큰",
      description: "",
      secret: true,
      required: true,
      pattern: null,
      options: false,
      guideUrl: null,
      guideText: null,
    },
  ],
  examples: [],
  actionSummary: "READ_ONLY",
  secretCopied: false,
};

type Row = { id: number; role: string; executionId: number | null };
type Task = ReturnType<typeof taskCardFixture>;

type Reply = { id: number; executionId: number };
type Conversation = { conversationId: string; replies: Reply[] };
type Scene = { ids?: string[]; origin?: number; need?: string };

/** 답이 `answers` 개인 대화를 지금 사용자로 만든다. */
async function createConversation(
  page: Page,
  answers: number,
  { lines = 8, agentCode = "browser" } = {},
): Promise<Conversation> {
  let conversationId: string | undefined;
  for (let index = 0; index < answers; index++) {
    const sent = await page.request.post("/api/chat", {
      data: {
        conversationId,
        text: Array.from(
          { length: lines },
          (_, line) => `${index}-${line}`,
        ).join("\n\n"),
        agentCode,
      },
    });
    expect(sent.ok()).toBeTruthy();
    ({ conversationId } = (await sent.json()) as { conversationId: string });
  }
  const { messages } = (await (
    await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    )
  ).json()) as { messages: Row[] };
  const replies = messages.filter(
    (row) => row.role === "ASSISTANT" && row.executionId !== null,
  ) as Reply[];
  expect(replies).toHaveLength(answers);
  return { conversationId: conversationId!, replies };
}

/** 이 테스트만 쓰는 대화를 만들고 대역한다. */
async function longConversation(
  page: Page,
  answers: number,
  { lines, ...scene }: Scene & { lines?: number } = {},
) {
  return stage(page, await createConversation(page, answers, { lines }), scene);
}

type Shared = Conversation & {
  cookies: Awaited<ReturnType<ReturnType<Page["context"]>["cookies"]>>;
};
let shared: Shared | undefined;

/**
 * 답이 여섯 개인 긴 대화를 이 파일에서 폭마다 한 번만 만들어 함께 쓰고, 넘기기와 맡긴 일 목록은 테스트마다 대역한다. 이 대화에 글을 보내면 안 된다.
 * 공통 fixture 가 테스트마다 관리자의 기본 대화를 비우므로 이 파일만의 새 사용자로 만들고, 그 사용자로 들어온다. 어느 테스트가 먼저 돌아도 없으면
 * 만들므로 하나만 골라 돌려도 된다.
 */
async function readOnlyConversation(
  page: Page,
  testInfo: TestInfo,
  scene: Scene = {},
) {
  if (shared) await page.context().addCookies(shared.cookies);
  else {
    const agentCode = await signInAsNewPerson(page, testInfo, "cardplace");
    shared = {
      ...(await createConversation(page, 6, { agentCode })),
      cookies: await page.context().cookies(),
    };
  }
  return stage(page, shared, scene);
}

/**
 * 대화의 넘기기와 맡긴 일 목록을 대역한다. `scene` 을 바꾸고 `reread` 를 부르면 다시 읽는다. 넘기기는 `origin` 번째 답이 띄운 것이고, 주지
 * 않으면 마지막 답이다.
 */
async function stage(
  page: Page,
  { conversationId, replies }: Conversation,
  { ids = [ID], origin = replies.length - 1, need = "LOGIN" }: Scene,
) {
  const last = replies.at(-1)!;
  const scene: { tasks: Task[] } = { tasks: [] };
  const posts: { id: string; body: unknown }[] = [];
  const base = `**/api/chat/conversations/${conversationId}`;
  const events = await routeHandoffEvents(page, conversationId);
  await page.route(`${base}/handoffs`, (route) =>
    route.fulfill({
      json: ids.map((handoffId) => ({
        ...HANDOFF,
        handoffId,
        need,
        originExecutionId: replies[origin].executionId,
      })),
    }),
  );
  await page.route(`${base}/tasks`, (route) =>
    route.fulfill({ json: { recheckAt: null, cards: scene.tasks } }),
  );
  await page.route("**/handoffs/*/simple-auth", (route) =>
    route.fulfill({ json: SIMPLE_AUTH }),
  );
  await page.route("**/handoffs/*/connection", (route) =>
    route.fulfill({ json: CONNECTION }),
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
    conversationId,
    url: `/chat/${conversationId}`,
    base,
    replies,
    last,
    scene,
    posts,
    reread: events.bump,
  };
}

function task(taskId: number, answer: number, extra: Partial<Task> = {}) {
  return taskCardFixture({
    taskId,
    answerExecutionId: answer,
    state: "NEEDS_ACTION",
    startedAt: "2026-12-24T01:00:00Z",
    handoffIds: [ID],
    ...extra,
  });
}

function loginOf(page: Page, id: string) {
  return page.locator(`[data-handoff-card="${id}"]`);
}

/** 접힌 카드를 펼친다. */
async function expand(card: Locator) {
  await card.getByRole("button", { name: "로그인하기" }).click();
  await expect(card).toHaveAttribute("data-expanded", "true");
}

/** 메시지 목록의 맨 아래까지 남은 거리다. */
function gapOf(page: Page) {
  return page
    .getByTestId("message-scroll")
    .evaluate((list) =>
      Math.round(list.scrollHeight - list.scrollTop - list.clientHeight),
    );
}

test("로그인 카드가 이미 기다리는 긴 대화를 열면 다른 목록보다 넘기기를 늦게 읽어도 카드가 끝까지 보인다 @both", async ({
  page,
}, testInfo) => {
  const { url, base, scene, replies } = await readOnlyConversation(
    page,
    testInfo,
  );
  scene.tasks = [
    task(900_001, replies[0].executionId, { state: "RUNNING", handoffIds: [] }),
  ];
  // 카드가 놓인 뒤 다른 목록이 와서 맨 아래를 다시 맞추면 결함이 가려진다. 넘기기를 맨 뒤에 준다
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(`${base}/handoffs`, async (route) => {
    await held;
    await route.fallback();
  });
  await page.goto(url);
  await expect(page.getByTestId("task-card")).toHaveCount(1);
  // 맨 아래를 따라가는 중으로 보는 거리(100px) 안이다
  await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(100);
  // 입력창 위의 맡긴 일 줄이 나타나며 목록의 창이 줄어드는 것까지 끝난 뒤에 놓는다
  await still(page, 500);
  release();

  const card = loginOf(page, ID);
  await expect(card).toContainText("네이버 로그인하기");
  await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(1);
  await expect(card).toBeInViewport({ ratio: 1 });
});

test("넣던 칸에 초점이 있는 로그인 카드가 화면 밖의 맡긴 일 카드로 옮겨지면 그 칸을 보인다", async ({
  page,
}, testInfo) => {
  const { url, scene, replies, reread } = await readOnlyConversation(
    page,
    testInfo,
  );
  await page.goto(url);
  const card = loginOf(page, ID);
  await expand(card);
  const password = card.getByLabel("비밀번호");
  await password.fill(SECRET);

  scene.tasks = [task(900_001, replies[0].executionId)];
  await reread();
  await expect(page.getByTestId("task-card").locator(card)).toHaveCount(1);
  await expect(password).toBeInViewport({ ratio: 1 });
  await expect(password).toBeFocused();
  await expect(password).toHaveValue(SECRET);
});

test("펼쳐지며 나타나는 맡긴 일 카드로 옮겨져도 치던 칸의 초점과 커서가 돌아온다", async ({
  page,
}) => {
  const { url, scene, replies, last, reread } = await longConversation(page, 2);
  const first = replies[0].executionId;
  scene.tasks = [task(900_001, first, { state: "RUNNING", handoffIds: [] })];
  await page.goto(url);
  await expect(page.getByTestId("task-card")).toHaveCount(1);
  const card = loginOf(page, ID);
  await expand(card);
  const password = card.getByLabel("비밀번호");
  await password.fill(SECRET);
  await password.evaluate((input: HTMLInputElement) =>
    input.setSelectionRange(3, 5),
  );

  scene.tasks = [
    task(900_001, first, {
      movedAt: "2026-12-24T02:00:00Z",
      movedAfterMessageId: last.id,
    }),
  ];
  await reread();
  await expect(page.locator("[data-moved-card]").locator(card)).toHaveCount(1);
  await expect(password).toBeFocused();
  expect(
    await password.evaluate((input: HTMLInputElement) => [
      input.selectionStart,
      input.selectionEnd,
    ]),
  ).toEqual([3, 5]);
  await expect(password).toBeInViewport({ ratio: 1 });
});

test("위로 올려 읽는 중이고 카드에 초점이 없으면 로그인 카드가 옮겨져도 화면을 움직이지 않는다 @both", async ({
  page,
}, testInfo) => {
  await page.clock.install();
  const { url, scene, last, reread } = await readOnlyConversation(
    page,
    testInfo,
  );
  await page.goto(url);
  const card = loginOf(page, ID);
  await expect(card).toBeVisible();
  const list = page.getByTestId("message-scroll");
  // 늦게 온 목록이 맨 아래로 되돌릴 수 있어, 목록이 따라가기를 멈출 때까지 다시 올린다. 목록은 앞 위치보다 올라간 것을 보므로
  // 맨 아래의 스크롤 사건을 받게 두 프레임을 기다린 뒤 올린다
  await expect(async () => {
    await list.evaluate(async (element) => {
      element.scrollTo({ top: element.scrollHeight });
      for (let frame = 0; frame < 2; frame++)
        await new Promise((resolve) => requestAnimationFrame(resolve));
      element.scrollTo({ top: 60 });
    });
    await expect(page.getByRole("button", { name: "최근 대화로" })).toBeVisible(
      { timeout: 500 },
    );
    expect(await list.evaluate((element) => element.scrollTop)).toBe(60);
  }).toPass();

  scene.tasks = [task(900_001, last.executionId)];
  await reread();
  await expect(page.getByTestId("task-card").locator(card)).toHaveCount(1);
  // 초점을 되돌리고 자리를 맞추는 시간(600ms)이 지날 때까지 그대로인지 본다
  const { tops } = await watchPlacing(page, card);
  expect(tops).toEqual([60]);
});

test("같은 로그인을 가진 맡긴 일 카드가 하나씩 사라져도 치던 비밀번호 칸의 초점이 아이디 칸으로 가지 않는다", async ({
  page,
}) => {
  const { url, scene, last, reread } = await longConversation(page, 1);
  const root = last.executionId;
  const [first, second, third] = [900_001, 900_002, 900_003].map((id) =>
    task(id, root),
  );
  scene.tasks = [first];
  await page.goto(url);
  const card = loginOf(page, ID);
  const holder = (taskId: number) =>
    page.locator(`[data-task-key$="${taskId}"]`).locator(card);
  await expect(holder(900_001)).toHaveCount(1);
  await expand(card);

  // 새 자리가 생겨 카드가 옮겨 간 뒤, 아이디 칸에 초점이 있을 때 카드가 없는 옛 자리가 사라진다
  scene.tasks = [first, second];
  await reread();
  await expect(holder(900_002)).toHaveCount(1);
  await card.getByLabel("아이디").focus();
  scene.tasks = [second];
  await reread();
  await expect(page.getByTestId("task-card")).toHaveCount(1);

  const password = card.getByLabel("비밀번호");
  await password.fill(SECRET);
  scene.tasks = [second, third];
  await reread();
  await expect(holder(900_003)).toHaveCount(1);
  await expect(password).toBeFocused();
  await page.keyboard.press("End");
  await page.keyboard.type("9");
  await expect(password).toHaveValue(`${SECRET}9`);
  await expect(card.getByLabel("아이디")).toHaveValue("");
});

test("로그인 카드 둘에 값을 넣고 함께 옮겨도 값이 섞이지 않고 누른 카드의 값만 그 넘기기로 보낸다 @both", async ({
  page,
}) => {
  const { url, scene, last, posts, reread } = await longConversation(page, 1, {
    ids: [ID, OTHER],
  });
  await page.goto(url);
  const narrow = (page.viewportSize()?.width ?? 1280) < 1024;
  const values = {
    [ID]: { username: "first-user", password: "first-secret-Wb1" },
    [OTHER]: { username: "second-user", password: "second-secret-Wb1" },
  };
  for (const [id, value] of Object.entries(values)) {
    const card = loginOf(page, id);
    await expand(card);
    if (narrow) await card.getByLabel("아이디").click();
    const fields = narrow ? page.locator(`[data-login-sheet="${id}"]`) : card;
    await fields.getByLabel("아이디").fill(value.username);
    await fields.getByLabel("비밀번호").fill(value.password);
    if (narrow) {
      await fields.getByRole("button", { name: "닫기" }).click();
      await expect(fields).toBeHidden();
    }
  }
  const kept = async () => {
    for (const [id, value] of Object.entries(values)) {
      const card = loginOf(page, id);
      await expect(card.getByLabel("아이디")).toHaveValue(value.username);
      await expect(card.getByLabel("비밀번호")).toHaveValue(value.password);
    }
  };
  await kept();

  // 놓이는 차례도 바꾼다
  scene.tasks = [
    task(900_001, last.executionId, { handoffIds: [OTHER] }),
    task(900_002, last.executionId, { handoffIds: [ID] }),
  ];
  await reread();
  await expect(
    page.getByTestId("task-card").getByTestId("login-card"),
  ).toHaveCount(2);
  await kept();

  await loginOf(page, OTHER)
    .getByRole("button", { name: "네이버로 로그인" })
    .click();
  await expect
    .poll(() => posts)
    .toEqual([{ id: OTHER, body: { ...values[OTHER], site: "naver.com" } }]);
  await expect(loginOf(page, ID).getByLabel("비밀번호")).toHaveValue(
    values[ID].password,
  );
});

/**
 * 넘기기 알림으로 긴 대화에 들어와, 맡긴 일 목록이 늦는 동안 앞 답 아래의 카드로 간 데까지 만든다. `release` 를 부르면 카드가 마지막 메시지 아래의
 * 맡긴 일 카드로 옮겨진다.
 */
async function enterFromNotice(page: Page, testInfo: TestInfo, need = "LOGIN") {
  const conversation = await readOnlyConversation(page, testInfo, {
    origin: 1,
    need,
  });
  const { scene, replies, last } = conversation;
  scene.tasks = [
    task(900_001, replies[1].executionId, {
      movedAt: "2026-12-24T02:00:00Z",
      movedAfterMessageId: last.id,
    }),
  ];
  return {
    ...(await enterBeforeTasks(page, conversation, replies[1].id)),
    moved: page.locator("[data-moved-card]").locator(loginOf(page, ID)),
    list: page.getByTestId("message-scroll"),
  };
}

/** 맡긴 일 목록을 붙잡아 둔 채 넘기기 알림으로 들어와, 그 답 아래의 카드가 펼쳐져 보일 때까지 기다린다. */
async function enterBeforeTasks(
  page: Page,
  { url, base }: { url: string; base: string },
  answer: number,
) {
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(`${base}/tasks`, async (route) => {
    await held;
    await route.fallback();
  });
  await page.goto(`${url}?handoff=${url.split("/").at(-1)}`);
  const card = loginOf(page, ID);
  await expect(
    page
      .locator(`[data-message-id="${answer}"]`)
      .locator(`[data-card-slot="${ID}"]`)
      .locator(card),
  ).toBeInViewport();
  await expect(card).toHaveAttribute("data-expanded", "true");
  await expect(page).not.toHaveURL(/handoff=/);
  return { card, release };
}

for (const [need, name] of [
  ["LOGIN", "로그인"],
  ["SIMPLE_AUTH", "간편인증"],
  ["CONNECTION", "서비스 연결"],
])
  test(`알림으로 간 ${name} 카드가 늦게 온 맡긴 일 목록 때문에 뒤로 옮겨지면 화면이 카드를 따라간다 @both`, async ({
    page,
  }, testInfo) => {
    const { release, moved } = await enterFromNotice(page, testInfo, need);
    release();
    await expect(moved).toHaveCount(1);
    await expect(moved).toBeInViewport({ ratio: 0.9 });
  });

for (const [act, name] of [
  ["wheel", "스크롤했으면"],
  ["press", "화면을 눌렀으면"],
  ["key", "글쇠를 쳤으면"],
])
  test(`알림으로 간 로그인 카드가 옮겨지기 전에 사람이 ${name} 화면이 카드를 따라가지 않는다 @both`, async ({
    page,
  }, testInfo) => {
    await page.clock.install();
    const { release, moved, list } = await enterFromNotice(page, testInfo);
    const top = () => list.evaluate((element) => element.scrollTop);
    const before = await top();
    if (act === "wheel") {
      // 모바일 Chromium 은 마우스 휠을 막지 않는다. 읽던 앞 메시지로 조금 올린다
      const box = (await list.boundingBox())!;
      await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
      await page.mouse.wheel(0, -80);
      await expect.poll(top).toBeLessThan(before);
    } else if (act === "press")
      await list.click({ position: { x: 2, y: 200 } });
    else await page.keyboard.press("ArrowDown");
    release();
    await expect(moved).toHaveCount(1);
    // 옮긴 카드를 따라가면 마지막 메시지까지 내려간다. 자리를 맞추는 시간(600ms)이 지날 때까지 카드가 화면에 들어오지 않는지 본다
    const { shown } = await watchPlacing(page, moved);
    expect(shown).toBe(false);
  });

/** 긴 대화를 맨 아래에서 보는 중에 앞 답이 띄운 로그인 카드가 새로 떠서 화면이 카드로 간 때까지 기다린다. */
async function freshCard(page: Page, testInfo: TestInfo) {
  const ids: string[] = [];
  const talk = await readOnlyConversation(page, testInfo, { ids, origin: 1 });
  // 카드가 없는 첫 목록을 읽은 뒤에 떠야 새 카드로 센다
  const firstRead = ["handoffs", "tasks"].map(async (name) =>
    (
      await page.waitForResponse((response) =>
        response.url().endsWith(`/${talk.conversationId}/${name}`),
      )
    ).finished(),
  );
  await page.goto(talk.url);
  await Promise.all(firstRead);
  await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(1);
  await still(page, 100);
  ids.push(ID);
  await talk.reread();
  const card = loginOf(page, ID);
  await expect(card.getByLabel("비밀번호")).toHaveCount(1);
  await expect(card).toBeInViewport();
  await still(page, 100);
  /** 로그인을 띄운 일이 대화 뒤로 옮겨져 카드도 마지막 메시지 아래의 맡긴 일 카드로 간다 */
  const move = async () => {
    talk.scene.tasks = [
      task(900_001, talk.replies[1].executionId, {
        movedAt: "2026-12-24T02:00:00Z",
        movedAfterMessageId: talk.last.id,
      }),
    ];
    await talk.reread();
    await expect(page.locator("[data-moved-card]").locator(card)).toHaveCount(
      1,
    );
  };
  /** 옮겨지기 전에 카드가 먼저 그 답 아래의 맡긴 일 카드 안으로 들어간다 */
  const attach = async () => {
    talk.scene.tasks = [task(900_001, talk.replies[1].executionId)];
    await talk.reread();
    await expect(page.getByTestId("task-card").locator(card)).toHaveCount(1);
  };
  return { card, attach, move };
}

test("대화를 보는 중에 새로 뜬 로그인 카드가 뒤늦게 뒤쪽의 맡긴 일 카드로 옮겨지면 화면이 카드를 따라간다 @both", async ({
  page,
}, testInfo) => {
  const { card, move } = await freshCard(page, testInfo);
  await move();
  await expect(card).toBeInViewport();
});

test("새로 뜬 로그인 카드가 그 답의 맡긴 일 카드로 들어간 다음 대화 뒤로 옮겨져도 화면이 카드를 따라간다 @both", async ({
  page,
}, testInfo) => {
  const { card, attach, move } = await freshCard(page, testInfo);
  await attach();
  await still(page, 100);
  await move();
  await expect(card).toBeInViewport();
});

test("새로 뜬 로그인 카드가 천천히 펼쳐지는 맡긴 일 카드로 옮겨져도 다 펼쳐진 카드가 화면에 보인다 @both", async ({
  page,
}, testInfo) => {
  await page.emulateMedia({ reducedMotion: "no-preference" });
  const { card, move } = await freshCard(page, testInfo);
  // 옮긴 자리를 처음에는 높이 없이 두었다가 200ms 뒤에 펼친다
  await page.addStyleTag({
    content: `@keyframes late-open { from, 60% { max-height: 0 } to { max-height: 2000px } }
      [data-moved-card] { overflow: hidden; animation: late-open 350ms }`,
  });
  await move();
  await still(page, 700);
  await expect(card).toBeInViewport({ ratio: 0.9 });
});

test("다른 탭을 보는 동안 새로 뜬 로그인 카드가 옮겨져도 돌아오면 펼쳐진 카드가 화면에 보인다 @both", async ({
  page,
}, testInfo) => {
  await page.clock.install();
  const { card, move } = await freshCard(page, testInfo);
  // 뒤에 있는 탭처럼 그리기 콜백만 붙잡아 둔다. `back` 을 부르면 돌아온 것처럼 다시 흐른다
  const back = await page.evaluateHandle(() => {
    const original = window.requestAnimationFrame.bind(window);
    const held: FrameRequestCallback[] = [];
    window.requestAnimationFrame = (callback) => held.push(callback);
    return () => {
      window.requestAnimationFrame = original;
      for (const callback of held) original(callback);
    };
  });
  await move();
  // 카드를 맞추는 시간(600ms)이 그리기 없이 지나간다
  await page.clock.runFor(1000);
  await back.evaluate((resume) => resume());
  await settle(page);
  await expect(card).toBeInViewport({ ratio: 0.9 });
});

test("새로 뜬 로그인 카드가 옮겨지기 전에 사람이 스크롤하면 화면이 카드를 따라가지 않는다 @both", async ({
  page,
}, testInfo) => {
  await page.clock.install();
  const { card, move } = await freshCard(page, testInfo);
  const list = page.getByTestId("message-scroll");
  await list.evaluate((element) => {
    element.dispatchEvent(new WheelEvent("wheel", { bubbles: true }));
    element.scrollTo({ top: 0 });
  });
  await still(page, 100);
  await move();
  await settle(page);
  await expect(card).not.toBeInViewport();
});

test("화면에 다 들어오는 짧은 대화에서 알림으로 간 로그인 카드가 옮겨져도 새 메시지 단추가 뜨지 않고 이어지는 긴 답을 따라간다 @both", async ({
  page,
}) => {
  // 펼친 카드까지 화면에 다 들어오게 높이만 늘린다
  const { width } = page.viewportSize()!;
  await page.setViewportSize({ width, height: 1600 });
  const conversation = await longConversation(page, 1, { lines: 1 });
  const { scene, last } = conversation;
  scene.tasks = [task(900_001, last.executionId)];
  const { card, release } = await enterBeforeTasks(page, conversation, last.id);
  release();
  await expect(page.getByTestId("task-card").locator(card)).toHaveCount(1);
  // 스크롤할 것이 없는 대화여야 스크롤 사건 없이 따라가기가 꺼지는지 본다
  const list = page.getByTestId("message-scroll");
  expect(
    await list.evaluate(
      (element) => element.scrollHeight - element.clientHeight,
    ),
  ).toBeLessThanOrEqual(0);
  const newMessage = page.getByRole("button", { name: "새 메시지" });
  await expect(newMessage).toHaveCount(0);

  const question = `긴 답을 줘 ${conversation.url}`;
  await script(
    question,
    Array.from({ length: 80 }, (_, line) => `긴 답 ${line}`).join("\n\n"),
  );
  await send(page, question);
  await expect(page.getByText("긴 답 79", { exact: true })).toBeInViewport();
  await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(1);
  await expect(newMessage).toHaveCount(0);
});

test("긴 대화의 앞 답이 띄운 로그인 카드로 알림에서 들어오면 메시지가 넘기기보다 늦게 와도 새 메시지 단추가 뜨지 않는다 @both", async ({
  page,
}, testInfo) => {
  const { url, base, replies } = await readOnlyConversation(page, testInfo, {
    origin: 1,
  });
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(`${base}/messages/page*`, async (route) => {
    await held;
    await route.fallback();
  });
  await page.goto(`${url}?handoff=${url.split("/").at(-1)}`);
  // 진입 값은 넘기기를 읽어 처리한 뒤 지워진다
  await expect(page).not.toHaveURL(/handoff=/);
  await expect(page.locator("[data-message-id]")).toHaveCount(0);
  release();

  const card = page
    .locator(`[data-message-id="${replies[1].id}"]`)
    .locator(loginOf(page, ID));
  await expect(card).toBeInViewport();
  expect(await gapOf(page)).toBeGreaterThan(100);
  await expect(page.getByRole("button", { name: "새 메시지" })).toHaveCount(0);
});

test("맨 아래에 있던 로그인 카드가 늦게 온 맡긴 일 목록 때문에 앞 답으로 옮겨지면 화면이 따라가고 새 메시지 단추는 뜨지 않는다 @both", async ({
  page,
}, testInfo) => {
  const conversation = await readOnlyConversation(page, testInfo);
  const { scene, replies, last } = conversation;
  // 카드의 상태가 오기 전이라 카드가 짧고 맨 아래를 따라가는 중이다
  await page.route("**/handoffs/*/login", () => {});
  scene.tasks = [task(900_001, replies[0].executionId)];
  const { card, release } = await enterBeforeTasks(page, conversation, last.id);
  await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(100);
  // 입력창 위의 맡긴 일 줄이 나타나며 목록의 창이 줄어드는 것까지 끝난 뒤에 놓는다
  await still(page, 500);
  release();
  await expect(page.getByTestId("task-card").locator(card)).toHaveCount(1);
  await expect(card).toBeInViewport({ ratio: 0.9 });
  expect(await gapOf(page)).toBeGreaterThan(100);
  await expect(page.getByRole("button", { name: "새 메시지" })).toHaveCount(0);
});

/** 메시지 목록과 그 창의 높이, 스크롤이 `ms` 동안, 적어도 다섯 프레임 그대로일 때까지 기다린다. */
function still(page: Page, ms: number) {
  return page.getByTestId("message-scroll").evaluate(async (list, ms) => {
    const now = () =>
      `${list.scrollHeight}:${list.clientHeight}:${list.scrollTop}`;
    let seen = now();
    let since = performance.now();
    let frames = 0;
    // 느린 기계에서 프레임 하나가 길어져도 그사이의 변화를 놓치지 않게 프레임도 센다
    while (performance.now() - since < ms || frames < 5) {
      await new Promise((resolve) => requestAnimationFrame(resolve));
      frames += 1;
      if (now() === seen) continue;
      seen = now();
      since = performance.now();
      frames = 0;
    }
  }, ms);
}

/** 카드가 옮겨지거나 놓인 뒤 화면이 자리를 맞추는 시간(600ms)보다 길다. */
const PLACED_MS = 900;

/** 자리를 맞추는 시간을 진행해 끝낸 뒤 실제 배치가 멈출 때까지 기다린다. `page.clock.install` 을 먼저 부른다. */
async function settle(page: Page) {
  await page.clock.runFor(PLACED_MS);
  await still(page, 100);
}

/**
 * 자리를 맞추는 시간을 진행하는 동안과 그 뒤 실제 프레임 몇 번까지, 프레임마다 목록의 스크롤과 카드가 화면 아래쪽 끝보다 위에 있었는지를 적는다.
 * `page.clock.install` 을 먼저 부른다.
 */
async function watchPlacing(page: Page, card: Locator) {
  // 지켜보기를 시작한 뒤에 시간을 진행하도록 손잡이를 먼저 받는다
  const watching = await card.evaluateHandle((element, ms) => {
    const scroll = element.closest('[data-testid="message-scroll"]')!;
    const tops = new Set<number>();
    const until = performance.now() + ms;
    const watch = async () => {
      let shown = false;
      while (performance.now() < until) {
        tops.add(scroll.scrollTop);
        shown ||=
          element.getBoundingClientRect().top <
          scroll.getBoundingClientRect().bottom;
        await new Promise((resolve) => requestAnimationFrame(resolve));
      }
      return { tops: [...tops], shown };
    };
    return { done: watch() };
  }, PLACED_MS + 100);
  await page.clock.runFor(PLACED_MS);
  return watching.evaluate(({ done }) => done);
}

/**
 * 마지막 답이 띄운 로그인 카드로 알림에서 들어와, 카드 상태를 붙잡아 둔 채 짧은 카드가 맨 아래에 보일 때까지 기다린다. `release` 를 부르면
 * 아이디와 비밀번호 칸이 나와 카드가 길어진다.
 */
async function enterShortCard(
  page: Page,
  { url, scene, last }: Awaited<ReturnType<typeof stage>>,
) {
  scene.tasks = [task(900_001, last.executionId)];
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route("**/handoffs/*/login", async (route) => {
    await held;
    await route.fulfill({ json: STATE });
  });
  await page.goto(`${url}?handoff=${url.split("/").at(-1)}`);
  const card = loginOf(page, ID);
  await expect(page.getByTestId("task-card").locator(card)).toHaveCount(1);
  await expect(page).not.toHaveURL(/handoff=/);
  await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(1);
  return { card, release, list: page.getByTestId("message-scroll") };
}

test("위로 올려 읽는 중에는 로그인 칸이 나와 카드가 길어져도 화면을 움직이지 않는다 @both", async ({
  page,
}, testInfo) => {
  await page.clock.install();
  const { card, release, list } = await enterShortCard(
    page,
    await readOnlyConversation(page, testInfo),
  );
  await list.evaluate((element) => element.scrollBy(0, -300));
  await expect.poll(() => gapOf(page)).toBeGreaterThan(250);
  const top = await list.evaluate((element) => element.scrollTop);
  release();
  await expect(card.getByLabel("비밀번호")).toHaveCount(1);
  await settle(page);
  expect(await list.evaluate((element) => element.scrollTop)).toBe(top);
});

/** 맨 위로 올려 「최근 대화로」 단추를 띄운다. 맨 아래로 옮긴 스크롤의 사건이 처리되기 전에 올리면 단추가 켜지지 않아 멈춘 뒤 올린다. */
async function goUp(page: Page) {
  await still(page, 100);
  await page
    .getByTestId("message-scroll")
    .evaluate((element) => element.scrollTo({ top: 0 }));
  const latest = page.getByRole("button", { name: "최근 대화로" });
  await expect(latest).toBeVisible();
  await still(page, 100);
  return latest;
}

/** 「최근 대화로」 를 눌러 부드럽게 내려가는 중간에 멈춘다. 멈춘 자리를 돌려준다. */
async function stopHalfway(page: Page) {
  const latest = await goUp(page);
  return latest.evaluate(async (button) => {
    const element = document.querySelector('[data-testid="message-scroll"]')!;
    const end = element.scrollHeight - element.clientHeight;
    (button as HTMLElement).click();
    while (element.scrollTop < end / 3)
      await new Promise((resolve) => requestAnimationFrame(resolve));
    element.scrollTo({ top: element.scrollTop, behavior: "instant" });
    return element.scrollTop;
  });
}

test("「최근 대화로」 로 내려가다 중간에 멈추면 카드가 길어지고 새 답이 와도 화면이 그대로고 새 메시지 단추가 뜬다 @both", async ({
  page,
}) => {
  await page.emulateMedia({ reducedMotion: "no-preference" });
  const { card, release, list } = await enterShortCard(
    page,
    await longConversation(page, 4),
  );
  const top = await stopHalfway(page);
  await still(page, 300);
  expect(await gapOf(page)).toBeGreaterThan(300);
  const topNow = () => list.evaluate((element) => element.scrollTop);
  expect(Math.abs((await topNow()) - top)).toBeLessThanOrEqual(1);
  const stopped = await topNow();

  release();
  await expect(card.getByLabel("비밀번호")).toHaveCount(1);
  await still(page, 300);
  expect(await topNow()).toBe(stopped);

  const question = `중간에서 읽는 중 ${page.url()}`;
  await script(question, "중간에서 읽는 동안 온 답");
  await send(page, question);
  await expect(page.getByText("중간에서 읽는 동안 온 답")).toHaveCount(1);
  await expect(page.getByRole("button", { name: "새 메시지" })).toBeVisible();
  expect(await topNow()).toBe(stopped);
});

test("맨 아래에서 펼친 긴 내용을 조금 내려 읽는 중이면 카드가 길어져도 화면을 움직이지 않는다 @both", async ({
  page,
}, testInfo) => {
  await page.clock.install();
  const { card, release, list } = await enterShortCard(
    page,
    await readOnlyConversation(page, testInfo),
  );
  await settle(page);
  // 마지막 답 아래가 길게 펼쳐진 것처럼 높이만 늘린다. 카드의 높이는 그대로라 목록이 따라가지 않는다
  await list.evaluate((element) => {
    const filler = document.createElement("div");
    filler.style.height = "900px";
    element.firstElementChild!.append(filler);
  });
  await list.evaluate((element) => element.scrollBy(0, 200));
  await still(page, 100);
  expect(await gapOf(page)).toBeGreaterThan(300);
  const top = await list.evaluate((element) => element.scrollTop);

  release();
  await expect(card.getByLabel("비밀번호")).toHaveCount(1);
  await settle(page);
  expect(await list.evaluate((element) => element.scrollTop)).toBe(top);
});

test("알림으로 들어온 뒤 로그인 카드가 화면보다 길어지는 것만으로는 화면을 내려 카드 위쪽을 가리지 않는다 @both", async ({
  page,
}, testInfo) => {
  await page.clock.install();
  const { card, release, list } = await enterShortCard(
    page,
    await readOnlyConversation(page, testInfo),
  );
  // 간편 로그인 단추가 많은 사이트처럼 카드를 길게 한다
  await page.addStyleTag({
    content:
      '[data-handoff-card] input[type="password"] { margin-bottom: 500px }',
  });
  await settle(page);
  release();
  await expect(card.getByLabel("비밀번호")).toHaveCount(1);
  await settle(page);
  const place = await list.evaluate((element, id) => {
    const box = element
      .querySelector(`[data-handoff-card="${id}"]`)!
      .getBoundingClientRect();
    return {
      top: box.top - element.getBoundingClientRect().top,
      taller: box.height > element.clientHeight,
    };
  }, ID);
  expect(place.taller).toBe(true);
  expect(place.top).toBeGreaterThanOrEqual(0);
});
