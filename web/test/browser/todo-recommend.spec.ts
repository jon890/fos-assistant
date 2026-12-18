import type { Page, Route } from "@playwright/test";
import { expect, setSession, test } from "./fixtures.ts";
import { advanceClockUntil, isolatedUser } from "./helpers.ts";

/** 제안을 고르는 동안 화면이 상태를 다시 읽는 주기다. 화면의 `SUGGESTION_POLL_MS` 와 같다. */
const SUGGESTION_POLL_MS = 5_000;

/**
 * 할 일 화면의 두 탭과 「추천」 탭의 비서의 제안(docs/features/agent/task-catalog/spec.md REQ13, REQ14, REQ15, REQ30, REQ31, REQ32), 대기
 * 카드의 「이어 하기」(REQ33)를 본다. 제안 만들기와 이어 하기 판정은 Control Plane 테스트가 보므로 여기서는 응답을 정해 두고 화면과 보내는
 * 요청만 본다. 템플릿 카드와 상세 창은 `todo-templates.spec.ts` 가 본다.
 */

const RECOMMEND = "/todo?tab=recommend";

const template = (id: string, title: string, category: string) => ({
  connectorId: null,
  connectorTitle: null,
  id,
  title,
  prompt: `${title} 해 줘`,
  description: `${title} 설명`,
  category,
  icon: null,
  steps: ["첫 단계", "둘째 단계"],
});

const BOARD = {
  available: [
    template("week-weather", "이번 주 날씨와 챙길 것", "daily"),
    template("compare", "상품 비교해서 고르기", "shopping"),
  ],
  connectable: [template("send-note", "보낼 메일 초안 쓰기", "writing")],
};

const suggestion = (n: number, title: string, category: string) => ({
  id: String(n).repeat(32).slice(0, 32),
  title,
  description: `${title} 설명`,
  goal: `${title} 목표 글`,
  steps: ["조건 정하기", "찾기", "정리"],
  category,
});

const SUGGESTIONS = [
  suggestion(1, "연말정산 서류 모아 드릴게요", "life"),
  suggestion(2, "프린터 잉크 다시 찾아 드릴게요", "shopping"),
];

/** 그날 제안이 5장인 경우다. 쇼핑이 셋이라 칩을 고르면 셋이 모두 보인다 */
const FIVE = [
  ...SUGGESTIONS,
  suggestion(3, "세제 다시 찾아 드릴게요", "shopping"),
  suggestion(4, "주말 날씨 챙겨 드릴게요", "daily"),
  suggestion(5, "생수 다시 찾아 드릴게요", "shopping"),
];

type Calls = {
  hide: unknown[];
  restore: string[];
  start: string[];
  resume: unknown[];
  prepare: number;
  polls: number;
  /** 숨기기 응답과 되돌리기 요청이 서버에 닿은 순서다 */
  order: string[];
};

