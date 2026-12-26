import { taskCardFixture } from "./task-card-fixture.ts";
import { expect, setSession, test } from "./fixtures.ts";
import { clickAndWaitForResponse, isolatedUser } from "./helpers.ts";
import {
  LARGE_TEXT_WAYS,
  largeTextProblems,
  type LargeTextWay,
} from "./large-text.ts";
import { messagePages, sliceMessages } from "./message-pages.ts";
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
 * (`WorkTreeServiceTest`, `FinishedWorkServiceTest`)가 본다. 휴대폰 폭은 스펙대로 360px 로 줄여 본다.
 */

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

const PLACE_LABELS = ["대화", "할 일", "연결", "설정"];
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

async function addFollowUp(
  page: Page,
  title: string,
  dueAt: string | null = null,
): Promise<string> {
  const created = await page.request.post("/api/follow-ups", {
    data: { title, dueAt, waiting: false },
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

test("할 일이 생기고 끝나면 점과 묶음이 바뀌고 결제 할 일은 지금 하기로 이어 간다 @both", async ({
  page,
  context,
}, testInfo) => {
  await test.step("두 폭 모두 네 곳의 둘째가 할 일이고, 열린 할 일이 생기면 점이 붙고 끝내면 오늘 묶음으로 옮겨지며 점이 사라진다", async () => {
    await setSession(context, isolatedUser(testInfo, "todo"));
    await page.goto("/todo");
    await expect(places(page).getByRole("link")).toHaveText(PLACE_LABELS);
    await expect(todoPlace(page)).toHaveAttribute("aria-current", "page");
    await expect(
      page.getByRole("heading", { name: "할 일", level: 1 }),
    ).toBeVisible();
    await expect(openSection(page)).toContainText("기다리는 일이 없어요");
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
      card.getByRole("button", { name: "끝냄" }),
      "POST",
      /\/done$/,
    );
    await expect(openSection(page)).toContainText("기다리는 일이 없어요");
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(0);
    const today = finishedSection(page).getByTestId("finished-day").first();
    await expect(today.getByRole("heading")).toHaveText("오늘");
    await expect(today.getByTestId("finished-row")).toHaveCount(1);
    await expect(today.getByTestId("finished-row")).toContainText("우유 사기");
    await expect(today.getByTestId("finished-state")).toHaveText("끝남");

    // 다른 기기에서 더한 할 일은 화면을 다시 열 때 읽는다. 점은 다른 곳으로 옮겨도 남고, 「할 일」 을 누르면 이 화면이 열린다.
    await addFollowUp(page, "약 챙기기");
    await page.reload();
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(1);
    await places(page).getByRole("link", { name: "설정" }).click();
    await expect(page).toHaveURL(/\/settings$/);
    await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(1);
    await todoPlace(page).click();
    await expect(page).toHaveURL(/\/todo$/);
    await expect(openSection(page).getByTestId("follow-up-card")).toHaveText(
      /약 챙기기/,
    );
  });

  await test.step("결제 할 일 줄만 끝냄 앞에 「지금 하기」 가 있고, 누르면 지금 하기 API 를 부른 뒤 다시 읽으며, 더 이어 갈 수 없는 결제면 안내를 보이고 단추가 빠진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** payment-handoff 스펙 REQ8, DECISION23 의 할 일 줄 단추와 계약의 409, 404 처리가 어긋나면 깨진다. */
    await setSession(context, isolatedUser(testInfo, "todo-pay"));
    const paymentId = await addFollowUp(page, "장보기 결제 마치기");
    const plainId = await addFollowUp(page, "보통 할 일");
    // 결제 할 일은 결제 넘기기를 30분 동안 열지 않아야 생겨, 이 테스트는 칸만 바꿔 준다. 이어 가기는 backend 통합 테스트가 본다.
    let resumable = true;
    let reads = 0;
    await page.route("**/api/follow-ups", async (route: Route) => {
      if (route.request().method() !== "GET") return route.continue();
      reads += 1;
      const response = await route.fetch();
      const rows = (await response.json()) as Record<string, unknown>[];
      return route.fulfill({
        response,
        json: rows.map((row) =>
          row.id === paymentId ? { ...row, paymentResumable: resumable } : row,
        ),
      });
    });
    const answers: number[] = [];
    await page.route(
      `**/api/follow-ups/${paymentId}/resume-payment`,
      (route: Route) => {
        const status = answers.shift() ?? 204;
        if (status === 204) return route.fulfill({ status });
        resumable = false;
        return route.fulfill({
          status,
          json: {
            code: "FOLLOW_UP_STATE_CONFLICT",
            message: "follow-up is not in a state for this action",
          },
        });
      },
    );
    await page.goto("/todo");

    const cards = openSection(page).getByTestId("follow-up-card");
    const payment = cards.filter({ hasText: "장보기 결제 마치기" });
    const plain = cards.filter({ hasText: "보통 할 일" });
    await expect(payment.getByRole("button")).toHaveText([
      "지금 하기",
      "끝냄",
      "그만둠",
      "고치기",
    ]);
    await expect(plain.getByRole("button", { name: "지금 하기" })).toHaveCount(
      0,
    );

    const before = reads;
    await clickAndWaitForResponse(
      page,
      payment.getByRole("button", { name: "지금 하기" }),
      "POST",
      /\/resume-payment$/,
    );
    await expect.poll(() => reads).toBeGreaterThan(before);
    await expect(payment).not.toContainText("결제예요");

    // 그사이 결제가 이어 가거나 끝났으면 서버가 409 로 거절한다. 안내를 보이고 다시 읽어 단추를 뺀다.
    answers.push(409);
    await payment.getByRole("button", { name: "지금 하기" }).click();
    await expect(payment).toContainText("이미 이어 가고 있거나 끝난 결제예요.");
    await expect(
      payment.getByRole("button", { name: "지금 하기" }),
    ).toHaveCount(0);
    await expect(payment.getByRole("button", { name: "끝냄" })).toBeVisible();

    // 결제 할 일이 아닌 할 일은 실제 Control Plane 이 없는 할 일과 같이 404 로 거절한다.
    const refused = await page.request.post(
      `/api/follow-ups/${plainId}/resume-payment`,
    );
    expect(refused.status()).toBe(404);
    expect(((await refused.json()) as { code: string }).code).toBe(
      "FOLLOW_UP_NOT_FOUND",
    );
  });

  await test.step("결제 할 일의 「지금 하기」 는 업데이트 중이면 그 글을 보이고 단추를 남기며, 성공하면 다시 읽을 때까지 단추를 막고, 할 일이 지워졌으면 다시 읽어 카드를 뺀다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** payment-handoff 설계 「화면(PR3)」 의 지금 하기 실패 처리(503, 404)와 성공 뒤 두 번 누르기 막기가 어긋나면 깨진다. */
    await setSession(context, isolatedUser(testInfo, "todo-pay-fail"));
    const paymentId = await addFollowUp(page, "장보기 결제 마치기");
    // 결제 할 일은 결제 넘기기를 30분 동안 열지 않아야 생겨, 이 테스트는 칸만 바꿔 준다.
    let gone = false;
    let hold: Promise<void> | null = null;
    await page.route("**/api/follow-ups", async (route: Route) => {
      if (route.request().method() !== "GET") return route.continue();
      if (hold) await hold;
      const response = await route.fetch();
      const rows = (await response.json()) as Record<string, unknown>[];
      return route.fulfill({
        response,
        json: rows
          .filter((row) => !(gone && row.id === paymentId))
          .map((row) =>
            row.id === paymentId ? { ...row, paymentResumable: true } : row,
          ),
      });
    });
    const answers: number[] = [];
    await page.route(
      `**/api/follow-ups/${paymentId}/resume-payment`,
      (route: Route) => {
        const status = answers.shift() ?? 204;
        if (status === 204) return route.fulfill({ status });
        if (status === 404) gone = true;
        return route.fulfill({
          status,
          json:
            status === 404
              ? { code: "FOLLOW_UP_NOT_FOUND", message: "follow-up not found" }
              : {
                  code: "SERVICE_UPDATING",
                  message: "the service is updating",
                },
        });
      },
    );
    await page.goto("/todo");

    const cards = openSection(page).getByTestId("follow-up-card");
    const payment = cards.filter({ hasText: "장보기 결제 마치기" });
    const resume = payment.getByRole("button", { name: "지금 하기" });
    await expect(resume).toBeEnabled();

    // 서버가 업데이트 중이면 그 글을 보이고, 다시 누를 수 있게 단추를 남긴다.
    answers.push(503);
    await resume.click();
    await expect(payment).toContainText(
      "업데이트 중이에요. 잠시 뒤 다시 보내 주세요.",
    );
    await expect(resume).toBeEnabled();

    // 성공하면 다시 읽은 할 일이 올 때까지 단추를 막는다.
    let release = () => {};
    hold = new Promise((resolve) => {
      release = resolve;
    });
    await clickAndWaitForResponse(page, resume, "POST", /\/resume-payment$/);
    await expect(payment.getByRole("button", { name: "끝냄" })).toBeDisabled();
    await expect(payment.getByRole("button").first()).toBeDisabled();
    hold = null;
    release();
    await expect(resume).toBeEnabled();
    await expect(payment).not.toContainText("업데이트 중이에요");

    // 그사이 할 일이 지워졌으면 서버가 404 로 거절한다. 다시 읽어 카드를 뺀다.
    answers.push(404);
    await resume.click();
    await expect(payment).toHaveCount(0);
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

test("할 일 보드는 세 열로 보이고 대화의 자리로 이어지며 다른 사용자의 것은 막는다 @both", async ({
  page,
  context,
}, testInfo) => {
  await test.step("대화에서 보기는 받지 않은 앞 기록의 답을 받아 열고 그 아래 맡긴 일 카드로 가며, 질문 메시지 자리와 카드 없는 답 자리로도 간다", async () => {
    const created = await page.request.post("/api/chat", {
      data: { text: `할 일 화면 진입 ${Date.now()}`, agentCode: "browser" },
    });
    expect(created.ok()).toBeTruthy();
    const conversationId = (
      (await created.json()) as { conversationId: string }
    ).conversationId;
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
        chat: {
          conversationId,
          executionId: 9006,
          messageId: null,
          card: null,
        },
      }),
    ]);

    await page.goto("/todo");
    const task = finishedSection(page).locator('[data-kind="TASK"]');
    await task.getByRole("button").click();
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
    await write.getByRole("link", { name: "대화에서 보기" }).click();
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    await expect(page.locator('[data-message-id="6"]')).toBeInViewport();
  });

  await test.step("보드는 대기, 진행 중, 완료 세 열이고 넓은 화면은 나란히, 휴대폰은 위에서 아래로 놓으며 카드마다 종류와 제목, 지금 단계 한 줄을 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await setSession(context, isolatedUser(testInfo, "todo"));
    await routeWorkTree(page, () => ({
      waiting: [
        work("approval:w1", "APPROVAL", "WAITING", {
          title: "장바구니 담기",
          now: nowOf({ wait: "APPROVAL", label: "장바구니 담기" }),
        }),
        work("handoff:h1", "HANDOFF", "WAITING", {
          title: "쿠팡",
          now: nowOf({ wait: "HANDOFF", need: "login", label: "쿠팡" }),
          elsewhere: true,
        }),
      ],
      running: [
        work("work:7", "TASK", "RUNNING", {
          title: "이사 준비",
          agent: SHOPPING,
          now: nowOf({
            progress: {
              text: "상자를 찾고 있어요",
              toolName: null,
              connector: null,
            },
            done: 1,
            total: 3,
          }),
          steps: [
            stepOf({
              kind: "SUBTASK",
              title: "상자 찾기",
              agent: SHOPPING,
              state: "RUNNING",
              text: "세 곳을 봤어요",
            }),
            stepOf({
              kind: "SUBTASK",
              title: "용달 예약",
              agent: SHOPPING,
              state: "SUCCEEDED",
            }),
          ],
          chat: {
            conversationId: "0190f5b4-0000-7000-8000-000000000001",
            executionId: 77,
            messageId: null,
            card: "work:7",
          },
        }),
      ],
    }));
    await routeFinished(page, []);
    await page.goto("/todo");

    const waiting = openSection(page);
    const running = runningSection(page);
    const done = finishedSection(page);
    await expect(waiting.getByRole("heading", { level: 2 })).toHaveText(
      "대기 2",
    );
    await expect(running.getByRole("heading", { level: 2 })).toHaveText(
      "진행 중 1",
    );
    await expect(done.getByRole("heading", { level: 2 })).toHaveText("완료 0");
    await expect(done).toContainText("최근 7일 동안 끝난 일이 없어요");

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

    const approval = waiting.locator(
      '[data-testid="work-card"][data-key="approval:w1"]',
    );
    await expect(approval.getByTestId("work-kind")).toHaveText("승인할 일");
    await expect(approval).toContainText("장바구니 담기");
    await expect(approval.getByTestId("work-now")).toHaveText(
      "승인을 기다려요",
    );
    // 카드는 끌어 옮기지 않는다(work-tree 스펙 REQ8).
    await expect(approval).not.toHaveAttribute("draggable", "true");
    // 승인 단추는 보드에 없다. 승인은 대화 흐름의 카드에서 한다(work-tree 스펙 DECISION11).
    await expect(
      approval.getByRole("button", { name: "승인", exact: true }),
    ).toHaveCount(0);

    // 기본 대화 밖의 대기 작업은 「대화에서 보기」 대신 다른 대화 줄 안내다.
    const login = waiting.locator('[data-key="handoff:h1"]');
    await expect(login.getByTestId("work-kind")).toHaveText("로그인할 일");
    await login.getByRole("button", { name: /쿠팡/ }).click();
    await expect(login.getByTestId("work-elsewhere")).toHaveText(
      "대화 맨 아래 다른 대화 줄에서 열 수 있어요",
    );
    await expect(
      login.getByRole("link", { name: "대화에서 보기" }),
    ).toHaveCount(0);

    const task = running.locator('[data-key="work:7"]');
    await expect(task.getByTestId("work-kind")).toHaveText("맡긴 일");
    await expect(task.getByTestId("work-now")).toHaveText(
      "3개 중 1개 끝남 · 상자를 찾고 있어요",
    );
    await task.getByRole("button", { name: /이사 준비/ }).click();
    await expect(
      task.getByTestId("work-steps").getByRole("listitem"),
    ).toHaveText([
      /쇼핑 담당 · 상자 찾기 · 진행 중이에요\s*세 곳을 봤어요/,
      "쇼핑 담당 · 용달 예약 · 끝났어요",
    ]);
    await expect(
      task.getByRole("link", { name: "대화에서 보기" }),
    ).toHaveAttribute(
      "href",
      "/chat/0190f5b4-0000-7000-8000-000000000001?at=77&card=work%3A7",
    );
  });

  await test.step("다른 사용자의 할 일은 보이지 않고 끝냄, 그만둠, 고치기가 거절되며 그 할 일은 그대로다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const owner = isolatedUser(testInfo, "todo-owner");
    await setSession(context, owner);
    const id = await addFollowUp(page, "주인만의 할 일");

    await setSession(context, isolatedUser(testInfo, "todo-other"));
    await page.goto("/todo");
    await expect(openSection(page)).toContainText("기다리는 일이 없어요");
    await expect(page.getByText("주인만의 할 일")).toHaveCount(0);
    for (const action of ["done", "drop"]) {
      const response = await page.request.post(
        `/api/follow-ups/${id}/${action}`,
      );
      expect(response.status(), action).toBe(404);
    }
    const patched = await page.request.patch(`/api/follow-ups/${id}`, {
      data: { title: "바꿈", dueAt: null, waiting: false },
    });
    expect(patched.status()).toBe(404);

    await setSession(context, owner);
    const rows = (await (await page.request.get("/api/follow-ups")).json()) as {
      id: string;
      title: string;
      status: string;
    }[];
    expect(rows.find((row) => row.id === id)).toMatchObject({
      title: "주인만의 할 일",
      status: "OPEN",
    });
  });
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

