import { taskCardFixture } from "./task-card-fixture.ts";
import { clippedText } from "./clipped-text.ts";
import { expect, setSession, test } from "./fixtures.ts";
import {
  clickAndWaitForResponse,
  isolatedUser,
  settingsButton,
} from "./helpers.ts";
import {
  LARGE_TEXT_WAYS,
  largeTextProblems,
  type LargeTextWay,
} from "./large-text.ts";
import { messagePages, sliceMessages } from "./message-pages.ts";
import { horizontalOverflow } from "./screens.ts";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 메인 내비게이션의 「할 일」 곳과 점, 「할 일」 보드의 대기, 진행 중, 완료 세 열, 「대화에서 보기」 진입을 본다
 * (docs/features/chat/todo-screen/spec.md 의 REQ1-REQ5, docs/features/agent/work-tree/spec.md 의 REQ5-REQ8).
 *
 * <p>할 일은 실제 Control Plane 에 저장한다. 작업 트리와 완료한 일 응답은 대역으로 준다. 무엇이 작업과 줄이 되는지는 backend 통합 테스트
 * (`WorkTreeServiceTest`, `FinishedWorkServiceTest`)가, 응답마다 카드와 줄에 보이는 글과 단추, 다시 읽는 때는
 * `test/node/todo-board.test.ts` 가 본다. 휴대폰 폭은 스펙대로 360px 로 줄여 본다.
 */

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

const PLACE_LABELS = ["대화", "할 일", "보관함", "연결"];
const SHOPPING = {
  code: "shopping",
  name: "쇼핑 담당",
  icon: null,
  color: null,
};

function places(page: Page): Locator {
  return page.getByRole("navigation", { name: "주요 화면" });
}

function todoPlace(page: Page): Locator {
  return places(page).getByRole("link", { name: /^할 일/ });
}

function openSection(page: Page): Locator {
  return page.getByTestId("todo-waiting");
}

function runningSection(page: Page): Locator {
  return page.getByTestId("todo-running");
}

function finishedSection(page: Page): Locator {
  return page.getByTestId("todo-finished");
}

async function addFollowUp(page: Page, title: string): Promise<string> {
  const created = await page.request.post("/api/follow-ups", {
    data: { title, dueAt: null, waiting: false },
  });
  expect(created.ok(), await created.text()).toBeTruthy();
  return ((await created.json()) as { id: string }).id;
}

function detail(extra: Record<string, unknown> = {}) {
  return {
    result: null,
    errorCode: null,
    dueAt: null,
    target: null,
    acknowledgeNotice: null,
    ask: null,
    lines: [],
    members: [],
    ...extra,
  };
}

function finished(
  key: string,
  kind: string,
  day: string,
  extra: Record<string, unknown> = {},
) {
  return {
    key,
    kind,
    state: "DONE",
    finishedAt: `${day}T03:00:00Z`,
    day,
    title: key,
    agent: null,
    detail: detail(),
    chat: null,
    files: [],
    ...extra,
  };
}

/** 완료한 일 읽기다. `before` 가 붙은 더 보기 요청도 같은 경로라 경로 이름으로 고른다 */
function isFinishedWork(url: URL): boolean {
  return url.pathname === "/api/finished-work";
}

async function routeFinished(page: Page, items: unknown[]) {
  await page.route(isFinishedWork, (route: Route) =>
    route.fulfill({
      json: {
        today: "2026-12-04",
        from: "2026-11-28",
        to: "2026-12-04",
        earlier: false,
        items,
      },
    }),
  );
}