/** 할 일 화면이 부르는 추천 경로를 정한 응답으로 막고 숨기기, 되돌리기, 시작, 이어 하기 요청을 모은다 */
async function stub(
  page: Page,
  {
    prepare = { state: "READY", cards: SUGGESTIONS } as unknown,
    poll = prepare,
    resumeAnswer = { outcome: "RESUMED" } as unknown,
    /** 주면 숨기기 응답을 이 약속이 풀릴 때까지 늦춘다 */
    hideGate = Promise.resolve() as Promise<unknown>,
    /** 주면 준비 응답을 이 약속이 풀릴 때까지 늦춘다 */
    prepareGate = Promise.resolve() as Promise<unknown>,
    startStatus = 200,
    restoreStatus = 204,
  } = {},
): Promise<Calls> {
  const calls: Calls = {
    hide: [],
    restore: [],
    start: [],
    resume: [],
    prepare: 0,
    polls: 0,
    order: [],
  };
  await page.route("**/api/use-cases", (route) =>
    route.fulfill({ json: BOARD }),
  );
  await page.route("**/api/task-catalog/resume", (route) => {
    calls.resume.push(route.request().postDataJSON());
    return route.fulfill({ json: resumeAnswer });
  });
  await page.route("**/api/task-catalog/suggestions/prepare", async (route) => {
    calls.prepare++;
    await prepareGate;
    return route.fulfill({ json: prepare });
  });
  await page.route("**/api/task-catalog/suggestions", (route) => {
    calls.polls++;
    return route.fulfill({ json: poll });
  });
  const noContent = (route: Route) => route.fulfill({ status: 204 });
  await page.route("**/api/task-catalog/suggestions/*/hide", async (route) => {
    calls.hide.push({
      url: new URL(route.request().url()).pathname,
      body: route.request().postDataJSON(),
    });
    await hideGate;
    calls.order.push("hide");
    return noContent(route);
  });
  await page.route("**/api/task-catalog/suggestions/*/restore", (route) => {
    calls.restore.push(new URL(route.request().url()).pathname);
    calls.order.push("restore");
    return restoreStatus === 204
      ? noContent(route)
      : route.fulfill({
          status: restoreStatus,
          json: { code: "INTERNAL_ERROR", message: "" },
        });
  });
  await page.route("**/api/task-catalog/suggestions/*/start", (route) => {
    calls.start.push(new URL(route.request().url()).pathname);
    if (startStatus !== 200)
      return route.fulfill({
        status: startStatus,
        json: { code: "TASK_SUGGESTION_NOT_FOUND", message: "" },
      });
    const card = FIVE.find((item) => route.request().url().includes(item.id))!;
    return route.fulfill({ json: { goal: card.goal, steps: card.steps } });
  });
  return calls;
}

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

function work(key: string, extra: Record<string, unknown> = {}) {
  return {
    key,
    kind: "HANDOFF",
    column: "WAITING",
    title: key,
    agent: null,
    changedAt: "2026-12-04T03:00:00Z",
    now: nowOf({ wait: "HANDOFF", need: "login", label: "네이버" }),
    steps: [],
    chat: null,
    elsewhere: false,
    ended: false,
    files: [],
    resumeKey: null,
    ...extra,
  };
}

const STOPPED = work("handoff:a1", {
  title: "네이버 쇼핑 주문서 채우기",
  resumeKey: "action:3f2c0000-0000-4000-8000-000000000001",
});
const FAILED = work("approval:f1", {
  kind: "APPROVAL",
  title: "결제하기",
  now: nowOf({
    wait: "APPROVAL",
    label: "결제하기",
    refusal: "policy_denied",
    retry: false,
  }),
});

/** 작업 트리와 완료한 일 읽기를 대역한다. 대기와 진행 중 열은 읽을 때마다 `waiting`, `running` 이 정하고, 작업 트리를 읽은 횟수를 센다 */
async function routeBoard(
  page: Page,
  waiting: unknown[] | (() => unknown[]) = [],
  running: () => unknown[] = () => [],
) {
  const reads = { count: 0 };
  await page.route("**/api/work-tree", (route: Route) => {
    reads.count += 1;
    const items = typeof waiting === "function" ? waiting() : waiting;
    return route.fulfill({ json: { waiting: items, running: running() } });
  });
  await page.route(
    (url) => url.pathname === "/api/finished-work",
    (route: Route) =>
      route.fulfill({
        json: {
          today: "2026-12-04",
          from: "2026-11-28",
          to: "2026-12-04",
          earlier: false,
          items: [],
        },
      }),
  );
  return reads;
}

function tab(page: Page, name: "진행 상황" | "추천") {
  return page.getByRole("tab", { name: new RegExp(`^${name}`) });
}

// 휴대폰 폭은 스펙 인수 조건대로 360px 로 줄여 본다.
test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