function stepOf(extra: Record<string, unknown> = {}) {
  return {
    kind: "APPROVAL",
    title: null,
    text: null,
    state: null,
    need: null,
    agent: null,
    actionId: null,
    refusal: null,
    retry: false,
    question: null,
    answered: false,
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

/** 작업 트리 읽기를 대역한다. `current` 가 주는 응답을 돌려주고 읽은 횟수를 센다 */
async function routeWorkTree(
  page: Page,
  current: () => { waiting: unknown[]; running: unknown[] },
) {
  const reads = { count: 0 };
  await page.route("**/api/work-tree", (route: Route) => {
    reads.count += 1;
    return route.fulfill({ json: current() });
  });
  return reads;
}

const FAILED_ID = "0f0e0d0c-0b0a-4908-8706-0504030201aa";
const POLICY_ID = "0f0e0d0c-0b0a-4908-8706-0504030201bb";

test("대기 열과 완료 열은 기한과 날짜로 나뉘고 앞 기록을 더 읽으며 읽기 실패를 알린다", async ({
  page,
  context,
}, testInfo) => {
  await test.step("대기 열의 할 일은 열린 할 일만 기한 이른 순으로 보이고, 줄마다 끝냄과 그만둠과 고치기가 있으며 그만두면 오늘 묶음에 그만둠으로 옮겨진다", async () => {
    await setSession(context, isolatedUser(testInfo, "todo"));
    await addFollowUp(page, "기한 없는 일");
    await addFollowUp(page, "나중 기한", "2099-01-02T09:00:00+09:00");
    await addFollowUp(page, "이른 기한", "2099-01-01T09:00:00+09:00");
    // 받아들이기 전 제안은 같은 목록에 오지만 이 화면에 그리지 않는다.
    await page.route("**/api/follow-ups", async (route: Route) => {
      if (route.request().method() !== "GET") return route.continue();
      const response = await route.fetch();
      const rows = (await response.json()) as Record<string, unknown>[];
      return route.fulfill({
        response,
        json: [
          ...rows,
          {
            ...rows[0],
            id: "0190f5b4-0000-7000-8000-0000000000f9",
            title: "받기 전 제안",
            status: "PROPOSED",
          },
        ],
      });
    });
    await page.goto("/todo");

    const cards = openSection(page).getByTestId("follow-up-card");
    await expect(cards).toHaveCount(3);
    await expect(cards.locator("p.font-medium")).toHaveText([
      "이른 기한",
      "나중 기한",
      "기한 없는 일",
    ]);
    await expect(openSection(page)).not.toContainText("받기 전 제안");
    for (const name of ["끝냄", "그만둠", "고치기"])
      await expect(cards.first().getByRole("button", { name })).toBeVisible();

    await clickAndWaitForResponse(
      page,
      cards.first().getByRole("button", { name: "그만둠" }),
      "POST",
      /\/drop$/,
    );
    await expect(cards).toHaveCount(2);
    const row = finishedSection(page).getByTestId("finished-row");
    await expect(row).toContainText("이른 기한");
    await expect(row.getByTestId("finished-state")).toHaveText("그만둠");
    await row.getByRole("button").click();
    await expect(row.getByTestId("finished-detail")).toContainText(
      "그만뒀어요",
    );
    // 화면에서 직접 더한 할 일은 대화에 자리가 없어 「대화에서 보기」 가 없다.
    await expect(row.getByRole("link", { name: "대화에서 보기" })).toHaveCount(
      0,
    );
  });

  await test.step("완료한 일은 날짜 머리로 묶이고 종류와 상태를 보이며, 비서가 한 일과 안의 줄은 다섯 줄을 넘으면 접고 줄을 누르면 펼친다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await setSession(context, isolatedUser(testInfo, "todo"));
    const lines = Array.from({ length: 7 }, (_, i) => ({
      kind: i === 0 ? "APPROVAL" : "AGENT",
      title: i === 0 ? "메일 보내기" : `쓰기 ${i}`,
      target: "Gmail",
      state: "DONE",
      finishedAt: "2026-12-04T02:00:00Z",
    }));
    await routeFinished(page, [
      finished("task:1", "TASK", "2026-12-04", {
        title: null,
        agent: SHOPPING,
        detail: detail({ result: "운동화 세 켤레를 찾았어요.", lines }),
      }),
      finished("approvals:a", "APPROVAL", "2026-12-04", {
        title: "메일 보내기",
        detail: detail({
          target: "Gmail",
          members: [
            { actionId: "a", state: "DONE", label: "a@example.com" },
            { actionId: "b", state: "DONE", label: null },
          ],
        }),
      }),
      ...Array.from({ length: 7 }, (_, i) =>
        finished(`log:${i}`, "AGENT", "2026-12-04", {
          title: `비서 쓰기 ${i}`,
        }),
      ),
      finished("follow-up:f", "FOLLOW_UP", "2026-12-04", {
        state: "DROPPED",
        title: "약 챙기기",
      }),
      finished("approval:u", "APPROVAL", "2026-12-03", {
        state: "UNKNOWN",
        title: "원고 저장",
        detail: detail({
          target: "네이버 블로그",
          acknowledgeNotice: "CONTENT_DRAFT",
        }),
      }),
      finished("task:2", "TASK", "2026-12-03", {
        state: "FAILED",
        title: null,
        agent: SHOPPING,
      }),
      finished("logs:x", "AGENT", "2026-12-02", {
        state: "UNKNOWN",
        title: "허니플로 36,000원을 미분류에서 카페 & 간식으로 바꿨어",
        detail: detail({
          ask: "허니플로는 우리 크리스마스 케이크 전문점이야. 분류 좀 해줘 ".repeat(
            4,
          ),
          lines: [
            {
              kind: "AGENT",
              title: "지출 기록 수정",
              target: "가계부",
              state: "DONE",
              finishedAt: "2026-12-02T02:00:00Z",
            },
            {
              kind: "AGENT",
              title: "분류 추가",
              target: "가계부",
              state: "UNKNOWN",
              finishedAt: "2026-12-02T02:01:00Z",
            },
          ],
        }),
      }),
      finished("task:3", "TASK", "2026-12-02", {
        state: "DROPPED",
        title: null,
        agent: SHOPPING,
      }),
    ]);
    await page.goto("/todo");

    const days = finishedSection(page).getByTestId("finished-day");
    await expect(days.getByRole("heading", { level: 3 })).toHaveText([
      "오늘",
      "어제",
      "12월 2일(수)",
    ]);
    const today = days.nth(0);
    // 비서가 한 일 일곱 줄 가운데 다섯 줄만 보이고 다른 종류는 접지 않는다.
    await expect(today.getByTestId("finished-row")).toHaveCount(8);
    await today
      .getByRole("button", { name: "비서가 한 일 2건 더 보기" })
      .click();
    await expect(today.getByTestId("finished-row")).toHaveCount(10);

    const rowOf = (key: string) =>
      finishedSection(page)
        .getByTestId("finished-row")
        .filter({ hasText: key });
    const task = finishedSection(page).getByTestId("finished-row").first();
    await expect(task).toContainText("쇼핑 담당에게 맡긴 일");
    await expect(task).toContainText("맡긴 일 · 끝남");
    await task.getByRole("button", { name: /쇼핑 담당에게 맡긴 일/ }).click();
    const taskDetail = task.getByTestId("finished-detail");
    await expect(taskDetail).toContainText("운동화 세 켤레를 찾았어요.");
    await expect(
      taskDetail.getByTestId("finished-lines").getByRole("listitem"),
    ).toHaveCount(5);
    await expect(taskDetail.getByTestId("finished-lines")).toContainText(
      "메일 보내기, Gmail · 했어요",
    );
    await taskDetail.getByRole("button", { name: "2건 더 보기" }).click();
    await expect(
      taskDetail.getByTestId("finished-lines").getByRole("listitem"),
    ).toHaveCount(7);
    await task.getByRole("button", { name: /쇼핑 담당에게 맡긴 일/ }).click();
    await expect(taskDetail).toHaveCount(0);

    // 승인 묶음은 건마다 대상 이름을 보이고, 이름이 없으면 몇 번째인지 보인다.
    const group = finishedSection(page)
      .locator('[data-testid="finished-row"][data-kind="APPROVAL"]')
      .first();
    await group.getByRole("button").click();
    await expect(group.getByTestId("finished-lines")).toHaveText(
      /a@example\.com · 했어요[\s\S]*2번째 · 했어요/,
    );

    await expect(rowOf("약 챙기기")).toContainText("할 일 · 그만둠");
    await expect(rowOf("원고 저장")).toContainText("승인한 일 · 결과 모름");
    await rowOf("원고 저장").getByRole("button").click();
    await expect(
      rowOf("원고 저장").getByTestId("finished-detail"),
    ).toContainText("원고 저장, 네이버 블로그");
    // 결과 모름은 주인이 확인한 뒤에만 완료한 일에 오므로 직접 확인하라는 안내가 없다(work-tree 설계 「완료 열 넓히기(PR1)」)
    await expect(
      rowOf("원고 저장").getByTestId("finished-detail"),
    ).toContainText("결과를 모르겠어요");
    await expect(
      rowOf("원고 저장").getByTestId("finished-detail"),
    ).not.toContainText("직접 확인");

    const failed = days.nth(1).locator('[data-kind="TASK"]');
    await expect(failed).toContainText("맡긴 일 · 실패");
    await failed.getByRole("button").click();
    await expect(failed.getByTestId("finished-detail")).toContainText(
      "끝내지 못했어요",
    );
    // 비서가 한 일은 답의 첫 문장이 제목이고, 펼치면 부탁한 말 두 줄과 쓰기마다 한 줄이다. 끝나지 않은 줄이 앞이다.
    const written = rowOf("허니플로 36,000원을");
    await expect(written).toContainText("비서가 한 일 · 결과 모름");
    await written.getByRole("button").click();
    const ask = written.getByText(/^부탁한 말: 허니플로는/);
    await expect(ask).toBeVisible();
    expect(
      await ask.evaluate(
        (node) =>
          node.clientHeight / parseFloat(getComputedStyle(node).lineHeight),
      ),
    ).toBeLessThanOrEqual(2.1);
    await expect(
      written.getByTestId("finished-lines").getByRole("listitem"),
    ).toHaveText([
      "가계부 · 분류 추가 · 결과를 모르겠어요",
      "가계부 · 지출 기록 수정 · 했어요",
    ]);
    await expect(days.nth(2).locator('[data-kind="TASK"]')).toContainText(
      "맡긴 일 · 그만둠",
    );
    // 갈 곳이 없는 줄은 「대화에서 보기」 가 없다.
    await expect(
      finishedSection(page).getByRole("link", { name: "대화에서 보기" }),
    ).toHaveCount(0);
  });

  await test.step("두 응답 사이에 끝난 일은 완료 열에만 보이고, 작업 트리를 읽지 못하면 대기와 진행 중 열에만 다시 읽기 안내가 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await setSession(context, isolatedUser(testInfo, "todo-between"));
    let broken = true;
    await page.route("**/api/work-tree", (route: Route) =>
      broken
        ? route.fulfill({
            status: 503,
            json: {
              code: "UNAVAILABLE",
              message: "잠시 뒤 다시 시도해 주세요.",
            },
          })
        : route.fulfill({
            json: {
              waiting: [
                work("approval:same", "APPROVAL", "WAITING", {
                  now: nowOf({ wait: "APPROVAL" }),
                }),
              ],
              running: [],
            },
          }),
    );
    await routeFinished(page, [
      finished("approval:same", "APPROVAL", "2026-12-04", {
        title: "끝난 승인",
      }),
    ]);
    await page.goto("/todo");

    await expect(
      openSection(page).getByRole("button", { name: "다시 읽기" }),
    ).toBeVisible();
    await expect(
      runningSection(page).getByRole("button", { name: "다시 읽기" }),
    ).toBeVisible();
    await expect(
      finishedSection(page).getByRole("button", { name: "다시 읽기" }),
    ).toHaveCount(0);
    await expect(finishedSection(page).getByTestId("finished-row")).toHaveCount(
      1,
    );

    broken = false;
    await clickAndWaitForResponse(
      page,
      runningSection(page).getByRole("button", { name: "다시 읽기" }),
      "GET",
      /^\/api\/work-tree$/,
    );
    await expect(openSection(page)).toContainText("기다리는 일이 없어요");
    await expect(page.locator('[data-key="approval:same"]')).toHaveCount(0);
    await expect(
      finishedSection(page).getByTestId("finished-row"),
    ).toContainText("끝난 승인");
  });

  await test.step("완료 열 끝의 이전 7일 더 보기는 범위 첫날을 before 로 앞 7일을 아래에 더하고, 더 거슬러 볼 기록이 없으면 단추가 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await setSession(context, isolatedUser(testInfo, "todo"));
    await routeWorkTree(page, () => ({ waiting: [], running: [] }));
    const befores: (string | null)[] = [];
    await page.route(isFinishedWork, (route: Route) => {
      const before = new URL(route.request().url()).searchParams.get("before");
      befores.push(before);
      if (before === null)
        return route.fulfill({
          json: {
            today: "2026-12-04",
            from: "2026-11-28",
            to: "2026-12-04",
            earlier: true,
            items: [
              finished("log:a", "AGENT", "2026-12-04", {
                title: "이번 주 쓰기",
              }),
            ],
          },
        });
      if (before === "2026-11-28")
        return route.fulfill({
          json: {
            today: "2026-12-04",
            from: "2026-11-21",
            to: "2026-11-27",
            earlier: true,
            items: [],
          },
        });
      return route.fulfill({
        json: {
          today: "2026-12-04",
          from: "2026-11-14",
          to: "2026-11-20",
          earlier: false,
          items: [
            finished("log:b", "AGENT", "2026-11-18", { title: "지난달 쓰기" }),
          ],
        },
      });
    });
    await page.goto("/todo");

    const done = finishedSection(page);
    await expect(done.getByTestId("finished-row")).toHaveCount(1);
    await clickAndWaitForResponse(
      page,
      done.getByRole("button", { name: "이전 7일 더 보기" }),
      "GET",
      /^\/api\/finished-work$/,
    );
    // 빈 7일에도 단추가 남아 더 거슬러 갈 수 있다.
    await expect(done.getByTestId("finished-empty")).toHaveText([
      "이 7일에는 끝난 일이 없어요",
    ]);
    await done.getByRole("button", { name: "이전 7일 더 보기" }).click();
    await expect(
      done.getByTestId("finished-day").getByRole("heading", { level: 3 }),
    ).toHaveText(["오늘", "11월 18일(수)"]);
    await expect(
      done.getByRole("button", { name: "이전 7일 더 보기" }),
    ).toHaveCount(0);
    expect(befores).toContain("2026-11-28");
    expect(befores).toContain("2026-11-21");
  });
});

