import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { progressLine } from "./helpers.ts";
import { fakeScreen } from "./fake-screen.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 기본 대화의 할 일 카드와 「할 일」 곳의 점, 대화 맨 아래의 「다른 대화에서 기다리는 것」 줄을 본다(single-chat-ui 스펙 REQ4, REQ6, REQ13,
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

const CHECK_RUN = "0190f5b4-0000-7000-8000-0000000000ee";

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

/** 메인 내비게이션의 「할 일」 곳이다. 열린 할 일이 있으면 점이 붙는다 */
function todoPlace(page: Page) {
  return page
    .getByRole("navigation", { name: "주요 화면" })
    .getByRole("link", { name: /^할 일/ });
}

test("답이 낸 할 일 제안은 답 아래나 대화 끝에서 받아들이거나 닫는다", async ({
  page,
}, testInfo) => {
  await test.step("답이 끝난 뒤 그 답이 낸 할 일 제안이 답 아래 카드로 생기고, 받아들이면 챙기는 할 일이 되어 「할 일」 절에도 보인다", async () => {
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
          await page.request.get(
            `/api/chat/conversations/${roomId}/messages/page`,
          )
        ).json()) as {
          messages: { role: string; executionId: number | null }[];
        };
        const answer = messages
          .filter((row) => row.role === "ASSISTANT")
          .at(-1);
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

    // 받아들이기 전에는 답 아래 카드 하나뿐이다.
    const card = page.getByTestId("follow-up-card");
    await expect(card).toContainText("할 일 제안");
    await expect(card).toContainText("우유 사기");
    await expect(card.getByRole("button", { name: "하지 않기" })).toBeVisible();
    await card.getByRole("button", { name: "받아들이기" }).click();
    await expect.poll(() => accepted).toEqual([FOLLOW_UP]);

    await expect(card).toContainText("챙기는 할 일");
    await expect(
      card.getByRole("button", { name: "다르게 하기" }),
    ).toBeVisible();
    const underAnswer = card.first();
    await expect(progressLine(page)).toHaveCount(0);
    // 챙기는 할 일은 메인 내비게이션 「할 일」 곳의 점으로 알린다. 목록과 「할 일 더하기」 는 「할 일」 화면이 갖는다(todo-screen.spec.ts).
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(1);
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    await expect(underAnswer).toBeAttached();
  });

  await test.step("보이지 않는 답이나 다른 대화가 낸 제안은 대화 맨 아래에 있고, 「하지 않기」 는 그 제안을 닫는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
    await page.route("**/api/follow-ups/*/drop", async (route: Route) => {
      const id = new URL(route.request().url()).pathname.split("/").at(-2)!;
      rejected.push(id);
      rows = rows.filter((row) => row.followUp.id !== id);
      await route.fulfill({ json: { ...elsewhere, status: "REJECTED" } });
    });
    await page.reload();

    // 제안은 대화 흐름에만 있다(chat-flow-only spec REQ4). 「할 일」 곳의 점은 챙기는 할 일만 센다.
    await expect(progressLine(page)).toHaveCount(0);
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(0);
    const inFlow = page
      .getByTestId("message-scroll")
      .getByTestId("follow-up-card");
    await expect(inFlow).toHaveCount(2);
    const tax = inFlow.filter({ hasText: "세금 내기" });
    await tax.getByRole("button", { name: "하지 않기" }).click();
    await expect.poll(() => rejected).toEqual([elsewhere.id]);
    await expect(tax).toHaveCount(0);
    await expect(inFlow).toContainText("택배 찾기");
  });
});

/**
 * 기본 대화의 맡긴 일 응답이 내부 점검 `other` 의 승인과 넘기기를 `elsewhere` 로 주게 한다. 그 대화의 승인 줄과 넘기기 목록도 대역한다.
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
              : [
                  {
                    conversationId: other,
                    title: "쇼핑 살펴보기",
                    approvals,
                    handoffs,
                  },
                ],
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

/** 응답을 받은 화면이 상태를 반영하고 효과까지 돌도록 두 그림을 기다린다. */
async function settle(page: Page) {
  await page.evaluate(
    () =>
      new Promise<void>((resolve) =>
        requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
      ),
  );
}