test("할 일 화면은 진행 상황과 추천 두 탭이고 처음은 진행 상황이며, 추천을 열 때에만 제안 준비를 한 번 보내고 고른 탭을 주소에 남긴다 @both", async ({
  page,
}) => {
  const calls = await stub(page);
  await routeBoard(page);
  await page.goto("/todo");
  await expect(page.getByRole("tab")).toHaveText([/^진행 상황/, "추천"]);
  await expect(tab(page, "진행 상황")).toHaveAttribute("aria-selected", "true");
  await expect(page.getByTestId("work-board")).toBeVisible();
  await expect(page.getByTestId("task-suggestion")).toHaveCount(0);
  expect(calls.prepare).toBe(0);

  await tab(page, "추천").click();
  await expect(page).toHaveURL(/\/todo\?tab=recommend$/);
  await expect(page.getByTestId("task-suggestion")).toHaveCount(2);
  await expect(page.getByTestId("work-board")).toBeHidden();
  // 위가 비서의 제안, 아래가 지금 맡길 수 있는 템플릿이다. 연결이 필요한 템플릿은 없다.
  const order = await page.evaluate(() =>
    [
      '[aria-label="범주"]',
      "#task-catalog-suggestions",
      "#use-cases-available",
    ].map(
      (selector) =>
        document.querySelector(selector)!.getBoundingClientRect().top,
    ),
  );
  expect([...order].sort((a, b) => a - b)).toEqual(order);
  await expect(
    page.getByRole("heading", { name: "비서의 제안" }),
  ).toBeVisible();
  await expect(
    page.getByRole("heading", { name: /^지금 맡길 수 있어요/ }),
  ).toBeVisible();
  await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  await expect(page.getByText("보낼 메일 초안 쓰기")).toHaveCount(0);

  // 탭을 오가도 추천 목록은 다시 붙지 않아 준비 요청이 한 번뿐이다.
  await tab(page, "진행 상황").click();
  await expect(page).toHaveURL(/\/todo$/);
  await tab(page, "추천").click();
  await expect(page.getByTestId("task-suggestion")).toHaveCount(2);
  expect(calls.prepare).toBe(1);

  // 메뉴의 「할 일」 은 진행 상황을 연다.
  await page
    .getByRole("navigation", { name: "주요 화면" })
    .getByRole("link", { name: /^할 일/ })
    .click();
  await expect(page).toHaveURL(/\/todo$/);
  await expect(tab(page, "진행 상황")).toHaveAttribute("aria-selected", "true");
});

test("모르는 탭 값은 진행 상황으로 열고, 추천에서 시작해 대화로 갔다가 뒤로 가면 추천이 열린다", async ({
  page,
}) => {
  await stub(page);
  await routeBoard(page);
  await page.goto("/todo?tab=unknown");
  await expect(tab(page, "진행 상황")).toHaveAttribute("aria-selected", "true");

  await page.goto(RECOMMEND);
  await expect(tab(page, "추천")).toHaveAttribute("aria-selected", "true");
  await page.getByTestId("task-suggestion").first().getByRole("button").click();
  await page
    .getByRole("dialog")
    .getByRole("button", { name: "시작하기" })
    .click();
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  await page.goBack();
  await expect(page).toHaveURL(/\/todo\?tab=recommend$/);
  await expect(tab(page, "추천")).toHaveAttribute("aria-selected", "true");
  await expect(page.getByTestId("use-case-available")).toHaveCount(2);
});

test("진행 상황 탭 이름 옆에 대기 열의 수를 보이고 추천 탭에는 수가 없으며, 대기 열이 비면 수가 없다 @both", async ({
  page,
  context,
}, testInfo) => {
  await setSession(context, isolatedUser(testInfo, "todo-tabs"));
  await stub(page);
  let waiting: unknown[] = [STOPPED];
  await page.route("**/api/work-tree", (route: Route) =>
    route.fulfill({ json: { waiting, running: [] } }),
  );
  const created = await page.request.post("/api/follow-ups", {
    data: { title: "치과 예약하기", dueAt: null, waiting: false },
  });
  expect(created.ok(), await created.text()).toBeTruthy();
  const { id } = (await created.json()) as { id: string };

  await page.goto("/todo");
  const count = page.getByTestId("todo-waiting-count");
  await expect(count).toHaveText("대기 2건");
  await expect(tab(page, "추천").getByTestId("todo-waiting-count")).toHaveCount(
    0,
  );

  // 할 일을 끝내고 멈춘 일이 풀리면 대기 열이 비어 수가 사라진다.
  waiting = [];
  const done = await page.request.post(`/api/follow-ups/${id}/done`);
  expect(done.ok(), await done.text()).toBeTruthy();
  await page.reload();
  await expect(page.getByTestId("todo-waiting")).toContainText(
    "기다리는 일이 없어요",
  );
  await expect(count).toHaveCount(0);
});

