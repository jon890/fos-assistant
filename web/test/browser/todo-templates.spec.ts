import { expect, test } from "./fixtures.ts";
import { openStart, advanceClockUntil } from "./helpers.ts";

/**
 * 할 일 화면 「추천」 탭의 템플릿 카드다. 범주 칩과 카드 아이콘(docs/features/chat/single-chat-ui/spec.md REQ5, DECISION55), 상세 창과
 * 시작 글(docs/features/agent/task-catalog/spec.md REQ2, REQ3, REQ31)을 본다. 연결이 필요한 템플릿은 이 탭에 없고 연결 화면의 예시가
 * 보인다(`connector-examples.spec.ts`). 묶음 판정은 Control Plane 테스트가 보므로 여기서는 응답을 정해 두고 화면만 본다.
 */

const RECOMMEND = "/todo?tab=recommend";

const card = (
  id: string,
  title: string,
  category: string | null,
  icon: string | null,
  connector: [string, string] | null = null,
  steps: string[] = [],
) => ({
  connectorId: connector?.[0] ?? null,
  connectorTitle: connector?.[1] ?? null,
  id,
  title,
  prompt: `${title} 해 줘`,
  description: `${title} 설명`,
  category,
  icon,
  steps,
});

const BOARD = {
  available: [
    card("week-weather", "이번 주 날씨 정리", "daily", "cloud-sun"),
    card("reply-needed", "답장할 메일 골라내기", "mail", "inbox", [
      "gmail",
      "Gmail",
    ]),
    card("polish-message", "보낼 글 다듬기", "writing", "wand-sparkles"),
    card("future", "새 범주 사례", "future-kind", "rocket"),
  ],
  connectable: [
    card("holdings-today", "오늘 내 보유 종목 보기", "money", "trending-up", [
      "tossinvest",
      "토스증권",
    ]),
    card("send-note", "보낼 메일 초안 쓰기", "writing", "file-text", [
      "gmail",
      "Gmail",
    ]),
  ],
};

// 휴대폰(mobile)과 넓은 화면(desktop) 두 project 가 같은 검사를 돈다. 휴대폰 폭은 스펙 인수 조건대로 360px 로 줄여 본다.
test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  // 비서의 제안은 `todo-recommend.spec.ts` 가 본다. 여기서는 그날 제안이 없게 둔다.
  await page.route("**/api/task-catalog/suggestions/prepare", (route) =>
    route.fulfill({ json: { state: "NONE", cards: [] } }),
  );
});

