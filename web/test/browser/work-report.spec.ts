import { expect, test } from "./fixtures.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

/**
 * 하위 작업이 하나인 일 카드의 결과 보기를 본다(docs/features/agent/multi-task-card/spec.md 의 REQ11, REQ12). 카드 목록, 승인, 작업 과정
 * API 는 대역하고 대화와 답은 실제로 저장한다. 휴대폰 폭은 스펙대로 360px 로 줄여 본다.
 */

const CAREER = { code: "career", name: "커리어", icon: null, color: null };
const ACTION_ID = "0f0e0d0c-0b0a-4908-8706-0504030201cc";

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

/** 새 대화를 만들어 질문 하나와 답 하나를 저장하고 대화 번호와 답의 실행 번호를 돌려준다. */
async function createConversation(page: Page, text: string) {
  const created = await page.request.post("/api/chat", {
    data: { text, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const conversationId = ((await created.json()) as { conversationId: string })
    .conversationId;
  const { messages } = (await (
    await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    )
  ).json()) as { messages: { role: string; executionId: number | null }[] };
  const executionId = messages.find(
    (message) => message.role === "ASSISTANT",
  )?.executionId;
  expect(executionId).toBeTruthy();
  return { conversationId, executionId: executionId as number };
}

type Line = TaskCard["subtasks"][number];

/** 스펙 REQ11 의 LinkedIn 예시 보고다. 연락처 이메일 칸은 가린 칸이다. */
const LINKEDIN = {
  kind: "profile",
  steps: false,
  basis: "기준 원고",
  summary:
    "헤드라인을 원고대로 바꿨어요. 소개는 저장 직전에서 멈췄고, NHN 경력은 아직이에요",
  fields: [
    {
      name: "헤드라인",
      before: "백엔드 개발자",
      after: "8년차 자바 백엔드 개발자",
      state: "applied",
      waitLabel: null,
      sensitive: false,
      stage: null,
    },
    {
      name: "소개",
      before: null,
      after: null,
      state: "waiting",
      waitLabel: "저장 기다림",
      sensitive: false,
      stage: null,
    },
    {
      name: "NHN 경력",
      before: null,
      after: null,
      state: "not_yet",
      waitLabel: null,
      sensitive: false,
      stage: null,
    },
  ],
  nextAction: {
    label: "소개 저장하러 가기",
    url: "https://www.linkedin.example/in/me/edit/about",
  },
  view: { site: "LinkedIn", url: "https://www.linkedin.example/in/me" },
} satisfies NonNullable<Line["report"]>;

/** 하위 작업이 하나인 일 카드다. 그 줄의 상태와 보고, 승인을 준다. */
function singleWork(
  answerExecutionId: number,
  state: TaskCard["state"],
  lineState: Line["state"],
  report: Line["report"],
  extra: Partial<TaskCard> = {},
) {
  const approvalIds = extra.approvalIds ?? [];
  return taskCardFixture({
    workId: 77,
    answerExecutionId,
    state,
    agent: CAREER,
    startedAt: "2026-12-06T00:00:00Z",
    approvalIds,
    subtasks: [
      {
        subtaskId: 501,
        offerIds: [],
        asks: [],
        lastStepAt: null,
        name: "LinkedIn 프로필 갱신",
        agent: CAREER,
        state: lineState,
        progress: null,
        handoffIds: [],
        approvalIds,
        report,
        stepCount: 12,
      },
    ],
    ...extra,
  });
}

async function routeTasks(
  page: Page,
  conversationId: string,
  cards: () => unknown[],
  recheckAt: () => string | null = () => null,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) =>
      route.fulfill({ json: { cards: cards(), recheckAt: recheckAt() } }),
  );
}

