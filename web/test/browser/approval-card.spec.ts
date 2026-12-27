import { shoot } from "./warm-screenshot.ts";
import { expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { progressLine } from "./helpers.ts";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

import {
  action,
  ACTION_ID,
  checkout,
  checkoutAction,
  financial,
  financialAction,
  labelAction,
  LABELS,
  type Action,
} from "./approval-action-fixture.ts";

// 줄마다 카드가 보이는 글과 묶는 판단은 test/unit/approval-card-view.test.ts 가 본다. 여기서는 누르고 보내기, 배치, 승인을 막는 경계를 본다.

/** 새 대화를 만들어 질문 하나와 답 하나를 저장하고 그 공개 식별자를 돌려준다. */
async function createConversation(page: Page, label: string): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text: `${label} ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

/** 대화 단위 SSE 를 사건 없이 붙잡아 둔다. 다시 연결하며 승인 줄을 다시 읽지 않게 한다. */
async function holdEvents(page: Page, conversationId: string) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
}

/** 승인 줄 읽기를 대역한다. `current` 가 주는 목록을 돌려주고 읽은 횟수를 센다. */
async function routeActions(
  page: Page,
  conversationId: string,
  current: () => Action[],
) {
  const reads = { count: 0 };
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route: Route) => {
      reads.count += 1;
      return route.fulfill({ json: current() });
    },
  );
  return reads;
}

/** 한 화면에 함께 띄워 확인할 카드 한 장이다. `name` 은 실패했을 때 어느 조건인지 알리는 단계 이름이다. */
type Shown = {
  name: string;
  action: Action;
  check: (card: Locator) => Promise<void>;
};

/** 번호가 `actionId` 인 줄의 카드다. */
function cardOf(page: Page, actionId: unknown): Locator {
  return page.locator(
    `[data-testid="approval-card"][data-approval-open="${String(actionId)}"]`,
  );
}

/**
 * 조건이 다른 카드를 한 대화에 함께 띄우고 하나씩 확인한다. 화면을 조건마다 다시 열지 않는다.
 * 줄마다 번호와 플러그인을 다르게 줘 묶이거나 섞이지 않게 한다.
 */
async function checkShown(page: Page, label: string, shown: Shown[]) {
  const rows = shown.map((item, index) => ({
    ...item.action,
    actionId: `0f0e0d0c-0b0a-4908-8706-0504030203${String(index).padStart(2, "0")}`,
    connectorId: `${String(item.action.connectorId)}-${index}`,
  }));
  await openWithMany(page, label, rows);
  await expect(page.getByTestId("approval-card")).toHaveCount(shown.length);
  for (const [index, item] of shown.entries())
    await test.step(item.name, () =>
      item.check(cardOf(page, rows[index].actionId)),
    );
}

/** 가로로 넘치지 않는지 본다. */
async function expectNoSideScroll(page: Page) {
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
}

test.afterEach(async ({ page }) => {
  await startNextCondition(page);
});

test("승인, 거절, 확인은 요청을 한 번씩만 보내고 끝난 줄을 치우거나 남긴다 @both", async ({
  page,
}, testInfo) => {
  const [approved, rejected, unexecuted] = LABELS.slice(0, 3).map(
    (name, index) => labelAction(index, name, { toolName: `label_${index}` }),
  );
  const unknown = labelAction(3, "뉴스레터", {
    toolName: "label_3",
    status: "UNKNOWN",
  });
  const orders = [financialAction(0), financialAction(1)];
  const { state, reads } = await openWithMany(page, "승인과 거절 검사", [
    unknown,
    approved,
    rejected,
    unexecuted,
    ...orders,
  ]);
  const calls = await routeDecisions(page, state, (actionId) =>
    actionId === unexecuted.actionId
      ? { status: "REJECTED", errorCode: "not_executable" }
      : null,
  );
  // 화면이 보내는 쓰기 요청을 모두 센다. 승인과 거절, 확인 말고 다른 쓰기가 섞이지 않아야 한다.
  const writes: string[] = [];
  page.on("request", (request) => {
    const url = new URL(request.url());
    if (request.method() !== "GET" && url.pathname.startsWith("/api/"))
      writes.push(`${request.method()} ${url.pathname}`);
  });

  await test.step("실행했는지 모르는 줄은 승인 단추 없이 안내와 「확인했어요」 를 보이고, 누르면 확인 요청이 가고 카드가 사라진다", async () => {
    const card = cardOf(page, unknown.actionId);
    await expect(card.getByRole("status")).toContainText(
      "실행했는지 알 수 없어요.",
    );
    for (const id of ["approve", "reject", "grant", "dismiss"])
      await expect(card.getByTestId(`approval-${id}`)).toHaveCount(0);
    await card.getByTestId("approval-acknowledge").click();
    await expect(card).toHaveCount(0);
  });
  await test.step("승인하면 허락 없이 승인하고 카드가 사라진다", async () => {
    const card = cardOf(page, approved.actionId);
    await card.getByTestId("approval-approve").click();
    await expect(card).toHaveCount(0);
  });
  await test.step("그만두면 거절 요청이 가고 카드가 사라진다", async () => {
    const card = cardOf(page, rejected.actionId);
    await card.getByTestId("approval-reject").click();
    await expect(card).toHaveCount(0);
  });
  await test.step("실행하지 않고 끝난 승인은 까닭 코드 없이 남는다", async () => {
    await cardOf(page, unexecuted.actionId)
      .getByTestId("approval-approve")
      .click();
    // 확인할 때까지 흐름에 남는다(work-tree 스펙 DECISION17). 다시 시도와 닫기는 approval-retry.spec.ts 가 본다.
    await expect(
      page.getByTestId("unexecuted-approval").getByTestId("unexecuted-reason"),
    ).toHaveText("실행하지 못했어요");
    await expect(page.getByText("not_executable")).toHaveCount(0);
  });
  await test.step("금융 주문 줄은 묶지 않고, 대화 흐름에서 승인하고 거절해도 같은 서버 경로로 한 번씩만 보낸다", async () => {
    const cards = page.getByTestId("approval-card");
    await expect(progressLine(page)).toHaveText("확인할 일 2건");
    // 같은 도구라도 금융 줄은 묶지 않아 모두 승인에 들어가지 않는다.
    await expect(page.getByTestId("approval-group")).toHaveCount(0);
    await expect(page.getByRole("button", { name: "모두 승인" })).toHaveCount(
      0,
    );
    await expect(page.getByTestId("approval-financial")).toHaveCount(2);

    await cards.first().getByTestId("approval-approve").click();
    await expect(cards).toHaveCount(1);
    await cards.first().getByTestId("approval-reject").click();
    await expect(cards).toHaveCount(0);
    await expect(progressLine(page)).toHaveCount(0);
    await expect(page.getByTestId("approval-approve")).toHaveCount(0);
  });

  expect(calls).toEqual([
    { actionId: unknown.actionId, kind: "acknowledge", body: null },
    { actionId: approved.actionId, kind: "approve", body: {} },
    { actionId: rejected.actionId, kind: "reject", body: null },
    { actionId: unexecuted.actionId, kind: "approve", body: {} },
    { actionId: orders[0].actionId, kind: "approve", body: {} },
    { actionId: orders[1].actionId, kind: "reject", body: null },
  ]);
  expect(writes).toEqual(
    calls.map(
      ({ actionId, kind }) => `POST /api/connector-actions/${actionId}/${kind}`,
    ),
  );

  await test.step("다시 읽어도 확인하거나 끝난 줄은 카드로 그리지 않는다", async () => {
    const before = reads.count;
    await page.reload();
    await expect.poll(() => reads.count).toBeGreaterThan(before);
    // 남는 카드 한 장이 그려진 뒤에 본다. 목록을 그리기 전의 빈 화면으로 통과하지 않는다.
    await expect(page.getByTestId("unexecuted-approval")).toHaveCount(1);
    await expect(page.getByTestId("approval-card")).toHaveCount(0);
  });

  await test.step("승인 줄이 없는 대화에는 카드 자리가 없고, 승인 사건이 오면 목록을 다시 읽어 셈에 더하고 카드를 대화 맨 아래에 보이며, 이미 처리된 줄이면 문구를 보이고 다시 읽는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    const conversationId = await createConversation(page, "승인 사건 검사");
    let created = false;
    let reads = 0;
    let sendEvent!: () => void;
    const emptyChecked = new Promise<void>((resolve) => {
      sendEvent = resolve;
    });
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      async (route: Route) => {
        reads += 1;
        await route.fulfill({ json: created ? [action(), unknown] : [] });
      },
    );
    let eventRequests = 0;
    await page.route(
      `**/api/chat/conversations/${conversationId}/events`,
      async (route: Route) => {
        eventRequests += 1;
        if (eventRequests > 1) {
          await new Promise(() => {});
          return;
        }
        // 빈 목록을 그린 것을 확인한 뒤에 사건을 보낸다. 그래야 사건으로 다시 읽은 것을 본다.
        await emptyChecked;
        created = true;
        await route.fulfill({
          status: 200,
          headers: {
            "Content-Type": "text/event-stream; charset=utf-8",
            "Cache-Control": "no-cache",
          },
          body: `data: ${JSON.stringify({ type: "approval", conversationId, detail: ACTION_ID })}\n\n`,
        });
      },
    );

    await page.goto(`/chat/${conversationId}`);

    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await expect.poll(() => reads).toBeGreaterThanOrEqual(1);
    await expect(page.getByTestId("approval-list")).toHaveCount(0);
    await expect(progressLine(page)).toHaveCount(0);
    sendEvent();

    // 대화를 연 뒤에 생긴 승인도 셈이 바뀌고 카드는 대화 맨 아래에 보인다. 옆 패널은 없다.
    await expect(progressLine(page)).toHaveText("확인할 일 2건");
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    await expect(
      page
        .getByTestId("message-scroll")
        .locator(`[data-approval-open="${ACTION_ID}"]`),
    ).toContainText("메모 쓰기");

    await page.route("**/api/connector-actions/*/*", (route: Route) =>
      route.fulfill({
        status: 409,
        json: { code: "CONNECTOR_ACTION_NOT_PENDING", message: "raw upstream" },
      }),
    );
    for (const [actionId, button] of [
      [ACTION_ID, "approval-approve"],
      [unknown.actionId, "approval-acknowledge"],
    ] as const) {
      const card = cardOf(page, actionId);
      const before = reads;
      await card.getByTestId(button).click();
      await expect(card.getByRole("alert")).toHaveText(
        "이미 처리된 요청이에요.",
      );
      await expect(page.getByText("raw upstream")).toHaveCount(0);
      await expect.poll(() => reads).toBeGreaterThan(before);
    }
  });
});

/** 승인 줄 여럿이 있는 대화를 연다. */
async function openWithMany(page: Page, label: string, actions: Action[]) {
  const conversationId = await createConversation(page, label);
  const state = { actions };
  await holdEvents(page, conversationId);
  const reads = await routeActions(page, conversationId, () => state.actions);
  await page.goto(`/chat/${conversationId}`);
  // 승인 카드는 패널을 열지 않아도 대화 흐름에 보인다(사용자 2026-12-03).
  return { conversationId, state, reads };
}

/**
 * 승인과 거절, 확인 요청을 대역한다. 받은 줄은 끝난 상태로 바꿔 돌려주고, 요청의 순서와 본문을 남긴다.
 * `outcome` 이 값을 주면 그 줄은 그 상태로 끝난다. `held` 가 준 약속이 풀릴 때까지 그 줄의 응답을 붙잡아 둔다.
 */
async function routeDecisions(
  page: Page,
  state: { actions: Action[] },
  outcome: (actionId: string) => Partial<Action> | null = () => null,
  held: (actionId: string) => Promise<void> | null = () => null,
) {
  const calls: { actionId: string; kind: string; body: unknown }[] = [];
  await page.route("**/api/connector-actions/*/*", async (route: Route) => {
    const [actionId, kind] = new URL(route.request().url()).pathname
      .split("/")
      .slice(-2);
    calls.push({ actionId, kind, body: route.request().postDataJSON() });
    await held(actionId);
    const ended =
      kind === "acknowledge"
        ? { acknowledgedAt: "2026-12-01T00:00:00Z" }
        : { status: kind === "approve" ? "SUCCEEDED" : "REJECTED" };
    state.actions = state.actions.map((item) =>
      item.actionId === actionId
        ? { ...item, ...ended, ...outcome(actionId) }
        : item,
    );
    return route.fulfill({
      json: state.actions.find((item) => item.actionId === actionId),
    });
  });
  return calls;
}

test("승인 여럿은 메시지 목록 안에 보이고 모두 승인은 허락한 묶음에서만 차례로 보내며 모르는 결과에서 멈춘다 @both", async ({
  page,
}, testInfo) => {
  const four = LABELS.map((name, index) => labelAction(index, name));
  const pair = [4, 5].map((index) =>
    labelAction(index, LABELS[index - 4], {
      toolName: "pair_label",
      title: "라벨 두 개",
    }),
  );
  const mixed = [6, 7].map((index) =>
    labelAction(index, LABELS[index - 6], {
      toolName: "mixed_label",
      title: "섞인 라벨",
      hiddenArgs: index === 7,
    }),
  );
  let release!: () => void;
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  const { state } = await openWithMany(page, "모두 승인 검사", [
    ...four,
    ...pair,
    ...mixed,
  ]);
  const calls = await routeDecisions(
    page,
    state,
    (actionId) =>
      actionId === four[0].actionId ? { status: "UNKNOWN" } : null,
    (actionId) => (actionId === pair[1].actionId ? held : null),
  );
  const groupOf = (title: string) =>
    page.getByTestId("approval-group").filter({ hasText: title });

  await test.step("모두 승인하면 안 되는 줄이 섞인 묶음에는 모두 승인이 없다", async () => {
    const group = groupOf("섞인 라벨");
    await group.getByTestId("approval-group-toggle").click();
    await expect(group.getByTestId("approval-card")).toHaveCount(2);
    await expect(group.getByTestId("approval-approve-all")).toHaveCount(0);
  });

  await test.step("모두 승인 중 묶음이 한 장이 되어도 남은 줄의 단추는 막혀 있다", async () => {
    const group = groupOf("라벨 두 개");
    await group.getByTestId("approval-group-toggle").click();
    await group.getByTestId("approval-approve-all").click();

    await expect(group).toHaveCount(0);
    const card = cardOf(page, pair[1].actionId);
    await expect(card).toHaveCount(1);
    await expect(card.getByTestId("approval-approve")).toBeDisabled();
    await expect(card.getByTestId("approval-reject")).toBeDisabled();
    await expect(card.getByTestId("approval-grant")).toHaveCount(0);
    release();
    await expect(card).toHaveCount(0);
  });

  await test.step("모두 승인 중 실행했다고 볼 수 없는 결과가 오면 나머지를 보내지 않는다", async () => {
    const group = groupOf("라벨 만들기");
    await group.getByTestId("approval-group-toggle").click();
    await group.getByTestId("approval-approve-all").click();

    await expect(page.getByTestId("approval-bulk-error")).toHaveText(
      "한 건이 끝나지 않아 나머지는 승인하지 않았어요. 남은 건을 확인해 주세요.",
    );
    await expect(
      page
        .getByTestId("approval-card")
        .filter({ hasText: "실행했는지 알 수 없어요" }),
    ).toHaveCount(1);
    await expect(group).toHaveAttribute("data-count", "3");
    expect(calls.map((call) => call.actionId)).toEqual([
      pair[0].actionId,
      pair[1].actionId,
      four[0].actionId,
    ]);
  });

  for (const [project, size] of [
    ["desktop", { width: 1040, height: 600 }],
    ["mobile", { width: 390, height: 844 }],
  ] as const) {
    await test.step(`${size.width}px 에서 승인 줄이 넷 이상이어도 대화 맨 아래에 보이고 메시지 목록 안에서 스크롤된다`, async () => {
      await startNextCondition(page);
      // 넓은 폭은 데스크톱, 좁은 폭은 휴대폰에서만 돈다
      if (testInfo.project.name !== project) return;
      await page.setViewportSize(size);
      await openWithMany(
        page,
        "승인 여럿 화면 검사",
        // 도구가 서로 달라 묶이지 않는 카드 여덟 장이다.
        [...LABELS, ...LABELS].map((name, index) =>
          labelAction(index, name, { toolName: `create_label_${index}` }),
        ),
      );

      // 카드는 대화 맨 아래에 있고 메시지 목록을 스크롤해 마지막 카드까지 닿는다. 옆 패널은 없다.
      await expect(page.getByTestId("todo-panel")).toHaveCount(0);
      const last = page
        .getByTestId("message-scroll")
        .getByTestId("approval-card")
        .last();
      await last.scrollIntoViewIfNeeded();
      await expect(last).toBeInViewport();
      await expect(
        page.getByRole("textbox", { name: "메시지" }),
      ).toBeInViewport();

      // 입력창 위에는 한 줄만 남아 메시지 목록이 자리를 갖는다.
      const summary = progressLine(page);
      await expect(summary).toHaveText("확인할 일 8건");
      expect((await summary.boundingBox())!.height).toBeLessThanOrEqual(48);
      await expect(page.getByTestId("assistant-message")).toHaveCount(1);
      const list = page.getByTestId("message-scroll");
      const measured = await list.evaluate((element) => ({
        scrollHeight: element.scrollHeight,
        clientHeight: element.clientHeight,
      }));
      expect(measured.clientHeight).toBeGreaterThanOrEqual(size.height / 4);
      expect(measured.scrollHeight).toBeGreaterThan(measured.clientHeight);
      await list.evaluate((element) => {
        element.scrollTop = 0;
      });
      await expect(
        page.getByTestId("assistant-message").first(),
      ).toBeInViewport();
      await expect(
        page.getByRole("textbox", { name: "메시지" }),
      ).toBeInViewport();
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= window.innerWidth,
        ),
      ).toBe(true);
    });
  }
});

test("같은 도구의 승인 줄은 한 묶음으로 접히고 묶음에서 건마다 또는 한꺼번에 승인한다", async ({
  page,
}) => {
  const four = LABELS.map((name, index) => labelAction(index, name));
  const others = (from: number, toolName: string, title: string) =>
    LABELS.map((name, index) =>
      labelAction(from + index, name, { toolName, title }),
    );
  const every = others(10, "every_label", "모두 될 라벨");
  const failing = others(20, "failing_label", "실패할 라벨");
  let release!: () => void;
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  const { state, reads } = await openWithMany(page, "승인 묶음 검사", [
    ...four,
    ...every,
    ...failing,
  ]);
  const calls = await routeDecisions(
    page,
    state,
    () => null,
    (actionId) => (actionId === four[1].actionId ? held : null),
  );
  const groupOf = (title: string) =>
    page.getByTestId("approval-group").filter({ hasText: title });
  /** 앞 단계 뒤에 보낸 요청만 돌려준다. */
  const newCalls = () => calls.splice(0);

  await test.step("묶음은 접힌 채 건마다 첫 인자만 보이고, 펼치면 건마다 카드가 보인다", async () => {
    const group = groupOf("라벨 만들기");
    await expect(group.getByTestId("approval-group-summary")).toHaveText(
      LABELS.join(", "),
    );
    await expect(group.getByTestId("approval-card")).toHaveCount(0);
    await expect(group.getByTestId("approval-approve-all")).toHaveCount(0);
    const toggle = group.getByTestId("approval-group-toggle");
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    await expect(group.getByTestId("approval-card")).toHaveCount(4);
    await expect(group.getByTestId("approval-group-summary")).toHaveCount(0);
    await toggle.click();
    await expect(group.getByTestId("approval-card")).toHaveCount(0);
  });

  await test.step("묶음 안에서 건마다 승인하고 거절하며 펼친 상태가 남고, 보내는 동안 모두 승인을 막고, 마지막 한 건은 한 장의 카드가 된다", async () => {
    const group = groupOf("라벨 만들기");
    await group.getByTestId("approval-group-toggle").click();
    const items = group.getByTestId("approval-card");

    await items.nth(1).getByTestId("approval-approve").click();
    await expect(group.getByTestId("approval-approve-all")).toBeDisabled();
    release();
    await expect(group).toHaveAttribute("data-count", "3");
    await expect(group.getByTestId("approval-approve-all")).toBeEnabled();
    await expect(items).toHaveCount(3);
    await items.nth(1).getByTestId("approval-reject").click();
    await expect(group).toHaveAttribute("data-count", "2");
    await expect(
      group.getByTestId("approval-args").locator("dd").first(),
    ).toHaveText("업무");
    await expect(
      group.getByTestId("approval-args").nth(1).locator("dd").first(),
    ).toHaveText("뉴스레터");

    await items.first().getByTestId("approval-reject").click();
    await expect(group).toHaveCount(0);
    const last = cardOf(page, four[3].actionId);
    await expect(last).toContainText("라벨 만들기");
    await expect(
      last.getByTestId("approval-args").locator("dd").first(),
    ).toHaveText("뉴스레터");

    expect(newCalls()).toEqual([
      { actionId: four[1].actionId, kind: "approve", body: {} },
      { actionId: four[2].actionId, kind: "reject", body: null },
      { actionId: four[0].actionId, kind: "reject", body: null },
    ]);
  });

  await test.step("모두 승인은 펼친 묶음에서 건마다 차례로 승인하고 카드를 치운다", async () => {
    const group = groupOf("모두 될 라벨");
    await group.getByTestId("approval-group-toggle").click();
    await group.getByTestId("approval-approve-all").click();

    await expect(group).toHaveCount(0);
    for (const { actionId } of every)
      await expect(cardOf(page, actionId)).toHaveCount(0);
    await expect(page.getByTestId("approval-bulk-error")).toHaveCount(0);
    expect(newCalls()).toEqual(
      every.map(({ actionId }) => ({ actionId, kind: "approve", body: {} })),
    );
  });

  await test.step("모두 승인 중 요청이 실패하면 멈추고 오류를 보이며 목록을 다시 읽는다", async () => {
    let failed = 0;
    await page.route(
      `**/api/connector-actions/${failing[1].actionId}/approve`,
      (route: Route) => {
        failed += 1;
        return route.fulfill({ status: 500, json: { code: "" } });
      },
    );
    const group = groupOf("실패할 라벨");
    await group.getByTestId("approval-group-toggle").click();
    const before = reads.count;

    await group.getByTestId("approval-approve-all").click();

    await expect(page.getByTestId("approval-bulk-error")).toHaveText(
      "요청을 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
    );
    await expect.poll(() => reads.count).toBeGreaterThan(before);
    await expect(group).toHaveAttribute("data-count", "3");
    expect(newCalls().map((call) => call.actionId)).toEqual([
      failing[0].actionId,
    ]);
    expect(failed).toBe(1);
  });
});

/** 두 단추가 같은 높이와 폭(1px 이내)이고 44px 이상이며 거절이 왼쪽인지 본다. */
async function expectTwinButtons(reject: Locator, approve: Locator) {
  const rejectBox = (await reject.boundingBox())!;
  const approveBox = (await approve.boundingBox())!;
  expect(Math.abs(rejectBox.width - approveBox.width)).toBeLessThanOrEqual(1);
  expect(Math.abs(rejectBox.height - approveBox.height)).toBeLessThanOrEqual(1);
  expect(rejectBox.height).toBeGreaterThanOrEqual(44);
  expect(rejectBox.x).toBeLessThan(approveBox.x);
}

const LONG_LINES = Array.from({ length: 40 }, (_, index) => `줄 ${index}`);

test("승인 카드는 긴 인자가 넘치지 않고 두 단추의 크기가 같으며, 가려지거나 열지 못한 줄은 승인을 막는다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  const raw = `{"body":"${LONG_LINES.join("\n")}`;
  /** 카드 안에 스크롤 영역이 없다. */
  const fullyOpen = async (args: Locator) =>
    expect(
      await args.evaluate((element) => ({
        scrolls: element.scrollHeight > element.clientHeight,
        overflowY: getComputedStyle(element).overflowY,
        maxHeight: getComputedStyle(element).maxHeight,
      })),
    ).toEqual({ scrolls: false, overflowY: "visible", maxHeight: "none" });
  const noSideScroll = async (args: Locator) =>
    expect(
      await args.evaluate(
        (element) => element.scrollWidth <= element.clientWidth,
      ),
    ).toBe(true);
  /** 승인 단추 없이 그만두기만 있다. */
  const rejectOnly = async (card: Locator) => {
    await expect(card.getByTestId("approval-approve")).toHaveCount(0);
    await expect(card.getByTestId("approval-reject")).toBeEnabled();
  };
  await checkShown(page, "승인 카드 배치와 경계 검사", [
    {
      name: "긴 본문 뒤의 인자까지 모두 펼친다",
      action: action({
        grantAllowed: false,
        argsJson: JSON.stringify({
          subject: "회의록",
          body: LONG_LINES.join("\n"),
          to: "friend@example.com",
          bcc: "other@example.com",
        }),
      }),
      check: async (card) => {
        const args = card.getByTestId("approval-args");
        await expect(args.locator("dt")).toHaveText([
          "subject",
          "body",
          "to",
          "bcc",
        ]);
        await expect(args.getByText("friend@example.com")).toBeVisible();
        // 펼친 카드가 화면보다 길어도 첫 인자와 끝 인자, 승인 단추에 모두 닿을 수 있다.
        for (const reachable of [
          args.locator("dt").first(),
          args.getByText("other@example.com"),
          card.getByTestId("approval-approve"),
        ]) {
          await reachable.scrollIntoViewIfNeeded();
          await expect(reachable).toBeInViewport();
        }
        await fullyOpen(args);
      },
    },
    {
      name: "JSON 으로 읽히지 않는 긴 원문도 모두 펼친다",
      action: action({ grantAllowed: false, argsJson: raw }),
      check: async (card) => {
        const args = card.getByTestId("approval-args");
        await expect(args).toHaveText(raw);
        await fullyOpen(args);
      },
    },
    {
      name: "펼친 긴 키와 값은 가로로 넘치지 않는다",
      action: action({
        grantAllowed: false,
        argsJson: JSON.stringify({
          ["k".repeat(120)]: "a".repeat(600),
          body: LONG_LINES.join("\n"),
          to: "friend@example.com",
        }),
      }),
      check: async (card) => {
        const args = card.getByTestId("approval-args");
        await expect(args.getByText("friend@example.com")).toBeVisible();
        await noSideScroll(args);
        await fullyOpen(args);
      },
    },
    {
      name: "상시 허락을 줄 수 있는 줄은 길면 카드 안에서 세로로만 스크롤한다",
      action: action({
        title: `메모 쓰기 ${"가".repeat(80)}`,
        argsJson: JSON.stringify({
          ["k".repeat(120)]: "a".repeat(2000),
          nested: { deep: "b".repeat(300) },
          lines: LONG_LINES,
        }),
      }),
      check: async (card) => {
        const args = card.getByTestId("approval-args");
        await expect(args).toBeVisible();
        await noSideScroll(args);
        expect(
          await args.evaluate(
            (element) => element.scrollHeight > element.clientHeight,
          ),
        ).toBe(true);
      },
    },
    {
      name: "인자 값의 HTML 과 마크다운은 글자 그대로 보인다",
      action: action({
        argsJson: JSON.stringify({ body: "<b>굵게</b> **굵게**" }),
      }),
      check: async (card) => {
        await expect(card.locator("dd")).toHaveText("<b>굵게</b> **굵게**");
        await expect(card.locator("dd").locator("b, strong")).toHaveCount(0);
      },
    },
    {
      name: "인자 표시 이름의 HTML 은 요소를 만들지 않는다",
      action: action({ argLabels: { title: "<b>제목</b>" } }),
      check: async (card) => {
        await expect(card.locator("dt")).toHaveText(["<b>제목</b>", "count"]);
        await expect(card.locator("dt b")).toHaveCount(0);
      },
    },
    {
      name: "접은 인자는 「자세히」 를 눌러야 보인다",
      action: labelAction(0, "업무"),
      check: async (card) => {
        const folded = card.getByTestId("approval-args-folded");
        await expect(folded).toBeHidden();
        await expect(card.getByTestId("approval-args-empty")).toBeHidden();
        await card.getByTestId("approval-args-more").locator("summary").click();
        await expect(folded).toBeVisible();
        await expect(card.getByTestId("approval-args-empty")).toBeVisible();
      },
    },
    {
      name: "가려진 내용이 있는 줄은 까닭을 보이고 그만두기만 남긴다",
      action: action({
        argsJson: JSON.stringify({ token: "[가림]" }),
        hiddenArgs: true,
      }),
      check: async (card) => {
        await expect(
          card.getByTestId("approval-hidden-args-reason"),
        ).toContainText("가려진 칸(token)이 있어 승인할 수 없어요.");
        await rejectOnly(card);
        // 하나 남은 단추가 단추 줄의 폭을 채운다.
        const reject = (await card
          .getByTestId("approval-reject")
          .boundingBox())!;
        const row = (await card
          .getByTestId("approval-decision")
          .boundingBox())!;
        expect(Math.abs(reject.width - row.width)).toBeLessThanOrEqual(1);
        expect(reject.height).toBeGreaterThanOrEqual(44);
      },
    },
    {
      name: "실행하는 중인 줄은 단추가 없다",
      action: action({ status: "EXECUTING" }),
      check: async (card) => {
        await expect(card.getByRole("status")).toHaveText("실행하는 중이에요");
        await expect(card.getByRole("button")).toHaveCount(0);
      },
    },
    {
      name: "브라우저 차례를 기다리는 줄은 승인 단추가 없다",
      action: action({ browserQueue: { state: "QUEUED", ahead: 1 } }),
      check: async (card) => {
        await expect(card.getByTestId("approval-browser-queue")).toBeVisible();
        await expect(card.getByRole("button", { name: /승인/ })).toHaveCount(0);
      },
    },
    ...(
      [
        ["금융", financialAction(0, { financial: null })],
        [
          "주문서",
          checkoutAction({ checkout: checkout({ available: false }) }),
        ],
        [
          "값이 어긋난 금융",
          financialAction(0, { financial: financial({ available: false }) }),
        ],
      ] as const
    ).map(([what, row]) => ({
      name: `요약을 열지 못한 ${what} 줄은 거절만 남긴다`,
      action: row,
      check: async (card: Locator) => {
        await expect(
          card.getByTestId("approval-financial-unavailable"),
        ).toBeVisible();
        await rejectOnly(card);
      },
    })),
    {
      name: "구매 카드는 상품과 합계를 크게, 초록 띠 아래에 두 단추를 보인다",
      action: checkoutAction(),
      check: async (card) => {
        const title = card.getByTestId("approval-checkout-title");
        await expect(title).toHaveText("합성 상품");
        await expect(title).toHaveCSS("font-weight", "600");
        const total = card.getByTestId("approval-checkout-total");
        await expect(total).toHaveText("25,000원");
        expect(
          await total.evaluate((node) =>
            parseFloat(getComputedStyle(node).fontSize),
          ),
        ).toBeGreaterThanOrEqual(24);
        const band = card.getByTestId("approval-checkout-band");
        await expect(band).toContainText("결제는 직접 해 주세요");
        const reject = card.getByTestId("approval-reject");
        const approve = card.getByTestId("approval-approve");
        await expect(reject).toHaveText("그만두기");
        await expect(approve).toHaveText("주문서까지 채우기");
        await expectTwinButtons(reject, approve);
        // 띠는 단추 위에 있다.
        expect((await band.boundingBox())!.y).toBeLessThan(
          (await approve.boundingBox())!.y,
        );
        // 폭을 스스로 바꿔 찍으므로 한 번만 남긴다.
        if (testInfo.project.name === "desktop")
          await shoot(page, testInfo, "approval-checkout", card);
      },
    },
    {
      name: "금융 매수 카드는 띠 없이 매수 주문 넣기를 보인다",
      action: financialAction(0),
      check: async (card) => {
        const approve = card.getByTestId("approval-approve");
        await expect(approve).toHaveText("매수 주문 넣기");
        await expect(approve).toBeEnabled();
        await expect(card.getByTestId("approval-checkout-band")).toHaveCount(0);
        await expect(card).not.toContainText("결제는 직접");
        await expectTwinButtons(card.getByTestId("approval-reject"), approve);
      },
    },
    {
      name: "허락 값이 켜진 옛 승인 줄에도 그만두기와 승인만 보인다",
      action: action({ grantAllowed: true, conversationGrantAllowed: true }),
      check: async (card) => {
        const reject = card.getByTestId("approval-reject");
        const approve = card.getByTestId("approval-approve");
        await expect(reject).toHaveText("그만두기");
        await expect(approve).toHaveText("승인");
        await expect(card.getByRole("button")).toHaveCount(2);
        await expectTwinButtons(reject, approve);
      },
    },
  ]);
  await expectNoSideScroll(page);
});
