import { taskCardFixture } from "./task-card-fixture.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import type {
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

/**
 * 아침 브리핑 답의 멈춘 일 줄에 있는 [이어 하기] 가 응답마다 맞게 움직이는지 본다(resume-yesterday 스펙 REQ6, REQ7, REQ8).
 *
 * <p>멈춤 판정과 동시성, 기록 구역은 backend `BriefingResumeTest` 와 `BriefingResumeJudgeTest` 가 본다. 여기서는 서버가 남기는 모양의 브리핑 답을
 * 이력 끝에 더하고 `/api/briefing/resume` 응답을 정해, 화면이 카드로 가거나 대기 줄을 바꾸거나 문구를 보이는지만 본다. 좁은 폭은 360px 로 돈다.
 */

const BRIEFING_ID = 9_000_000_040;
const ACTION_ID = "0f0e0d0c-0b0a-4908-8706-0504030201aa";
const ELSEWHERE = "0190f5b4-0000-7000-8000-00000000c001";
const RESUME_ROUTE = "**/api/briefing/resume";
/** 결과 카드 아래에 긴 글을 두어 대화 맨 아래 카드가 처음에는 화면 밖에 있게 한다 */
const TAIL = Array.from(
  { length: 60 },
  (_, index) => `${index + 1}. 오늘 볼 것 설명 줄`,
).join("\n");
const BRIEFING = [
  "좋은 아침이에요.",
  "",
  '<result title="아침 브리핑">',
  '<item emoji="⏸" note="로그인에서 멈췄어요" resume="r1">두유 주문 이어 하기</item>',
  '<item emoji="📅" note="오후 3시">치과</item>',
  "</result>",
  "",
  TAIL,
].join("\n");
const RESENT =
  '어제 "두유 주문해 줘" 하다 장보기 로그인에서 멈춘 일 이어서 해 줘';

async function narrow(page: Page, testInfo: TestInfo) {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
}

/** 서버가 남기는 모양의 브리핑 답 줄이다 */
const BRIEFING_LINE = {
  id: BRIEFING_ID,
  role: "ASSISTANT",
  content: BRIEFING,
  senderName: null,
  executionId: null,
  status: "SUCCEEDED",
  replacesMessageId: null,
  createdAt: new Date().toISOString(),
  delegations: [],
  deliveredResults: [],
  attachments: [],
  artifacts: [],
  reply: null,
  notice: null,
};

/** 이력 응답 끝에 브리핑 답을 더한다. `before` 는 브리핑 답 앞에 더할 줄이다. 이력이 아닌 응답은 그대로 둔다 */
async function appendBriefing(
  page: Page,
  conversationId: string,
  before: Record<string, unknown>[] = [],
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const body = (await response.json().catch(() => null)) as {
        messages?: Record<string, unknown>[];
      } | null;
      if (!response.ok() || !Array.isArray(body?.messages)) {
        await route.fulfill({ response });
        return;
      }
      await route.fulfill({
        response,
        json: asPage([...body.messages, ...before, BRIEFING_LINE]),
      });
    },
  );
}

/** 기본 대화에 질문 하나와 답 하나를 남기고, 이력 끝에 브리핑 답을 더해 다시 연다. 기본 대화 번호를 돌려준다 */
async function openRoom(
  page: Page,
  testInfo: TestInfo,
  setup?: (roomId: string) => Promise<void>,
  before: Record<string, unknown>[] = [],
) {
  await narrow(page, testInfo);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const roomId = new URL(page.url()).pathname.split("/").at(-1)!;
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("오늘 날씨 어때?");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await appendBriefing(page, roomId, before);
  await setup?.(roomId);
  await page.reload();
  await expect(page.getByTestId("result-card")).toBeVisible();
  return roomId;
}

/** 이어 하기 응답을 정한다. 받은 요청 수를 센다 */
async function routeResume(
  page: Page,
  answer: (roomId: string) => Promise<unknown> | unknown,
  roomId: string,
) {
  const calls = { count: 0, bodies: [] as unknown[] };
  await page.route(RESUME_ROUTE, async (route: Route) => {
    calls.count += 1;
    calls.bodies.push(route.request().postDataJSON());
    await route.fulfill({ json: await answer(roomId) });
  });
  return calls;
}

/** 대기 줄 쓰기 요청 수를 센다. 읽기는 세지 않는다 */
function countPendingWrites(page: Page) {
  const writes = { count: 0 };
  page.on("request", (request) => {
    if (
      request.method() !== "GET" &&
      /\/api\/chat\/conversations\/[^/]+\/pending/.test(request.url())
    )
      writes.count += 1;
  });
  return writes;
}

function resumeButton(page: Page) {
  return page.getByTestId("resume-button");
}

test.afterEach(async ({ page }) => {
  await startNextCondition(page);
});

