import type { Page, Route } from "@playwright/test";
import { expect, test } from "./fixtures.ts";
import { advanceClockUntil } from "./helpers.ts";

/** 제안을 고르는 동안 화면이 상태를 다시 읽는 주기다. 화면의 `SUGGESTION_POLL_MS` 와 같다. */
const SUGGESTION_POLL_MS = 5_000;

/**
 * 맡길 일 탭의 맞춤 카드 화면(docs/features/agent/task-catalog/spec.md REQ6, REQ8, REQ12, REQ13, REQ14, REQ15)을 본다.
 * 이어서 하기 판정과 제안 만들기는 Control Plane 테스트가 보므로 여기서는 응답을 정해 두고 화면과 보내는 요청만 본다.
 */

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
  connectable: [],
};

const stoppedAt = (daysAgo: number) =>
  new Date(Date.now() - daysAgo * 86_400_000).toISOString();

const RESUME = [
  {
    id: "action:3f2c0000-0000-4000-8000-000000000001",
    title: "연말정산 서류 모으기",
    waitingFor: "네이버 로그인",
    stoppedAt: stoppedAt(1),
  },
  {
    id: "ask:101",
    title: "저녁 메뉴 고르기",
    waitingFor: "메뉴 고르기",
    stoppedAt: stoppedAt(0),
  },
  {
    id: "ask:102",
    title: "항공권 찾기",
    waitingFor: "",
    stoppedAt: stoppedAt(0),
  },
  {
    id: "question:103",
    title: "주말 나들이 코스",
    waitingFor: "출발지",
    stoppedAt: stoppedAt(2),
  },
];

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

type Calls = {
  hide: unknown[];
  restore: string[];
  start: string[];
  prepare: number;
  polls: number;
  /** 숨기기 응답과 되돌리기 요청이 서버에 닿은 순서다 */
  order: string[];
};

/** 탭이 부르는 경로를 정한 응답으로 막고 숨기기, 되돌리기, 시작 요청을 모은다 */
async function stub(
  page: Page,
  {
    resume = RESUME,
    prepare = { state: "READY", cards: SUGGESTIONS } as unknown,
    poll = prepare,
    resumeAnswer = { outcome: "RESUMED" } as unknown,
    /** 주면 숨기기 응답을 이 약속이 풀릴 때까지 늦춘다 */
    hideGate = Promise.resolve() as Promise<unknown>,
    /** 주면 이어서 하기 읽기 응답을 이 약속이 풀릴 때까지 늦춘다 */
    resumeGate = Promise.resolve() as Promise<unknown>,
    startStatus = 200,
    restoreStatus = 204,
  } = {},
): Promise<Calls> {
  const calls: Calls = {
    hide: [],
    restore: [],
    start: [],
    prepare: 0,
    polls: 0,
    order: [],
  };
  await page.route("**/api/use-cases", (route) =>
    route.fulfill({ json: BOARD }),
  );
  await page.route("**/api/task-catalog/resume", async (route) => {
    if (route.request().method() !== "GET")
      return route.fulfill({ json: resumeAnswer });
    await resumeGate;
    return route.fulfill({ json: { cards: resume } });
  });
  await page.route("**/api/task-catalog/suggestions/prepare", (route) => {
    calls.prepare++;
    return route.fulfill({ json: prepare });
  });
  await page.route("**/api/task-catalog/suggestions", (route) => {
    calls.polls++;
    return route.fulfill({ json: poll });
  });
  const noContent = (route: Route) => route.fulfill({ status: 204 });
  await page.route("**/api/task-catalog/**/hide", async (route) => {
    calls.hide.push({
      url: new URL(route.request().url()).pathname,
      body: route.request().postDataJSON(),
    });
    await hideGate;
    calls.order.push("hide");
    return noContent(route);
  });
  await page.route("**/api/task-catalog/**/restore", (route) => {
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
    const card = SUGGESTIONS.find((item) =>
      route.request().url().includes(item.id),
    )!;
    return route.fulfill({ json: { goal: card.goal, steps: card.steps } });
  });
  return calls;
}

// 휴대폰 폭은 스펙 인수 조건대로 360px 로 줄여 본다.
test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

