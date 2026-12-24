import { shoot } from "./warm-screenshot.ts";
import { expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { progressLine } from "./helpers.ts";
import { readFileSync } from "node:fs";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

const ACTION_ID = "0f0e0d0c-0b0a-4908-8706-050403020100";
const TOOL_NAME = "write_note";
const PRODUCED_CATALOG = JSON.parse(
  readFileSync(
    new URL(
      "../../../test/resources/connector-argument-catalog.json",
      import.meta.url,
    ),
    "utf8",
  ),
);
const MASKED_DTO = JSON.parse(
  readFileSync(
    new URL(
      "../../../test/resources/connector-argument-masked-action.json",
      import.meta.url,
    ),
    "utf8",
  ),
);

type Action = Record<string, unknown> & { status: string };

function action(overrides: Record<string, unknown> = {}): Action {
  return {
    actionId: ACTION_ID,
    connectorId: "demo-notes",
    toolName: TOOL_NAME,
    title: "메모 쓰기",
    risk: "WRITE",
    status: "PENDING",
    argsJson: JSON.stringify({ title: "장보기", count: 3 }),
    resultText: null,
    errorCode: null,
    createdAt: "2026-09-30T12:00:00Z",
    expiresAt: "2026-10-01T12:00:00Z",
    grantAllowed: true,
    hiddenArgs: false,
    ...overrides,
  };
}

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

/** 승인 줄 하나가 있는 대화를 연다. */
async function openWith(page: Page, label: string, first: Action) {
  const conversationId = await createConversation(page, label);
  const state = { actions: [first] };
  await holdEvents(page, conversationId);
  const reads = await routeActions(page, conversationId, () => state.actions);
  await page.goto(`/chat/${conversationId}`);
  // 승인 카드는 패널을 열지 않아도 대화 흐름에 보인다(사용자 2026-12-03).
  return { conversationId, state, reads };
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
  await test.step("실행했는지 모르는 줄은 승인 단추 없이 안내와 「확인했어요」 를 보이고, 누르면 확인 요청이 가고 다시 읽어도 카드가 없다", async () => {
    const { state, reads } = await openWith(
      page,
      "알 수 없음 검사",
      action({ status: "UNKNOWN" }),
    );
    let acknowledged = 0;
    await page.route(
      `**/api/connector-actions/${ACTION_ID}/acknowledge`,
      (route: Route) => {
        acknowledged += 1;
        state.actions = [
          action({ status: "UNKNOWN", acknowledgedAt: "2026-12-01T00:00:00Z" }),
        ];
        return route.fulfill({ json: state.actions[0] });
      },
    );

    const card = page.getByTestId("approval-card");
    await expect(card.getByRole("status")).toHaveText(
      "실행했는지 알 수 없어요. 그 서비스에서 확인한 뒤 「확인했어요」를 눌러 주세요. 다시 실행하지 않아요.",
    );
    await expect(card.getByTestId("approval-approve")).toHaveCount(0);
    await expect(card.getByTestId("approval-reject")).toHaveCount(0);
    await expect(card.getByTestId("approval-grant")).toHaveCount(0);
    await expect(card.getByTestId("approval-dismiss")).toHaveCount(0);

    await card.getByTestId("approval-acknowledge").click();
    await expect(page.getByTestId("approval-list")).toHaveCount(0);
    expect(acknowledged).toBe(1);

    // 새로 고쳐 확인한 줄을 다시 읽어도 카드로 그리지 않는다.
    const before = reads.count;
    // 할 일이 없으면 할 일 탭도 없으므로 탭을 열지 않고 다시 읽은 것만 기다린다.
    await page.reload();
    await expect.poll(() => reads.count).toBeGreaterThan(before);
    await expect(page.getByTestId("approval-list")).toHaveCount(0);
  });

  await test.step("승인과 거절은 요청을 한 번씩 보내고 카드를 치우며, 실행하지 않고 끝난 승인은 실행하지 못했어요 카드로 남는다", async () => {
    await startNextCondition(page);
    const [approved, rejected, unexecuted] = LABELS.slice(0, 3).map(
      (name, index) => labelAction(index, name, { toolName: `label_${index}` }),
    );
    const { state } = await openWithMany(page, "승인과 거절 검사", [
      approved,
      rejected,
      unexecuted,
    ]);
    const calls = await routeDecisions(page, state, (actionId) =>
      actionId === unexecuted.actionId
        ? { status: "REJECTED", errorCode: "not_executable" }
        : null,
    );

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
        page
          .getByTestId("unexecuted-approval")
          .getByTestId("unexecuted-reason"),
      ).toHaveText("실행하지 못했어요");
      await expect(page.getByTestId("approval-approve")).toHaveCount(0);
      await expect(page.getByText("not_executable")).toHaveCount(0);
    });
    expect(calls).toEqual([
      { actionId: approved.actionId, kind: "approve", body: {} },
      { actionId: rejected.actionId, kind: "reject", body: null },
      { actionId: unexecuted.actionId, kind: "approve", body: {} },
    ]);
  });

  await test.step("금융 주문 줄을 대화 흐름에서 승인하고 거절해도 같은 서버 경로로 한 번씩만 보낸다", async () => {
    await startNextCondition(page);
    const { state } = await openWithMany(page, "금융 할 일 경로 검사", [
      financialAction(0),
      financialAction(1),
    ]);
    const calls = await routeDecisions(page, state);
    // 화면이 보내는 쓰기 요청을 모두 센다. 승인과 거절 말고 다른 쓰기가 섞이지 않아야 한다.
    const writes: string[] = [];
    page.on("request", (request) => {
      const url = new URL(request.url());
      if (request.method() !== "GET" && url.pathname.startsWith("/api/"))
        writes.push(`${request.method()} ${url.pathname}`);
    });
    const [first, second] = [financialAction(0), financialAction(1)].map(
      (item) => item.actionId as string,
    );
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

    expect(calls).toEqual([
      { actionId: first, kind: "approve", body: {} },
      { actionId: second, kind: "reject", body: null },
    ]);
    expect(writes).toEqual([
      `POST /api/connector-actions/${first}/approve`,
      `POST /api/connector-actions/${second}/reject`,
    ]);
  });

  await test.step("이미 처리된 줄을 승인하거나 확인하면 문구를 보이고 목록을 다시 읽는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    const waiting = labelAction(0, "업무");
    const unknown = labelAction(1, "가족", { status: "UNKNOWN" });
    const { reads } = await openWithMany(page, "이미 처리됨 검사", [
      waiting,
      unknown,
    ]);
    await page.route("**/api/connector-actions/*/*", (route: Route) =>
      route.fulfill({
        status: 409,
        json: { code: "CONNECTOR_ACTION_NOT_PENDING", message: "raw upstream" },
      }),
    );
    for (const [name, row, button] of [
      ["승인", waiting, "approval-approve"],
      ["결과를 모르는 줄의 확인", unknown, "approval-acknowledge"],
    ] as const)
      await test.step(name, async () => {
        const card = cardOf(page, row.actionId);
        await expect(card).toBeVisible();
        const before = reads.count;
        await card.getByTestId(button).click();
        await expect(card.getByRole("alert")).toHaveText(
          "이미 처리된 요청이에요.",
        );
        await expect(page.getByText("raw upstream")).toHaveCount(0);
        await expect.poll(() => reads.count).toBeGreaterThan(before);
      });
  });

  await test.step("승인 줄이 없는 대화에는 카드 자리가 없고, 승인 사건이 오면 목록을 다시 읽어 셈에 더하고 카드를 대화 맨 아래에 보인다", async () => {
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
        await route.fulfill({ json: created ? [action()] : [] });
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
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    await expect(
      page.getByTestId("message-scroll").getByTestId("approval-card"),
    ).toContainText("메모 쓰기");
  });
});