const ASK_ID = 9_000_000_039;
const HANDOFF_ID = "0190f5b4-0000-7000-8000-0000000000d7";
const askCard = (header: string, first: string, second: string) =>
  [
    "<ask>",
    `<question header="${header}">${header}은 무엇으로 할까?</question>`,
    `<option>${first}</option>`,
    `<option>${second}</option>`,
    "</ask>",
  ].join("\n");
/**
 * 선택 카드 둘이 긴 글을 사이에 두고 떨어진 답이다. 두 번째 카드 뒤에도 긴 글을 두어, 답 가운데로만 옮기거나 브리핑 답에 머물면 두 카드가 모두
 * 화면 밖이다
 */
const ASK_LINE = {
  ...BRIEFING_LINE,
  id: ASK_ID,
  content: [
    askCard("우유", "흰 우유", "두유"),
    "",
    TAIL,
    "",
    askCard("배송", "오늘", "내일"),
    "",
    TAIL,
    "",
    TAIL,
  ].join("\n"),
};

const QUESTION_ID = 9_000_601;
/** 첫 답과 브리핑 답 사이에 두는 긴 답이다. 첫 답 아래 일 카드가 처음에는 화면 밖에 있게 한다 */
const FILLER_LINE = {
  ...BRIEFING_LINE,
  id: 9_000_000_038,
  content: [TAIL, "", TAIL].join("\n"),
};
const LEDGER = { code: "ledger", name: "가계부 담당", icon: null, color: null };

/** 서버 `WorkAskView` 모양의 열린 질문 하나가 든 일 카드다 */
function questionCard(answerExecutionId: number) {
  const open: NonNullable<TaskCard["asks"]>[number] = {
    askId: QUESTION_ID,
    agent: LEDGER,
    questions: [
      {
        header: "결제 카드",
        text: "가계부에 어느 카드 결제를 넣을까요?",
        why: "결제 카드가 둘이에요",
        multiple: false,
        options: [
          {
            label: "국민카드",
            emoji: null,
            description: null,
            recommended: false,
          },
          {
            label: "신한카드",
            emoji: null,
            description: null,
            recommended: true,
          },
        ],
        reason: null,
      },
    ],
    state: "OPEN",
    closedReason: null,
    answers: null,
    askedAt: new Date().toISOString(),
  };
  const subtask: TaskCard["subtasks"][number] = {
    subtaskId: 1,
    offerIds: [],
    lastStepAt: null,
    name: "가계부에 넣기",
    agent: LEDGER,
    state: "NEEDS_ACTION",
    progress: null,
    handoffIds: [],
    approvalIds: [],
    asks: [open],
    report: null,
    stepCount: 0,
  };
  return taskCardFixture({
    workId: 88,
    answerExecutionId,
    state: "NEEDS_ACTION",
    agent: LEDGER,
    startedAt: new Date().toISOString(),
    workTitle: "이번 달 가계부 정리",
    subtasks: [subtask],
    asks: [open],
  });
}