test("멈춘 비서의 일 카드에만 접힌 앞면에 이어 하기가 있고, 누르면 그 멈춤 열쇠로 이어 하기를 보내 기본 대화로 간다 @both", async ({
  page,
}) => {
  const calls = await stub(page);
  await routeBoard(page, [STOPPED, FAILED]);
  await page.goto("/todo");
  const stopped = page.locator('[data-key="handoff:a1"]');
  const resume = stopped.getByRole("button", { name: "이어 하기" });
  // 펼치지 않아도 보인다.
  await expect(resume).toBeVisible();
  await expect(stopped.getByTestId("work-detail")).toHaveCount(0);
  // 실행하지 못한 승인 카드는 「닫기」 만 있고 이어 하기가 없다.
  const failed = page.locator('[data-key="approval:f1"]');
  await expect(failed.getByRole("button", { name: "닫기" })).toBeVisible();
  await expect(failed.getByRole("button", { name: "이어 하기" })).toHaveCount(
    0,
  );

  await resume.click();
  await expect(page.getByTestId("composer-shell")).toBeVisible();
  expect(calls.resume).toEqual([{ id: STOPPED.resumeKey }]);
});

test("이미 이어 가고 있는 일의 이어 하기는 대화로 옮기지 않고 보드를 다시 읽으며, 다시 읽은 카드에 이어 하기 열쇠가 없어도 카드 안 문구가 남는다 @both", async ({
  page,
}) => {
  const calls = await stub(page, {
    resumeAnswer: { outcome: "ALREADY_RUNNING" },
  });
  let waiting: unknown[] = [STOPPED];
  await routeBoard(page, () => waiting);
  await page.goto("/todo");
  const stopped = page.locator('[data-key="handoff:a1"]');
  const resume = stopped.getByRole("button", { name: "이어 하기" });
  await expect(resume).toBeVisible();
  // 서버는 다시 시킨 일의 이어 하기 열쇠를 다시 읽을 때 null 로 준다.
  waiting = [{ ...STOPPED, resumeKey: null }];
  await resume.click();
  // 다시 읽은 카드가 그려진 것(열쇠가 없어 단추가 빠짐)을 먼저 본 뒤 문구가 남았는지 본다.
  await expect(resume).toHaveCount(0);
  await expect(stopped.getByTestId("work-resume-notice")).toHaveText(
    "이미 이어 가고 있어요",
  );
  await expect(page).toHaveURL(/\/todo$/);
  expect(calls.resume).toHaveLength(1);

  // 같은 카드가 다시 멈춰 새 열쇠가 오면 지난 문구를 감추고 단추를 다시 켠다.
  waiting = [{ ...STOPPED, resumeKey: "ask:777" }];
  await page.evaluate(() =>
    window.dispatchEvent(new Event("attention-changed")),
  );
  await expect(resume).toBeEnabled();
  await expect(stopped.getByTestId("work-resume-notice")).toHaveCount(0);
});

test("이어 하기를 누른 일이 다시 읽을 때 진행 중 열로 옮겨 가도 그 카드에 문구가 남는다", async ({
  page,
}) => {
  await stub(page, { resumeAnswer: { outcome: "ALREADY_RUNNING" } });
  let board = { waiting: [STOPPED] as unknown[], running: [] as unknown[] };
  await routeBoard(
    page,
    () => board.waiting,
    () => board.running,
  );
  await page.goto("/todo");
  const waitingCard = page
    .getByTestId("todo-waiting")
    .locator('[data-key="handoff:a1"]');
  await expect(waitingCard).toBeVisible();
  board = {
    waiting: [],
    running: [{ ...STOPPED, column: "RUNNING", resumeKey: null }],
  };
  await waitingCard.getByRole("button", { name: "이어 하기" }).click();
  const runningCard = page
    .getByTestId("todo-running")
    .locator('[data-key="handoff:a1"]');
  await expect(runningCard).toBeVisible();
  await expect(waitingCard).toHaveCount(0);
  await expect(runningCard.getByTestId("work-resume-notice")).toHaveText(
    "이미 이어 가고 있어요",
  );
  await expect(
    runningCard.getByRole("button", { name: "이어 하기" }),
  ).toHaveCount(0);
});