test("실패한 카드가 접혀 있어도 원래 부탁과 확인된 실패 까닭이 보인다", async ({
  page,
  context,
}, testInfo) => {
  await setSession(context, isolatedUser(testInfo, "todo-failed-goal"));
  await routeFinished(page, [
    finished("task:failed", "TASK", "2026-12-04", {
      title: "청구서 세 건을 조회해 줘",
      state: "FAILED",
      agent: SHOPPING,
      detail: detail({
        errorCode: "HERMES_RUN_TIMEOUT",
        lines: [
          {
            kind: "AGENT",
            title: "누르기",
            target: "example.com",
            state: "FAILED",
            finishedAt: "2026-12-04T03:00:00Z",
          },
        ],
      }),
    }),
  ]);
  await page.goto("/todo");
  const row = finishedSection(page).getByTestId("finished-row");
  await expect(row).toContainText("청구서 세 건을 조회해 줘");
  await expect(row.getByTestId("finished-state")).toHaveText("실패");
  await expect(row.getByTestId("finished-failure-reason")).toHaveText(
    "응답을 기다리다 시간이 다 됐어요",
  );
  await expect(row).not.toContainText("누르기");
  await row.getByRole("button").click();
  await expect(row.getByTestId("finished-detail")).toContainText(
    "응답을 기다리다 시간이 다 됐어요",
  );
  await expect(row.getByTestId("finished-lines")).toHaveText(
    "example.com · 누르기 · 실패했어요",
  );
});

test("할 일이 생기고 끝나거나 그만두면 점과 묶음이 바뀌고 다른 사용자의 할 일은 보이지도 바뀌지도 않는다 @both", async ({
  page,
  context,
}, testInfo) => {
  // 다른 사용자의 할 일을 먼저 만든다. 아래에서 처음 연 보드가 비어 있어야 한다.
  const owner = isolatedUser(testInfo, "todo-owner");
  await setSession(context, owner);
  const othersId = await addFollowUp(page, "주인만의 할 일");
  await setSession(context, isolatedUser(testInfo, "todo"));

  await test.step("두 폭 모두 네 곳의 둘째가 할 일이고, 열린 할 일이 생기면 점이 붙고 끝내면 오늘 묶음으로 옮겨지며 점이 사라진다", async () => {
    await page.goto("/todo");
    await expect(places(page).getByRole("link")).toHaveText(PLACE_LABELS);
    await expect(todoPlace(page)).toHaveAttribute("aria-current", "page");
    await expect(
      page.getByRole("heading", { name: "할 일", level: 1 }),
    ).toBeVisible();
    await expect(openSection(page)).toContainText("기다리는 일이 없어요");
    await expect(page.getByText("주인만의 할 일")).toHaveCount(0);
    await expect(finishedSection(page)).toContainText(
      "최근 7일 동안 끝난 일이 없어요",
    );
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(0);
    if (testInfo.project.name === "mobile") {
      for (const link of await page
        .locator("nav[data-tab-bar]")
        .getByRole("link")
        .all())
        expect(
          (await link.boundingBox())!.height,
          "탭 높이",
        ).toBeGreaterThanOrEqual(44);
    }

    await openSection(page)
      .getByRole("button", { name: "할 일 더하기" })
      .click();
    const dialog = page.getByRole("dialog", { name: "할 일 더하기" });
    await dialog.getByLabel("제목").fill("우유 사기");
    await clickAndWaitForResponse(
      page,
      dialog.getByRole("button", { name: "저장" }),
      "POST",
      /^\/api\/follow-ups$/,
    );
    const card = openSection(page).getByTestId("follow-up-card");
    await expect(card).toHaveText(/우유 사기/);
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(1);
    await expect(todoPlace(page)).toHaveAccessibleName("할 일, 볼 것이 있어요");

    await clickAndWaitForResponse(
      page,
      card.getByRole("button", { name: "하지 않기" }),
      "POST",
      /\/drop$/,
    );
    await expect(openSection(page)).toContainText("기다리는 일이 없어요");
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(0);
    const today = finishedSection(page).getByTestId("finished-day").first();
    await expect(today.getByRole("heading")).toHaveText("오늘");
    await expect(today.getByTestId("finished-row")).toHaveCount(1);
    await expect(today.getByTestId("finished-row")).toContainText("우유 사기");
    await expect(today.getByTestId("finished-state")).toHaveText("하지 않음");

    // 다른 기기에서 더한 할 일은 화면을 다시 열 때 읽는다. 점은 다른 곳으로 옮겨도 남고, 「할 일」 을 누르면 이 화면이 열린다.
    const id = await addFollowUp(page, "약 챙기기");
    await page.reload();
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(1);
    await settingsButton(page).click();
    await expect(page).toHaveURL(/\/settings$/);
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(1);
    await todoPlace(page).click();
    await expect(page).toHaveURL(/\/todo$/);
    await expect(openSection(page).getByTestId("follow-up-card")).toHaveText(
      /약 챙기기/,
    );

    // 결제 할 일이 아닌 할 일의 「지금 하기」 는 실제 Control Plane 이 없는 할 일과 같이 404 로 거절한다.
    const refused = await page.request.post(
      `/api/follow-ups/${id}/resume-payment`,
    );
    expect(refused.status()).toBe(404);
    expect(((await refused.json()) as { code: string }).code).toBe(
      "FOLLOW_UP_NOT_FOUND",
    );

    await clickAndWaitForResponse(
      page,
      openSection(page).getByRole("button", { name: "하지 않기" }),
      "POST",
      /\/drop$/,
    );
    await expect(openSection(page)).toContainText("기다리는 일이 없어요");
    await expect(
      today.getByTestId("finished-row").filter({ hasText: "약 챙기기" }),
    ).toContainText("할 일 · 하지 않음");
  });

  await test.step("다른 사용자의 할 일은 끝내거나 닫을 수 없고 그대로다", async () => {
    for (const action of ["done", "drop"]) {
      const response = await page.request.post(
        `/api/follow-ups/${othersId}/${action}`,
      );
      expect(response.status(), action).toBe(404);
    }

    await setSession(context, owner);
    const rows = (await (await page.request.get("/api/follow-ups")).json()) as {
      id: string;
      title: string;
      status: string;
    }[];
    expect(rows.find((row) => row.id === othersId)).toMatchObject({
      title: "주인만의 할 일",
      status: "OPEN",
    });
  });
});

