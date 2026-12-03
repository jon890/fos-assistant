import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { openTodo, progressLine, seedArchived, todoEntry } from "./helpers.ts";
import { fakeScreen } from "./fake-screen.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 기본 대화의 할 일 카드와 옆 패널의 「할 일」 절, 대화 맨 아래의 「다른 대화에서 기다리는 것」 줄을 본다(single-chat-ui 스펙 REQ4, REQ6, REQ13,
 * chat-flow-only 스펙 REQ3, REQ4).
 *
 * <p>할 일 목록, 다른 대화의 승인과 넘기기는 대역 응답으로 준다. 서버가 그 목록을 고르는 규칙은 backend 통합 테스트(`RoomFollowUpsTest`,
 * `ElsewhereWaitsTest`)가 본다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };
const FOLLOW_UP = "0190f5b4-0000-7000-8000-0000000000f1";

/** 다른 대화(`OTHER`)에서 기다리는 승인 줄이다. */
const OTHER_ACTION = {
  actionId: "2f0e0d0c-0b0a-4908-8706-0504030201aa",
  connectorId: "demo-notes",
  toolName: "write_note",
  title: "메모 쓰기",
  risk: "WRITE",
  status: "PENDING",
  argsJson: JSON.stringify({ title: "장보기" }),
  resultText: null,
  errorCode: null,
  createdAt: "2026-11-30T00:00:00Z",
  expiresAt: "2099-12-01T00:00:00Z",
  grantAllowed: true,
  hiddenArgs: false,
};

/** 다른 대화(`OTHER`)에서 기다리는 넘기기다. */
const OTHER_HANDOFF = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000cc",
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "DEVICE_CHECK",
  tab: "ABCDEF0123456789",
  createdAt: "2026-11-30T00:00:00Z",
};

/** `openRoom` 이 만든 사람의 이메일이다. 그 사람의 보관함 대화를 만들 때 쓴다 */
const roomEmails = new WeakMap<Page, string>();

