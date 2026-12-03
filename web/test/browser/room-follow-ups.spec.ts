import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { openTodo, progressLine, todoEntry } from "./helpers.ts";
import { fakeScreen } from "./fake-screen.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 기본 대화의 할 일 카드와 옆 패널의 「할 일」·「다른 대화에서 기다리는 것」 절을 본다(single-chat-ui 스펙 REQ4, REQ6, REQ13).
 *
 * <p>할 일 목록, 다른 대화의 승인과 넘기기는 대역 응답으로 준다. 서버가 그 목록을 고르는 규칙은 backend 통합 테스트(`RoomFollowUpsTest`,
 * `ElsewhereWaitsTest`)가 본다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };
const OTHER = "0190f5b4-0000-7000-8000-0000000000ee";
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

test("보이지 않는 답이나 다른 대화가 낸 제안은 답 아래가 아니라 「할 일」 절에 있고, 「거절」 은 그 제안을 거절한다", async ({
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

  await expect(progressLine(page)).toHaveCount(0);
  await expect(todoEntry(page)).toHaveAttribute("data-dot", "true");
  await expect(page.getByTestId("follow-up-card")).toHaveCount(0);
  await openTodo(page);
  const section = page.getByTestId("todo-follow-ups");
  await expect(section.getByTestId("follow-up-card")).toHaveCount(2);
  const tax = section
    .getByTestId("follow-up-card")
    .filter({ hasText: "세금 내기" });
  await tax.getByRole("button", { name: "거절" }).click();
  await expect.poll(() => rejected).toEqual([elsewhere.id]);
  await expect(tax).toHaveCount(0);
  await expect(section.getByTestId("follow-up-card")).toContainText(
    "택배 찾기",
  );
});

test("다른 대화의 승인과 넘기기를 「다른 대화에서 기다리는 것」 에서 처리하고, 「그만할래요」 는 글을 보내지 않는다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const action = OTHER_ACTION;
  const handoff = OTHER_HANDOFF;
  const state = { actions: [action] as unknown[], handoffs: [handoff] as unknown[] };
  await page.route(
    `**/api/chat/conversations/${roomId}/tasks`,
    async (route: Route) => {
      const approvals = state.actions.length;
      const handoffs = state.handoffs.length;
      await route.fulfill({
        json: {
          cards: [],
          recheckAt: null,
          elsewhere:
            approvals + handoffs === 0
              ? []
              : [{ conversationId: OTHER, title: "지난 쇼핑", approvals, handoffs }],
        },
      });
    },
  );
  await page.route(`**/api/chat/conversations/${OTHER}/connector-actions`, (route: Route) =>
    route.fulfill({ json: state.actions }),
  );
  await page.route(`**/api/chat/conversations/${OTHER}/handoffs`, (route: Route) =>
    route.fulfill({ json: state.handoffs }),
  );
  const closes: unknown[] = [];
  await page.route(`**/api/chat/conversations/${OTHER}/handoffs/*/close`, async (route: Route) => {
    closes.push(route.request().postDataJSON());
    state.handoffs = [];
    await route.fulfill({ json: { result: "STOPPED" } });
  });
  await page.route("**/api/connector-actions/*/approve", async (route: Route) => {
    state.actions = [];
    await route.fulfill({ json: { ...action, status: "SUCCEEDED" } });
  });
  const sent: string[] = [];
  page.on("request", (request) => {
    if (request.method() === "POST" && /\/api\/chat(\/conversations\/[^/]+\/(pending|messages))?$/.test(new URL(request.url()).pathname))
      sent.push(request.url());
  });
  await page.reload();

  await expect(progressLine(page)).toHaveText("확인할 일 2건");
  await openTodo(page);
  const other = page.getByTestId("todo-elsewhere");
  await expect(other).toContainText("다른 대화에서 기다리는 것");
  await expect(other.getByRole("link", { name: "지난 쇼핑" })).toHaveAttribute(
    "href",
    `/chat/${OTHER}`,
  );
  const handoffCard = other.getByTestId("handoff-card");
  await expect(handoffCard).toContainText("이어서 하려면 비서에게 다시 맡겨 주세요");
  await expect(handoffCard.getByRole("button", { name: "다 했어요" })).toHaveCount(0);
  await expect(handoffCard.getByRole("button", { name: "내 브라우저 열기" })).toHaveCount(0);

  await handoffCard.getByRole("button", { name: "그만할래요" }).click();
  await expect(handoffCard).toHaveCount(0);
  await expect.poll(() => closes).toEqual([{ outcome: "STOP" }]);
  await expect(progressLine(page)).toHaveText("확인할 일 1건");

  await other.getByTestId("approval-card").getByTestId("approval-approve").click();
  await expect(other).toHaveCount(0);
  expect(sent).toEqual([]);
  await expect(page.getByTestId("user-message")).toHaveCount(0);
});