const SIZE = 80;
type Row = Record<string, unknown> & {
  id: number;
  executionId: number | null;
  replacesMessageId: number | null;
};

/** 실제 질문과 답 줄을 본떠 80줄 기록을 만든다. 짝수 줄은 답이고 실행 번호는 9000 + 줄 번호다. */
async function longHistory(page: Page, conversationId: string): Promise<Row[]> {
  const response = await page.request.get(
    `/api/chat/conversations/${conversationId}/messages/page`,
  );
  expect(response.ok()).toBeTruthy();
  const { messages } = (await response.json()) as { messages: Row[] };
  const user = messages.find((message) => message.role === "USER")!;
  const assistant = messages.find((message) => message.role === "ASSISTANT")!;
  return Array.from({ length: SIZE }, (_, index) => {
    const id = index + 1;
    const answer = id % 2 === 0;
    return {
      ...(answer ? assistant : user),
      id,
      executionId: answer ? 9000 + id : null,
      activity: null,
      replacesMessageId: null,
      reply: null,
      content: `${id}번째 메시지\n\n긴 대화의 한 줄이에요. 화면을 채우려고 문단을 둘 둬요.`,
    };
  });
}

/** 페이지 조회를 기록에서 잘라 준다. 실행 번호 주변(`aroundExecution`)은 그 답의 메시지 주변으로 바꿔 자른다. */
async function servePages(page: Page, conversationId: string, rows: Row[]) {
  const requests: string[] = [];
  await page.route(messagePages(conversationId), async (route: Route) => {
    const url = new URL(route.request().url());
    requests.push(url.search);
    const execution = url.searchParams.get("aroundExecution");
    if (execution !== null) {
      const found = rows.find((row) => row.executionId === Number(execution));
      url.searchParams.delete("aroundExecution");
      url.searchParams.set("around", String(found?.id ?? 0));
    }
    return route.fulfill({ json: sliceMessages(rows, url.toString()) });
  });
  return requests;
}