test("범주 칩으로 범주를 고르면 템플릿이 좁혀지고 카드마다 아이콘이 보이며, 연결이 필요한 템플릿과 그 범주는 없다 @both", async ({
  page,
}, testInfo) => {
  const width = page.viewportSize()!.width;
  await page.route("**/api/use-cases", (route) =>
    route.fulfill({ json: BOARD }),
  );
  await page.goto(RECOMMEND);

  const chips = page
    .getByRole("group", { name: "범주" })
    .getByTestId("use-case-category");
  // 지금 맡길 수 있는 카드가 있는 범주만 정한 순서대로, 모르는 범주는 「그 밖」 이다. 연결이 필요한 카드만 있는 「돈·투자」 는 없다.
  await expect(chips).toHaveText(["전체", "일상", "메일", "글쓰기", "그 밖"]);
  await expect(chips.first()).toHaveAttribute("aria-pressed", "true");
  const available = page.getByTestId("use-case-available");
  await expect(available).toHaveCount(4);
  await expect(
    page.getByRole("heading", { name: "지금 맡길 수 있어요 4" }),
  ).toBeVisible();
  await expect(page.getByText("오늘 내 보유 종목 보기")).toHaveCount(0);
  await expect(
    page.getByRole("heading", { name: /연결하면 맡길 수 있어요/ }),
  ).toHaveCount(0);

  const icons = available.getByTestId("use-case-icon");
  await expect(icons.nth(0)).toHaveAttribute("data-icon", "cloud-sun");
  await expect(icons.nth(1)).toHaveAttribute("data-category", "mail");
  // 모르는 범주와 아이콘은 「그 밖」 과 기본 아이콘이다.
  await expect(icons.nth(3)).toHaveAttribute("data-category", "other");
  await expect(icons.nth(3)).toHaveAttribute("data-icon", "default");
  await expect(available.locator("svg").first()).toBeVisible();
  // 칩 줄이 넘쳐도 화면 전체가 옆으로 밀리지 않는다.
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(width);
  await page.screenshot({
    path: testInfo.outputPath(`use-cases-all-${width}.png`),
    fullPage: true,
    animations: "disabled",
  });

  await chips.filter({ hasText: "글쓰기" }).click();
  await expect(chips.filter({ hasText: "글쓰기" })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await expect(available).toHaveText([/보낼 글 다듬기/]);
  await expect(page.getByText("보낼 메일 초안 쓰기")).toHaveCount(0);
  await page.screenshot({
    path: testInfo.outputPath(`use-cases-writing-${width}.png`),
    fullPage: true,
    animations: "disabled",
  });

  await chips.filter({ hasText: "전체" }).click();
  await expect(available).toHaveCount(4);
});

test("범주가 하나뿐이면 칩 줄을 그리지 않는다", async ({ page }) => {
  await page.route("**/api/use-cases", (route) =>
    route.fulfill({
      json: {
        available: [
          card("week-weather", "이번 주 날씨 정리", "daily", "cloud-sun"),
        ],
        connectable: [],
      },
    }),
  );
  await page.goto(RECOMMEND);
  await expect(page.getByTestId("use-case-available")).toHaveCount(1);
  await expect(page.getByRole("group", { name: "범주" })).toHaveCount(0);
});

const SHOPPING_STEPS = [
  "물건과 예산 정하기",
  "찾고 비교하기",
  "고를 만한 세 개 알려 드리기",
];

/** 목록이 화면보다 길어 스크롤해야 아래 카드가 보이게 채우는 카드다 */
const FILLERS = Array.from({ length: 24 }, (_, index) =>
  card(
    `filler-${index}`,
    `채움 카드 ${index + 1}`,
    "daily",
    "cloud-sun",
    null,
    ["첫 단계", "둘째 단계"],
  ),
);

const DETAIL_BOARD = {
  available: [
    ...FILLERS,
    card("week-weather", "이번 주 날씨와 챙길 것", "daily", "cloud-sun", null, [
      "지역 정하기",
      "요일별 날씨 찾기",
    ]),
    card("day-trip", "주말 나들이 코스", "travel", "map", null, [
      "출발지와 함께 갈 사람 정하기",
      "갈 곳 찾기",
      "시간별 코스",
    ]),
    {
      ...card(
        "compare-products",
        "상품 비교해서 고르기",
        "shopping",
        "scale",
        ["naver-shopping", "네이버 쇼핑"],
        SHOPPING_STEPS,
      ),
      prompt: "네이버 쇼핑에서 살 물건을 찾아 비교해 줘",
    },
  ],
  connectable: [
    card(
      "reply-needed",
      "답장할 메일 골라내기",
      "mail",
      "inbox",
      ["gmail", "Gmail"],
      ["기간 정하기", "답장할 메일 고르기", "보낸 사람과 한 줄 요약"],
    ),
  ],
};

test("카드를 누르면 상세 창이 목표 글과 번호 단계를 보이고, 닫으면 목록이 그 자리 그대로다 @both", async ({
  page,
}, testInfo) => {
  const width = page.viewportSize()!.width;
  await page.route("**/api/use-cases", (route) =>
    route.fulfill({ json: DETAIL_BOARD }),
  );
  await page.goto(RECOMMEND);
  await expect(
    page.getByRole("heading", { name: "할 일", level: 1 }),
  ).toBeVisible();

  // 새 범주 「여행」 칩이 보이고, 고르면 여행 카드만 남는다.
  const chips = page
    .getByRole("group", { name: "범주" })
    .getByTestId("use-case-category");
  await expect(chips.filter({ hasText: "여행" })).toHaveCount(1);

  // 목록 아래쪽의 카드까지 스크롤한 뒤 연다. 닫은 뒤 같은 자리에 있어야 한다.
  const shopping = page
    .getByTestId("use-case-available")
    .filter({ hasText: "상품 비교해서 고르기" });
  await shopping.scrollIntoViewIfNeeded();
  const scrolled = await page.evaluate(
    () => document.querySelector("main")?.scrollTop ?? 0,
  );
  expect(scrolled).toBeGreaterThan(0);
  const before = await shopping.boundingBox();
  await shopping.getByRole("button").click();

  const detail = page.getByRole("dialog");
  await expect(detail).toBeVisible();
  await expect(
    detail.getByRole("heading", { name: "상품 비교해서 고르기" }),
  ).toBeVisible();
  await expect(detail.getByTestId("use-case-icon")).toHaveAttribute(
    "data-icon",
    "scale",
  );
  await expect(detail.getByTestId("use-case-detail-goal")).toHaveText(
    "네이버 쇼핑에서 살 물건을 찾아 비교해 줘",
  );
  await expect(detail.getByTestId("use-case-detail-step")).toHaveText([
    "1물건과 예산 정하기",
    "2찾고 비교하기",
    "3고를 만한 세 개 알려 드리기",
  ]);
  await expect(detail.getByRole("button", { name: "시작하기" })).toBeVisible();
  // 휴대폰에서는 창이 화면 아래 끝에 붙어 올라온다.
  const box = (await detail.boundingBox())!;
  expect(Math.round(box.y + box.height)).toBe(page.viewportSize()!.height);
  await page.screenshot({
    path: testInfo.outputPath(`use-case-detail-${width}.png`),
    animations: "disabled",
  });

  await detail.getByRole("button", { name: "상세 창 닫기" }).click();
  await expect(detail).toHaveCount(0);
  await expect.poll(() => shopping.boundingBox()).toEqual(before);

  await chips.filter({ hasText: "여행" }).click();
  await expect(page.getByTestId("use-case-available")).toHaveText([
    /주말 나들이 코스/,
  ]);
});

test("시작하기를 누르면 기본 대화로 옮겨 내 말풍선에 목표 글과 번호 단계가 함께 보인다", async ({
  page,
}) => {
  await page.route("**/api/use-cases", (route) =>
    route.fulfill({ json: DETAIL_BOARD }),
  );
  await page.goto(RECOMMEND);
  await page
    .getByTestId("use-case-available")
    .filter({ hasText: "상품 비교해서 고르기" })
    .getByRole("button")
    .click();
  const sending = page.waitForRequest("**/api/chat/stream");
  await page
    .getByRole("dialog")
    .getByRole("button", { name: "시작하기" })
    .click();
  // 사용자가 직접 쓴 글로 세지 않게 표시해 보내되 말풍선은 그대로 그린다.
  expect((await sending).postDataJSON()).toMatchObject({ button: true });

  const bubble = page.getByTestId("user-message");
  await expect(bubble).toHaveCount(1);
  await expect(bubble).toContainText(
    "네이버 쇼핑에서 살 물건을 찾아 비교해 줘",
  );
  await expect(bubble).toContainText("이렇게 해 줘");
  await expect(bubble).toContainText("1) 물건과 예산 정하기");
  await expect(bubble).toContainText("3) 고를 만한 세 개 알려 드리기");
  // 넘긴 글은 한 번 보내고 지운다.
  expect(
    await page.evaluate(() => sessionStorage.getItem("use-case-prompt")),
  ).toBeNull();
  // 실행을 남기고 끝내면 늦게 도착한 실행을 다음 테스트의 `holdNextRun` 이 대신 붙잡는다. 답까지 받고 끝낸다.
  await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
    timeout: 30_000,
  });
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0, { timeout: 30_000 });
});