test("살펴보기 알림으로 들어오면 기본 대화의 그 카드로 간다 @both", async ({
  page,
}, testInfo) => {
  await test.step("살펴보기 승인 알림으로 들어오면 점검 카드를 읽은 뒤 기본 대화에서 그 카드로 간다", async () => {
    const roomId = await openRoom(page, testInfo);
    const other = CHECK_RUN;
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

    const section = page
      .getByTestId("message-scroll")
      .getByTestId("todo-elsewhere");
    await expect(
      section.getByRole("heading", {
        name: "살펴보기에서 확인할 일",
        exact: true,
      }),
    ).toBeInViewport();
    await expect(section.getByTestId("approval-card")).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`/chat/${roomId}$`));
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  });

  await test.step("살펴보기 넘기기 알림으로 들어오면 기본 대화의 카드로 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const roomId = await openRoom(page, testInfo);
    const other = CHECK_RUN;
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
    await expect(
      scroll.getByTestId("todo-elsewhere").getByTestId("handoff-card"),
    ).toBeVisible();
    // 대화 줄이 없는 빈 기본 대화도 흐름의 맨 위 카드로 간다.
    await expect(
      scroll
        .getByTestId("handoff-card")
        .filter({ hasText: "기본 대화 넘기기" }),
    ).toBeInViewport();
    // 기본 대화 자신의 넘기기 카드는 대화 흐름에 있다.
    await expect(
      scroll
        .getByTestId("handoff-card")
        .filter({ hasText: "기본 대화 넘기기" }),
    ).toContainText("기본 대화 넘기기");
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    // 보관함 대화의 넘기기 알림은 원격 화면을 펼치지 않고 그 대화 줄로만 간다(todo-screen spec REQ8).
    await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
  });
});

test("살펴보기의 글자 확인 카드도 기본 대화에서 화면을 열어 마칠 수 있고, 거절되면 카드가 남아 까닭을 보인다 @both", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const fake = await fakeScreen(page);
  const waiting = {
    actions: [],
    handoffs: [{ ...OTHER_HANDOFF, need: "CAPTCHA" }] as unknown[],
  };
  const { release } = await routeElsewhere(page, roomId, CHECK_RUN, waiting);
  release();
  const closes: unknown[] = [];
  const refusal = "진행 중인 작업이 끝난 뒤 다시 눌러 주세요.";
  await page.route(
    `**/api/chat/conversations/${CHECK_RUN}/handoffs/*/close`,
    async (route: Route) => {
      closes.push(route.request().postDataJSON());
      if (closes.length === 1)
        return route.fulfill({
          status: 409,
          json: { code: "USER_BUSY", message: refusal },
        });
      waiting.handoffs = [];
      return route.fulfill({ json: { result: "RESUMED" } });
    },
  );
  await page.reload();

  const card = page.getByTestId("todo-elsewhere").getByTestId("handoff-card");
  const screen = page.getByTestId("handoff-screen");
  await card.getByRole("button", { name: "화면 열기" }).click();
  await expect(screen).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
  expect(new URL((await fake.opens())[0]!).searchParams.get("handoffId")).toBe(
    OTHER_HANDOFF.handoffId,
  );

  await screen.getByRole("button", { name: "다 했어요" }).click();
  await expect(screen).toHaveCount(0);
  await expect(card.getByRole("alert")).toHaveText(refusal);

  await card.getByRole("button", { name: "다 했어요" }).click();
  await expect(card).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "DONE" }, { outcome: "DONE" }]);
});