test("그만둔 일의 이어 하기는 카드 안에 그 문구를 보이고 단추를 다시 켜지 않는다", async ({
  page,
}) => {
  await stub(page, { resumeAnswer: { outcome: "STOPPED" } });
  await routeBoard(page, [STOPPED]);
  await page.goto("/todo");
  const stopped = page.locator('[data-key="handoff:a1"]');
  const resume = stopped.getByRole("button", { name: "이어 하기" });
  await resume.click();
  await expect(stopped.getByTestId("work-resume-notice")).toHaveText(
    "그만둔 일이에요",
  );
  await expect(resume).toBeDisabled();
});

test("살아 있는 카드의 이어 하기는 결과를 넘기고 기본 대화로 옮기며, 대화 화면이 그 결과를 한 번 꺼낸다", async ({
  page,
}) => {
  await stub(page, {
    resumeAnswer: {
      outcome: "LIVE",
      conversationId: "00000000-0000-4000-8000-000000000000",
      defaultChat: true,
      target: { kind: "approval", id: "1", messageId: null, askIndex: null },
    },
  });
  await routeBoard(page, [STOPPED]);
  await page.goto("/todo");
  await page
    .locator('[data-key="handoff:a1"]')
    .getByRole("button", { name: "이어 하기" })
    .click();
  await expect(page.getByTestId("composer-shell")).toBeVisible();
  await expect
    .poll(() =>
      page.evaluate(() => sessionStorage.getItem("task-catalog-resume")),
    )
    .toBeNull();
  // 대화로 옮겼을 뿐 메시지를 보내지 않는다.
  await expect(page.getByTestId("user-message")).toHaveCount(0);
});

test("전체의 비서의 제안은 3장과 더 보기이고, 범주 칩은 제안과 템플릿을 함께 필터링하며 고른 범주의 제안을 모두 보인다 @both", async ({
  page,
}, testInfo) => {
  await stub(page, { prepare: { state: "READY", cards: FIVE } });
  await page.goto(RECOMMEND);
  const cards = page.getByTestId("task-suggestion");
  await expect(cards).toHaveCount(3);
  const more = page
    .getByTestId("task-catalog-suggestions")
    .getByRole("button", { name: "더 보기 2" });
  await expect(more).toBeVisible();
  await page.screenshot({
    path: testInfo.outputPath(
      `todo-recommend-${page.viewportSize()!.width}.png`,
    ),
    fullPage: true,
    animations: "disabled",
  });

  const chips = page
    .getByRole("group", { name: "범주" })
    .getByTestId("use-case-category");
  // 템플릿이 없는 「생활과 서류」 도 제안 카드가 있어 칩이 보이고, 연결이 필요한 템플릿의 「글쓰기」 는 없다.
  await expect(chips).toHaveText(["전체", "일상", "쇼핑", "생활과 서류"]);

  await chips.filter({ hasText: "쇼핑" }).click();
  await expect(
    page.getByRole("heading", { name: "비서의 제안" }),
  ).toBeVisible();
  await expect(cards).toHaveText([/프린터 잉크/, /세제/, /생수/]);
  await expect(
    page.getByTestId("task-catalog-suggestions").getByRole("button", {
      name: /더 보기/,
    }),
  ).toHaveCount(0);
  await expect(page.getByTestId("use-case-available")).toHaveText([
    /상품 비교해서 고르기/,
  ]);

  await chips.filter({ hasText: "생활과 서류" }).click();
  await expect(cards).toHaveText([/연말정산/]);
  // 제안만 있는 범주는 템플릿 묶음의 머리도 없다.
  await expect(page.getByTestId("use-case-available")).toHaveCount(0);
  await expect(
    page.getByRole("heading", { name: /^지금 맡길 수 있어요/ }),
  ).toHaveCount(0);

  await chips.filter({ hasText: "전체" }).click();
  await expect(cards).toHaveCount(3);
  await more.click();
  await expect(cards).toHaveCount(5);
});