test("승인과 맡긴 일은 상태가 바뀌면 열을 옮기고 새 알림에 보드를 다시 읽는다", async ({
  page,
  context,
}, testInfo) => {
  await test.step("같은 일이 승인을 기다리면 대기에, 실행을 시작하면 진행 중에 나타나고 답한 질문은 선택했어요로 남는다", async () => {
    const title = "주문 내역 정리";
    const created = await page.request.post("/api/chat", {
      data: { text: title, agentCode: "browser" },
    });
    expect(created.ok()).toBeTruthy();
    const { conversationId, executionId } = await created.json();
    let waiting = true;
    const chat = {
      conversationId,
      executionId,
      messageId: null,
      card: "work:88",
    };
    await page.route(
      `**/api/chat/conversations/${conversationId}/tasks`,
      (route) =>
        route.fulfill({
          json: {
            cards: [
              taskCardFixture({
                workId: 88,
                answerExecutionId: executionId,
                startedAt: "2026-12-04T00:00:00Z",
                agent: SHOPPING,
                workTitle: title,
                state: waiting ? "NEEDS_ACTION" : "RUNNING",
              }),
            ],
            recheckAt: null,
          },
        }),
    );
    const state = page
      .locator('[data-task-key="work:88"]')
      .getByTestId("task-card-state");
    await page.goto(`/chat/${conversationId}`);
    await expect(state).toHaveText("확인 필요");
    await routeWorkTree(page, () => ({
      waiting: waiting
        ? [
            work("work:88", "TASK", "WAITING", {
              title,
              chat,
              now: nowOf({ wait: "APPROVAL" }),
            }),
          ]
        : [],
      running: waiting
        ? []
        : [
            work("work:88", "TASK", "RUNNING", {
              title,
              chat,
              now: nowOf({ loginExpiredSubtaskId: 3, done: 1, total: 2 }),
              steps: [
                stepOf({
                  kind: "SUBTASK",
                  title: "지출 확인",
                  state: "RUNNING",
                  question: "어느 기간을 볼까요?",
                  answered: true,
                }),
                stepOf({
                  kind: "SUBTASK",
                  state: "TIMED_OUT",
                  title: "주문 조회",
                }),
              ],
            }),
          ],
    }));
    await routeFinished(page, []);
    await page.goto("/todo");
    await expect(openSection(page)).toContainText("승인을 기다려요");
    await expect(openSection(page)).toContainText(title);
    waiting = false;
    await page.evaluate(() =>
      document.dispatchEvent(new Event("visibilitychange")),
    );
    const task = runningSection(page).locator('[data-key="work:88"]');
    await task.getByRole("button", { name: /주문 내역 정리/ }).click();
    await expect(task).toContainText("선택했어요");
    await expect(task).toContainText("주문 조회 · 시간 지남");
    await expect(openSection(page)).not.toContainText(title);
    await expect(task.getByTestId("work-now")).toContainText(
      "로그인 시간이 지난 작업",
    );
    await task.getByRole("link", { name: "대화에서 보기" }).click();
    await expect(state).toHaveText("진행 중");
  });

  await test.step("실행하지 못한 승인은 대기 열에 실패로 남아 다시 시도와 닫기가 있고, 정책이 막은 것은 닫기만 있으며 닫으면 완료 열의 실패로 옮겨 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await setSession(context, isolatedUser(testInfo, "todo"));
    let closed = false;
    await routeWorkTree(page, () => ({
      waiting: [
        work(`approval:${FAILED_ID}`, "APPROVAL", "WAITING", {
          title: "장바구니 담기",
          now: nowOf({
            wait: "APPROVAL",
            label: "장바구니 담기",
            refusal: "connection_changed",
            retry: true,
          }),
        }),
        ...(closed
          ? []
          : [
              work(`approval:${POLICY_ID}`, "APPROVAL", "WAITING", {
                title: "결제하기",
                now: nowOf({
                  wait: "APPROVAL",
                  label: "결제하기",
                  refusal: "policy_denied",
                  retry: false,
                }),
              }),
            ]),
      ],
      running: [],
    }));
    await page.route(isFinishedWork, (route: Route) =>
      route.fulfill({
        json: {
          today: "2026-12-04",
          from: "2026-11-28",
          to: "2026-12-04",
          earlier: false,
          items: closed
            ? [
                finished(`approval:${POLICY_ID}`, "APPROVAL", "2026-12-04", {
                  state: "FAILED",
                  title: "결제하기",
                  detail: detail({ errorCode: "policy_denied" }),
                }),
              ]
            : [],
        },
      }),
    );
    await page.route(
      `**/api/connector-actions/${POLICY_ID}/acknowledge`,
      (route: Route) => {
        closed = true;
        return route.fulfill({
          json: {
            actionId: POLICY_ID,
            status: "REJECTED",
            errorCode: "policy_denied",
            acknowledgedAt: "2026-12-04T03:00:00Z",
          },
        });
      },
    );
    await page.goto("/todo");

    const retryable = openSection(page).locator(
      `[data-key="approval:${FAILED_ID}"]`,
    );
    await expect(retryable.getByTestId("work-kind")).toHaveText(
      "승인한 일 · 실패",
    );
    await expect(retryable.getByTestId("work-failed")).toContainText(
      "연결이 바뀌어 실행하지 않았어요",
    );
    await expect(
      retryable.getByRole("link", { name: "다시 시도" }),
    ).toHaveAttribute("href", `/?retry=${FAILED_ID}`);
    await expect(retryable.getByRole("button", { name: "닫기" })).toBeVisible();

    const policy = openSection(page).locator(
      `[data-key="approval:${POLICY_ID}"]`,
    );
    await expect(policy.getByTestId("work-failed")).toContainText(
      "정책상 실행할 수 없어요",
    );
    await expect(policy.getByRole("link", { name: "다시 시도" })).toHaveCount(
      0,
    );
    await clickAndWaitForResponse(
      page,
      policy.getByRole("button", { name: "닫기" }),
      "POST",
      /\/acknowledge$/,
    );
    await expect(policy).toHaveCount(0);
    const row = finishedSection(page).getByTestId("finished-row");
    await expect(row).toContainText("결제하기");
    await expect(row.getByTestId("finished-state")).toHaveText("실패");
  });

  await test.step("완료한 맡긴 일을 펼치면 결과물 파일이 보이고, 넣은 파일은 내 파일 화면으로 가며 지운 파일은 링크 없이 지운 파일로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await setSession(context, isolatedUser(testInfo, "todo"));
    await routeWorkTree(page, () => ({ waiting: [], running: [] }));
    const conversationId = "0190f5b4-0000-7000-8000-000000000001";
    await routeFinished(page, [
      finished("task:9", "TASK", "2026-12-04", {
        title: null,
        agent: SHOPPING,
        chat: {
          conversationId,
          executionId: 90,
          messageId: null,
          card: "task:9",
        },
        files: [
          {
            id: 41,
            title: "가격 비교",
            path: "report/price.html",
            type: "HTML",
            deleted: false,
          },
          {
            id: 42,
            title: "견적.xlsx",
            path: "vault/q.xlsx",
            type: "FILE",
            deleted: false,
          },
          { id: 43, title: "옛 표", path: "", type: "FILE", deleted: true },
        ],
      }),
    ]);
    await page.goto("/todo");

    const task = finishedSection(page).locator('[data-kind="TASK"]');
    await task.getByRole("button", { name: /쇼핑 담당에게 맡긴 일/ }).click();
    const files = task.getByTestId("finished-file");
    await expect(files).toHaveText([
      "가격 비교",
      "견적.xlsx",
      "지운 파일 · 옛 표",
    ]);
    await expect(task.getByRole("link", { name: "가격 비교" })).toHaveAttribute(
      "href",
      `/api/chat/conversations/${conversationId}/files/report/price.html`,
    );
    await expect(task.getByRole("link", { name: "견적.xlsx" })).toHaveAttribute(
      "href",
      "/files?item=42",
    );
    await expect(files.nth(2).getByRole("link")).toHaveCount(0);
  });

  await test.step("보드는 새 알림이 오거나 화면이 다시 보이면 작업 트리를 다시 읽는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await setSession(context, isolatedUser(testInfo, "todo"));
    let running: unknown[] = [];
    const reads = await routeWorkTree(page, () => ({ waiting: [], running }));
    await routeFinished(page, []);
    await page.goto("/todo");
    await expect(runningSection(page)).toContainText("진행 중인 일이 없어요");
    const first = reads.count;

    running = [work("task:5", "TASK", "RUNNING", { title: "두유 주문" })];
    await page.evaluate(() =>
      window.dispatchEvent(new Event("notifications-changed")),
    );
    await expect(
      runningSection(page).locator('[data-key="task:5"]'),
    ).toBeVisible();
    expect(reads.count).toBeGreaterThan(first);

    running = [];
    const before = reads.count;
    await page.evaluate(() =>
      document.dispatchEvent(new Event("visibilitychange")),
    );
    await expect(runningSection(page)).toContainText("진행 중인 일이 없어요");
    expect(reads.count).toBeGreaterThan(before);
  });
});

for (const way of Object.keys(LARGE_TEXT_WAYS) as LargeTextWay[])
  test(`${way}: 할 일 보드의 대기와 완료 카드 단추 글자가 360px 에서 잘리지 않고 가로로 넘치지 않는다`, async ({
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
    expect(await largeTextProblems(page, way)).toEqual([]);
  });
