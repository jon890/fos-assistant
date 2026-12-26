import type { Locator, Page, Route } from "@playwright/test";
import { expect, setSession, test } from "./fixtures.ts";
import {
  advanceClockUntil,
  expectJustAboveMenu,
  isolatedUser,
} from "./helpers.ts";

/** 제안을 고르는 동안 화면이 상태를 다시 읽는 주기다. 화면의 `SUGGESTION_POLL_MS` 와 같다. */
const SUGGESTION_POLL_MS = 5_000;
/** 카드가 보인 것으로 세기까지 머무는 시간이다. 화면의 `SEEN_SETTLE_MS` 와 같다. */
const SEEN_SETTLE_MS = 300;

/**
 * 할 일 화면의 두 탭과 「추천」 탭의 비서의 제안(docs/features/agent/task-catalog/spec.md REQ13, REQ14, REQ15, REQ23, REQ24, REQ30, REQ31, REQ32), 대기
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

type StubSuggestion = {
  id: string;
  title: string;
  description: string;
  evidence?: string;
  goal: string;
  steps: string[];
  category: string;
};

const suggestion = (
  n: number,
  title: string,
  category: string,
): StubSuggestion => ({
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

/** 그날 제안이 5장인 경우다. 쇼핑이 처음 보이는 3장보다 많은 넷이라 칩을 고르면 넷이 모두 보인다 */
const FIVE = [
  ...SUGGESTIONS,
  suggestion(3, "세제 다시 찾아 드릴게요", "shopping"),
  suggestion(4, "휴지 다시 찾아 드릴게요", "shopping"),
  suggestion(5, "생수 다시 찾아 드릴게요", "shopping"),
];

/** 근거 한 줄이 말풍선 폭보다 긴 제안이다. 설명은 서버처럼 근거로 시작하는 한 덩이다 */
const EVIDENCE =
  "12월 8일 네이버에서 산 무선 이어폰의 교환 기한이 이번 주 금요일이라 그 전에 상태를 살펴보고 바꿀지 정해야 해요";
const GROUNDED: StubSuggestion = {
  ...suggestion(6, "무선 이어폰 교환 기한 챙겨 드릴게요", "shopping"),
  evidence: EVIDENCE,
  description: `${EVIDENCE}. 기한이 지나면 교환을 받지 못해요. 문제가 있으면 신청서를 채워 둘게요.`,
};

type Calls = {
  hide: unknown[];
  /** 「이런 건 빼 줘」 요청의 경로다 */
  exclude: string[];
  /** 본 기록 요청마다의 본문이다 */
  shown: unknown[];
  restore: string[];
  start: string[];
  resume: unknown[];
  prepare: number;
  polls: number;
  /** 숨기기 응답과 되돌리기 요청이 서버에 닿은 순서다 */
  order: string[];
};

/**
 * 할 일 화면이 부르는 추천 경로를 정한 응답으로 막고 숨기기, 되돌리기, 시작, 이어 하기 요청을 모은다.
 * 한 테스트에서 다시 부르면 나중 응답이 앞의 것을 덮고 요청은 새로 센다.
 */
