import { expect, test } from "./fixtures.ts";
import { messagePages, sliceMessages } from "./message-pages.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 입력창 위 진행 띠를 본다(docs/features/agent/work-in-view/spec.md 의 REQ4, REQ5). 실제 대화 하나를 만들고 그 대화의 페이지 조회는
 * 80줄짜리 기록으로, 카드 목록은 대역으로 바꾼다. 최근 30줄(51번부터)만 처음 받으므로 그보다 앞 답에 달린 카드는 앞 기록에 있다.
 * 휴대폰 폭은 스펙대로 360px 로 줄여 본다.
 */

const SIZE = 80;
const SHOPPING = {
  code: "shopping",
  name: "쇼핑 담당",
  icon: null,
  color: null,
};

type Row = Record<string, unknown> & {
  id: number;
  executionId: number | null;
  replacesMessageId: number | null;
};

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

/** 짝수 번 답의 실행 번호다. 카드가 이 답에 달린다. */
const executionOf = (messageId: number) => 9000 + messageId;

/** 실제 대화를 하나 만들고, 그 대화의 페이지 조회를 실제 줄을 본뜬 80줄 기록으로 바꾼다. */
async function longConversation(
  page: Page,
  /** 80번 답을 다시 만든 새 버전(81번)을 둔다. 80번 답은 이전 버전으로 숨는다 */
  regenerated = false,
): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text: `진행 띠 검사 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  const { messages } = (await (
    await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    )
  ).json()) as { messages: Row[] };
  const user = messages.find((message) => message.role === "USER")!;
  const assistant = messages.find((message) => message.role === "ASSISTANT")!;
  const rows: Row[] = Array.from({ length: SIZE }, (_, index) => {
    const id = index + 1;
    const answer = id % 2 === 0;
    return {
      ...(answer ? assistant : user),
      id,
      executionId: answer ? executionOf(id) : null,
      activity: null,
      replacesMessageId: null,
      reply: null,
      content: `${id}번째 메시지\n\n긴 대화의 한 줄이에요. 화면을 채우려고 문단을 둘 둬요.`,
    };
  });
  if (regenerated)
    rows.push({
      ...rows[79],
      id: 81,
      executionId: executionOf(81),
      replacesMessageId: 80,
      content: "80번째 답의 새 버전",
    });
  await page.route(messagePages(conversationId), (route: Route) => {
    const url = new URL(route.request().url());
    // 답의 실행 번호로 여는 요청은 그 답의 메시지 번호 주변으로 바꿔 자른다.
    const execution = url.searchParams.get("aroundExecution");
    if (execution !== null) {
      url.searchParams.delete("aroundExecution");
      const row = rows.find((one) => one.executionId === Number(execution));
      url.searchParams.set("around", String(row?.id ?? 0));
    }
    return route.fulfill({ json: sliceMessages(rows, url.toString()) });
  });
  return conversationId;
}

function work(
  workId: number,
  answerMessageId: number,
  state: TaskCard["state"],
  extra: Partial<TaskCard> = {},
): TaskCard {
  return taskCardFixture({
    workId,
    answerExecutionId: executionOf(answerMessageId),
    state,
    agent: SHOPPING,
    title: `일 ${workId}`,
    startedAt: new Date(Date.now() - 4 * 60_000 - 5_000).toISOString(),
    subtasks: [
      {
        subtaskId: workId * 10,
        asks: [],
        name: `일 ${workId}`,
        agent: SHOPPING,
        state: state === "NEEDS_ACTION" ? "NEEDS_ACTION" : "RUNNING",
        progress: null,
        handoffIds: [],
        approvalIds: [],
        offerIds: [],
        report: null,
        stepCount: 0,
        lastStepAt: null,
      },
    ],
    ...extra,
  });
}

async function routeTasks(
  page: Page,
  conversationId: string,
  cards: () => unknown[],
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) =>
      route.fulfill({
        json: { cards: cards(), recheckAt: new Date().toISOString() },
      }),
  );
}

/** 띠가 뜨기를 기다린다. 띠는 0.4초 뒤에 뜨는데 기본 대기는 갈수록 드물게 다시 봐 0.8초에 알아챈다. */
const stripShown = (strip: Locator) =>
  expect.poll(() => strip.isVisible(), { intervals: [20] }).toBe(true);

test("실패한 줄이 먼저 끝나도 진행 띠의 단계 위치와 실패 셈을 구분하고 카드의 실제 성공 수와 일치한다 @both", async ({
  page,
}) => {
  const conversationId = await longConversation(page);
  const multi = work(1, 60, "RUNNING", { workTitle: "장보기" });
  const base = multi.subtasks[0];
  multi.subtasks = [
    { ...base, subtaskId: 1, name: "쿠팡 조회", state: "FAILED" },
    { ...base, subtaskId: 2, name: "컬리 조회", state: "RUNNING" },
    { ...base, subtaskId: 3, name: "비교", state: "QUEUED" },
  ];
  await routeTasks(page, conversationId, () => [multi]);
  await page.goto(`/chat/${conversationId}`);

  const strip = page.getByTestId("work-strip");
  await stripShown(strip);
  await expect(strip).toContainText("2/3 컬리 조회 · 1건 실패");
  await expect(strip).toHaveAttribute(
    "aria-label",
    /장보기, 2\/3 컬리 조회 · 1건 실패/,
  );
  await strip.click();
  const card = page.locator(
    '[data-testid="task-card"][data-task-key="work:1"]',
  );
  await expect(card.getByTestId("work-card-count")).toHaveText(
    "3건 가운데 0건 끝남, 1건 실패",
  );
  await expect(card.getByTestId("task-card-name")).toBeInViewport();
  await expect(strip).toHaveCount(0);
});

test("화면 밖의 진행 중 카드는 띠 한 줄로 알리고 누르면 앞 기록이라도 그 카드로 간다 @both", async ({
  page,
}) => {
  // 카드만 다르고 기록은 같아 한 대화를 카드만 바꿔 다시 연다.
  const conversationId = await longConversation(page);
  let cards: TaskCard[] = [];
  await routeTasks(page, conversationId, () => cards);

  await test.step("맡긴 답 아래 진행 중 카드가 화면 밖이면 입력창 위에 띠 한 줄이 뜨고, 누르면 그 카드로 가며 카드가 보이면 띠가 숨는다", async () => {
    cards = [
      work(1, 60, "RUNNING", {
        title: "구매 준비",
        progress: { text: "판매처 옵션 목록을 읽는 중", toolName: null },
      }),
    ];
    await page.goto(`/chat/${conversationId}`);

    const strip = page.getByTestId("work-strip");
    const card = page.locator(
      '[data-testid="task-card"][data-task-key="work:1"]',
    );
    await expect(card).toHaveCount(1);
    await stripShown(strip);
    await expect(strip).toHaveAttribute(
      "aria-label",
      "구매 준비, 판매처 옵션 목록을 읽는 중, 4분째, 카드로 가기",
    );
    // 띠는 입력창 바로 위에 한 줄이다.
    const stripBox = (await strip.boundingBox())!;
    const composer = (await page
      .getByRole("textbox", { name: "메시지" })
      .boundingBox())!;
    expect(stripBox.y).toBeLessThan(composer.y);
    expect(stripBox.height).toBeLessThan(60);

    await strip.click();
    await expect(card.getByTestId("task-card-name")).toBeInViewport();
    await expect(strip).toHaveCount(0);

    // 띠를 누른 뒤 몇 그림 동안은 카드가 밀려나면 화면이 다시 그 카드로 간다(`scrollWhenDrawn`). 그 사이에 입력창을 키우면 가려지지 않는다.
    // 기다리는 그림 수는 `scrollWhenDrawn` 의 `settle`(10)보다 커야 한다.
    await page.evaluate(async () => {
      for (let frame = 0; frame < 15; frame += 1)
        await new Promise(requestAnimationFrame);
    });
    // 카드 머리가 입력창 바로 위에 보일 때 여러 줄을 써 입력창이 커지면 머리가 그 뒤로 가린다. 스크롤하지 않아도 띠가 다시 뜬다.
    const shell = page.getByTestId("composer-shell");
    await expect
      .poll(
        async () => {
          const top = (await shell.boundingBox())!.y;
          const gap = await card
            .getByTestId("task-card-name")
            .evaluate((head, top) => {
              const off = top - 24 - head.getBoundingClientRect().bottom;
              head.closest('[data-testid="message-scroll"]')!.scrollTop -= off;
              return Math.abs(off);
            }, top);
          return gap;
        },
        { intervals: [20] },
      )
      .toBeLessThan(2);
    await expect(strip).toHaveCount(0);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("한 줄\n두 줄\n세 줄\n네 줄\n다섯 줄");
    await stripShown(strip);
    await page.getByRole("textbox", { name: "메시지" }).fill("");
  });

  await test.step("앞 기록에 있는 진행 중 카드는 대화 끝에 그리지 않고 띠가 알리며, 띠를 누르면 앞 기록을 불러와 그 카드로 간다", async () => {
    cards = [work(1, 10, "RUNNING", { title: "영화 예매" })];
    await page.goto(`/chat/${conversationId}`);

    await expect(page.locator('[data-message-id="80"]')).toBeVisible();
    const strip = page.getByTestId("work-strip");
    await stripShown(strip);
    await expect(strip).toContainText("영화 예매");
    // 맡긴 답(10번)을 받지 않아 카드는 어디에도 그려지지 않는다(DECISION18).
    await expect(page.getByTestId("task-card")).toHaveCount(0);

    await strip.click();
    await expect(page.locator('[data-message-id="10"]')).toHaveCount(1);
    const card = page.locator(
      '[data-testid="task-card"][data-task-key="work:1"]',
    );
    await expect(card.getByTestId("task-card-name")).toBeInViewport();
    await expect(strip).toHaveCount(0);
  });

  await test.step("화면 밖 일이 둘이고 그 가운데 사람 차례인 일이 있으면 띠는 그 일을 먼저 확인이 필요해요로 보이고 나머지를 외 1건으로 붙인다", async () => {
    cards = [
      work(1, 56, "RUNNING", { title: "구매 준비" }),
      work(2, 58, "NEEDS_ACTION", {
        title: "영화 예매",
        movedAt: new Date().toISOString(),
      }),
    ];
    await page.goto(`/chat/${conversationId}`);

    const strip = page.getByTestId("work-strip");
    await stripShown(strip);
    await expect(strip).toHaveAttribute("data-needs-action", "true");
    await expect(strip).toHaveAttribute("data-task-key", "work:2");
    await expect(strip).toHaveAttribute(
      "aria-label",
      "영화 예매, 확인이 필요해요, 외 1건, 카드로 가기",
    );
    // 위 막대의 「맡긴 일 N건」 과 다른 수라 그 말을 쓰지 않는다(DECISION20).
    await expect(strip).not.toContainText("맡긴 일");

    await strip.click();
    await expect(
      page
        .locator('[data-testid="task-card"][data-task-key="work:2"]')
        .getByTestId("task-card-name"),
    ).toBeInViewport();
  });
});

/**
 * 카드 머리의 화면 안팎 알림이 전달된 뒤, 띠를 미루는 시간(SETTLE_MS 0.4초)보다 길게 시계를 넘긴다.
 * 새로 건 감시의 첫 알림은 화면이 먼저 건 감시의 알림보다 늦게 온다. 그 전에 시계를 넘기면 띠를 만들 타이머가 아직 없다.
 */
async function passStripDelay(head: Locator) {
  await head.evaluate(
    (element) =>
      new Promise<void>((resolve) => {
        const observer = new IntersectionObserver(() => {
          observer.disconnect();
          resolve();
        });
        observer.observe(element);
      }),
  );
  await head.page().clock.runFor(1_000);
}

test("진행 중 카드가 화면 안에 있으면 첫 그림부터 띠가 한 번도 생기지 않고, 화면 안에 새 카드가 생겨도 마찬가지다 @both", async ({
  page,
}) => {
  // 띠가 생길 만큼의 시간은 가상 시계로 넘긴다.
  await page.clock.install();
  const conversationId = await longConversation(page);
  let cards: unknown[] = [work(1, 80, "RUNNING", { title: "구매 준비" })];
  await routeTasks(page, conversationId, () => cards);
  // 띠가 문서에 한 번이라도 들어오면 적는다. 그렸다 지우는 것도 대화 영역을 밀기 때문이다(rule-61).
  await page.addInitScript(() => {
    const flag = window as unknown as { stripSeen?: number };
    flag.stripSeen = 0;
    new MutationObserver(() => {
      if (document.querySelector('[data-testid="work-strip"]'))
        flag.stripSeen = (flag.stripSeen ?? 0) + 1;
    }).observe(document, { childList: true, subtree: true });
  });
  const seen = () =>
    page.evaluate(
      () => (window as unknown as { stripSeen?: number }).stripSeen ?? 0,
    );
  await page.goto(`/chat/${conversationId}`);

  const head = (key: string) =>
    page
      .locator(`[data-testid="task-card"][data-task-key="${key}"]`)
      .getByTestId("task-card-name");
  await expect(head("work:1")).toBeInViewport();
  await page.waitForResponse(
    `**/api/chat/conversations/${conversationId}/tasks`,
  );
  await passStripDelay(head("work:1"));
  expect(await seen(), "처음 연 화면").toBe(0);
  cards = [
    work(1, 80, "RUNNING", { title: "구매 준비" }),
    work(2, 78, "RUNNING", { title: "영화 예매" }),
  ];
  await expect(head("work:2")).toBeInViewport();
  // 다시 읽기가 한 번 더 돈 뒤에도 띠가 생긴 적이 없다.
  await page.waitForResponse(
    `**/api/chat/conversations/${conversationId}/tasks`,
  );
  await passStripDelay(head("work:2"));
  expect(await seen()).toBe(0);
});

test("이전 버전에 숨은 카드는 띠를 눌러 그 버전을 열고 간다 @both", async ({
  page,
}) => {
  await test.step("카드가 달린 답이 이전 버전으로 숨어 있으면 띠를 눌러 그 버전을 열고 카드로 가며, 카드가 보이면 띠가 숨는다", async () => {
    const conversationId = await longConversation(page, true);
    await routeTasks(page, conversationId, () => [
      work(1, 80, "RUNNING", { title: "구매 준비" }),
    ]);
    await page.goto(`/chat/${conversationId}`);

    await expect(page.getByText("80번째 답의 새 버전")).toBeVisible();
    const strip = page.getByTestId("work-strip");
    await expect(strip).toBeVisible();
    await expect(page.getByTestId("task-card")).toHaveCount(0);

    await strip.click();
    const card = page.locator(
      '[data-testid="task-card"][data-task-key="work:1"]',
    );
    await expect(card.getByTestId("task-card-name")).toBeInViewport();
    await expect(strip).toHaveCount(0);
  });

  await test.step("사람 차례가 끝나 다시 도는 옮긴 카드의 자리 메시지가 이전 버전으로 숨어 있으면 띠를 눌러 그 버전을 열고 옮긴 카드로 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await longConversation(page, true);
    await routeTasks(page, conversationId, () => [
      work(1, 10, "RUNNING", {
        title: "영화 예매",
        movedAt: new Date().toISOString(),
        movedAfterMessageId: 80,
      }),
    ]);
    await page.goto(`/chat/${conversationId}`);

    const strip = page.getByTestId("work-strip");
    await expect(strip).toBeVisible();
    // 맡긴 답(10번)도 옮긴 자리(80번)도 화면에 없어 카드는 그려지지 않는다.
    await expect(page.getByTestId("task-card")).toHaveCount(0);

    await strip.click();
    const card = page.locator(
      '[data-testid="task-card"][data-task-key="work:1"]',
    );
    await expect(card.getByTestId("task-card-name")).toBeInViewport();
    await expect(strip).toHaveCount(0);
  });
});