test("실패한 한 줄 작업은 결과 답이 있는 경우에만 결과 보기와 다시 맡기기를 함께 보인다 @both", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `실패한 일 결과 ${Date.now()}`,
  );
  let cards = [singleWork(executionId, "FAILED", "FAILED", null)];
  await routeTasks(page, conversationId, () => cards);
  await page.goto(`/chat/${conversationId}`);
  const inline = page.getByTestId("task-card");
  const result = inline.getByRole("button", { name: "결과 보기" });
  await expect(
    inline.getByRole("button", { name: "다시 맡기기" }),
  ).toBeVisible();
  await expect(result).toHaveCount(0);

  cards = [
    singleWork(executionId, "FAILED", "FAILED", null, {
      resultExecutionId: executionId,
    }),
  ];
  await page.reload();
  await expect(
    inline.getByRole("button", { name: "다시 맡기기" }),
  ).toBeVisible();
  await expect(result).toBeVisible();
  await result.click();
  await expect(page.getByTestId("assistant-message").last()).toBeInViewport();
});

test("끝난 일 카드는 보고로 머리, 맨 앞, 바뀐 칸, 두 단추를 보이고 작업 과정을 펼치면 목적과 읽은 사이트, 걸린 시간이 비서가 한 일과 같은 줄로 보인다", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `LinkedIn 갱신 ${Date.now()}`,
  );
  const report: NonNullable<Line["report"]> = {
    ...LINKEDIN,
    fields: [
      ...LINKEDIN.fields,
      {
        name: "연락처 이메일",
        before: null,
        after: null,
        state: "applied",
        waitLabel: null,
        sensitive: true,
        stage: null,
      },
    ],
  };
  await routeTasks(page, conversationId, () => [
    singleWork(executionId, "SUCCEEDED", "SUCCEEDED", report, {
      partial: true,
      resultExecutionId: executionId,
    }),
  ]);
  const steps: string[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/*/subtasks/*/steps`,
    (route: Route) => {
      steps.push(new URL(route.request().url()).pathname);
      return route.fulfill({
        json: {
          steps: [
            {
              toolName: "browser_page_click",
              connector: null,
              purpose: "소개 수정 창 열기",
              detail: "linkedin.com",
              durationMs: 2_000,
              failed: false,
              blocked: false,
            },
            {
              toolName: "browser_page_read",
              connector: null,
              purpose: null,
              detail: null,
              durationMs: null,
              failed: true,
              blocked: false,
            },
            ...["제주 날씨", "제주 맛집"].map((detail) => ({
              toolName: "web_search",
              connector: null,
              purpose: null,
              detail,
              durationMs: 1_000,
              failed: false,
              blocked: false,
            })),
          ],
          truncated: false,
        },
      });
    },
  );
  await page.goto(`/chat/${conversationId}`);

  const card = page.getByTestId("task-card");
  await expect(card.getByTestId("task-card-name")).toHaveText(
    "커리어에게 맡긴 일",
  );
  await expect(card.getByTestId("task-card-state")).toHaveText("일부 끝남");
  await expect(card.getByRole("button", { name: "결과 보기" })).toBeVisible();
  await expect(card.getByTestId("work-report-title")).toHaveText(
    "LinkedIn 프로필 갱신",
  );
  await expect(card.getByTestId("work-kind-icon")).toHaveAttribute(
    "data-kind",
    "profile",
  );
  await expect(card.getByTestId("work-report-basis")).toHaveText("기준 원고");
  await expect(card.getByTestId("work-report-summary")).toHaveText(
    LINKEDIN.summary,
  );
  await expect(card.getByTestId("work-report-field-name")).toHaveText([
    "헤드라인",
    "소개",
    "NHN 경력",
    "연락처 이메일",
  ]);
  await expect(card.getByTestId("work-report-field-pill")).toHaveText([
    "반영함",
    "저장 기다림",
    "아직",
    "반영함",
  ]);
  const headline = card.getByTestId("work-report-field").first();
  await expect(headline.locator("del")).toHaveText("백엔드 개발자");
  await expect(headline.getByTestId("work-report-field-after")).toHaveText(
    "8년차 자바 백엔드 개발자",
  );
  // 가린 칸은 전과 후 없이 이름과 알약만 보인다(DECISION44).
  const email = card.getByTestId("work-report-field").last();
  await expect(email.getByTestId("work-report-field-before")).toHaveCount(0);
  await expect(email.getByTestId("work-report-field-after")).toHaveCount(0);

  const save = card.getByRole("link", { name: "소개 저장하러 가기" });
  await expect(save).toHaveAttribute("href", LINKEDIN.nextAction.url);
  await expect(save).toHaveAttribute("target", "_blank");
  await expect(save).toHaveAttribute("rel", "noopener noreferrer");
  await expect(
    card.getByRole("link", { name: "LinkedIn에서 보기" }),
  ).toHaveAttribute("href", LINKEDIN.view.url);
  await page.screenshot({
    path: testInfo.outputPath("work-report-partial.png"),
    fullPage: true,
  });

  const toggle = card.getByRole("button", {
    name: "작업 과정 보기(조작 12번)",
  });
  await toggle.click();
  const list = card.getByTestId("work-steps-list");
  const rows = list.getByTestId("activity-item");
  await expect(rows).toHaveCount(2);
  await expect(rows.first().getByTestId("activity-label")).toHaveText(
    "소개 수정 창 열기",
  );
  await expect(rows.first().getByTestId("activity-detail")).toHaveText(
    "linkedin.com",
  );
  await expect(rows.first()).toContainText("2초");
  // 목적을 적지 않은 줄은 지금 도구 문구로 보인다.
  await expect(rows.last()).not.toContainText("browser_page_read");
  await expect(rows.last()).toHaveAttribute("data-state", "failed");
  await expect(rows.last()).toContainText("실패");
  // 이어진 같은 일은 묶이고, 묶음을 펼치면 검색어가 보인다.
  const group = list.getByTestId("activity-group-toggle");
  await expect(group).toHaveText("2곳을 검색했어요");
  await group.click();
  await expect(rows).toHaveCount(4);
  await expect(rows.last().getByTestId("activity-detail")).toHaveText(
    "제주 맛집",
  );
  // 접었다 펼쳐도 다시 읽지 않는다.
  await toggle.click();
  await toggle.click();
  await expect(rows).toHaveCount(4);
  expect(steps).toEqual([
    `/api/chat/conversations/${conversationId}/works/77/subtasks/501/steps`,
  ]);
});

test("로그인을 기다리던 일 카드가 이어서 돌면 로그인 대기 보고가 사라지고, 새 보고가 오면 칸 셈 없이 그 보고가 보인다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `CGV 예매 ${Date.now()}`,
  );
  const field = LINKEDIN.fields[2];
  const waiting: NonNullable<Line["report"]> = {
    kind: null,
    steps: false,
    basis: null,
    summary: "CGV 로그인: 로그인 대기",
    fields: [
      {
        ...field,
        name: "CGV 로그인",
        state: "waiting",
        waitLabel: "로그인 대기",
      },
      { ...field, name: "좌석 고르기" },
      { ...field, name: "예매" },
    ],
    nextAction: null,
    view: null,
  };
  let cards: unknown[] = [
    singleWork(executionId, "NEEDS_ACTION", "NEEDS_ACTION", waiting),
  ];
  // 답마다 곧 다시 읽으라고 해 새로 고치지 않고 상태가 바뀌는 것을 본다.
  await routeTasks(
    page,
    conversationId,
    () => cards,
    () => new Date().toISOString(),
  );
  await page.goto(`/chat/${conversationId}`);

  const card = page.getByTestId("task-card");
  await expect(card.getByTestId("task-card-state")).toHaveText("확인 필요");
  await expect(card.getByTestId("work-report-summary")).toHaveText(
    "CGV 로그인: 로그인 대기",
  );
  await expect(card.getByTestId("work-report-field")).toHaveCount(3);
  await expect(card.getByTestId("work-report-basis")).toHaveCount(0);
  await card.screenshot({ path: testInfo.outputPath("login-waiting.png") });

  // 이어서 도는 줄은 서버가 멈추기 전의 보고를 주지 않는다.
  cards = [singleWork(executionId, "RUNNING", "RUNNING", null)];
  await expect(card.getByTestId("task-card-state")).toHaveText("진행 중");
  await expect(card).not.toContainText("로그인 대기");
  await expect(card.getByTestId("work-report")).toHaveCount(0);
  await card.screenshot({ path: testInfo.outputPath("login-resumed.png") });

  cards = [
    singleWork(executionId, "RUNNING", "RUNNING", {
      ...waiting,
      summary: "로그인을 마치고 좌석을 고르고 있어요",
      fields: [
        { ...waiting.fields[0], state: "applied", waitLabel: null },
        ...waiting.fields.slice(1),
      ],
    }),
  ];
  await expect(card.getByTestId("work-report-summary")).toHaveText(
    "로그인을 마치고 좌석을 고르고 있어요",
  );
  await expect(card.getByTestId("work-report-field-pill")).toHaveText([
    "반영함",
    "아직",
    "아직",
  ]);
  await expect(card.getByTestId("work-report-basis")).toHaveCount(0);
  await card.screenshot({ path: testInfo.outputPath("login-reported.png") });
});

test("이어 가서 도는 일 카드에서 작업 과정을 펼친 채 조작 수가 늘면 접지 않고 새로 읽어 셈과 목록을 맞춘다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `이어 가는 일 ${Date.now()}`,
  );
  let stepCount = 1;
  // 답마다 곧 다시 읽으라고 해 조작 수가 바뀌는 것을 본다.
  await routeTasks(
    page,
    conversationId,
    () => {
      const card = singleWork(executionId, "RUNNING", "RUNNING", LINKEDIN);
      card.subtasks[0].stepCount = stepCount;
      return [card];
    },
    () => new Date().toISOString(),
  );
  const purposes = ["소개 수정 창 열기", "소개 글 넣기"];
  let calls = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/*/subtasks/*/steps`,
    (route: Route) => {
      calls += 1;
      return route.fulfill({
        json: {
          steps: purposes.slice(0, stepCount).map((purpose) => ({
            toolName: "browser_page_click",
            connector: null,
            purpose,
            detail: null,
            failed: false,
            blocked: false,
          })),
          truncated: false,
        },
      });
    },
  );
  await page.goto(`/chat/${conversationId}`);

  const card = page.getByTestId("task-card");
  await card.getByRole("button", { name: "작업 과정 보기(조작 1번)" }).click();
  const labels = card
    .getByTestId("work-steps-list")
    .getByTestId("activity-label");
  await expect(labels).toHaveText(["소개 수정 창 열기"]);

  stepCount = 2;
  const toggle = card.getByRole("button", { name: "작업 과정 보기(조작 2번)" });
  await expect(toggle).toHaveAttribute("aria-expanded", "true");
  await expect(labels).toHaveText(["소개 수정 창 열기", "소개 글 넣기"]);
  expect(calls).toBe(2);
});