test("그날 제안이 없으면 비서의 제안 머리 없이 템플릿만 보인다", async ({
  page,
}) => {
  await stub(page, { prepare: { state: "NONE", cards: [] } });
  await page.goto(RECOMMEND);
  await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  await expect(page.getByRole("heading", { name: "비서의 제안" })).toHaveCount(
    0,
  );
  await expect(page.getByTestId("task-suggestions-preparing")).toHaveCount(0);
});

test("제안을 고르는 중이면 그 자리에 한 줄을 보이고, 다시 읽어 다 만들면 다시 열지 않아도 제안이 나타난다", async ({
  page,
}) => {
  const calls = await stub(page, {
    prepare: { state: "PREPARING", cards: [] },
    poll: { state: "READY", cards: SUGGESTIONS },
  });
  // 상태 읽기의 5초 주기는 가상 시계로 앞당긴다. 준비 표시와 템플릿을 본 뒤에 시계를 움직인다.
  await page.clock.install();
  await page.goto(RECOMMEND);
  const preparing = page.getByTestId("task-suggestions-preparing");
  await expect(preparing).toHaveText("비서가 제안을 고르는 중이에요");
  // 템플릿은 기다리지 않고 바로 쓴다.
  await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  await advanceClockUntil(
    page,
    SUGGESTION_POLL_MS,
    async () => (await page.getByTestId("task-suggestion").count()) === 2,
    "다시 읽어 나타난 제안",
  );
  await expect(preparing).toHaveCount(0);
  // 다시 읽기는 상태만 읽고 준비 요청(실행을 여는 요청)을 다시 보내지 않는다.
  expect(calls.prepare).toBe(1);
  expect(calls.polls).toBeGreaterThanOrEqual(1);
});

test("제안 준비 응답이 1.5초보다 늦으면 템플릿부터 그리고, 늦게 온 제안은 그 뒤에 나타난다", async ({
  page,
}) => {
  let release!: () => void;
  await page.clock.install();
  await stub(page, {
    prepareGate: new Promise<void>((resolve) => (release = resolve)),
  });
  await page.goto(RECOMMEND);
  // 기다리는 동안에는 뼈대만 있고 템플릿이 먼저 끼지 않는다.
  await expect(page.getByTestId("use-case-available")).toHaveCount(0);
  await page.clock.runFor(1_600);
  await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  await expect(page.getByTestId("task-suggestion")).toHaveCount(0);
  release();
  await expect(page.getByTestId("task-suggestion")).toHaveCount(2);
});

test("제안을 숨기면 카드가 사라지고, 화면 아래 되돌리기를 누르면 제자리로 돌아온다 @both", async ({
  page,
}) => {
  const calls = await stub(page);
  await page.goto(RECOMMEND);
  const cards = page.getByTestId("task-suggestion");
  await cards.first().getByRole("button").click();

  const detail = page.getByRole("dialog");
  await expect(
    detail.getByRole("heading", { name: "연말정산 서류 모아 드릴게요" }),
  ).toBeVisible();
  await expect(detail.getByTestId("use-case-detail-step")).toHaveText([
    "1조건 정하기",
    "2찾기",
    "3정리",
  ]);
  await detail.getByRole("button", { name: "숨기기" }).click();
  await expect(detail).toHaveCount(0);
  await expect(cards).toHaveText([/프린터 잉크/]);
  const notice = page.getByTestId("task-catalog-hidden");
  await expect(notice).toContainText("숨겼어요");
  await expect.poll(() => calls.hide.length).toBe(1);
  const [hidden] = calls.hide as {
    url: string;
    body: { requestKey: string };
  }[];
  expect(hidden.url).toBe(
    `/api/task-catalog/suggestions/${SUGGESTIONS[0].id}/hide`,
  );
  expect(hidden.body.requestKey).toMatch(/\S/);

  await notice.getByRole("button", { name: "되돌리기" }).click();
  await expect(notice).toHaveCount(0);
  await expect(cards).toHaveText([/연말정산/, /프린터 잉크/]);
  await expect
    .poll(() => calls.restore)
    .toEqual([`/api/task-catalog/suggestions/${SUGGESTIONS[0].id}/restore`]);
});