test("살펴보기의 승인과 넘기기, 로그인은 기본 대화에서 원래 점검으로 보낸다", async ({
  page,
}, testInfo) => {
  await test.step("살펴보기의 승인과 넘기기는 기본 대화 맨 아래에서 처리한다", async () => {
    const roomId = await openRoom(page, testInfo);
    const other = CHECK_RUN;
    const waiting = {
      actions: [OTHER_ACTION] as unknown[],
      handoffs: [OTHER_HANDOFF] as unknown[],
    };
    const { release } = await routeElsewhere(page, roomId, other, waiting);
    release();
    const closes: unknown[] = [];
    await page.route(
      `**/api/chat/conversations/${other}/handoffs/*/close`,
      async (route: Route) => {
        closes.push(route.request().postDataJSON());
        waiting.handoffs = [];
        await route.fulfill({ json: { result: "STOPPED" } });
      },
    );
    await page.route(
      "**/api/connector-actions/*/approve",
      async (route: Route) => {
        waiting.actions = [];
        await route.fulfill({ json: { ...OTHER_ACTION, status: "SUCCEEDED" } });
      },
    );
    const sent: string[] = [];
    page.on("request", (request) => {
      if (
        request.method() === "POST" &&
        /\/api\/chat(\/stream|\/conversations\/[^/]+\/(pending|messages))?$/.test(
          new URL(request.url()).pathname,
        )
      )
        sent.push(request.url());
    });
    await page.reload();

    await expect(progressLine(page)).toHaveText("확인할 일 2건");
    const section = page
      .getByTestId("message-scroll")
      .getByTestId("todo-elsewhere");
    await expect(section).toContainText("쇼핑 살펴보기");
    await expect(section.locator(`a[href^="/chat/${other}"]`)).toHaveCount(0);
    await expect(section.getByTestId("approval-card")).toBeVisible();
    const handoffCard = section.getByTestId("handoff-card");
    await expect(handoffCard).toBeVisible();
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);

    await handoffCard.getByRole("button", { name: "그만할래요" }).click();
    await expect(handoffCard).toHaveCount(0);
    await expect.poll(() => closes).toEqual([{ outcome: "STOP" }]);

    await section
      .getByTestId("approval-card")
      .getByTestId("approval-approve")
      .click();
    await expect(section.getByTestId("approval-card")).toHaveCount(0);
    expect(sent).toEqual([]);
    await expect(page.getByTestId("user-message")).toHaveCount(0);
  });

  await test.step("살펴보기 로그인 카드는 기본 대화에 보이고 완료와 그만두기는 원래 점검에 보낸다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const roomId = await openRoom(page, testInfo);
    const other = CHECK_RUN;
    const fake = await fakeScreen(page);
    const first = { ...OTHER_HANDOFF, need: "LOGIN" };
    const second = {
      ...first,
      handoffId: "0190f5b4-0000-7000-8000-0000000000cd",
    };
    const waiting = { actions: [], handoffs: [first, second] };
    const { release } = await routeElsewhere(page, roomId, other, waiting);
    release();
    // 화면 준비가 실패하면 카드는 화면을 열지 않는다. 서버가 감지 없이 멈춘 탭을 돌려주고, 마치면 저장할 것이 없는 흐름으로 준다
    await page.route(
      `**/api/chat/conversations/${other}/handoffs/*/login/screen`,
      (route) =>
        route.fulfill({
          json: {
            site: "",
            siteName: "",
            step: "UNKNOWN",
            fields: [],
            notice: null,
            tab: "LOGIN1",
          },
        }),
    );
    await page.route(
      `**/api/chat/conversations/${other}/handoffs/*/login/done`,
      (route) =>
        route.fulfill({
          json: {
            site: "",
            siteName: "",
            step: "DONE",
            fields: [],
            notice: null,
            tab: null,
          },
        }),
    );
    const closes: unknown[] = [];
    await page.route(
      `**/api/chat/conversations/${other}/handoffs/*/close`,
      (route) => {
        const { outcome } = route.request().postDataJSON();
        closes.push(outcome);
        const id = new URL(route.request().url()).pathname.split("/").at(-2);
        waiting.handoffs = waiting.handoffs.filter(
          (item) => item.handoffId !== id,
        );
        return route.fulfill({
          json: { result: outcome === "DONE" ? "RESUMED" : "STOPPED" },
        });
      },
    );

    // 화면을 낮춰 맨 아래에 붙은 목록에서는 위쪽 카드가 가려지게 한다. 진입은 맨 위 로그인 카드로 간다.
    await page.setViewportSize({ width: 390, height: 520 });
    await page.goto(`/chat/${roomId}?todo=open`);
    await expect(page).toHaveURL(new RegExp(`/chat/${roomId}$`));
    const cards = page.getByTestId("message-scroll").getByTestId("login-card");
    await expect(cards).toHaveCount(2);
    await expect(cards.first()).toBeInViewport();
    // 카드를 펼친 뒤 화면을 연다
    await cards.first().getByRole("button", { name: "로그인하기" }).click();
    await cards.first().getByRole("button", { name: "화면 열기" }).click();
    await expect
      .poll(async () => (await fake.opens()).length)
      .toBeGreaterThan(0);
    await page
      .getByTestId("login-card-screen")
      .getByRole("button", { name: "다 했어요" })
      .click();
    await expect(cards).toHaveCount(1);
    await cards.first().getByRole("button", { name: "그만할래요" }).click();
    await expect(cards).toHaveCount(0);
    expect(closes).toEqual(["DONE", "STOP"]);
    await expect(page.getByTestId("user-message")).toHaveCount(0);
  });
});