test("일 카드의 보고는 승인을 기다리거나 도는 중이거나 한 줄뿐일 때 저마다 맞게 보인다 @both", async ({
  page,
}, testInfo) => {
  await test.step("승인을 기다리는 일 카드는 그때까지의 보고 아래에 승인 카드가 있고 행동 단추가 없다", async () => {
    const { conversationId, executionId } = await createConversation(
      page,
      `소개 저장 승인 ${Date.now()}`,
    );
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) =>
        route.fulfill({
          json: [
            {
              actionId: ACTION_ID,
              connectorId: "demo-notes",
              toolName: "write_note",
              title: "소개 저장",
              risk: "WRITE",
              status: "PENDING",
              argsJson: JSON.stringify({ title: "소개" }),
              resultText: null,
              errorCode: null,
              createdAt: "2026-12-06T00:00:00Z",
              expiresAt: "2026-12-07T00:00:00Z",
              grantAllowed: true,
              hiddenArgs: false,
            },
          ],
        }),
    );
    await routeTasks(page, conversationId, () => [
      singleWork(executionId, "NEEDS_ACTION", "NEEDS_ACTION", LINKEDIN, {
        approvalIds: [ACTION_ID],
      }),
    ]);
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("task-card");
    await expect(card.getByTestId("task-card-state")).toHaveText("확인 필요");
    // 확인 필요인 카드는 지난 시간 대신 상태 글만 보인다(DECISION56).
    await expect(card.getByTestId("task-card-elapsed")).toHaveCount(0);
    await expect(card.getByTestId("work-report-field")).toHaveCount(3);
    await expect(card.getByTestId("work-report-links")).toHaveCount(0);
    const approval = card.getByTestId("approval-card");
    await expect(approval).toHaveCount(1);
    const fields = await card.getByTestId("work-report-fields").boundingBox();
    const approvalBox = await approval.boundingBox();
    expect(fields && approvalBox && approvalBox.y > fields.y).toBeTruthy();
  });

  await test.step("진행 중 일 카드는 머리에 맡긴 뒤 지난 시간을 보이고, 보고가 없는 끝난 일은 지금처럼 한 줄로 접힌다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(
      page,
      `진행 중 일 ${Date.now()}`,
    );
    const startedAt = new Date(Date.now() - 3 * 60_000 - 5_000).toISOString();
    let cards: unknown[] = [
      singleWork(executionId, "RUNNING", "RUNNING", LINKEDIN, { startedAt }),
    ];
    await routeTasks(page, conversationId, () => cards);
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("task-card");
    await expect(card.getByTestId("task-card-state")).toHaveText("진행 중");
    await expect(card.getByTestId("task-card-elapsed")).toHaveText("3분째");
    // 도는 실행이 새로 남긴 보고의 칸은 보이고 단추는 없다(DECISION54).
    await expect(card.getByTestId("work-report-field")).toHaveCount(3);
    await expect(card.getByTestId("work-report-links")).toHaveCount(0);

    cards = [
      singleWork(executionId, "SUCCEEDED", "SUCCEEDED", null, {
        resultExecutionId: executionId,
      }),
    ];
    await page.reload();
    await expect(card.getByTestId("task-card-state")).toHaveText("끝났어요");
    await expect(card.getByTestId("work-report")).toHaveCount(0);
    await expect(card.getByRole("button", { name: "결과 보기" })).toBeVisible();
    await expect(card).toHaveClass(/px-3 py-2/);
  });

  await test.step("칸 없이 결과 한 줄만 보고한 일은 부제와 칸 목록 없이 맨 앞을 보이고, 그만둔 카드는 접힌 채 펼치면 보고 칸이 단추 없이 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(
      page,
      `찾아보기 일 ${Date.now()}`,
    );
    const research: NonNullable<Line["report"]> = {
      kind: "research",
      steps: false,
      basis: null,
      summary: "봄 제철 과일 세 가지를 찾았어요",
      fields: [],
      nextAction: null,
      view: null,
    };
    let cards: unknown[] = [
      singleWork(executionId, "SUCCEEDED", "SUCCEEDED", research, {
        resultExecutionId: executionId,
      }),
    ];
    await routeTasks(page, conversationId, () => cards);
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("task-card");
    await expect(card.getByTestId("task-card-state")).toHaveText("끝났어요");
    await expect(card.getByTestId("work-kind-icon")).toHaveAttribute(
      "data-kind",
      "research",
    );
    await expect(card.getByTestId("work-report-summary")).toHaveText(
      "봄 제철 과일 세 가지를 찾았어요",
    );
    await expect(card.getByTestId("work-report-basis")).toHaveCount(0);
    await expect(card.getByTestId("work-report-fields")).toHaveCount(0);
    // 끝나도 접지 않는다(DECISION52).
    await expect(card).not.toHaveClass(/px-3 py-2/);

    cards = [singleWork(executionId, "STOPPED", "STOPPED", LINKEDIN)];
    await page.reload();
    await expect(card.getByTestId("task-card-state")).toHaveText("그만뒀어요");
    // 접힌 동안에도 보고를 그려 두어 미끄러지듯 접히고 펼쳐진다(work-in-view design "접힘 움직임"). 접힌 보고는 보이지 않는다.
    await expect(card.getByTestId("work-report-fold")).toHaveAttribute(
      "data-open",
      "false",
    );
    await expect(card.getByTestId("work-report")).toBeHidden();
    await card.getByRole("button", { name: "바뀐 내용 보기" }).click();
    await expect(card.getByTestId("work-report-fold")).toHaveAttribute(
      "data-open",
      "true",
    );
    await expect(card.getByTestId("work-report-field")).toHaveCount(3);
    await expect(card.getByTestId("work-report-links")).toHaveCount(0);
  });
});
