import type { Locator, Page, Route } from "@playwright/test";
import { expect, setSession, test } from "./fixtures.ts";
import {
  advanceClockUntil,
  expectJustAboveMenu,
  isolatedUser,
} from "./helpers.ts";

/** 카드가 보인 것으로 세기까지 머무는 시간이다. 화면의 `SEEN_SETTLE_MS` 와 같다. */
const SEEN_SETTLE_MS = 300;

/**
 * 할 일 화면의 두 탭과 「추천」 탭의 비서의 제안(docs/features/agent/task-catalog/spec.md REQ13, REQ14, REQ15, REQ23, REQ24, REQ30, REQ31, REQ32), 대기
 * 카드의 「이어 하기」(REQ33)에서 배치와 화면 이동, 실제로 보이는 카드, 다시 읽은 대화를 본다. 제안 만들기와 이어 하기 판정은 Control Plane
 * 테스트가 본다. 응답마다 보이는 글과 단추, 보내는 요청은 `test/node/recommend-tab.test.ts` 와 `test/node/todo-board.test.ts` 가 본다. 템플릿
 * 카드와 상세 창은 `todo-templates.spec.ts` 가 본다.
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
  connectable: [
    {
      ...template("send-note", "보낼 메일 초안 쓰기", "writing"),
      connectorId: "demo-mail",
      connectorTitle: "검사용 메일",
    },
  ],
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
  /** 「이런 건 빼 줘」 요청의 경로다 */
  exclude: string[];
  /** 본 기록 요청마다의 본문이다 */
  shown: unknown[];
  start: string[];
  prepare: number;
};

/**
 * 할 일 화면이 부르는 추천 경로를 정한 응답으로 막고 빼기, 본 기록, 시작 요청을 모은다.
 * 한 테스트에서 다시 부르면 나중 응답이 앞의 것을 덮고 요청은 새로 센다.
 */