async function openRoom(page: Page, testInfo: TestInfo): Promise<string> {
  const profile = `todo${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
  const person = { email: `${profile}@example.com`, name: "할 일 사람" };
  await setSession(page.context(), ADMIN);
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: person.email,
      displayName: person.name,
      hermesProfile: profile,
    },
  });
  expect(added.ok(), `사람을 더하지 못했다: ${added.status()}`).toBeTruthy();
  await setSession(page.context(), person);
  roomEmails.set(page, person.email);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  return new URL(page.url()).pathname.split("/").at(-1)!;
}

async function send(page: Page, text: string, answers: number) {
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill(text);
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(answers);
}

function followUp(status: "PROPOSED" | "OPEN") {
  return {
    id: FOLLOW_UP,
    title: "우유 사기",
    status,
    dueAt: null,
    waiting: false,
    conversationId: null,
    proposed: true,
    createdAt: "2026-11-30T00:00:00Z",
    acceptedAt: status === "OPEN" ? "2026-11-30T00:01:00Z" : null,
    closedAt: null,
  };
}

test("답이 끝난 뒤 그 답이 낸 할 일 제안이 답 아래 카드로 생기고, 받아들이면 챙기는 할 일이 되어 「할 일」 절에도 보인다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const state: { armed: boolean; status: "PROPOSED" | "OPEN" } = {
    armed: false,
    status: "PROPOSED",
  };
  // 무장한 뒤에는 가장 최근 답이 제안한 것으로 답한다. 답의 실행 번호는 이력에서 읽는다.
  await page.route(
    `**/api/chat/conversations/${roomId}/follow-ups`,
    async (route: Route) => {
      if (!state.armed) return route.fulfill({ json: [] });
      const { messages } = (await (
        await page.request.get(`/api/chat/conversations/${roomId}/messages/page`)
      ).json()) as { messages: { role: string; executionId: number | null }[] };
      const answer = messages.filter((row) => row.role === "ASSISTANT").at(-1);
      await route.fulfill({
        json: [
          {
            followUp: followUp(state.status),
            answerExecutionId: answer?.executionId ?? null,
          },
        ],
      });
    },
  );
  const accepted: string[] = [];
  await page.route("**/api/follow-ups/*/accept", async (route: Route) => {
    accepted.push(new URL(route.request().url()).pathname.split("/").at(-2)!);
    state.status = "OPEN";
    await route.fulfill({ json: followUp("OPEN") });
  });

  await send(page, "오늘 날씨 어때?", 1);
  await expect(page.getByTestId("follow-up-card")).toHaveCount(0);
  state.armed = true;
  await send(page, "내일 장 볼 거 챙겨 줘", 2);

  // 패널을 열기 전에는 답 아래 카드 하나뿐이다.
  const card = page.getByTestId("follow-up-card");
  await expect(card).toContainText("할 일 제안");
  await expect(card).toContainText("우유 사기");
  await expect(card.getByRole("button", { name: "거절" })).toBeVisible();
  await card.getByRole("button", { name: "받아들이기" }).click();
  await expect.poll(() => accepted).toEqual([FOLLOW_UP]);

  await expect(card).toContainText("챙기는 할 일");
  await expect(card.getByRole("button", { name: "끝냄" })).toBeVisible();
  const underAnswer = card.first();
  await expect(progressLine(page)).toHaveCount(0);
  await expect(todoEntry(page)).toHaveAttribute("data-dot", "true");
  await openTodo(page);
  const section = page.getByTestId("todo-follow-ups");
  await expect(section.getByTestId("follow-up-card")).toContainText(
    "우유 사기",
  );
  await expect(underAnswer).toBeAttached();
  await expect(
    section.getByRole("button", { name: "할 일 더하기" }),
  ).toBeVisible();
});

test("보이지 않는 답이나 다른 대화가 낸 제안은 패널이 아니라 대화 맨 아래에 있고, 「거절」 은 그 제안을 거절한다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const hidden = { ...followUp("PROPOSED"), title: "택배 찾기" };
  const elsewhere = {
    ...followUp("PROPOSED"),
    id: "0190f5b4-0000-7000-8000-0000000000f2",
    title: "세금 내기",
  };
  // 9_999_999 는 이 대화에 보이지 않는 답(다시 생성으로 숨은 버전)의 실행 번호다.
  let rows = [
    { followUp: hidden, answerExecutionId: 9_999_999 },
    { followUp: elsewhere, answerExecutionId: null },
  ];
  await page.route(
    `**/api/chat/conversations/${roomId}/follow-ups`,
    (route: Route) => route.fulfill({ json: rows }),
  );
  const rejected: string[] = [];
  await page.route("**/api/follow-ups/*/reject", async (route: Route) => {
    const id = new URL(route.request().url()).pathname.split("/").at(-2)!;
    rejected.push(id);
    rows = rows.filter((row) => row.followUp.id !== id);
    await route.fulfill({ json: { ...elsewhere, status: "REJECTED" } });
  });
  await page.reload();

  // 제안은 대화 흐름에만 있다(chat-flow-only spec REQ4). 「할 일」 단추의 점은 챙기는 할 일만 센다.
  await expect(progressLine(page)).toHaveCount(0);
  await expect(todoEntry(page)).not.toHaveAttribute("data-dot", "true");
  const inFlow = page.getByTestId("message-scroll").getByTestId("follow-up-card");
  await expect(inFlow).toHaveCount(2);
  const tax = inFlow.filter({ hasText: "세금 내기" });
  await tax.getByRole("button", { name: "거절" }).click();
  await expect.poll(() => rejected).toEqual([elsewhere.id]);
  await expect(tax).toHaveCount(0);
  await expect(inFlow).toContainText("택배 찾기");

  await openTodo(page);
  await expect(
    page.getByTestId("todo-follow-ups").getByTestId("follow-up-card"),
  ).toHaveCount(0);
});

/**
 * 기본 대화의 맡긴 일 응답이 보관함 대화 `other` 의 승인과 넘기기를 `elsewhere` 로 주게 한다. 그 대화의 승인 줄과 넘기기 목록도 대역한다.
 *
 * <p>돌려주는 `release` 를 부르기 전에는 맡긴 일 응답을 붙잡아 둔다. 기본 대화의 다른 읽기가 먼저 끝나는 순서를 만들려고 쓴다.
 */
async function routeElsewhere(
  page: Page,
  roomId: string,
  other: string,
  waiting: { actions: unknown[]; handoffs: unknown[] },
) {
  let release!: () => void;
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(
    `**/api/chat/conversations/${roomId}/tasks`,
    async (route: Route) => {
      await held;
      const approvals = waiting.actions.length;
      const handoffs = waiting.handoffs.length;
      await route.fulfill({
        json: {
          cards: [],
          recheckAt: null,
          elsewhere:
            approvals + handoffs === 0
              ? []
              : [{ conversationId: other, title: "지난 쇼핑", approvals, handoffs }],
        },
      });
    },
  );
  await page.route(
    `**/api/chat/conversations/${other}/connector-actions`,
    (route: Route) => route.fulfill({ json: waiting.actions }),
  );
  await page.route(
    `**/api/chat/conversations/${other}/handoffs`,
    (route: Route) => route.fulfill({ json: waiting.handoffs }),
  );
  return { release };
}

/** 그 사람의 보관함 대화를 만든다 */
async function archived(page: Page): Promise<string> {
  // 새로 더한 사람은 공통 fixture 의 에이전트를 읽지 못한다. 그 사람이 읽을 수 있는 에이전트로 만든다.
  const agents = (await (await page.request.get("/api/agents")).json()) as { code: string }[];
  expect(agents.length).toBeGreaterThan(0);
  return seedArchived(`지난 쇼핑 ${Date.now()}`, {
    agentCode: agents[0].code,
    email: roomEmails.get(page)!,
  });
}

test("다른 대화에서 기다리는 승인과 넘기기는 기본 대화 맨 아래 한 줄로 보이고, 누르면 그 보관함 대화의 카드로 가서 처리한다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const other = await archived(page);
  const waiting = {
    actions: [OTHER_ACTION] as unknown[],
    handoffs: [OTHER_HANDOFF] as unknown[],
  };
  const { release } = await routeElsewhere(page, roomId, other, waiting);
  release();
  const closes: unknown[] = [];
  await page.route(`**/api/chat/conversations/${other}/handoffs/*/close`, async (route: Route) => {
    closes.push(route.request().postDataJSON());
    waiting.handoffs = [];
    await route.fulfill({ json: { result: "STOPPED" } });
  });
  await page.route("**/api/connector-actions/*/approve", async (route: Route) => {
    waiting.actions = [];
    await route.fulfill({ json: { ...OTHER_ACTION, status: "SUCCEEDED" } });
  });
  const sent: string[] = [];
  page.on("request", (request) => {
    if (request.method() === "POST" && /\/api\/chat(\/conversations\/[^/]+\/(pending|messages))?$/.test(new URL(request.url()).pathname))
      sent.push(request.url());
  });
  await page.reload();

  await expect(progressLine(page)).toHaveText("확인할 일 2건");
  const line = page.getByTestId("message-scroll").getByTestId("elsewhere-line");
  await expect(line).toHaveText("「지난 쇼핑」 대화에 확인할 일 2건이 있어요");
  await expect(line).toHaveAttribute("href", `/chat/${other}?todo=open`);
  // 기본 대화에는 다른 대화의 카드를 그리지 않고, 패널에도 그 절이 없다(DECISION3).
  await expect(page.getByTestId("handoff-card")).toHaveCount(0);
  await expect(page.getByTestId("approval-card")).toHaveCount(0);
  await openTodo(page);
  await expect(page.getByTestId("todo-elsewhere")).toHaveCount(0);
  await expect(page.getByTestId("todo-in-flow")).toBeVisible();
  await page.getByRole("button", { name: "대화에서 보기" }).click();

  // 화면을 낮춰 맨 아래에 붙은 목록에서는 위쪽 카드가 가려지게 한다. 줄을 누르면 그 대화가 흐름의 맨 위 카드로 간다(REQ3, REQ5).
  await page.setViewportSize({ width: 390, height: 520 });
  await line.click();
  await expect(page).toHaveURL(new RegExp(`/chat/${other}$`));
  const scroll = page.getByTestId("message-scroll");
  const handoffCard = scroll.getByTestId("handoff-card");
  await expect(handoffCard).toBeInViewport();
  // 보관함 대화에는 이어 가는 글을 보낼 수 없어 「그만할래요」 만 둔다.
  await expect(handoffCard).toContainText("이어서 하려면 비서에게 다시 맡겨 주세요");
  await expect(handoffCard.getByRole("button", { name: "다 했어요" })).toHaveCount(0);
  await expect(handoffCard.getByRole("button", { name: "내 브라우저 열기" })).toHaveCount(0);
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);

  await handoffCard.getByRole("button", { name: "그만할래요" }).click();
  await expect(handoffCard).toHaveCount(0);
  await expect.poll(() => closes).toEqual([{ outcome: "STOP" }]);

  await scroll.getByTestId("approval-card").getByTestId("approval-approve").click();
  await expect(scroll.getByTestId("approval-card")).toHaveCount(0);
  expect(sent).toEqual([]);
  await expect(page.getByTestId("user-message")).toHaveCount(0);
});

/** 응답을 받은 화면이 상태를 반영하고 효과까지 돌도록 두 그림을 기다린다. */
async function settle(page: Page) {
  await page.evaluate(
    () =>
      new Promise<void>((resolve) =>
        requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
      ),
  );
}

test("다른 대화의 승인 알림으로 들어오면 기본 대화의 승인을 먼저 읽어도 다른 대화의 줄까지 읽은 뒤 패널 없이 그 줄로 간다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const other = await archived(page);
  const { release } = await routeElsewhere(page, roomId, other, {
    actions: [OTHER_ACTION],
    handoffs: [],
  });
  const roomActions = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname ===
      `/api/chat/conversations/${roomId}/connector-actions`,
  );
  await page.goto(`/chat/${roomId}?todo=open`);
  await roomActions;
  await settle(page);
  release();

  const line = page.getByTestId("message-scroll").getByTestId("elsewhere-line");
  await expect(line).toContainText("확인할 일 1건");
  await expect(line).toBeInViewport();
  await expect(page).toHaveURL(new RegExp(`/chat/${roomId}$`));
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
});