/** 라벨 만들기 승인 줄이다. 운영에서 본 모양처럼 값이 빈 인자와 원 이름 인자를 함께 싣는다. */
function labelAction(
  index: number,
  name: string,
  overrides: Record<string, unknown> = {},
): Action {
  return action({
    actionId: `0f0e0d0c-0b0a-4908-8706-0504030201${String(index).padStart(2, "0")}`,
    connectorId: "gmail",
    toolName: "create_label",
    title: "라벨 만들기",
    argsJson: JSON.stringify({
      name,
      label_list_visibility: "labelShow",
      message_list_visibility: "show",
      background_color: "",
      text_color: "",
    }),
    ...overrides,
  });
}

const LABELS = ["업무", "가족", "영수증", "뉴스레터"];

/** 승인 줄 여럿이 있는 대화를 연다. `turns` 만큼 질문을 더 보내 메시지 목록이 넘치게 한다. */
async function openWithMany(
  page: Page,
  label: string,
  actions: Action[],
  turns = 0,
) {
  const conversationId = await createConversation(page, label);
  for (let index = 0; index < turns; index += 1) {
    const sent = await page.request.post("/api/chat", {
      data: {
        conversationId,
        text: `${label} ${index}번째 물음`,
        agentCode: "browser",
      },
    });
    expect(sent.ok()).toBeTruthy();
  }
  const state = { actions };
  await holdEvents(page, conversationId);
  const reads = await routeActions(page, conversationId, () => state.actions);
  await page.goto(`/chat/${conversationId}`);
  // 승인 카드는 패널을 열지 않아도 대화 흐름에 보인다(사용자 2026-12-03).
  return { conversationId, state, reads };
}

/**
 * 승인과 거절 요청을 대역한다. 받은 줄은 끝난 상태로 바꿔 돌려주고, 요청의 순서와 본문을 남긴다.
 * `outcome` 이 값을 주면 그 줄은 그 상태로 끝난다. `held` 가 풀릴 때까지 응답을 붙잡아 둔다.
 */