test("할 일 보드의 세 열은 넓은 화면은 나란히, 휴대폰은 위에서 아래로 놓이고 대화에서 보기는 그 카드와 메시지 자리로 간다 @both", async ({
  page,
}, testInfo) => {
  const created = await page.request.post("/api/chat", {
    data: { text: `할 일 화면 진입 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const conversationId = ((await created.json()) as { conversationId: string })
    .conversationId;
  const rows = await longHistory(page, conversationId);
  const requests = await servePages(page, conversationId, rows);
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) =>
      route.fulfill({
        json: {
          cards: [
            taskCardFixture({
              taskId: 10004,
              answerExecutionId: 9004,
              state: "SUCCEEDED",
              agent: SHOPPING,
              startedAt: "2026-12-04T00:00:00Z",
            }),
          ],
          recheckAt: null,
        },
      }),
  );
  await routeFinished(page, [
    finished("task:10004", "TASK", "2026-12-04", {
      title: null,
      agent: SHOPPING,
      detail: detail({
        lines: [
          {
            kind: "AGENT",
            title: "누르기",
            target: "example.com",
            state: "DONE",
            finishedAt: "2026-12-04T03:00:00Z",
          },
        ],
      }),
      chat: {
        conversationId,
        executionId: 9004,
        messageId: null,
        card: "task:10004",
      },
    }),
    finished("follow-up:q", "FOLLOW_UP", "2026-12-04", {
      title: "질문 자리 할 일",
      chat: { conversationId, executionId: null, messageId: 7, card: null },
    }),
    finished("log:answer", "AGENT", "2026-12-04", {
      title: "답 자리 쓰기",
      detail: detail({
        ask: "허니플로는 우리 크리스마스 케이크 전문점이야. 분류 좀 해줘 ".repeat(
          4,
        ),
      }),
      chat: {
        conversationId,
        executionId: 9006,
        messageId: null,
        card: null,
      },
    }),
  ]);

  await page.route("**/api/work-tree", (route: Route) =>
    route.fulfill({
      json: {
        waiting: [
          work("approval:w1", "APPROVAL", "WAITING", {
            now: nowOf({ wait: "APPROVAL", label: "장바구니 담기" }),
          }),
        ],
        running: [work("work:7", "TASK", "RUNNING")],
      },
    }),
  );
  await page.goto("/todo");
  const waiting = openSection(page);
  const running = runningSection(page);
  const done = finishedSection(page);
  await expect(waiting.getByTestId("work-card")).toBeVisible();
  await expect(running.getByTestId("work-card")).toBeVisible();
  await expect(done.getByTestId("finished-row")).toHaveCount(3);
  const boxes = await Promise.all(
    [waiting, running, done].map(
      async (column) => (await column.boundingBox())!,
    ),
  );
  if (testInfo.project.name === "mobile") {
    expect(boxes[1].y, "진행 중은 대기 아래").toBeGreaterThan(
      boxes[0].y + boxes[0].height - 1,
    );
    expect(boxes[2].y, "완료는 진행 중 아래").toBeGreaterThan(
      boxes[1].y + boxes[1].height - 1,
    );
  } else {
    expect(boxes[1].x, "진행 중은 대기 오른쪽").toBeGreaterThan(
      boxes[0].x + boxes[0].width - 1,
    );
    expect(boxes[2].x, "완료는 진행 중 오른쪽").toBeGreaterThan(
      boxes[1].x + boxes[1].width - 1,
    );
  }

  const task = finishedSection(page).locator('[data-kind="TASK"]');
  await expect(task).not.toContainText("누르기");
  await task.getByRole("button").click();
  await expect(task.getByTestId("finished-lines")).toHaveText(
    "example.com · 누르기 · 했어요",
  );
  await expect(
    task.getByRole("link", { name: "작업 기록 보기" }),
  ).toHaveAttribute("href", "/settings/work-log");
  await task.getByRole("link", { name: "대화에서 보기" }).click();
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(
    places(page).getByRole("link", { name: "대화" }),
  ).toHaveAttribute("aria-current", "page");
  const card = page.locator(
    '[data-testid="task-card"][data-task-key="task:10004"]',
  );
  await expect(card).toBeInViewport();
  await expect(page.locator('[data-message-id="80"]')).not.toBeInViewport();
  expect(
    requests.some((search) => search.includes("aroundExecution=9004")),
  ).toBeTruthy();

  await todoPlace(page).click();
  const question = finishedSection(page).locator('[data-kind="FOLLOW_UP"]');
  await question.getByRole("button").click();
  await question.getByRole("link", { name: "대화에서 보기" }).click();
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(page.locator('[data-message-id="7"]')).toBeInViewport();

  // 카드가 없는 줄은 답 자리로 간다.
  await todoPlace(page).click();
  const write = finishedSection(page).locator('[data-kind="AGENT"]');
  await write.getByRole("button").click();
  // 긴 부탁한 말은 두 줄에서 자른다.
  const ask = write.getByText(/^부탁한 말: 허니플로는/);
  await expect(ask).toBeVisible();
  expect(
    await ask.evaluate(
      (node) =>
        node.clientHeight / parseFloat(getComputedStyle(node).lineHeight),
    ),
  ).toBeLessThanOrEqual(2.1);
  await write.getByRole("link", { name: "대화에서 보기" }).click();
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(page.locator('[data-message-id="6"]')).toBeInViewport();
});

function nowOf(extra: Record<string, unknown> = {}) {
  return {
    wait: null,
    need: null,
    label: null,
    progress: null,
    done: null,
    total: null,
    dueAt: null,
    refusal: null,
    retry: false,
    ...extra,
  };
}

function work(
  key: string,
  kind: string,
  column: string,
  extra: Record<string, unknown> = {},
) {
  return {
    key,
    kind,
    column,
    title: key,
    agent: null,
    changedAt: "2026-12-04T03:00:00Z",
    now: nowOf(),
    steps: [],
    chat: null,
    elsewhere: false,
    ended: false,
    files: [],
    ...extra,
  };
}

// 재고 나면 화면을 되돌리므로, 화면은 한 번만 열고 글자를 키우는 두 가지 길을 이어서 잰다.
test("글자를 200% 로 키우거나 큰 글자 팩을 써도 할 일 보드의 대기와 완료 카드 단추 글자가 360px 에서 잘리지 않고 가로로 넘치지 않는다", async ({
  page,
  context,
}, testInfo) => {
  await setSession(context, isolatedUser(testInfo, "todo-large"));
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await addFollowUp(page, "치과 예약 시간 확인하기");
  await routeFinished(page, [
    finished("장보기 목록 정리", "FOLLOW_UP", "2026-12-04"),
  ]);
  await page.goto("/todo");
  await expect(openSection(page)).toContainText("치과 예약 시간 확인하기");
  await expect(finishedSection(page)).toContainText("장보기 목록 정리");
  for (const way of Object.keys(LARGE_TEXT_WAYS) as LargeTextWay[])
    expect.soft(await largeTextProblems(page, way), way).toEqual([]);
});

test("글자를 200% 로 키운 320px 폭에서 할 일의 두 탭이 대기 수와 상관없이 화면 안에 보이고, 수가 늦게 와도 추천이 밀리지 않는다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 800 });
  let waiting = 0;
  let hold = Promise.resolve();
  await page.route("**/api/work-tree", async (route: Route) => {
    await hold;
    await route.fulfill({
      json: {
        waiting: Array.from({ length: waiting }, (_, index) =>
          work(`approval:w${index}`, "APPROVAL", "WAITING", {
            now: nowOf({ wait: "APPROVAL", label: "장바구니 담기" }),
          }),
        ),
        running: [],
      },
    });
  });
  const recommend = page.getByTestId("todo-tab-recommend");
  const count = page.getByTestId("todo-waiting-count");
  const html = page.locator("html");

  for (const next of [0, 3, 12]) {
    await test.step(`대기 ${next}건`, async () => {
      waiting = next;
      let release = () => {};
      hold = new Promise<void>((resolve) => {
        release = resolve;
      });
      await page.goto("/todo");
      await expect(recommend).toBeVisible();
      await expect(count).toHaveCount(0);
      // 보통 글자에서는 두 탭이 한 줄이다.
      const progress = page.getByTestId("todo-tab-progress");
      expect((await recommend.boundingBox())!.y).toBe(
        (await progress.boundingBox())!.y,
      );

      await html.evaluate(LARGE_TEXT_WAYS["글자 200%"]);
      const before = await recommend.boundingBox();
      release();
      if (next === 0)
        await expect(openSection(page)).toContainText("기다리는 일이 없어요");
      else await expect(count).toContainText(String(next));
      expect(await recommend.boundingBox()).toEqual(before);
      expect(await clippedText(page, '[role="tablist"]')).toEqual([]);
      expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);
    });
  }
});