async function stub(
  page: Page,
  {
    prepare = { state: "READY", cards: SUGGESTIONS } as unknown,
    poll = prepare,
    /** 누른 일의 이어 하기 열쇠마다 다른 답을 준다 */
    resumeAnswer = (_id: string): unknown => ({ outcome: "RESUMED" }),
    /** 주면 숨기기 응답을 이 약속이 풀릴 때까지 늦춘다 */
    hideGate = Promise.resolve() as Promise<unknown>,
    /** 주면 준비 응답을 이 약속이 풀릴 때까지 늦춘다 */
    prepareGate = Promise.resolve() as Promise<unknown>,
    startStatus = 200,
    restoreStatus = 204,
    excludeStatus = 204,
    shownStatus = 204,
  } = {},
): Promise<Calls> {
  const calls: Calls = {
    hide: [],
    exclude: [],
    shown: [],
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
    const body = route.request().postDataJSON() as { id: string };
    calls.resume.push(body);
    return route.fulfill({ json: resumeAnswer(body.id) });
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
  const answer = (route: Route, status: number) =>
    status === 204
      ? noContent(route)
      : route.fulfill({
          status,
          json: { code: "INTERNAL_ERROR", message: "" },
        });
  await page.route("**/api/task-catalog/suggestions/shown", (route) => {
    calls.shown.push(route.request().postDataJSON());
    return answer(route, shownStatus);
  });
  await page.route("**/api/task-catalog/suggestions/*/hide", async (route) => {
    calls.hide.push({
      url: new URL(route.request().url()).pathname,
      body: route.request().postDataJSON(),
    });
    await hideGate;
    calls.order.push("hide");
    return noContent(route);
  });
  await page.route("**/api/task-catalog/suggestions/*/exclude", (route) => {
    calls.exclude.push(new URL(route.request().url()).pathname);
    return answer(route, excludeStatus);
  });
  await page.route("**/api/task-catalog/suggestions/*/restore", (route) => {
    calls.restore.push(new URL(route.request().url()).pathname);
    calls.order.push("restore");
    return answer(route, restoreStatus);
  });
  await page.route("**/api/task-catalog/suggestions/*/start", (route) => {
    calls.start.push(new URL(route.request().url()).pathname);
    if (startStatus !== 200)
      return route.fulfill({
        status: startStatus,
        json: { code: "TASK_SUGGESTION_NOT_FOUND", message: "" },
      });
    const card = [...FIVE, GROUNDED].find((item) =>
      route.request().url().includes(item.id),
    )!;
    const { goal, steps, evidence } = card;
    return route.fulfill({ json: { goal, steps, evidence } });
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

test("할 일 화면은 처음에 진행 상황과 대기 수를 보이고, 추천을 열 때에만 제안 준비를 한 번 보내며, 범주 칩은 제안과 템플릿을 함께 필터링한다 @both", async ({
  page,
  context,
}, testInfo) => {
  await setSession(context, isolatedUser(testInfo, "todo-tabs"));
  const calls = await stub(page, { prepare: { state: "READY", cards: FIVE } });
  let waiting: unknown[] = [STOPPED];
  await routeBoard(page, () => waiting);
  const created = await page.request.post("/api/follow-ups", {
    data: { title: "치과 예약하기", dueAt: null, waiting: false },
  });
  expect(created.ok(), await created.text()).toBeTruthy();
  const { id } = (await created.json()) as { id: string };
  await page.goto("/todo");
  await expect(page.getByRole("tab")).toHaveText([/^진행 상황/, "추천"]);
  await expect(tab(page, "진행 상황")).toHaveAttribute("aria-selected", "true");
  await expect(page.getByTestId("work-board")).toBeVisible();
  await expect(page.getByTestId("task-suggestion")).toHaveCount(0);
  expect(calls.prepare).toBe(0);

  // 대기 열의 수는 진행 상황 탭 이름 옆에만 보인다.
  const count = page.getByTestId("todo-waiting-count");
  await expect(count).toHaveText("대기 2건");
  await expect(tab(page, "추천").getByTestId("todo-waiting-count")).toHaveCount(
    0,
  );

  await tab(page, "추천").click();
  await expect(page).toHaveURL(/\/todo\?tab=recommend$/);
  await expect(page.getByTestId("task-suggestion")).toHaveCount(3);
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
  await expect(page.getByTestId("task-suggestion")).toHaveCount(3);
  expect(calls.prepare).toBe(1);

  await test.step("범주 칩은 제안과 템플릿을 함께 필터링하고, 전체는 3장과 더 보기다", async () => {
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
    await expect(cards).toHaveText([/프린터 잉크/, /세제/, /휴지/, /생수/]);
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

  // 메뉴의 「할 일」 은 진행 상황을 연다.
  await page
    .getByRole("navigation", { name: "주요 화면" })
    .getByRole("link", { name: /^할 일/ })
    .click();
  await expect(page).toHaveURL(/\/todo$/);
  await expect(tab(page, "진행 상황")).toHaveAttribute("aria-selected", "true");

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

test("모르는 탭 값은 진행 상황으로 열고, 제안을 시작하면 기본 대화에 목표 글과 번호 단계를 보내며, 뒤로 가면 추천이 열리고, 없는 제안은 시작하지 않고 알린다", async ({
  page,
}) => {
  const calls = await stub(page);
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

  const bubble = page.getByTestId("user-message");
  await expect(bubble).toHaveCount(1);
  await expect(bubble).toContainText("연말정산 서류 모아 드릴게요 목표 글");
  await expect(bubble).toContainText("이렇게 해 줘");
  await expect(bubble).toContainText("1) 조건 정하기");
  expect(calls.start).toEqual([
    `/api/task-catalog/suggestions/${SUGGESTIONS[0].id}/start`,
  ]);

  await test.step("대화에서 뒤로 가면 추천 탭이 열린다", async () => {
    await page.goBack();
    await expect(page).toHaveURL(/\/todo\?tab=recommend$/);
    await expect(tab(page, "추천")).toHaveAttribute("aria-selected", "true");
    await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  });

  await test.step("그날 카드에 없는 제안은 메시지를 보내지 않고 창에 알리며 목록에서 뺀다", async () => {
    const missing = await stub(page, { startStatus: 404 });
    await page.goto(RECOMMEND);
    await page
      .getByTestId("task-suggestion")
      .first()
      .getByRole("button")
      .click();
    const detail = page.getByRole("dialog");
    await detail.getByRole("button", { name: "시작하기" }).click();
    await expect(detail.getByTestId("task-catalog-notice")).toHaveText(
      "지금은 없는 제안이에요. 탭을 다시 열면 새 제안을 볼 수 있어요",
    );
    await expect(
      detail.getByRole("button", { name: "시작하기" }),
    ).toBeDisabled();
    await expect(detail.getByRole("button", { name: "숨기기" })).toBeDisabled();
    await expect(page).toHaveURL(/\/todo\?tab=recommend$/);
    expect(missing.start).toHaveLength(1);
    await detail.getByRole("button", { name: "상세 창 닫기" }).click();
    await expect(page.getByTestId("task-suggestion")).toHaveText([
      /프린터 잉크/,
    ]);
  });
});

test("이어 하기는 멈춘 일 카드에만 있고, 서버의 답에 따라 카드에 문구를 남기거나 결과를 넘기고 기본 대화로 간다", async ({
  page,
}) => {
  const card = (name: string, id: string) => ({
    ...STOPPED,
    key: `handoff:${name}`,
    resumeKey: `ask:${id}`,
  });
  const already = card("already", "1");
  const moved = card("moved", "2");
  const quit = card("quit", "3");
  const live = card("live", "4");
  const answers: Record<string, unknown> = {
    [already.resumeKey]: { outcome: "ALREADY_RUNNING" },
    [moved.resumeKey]: { outcome: "ALREADY_RUNNING" },
    [quit.resumeKey]: { outcome: "STOPPED" },
    [live.resumeKey]: {
      outcome: "LIVE",
      conversationId: "00000000-0000-4000-8000-000000000000",
      defaultChat: true,
      target: { kind: "approval", id: "1", messageId: null, askIndex: null },
    },
    [STOPPED.resumeKey as unknown as string]: { outcome: "RESUMED" },
  };
  const calls = await stub(page, { resumeAnswer: (id) => answers[id] });
  const rest = [quit, live, STOPPED, FAILED];
  let waiting: unknown[] = [already, moved, ...rest];
  let running: unknown[] = [];
  await routeBoard(
    page,
    () => waiting,
    () => running,
  );
  await page.goto("/todo");
  const at = (key: string) => page.locator(`[data-key="${key}"]`);
  const resumeOf = (key: string) =>
    at(key).getByRole("button", { name: "이어 하기" });
  const noticeOf = (key: string) => at(key).getByTestId("work-resume-notice");

  await test.step("멈춘 일은 펼치지 않아도 단추가 보이고, 실행하지 못한 승인 카드에는 없다", async () => {
    await expect(resumeOf(STOPPED.key)).toBeVisible();
    await expect(at(STOPPED.key).getByTestId("work-detail")).toHaveCount(0);
    await expect(
      at(FAILED.key).getByRole("button", { name: "닫기" }),
    ).toBeVisible();
    await expect(resumeOf(FAILED.key)).toHaveCount(0);
  });

  await test.step("이미 이어 가는 일은 보드를 다시 읽어 단추가 빠져도 문구가 남고, 새 열쇠가 오면 단추를 다시 켠다", async () => {
    // 서버는 다시 시킨 일의 이어 하기 열쇠를 다시 읽을 때 null 로 준다.
    waiting = [{ ...already, resumeKey: null }, moved, ...rest];
    await resumeOf(already.key).click();
    // 다시 읽은 카드가 그려진 것(열쇠가 없어 단추가 빠짐)을 먼저 본 뒤 문구가 남았는지 본다.
    await expect(resumeOf(already.key)).toHaveCount(0);
    await expect(noticeOf(already.key)).toHaveText("이미 이어 가고 있어요");
    await expect(page).toHaveURL(/\/todo$/);
    expect(calls.resume).toEqual([{ id: already.resumeKey }]);

    waiting = [{ ...already, resumeKey: "ask:777" }, moved, ...rest];
    await page.evaluate(() =>
      window.dispatchEvent(new Event("attention-changed")),
    );
    await expect(resumeOf(already.key)).toBeEnabled();
    await expect(noticeOf(already.key)).toHaveCount(0);
  });

  await test.step("진행 중 열로 옮겨 간 카드에도 문구가 남는다", async () => {
    const inColumn = (column: string) =>
      page.getByTestId(column).locator(`[data-key="${moved.key}"]`);
    await expect(inColumn("todo-waiting")).toBeVisible();
    waiting = rest;
    running = [{ ...moved, column: "RUNNING", resumeKey: null }];
    await resumeOf(moved.key).click();
    await expect(inColumn("todo-running")).toBeVisible();
    await expect(inColumn("todo-waiting")).toHaveCount(0);
    await expect(noticeOf(moved.key)).toHaveText("이미 이어 가고 있어요");
    await expect(resumeOf(moved.key)).toHaveCount(0);
  });

  await test.step("그만둔 일은 카드에 알리고 단추를 다시 켜지 않는다", async () => {
    await resumeOf(quit.key).click();
    await expect(noticeOf(quit.key)).toHaveText("그만둔 일이에요");
    await expect(resumeOf(quit.key)).toBeDisabled();
  });

  await test.step("살아 있는 카드는 결과를 넘기고 기본 대화로 옮기며, 대화 화면이 그 결과를 한 번 꺼낸다", async () => {
    await resumeOf(live.key).click();
    await expect(page.getByTestId("composer-shell")).toBeVisible();
    await expect
      .poll(() =>
        page.evaluate(() => sessionStorage.getItem("task-catalog-resume")),
      )
      .toBeNull();
    // 대화로 옮겼을 뿐 메시지를 보내지 않는다.
    await expect(page.getByTestId("user-message")).toHaveCount(0);
  });

  await test.step("다시 시킨 일은 그 멈춤 열쇠를 보내고 기본 대화로 간다", async () => {
    await page.goto("/todo");
    await resumeOf(STOPPED.key).click();
    await expect(page.getByTestId("composer-shell")).toBeVisible();
    expect(calls.resume.at(-1)).toEqual({ id: STOPPED.resumeKey });
  });
});

test("비서의 제안은 없으면 머리도 없고, 고르는 중이면 한 줄을 보이다 저절로 나타나며, 준비 응답이 늦으면 템플릿부터 그린다", async ({
  page,
}) => {
  // 상태 읽기의 5초 주기와 1.5초 기다림은 가상 시계로 앞당긴다.
  await page.clock.install();
  await test.step("그날 제안이 없으면 템플릿만 보인다", async () => {
    await stub(page, { prepare: { state: "NONE", cards: [] } });
    await page.goto(RECOMMEND);
    await expect(page.getByTestId("use-case-available")).toHaveCount(2);
    await expect(
      page.getByRole("heading", { name: "비서의 제안" }),
    ).toHaveCount(0);
    await expect(page.getByTestId("task-suggestions-preparing")).toHaveCount(0);
  });

  await test.step("고르는 중이면 한 줄을 보이고, 다 만들면 다시 열지 않아도 제안이 나타난다", async () => {
    const calls = await stub(page, {
      prepare: { state: "PREPARING", cards: [] },
      poll: { state: "READY", cards: SUGGESTIONS },
    });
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

  await test.step("준비 응답이 1.5초보다 늦으면 템플릿부터 그리고, 늦게 온 제안은 그 뒤에 나타난다", async () => {
    let release!: () => void;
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
});

test("숨긴 제안은 되돌리기로 제자리에 돌아오고, 늦은 숨기기보다 먼저 되돌리지 않으며, 되돌리기가 실패하면 다시 숨긴다 @both", async ({
  page,
}, testInfo) => {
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
  if (testInfo.project.name === "mobile") {
    // 목록이 화면보다 길면 알림은 떠 있는 메뉴 바로 위에 붙는다.
    const size = page.viewportSize()!;
    await page.setViewportSize({ width: 360, height: 420 });
    await expectJustAboveMenu(page, notice);
    await page.setViewportSize(size);
  }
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

  await test.step("숨기기 응답이 늦으면 되돌리기 요청은 숨기기가 끝난 뒤에 간다", async () => {
    let release!: () => void;
    const late = await stub(page, {
      hideGate: new Promise<void>((resolve) => (release = resolve)),
    });
    await page
      .getByTestId("task-suggestion")
      .first()
      .getByRole("button")
      .click();
    await page
      .getByRole("dialog")
      .getByRole("button", { name: "숨기기" })
      .click();
    await expect.poll(() => late.hide.length).toBe(1);
    await page
      .getByTestId("task-catalog-hidden")
      .getByRole("button", { name: "되돌리기" })
      .click();
    // 화면에는 바로 돌아오지만, 숨기기가 끝나기 전에는 되돌리기를 보내지 않는다.
    await expect(page.getByTestId("task-suggestion").first()).toContainText(
      "연말정산 서류 모아 드릴게요",
    );
    expect(late.restore).toEqual([]);
    release();
    await expect.poll(() => late.order).toEqual(["hide", "restore"]);
    expect(late.restore).toEqual([
      `/api/task-catalog/suggestions/${SUGGESTIONS[0].id}/restore`,
    ]);
  });

  await test.step("되돌리기 요청이 실패하면 카드를 다시 숨기고 되돌리기를 다시 보인다", async () => {
    const failed = await stub(page, { restoreStatus: 500 });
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
    await expect.poll(() => failed.restore.length).toBe(1);
    // 서버에 숨김이 남았으므로 화면도 숨긴 상태로 돌아가고 다시 누를 수 있다.
    await expect(cards).toHaveText([/프린터 잉크/]);
    await expect(
      page
        .getByTestId("task-catalog-hidden")
        .getByRole("button", { name: "되돌리기" }),
    ).toBeVisible();
  });
});

test("보인 제안의 번호만 모아 한 번 적고, 더 보기 뒤의 카드는 펴고 화면에 들어온 뒤에, 다른 탭과 가려진 화면의 카드는 보인 뒤에 적는다 @both", async ({
  page,
}) => {
  const idsOf = (calls: Calls) =>
    calls.shown.flatMap((body) => (body as { ids: string[] }).ids);
  const ids = FIVE.map((card) => card.id);
  const setVisibility = (state: "hidden" | "visible") =>
    page.evaluate((value) => {
      Object.defineProperty(document, "visibilityState", {
        configurable: true,
        get: () => value,
      });
      document.dispatchEvent(new Event("visibilitychange"));
    }, state);
  await page.clock.install();
  await routeBoard(page);
  const calls = await stub(page, { prepare: { state: "READY", cards: FIVE } });
  await page.goto(RECOMMEND);
  const cards = page.getByTestId("task-suggestion");
  await expect(cards).toHaveCount(3);

  await test.step("처음 보인 3장을 한 요청에 번호만 담아 보낸다", async () => {
    await advanceClockUntil(
      page,
      SEEN_SETTLE_MS,
      async () => calls.shown.length > 0,
      "본 기록",
    );
    expect(calls.shown).toEqual([{ ids: ids.slice(0, 3) }]);
  });

  await test.step("가려진 화면에서 편 카드는 화면이 다시 보인 뒤에 적는다", async () => {
    await setVisibility("hidden");
    await page.getByRole("button", { name: "더 보기 2" }).click();
    await expect(cards).toHaveCount(5);
    await cards.last().scrollIntoViewIfNeeded();
    await expect(cards.last()).toBeInViewport();
    await page.clock.runFor(SEEN_SETTLE_MS * 4);
    expect(idsOf(calls)).toEqual(ids.slice(0, 3));
    await setVisibility("visible");
    await advanceClockUntil(
      page,
      SEEN_SETTLE_MS,
      async () => idsOf(calls).length >= 5,
      "편 카드의 본 기록",
    );
    expect(idsOf(calls)).toEqual(ids);
  });

  await test.step("추천을 열었다가 진행 상황으로 옮긴 뒤 온 카드는 추천으로 돌아온 뒤에 적는다", async () => {
    let release = () => {};
    const late = await stub(page, {
      prepareGate: new Promise<void>((resolve) => (release = resolve)),
    });
    await page.goto(RECOMMEND);
    await expect.poll(() => late.prepare).toBe(1);
    await tab(page, "진행 상황").click();
    await expect(page.getByTestId("work-board")).toBeVisible();
    release();
    // 카드가 목록에 들어왔지만 다른 탭이라 보이지 않는다.
    await expect(cards).toHaveCount(2);
    await expect(cards.first()).toBeHidden();
    await page.clock.runFor(SEEN_SETTLE_MS * 4);
    expect(late.shown).toEqual([]);
    await tab(page, "추천").click();
    await advanceClockUntil(
      page,
      SEEN_SETTLE_MS,
      async () => late.shown.length > 0,
      "추천으로 돌아온 뒤의 본 기록",
    );
    expect(late.shown).toEqual([{ ids: ids.slice(0, 2) }]);
  });

  await test.step("진행 상황 탭으로 연 화면은 추천을 열 때까지 적지 않고, 적지 못해도 알리지 않는다", async () => {
    const failed = await stub(page, { shownStatus: 500 });
    await page.goto("/todo");
    await expect(page.getByTestId("work-board")).toBeVisible();
    await page.clock.runFor(SEEN_SETTLE_MS * 4);
    expect(failed.shown).toEqual([]);
    await tab(page, "추천").click();
    await expect(cards).toHaveCount(2);
    await advanceClockUntil(
      page,
      SEEN_SETTLE_MS,
      async () => failed.shown.length > 0,
      "탭을 연 뒤의 본 기록",
    );
    await expect(cards).toHaveCount(2);
    await expect(page.getByTestId("task-catalog-notice")).toHaveCount(0);
  });
});

/** 기본 대화로 넘어가는 요청을 풀 때까지 붙잡는다. 미리 읽기도 붙잡아야 대화의 뼈대로 먼저 넘어가지 않으므로 화면을 열기 전에 부른다 */
async function holdChat(page: Page): Promise<() => void> {
  let release = () => {};
  const gate = new Promise<void>((resolve) => (release = resolve));
  await page.route(
    (url) => url.pathname === "/" && url.searchParams.has("_rsc"),
    async (route) => {
      await gate;
      await route.continue();
    },
  );
  return release;
}

/** 상세 창의 세 단추가 모두 꺼진 채 추천 탭에 남아 있다 */
async function expectPressedOnce(detail: Locator) {
  for (const name of ["숨기기", "시작하기", "이런 건 빼 줘"])
    await expect(detail.getByRole("button", { name })).toBeDisabled();
  await expect(detail.page()).toHaveURL(/\/todo\?tab=recommend$/);
}

test("이런 건 빼 줘는 카드를 빼고 제목이 든 말을 기본 대화에 보내며 넘어가기 전에 다시 눌리지 않고, 빼지 못하면 보내지 않고 창에 알린다 @both", async ({
  page,
}, testInfo) => {
  await routeBoard(page);
  const failed = await stub(page, { excludeStatus: 500 });
  const release = await holdChat(page);
  await page.goto(RECOMMEND);
  const cards = page.getByTestId("task-suggestion");
  await cards.first().getByRole("button").click();
  const detail = page.getByRole("dialog");
  const exclude = detail.getByRole("button", { name: "이런 건 빼 줘" });

  await test.step("빼지 못하면 추천 탭에 남아 다시 누를 수 있다", async () => {
    await exclude.click();
    await expect(detail.getByTestId("task-catalog-notice")).toHaveText(
      "제안을 빼지 못했어요. 다시 눌러 주세요",
    );
    expect(failed.exclude).toHaveLength(1);
    await expect(page).toHaveURL(/\/todo\?tab=recommend$/);
    await expect(exclude).toBeInViewport({ ratio: 1 });
    await expect(exclude).toBeEnabled();
    const overflow = await detail.evaluate(
      (element) => element.scrollWidth - element.clientWidth,
    );
    expect(overflow).toBeLessThanOrEqual(0);
    await page.screenshot({
      path: testInfo.outputPath(
        `suggestion-exclude-${page.viewportSize()!.width}.png`,
      ),
      animations: "disabled",
    });
  });

  await test.step("빼면 화면이 넘어가기 전에 목록에서 빠지고 단추가 꺼진 채이며, 기본 대화에 그 말이 한 번 간다", async () => {
    // 준비 응답은 그 카드를 여전히 준다. 카드가 빠지는 것은 화면이 뺐기 때문이다.
    const calls = await stub(page);
    await exclude.click();
    await expect(cards).toHaveText([/프린터 잉크/]);
    await expectPressedOnce(detail);
    release();
    const bubble = page.getByTestId("user-message");
    await expect(bubble).toHaveCount(1);
    await expect(bubble).toContainText(
      "「연말정산 서류 모아 드릴게요」 같은 제안은 빼 줘",
    );
    expect(calls.exclude).toEqual([
      `/api/task-catalog/suggestions/${SUGGESTIONS[0].id}/exclude`,
    ]);
    expect(calls.hide).toEqual([]);
    expect(calls.start).toEqual([]);
  });
});

test("시작하기는 시작한 뒤 기본 대화로 넘어가기 전에 단추를 다시 켜지 않는다", async ({
  page,
}) => {
  await routeBoard(page);
  const calls = await stub(page);
  const release = await holdChat(page);
  await page.goto(RECOMMEND);
  await page.getByTestId("task-suggestion").first().getByRole("button").click();
  const detail = page.getByRole("dialog");
  await detail.getByRole("button", { name: "시작하기" }).click();
  await expect(page.getByTestId("task-suggestion")).toHaveText([/프린터 잉크/]);
  await expectPressedOnce(detail);
  release();
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  expect(calls.start).toHaveLength(1);
});

test("근거가 있는 제안은 상세 창 제목 아래에 근거를 보이고 시작하면 비서의 제안 말풍선이 다시 읽어도 같으며, 근거가 없는 옛 제안은 근거 줄과 머리가 없다 @both", async ({
  page,
}, testInfo) => {
  await routeBoard(page);
  await stub(page, {
    prepare: { state: "READY", cards: [GROUNDED, SUGGESTIONS[0]] },
  });
  const cards = page.getByTestId("task-suggestion");
  const detail = page.getByRole("dialog");
  const evidence = detail.getByTestId("suggestion-evidence");
  const shoot = async (name: string) => {
    for (const colorScheme of ["light", "dark"] as const) {
      await page.emulateMedia({ colorScheme });
      await page.screenshot({
        path: testInfo.outputPath(
          `${name}-${page.viewportSize()!.width}-${colorScheme}.png`,
        ),
        animations: "disabled",
      });
    }
    await page.emulateMedia({ colorScheme: "light" });
  };

  await test.step("상세 창은 제목, 근거, 설명 순서이고 카드 목록에는 근거 줄이 따로 없다", async () => {
    await page.goto(RECOMMEND);
    await expect(cards).toHaveCount(2);
    await expect(page.getByTestId("suggestion-evidence")).toHaveCount(0);
    await cards.first().getByRole("button").click();
    await expect(evidence).toHaveText(`근거${EVIDENCE}`);
    const tops = await Promise.all(
      [
        detail.getByRole("heading", { name: GROUNDED.title }),
        evidence,
        detail.getByText(GROUNDED.description),
      ].map(async (item) => (await item.boundingBox())!.y),
    );
    expect([...tops].sort((a, b) => a - b)).toEqual(tops);
    expect(
      await detail.evaluate((item) => item.scrollWidth - item.clientWidth),
    ).toBeLessThanOrEqual(0);
    await shoot("suggestion-evidence");
  });

  const start = page.getByTestId("suggestion-start");
  const expectStart = async () => {
    await expect(start).toHaveCount(1);
    await expect(start).toContainText("비서의 제안");
    await expect(start.getByTestId("suggestion-start-goal")).toHaveText(
      GROUNDED.goal,
    );
    await expect(start.getByTestId("suggestion-start-step")).toHaveText([
      "1)조건 정하기",
      "2)찾기",
      "3)정리",
    ]);
    const line = start.getByTestId("suggestion-start-evidence");
    await expect(line).toHaveText(EVIDENCE);
    // 긴 근거는 한 줄에서 말줄임하고 말풍선이 화면을 넘지 않는다.
    // 저장된 행으로 바뀌며 다시 그려지는 사이에는 자리가 없어, 자리가 생길 때까지 다시 잰다.
    await expect
      .poll(async () => {
        const box = await line.boundingBox();
        return (
          box && {
            oneLine: box.height <= 24,
            inside:
              box.x >= 0 && box.x + box.width <= page.viewportSize()!.width,
          }
        );
      })
      .toEqual({ oneLine: true, inside: true });
    if (testInfo.project.name === "mobile")
      await expect
        .poll(() =>
          line.evaluate((item) => item.scrollWidth > item.clientWidth),
        )
        .toBe(true);
  };

  await test.step("시작하면 머리, 근거, 목표 글, 단계의 말풍선이고 대화를 다시 읽어도 같다", async () => {
    await detail.getByRole("button", { name: "시작하기" }).click();
    await expectStart();
    // 답이 저장될 때까지 기다려, 다시 읽은 대화의 말풍선이 저장된 행이게 한다.
    await expect(page.getByTestId("assistant-message").last()).toBeVisible();
    await page.reload();
    await expectStart();
    await start.evaluate((item) => item.scrollIntoView({ block: "center" }));
    await shoot("suggestion-start");
  });

  await test.step("근거가 없는 옛 제안은 근거 줄이 없고, 시작한 말풍선도 목표 글과 단계뿐이다", async () => {
    await page.goto(RECOMMEND);
    await cards.last().getByRole("button").click();
    await expect(detail.getByText(SUGGESTIONS[0].description)).toBeVisible();
    await expect(evidence).toHaveCount(0);
    await detail.getByRole("button", { name: "시작하기" }).click();
    const plain = page
      .getByTestId("user-message")
      .filter({ hasText: SUGGESTIONS[0].goal });
    await expect(plain).toContainText("이렇게 해 줘");
    await expect(plain).not.toContainText("비서의 제안");
    await expect(start).toHaveCount(1);
  });
});