test("전체에서는 이어서 하기와 비서의 제안 절이 템플릿 위에 있고, 절마다 3장 뒤 더 보기로 나머지를 편다 @both", async ({
  page,
}, testInfo) => {
  await stub(page);
  await page.goto("/use-cases");

  const resume = page.getByTestId("task-resume");
  await expect(resume).toHaveCount(3);
  await expect(resume.first()).toContainText("연말정산 서류 모으기");
  await expect(resume.first()).toContainText(
    "네이버 로그인을 기다리다 어제 멈췄어요",
  );
  await expect(resume.nth(2)).toContainText("오늘 멈췄어요");
  await expect(page.getByTestId("task-suggestion")).toHaveCount(2);

  // 맨 위가 이어서 하기, 그 아래 비서의 제안, 그 아래 범주 칩과 템플릿이다.
  const order = await page.evaluate(() =>
    [
      "#task-catalog-resume",
      "#task-catalog-suggestions",
      '[aria-label="범주"]',
      "#use-cases-available",
    ].map(
      (selector) =>
        document.querySelector(selector)!.getBoundingClientRect().top,
    ),
  );
  expect([...order].sort((a, b) => a - b)).toEqual(order);
  // 제안 카드는 템플릿 목록에 다시 나오지 않는다.
  await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  await page.screenshot({
    path: testInfo.outputPath(`task-catalog-${page.viewportSize()!.width}.png`),
    fullPage: true,
    animations: "disabled",
  });

  await page
    .getByTestId("task-catalog-resume")
    .getByRole("button", { name: "더 보기 1" })
    .click();
  await expect(resume).toHaveCount(4);
  await expect(resume.nth(3)).toContainText(
    "출발지를 기다리다 그저께 멈췄어요",
  );
  await expect(
    page
      .getByTestId("task-catalog-resume")
      .getByRole("button", { name: /더 보기/ }),
  ).toHaveCount(0);
});

test("하다 만 일과 제안이 없으면 두 절의 머리도 없다", async ({ page }) => {
  await stub(page, { resume: [], prepare: { state: "NONE", cards: [] } });
  await page.goto("/use-cases");
  await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  await expect(page.getByRole("heading", { name: "이어서 하기" })).toHaveCount(
    0,
  );
  await expect(page.getByRole("heading", { name: "비서의 제안" })).toHaveCount(
    0,
  );
  await expect(page.getByTestId("task-suggestions-preparing")).toHaveCount(0);
});