for (const kind of ["STOP", "DONE", "UNCONFIRMED"] as const) {
  test(`살펴보기 로그인에서 ${kind} 거절 뒤 화면의 새 실패를 알린다 @both`, async ({
    page,
  }, testInfo) => {
    const roomId = await openRoom(page, testInfo);
    const fake = await fakeScreen(page);
    const handoff = { ...OTHER_HANDOFF, need: "LOGIN" };
    const { release } = await routeElsewhere(page, roomId, CHECK_RUN, {
      actions: [],
      handoffs: [handoff],
    });
    release();
    const state = {
      site: "example.com",
      siteName: "Example",
      step: "UNKNOWN",
      fields: [],
      notice: null,
      tab: "LOGIN1",
      screen: "primary",
    };
    const prefix = `**/api/chat/conversations/${CHECK_RUN}/handoffs/${handoff.handoffId}`;
    await page.route(`${prefix}/login`, (route) =>
      route.fulfill({ json: state }),
    );
    const code =
      kind === "STOP"
        ? "BROWSER_LOGIN_BUSY"
        : kind === "UNCONFIRMED"
          ? "BROWSER_LOGIN_UNCONFIRMED"
          : "BROWSER_LOGIN_NOT_DONE";
    const old =
      kind === "STOP"
        ? "로그인 완료를 기다리고 있어요"
        : kind === "UNCONFIRMED"
          ? "로그인됐는지 확인하지 못했어요"
          : "아직 로그인이 안 됐어요";
    const closes: unknown[] = [];
    await page.route(`${prefix}/close`, (route) => {
      closes.push(route.request().postDataJSON());
      return route.fulfill({ status: 409, json: { code, message: "" } });
    });
    let opens = 0;
    await page.route(`${prefix}/login/screen`, (route) => {
      opens += 1;
      return route.fulfill(
        opens === 1
          ? { status: 409, json: { code: "BROWSER_HUMAN_HELD", message: "" } }
          : { json: state },
      );
    });
    await page.reload();
    const card = page.getByTestId("todo-elsewhere").getByTestId("login-card");
    await card.getByRole("button", { name: "로그인하기" }).click();
    await card
      .getByRole("button", {
        name: kind === "STOP" ? "그만할래요" : "로그인을 마쳤어요",
      })
      .click();
    await expect(card).toContainText(old);
    await card.getByRole("button", { name: "화면 열기" }).click();
    await expect(card).toContainText(
      "다른 카드에서 화면을 직접 쓰는 중이에요. 그 카드를 마친 뒤 다시 해 주세요.",
    );
    await expect(card).not.toContainText(old);
    const continued = card.getByRole("button", {
      name: "이대로 이어서 할게요",
    });
    await expect(continued).toHaveCount(kind === "UNCONFIRMED" ? 1 : 0);
    expect(closes).toEqual([{ outcome: kind === "STOP" ? "STOP" : "DONE" }]);
    expect(opens).toBe(1);
    expect(await fake.opens()).toHaveLength(0);
    if (kind === "UNCONFIRMED") {
      await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
      await expect(card).toContainText(old);
      await expect(card).not.toContainText(
        "다른 카드에서 화면을 직접 쓰는 중이에요",
      );
      expect(closes).toEqual([{ outcome: "DONE" }, { outcome: "DONE" }]);
      expect(opens).toBe(1);
      await card.getByRole("button", { name: "화면 열기" }).click();
      const screen = page.getByTestId("login-card-screen");
      await expect(screen).toBeVisible();
      await expect.poll(fake.opens).toHaveLength(1);
      await screen.getByRole("button", { name: "그만할래요" }).click();
      await expect(screen).toHaveCount(0);
      await expect(continued).toBeVisible();
      await expect(card).toContainText(old);
      expect(opens).toBe(2);
      expect(closes).toEqual([{ outcome: "DONE" }, { outcome: "DONE" }]);
    }
  });
}