test("보관함 대화의 넘기기 알림으로 들어오면 기본 대화의 넘기기 패널을 열지 않고 다른 대화 줄로 간다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const other = await archived(page);
  const own = {
    ...OTHER_HANDOFF,
    handoffId: "0190f5b4-0000-7000-8000-0000000000cd",
    connectorTitle: "기본 대화 넘기기",
  };
  await page.route(
    `**/api/chat/conversations/${roomId}/handoffs`,
    (route: Route) => route.fulfill({ json: [own] }),
  );
  const { release } = await routeElsewhere(page, roomId, other, {
    actions: [],
    handoffs: [OTHER_HANDOFF],
  });
  release();
  await page.goto(`/?handoff=${other}`);
  await expect(page).toHaveURL(new RegExp(`/chat/${roomId}$`));

  const scroll = page.getByTestId("message-scroll");
  await expect(scroll.getByTestId("elsewhere-line")).toContainText("확인할 일 1건");
  // 대화 줄이 없는 빈 기본 대화도 흐름의 맨 위 카드로 간다.
  await expect(scroll.getByTestId("handoff-card")).toBeInViewport();
  // 기본 대화 자신의 넘기기 카드는 대화 흐름에 있다.
  await expect(scroll.getByTestId("handoff-card")).toContainText("기본 대화 넘기기");
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await expect(page.getByTestId("handoff-panel")).toHaveCount(0);
});

