import { expect, test } from "./fixtures.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import { progressLine } from "./helpers.ts";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 구매를 맡긴 일 카드 한 장의 단계 보기를 본다(docs/features/connectors/purchase-flow/design.md 의 「PR7 카드 한 장(웹)」, 검증 전략의
 * REQ13 부터 REQ15, docs/features/agent/multi-task-card/design.md 의 「플러그인 카드 기다림과 단계 보기(2026-12-07)」). 카드 목록, 상품
 * 카드 목록, 고르기와 그만두기는 대역하고 대화와 답은 실제로 저장한다. 상품 이름과 금액은 합성이다. 휴대폰 폭은 360px 로 줄여 본다.
 */

const SHOPPING = { code: "shopping", name: "쇼핑", icon: null, color: null };
const OFFER_ID = "1a2b3c4d-0000-4000-8000-0000000000c1";
const OLD_OFFER_ID = "1a2b3c4d-0000-4000-8000-0000000000c0";
const FAR = "2099-01-01T00:00:00Z";
const PAST = "2026-01-01T00:00:00Z";

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

type Line = TaskCard["subtasks"][number];

type StepState = "applied" | "not_yet" | "waiting";

/** 네이버 쇼핑 playbook 의 단계 여섯이다. 앞 단계부터 차례로 상태를 준다 */
function sixSteps(states: StepState[], after: Record<number, string> = {}) {
  return (
    [
      ["상품 찾기와 판매처 비교", "find"],
      ["옵션과 수량, 판매처 고르기", "pick"],
      ["주문서 준비", "checkout"],
      ["배송지와 결제 수단 확인", "review"],
      ["최종 결제 승인", "approve"],
      ["결제와 주문 확인", "result"],
    ] as const
  ).map(([name, stage], index) => ({
    name,
    before: index === 0 ? "지난 구매 18,000원" : null,
    after: after[index] ?? null,
    state: states[index],
    waitLabel: null,
    sensitive: false,
    stage,
  }));
}

function report(
  states: StepState[],
  after: Record<number, string> = {},
): NonNullable<Line["report"]> {
  return {
    kind: "shopping",
    basis: null,
    summary: null,
    fields: sixSteps(states, after),
    nextAction: null,
    view: null,
    steps: true,
  };
}

/** 하위 작업이 하나인 일 카드다. 그 줄의 상태와 보고, 고르기 카드 번호를 준다 */
function work(
  answerExecutionId: number,
  state: TaskCard["state"],
  lineState: Line["state"],
  lineReport: Line["report"],
  offerIds: string[],
  progress: Line["progress"] = null,
  handoffIds: string[] = [],
) {
  return taskCardFixture({
    workId: 91,
    answerExecutionId,
    state,
    agent: SHOPPING,
    startedAt: "2026-12-08T00:00:00Z",
    // 서버는 줄의 넘기기 번호를 카드에도 모아 준다. 카드에 묶인 넘기기는 답 아래에 따로 그리지 않는다.
    handoffIds,
    title: "두유 주문",
    subtasks: [
      {
        subtaskId: 601,
        asks: [],
        lastStepAt: null,
        name: "두유 주문",
        agent: SHOPPING,
        state: lineState,
        progress,
        handoffIds,
        approvalIds: [],
        offerIds,
        report: lineReport,
        stepCount: 9,
      },
    ],
  });
}

function offer(
  rootExecutionId: number,
  overrides: Record<string, unknown> = {},
) {
  return {
    offerId: OFFER_ID,
    status: "OPEN",
    expiresAt: FAR,
    rootExecutionId,
    snapshot: {
      v: 1,
      title: "합성 두유 24팩",
      image_url: null,
      last_purchase: null,
      compare_url: null,
      sellers: [
        {
          store: "가게A",
          url: "https://shop.example/a/1",
          price_krw: 18900,
          options: [],
          options_unknown: false,
          shipping: { fee_krw: 0, free_over_krw: null },
          regional_extra: false,
        },
      ],
      others: [],
      defaults: null,
    },
    choice: null,
    actionId: null,
    ...overrides,
  };
}

function approval(overrides: Record<string, unknown> = {}) {
  return {
    offerId: OFFER_ID,
    revision: 1,
    expiresAt: FAR,
    title: "합성 두유 24팩",
    options: [],
    quantity: 1,
    orderTotalKrw: 18900,
    usablePointsKrw: 0,
    status: "READY",
    facts: [],
    choices: [
      {
        kind: "points",
        selected: "NONE",
        options: [
          {
            id: "NONE",
            label: "쓰지 않기",
            pointsKrw: 0,
            chargeKrw: 18900,
            enabled: true,
          },
        ],
      },
    ],
    ...overrides,
  };
}