async function routeDecisions(
  page: Page,
  state: { actions: Action[] },
  outcome: (actionId: string) => Partial<Action> | null = () => null,
  held: Promise<void> = Promise.resolve(),
) {
  const calls: { actionId: string; kind: string; body: unknown }[] = [];
  await page.route("**/api/connector-actions/*/*", async (route: Route) => {
    const [actionId, kind] = new URL(route.request().url()).pathname
      .split("/")
      .slice(-2);
    calls.push({ actionId, kind, body: route.request().postDataJSON() });
    await held;
    const status = kind === "approve" ? "SUCCEEDED" : "REJECTED";
    state.actions = state.actions.map((item) =>
      item.actionId === actionId
        ? { ...item, status, ...outcome(actionId) }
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
  await test.step("모두 승인 중 실행했다고 볼 수 없는 결과가 오면 나머지를 보내지 않는다", async () => {
    const { state } = await openWithMany(
      page,
      "모두 승인 결과 모름 검사",
      LABELS.map((name, index) => labelAction(index, name)),
    );
    const calls: string[] = [];
    await page.route("**/api/connector-actions/*/approve", (route: Route) => {
      const actionId = new URL(route.request().url()).pathname
        .split("/")
        .at(-2)!;
      calls.push(actionId);
      state.actions = state.actions.map((item) =>
        item.actionId === actionId ? { ...item, status: "UNKNOWN" } : item,
      );
      return route.fulfill({
        json: state.actions.find((item) => item.actionId === actionId),
      });
    });
    const group = page.getByTestId("approval-group");
    await group.getByTestId("approval-group-toggle").click();

    await group.getByTestId("approval-approve-all").click();

    await expect(page.getByTestId("approval-bulk-error")).toHaveText(
      "한 건이 끝나지 않아 나머지는 승인하지 않았어요. 남은 건을 확인해 주세요.",
    );
    expect(calls).toHaveLength(1);
    await expect(
      page
        .getByTestId("approval-card")
        .filter({ hasText: "실행했는지 알 수 없어요" }),
    ).toHaveCount(1);
    await expect(group).toHaveAttribute("data-count", "3");
  });

  await test.step("모두 승인 중 묶음이 한 장이 되어도 남은 줄의 단추는 막혀 있다", async () => {
    await startNextCondition(page);
    const { state } = await openWithMany(page, "모두 승인 한 장 검사", [
      labelAction(0, "업무"),
      labelAction(1, "가족"),
    ]);
    const ids = state.actions.map((item) => item.actionId);
    let release!: () => void;
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route(
      "**/api/connector-actions/*/approve",
      async (route: Route) => {
        const actionId = new URL(route.request().url()).pathname
          .split("/")
          .at(-2)!;
        if (actionId === ids[1]) await held;
        state.actions = state.actions.map((item) =>
          item.actionId === actionId ? { ...item, status: "SUCCEEDED" } : item,
        );
        return route.fulfill({
          json: state.actions.find((item) => item.actionId === actionId),
        });
      },
    );
    await page.getByTestId("approval-group-toggle").click();

    await page.getByTestId("approval-approve-all").click();

    await expect(page.getByTestId("approval-group")).toHaveCount(0);
    const card = page.getByTestId("approval-card");
    await expect(card).toHaveCount(1);
    await expect(card.getByTestId("approval-approve")).toBeDisabled();
    await expect(card.getByTestId("approval-reject")).toBeDisabled();
    await expect(card.getByTestId("approval-grant")).toHaveCount(0);
    release();
    await expect(page.getByTestId("approval-list")).toHaveCount(0);
  });

  await test.step("모두 승인하면 안 되는 줄이 섞인 묶음에는 모두 승인이 없다", async () => {
    await startNextCondition(page);
    const mixed = [
      ["상시 허락을 닫은 도구", { grantAllowed: false }],
      ["되돌리기 어려운 도구", { risk: "DESTRUCTIVE" }],
      ["위험도를 모르는 줄", { risk: null }],
      ["가려진 인자가 있는 줄", { hiddenArgs: true }],
    ] as const;
    await openWithMany(
      page,
      "모두 승인 제외 검사",
      mixed.flatMap(([, overrides], index) => [
        labelAction(index * 2, "업무", { toolName: `mixed_${index}` }),
        labelAction(index * 2 + 1, "가족", {
          ...overrides,
          toolName: `mixed_${index}`,
        }),
      ]),
    );
    const groups = page.getByTestId("approval-group");
    await expect(groups).toHaveCount(mixed.length);
    for (const [index, [name]] of mixed.entries())
      await test.step(name, async () => {
        const group = groups.nth(index);
        await group.getByTestId("approval-group-toggle").click();
        await expect(group.getByTestId("approval-card")).toHaveCount(2);
        await expect(group.getByTestId("approval-approve-all")).toHaveCount(0);
      });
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
        4,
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
      await expect(page.getByTestId("assistant-message")).toHaveCount(5);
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
  await test.step("같은 도구의 승인 줄만 한 묶음으로 접히고 펼치면 건마다 인자가 보인다", async () => {
    await openWithMany(page, "승인 묶음 검사", [
      ...LABELS.map((name, index) => labelAction(index, name)),
      action({ title: "메모 쓰기" }),
      // 같은 도구라도 실행 중인 줄과 도구 이름이 없는 줄은 묶지 않는다.
      labelAction(5, "영수증", { status: "EXECUTING" }),
      labelAction(6, "뉴스레터", { toolName: null }),
      labelAction(7, "학교", { toolName: null }),
    ]);

    const group = page.getByTestId("approval-group");
    await expect(group).toHaveCount(1);
    await expect(group).toHaveAttribute("data-count", "4");
    await expect(group).toContainText("라벨 만들기");
    await expect(group).toContainText("4건");
    await expect(group.getByTestId("approval-group-summary")).toHaveText(
      "업무, 가족, 영수증, 뉴스레터",
    );
    await expect(group.getByTestId("approval-card")).toHaveCount(0);
    await expect(group.getByTestId("approval-approve-all")).toHaveCount(0);
    // 다른 도구의 줄 하나, 실행 중인 줄 하나, 이름 없는 줄 둘은 묶음 밖에 한 장씩 남는다.
    await expect(
      page
        .getByTestId("approval-list")
        .locator(":scope > [data-testid=approval-card]"),
    ).toHaveCount(4);

    const toggle = group.getByTestId("approval-group-toggle");
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    const items = group.getByTestId("approval-card");
    await expect(items).toHaveCount(4);
    for (const [index, name] of LABELS.entries()) {
      await expect(
        items.nth(index).getByTestId("approval-args").locator("dd").first(),
      ).toHaveText(name);
    }
    await expect(group.getByTestId("approval-group-summary")).toHaveCount(0);

    await toggle.click();
    await expect(group.getByTestId("approval-card")).toHaveCount(0);
  });

  await test.step("묶음 안에서 건마다 승인하고 거절하며 펼친 상태가 남고, 보내는 동안 모두 승인을 막고, 마지막 한 건은 한 장의 카드가 된다", async () => {
    await startNextCondition(page);
    const { state } = await openWithMany(
      page,
      "묶음 한 건씩 검사",
      LABELS.map((name, index) => labelAction(index, name)),
    );
    const ids = state.actions.map((item) => item.actionId);
    let release!: () => void;
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    const calls = await routeDecisions(page, state, () => null, held);
    const group = page.getByTestId("approval-group");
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
    const last = page.getByTestId("approval-card");
    await expect(last).toContainText("라벨 만들기");
    await expect(
      last.getByTestId("approval-args").locator("dd").first(),
    ).toHaveText("뉴스레터");

    expect(calls).toEqual([
      { actionId: ids[1], kind: "approve", body: {} },
      { actionId: ids[2], kind: "reject", body: null },
      { actionId: ids[0], kind: "reject", body: null },
    ]);
  });

  await test.step("모두 승인은 펼친 묶음에서 건마다 차례로 승인하고 카드를 치운다", async () => {
    await startNextCondition(page);
    const { state } = await openWithMany(
      page,
      "모두 승인 검사",
      LABELS.map((name, index) => labelAction(index, name)),
    );
    const ids = state.actions.map((item) => item.actionId);
    const calls = await routeDecisions(page, state);
    const group = page.getByTestId("approval-group");
    await group.getByTestId("approval-group-toggle").click();

    await group.getByTestId("approval-approve-all").click();

    await expect(page.getByTestId("approval-list")).toHaveCount(0);
    expect(calls).toEqual(
      ids.map((actionId) => ({
        actionId,
        kind: "approve",
        body: {},
      })),
    );
  });

  await test.step("모두 승인 중 요청이 실패하면 멈추고 오류를 보이며 목록을 다시 읽는다", async () => {
    await startNextCondition(page);
    const { state, reads } = await openWithMany(
      page,
      "모두 승인 실패 검사",
      LABELS.map((name, index) => labelAction(index, name)),
    );
    const ids = state.actions.map((item) => item.actionId);
    const calls: string[] = [];
    await page.route("**/api/connector-actions/*/approve", (route: Route) => {
      const actionId = new URL(route.request().url()).pathname
        .split("/")
        .at(-2)!;
      calls.push(actionId);
      if (actionId === ids[1])
        return route.fulfill({ status: 500, json: { code: "" } });
      state.actions = state.actions.map((item) =>
        item.actionId === actionId ? { ...item, status: "SUCCEEDED" } : item,
      );
      return route.fulfill({
        json: state.actions.find((item) => item.actionId === actionId),
      });
    });
    const group = page.getByTestId("approval-group");
    await group.getByTestId("approval-group-toggle").click();
    const before = reads.count;

    await group.getByTestId("approval-approve-all").click();

    await expect(page.getByTestId("approval-bulk-error")).toHaveText(
      "요청을 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
    );
    expect(calls).toEqual([ids[0], ids[1]]);
    await expect.poll(() => reads.count).toBeGreaterThan(before);
    await expect(group).toHaveAttribute("data-count", "3");
  });
});

/** 합성 값으로 만든 금융 요약이다. */
function financial(overrides: Record<string, unknown> = {}) {
  return {
    available: true,
    accountSeq: "7",
    operation: "CREATE",
    symbol: "TESTCO",
    market: "US",
    currency: "USD",
    side: "BUY",
    quantity: null,
    orderAmount: "12.5",
    price: null,
    orderType: "MARKET",
    timeInForce: "DAY",
    orderId: null,
    normalization: [],
    ...overrides,
  };
}

function financialAction(
  index: number,
  overrides: Record<string, unknown> = {},
): Action {
  return action({
    actionId: `0f0e0d0c-0b0a-4908-8706-0504030202${String(index).padStart(2, "0")}`,
    connectorId: "tossinvest",
    toolName: "create_order",
    title: "주문 넣기",
    risk: "FINANCIAL",
    grantAllowed: false,
    conversationGrantAllowed: false,
    argsJson: JSON.stringify({ v: 1, tool: "create_order" }),
    financial: financial(),
    ...overrides,
  });
}

/** 주문서 준비 줄(구매)의 카드 요약. 합성 값이다. */
function checkout(overrides: Record<string, unknown> = {}) {
  return {
    available: true,
    title: "합성 상품",
    store: "합성몰",
    options: [{ name: "색", value: "검정" }],
    quantity: 2,
    itemAmountKrw: 22000,
    shippingFeeKrw: 3000,
    expectedTotalKrw: 25000,
    regionalExtraFee: false,
    url: "https://smartstore.naver.com/shop/products/1",
    ...overrides,
  };
}

function checkoutAction(overrides: Record<string, unknown> = {}): Action {
  return action({
    actionId: "0f0e0d0c-0b0a-4908-8706-050403020399",
    connectorId: "naver-shopping",
    toolName: "fill_checkout",
    title: "주문서 채우기",
    risk: "PURCHASE",
    grantAllowed: false,
    conversationGrantAllowed: false,
    argsJson: JSON.stringify({ checkout: 1 }),
    checkout: checkout(),
    ...overrides,
  });
}

/** 두 단추가 같은 높이와 폭(1px 이내)이고 44px 이상이며 거절이 왼쪽인지 본다. */
async function expectTwinButtons(reject: Locator, approve: Locator) {
  const rejectBox = (await reject.boundingBox())!;
  const approveBox = (await approve.boundingBox())!;
  expect(Math.abs(rejectBox.width - approveBox.width)).toBeLessThanOrEqual(1);
  expect(Math.abs(rejectBox.height - approveBox.height)).toBeLessThanOrEqual(1);
  expect(rejectBox.height).toBeGreaterThanOrEqual(44);
  expect(rejectBox.x).toBeLessThan(approveBox.x);
}

/** 메일 플러그인이 선언한 인자 이름이다. 실제 Python 카탈로그가 낸 값이다. */
const MAIL_LABELS = PRODUCED_CATALOG.find(
  (entry: { id: string }) => entry.id === "gmail",
).tools.send_message.arg_labels;

const LONG_LINES = Array.from({ length: 40 }, (_, index) => `줄 ${index}`);

test("승인 카드는 인자와 금융, 주문서 요약을 빠짐없이 보이고 열지 못하면 승인을 막는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("승인 카드는 인자를 선언한 이름과 서버가 준 글자 그대로 보인다", async () => {
    const raw = '{"body":"<b>굵게</b> **잘린 글…';
    const filterId = "ANe1BmhXxP8kq3Lr0sT9vUwYzA2bC4dE6fG8hJ";
    await checkShown(page, "승인 카드 인자 검사", [
      {
        name: "제목과 위험도, 인자의 키와 값을 보이고 내부 값은 보이지 않는다",
        action: action(),
        check: async (card) => {
          await expect(card).toHaveAttribute("data-status", "PENDING");
          await expect(card).toContainText("메모 쓰기");
          await expect(card).toContainText("쓰기");
          await expect(card).toContainText(
            "에이전트가 이 동작을 하려고 해요. 내용을 확인해 주세요.",
          );
          await expect(card.locator("dt")).toHaveText(["title", "count"]);
          await expect(card.locator("dd")).toHaveText(["장보기", "3"]);
          await expect(card).not.toContainText(TOOL_NAME);
          await expect(card).not.toContainText("0f0e0d0c");
        },
      },
      {
        name: "실제 Python 카탈로그의 메일 인자 이름과 선언 밖 충돌 키를 구분한다",
        action: action({
          argLabels: MAIL_LABELS,
          grantAllowed: false,
          argsJson: JSON.stringify({
            to: "friend@example.com",
            "받는 사람": "모델이 보낸 키",
            "받는 사람 (to)": "병기한 이름과 같은 키",
            "받는 사람 (to) [1]": "",
            subject: "합성 제목",
            cc: "",
          }),
        }),
        check: async (card) => {
          await expect(card.locator("dt")).toHaveText([
            "받는 사람 (to) [2]",
            "받는 사람 (받는 사람)",
            "받는 사람 (to) [3]",
            "제목",
          ]);
          await expect(card.locator("dd")).toHaveText([
            "friend@example.com",
            "모델이 보낸 키",
            "병기한 이름과 같은 키",
            "합성 제목",
          ]);
          await expect(card.getByTestId("approval-args-empty")).toHaveText(
            "비어 있는 항목: 받는 사람 (to) [1], 참조",
          );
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
        name: "비밀처럼 보이는 키의 값도 화면이 가리지 않는다",
        action: action({
          argsJson: JSON.stringify({
            password_hint: "첫 반려동물 이름",
            api_token: "[가림]",
          }),
        }),
        check: async (card) => {
          await expect(card.locator("dd")).toHaveText([
            "첫 반려동물 이름",
            "[가림]",
          ]);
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
        name: "JSON 으로 읽히지 않는 인자는 원문 그대로 보인다",
        action: action({ argsJson: raw }),
        check: async (card) => {
          const args = card.getByTestId("approval-args");
          await expect(args).toHaveText(raw);
          await expect(args.locator("b, strong, dt")).toHaveCount(0);
        },
      },
      {
        name: "식별자로 선언해 가리지 않은 긴 id 는 그대로 보이고 승인할 수 있다",
        action: action({
          grantAllowed: false,
          hiddenArgs: false,
          argsJson: JSON.stringify({ filter_id: filterId }),
        }),
        check: async (card) => {
          await expect(card.getByTestId("approval-args")).toContainText(
            filterId,
          );
          await expect(card.getByTestId("approval-hidden-args")).toHaveCount(0);
          await expect(card.getByTestId("approval-approve")).toBeEnabled();
        },
      },
      {
        name: "제목을 선언하지 않은 줄은 원래 도구 이름을 보인다",
        action: action({
          title: "이름 없는 동작",
          toolName: "delete_note",
          grantAllowed: false,
        }),
        check: async (card) => {
          await expect(
            card.getByRole("heading", { name: "delete_note" }),
          ).toBeVisible();
          await expect(card.getByText("이름 없는 동작")).toHaveCount(0);
          await expect(card.getByTestId("approval-approve")).toBeVisible();
        },
      },
      {
        name: "상시 허락을 닫은 줄은 빈 인자를 빼고 모두 펼치며 빈 인자의 이름도 보인다",
        action: labelAction(0, "업무", { grantAllowed: false }),
        check: async (card) => {
          await expect(
            card.getByTestId("approval-args").locator("dt"),
          ).toHaveText([
            "name",
            "label_list_visibility",
            "message_list_visibility",
          ]);
          await expect(card.getByTestId("approval-args-more")).toHaveCount(0);
          await expect(card.getByTestId("approval-args-empty")).toBeVisible();
          await expect(card.getByTestId("approval-args-empty")).toHaveText(
            "비어 있는 항목: background_color, text_color",
          );
        },
      },
      {
        name: "상시 허락을 줄 수 있는 줄은 짧은 인자 둘만 위에 보이고 나머지는 자세히에 접는다",
        action: labelAction(0, "업무"),
        check: async (card) => {
          const args = card.getByTestId("approval-args");
          await expect(args.locator("dt")).toHaveText([
            "name",
            "label_list_visibility",
          ]);
          await expect(args.locator("dd")).toHaveText(["업무", "labelShow"]);
          const summary = card
            .getByTestId("approval-args-more")
            .locator("summary");
          await expect(summary).toHaveText("자세히 (3개)");
          await expect(card.getByTestId("approval-args-folded")).toBeHidden();
          await expect(card.getByTestId("approval-args-empty")).toBeHidden();
          await summary.click();
          await expect(
            card.getByTestId("approval-args-folded").locator("dt"),
          ).toHaveText(["message_list_visibility"]);
          await expect(card.getByTestId("approval-args-empty")).toHaveText(
            "비어 있는 항목: background_color, text_color",
          );
        },
      },
    ]);
  });

  await test.step("긴 인자를 펼친 카드는 가로로 넘치지 않고, 상시 허락을 닫은 줄은 스크롤 영역 없이 모두 펼친다", async () => {
    await startNextCondition(page);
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
    await checkShown(page, "승인 카드 펼침 검사", [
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
    ]);
    await expectNoSideScroll(page);
  });

  await test.step("승인할 수 없는 줄에는 승인 단추가 없고 까닭과 할 수 있는 일만 보인다", async () => {
    await startNextCondition(page);
    /** 승인 단추 없이 그만두기만 있다. */
    const rejectOnly = async (card: Locator) => {
      await expect(card.getByTestId("approval-approve")).toHaveCount(0);
      await expect(card.getByTestId("approval-reject")).toBeEnabled();
    };
    await checkShown(page, "승인할 수 없는 줄 검사", [
      {
        name: "가려진 내용이 있는 줄은 가려진 칸과 할 일을 보인다",
        action: action({
          grantAllowed: true,
          hiddenArgs: true,
          argsJson: JSON.stringify({
            filter_id: "[가림]",
            body: "회의록입니다 [가림]",
            to: "friend@example.com",
          }),
        }),
        check: async (card) => {
          await expect(
            card.getByTestId("approval-hidden-args-reason"),
          ).toHaveText(
            "가려진 칸(filter_id, body)이 있어 승인할 수 없어요. 비밀값처럼 보이는 글은 [가림] 으로 바뀌고, 사람이 다 읽지 못한 요청은 실행하지 않아요.",
          );
          await expect(
            card.getByTestId("approval-hidden-args-next"),
          ).toHaveText(
            "그만둔 뒤 에이전트에게 그 부분을 빼거나 풀어 쓰게 해 주세요. 가려진 것이 지우거나 바꿀 대상의 id 라면 플러그인이 그 칸을 식별자로 선언해야 하니 관리자에게 알려 주세요.",
          );
          await rejectOnly(card);
        },
      },
      {
        name: "메일 본문 이름과 가림 안내는 표시만 바꾼다",
        action: action({
          argLabels: MAIL_LABELS,
          grantAllowed: false,
          hiddenArgs: true,
          argsJson: JSON.stringify({
            subject: "합성 제목",
            body: "[가림]",
            "[가림]": "[가림]",
            bcc: [],
          }),
        }),
        check: async (card) => {
          await expect(card.locator("dt")).toHaveText([
            "제목",
            "본문",
            "[가림]",
          ]);
          await expect(
            card.getByTestId("approval-hidden-args-reason"),
          ).toContainText("가려진 칸(본문, [가림])");
          await expect(card.getByTestId("approval-args-empty")).toHaveText(
            "비어 있는 항목: 숨은 참조",
          );
          await rejectOnly(card);
        },
      },
      {
        name: "실제 Java 가림 DTO 는 원래 키 없이 보인다",
        action: MASKED_DTO,
        check: async (card) => {
          await expect(card.locator("dt")).toHaveText(["범위", "[가림]"]);
          await expect(
            card.getByTestId("approval-hidden-args-reason"),
          ).toContainText("가려진 칸([가림])");
          await rejectOnly(card);
        },
      },
      {
        name: "병기 뒤 충돌한 제목은 가림 안내와 빈 항목에도 같은 이름을 쓴다",
        action: action({
          argLabels: MAIL_LABELS,
          grantAllowed: false,
          hiddenArgs: true,
          argsJson: JSON.stringify({
            to: "[가림]",
            "받는 사람": "값",
            "받는 사람 (to)": "",
          }),
        }),
        check: async (card) => {
          await expect(card.locator("dt")).toHaveText([
            "받는 사람 (to) [1]",
            "받는 사람 (받는 사람)",
          ]);
          await expect(
            card.getByTestId("approval-hidden-args-reason"),
          ).toContainText("가려진 칸(받는 사람 (to) [1])");
          await expect(card.getByTestId("approval-args-empty")).toHaveText(
            "비어 있는 항목: 받는 사람 (to) [2]",
          );
        },
      },
      {
        name: "실행하는 중인 줄은 단추 없이 상태만 보인다",
        action: action({ status: "EXECUTING" }),
        check: async (card) => {
          await expect(card.getByRole("status")).toHaveText(
            "실행하는 중이에요",
          );
          await expect(card.getByRole("button")).toHaveCount(0);
        },
      },
      {
        name: "사람 화면에서 멈춰 기다리는 줄은 마치고 알려 달라는 안내만 보인다",
        action: action({ status: "WAITING" }),
        check: async (card) => {
          await expect(card.getByRole("status")).toContainText(
            "사람이 할 화면(로그인 같은)에서 멈췄어요",
          );
          await expect(card.getByTestId("approval-approve")).toHaveCount(0);
          await expect(card.getByTestId("approval-reject")).toHaveCount(0);
        },
      },
      {
        name: "브라우저 차례를 기다리는 줄은 단추 없이 끝나면 바로 실행한다고 보인다",
        action: action({ browserQueue: { state: "QUEUED", ahead: 1 } }),
        check: async (card) => {
          await expect(card.getByTestId("approval-browser-queue")).toHaveText(
            "다른 작업이 브라우저를 쓰는 중이에요. 끝나면 바로 실행해요",
          );
          await expect(card.getByRole("button", { name: /승인/ })).toHaveCount(
            0,
          );
        },
      },
      {
        name: "브라우저를 너무 오래 기다린 줄은 다시 승인하라는 글과 승인 단추를 보인다",
        action: action({ browserQueue: { state: "GAVE_UP", ahead: 0 } }),
        check: async (card) => {
          await expect(card.getByTestId("approval-browser-queue")).toHaveText(
            "브라우저를 쓸 수 없어 실행하지 못했어요. 다시 승인해 주세요",
          );
          await expect(card.getByTestId("approval-approve")).toBeVisible();
        },
      },
    ]);
  });

  await test.step("금융과 주문서 줄은 요약을 보이고, 요약을 열지 못하면 승인 단추 없이 거절만 남긴다", async () => {
    await startNextCondition(page);
    /** 요약을 열지 못해 그만두기만 할 수 있다. */
    const unavailable = async (card: Locator, what: string) => {
      await expect(
        card.getByTestId("approval-financial-unavailable"),
      ).toHaveText(
        `${what} 열지 못해 승인할 수 없어요. 그만두기만 할 수 있어요.`,
      );
      await expect(card.getByTestId("approval-financial")).toHaveCount(0);
      await expect(card.getByTestId("approval-checkout")).toHaveCount(0);
      await expect(card.getByTestId("approval-args")).toHaveCount(0);
      await expect(card.getByTestId("approval-approve")).toHaveCount(0);
      await expect(card.getByTestId("approval-reject")).toBeEnabled();
    };
    await checkShown(page, "금융과 주문서 요약 검사", [
      {
        name: "금융 줄은 계좌 순번과 종목, 방향, 금액과 통화를 보인다",
        action: financialAction(0, {
          financial: financial({
            normalization: [
              { field: "orderType", before: null, after: "MARKET" },
              { field: "symbol", before: "testco", after: "TESTCO" },
            ],
          }),
        }),
        check: async (card) => {
          const summary = card.getByTestId("approval-financial");
          for (const text of [
            "계좌 순번",
            "7",
            "TESTCO (US)",
            "매수",
            "시장가",
            "12.5 USD",
            "입력을 이렇게 바꿨어요",
            "orderType: 없음 → MARKET",
            "symbol: testco → TESTCO",
          ])
            await expect(summary).toContainText(text);
          await expect(summary).not.toContainText("주문 번호");
          await expect(card.getByTestId("approval-args")).toHaveCount(0);
          await expect(
            card.getByTestId("approval-financial-unavailable"),
          ).toHaveCount(0);
          await expect(card.getByTestId("approval-approve")).toBeEnabled();
        },
      },
      {
        name: "금융 취소 줄은 주문 번호와 주문 취소를 보인다",
        action: financialAction(0, {
          toolName: "cancel_order",
          financial: financial({
            operation: "CANCEL",
            orderId: "ORDER-1",
            orderAmount: null,
            quantity: "3",
            price: "9.75",
            orderType: "LIMIT",
            side: "SELL",
          }),
        }),
        check: async (card) => {
          const summary = card.getByTestId("approval-financial");
          for (const text of [
            "주문 취소",
            "ORDER-1",
            "매도",
            "지정가",
            "3주",
            "9.75 USD",
          ])
            await expect(summary).toContainText(text);
        },
      },
      {
        name: "금융 표시 블록을 연 줄은 그 내용을 보이고 승인할 수 있다",
        action: financialAction(0, {
          toolName: "cancel_conditional_order",
          financial: null,
          display: {
            available: true,
            title: "조건주문 취소",
            scope: [{ label: "계좌", value: "7" }],
            rows: [{ label: "목표 수익률 (%)", value: "3.5" }],
            notices: [
              {
                tone: "warning",
                text: "취소하면 토스가 이 조건을 더 감시하지 않아요",
              },
            ],
          },
        }),
        check: async (card) => {
          const display = card.getByTestId("approval-prepared-display");
          for (const text of [
            "조건주문 취소",
            "계좌",
            "7",
            "3.5",
            "더 감시하지 않아요",
          ])
            await expect(display).toContainText(text);
          await expect(card.getByTestId("approval-approve")).toHaveCount(1);
          await expect(card.getByTestId("approval-reject")).toHaveCount(1);
        },
      },
      {
        name: "금융 표시 블록을 열지 못한 줄은 거절만 남긴다",
        action: financialAction(0, {
          toolName: "cancel_conditional_order",
          financial: null,
          display: { available: false },
        }),
        check: (card) => unavailable(card, "주문 내용을"),
      },
      {
        name: "요약을 열지 못한 금융 줄은 거절만 남긴다",
        action: financialAction(0, {
          financial: financial({ available: false }),
        }),
        check: (card) => unavailable(card, "주문 내용을"),
      },
      {
        name: "요약이 빠진 금융 줄은 거절만 남긴다",
        action: financialAction(0, { financial: null }),
        check: (card) => unavailable(card, "주문 내용을"),
      },
      {
        name: "실행 중인 금융 줄은 요약을 열지 못해도 상태만 보인다",
        action: financialAction(0, {
          status: "EXECUTING",
          financial: financial({ available: false }),
        }),
        check: async (card) => {
          await expect(card).toContainText("실행하는 중이에요");
          await expect(card.getByTestId("approval-financial")).toHaveCount(0);
          await expect(
            card.getByTestId("approval-financial-unavailable"),
          ).toHaveCount(0);
          await expect(card.getByTestId("approval-args")).toHaveCount(0);
        },
      },
      {
        name: "주문서 줄은 상품과 금액, 지역 추가 배송비 별도를 보이고 배송지와 결제 수단 칸이 없다",
        action: checkoutAction(),
        check: async (card) => {
          const summary = card.getByTestId("approval-checkout");
          for (const text of [
            "합성 상품",
            "합성몰",
            "옵션 · 색",
            "검정",
            "2개",
            "22,000원",
          ])
            await expect(summary).toContainText(text);
          await expect(
            card.getByTestId("approval-checkout-shipping"),
          ).toContainText("3,000원 (지역 추가 배송비 별도)");
          await expect(
            card.getByTestId("approval-checkout-total"),
          ).toContainText("25,000원");
          await expect(summary).not.toContainText("배송지");
          await expect(summary).not.toContainText("결제 수단");
          await expect(card.getByTestId("approval-args")).toHaveCount(0);
          await expect(card.getByTestId("approval-approve")).toBeEnabled();
        },
      },
      {
        name: "요약을 열지 못한 주문서 줄은 거절만 남긴다",
        action: checkoutAction({ checkout: checkout({ available: false }) }),
        check: (card) => unavailable(card, "주문서 내용을"),
      },
    ]);
  });

  await test.step("360px 에서 승인 단추 둘은 같은 크기이고, 막힌 줄은 그만두기 하나가 단추 줄의 폭을 채운다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.setViewportSize({ width: 360, height: 780 });
    await checkShown(page, "승인 단추 묶음 검사", [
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
          await expect(card.getByTestId("approval-checkout-band")).toHaveCount(
            0,
          );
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
      {
        name: "승인할 수 없는 줄은 그만두기가 단추 줄의 폭을 채운다",
        action: action({
          argsJson: JSON.stringify({ token: "[가림]" }),
          hiddenArgs: true,
        }),
        check: async (card) => {
          await expect(card.getByTestId("approval-approve")).toHaveCount(0);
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
    ]);
  });
});