/**
 * 기본 대화의 맡긴 일 응답이 다른 대화(`OTHER`)의 승인과 넘기기를 `elsewhere` 로 주게 한다. 그 대화의 승인 줄과 넘기기 목록도 대역한다.
 *
 * <p>돌려주는 `release` 를 부르기 전에는 맡긴 일 응답을 붙잡아 둔다. 기본 대화의 다른 읽기가 먼저 끝나는 순서를 만들려고 쓴다.
 */
async function routeElsewhere(
  page: Page,
  roomId: string,
  waiting: { actions: unknown[]; handoffs: unknown[] },
) {
  let release!: () => void;
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(
    `**/api/chat/conversations/${roomId}/tasks`,
    async (route: Route) => {
      await held;
      await route.fulfill({
        json: {
          cards: [],
          recheckAt: null,
          elsewhere: [
            {
              conversationId: OTHER,
              title: "지난 쇼핑",
              approvals: waiting.actions.length,
              handoffs: waiting.handoffs.length,
            },
          ],
        },
      });
    },
  );
  await page.route(
    `**/api/chat/conversations/${OTHER}/connector-actions`,
    (route: Route) => route.fulfill({ json: waiting.actions }),
  );
  await page.route(
    `**/api/chat/conversations/${OTHER}/handoffs`,
    (route: Route) => route.fulfill({ json: waiting.handoffs }),
  );
  return { release };
}

/** 응답을 받은 화면이 상태를 반영하고 효과까지 돌도록 두 그림을 기다린다. */
async function settle(page: Page) {
  await page.evaluate(
    () =>
      new Promise<void>((resolve) =>
        requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
      ),
  );
}

test("다른 대화의 승인 알림으로 들어오면 기본 대화의 승인을 먼저 읽어도 다른 대화의 승인까지 읽은 뒤 「할 일」 탭을 연다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const { release } = await routeElsewhere(page, roomId, {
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

  const other = page.getByTestId("todo-elsewhere");
  await expect(other.getByTestId("approval-card")).toContainText("메모 쓰기");
  await expect(page).toHaveURL(new RegExp(`/chat/${roomId}$`));
});

test("보관함 대화의 넘기기 알림으로 들어오면 기본 대화의 넘기기가 아니라 그 넘기기가 보이는 「할 일」 탭을 연다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const own = {
    ...OTHER_HANDOFF,
    handoffId: "0190f5b4-0000-7000-8000-0000000000cd",
    connectorTitle: "기본 대화 넘기기",
  };
  await page.route(
    `**/api/chat/conversations/${roomId}/handoffs`,
    (route: Route) => route.fulfill({ json: [own] }),
  );
  const { release } = await routeElsewhere(page, roomId, {
    actions: [],
    handoffs: [OTHER_HANDOFF],
  });
  release();
  await page.goto(`/?handoff=${OTHER}`);
  await expect(page).toHaveURL(new RegExp(`/chat/${roomId}$`));

  await expect(page.getByTestId("todo-tab-todo")).toBeVisible();
  await expect(
    page.getByTestId("todo-elsewhere").getByTestId("handoff-card"),
  ).toContainText("네이버 쇼핑");
  await expect(page.getByTestId("handoff-panel")).toHaveCount(0);
});