test("보관함 대화의 로그인 카드는 그 대화에 보이고 완료와 그만두기를 글 없이 원래 대화로 보낸다", async ({
  page,
}, testInfo) => {
  await openRoom(page, testInfo);
  const other = await archived(page);
  const fake = await fakeScreen(page);
  const first = { ...OTHER_HANDOFF, need: "LOGIN" };
  const second = { ...first, handoffId: "0190f5b4-0000-7000-8000-0000000000cd" };
  let waiting = [first, second];
  await page.route(`**/api/chat/conversations/${other}/handoffs`, (route) =>
    route.fulfill({ json: waiting }),
  );
  // 화면 준비가 실패하면 카드는 화면을 열지 않는다. 서버가 감지 없이 멈춘 탭을 돌려주고, 마치면 저장할 것이 없는 흐름으로 준다
  await page.route(`**/api/chat/conversations/${other}/handoffs/*/login/screen`, (route) =>
    route.fulfill({
      json: { site: "", siteName: "", step: "UNKNOWN", fields: [], notice: null, tab: "LOGIN1" },
    }),
  );
  await page.route(`**/api/chat/conversations/${other}/handoffs/*/login/done`, (route) =>
    route.fulfill({
      json: { site: "", siteName: "", step: "DONE", fields: [], notice: null, tab: null },
    }),
  );
  const closes: unknown[] = [];
  await page.route(`**/api/chat/conversations/${other}/handoffs/*/close`, (route) => {
    const { outcome } = route.request().postDataJSON();
    closes.push(outcome);
    const id = new URL(route.request().url()).pathname.split("/").at(-2);
    waiting = waiting.filter((item) => item.handoffId !== id);
    return route.fulfill({ json: { result: outcome === "DONE" ? "RESUMED" : "STOPPED" } });
  });

  // 화면을 낮춰 맨 아래에 붙은 목록에서는 위쪽 카드가 가려지게 한다. 진입은 맨 위 로그인 카드로 간다.
  await page.setViewportSize({ width: 390, height: 520 });
  await page.goto(`/chat/${other}?todo=open`);
  await expect(page).toHaveURL(new RegExp(`/chat/${other}$`));
  const cards = page.getByTestId("message-scroll").getByTestId("login-card");
  await expect(cards).toHaveCount(2);
  await expect(cards.first()).toBeInViewport();
  // 보관함 대화의 카드는 접혀 있어 펼친 뒤 화면을 연다
  await cards.first().getByRole("button", { name: "로그인하기" }).click();
  await cards.first().getByRole("button", { name: "화면 보기" }).click();
  await expect.poll(async () => (await fake.opens()).length).toBeGreaterThan(0);
  await cards.first().getByRole("button", { name: "다 했어요" }).click();
  await expect(cards).toHaveCount(1);
  await cards.first().getByRole("button", { name: "그만할래요" }).click();
  await expect(cards).toHaveCount(0);
  expect(closes).toEqual(["DONE", "STOP"]);
  await expect(page.getByTestId("user-message")).toHaveCount(0);
});