test("답이 도는 중에 시작하기를 누르면 목표 글과 단계가 대기 말풍선으로 들어가고 답이 끝나면 보낸 말풍선이 된다", async ({
  page,
  hermes,
}) => {
  await page.clock.install();
  await page.route("**/api/use-cases", (route) =>
    route.fulfill({ json: DETAIL_BOARD }),
  );
  // 앞 검사가 답을 기다리지 않고 끝나 그 실행이 늦게 올 수 있다. 이 검사가 보낸 질문의 실행만 붙잡는다.
  await hermes.holdNextRun("먼저 보낸 질문");
  await openStart(page);
  await page.getByRole("textbox", { name: "메시지" }).fill("먼저 보낸 질문");
  await page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "보내기" })
    .click();
  await hermes.waitForHeldRun();

  await page.goto(RECOMMEND);
  await page
    .getByTestId("use-case-available")
    .filter({ hasText: "상품 비교해서 고르기" })
    .getByRole("button")
    .click();
  const queueing = page.waitForRequest(
    (request) =>
      request.method() === "POST" && request.url().endsWith("/pending"),
  );
  await page
    .getByRole("dialog")
    .getByRole("button", { name: "시작하기" })
    .click();
  expect((await queueing).postDataJSON()).toMatchObject({ button: true });

  const queued = page.getByTestId("queued-bubble");
  await expect(queued).toHaveCount(1);
  await expect(queued).toContainText(
    "네이버 쇼핑에서 살 물건을 찾아 비교해 줘",
  );
  await expect(queued).toContainText("1) 물건과 예산 정하기");

  await hermes.releaseHeldRun();
  // 새로 연 화면은 도는 답을 3초마다 다시 묻는다. 그 주기를 넘긴다.
  await advanceClockUntil(
    page,
    3_000,
    async () => (await queued.count()) === 0,
    "답이 끝났는데 대기 말풍선이 남아 있다",
  );
  const sent = page.getByTestId("user-message");
  await expect(sent).toHaveCount(2, { timeout: 30_000 });
  await expect(sent.nth(1)).toContainText("3) 고를 만한 세 개 알려 드리기");
  const stop = page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "중지" });
  await advanceClockUntil(
    page,
    3_000,
    async () => (await stop.count()) === 0,
    "이어 보낸 답이 끝났는데 중지가 남아 있다",
  );
});