test("범주 칩을 고르면 두 절이 사라지고 그 범주의 제안 카드가 템플릿 위에 온다 @both", async ({
  page,
}) => {
  await stub(page);
  await page.goto("/use-cases");
  const chips = page
    .getByRole("group", { name: "범주" })
    .getByTestId("use-case-category");
  // 템플릿이 없는 「생활과 서류」 도 제안 카드가 있어 칩이 보인다.
  await expect(chips).toHaveText(["전체", "일상", "쇼핑", "생활과 서류"]);

  await chips.filter({ hasText: "쇼핑" }).click();
  await expect(page.getByRole("heading", { name: "이어서 하기" })).toHaveCount(
    0,
  );
  await expect(page.getByRole("heading", { name: "비서의 제안" })).toHaveCount(
    0,
  );
  await expect(page.getByTestId("task-resume")).toHaveCount(0);
  await expect(page.getByTestId("task-suggestion")).toHaveText([
    /프린터 잉크 다시 찾아 드릴게요/,
  ]);
  const suggestionTop = (await page
    .getByTestId("task-suggestion")
    .boundingBox())!.y;
  const templateTop = (await page
    .getByTestId("use-case-available")
    .boundingBox())!.y;
  expect(suggestionTop).toBeLessThan(templateTop);
  await expect(page.getByTestId("use-case-available")).toHaveText([
    /상품 비교해서 고르기/,
  ]);

  await chips.filter({ hasText: "전체" }).click();
  await expect(
    page.getByRole("heading", { name: "이어서 하기" }),
  ).toBeVisible();
  await expect(
    page.getByRole("heading", { name: "비서의 제안" }),
  ).toBeVisible();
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
  await page.goto("/use-cases");
  const preparing = page.getByTestId("task-suggestions-preparing");
  await expect(preparing).toHaveText("비서가 제안을 고르는 중이에요");
  // 템플릿은 기다리지 않고 바로 쓴다.
  await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  // 상태 읽기는 5초마다라 한 번 돈 뒤에 바뀐다.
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

test("제안을 숨기면 카드가 사라지고, 화면 아래 되돌리기를 누르면 제자리로 돌아온다 @both", async ({
  page,
}) => {
  const calls = await stub(page);
  await page.goto("/use-cases");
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

test("하다 만 일을 숨기면 그 멈춤 열쇠로 숨기기를 보내고 탭에서 빠진다", async ({
  page,
}) => {
  const calls = await stub(page);
  await page.goto("/use-cases");
  await page.getByTestId("task-resume").first().getByRole("button").click();
  const detail = page.getByRole("dialog");
  await expect(detail).toContainText("네이버 로그인을 기다리다 어제 멈췄어요");
  await expect(detail.getByRole("button", { name: "이어 하기" })).toBeVisible();
  await detail.getByRole("button", { name: "숨기기" }).click();
  await expect(page.getByTestId("task-resume").first()).toContainText(
    "저녁 메뉴 고르기",
  );
  await expect.poll(() => calls.hide.length).toBe(1);
  const [hidden] = calls.hide as { url: string; body: { id: string } }[];
  expect(hidden).toMatchObject({
    url: "/api/task-catalog/resume/hide",
    body: { id: RESUME[0].id },
  });
});

test("제안의 시작하기는 시작을 적고 기본 대화에서 목표 글과 번호 단계를 내 말풍선으로 보낸다", async ({
  page,
}) => {
  const calls = await stub(page);
  await page.goto("/use-cases");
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

test("이미 이어 가고 있는 일의 이어 하기는 창에 그 문구를 보이고 단추를 끈다", async ({
  page,
}) => {
  await stub(page, { resumeAnswer: { outcome: "ALREADY_RUNNING" } });
  await page.goto("/use-cases");
  await page.getByTestId("task-resume").first().getByRole("button").click();
  const detail = page.getByRole("dialog");
  await detail.getByRole("button", { name: "이어 하기" }).click();
  await expect(detail.getByTestId("task-catalog-notice")).toHaveText(
    "이미 이어 가고 있어요",
  );
  await expect(
    detail.getByRole("button", { name: "이어 하기" }),
  ).toBeDisabled();
  await expect(page).toHaveURL(/\/use-cases$/);
});

test("다시 시킨 이어 하기는 기본 대화로 옮기고, 살아 있는 카드면 넘긴 결과를 대화 화면이 한 번 꺼낸다", async ({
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
  await page.goto("/use-cases");
  await page.getByTestId("task-resume").first().getByRole("button").click();
  await page
    .getByRole("dialog")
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

test("숨기기 응답이 늦을 때 바로 되돌리기를 눌러도 되돌리기 요청은 숨기기가 끝난 뒤에 간다", async ({
  page,
}) => {
  let release!: () => void;
  const calls = await stub(page, {
    hideGate: new Promise<void>((resolve) => (release = resolve)),
  });
  await page.goto("/use-cases");
  await page.getByTestId("task-resume").first().getByRole("button").click();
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
  await expect(page.getByTestId("task-resume").first()).toContainText(
    "연말정산 서류 모으기",
  );
  expect(calls.restore).toEqual([]);
  release();
  await expect.poll(() => calls.order).toEqual(["hide", "restore"]);
  expect(calls.restore).toEqual(["/api/task-catalog/resume/restore"]);
});

test("그날 카드에 없는 제안을 시작하면 메시지를 보내지 않고 창에 알리며 목록에서 뺀다", async ({
  page,
}) => {
  const calls = await stub(page, { startStatus: 404 });
  await page.goto("/use-cases");
  await page.getByTestId("task-suggestion").first().getByRole("button").click();
  const detail = page.getByRole("dialog");
  await detail.getByRole("button", { name: "시작하기" }).click();
  await expect(detail.getByTestId("task-catalog-notice")).toHaveText(
    "지금은 없는 제안이에요. 탭을 다시 열면 새 제안을 볼 수 있어요",
  );
  await expect(detail.getByRole("button", { name: "시작하기" })).toBeDisabled();
  await expect(detail.getByRole("button", { name: "숨기기" })).toBeDisabled();
  await expect(page).toHaveURL(/\/use-cases$/);
  expect(calls.start).toHaveLength(1);
  await detail.getByRole("button", { name: "상세 창 닫기" }).click();
  await expect(page.getByTestId("task-suggestion")).toHaveText([/프린터 잉크/]);
});

test("이어서 하기 응답이 1.5초보다 늦으면 템플릿부터 그리고, 늦게 온 절은 그 뒤에 나타난다", async ({
  page,
}) => {
  let release!: () => void;
  await page.clock.install();
  await stub(page, {
    resumeGate: new Promise<void>((resolve) => (release = resolve)),
  });
  await page.goto("/use-cases");
  // 기다리는 동안에는 뼈대만 있고 템플릿이 먼저 끼지 않는다.
  await expect(page.getByTestId("use-case-available")).toHaveCount(0);
  await page.clock.runFor(1_600);
  await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  await expect(page.getByTestId("task-resume")).toHaveCount(0);
  release();
  await expect(page.getByTestId("task-resume")).toHaveCount(3);
});

test("이미 풀린 하다 만 일의 창에서는 숨기기를 누를 수 없다", async ({
  page,
}) => {
  await stub(page, { resumeAnswer: { outcome: "STOPPED" } });
  await page.goto("/use-cases");
  await page.getByTestId("task-resume").first().getByRole("button").click();
  const detail = page.getByRole("dialog");
  await detail.getByRole("button", { name: "이어 하기" }).click();
  await expect(detail.getByTestId("task-catalog-notice")).toHaveText(
    "그만둔 일이에요",
  );
  await expect(detail.getByRole("button", { name: "숨기기" })).toBeDisabled();
});

test("되돌리기 요청이 실패하면 카드를 다시 숨긴 상태로 맞추고 되돌리기를 다시 보인다 @both", async ({
  page,
}) => {
  const calls = await stub(page, { restoreStatus: 500 });
  await page.goto("/use-cases");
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