async function stub(
  page: Page,
  {
    cards = SUGGESTIONS,
    /** 주면 준비 응답을 이 약속이 풀릴 때까지 늦춘다 */
    prepareGate = Promise.resolve() as Promise<unknown>,
    excludeStatus = 204,
  } = {},
): Promise<Calls> {
  const calls: Calls = { exclude: [], shown: [], start: [], prepare: 0 };
  const noContent = (route: Route) => route.fulfill({ status: 204 });
  await page.route("**/api/use-cases", (route) =>
    route.fulfill({ json: BOARD }),
  );
  await page.route("**/api/task-catalog/suggestions/prepare", async (route) => {
    calls.prepare++;
    await prepareGate;
    return route.fulfill({ json: { state: "READY", cards } });
  });
  await page.route("**/api/task-catalog/suggestions/shown", (route) => {
    calls.shown.push(route.request().postDataJSON());
    return noContent(route);
  });
  await page.route("**/api/task-catalog/suggestions/*/hide", noContent);
  await page.route("**/api/task-catalog/suggestions/*/restore", noContent);
  await page.route("**/api/task-catalog/suggestions/*/exclude", (route) => {
    calls.exclude.push(new URL(route.request().url()).pathname);
    return excludeStatus === 204
      ? noContent(route)
      : route.fulfill({
          status: excludeStatus,
          json: { code: "INTERNAL_ERROR", message: "" },
        });
  });
  await page.route("**/api/task-catalog/suggestions/*/start", (route) => {
    calls.start.push(new URL(route.request().url()).pathname);
    const { goal, steps, evidence } = GROUNDED;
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
/** 작업 트리와 완료한 일 읽기를 대역한다. 진행 중과 완료 열은 비운다 */
async function routeBoard(page: Page, waiting: unknown[] = []) {
  await page.route("**/api/work-tree", (route: Route) =>
    route.fulfill({ json: { waiting, running: [] } }),
  );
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
}

function tab(page: Page, name: "진행 상황" | "추천") {
  return page.getByRole("tab", { name: new RegExp(`^${name}`) });
}

// 휴대폰 폭은 스펙 인수 조건대로 360px 로 줄여 본다.
test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

test("할 일 화면은 모르는 탭 값도 진행 상황과 대기 수로 열고, 추천을 열 때에만 제안 준비를 보내 칩, 제안, 템플릿 순서로 놓으며, 메뉴의 할 일은 진행 상황을 연다 @both", async ({
  page,
  context,
}, testInfo) => {
  await setSession(context, isolatedUser(testInfo, "todo-tabs"));
  const calls = await stub(page, { cards: FIVE });
  await routeBoard(page, [STOPPED]);
  const created = await page.request.post("/api/follow-ups", {
    data: { title: "치과 예약하기", dueAt: null, waiting: false },
  });
  expect(created.ok(), await created.text()).toBeTruthy();
  await page.goto("/todo?tab=unknown");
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
    page.getByRole("heading", { name: /^지금 맡길 수 있어요/ }),
  ).toBeVisible();
  await page.screenshot({
    path: testInfo.outputPath(
      `todo-recommend-${page.viewportSize()!.width}.png`,
    ),
    fullPage: true,
    animations: "disabled",
  });

  // 메뉴의 「할 일」 은 진행 상황을 연다.
  await page
    .getByRole("navigation", { name: "주요 화면" })
    .getByRole("link", { name: /^할 일/ })
    .click();
  await expect(page).toHaveURL(/\/todo$/);
  await expect(tab(page, "진행 상황")).toHaveAttribute("aria-selected", "true");
});

test("살아 있는 카드를 이어 하면 결과를 넘기고 기본 대화로 옮기며, 대화 화면이 그 결과를 한 번 꺼내고 메시지는 보내지 않는다", async ({
  page,
}) => {
  await stub(page);
  await routeBoard(page, [STOPPED]);
  await page.route("**/api/task-catalog/resume", (route) =>
    route.fulfill({
      json: {
        outcome: "LIVE",
        conversationId: "00000000-0000-4000-8000-000000000000",
        defaultChat: true,
        target: { kind: "approval", id: "1", messageId: null, askIndex: null },
      },
    }),
  );
  await page.goto("/todo");
  await page.getByRole("button", { name: "이어 하기" }).click();
  await expect(page.getByTestId("composer-shell")).toBeVisible();
  await expect
    .poll(() =>
      page.evaluate(() => sessionStorage.getItem("task-catalog-resume")),
    )
    .toBeNull();
  await expect(page.getByTestId("user-message")).toHaveCount(0);
});

test("본 기록은 다른 탭에 가린 카드와 가려진 화면의 카드를 세지 않고, 실제로 보인 카드의 번호만 한 번씩 보낸다 @both", async ({
  page,
}) => {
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
  let release = () => {};
  const calls = await stub(page, {
    cards: FIVE,
    prepareGate: new Promise<void>((resolve) => (release = resolve)),
  });
  /** 머무는 시간을 넘기고, 그때 보낸 요청이 있었다면 `calls` 에 닿을 때까지 기다린다. 뒤에 보낸 요청의 답이 오면 앞의 것도 닿았다 */
  const settleShown = async () => {
    await page.clock.runFor(SEEN_SETTLE_MS * 4);
    await page.evaluate(async () => {
      await fetch("/api/use-cases");
    });
  };
  const cards = page.getByTestId("task-suggestion");

  await test.step("추천을 열었다가 진행 상황으로 옮긴 뒤 온 카드는 적지 않는다", async () => {
    await page.goto(RECOMMEND);
    await expect.poll(() => calls.prepare).toBe(1);
    await tab(page, "진행 상황").click();
    await expect(page.getByTestId("work-board")).toBeVisible();
    release();
    await expect(cards).toHaveCount(3);
    await expect(cards.first()).toBeHidden();
    await settleShown();
    expect(calls.shown).toEqual([]);
  });

  await test.step("추천으로 돌아오면 보인 3장을 한 요청에 번호만 담아 보낸다", async () => {
    await tab(page, "추천").click();
    await advanceClockUntil(
      page,
      SEEN_SETTLE_MS,
      async () => calls.shown.length > 0,
      "추천으로 돌아온 뒤의 본 기록",
    );
    expect(calls.shown).toEqual([{ ids: ids.slice(0, 3) }]);
  });

  await test.step("가려진 화면에서 편 카드는 화면이 다시 보인 뒤에 적는다", async () => {
    const seen = () =>
      calls.shown.flatMap((body) => (body as { ids: string[] }).ids);
    await setVisibility("hidden");
    await page.getByRole("button", { name: "더 보기 2" }).click();
    await expect(cards).toHaveCount(5);
    await cards.last().scrollIntoViewIfNeeded();
    await expect(cards.last()).toBeInViewport();
    // 화면이 카드를 봤다고 받은 뒤에 시계를 돌린다. 나중에 만든 관찰자는 화면의 관찰자 뒤에 불린다.
    await cards.last().evaluate(
      (card) =>
        new Promise<void>((resolve) => {
          const seen = new IntersectionObserver(() => {
            seen.disconnect();
            resolve();
          });
          seen.observe(card);
        }),
    );
    await settleShown();
    expect(seen()).toEqual(ids.slice(0, 3));
    await setVisibility("visible");
    await advanceClockUntil(
      page,
      SEEN_SETTLE_MS,
      async () => seen().length >= 5,
      "편 카드의 본 기록",
    );
    expect(seen()).toEqual(ids);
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

test("숨김 알림은 메뉴 바로 위에 붙고, 이런 건 빼 줘는 빼지 못하면 창에 알리며 빼면 넘어가기 전에 다시 눌리지 않고 제목이 든 말을 기본 대화에 보낸다 @both", async ({
  page,
}, testInfo) => {
  await routeBoard(page);
  const failed = await stub(page, { excludeStatus: 500 });
  const release = await holdChat(page);
  await page.goto(RECOMMEND);
  const cards = page.getByTestId("task-suggestion");
  const detail = page.getByRole("dialog");

  await test.step("목록이 화면보다 길면 숨김 알림은 떠 있는 메뉴 바로 위에 붙는다", async () => {
    await cards.first().getByRole("button").click();
    await detail.getByRole("button", { name: "숨기기" }).click();
    await expect(detail).toHaveCount(0);
    const notice = page.getByTestId("task-catalog-hidden");
    await expect(notice).toContainText("숨겼어요");
    if (testInfo.project.name === "mobile") {
      const size = page.viewportSize()!;
      await page.setViewportSize({ width: 360, height: 420 });
      await expectJustAboveMenu(page, notice);
      await page.setViewportSize(size);
    }
    await notice.getByRole("button", { name: "되돌리기" }).click();
    await expect(notice).toHaveCount(0);
    await expect(cards).toHaveText([/연말정산/, /프린터 잉크/]);
  });

  await cards.first().getByRole("button").click();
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
    expect(calls.start).toEqual([]);
  });
});

test("근거가 있는 제안은 상세 창 제목 아래에 근거를 보이고 시작하면 비서의 제안 말풍선이 다시 읽어도 같으며, 뒤로 가면 추천 탭이 열린다 @both", async ({
  page,
}, testInfo) => {
  await routeBoard(page);
  const calls = await stub(page, { cards: [GROUNDED, SUGGESTIONS[0]] });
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
    expect(calls.start).toEqual([
      `/api/task-catalog/suggestions/${GROUNDED.id}/start`,
    ]);
    // 답이 저장될 때까지 기다려, 다시 읽은 대화의 말풍선이 저장된 행이게 한다.
    await expect(page.getByTestId("assistant-message").last()).toBeVisible();
    await page.reload();
    await expectStart();
    await start.evaluate((item) => item.scrollIntoView({ block: "center" }));
    await shoot("suggestion-start");
  });

  await test.step("대화에서 뒤로 가면 추천 탭이 열린다", async () => {
    await page.goBack();
    await expect(page).toHaveURL(/\/todo\?tab=recommend$/);
    await expect(tab(page, "추천")).toHaveAttribute("aria-selected", "true");
    await expect(page.getByTestId("use-case-available")).toHaveCount(2);
  });
});