test("「다른 대화에서 기다리는 것」 의 결과를 모르는 원고 카드에서 「확인했어요」 를 누르면 기본 대화가 다시 읽어 수가 준다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const draftAction = {
    actionId: "2f0e0d0c-0b0a-4908-8706-0504030201bb",
    connectorId: "naver-blog",
    toolName: "save_draft",
    title: "블로그 임시저장",
    risk: "WRITE",
    status: "UNKNOWN",
    argsJson: JSON.stringify({}),
    resultText: null,
    errorCode: null,
    createdAt: "2026-11-30T00:00:00Z",
    expiresAt: "2099-12-01T00:00:00Z",
    grantAllowed: false,
    hiddenArgs: false,
    conversationGrantAllowed: false,
    acknowledgedAt: null as string | null,
    contentDraft: {
      snapshotId: "0190f5b4-0000-7000-8000-0000000000d3",
      draftId: "0190f5b4-0000-7000-8000-0000000000d2",
      revision: 1,
      conversationId: OTHER,
      status: "UNKNOWN",
      stage: null,
      saveClicked: false,
      errorCode: null,
    },
  };
  const handoff = OTHER_HANDOFF;
  const state = { action: draftAction };
  // 서버 셈처럼 확인한 결과를 모르는 줄은 기다림에서 뺀다.
  await page.route(
    `**/api/chat/conversations/${roomId}/tasks`,
    async (route: Route) => {
      const approvals = state.action.acknowledgedAt ? 0 : 1;
      await route.fulfill({
        json: {
          cards: [],
          recheckAt: null,
          elsewhere: [
            { conversationId: OTHER, title: "지난 블로그", approvals, handoffs: 1 },
          ],
        },
      });
    },
  );
  await page.route(`**/api/chat/conversations/${OTHER}/connector-actions`, (route: Route) =>
    route.fulfill({ json: [state.action] }),
  );
  await page.route(`**/api/chat/conversations/${OTHER}/content-draft-jobs**`, (route: Route) =>
    route.fulfill({ json: { items: [], nextBeforeSnapshotId: null } }),
  );
  await page.route(`**/api/chat/conversations/${OTHER}/handoffs`, (route: Route) =>
    route.fulfill({ json: [handoff] }),
  );
  const acknowledged: string[] = [];
  await page.route("**/api/connector-actions/*/acknowledge", async (route: Route) => {
    acknowledged.push(route.request().url());
    state.action = { ...draftAction, acknowledgedAt: "2026-12-01T00:00:00Z" };
    await route.fulfill({ json: state.action });
  });
  await page.reload();

  await expect(progressLine(page)).toHaveText("확인할 일 2건");
  await openTodo(page);
  const other = page.getByTestId("todo-elsewhere");
  const card = other.getByTestId("content-draft-card");
  await card.getByTestId("content-draft-acknowledge").click();

  await expect(card).toHaveCount(0);
  await expect.poll(() => acknowledged.length).toBe(1);
  await expect(progressLine(page)).toHaveText("확인할 일 1건");
  await expect(other.getByTestId("handoff-card")).toHaveCount(1);
});

test("보관함의 로그인 알림은 기본 대화의 카드를 열고 완료와 그만두기를 원래 대화로 보낸다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const fake = await fakeScreen(page);
  const first = { ...OTHER_HANDOFF, need: "LOGIN" };
  const second = { ...first, handoffId: "0190f5b4-0000-7000-8000-0000000000cd" };
  let waiting = [first, second];
  await page.route(`**/api/chat/conversations/${roomId}/tasks`, (route) =>
    route.fulfill({
      json: {
        cards: [],
        recheckAt: null,
        elsewhere: waiting.length
          ? [{ conversationId: OTHER, title: "지난 쇼핑", approvals: 0, handoffs: waiting.length }]
          : [],
      },
    }),
  );
  await page.route(`**/api/chat/conversations/${OTHER}/connector-actions`, (route) =>
    route.fulfill({ json: [] }),
  );
  await page.route(`**/api/chat/conversations/${OTHER}/handoffs`, (route) =>
    route.fulfill({ json: waiting }),
  );
  // 화면 준비가 실패하면 카드는 화면을 열지 않는다. 서버가 감지 없이 멈춘 탭을 돌려주고, 마치면 저장할 것이 없는 흐름으로 준다
  await page.route(`**/api/chat/conversations/${OTHER}/handoffs/*/login/screen`, (route) =>
    route.fulfill({
      json: { site: "", siteName: "", step: "UNKNOWN", fields: [], notice: null, tab: "LOGIN1" },
    }),
  );
  await page.route(`**/api/chat/conversations/${OTHER}/handoffs/*/login/done`, (route) =>
    route.fulfill({
      json: { site: "", siteName: "", step: "DONE", fields: [], notice: null, tab: null },
    }),
  );
  const closes: unknown[] = [];
  await page.route(`**/api/chat/conversations/${OTHER}/handoffs/*/close`, (route) => {
    const { outcome } = route.request().postDataJSON();
    closes.push(outcome);
    const id = new URL(route.request().url()).pathname.split("/").at(-2);
    waiting = waiting.filter((item) => item.handoffId !== id);
    return route.fulfill({ json: { result: outcome === "DONE" ? "RESUMED" : "STOPPED" } });
  });

  await page.goto(`/?handoff=${OTHER}`);
  await expect(page).toHaveURL(`/chat/${roomId}`);
  const cards = page.getByTestId("todo-elsewhere").getByTestId("login-card");
  await expect(cards).toHaveCount(2);
  await expect(page.getByTestId("message-scroll").getByTestId("login-card")).toHaveCount(0);
  // 다른 대화의 카드는 접혀 있어 펼친 뒤 화면을 연다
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