test("대화 끝의 제안이 챙기는 할 일로 바뀌어도 전달 여부를 확인할 방향과 대화 링크가 남는다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const direction = "메일 대신 문자로 답해 줘";
  let status: "PROPOSED" | "OPEN" = "PROPOSED";

  await page.route(
    `**/api/chat/conversations/${roomId}/follow-ups`,
    (route: Route) =>
      route.fulfill({
        json: [
          {
            followUp: {
              ...followUp(status),
              startText: "우유가 있는 가게를 찾아 줘",
              proposal: {
                source: "메일",
                reason: "우유가 필요해요.",
                offer: "가게를 찾아요.",
              },
              runningConversationId: status === "OPEN" ? roomId : null,
            },
            answerExecutionId: null,
          },
        ],
      }),
  );
  await page.route(
    `**/api/follow-ups/${FOLLOW_UP}/redirect`,
    (route: Route) => {
      status = "OPEN";
      return route.fulfill({
        json: { outcome: "ALREADY_STARTED", conversationId: roomId },
      });
    },
  );

  await page.reload();
  const card = page.getByTestId("follow-up-card");
  await card.getByRole("button", { name: "다르게 하기" }).click();
  await card.getByRole("textbox", { name: "다르게 할 내용" }).fill(direction);
  await card.getByRole("button", { name: "보내기" }).click();

  await expect(card).toHaveAttribute("data-follow-up-status", "OPEN");
  await expect(card.getByRole("alert")).toContainText(
    "적은 글이 전해졌는지 대화에서 확인해 주세요",
  );
  await expect(card.getByRole("alert")).toContainText(direction);
  await expect(
    card.getByRole("link", { name: "대화에서 보기" }),
  ).toHaveAttribute("href", `/chat/${roomId}`);
  await card.getByRole("button", { name: "안내 닫기" }).click();
  await expect(card).toHaveCount(0);
});

test("대화 끝의 제안을 닫은 직후 목록을 읽지 못해도 다시 읽어 그 카드를 지운다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  let dropped = false;
  let failures = 0;

  await page.route(
    `**/api/chat/conversations/${roomId}/follow-ups`,
    (route: Route) => {
      if (dropped && failures === 0) {
        failures += 1;
        return route.fulfill({ status: 503, json: {} });
      }
      return route.fulfill({
        json: dropped
          ? []
          : [{ followUp: followUp("PROPOSED"), answerExecutionId: null }],
      });
    },
  );
  await page.route(`**/api/follow-ups/${FOLLOW_UP}/drop`, (route: Route) => {
    dropped = true;
    return route.fulfill({
      json: { ...followUp("PROPOSED"), status: "REJECTED" },
    });
  });

  await page.reload();
  const card = page.getByTestId("follow-up-card");
  await card.getByRole("button", { name: "하지 않기" }).click();

  await expect.poll(() => failures).toBe(1);
  await expect(card).toHaveCount(0, { timeout: 15_000 });
});