test("숨기기 응답이 늦을 때 바로 되돌리기를 눌러도 되돌리기 요청은 숨기기가 끝난 뒤에 간다", async ({
  page,
}) => {
  let release!: () => void;
  const calls = await stub(page, {
    hideGate: new Promise<void>((resolve) => (release = resolve)),
  });
  await page.goto(RECOMMEND);
  await page.getByTestId("task-suggestion").first().getByRole("button").click();
  await page
    .getByRole("dialog")
    .getByRole("button", { name: "숨기기" })
    .click();
  await expect.poll(() => calls.hide.length).toBe(1);
  await page
    .getByTestId("task-catalog-hidden")
    .getByRole("button", { name: "되돌리기" })
    .click();
  // 화면에는 바로 돌아오지만, 숨기기가 끝나기 전에는 되돌리기를 보내지 않는다.
  await expect(page.getByTestId("task-suggestion").first()).toContainText(
    "연말정산 서류 모아 드릴게요",
  );
  expect(calls.restore).toEqual([]);
  release();
  await expect.poll(() => calls.order).toEqual(["hide", "restore"]);
  expect(calls.restore).toEqual([
    `/api/task-catalog/suggestions/${SUGGESTIONS[0].id}/restore`,
  ]);
});

test("제안의 시작하기는 시작을 적고 기본 대화에서 목표 글과 번호 단계를 내 말풍선으로 보낸다", async ({
  page,
}) => {
  const calls = await stub(page);
  await page.goto(RECOMMEND);
  await page.getByTestId("task-suggestion").first().getByRole("button").click();
  await page
    .getByRole("dialog")
    .getByRole("button", { name: "시작하기" })
    .click();

  const bubble = page.getByTestId("user-message");
  await expect(bubble).toHaveCount(1);
  await expect(bubble).toContainText("연말정산 서류 모아 드릴게요 목표 글");
  await expect(bubble).toContainText("이렇게 해 줘");
  await expect(bubble).toContainText("1) 조건 정하기");
  expect(calls.start).toEqual([
    `/api/task-catalog/suggestions/${SUGGESTIONS[0].id}/start`,
  ]);
});

test("그날 카드에 없는 제안을 시작하면 메시지를 보내지 않고 창에 알리며 목록에서 뺀다", async ({
  page,
}) => {
  const calls = await stub(page, { startStatus: 404 });
  await page.goto(RECOMMEND);
  await page.getByTestId("task-suggestion").first().getByRole("button").click();
  const detail = page.getByRole("dialog");
  await detail.getByRole("button", { name: "시작하기" }).click();
  await expect(detail.getByTestId("task-catalog-notice")).toHaveText(
    "지금은 없는 제안이에요. 탭을 다시 열면 새 제안을 볼 수 있어요",
  );
  await expect(detail.getByRole("button", { name: "시작하기" })).toBeDisabled();
  await expect(detail.getByRole("button", { name: "숨기기" })).toBeDisabled();
  await expect(page).toHaveURL(/\/todo\?tab=recommend$/);
  expect(calls.start).toHaveLength(1);
  await detail.getByRole("button", { name: "상세 창 닫기" }).click();
  await expect(page.getByTestId("task-suggestion")).toHaveText([/프린터 잉크/]);
});

test("되돌리기 요청이 실패하면 카드를 다시 숨긴 상태로 맞추고 되돌리기를 다시 보인다 @both", async ({
  page,
}) => {
  const calls = await stub(page, { restoreStatus: 500 });
  await page.goto(RECOMMEND);
  const cards = page.getByTestId("task-suggestion");
  await cards.first().getByRole("button").click();
  await page
    .getByRole("dialog")
    .getByRole("button", { name: "숨기기" })
    .click();
  await expect(cards).toHaveText([/프린터 잉크/]);
  await page
    .getByTestId("task-catalog-hidden")
    .getByRole("button", { name: "되돌리기" })
    .click();
  await expect.poll(() => calls.restore.length).toBe(1);
  // 서버에 숨김이 남았으므로 화면도 숨긴 상태로 돌아가고 다시 누를 수 있다.
  await expect(cards).toHaveText([/프린터 잉크/]);
  await expect(
    page
      .getByTestId("task-catalog-hidden")
      .getByRole("button", { name: "되돌리기" }),
  ).toBeVisible();
});