/** 새 대화를 만들어 질문 하나와 답 하나를 저장하고 대화 번호와 답의 실행 번호를 돌려준다 */
async function createConversation(page: Page) {
  const created = await page.request.post("/api/chat", {
    data: { text: `두유 주문 ${Date.now()}`, agentCode: "browser" },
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

/** 카드 목록과 상품 카드 목록, 승인 줄 읽기를 대역한다. 바꿀 수 있게 상태를 돌려준다 */
async function routeAll(
  page: Page,
  conversationId: string,
  initial: { cards: unknown[]; offers: unknown[] },
) {
  const state = { ...initial };
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) =>
      route.fulfill({ json: { cards: state.cards, recheckAt: null } }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/product-offers`,
    (route: Route) => route.fulfill({ json: state.offers }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route: Route) => route.fulfill({ json: [] }),
  );
  return state;
}

const step = (card: Locator, stage: string) =>
  card.locator(`[data-testid="work-stage"][data-stage="${stage}"]`);

test("구매 단계는 고르기와 승인 카드를 지금 단계 안에 그리고 끝난 단계를 접는다", async ({
  page,
}, testInfo) => {
  await test.step("고르기를 기다리는 줄은 끝난 단계를 한 줄로 접고 지금 단계 안에 상품 카드를 그리며, 답 아래에는 같은 카드를 다시 그리지 않는다", async () => {
    const { conversationId, executionId } = await createConversation(page);
    await routeAll(page, conversationId, {
      cards: [
        work(
          executionId,
          "NEEDS_ACTION",
          "NEEDS_ACTION",
          report(
            ["applied", "not_yet", "not_yet", "not_yet", "not_yet", "not_yet"],
            { 0: "판매처 3곳 비교" },
          ),
          [OFFER_ID],
        ),
      ],
      offers: [offer(executionId)],
    });
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("task-card");
    await expect(card.getByTestId("task-card-state")).toHaveText("확인 필요");
    await expect(card.getByTestId("work-stage")).toHaveCount(6);
    // 끝난 단계는 이름과 후 값 한 줄이고, 누르면 전 값(취소선)이 펼쳐진다.
    const found = step(card, "find");
    await expect(found).toHaveAttribute("data-place", "done");
    await expect(found.getByTestId("work-stage-after")).toHaveText(
      "판매처 3곳 비교",
    );
    await expect(found.getByTestId("work-stage-before")).toHaveCount(0);
    await found.getByRole("button").click();
    await expect(found.getByTestId("work-stage-before")).toHaveText(
      "지난 구매 18,000원",
    );
    // 상품 카드는 고르기 단계 안에 한 번만 있다. 답 아래와 대화 맨 아래에는 없다.
    await expect(page.getByTestId("product-offer-card")).toHaveCount(1);
    await expect(
      step(card, "pick").getByTestId("product-offer-card"),
    ).toBeVisible();
    await expect(step(card, "pick")).toHaveAttribute("data-place", "current");
    await expect(step(card, "checkout")).toHaveAttribute("data-place", "later");
    // 판매처 단추는 주문서 준비를 시작한다는 글이다(스펙 DECISION38).
    await expect(card.getByTestId("product-offer-choose")).toHaveText(
      "18,900원 · 주문서 준비",
    );
    // 확인할 일은 그 줄 하나로 센다. 상품 카드를 따로 더하지 않는다.
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
    await page.screenshot({
      path: testInfo.outputPath("purchase-steps-pick.png"),
      fullPage: true,
    });
  });

  await test.step("고른 뒤 줄이 다시 돌면 고르기 단계에 누가 골랐는지 알약이 붙고, 지금 단계에 진행 안내가 보이며, 고른 카드는 끝난 단계에 접힌다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    const state = await routeAll(page, conversationId, {
      cards: [
        work(
          executionId,
          "RUNNING",
          "RUNNING",
          report(
            ["applied", "applied", "not_yet", "not_yet", "not_yet", "not_yet"],
            { 1: "가게A 1개" },
          ),
          [OLD_OFFER_ID, OFFER_ID],
          { text: "팝업 닫는 중", toolName: null, connector: null },
        ),
      ],
      offers: [
        offer(executionId, { offerId: OLD_OFFER_ID, status: "FOLDED" }),
        offer(executionId, {
          status: "CHOSEN",
          choice: {
            store: "가게A",
            total_krw: 18900,
            quantity: 1,
            by: "DELEGATED",
          },
        }),
      ],
    });
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("task-card");
    await expect(step(card, "pick").getByTestId("work-stage-pill")).toHaveText(
      "담당이 고름",
    );
    await expect(step(card, "checkout")).toHaveAttribute(
      "data-place",
      "current",
    );
    await expect(
      step(card, "checkout").getByTestId("work-stage-state"),
    ).toHaveText("팝업 닫는 중");
    await expect(page.getByTestId("product-offer-card")).toHaveCount(0);

    // 사람이 고른 카드는 「내가 고름」, 후보가 하나라 담당이 고른 카드는 「후보 하나」 다.
    for (const [by, text] of [
      ["USER", "내가 고름"],
      ["SINGLE", "후보 하나"],
    ] as const) {
      state.offers = [
        offer(executionId, {
          status: "CHOSEN",
          choice: { store: "가게A", total_krw: 18900, quantity: 1, by },
        }),
      ];
      await page.reload();
      await expect(
        step(card, "pick").getByTestId("work-stage-pill"),
      ).toHaveText(text);
    }
  });

  await test.step("주문서를 읽은 구매 승인 카드는 승인 단계 안에 그린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    await routeAll(page, conversationId, {
      cards: [
        work(
          executionId,
          "NEEDS_ACTION",
          "NEEDS_ACTION",
          report([
            "applied",
            "applied",
            "applied",
            "applied",
            "not_yet",
            "not_yet",
          ]),
          [OFFER_ID],
        ),
      ],
      offers: [
        offer(executionId, {
          status: "CHOSEN",
          choice: { store: "가게A", total_krw: 18900, quantity: 1, by: "USER" },
          purchaseApproval: approval(),
        }),
      ],
    });
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("task-card");
    await expect(page.getByTestId("product-offer-card")).toHaveCount(1);
    await expect(
      step(card, "approve").getByTestId("product-offer-card"),
    ).toBeVisible();
    await expect(
      step(card, "pick").getByTestId("product-offer-card"),
    ).toHaveCount(0);
    await expect(step(card, "pick").getByTestId("work-stage-pill")).toHaveText(
      "내가 고름",
    );
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
  });

  await test.step("시간이 지난 줄은 카드 머리가 「시간이 지났어요」 이고 확인할 일로 세지 않으며, 지금 단계에서 그 줄을 그만둘 수 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    const timedOut = () =>
      work(
        executionId,
        "TIMED_OUT",
        "TIMED_OUT",
        report([
          "applied",
          "not_yet",
          "not_yet",
          "not_yet",
          "not_yet",
          "not_yet",
        ]),
        [OFFER_ID],
      );
    const state = await routeAll(page, conversationId, {
      cards: [timedOut()],
      offers: [offer(executionId, { expiresAt: PAST })],
    });
    const stops: string[] = [];
    await page.route(
      `**/api/chat/conversations/${conversationId}/works/*/subtasks/*/stop`,
      (route: Route) => {
        stops.push(new URL(route.request().url()).pathname);
        const stopped = work(
          executionId,
          "STOPPED",
          "STOPPED",
          report([
            "applied",
            "not_yet",
            "not_yet",
            "not_yet",
            "not_yet",
            "not_yet",
          ]),
          [OFFER_ID],
        );
        state.cards = [stopped];
        return route.fulfill({ json: { result: "STOPPED", card: stopped } });
      },
    );
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("task-card");
    await expect(card.getByTestId("task-card-state")).toHaveText(
      "시간이 지났어요",
    );
    await expect(step(card, "pick").getByTestId("work-stage-state")).toHaveText(
      "시간이 지났어요",
    );
    // 줄 안의 시간이 지난 카드는 머리가 「시간이 지났어요」 이고 다시 찾아 달라고 말하라는 문구 대신 「다시 찾기」 단추를 둔다.
    const offerCard = step(card, "pick").getByTestId("product-offer-card");
    await expect(offerCard).toContainText("시간이 지났어요");
    await expect(offerCard).not.toContainText("다시 찾아 달라고 말씀해 주세요");
    await expect(offerCard.getByTestId("product-offer-retry")).toBeVisible();
    await expect(progressLine(page)).toHaveCount(0);
    await page.screenshot({
      path: testInfo.outputPath("purchase-steps-timed-out.png"),
      fullPage: true,
    });

    await step(card, "pick")
      .getByRole("button", { name: "두유 주문 그만두기" })
      .click();
    const dialog = page.getByRole("alertdialog");
    await dialog.getByRole("button", { name: "그만두기" }).click();
    await expect(dialog).toHaveCount(0);
    expect(stops).toEqual([
      `/api/chat/conversations/${conversationId}/works/91/subtasks/601/stop`,
    ]);
  });

  await test.step("모든 단계를 반영하고 끝난 카드는 단계 보기를 한 줄로 접고 「단계 보기」 로 펼친다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    await routeAll(page, conversationId, {
      cards: [
        work(
          executionId,
          "SUCCEEDED",
          "SUCCEEDED",
          report(Array<StepState>(6).fill("applied"), { 5: "주문 확인" }),
          [OFFER_ID],
        ),
      ],
      offers: [
        offer(executionId, {
          status: "CHOSEN",
          choice: { store: "가게A", total_krw: 18900, quantity: 1, by: "USER" },
          purchaseApproval: approval({ status: "FINISHED" }),
        }),
      ],
    });
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("task-card");
    await expect(card.getByTestId("work-stage")).toHaveCount(0);
    await expect(page.getByTestId("product-offer-card")).toHaveCount(0);
    await card.getByRole("button", { name: "단계 보기" }).click();
    await expect(card.getByTestId("work-stage")).toHaveCount(6);
    await expect(
      step(card, "result").getByTestId("work-stage-after"),
    ).toHaveText("주문 확인");
    await card.getByRole("button", { name: "접기" }).click();
    await expect(card.getByTestId("work-stage")).toHaveCount(0);
  });
});

const HANDOFF_ID = "0190f5b4-0000-7000-8000-0000000000c1";

/** 다시 찾기 요청을 대역한다. 부른 경로를 모으고 `next` 가 주는 카드를 돌려준다 */
async function routeRetry(page: Page, next: () => unknown) {
  const calls: string[] = [];
  await page.route("**/api/product-offers/*/retry", (route: Route) => {
    calls.push(new URL(route.request().url()).pathname);
    return route.fulfill({ json: next() });
  });
  return calls;
}

test("여러 줄이나 여러 카드의 구매에서도 저마다의 단계에 남고 고친 수량을 지킨다", async ({
  page,
}, testInfo) => {
  await test.step("여러 줄 카드에서도 하위 작업이 띄운 상품 카드는 그 줄의 지금 단계 안에 그린다", async () => {
    const { conversationId, executionId } = await createConversation(page);
    const single = work(
      executionId,
      "NEEDS_ACTION",
      "NEEDS_ACTION",
      report([
        "applied",
        "not_yet",
        "not_yet",
        "not_yet",
        "not_yet",
        "not_yet",
      ]),
      [OFFER_ID],
    );
    const other = {
      ...single.subtasks[0],
      subtaskId: 602,
      name: "휴지 가격 찾기",
      state: "RUNNING",
      offerIds: [],
      report: null,
    };
    await routeAll(page, conversationId, {
      cards: [
        {
          ...single,
          workTitle: "장보기",
          subtasks: [single.subtasks[0], other],
        },
      ],
      offers: [offer(executionId)],
    });
    await page.goto(`/chat/${conversationId}`);

    const row = page.locator(
      '[data-testid="work-subtask"][data-subtask-id="601"]',
    );
    await expect(page.getByTestId("product-offer-card")).toHaveCount(1);
    await expect(
      step(row, "pick").getByTestId("product-offer-card"),
    ).toBeVisible();
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
  });

  await test.step("승인을 기다리는 앞 카드가 남은 채 새 상품 카드가 떠도 두 카드가 각자 승인 단계와 고르기 단계 안에 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    await routeAll(page, conversationId, {
      cards: [
        work(
          executionId,
          "NEEDS_ACTION",
          "NEEDS_ACTION",
          report([
            "applied",
            "not_yet",
            "not_yet",
            "not_yet",
            "not_yet",
            "not_yet",
          ]),
          [OLD_OFFER_ID, OFFER_ID],
        ),
      ],
      offers: [
        offer(executionId, {
          offerId: OLD_OFFER_ID,
          status: "CHOSEN",
          choice: { store: "가게A", total_krw: 18900, quantity: 1, by: "USER" },
          purchaseApproval: approval({ offerId: OLD_OFFER_ID }),
        }),
        offer(executionId),
      ],
    });
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("task-card");
    await expect(page.getByTestId("product-offer-card")).toHaveCount(2);
    await expect(
      step(card, "approve").locator(`[data-product-offer="${OLD_OFFER_ID}"]`),
    ).toBeVisible();
    await expect(
      step(card, "pick").locator(`[data-product-offer="${OFFER_ID}"]`),
    ).toBeVisible();
  });

  await test.step("단계 안의 판매처 단추를 누르면 대화 메시지가 늘지 않고, 줄이 다시 돌아도 고른 카드가 그 단계에 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    const lineReport = report([
      "applied",
      "not_yet",
      "not_yet",
      "not_yet",
      "not_yet",
      "not_yet",
    ]);
    const single = work(
      executionId,
      "NEEDS_ACTION",
      "NEEDS_ACTION",
      lineReport,
      [OFFER_ID],
    );
    const other = {
      ...single.subtasks[0],
      subtaskId: 602,
      name: "휴지 가격 찾기",
      state: "RUNNING",
      offerIds: [],
      report: null,
    };
    const multi = (lineState: string, state: string) => ({
      ...single,
      state,
      workTitle: "장보기",
      subtasks: [{ ...single.subtasks[0], state: lineState }, other],
    });
    const state = await routeAll(page, conversationId, {
      cards: [multi("NEEDS_ACTION", "NEEDS_ACTION")],
      offers: [offer(executionId)],
    });
    const chosen = offer(executionId, {
      status: "CHOSEN",
      choice: { store: "가게A", total_krw: 18900, quantity: 1, by: "USER" },
    });
    await page.route(
      `**/api/product-offers/${OFFER_ID}/choose`,
      (route: Route) => {
        // 하위 작업의 카드는 고르면 사용자 메시지 없이 같은 하위 작업이 이어 간다(PR6). 이어 가는 줄은 진행 중이다.
        state.offers = [chosen];
        state.cards = [multi("RUNNING", "RUNNING")];
        return route.fulfill({ json: chosen });
      },
    );
    await page.goto(`/chat/${conversationId}`);

    const row = page.locator(
      '[data-testid="work-subtask"][data-subtask-id="601"]',
    );
    const messages = page.getByTestId("user-message");
    await expect(
      step(row, "pick").getByTestId("product-offer-card"),
    ).toBeVisible();
    await expect(messages.first()).toBeVisible();
    const before = await messages.count();
    await step(row, "pick").getByTestId("product-offer-choose").click();
    await expect(
      step(row, "pick").getByTestId("product-offer-card"),
    ).toContainText("주문 진행을 요청했어요");
    // 다음 카드 목록 읽기로 줄이 진행 중이 되어도 줄을 접지 않아 카드가 줄 아래로 옮겨지지 않는다.
    await page.reload();
    await expect(row).toHaveAttribute("data-state", "RUNNING");
    await expect(
      step(row, "pick").getByTestId("product-offer-card"),
    ).toContainText("주문 진행을 요청했어요");
    await expect(row.getByTestId("work-line-offer")).toHaveCount(0);
    await expect(messages).toHaveCount(before);
  });

  await test.step("여러 줄 카드에서 줄을 접었다 펼쳐도 상품 카드에서 바꾼 수량이 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    const single = work(
      executionId,
      "NEEDS_ACTION",
      "NEEDS_ACTION",
      report([
        "applied",
        "not_yet",
        "not_yet",
        "not_yet",
        "not_yet",
        "not_yet",
      ]),
      [OFFER_ID],
    );
    const other = {
      ...single.subtasks[0],
      subtaskId: 602,
      name: "휴지 가격 찾기",
      state: "RUNNING",
      offerIds: [],
      report: null,
    };
    await routeAll(page, conversationId, {
      cards: [
        {
          ...single,
          workTitle: "장보기",
          subtasks: [single.subtasks[0], other],
        },
      ],
      offers: [offer(executionId)],
    });
    await page.goto(`/chat/${conversationId}`);

    const row = page.locator(
      '[data-testid="work-subtask"][data-subtask-id="601"]',
    );
    await step(row, "pick")
      .getByRole("button", { name: "수량 늘리기" })
      .click();
    await expect(row.getByTestId("product-offer-quantity")).toHaveText("2");
    // 줄을 접으면 카드는 줄 아래로, 펼치면 단계 안으로 돌아온다. 그 사이 바꾼 수량은 그대로다.
    const toggle = row.getByRole("button", { name: "두유 주문", exact: true });
    await toggle.click();
    await expect(
      row.getByTestId("work-line-offer").getByTestId("product-offer-quantity"),
    ).toHaveText("2");
    await toggle.click();
    await expect(
      step(row, "pick").getByTestId("product-offer-quantity"),
    ).toHaveText("2");
    await expect(
      step(row, "pick").getByTestId("product-offer-choose"),
    ).toHaveText("37,800원 · 주문서 준비");
  });

  await test.step("시간이 지난 줄의 상품 카드에서 「다시 찾기」 를 누르면 다시 찾기를 한 번만 청하고 대화 메시지 없이 카드가 다시 찾는 중으로 바뀐다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    const steps = report([
      "applied",
      "not_yet",
      "not_yet",
      "not_yet",
      "not_yet",
      "not_yet",
    ]);
    const state = await routeAll(page, conversationId, {
      cards: [work(executionId, "TIMED_OUT", "TIMED_OUT", steps, [OFFER_ID])],
      offers: [offer(executionId, { expiresAt: PAST })],
    });
    const retried = offer(executionId, { expiresAt: PAST, status: "RETRIED" });
    const calls = await routeRetry(page, () => {
      state.offers = [retried];
      state.cards = [
        work(executionId, "RUNNING", "RUNNING", steps, [OFFER_ID]),
      ];
      return retried;
    });
    await page.goto(`/chat/${conversationId}`);
    const messages = page.getByTestId("user-message");
    await expect(messages.first()).toBeVisible();
    const before = await messages.count();

    const card = page.getByTestId("task-card");
    const offerCard = step(card, "pick").getByTestId("product-offer-card");
    await offerCard.getByTestId("product-offer-retry").dblclick();
    await expect(offerCard).toContainText("다시 찾고 있어요");
    await expect(offerCard.getByTestId("product-offer-retry")).toHaveCount(0);
    expect(calls).toEqual([`/api/product-offers/${OFFER_ID}/retry`]);
    await expect(messages).toHaveCount(before);
    await page.screenshot({
      path: testInfo.outputPath("purchase-steps-retried.png"),
      fullPage: true,
    });
  });
});

/** 주문서 준비가 막혀 넘기기가 열린 줄이다. 고른 카드와 예상하지 못한 화면 넘기기를 준다 */
async function stuckPreparation(
  page: Page,
  offerOverrides: Record<string, unknown> = {},
) {
  const { conversationId, executionId } = await createConversation(page);
  const state = await routeAll(page, conversationId, {
    cards: [
      work(
        executionId,
        "NEEDS_ACTION",
        "NEEDS_ACTION",
        report([
          "applied",
          "applied",
          "not_yet",
          "not_yet",
          "not_yet",
          "not_yet",
        ]),
        [OFFER_ID],
        null,
        [HANDOFF_ID],
      ),
    ],
    offers: [
      offer(executionId, {
        status: "CHOSEN",
        choice: { store: "가게A", total_krw: 18900, quantity: 1, by: "USER" },
        ...offerOverrides,
      }),
    ],
  });
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route: Route) =>
      route.fulfill({
        json: [
          {
            handoffId: HANDOFF_ID,
            connectorId: "naver-shopping",
            connectorTitle: "쇼핑",
            need: "UNEXPECTED_PAGE",
            tab: "ABCDEF0123456789",
            createdAt: "2026-12-08T00:00:00Z",
            originExecutionId: executionId,
          },
        ],
      }),
  );
  return { conversationId, executionId, state };
}

test("시간이 지나거나 준비가 막힌 구매는 결제 대신 다시 찾기나 다시 하기를 둔다 @both", async ({
  page,
}, testInfo) => {
  await test.step("시간이 지난 줄의 구매 승인 카드는 결제 단추 대신 「다시 찾기」 를 두고, 누르면 다시 찾기를 청한다", async () => {
    const { conversationId, executionId } = await createConversation(page);
    const steps = report([
      "applied",
      "applied",
      "applied",
      "applied",
      "not_yet",
      "not_yet",
    ]);
    const chosen = {
      status: "CHOSEN",
      choice: { store: "가게A", total_krw: 18900, quantity: 1, by: "USER" },
    };
    const state = await routeAll(page, conversationId, {
      cards: [work(executionId, "TIMED_OUT", "TIMED_OUT", steps, [OFFER_ID])],
      offers: [
        offer(executionId, {
          ...chosen,
          purchaseApproval: approval({ expiresAt: PAST, status: "EXPIRED" }),
        }),
      ],
    });
    const retried = offer(executionId, {
      ...chosen,
      status: "RETRIED",
      purchaseApproval: approval({ expiresAt: PAST, status: "EXPIRED" }),
    });
    const calls = await routeRetry(page, () => {
      state.offers = [retried];
      return retried;
    });
    await page.goto(`/chat/${conversationId}`);

    const section = step(page.getByTestId("task-card"), "approve").getByTestId(
      "purchase-approval",
    );
    await expect(section).toHaveAttribute("data-status", "EXPIRED");
    await expect(section.getByTestId("purchase-approval-approve")).toHaveCount(
      0,
    );
    await expect(section).not.toContainText("다시 찾아 달라고 말씀해 주세요");
    await section.getByTestId("purchase-approval-retry").click();
    await expect(section.getByTestId("purchase-approval-status")).toContainText(
      "다시 찾기를 요청했어요",
    );
    await expect(section.getByTestId("purchase-approval-retry")).toHaveCount(0);
    expect(calls).toEqual([`/api/product-offers/${OFFER_ID}/retry`]);
  });

  await test.step("다른 결제를 기다리던 줄의 승인 카드도 주문서의 수명이 지나면 서버의 새 상태를 기다리지 않고 「다시 찾기」 를 둔다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    const steps = report([
      "applied",
      "applied",
      "applied",
      "applied",
      "not_yet",
      "not_yet",
    ]);
    await routeAll(page, conversationId, {
      cards: [work(executionId, "TIMED_OUT", "TIMED_OUT", steps, [OFFER_ID])],
      offers: [
        offer(executionId, {
          status: "CHOSEN",
          choice: { store: "가게A", total_krw: 18900, quantity: 1, by: "USER" },
          purchaseApproval: approval({ expiresAt: PAST, status: "WAITING" }),
        }),
      ],
    });
    await page.goto(`/chat/${conversationId}`);

    const section = page
      .getByTestId("task-card")
      .getByTestId("purchase-approval");
    await expect(section).toHaveAttribute("data-status", "EXPIRED");
    await expect(section.getByTestId("purchase-approval-retry")).toBeVisible();
  });

  await test.step("주문서 준비가 막힌 줄의 넘기기 카드는 「다시 하기」 를 두고, 누르면 그 넘기기를 RETRY 로 닫는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId } = await stuckPreparation(page);
    const bodies: unknown[] = [];
    await page.route(
      "**/api/chat/conversations/*/handoffs/*/close",
      (route: Route) => {
        bodies.push(route.request().postDataJSON());
        return route.fulfill({ json: { result: "RESUMED" } });
      },
    );
    await page.goto(`/chat/${conversationId}`);
    const handoff = page.getByTestId("task-card").getByTestId("handoff-card");
    await expect(handoff.getByTestId("handoff-retry")).toHaveText("다시 하기");
    await page.screenshot({
      path: testInfo.outputPath("purchase-steps-stuck.png"),
      fullPage: true,
    });
    await handoff.getByTestId("handoff-retry").click();
    await expect.poll(() => bodies).toEqual([{ outcome: "RETRY" }]);
  });

  await test.step("막힌 준비 넘기기가 아니라고 거절되면 「다시 하기」 를 숨기고 화면에서 마저 하라고 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId } = await stuckPreparation(page);
    await page.route(
      "**/api/chat/conversations/*/handoffs/*/close",
      (route: Route) =>
        route.fulfill({
          status: 400,
          json: {
            code: "VALIDATION_FAILED",
            message: "this handoff cannot be retried",
          },
        }),
    );
    await page.goto(`/chat/${conversationId}`);
    const handoff = page.getByTestId("task-card").getByTestId("handoff-card");
    await handoff.getByTestId("handoff-retry").click();
    await expect(handoff.getByRole("alert")).toHaveText(
      "이 화면은 다시 할 수 없어요. 화면에서 마저 해 주세요.",
    );
    await expect(handoff.getByTestId("handoff-retry")).toHaveCount(0);
    await expect(handoff.getByTestId("handoff-search-again")).toHaveCount(0);
  });
});

test("일 카드를 읽지 못하거나 준비가 멈춘 구매는 카드를 맞는 자리에 두고 다시 할 길을 보인다", async ({
  page,
}) => {
  await test.step("일 카드 목록을 읽기 전에는 줄의 상품 카드를 답 아래에 먼저 그리지 않는다", async () => {
    const { conversationId, executionId } = await createConversation(page);
    let release: () => void = () => {};
    const released = new Promise<void>((resolve) => {
      release = resolve;
    });
    let offerReads = 0;
    await page.route(
      `**/api/chat/conversations/${conversationId}/events`,
      async () => {
        await new Promise(() => {});
      },
    );
    await page.route(
      `**/api/chat/conversations/${conversationId}/tasks`,
      async (route: Route) => {
        await released;
        await route.fulfill({
          json: {
            cards: [
              work(
                executionId,
                "NEEDS_ACTION",
                "NEEDS_ACTION",
                report([
                  "applied",
                  "not_yet",
                  "not_yet",
                  "not_yet",
                  "not_yet",
                  "not_yet",
                ]),
                [OFFER_ID],
              ),
            ],
            recheckAt: null,
          },
        });
      },
    );
    await page.route(
      `**/api/chat/conversations/${conversationId}/product-offers`,
      (route: Route) => {
        offerReads += 1;
        return route.fulfill({ json: [offer(executionId)] });
      },
    );
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) => route.fulfill({ json: [] }),
    );
    const offersRead = page.waitForResponse(
      (response) =>
        response
          .url()
          .includes(
            `/api/chat/conversations/${conversationId}/product-offers`,
          ) && response.ok(),
    );
    await page.goto(`/chat/${conversationId}`);
    // 상품 카드 목록 응답을 받은 뒤에도 일 카드 목록을 읽기 전이면 그리지 않는다.
    await (await offersRead).finished();
    expect(offerReads).toBeGreaterThan(0);
    await expect(page.getByTestId("user-message").first()).toBeVisible();
    await expect(page.getByTestId("product-offer-card")).toHaveCount(0);
    release();
    await expect(
      step(page.getByTestId("task-card"), "pick").getByTestId(
        "product-offer-card",
      ),
    ).toBeVisible();
    await expect(page.getByTestId("product-offer-card")).toHaveCount(1);
  });

  await test.step("일 카드 목록 읽기가 실패하면 상품 카드와 구매 승인 카드를 지금처럼 답 아래에 그리고 확인할 일로 센다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    await page.route(
      `**/api/chat/conversations/${conversationId}/events`,
      async () => {
        await new Promise(() => {});
      },
    );
    await page.route(
      `**/api/chat/conversations/${conversationId}/tasks`,
      (route: Route) =>
        route.fulfill({
          status: 500,
          json: { code: "INTERNAL", message: "잠시 뒤 다시 시도해 주세요" },
        }),
    );
    await page.route(
      `**/api/chat/conversations/${conversationId}/product-offers`,
      (route: Route) =>
        route.fulfill({
          json: [
            offer(executionId, {
              status: "CHOSEN",
              choice: {
                store: "가게A",
                total_krw: 18900,
                quantity: 1,
                by: "USER",
              },
              purchaseApproval: approval(),
            }),
          ],
        }),
    );
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) => route.fulfill({ json: [] }),
    );
    await page.goto(`/chat/${conversationId}`);

    await expect(page.getByTestId("task-card")).toHaveCount(0);
    await expect(page.getByTestId("product-offer-card")).toHaveCount(1);
    await expect(
      page.locator(`[data-product-offer="${OFFER_ID}"]`),
    ).toBeVisible();
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
  });

  await test.step("준비 시간이 지나 「다시 하기」 가 거절되면 넘기기 카드를 남기고 그 자리의 「다시 찾기」 로 고른 카드의 다시 찾기를 청한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId, state } = await stuckPreparation(page);
    await page.route(
      "**/api/chat/conversations/*/handoffs/*/close",
      (route: Route) =>
        route.fulfill({
          status: 409,
          json: {
            code: "PRODUCT_OFFER_NOT_OPEN",
            message: "checkout preparation expired",
          },
        }),
    );
    const retried = offer(executionId, {
      status: "RETRIED",
      choice: { store: "가게A", total_krw: 18900, quantity: 1, by: "USER" },
    });
    const calls = await routeRetry(page, () => {
      state.offers = [retried];
      return retried;
    });
    await page.goto(`/chat/${conversationId}`);
    const handoff = page.getByTestId("task-card").getByTestId("handoff-card");
    await handoff.getByTestId("handoff-retry").click();
    await expect(handoff.getByRole("alert")).toContainText(
      "「다시 찾기」로 지금 가격부터 새로 시작해 주세요",
    );
    await expect(handoff.getByTestId("handoff-retry")).toHaveCount(0);
    await handoff.getByTestId("handoff-search-again").click();
    await expect
      .poll(() => calls)
      .toEqual([`/api/product-offers/${OFFER_ID}/retry`]);
  });

  await test.step("주문서를 읽어 승인 칸이 생긴 뒤의 예상하지 못한 화면 넘기기에는 「다시 하기」 를 두지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId } = await stuckPreparation(page, {
      purchaseApproval: approval(),
    });
    await page.goto(`/chat/${conversationId}`);
    const handoff = page.getByTestId("task-card").getByTestId("handoff-card");
    await expect(handoff).toBeVisible();
    await expect(handoff.getByTestId("handoff-retry")).toHaveCount(0);
  });

  await test.step("주문서에 닿기 전에 준비 시간이 지나 멈춘 줄의 고른 카드도 「다시 찾기」 를 두고, 서버가 받지 않으면 다시 누르라고 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, executionId } = await createConversation(page);
    const chosen = offer(executionId, {
      status: "CHOSEN",
      choice: { store: "가게A", total_krw: 18900, quantity: 1, by: "USER" },
    });
    await routeAll(page, conversationId, {
      cards: [
        work(
          executionId,
          "TIMED_OUT",
          "TIMED_OUT",
          report([
            "applied",
            "applied",
            "not_yet",
            "not_yet",
            "not_yet",
            "not_yet",
          ]),
          [OFFER_ID],
        ),
      ],
      offers: [chosen],
    });
    // 서버가 다시 찾기를 받지 않으면 바뀌지 않은 카드를 준다.
    const calls = await routeRetry(page, () => chosen);
    await page.goto(`/chat/${conversationId}`);

    const offerCard = page
      .getByTestId("task-card")
      .getByTestId("product-offer-card");
    await expect(offerCard).toContainText("시간이 지났어요");
    await offerCard.getByTestId("product-offer-retry").click();
    await expect(offerCard.getByRole("alert")).toHaveText(
      "지금은 다시 찾을 수 없어요. 잠시 뒤 다시 눌러 주세요.",
    );
    expect(calls).toEqual([`/api/product-offers/${OFFER_ID}/retry`]);
  });
});