test("이어 하기는 살아 있는 질문이나 로그인 카드의 자리로 간다 @both", async ({
  page,
}, testInfo) => {
  await test.step("살아 있는 선택 카드면 그 카드가 든 답의 답하지 않은 첫 카드로 간다", async () => {
    const roomId = await openRoom(page, testInfo, undefined, [ASK_LINE]);
    await routeResume(
      page,
      (id) => ({
        outcome: "LIVE",
        conversationId: id,
        defaultChat: true,
        target: { kind: "ask", id: null, messageId: ASK_ID, askIndex: 1 },
      }),
      roomId,
    );
    const row = page.locator(`[data-message-id="${ASK_ID}"]`);
    const second = row.locator('[data-testid="ask-card"][data-ask-index="1"]');
    await expect(second).toBeAttached();
    await resumeButton(page).scrollIntoViewIfNeeded();
    await expect(second).not.toBeInViewport();

    await resumeButton(page).click();

    await expect(second).toBeInViewport();
    await expect(
      row.locator('[data-testid="ask-card"][data-ask-index="0"]'),
    ).not.toBeInViewport();
  });

  await test.step("살아 있는 로그인 넘기기면 그 로그인 카드로 스크롤한다", async () => {
    await startNextCondition(page);
    const roomId = await openRoom(page, testInfo, async (id) => {
      await page.route(
        `**/api/chat/conversations/${id}/handoffs`,
        (route: Route) =>
          route.fulfill({
            json: [
              {
                handoffId: HANDOFF_ID,
                connectorId: "naver-shopping",
                connectorTitle: "장보기",
                need: "LOGIN",
                tab: "tab1",
                createdAt: new Date().toISOString(),
                finalAmountKrw: null,
                expectedTotalKrw: null,
              },
            ],
          }),
      );
    });
    await routeResume(
      page,
      (id) => ({
        outcome: "LIVE",
        conversationId: id,
        defaultChat: true,
        target: {
          kind: "handoff",
          id: HANDOFF_ID,
          messageId: null,
          askIndex: null,
        },
      }),
      roomId,
    );
    const card = page.locator(
      `[data-testid="login-card"][data-handoff-card="${HANDOFF_ID}"]`,
    );
    await expect(card).toBeAttached();
    await resumeButton(page).scrollIntoViewIfNeeded();
    await expect(card).not.toBeInViewport();

    await resumeButton(page).click();

    await expect(card).toBeInViewport();
  });

  await test.step("맡은 에이전트의 살아 있는 질문이면 그 질문 카드로 스크롤한다", async () => {
    await startNextCondition(page);
    const roomId = await openRoom(
      page,
      testInfo,
      async (id) => {
        const { messages } = (await (
          await page.request.get(`/api/chat/conversations/${id}/messages/page`)
        ).json()) as {
          messages: { role: string; executionId: number | null }[];
        };
        const executionId = messages.find(
          (message) => message.role === "ASSISTANT",
        )?.executionId;
        expect(executionId).toBeTruthy();
        await page.route(
          `**/api/chat/conversations/${id}/tasks`,
          (route: Route) =>
            route.fulfill({
              json: {
                cards: [questionCard(executionId as number)],
                recheckAt: null,
                elsewhere: [],
              },
            }),
        );
      },
      [FILLER_LINE],
    );
    await routeResume(
      page,
      (id) => ({
        outcome: "LIVE",
        conversationId: id,
        defaultChat: true,
        target: {
          kind: "question",
          id: String(QUESTION_ID),
          messageId: null,
          askIndex: null,
        },
      }),
      roomId,
    );
    const question = page.locator(
      `[data-testid="delegated-ask"][data-ask-id="${QUESTION_ID}"]`,
    );
    await expect(question).toBeAttached();
    await resumeButton(page).scrollIntoViewIfNeeded();
    await expect(question).not.toBeInViewport();

    await resumeButton(page).click();

    await expect(question).toBeInViewport();
  });
});

test("다시 시켰으면 정해 둔 글이 내 말풍선으로 보이고 비서의 답이 시작된다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const calls = await routeResume(
    page,
    async (id) => {
      const queued = await page.request.post(
        `/api/chat/conversations/${id}/pending`,
        {
          data: { text: RESENT, steer: false },
        },
      );
      expect(
        queued.ok(),
        `대기 줄에 넣지 못했다: ${queued.status()}`,
      ).toBeTruthy();
      return { outcome: "RESUMED", queue: await queued.json() };
    },
    roomId,
  );

  await resumeButton(page).click();

  await expect(page.getByText(RESENT, { exact: true })).toHaveCount(1);
  await expect(page.getByTestId("assistant-message")).toHaveCount(3);
  expect(calls.bodies).toEqual([{ messageId: BRIEFING_ID, itemId: "r1" }]);
  await expect(page.getByTestId("resume-notice")).toHaveCount(0);
});

test("빠르게 두 번 누르면 이어 하기 요청은 한 번이고 내 말풍선은 하나다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  let release: () => void = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  const calls = await routeResume(
    page,
    async (id) => {
      await held;
      const queued = await page.request.post(
        `/api/chat/conversations/${id}/pending`,
        {
          data: { text: RESENT, steer: false },
        },
      );
      return { outcome: "RESUMED", queue: await queued.json() };
    },
    roomId,
  );

  await resumeButton(page).dblclick();
  await expect(resumeButton(page)).toBeDisabled();
  release();

  await expect(page.getByTestId("assistant-message")).toHaveCount(3);
  await expect(page.getByText(RESENT, { exact: true })).toHaveCount(1);
  expect(calls.count).toBe(1);
});

test("이어 하기 단추는 멈춘 일에만 있고 살아 있는 승인으로 가며 이어 갈 수 없으면 알린다 @both", async ({
  page,
}, testInfo) => {
  await test.step("멈춘 일 줄에만 44px 이상의 [이어 하기] 단추가 있고 보통 줄에는 없다", async () => {
    await openRoom(page, testInfo);

    const items = page.getByTestId("result-item");
    await expect(items).toHaveCount(2);
    await expect(items.nth(0).getByTestId("resume-button")).toHaveText(
      "이어 하기",
    );
    await expect(items.nth(1).getByTestId("resume-button")).toHaveCount(0);
    const box = await resumeButton(page).boundingBox();
    expect(box?.height ?? 0).toBeGreaterThanOrEqual(44);
    // 좁은 폭에서도 카드가 가로로 넘치지 않는다
    const overflow = await page
      .getByTestId("result-card")
      .evaluate((card) => card.scrollWidth - card.clientWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });

  await test.step("살아 있는 승인이면 그 승인 카드로 스크롤하고 승인 결정 요청은 내지 않는다", async () => {
    await startNextCondition(page);
    const decisions: string[] = [];
    page.on("request", (request) => {
      if (/\/api\/connector-actions\//.test(request.url()))
        decisions.push(request.url());
    });
    const roomId = await openRoom(page, testInfo, async (id) => {
      await page.route(
        `**/api/chat/conversations/${id}/connector-actions`,
        (route: Route) =>
          route.fulfill({
            json: [
              {
                actionId: ACTION_ID,
                connectorId: "demo-notes",
                toolName: "write_note",
                title: "메모 쓰기",
                risk: "WRITE",
                status: "PENDING",
                argsJson: JSON.stringify({ title: "장보기" }),
                resultText: null,
                errorCode: null,
                createdAt: new Date().toISOString(),
                expiresAt: new Date(Date.now() + 3_600_000).toISOString(),
                grantAllowed: true,
                hiddenArgs: false,
              },
            ],
          }),
      );
    });
    await routeResume(
      page,
      (id) => ({
        outcome: "LIVE",
        conversationId: id,
        defaultChat: true,
        target: {
          kind: "approval",
          id: ACTION_ID,
          messageId: null,
          askIndex: null,
        },
      }),
      roomId,
    );
    const approval = page.locator(`[data-approval-open="${ACTION_ID}"]`);
    await expect(approval).toBeAttached();
    await resumeButton(page).scrollIntoViewIfNeeded();
    await expect(approval).not.toBeInViewport();

    await resumeButton(page).click();

    await expect(approval).toBeInViewport();
    await expect(
      approval.getByRole("button", { name: "승인" }).first(),
    ).toBeEnabled();
    expect(decisions).toEqual([]);
  });

  await test.step("다른 대화의 승인이면 다른 대화에서 기다리는 것의 그 대화 줄로 간다", async () => {
    await startNextCondition(page);
    const roomId = await openRoom(page, testInfo, async (id) => {
      await page.route(
        `**/api/chat/conversations/${id}/tasks`,
        (route: Route) =>
          route.fulfill({
            json: {
              cards: [],
              recheckAt: null,
              elsewhere: [
                {
                  conversationId: ELSEWHERE,
                  title: "주문 살펴보기",
                  approvals: 1,
                  handoffs: 0,
                },
              ],
            },
          }),
      );
    });
    await routeResume(
      page,
      () => ({
        outcome: "LIVE",
        conversationId: ELSEWHERE,
        defaultChat: false,
        target: {
          kind: "approval",
          id: ACTION_ID,
          messageId: null,
          askIndex: null,
        },
      }),
      roomId,
    );
    const line = page.locator(
      `[data-testid="elsewhere-conversation"][data-conversation-id="${ELSEWHERE}"]`,
    );
    await expect(line).toBeAttached();
    await resumeButton(page).scrollIntoViewIfNeeded();
    await expect(line).not.toBeInViewport();

    await resumeButton(page).click();

    await expect(line).toBeInViewport();
  });

  for (const [outcome, notice] of [
    ["ALREADY_RUNNING", "이미 이어 가고 있어요"],
    ["STOPPED", "그만둔 일이에요"],
  ] as const) {
    await test.step(`${outcome} 이면 그 줄 아래 "${notice}" 가 보이고 대기 줄에 아무것도 넣지 않는다`, async () => {
      if (testInfo.project.name !== "desktop") return;
      await startNextCondition(page);
      const roomId = await openRoom(page, testInfo);
      const writes = countPendingWrites(page);
      await routeResume(page, () => ({ outcome }), roomId);

      await resumeButton(page).click();

      const item = page.getByTestId("result-item").first();
      await expect(item.getByTestId("resume-notice")).toHaveText(notice);
      await expect(resumeButton(page)).toBeDisabled();
      expect(writes.count).toBe(0);
    });
  }

  await test.step("기본 대화를 쓸 수 없으면 같은 답에도 단추가 없다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    // 기본 대화 밖의 대화 주소는 기본 대화로 옮겨 가므로, 단추를 줄지 정하는 다른 조건인 읽기 전용을 대화 정보 응답으로 만든다.
    await openRoom(page, testInfo, async (id) => {
      await page.route(
        `**/api/chat/conversations/${id}`,
        async (route: Route) => {
          const response = await route.fetch();
          const info = (await response.json()) as Record<string, unknown>;
          await route.fulfill({ response, json: { ...info, writable: false } });
        },
      );
    });

    await expect(page.getByTestId("result-item")).toHaveCount(2);
    await expect(resumeButton(page)).toHaveCount(0);
  });
});
