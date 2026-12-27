import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { LARGE_TEXT_WAYS } from "./large-text.ts";
import { horizontalOverflow, openScreen } from "./screens.ts";
import { exchange, saveName, signInAsNewPerson } from "./new-person.ts";
import { touchProblems } from "./touch-targets.ts";
import type {
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

// 이름 옆 종 단추와 알림 화면을 본다(docs/features/chat/notifications/README.md).
// 목록 응답은 대역이다. 조용한 시간의 판정과 저장은 백엔드 테스트가 본다.

type Item = {
  id: string;
  kind: string;
  title: string;
  body: string;
  targetType: string | null;
  targetId: string | null;
  createdAt: string;
  createdInQuietHours: boolean;
  readAt: string | null;
};

function item(index: number, createdAt: string, over: Partial<Item> = {}) {
  return {
    id: `aaaaaaaa-bbbb-4ccc-8ddd-${String(index).padStart(12, "0")}`,
    kind: "TASK_SUCCEEDED",
    title: `알림 ${index}`,
    body: "",
    targetType: "CONNECTIONS",
    targetId: null,
    createdAt,
    createdInQuietHours: false,
    readAt: "2026-12-01T00:00:00Z",
    ...over,
  };
}

const QUIET = { createdInQuietHours: true };
const UNREAD = { readAt: null };

const MIXED: Item[] = [
  item(1, "2026-12-24T01:10:00Z", {
    ...UNREAD,
    title: "승인을 기다리는 요청이 있어요",
    body: "「메모 쓰기」",
  }),
  item(2, "2026-12-23T22:30:00Z", {
    ...UNREAD,
    title: "기본 도구를 켜지 못했어요",
    body: "관리자가 볼 까닭이 아주 길게 이어져 좁은 화면의 한 줄을 넘는 글이에요",
    targetType: null,
  }),
  // 서울 12월 24일 새벽과 12월 23일 밤은 한 밤이다.
  item(3, "2026-12-23T18:00:00Z", {
    ...QUIET,
    ...UNREAD,
    title: "「아침 뉴스 정리」 실행을 마쳤어요",
  }),
  item(4, "2026-12-23T14:20:00Z", {
    ...QUIET,
    title: "「사진 정리」 실행이 실패했어요",
  }),
  // 그 앞 밤이다.
  item(5, "2026-12-22T14:00:00Z", { ...QUIET, title: "다시 연결이 필요해요" }),
  item(6, "2026-12-22T03:00:00Z", { title: "「가계부」 실행을 마쳤어요" }),
];

/** 목록 응답을 대역으로 바꾼다. 돌려준 객체를 고치면 다음 읽기부터 바뀐다. */
async function serve(page: Page, items: Item[]) {
  const state = {
    items,
    fail: false,
    nextCursor: null as string | null,
    more: [] as Item[],
    /** 응답을 붙잡아 둔다. 끝나면 그때의 `items` 로 답한다 */
    hold: null as Promise<void> | null,
  };
  await page.route("**/api/notifications?*", async (route) => {
    if (state.hold) await state.hold;
    if (state.fail) {
      await route.fulfill({
        status: 502,
        json: { code: "CONTROL_PLANE_UNAVAILABLE", message: "down" },
      });
      return;
    }
    const cursor = new URL(route.request().url()).searchParams.get("cursor");
    await route.fulfill({
      json: {
        items: cursor ? state.more : state.items,
        nextCursor: cursor ? null : state.nextCursor,
        unreadCount: state.items.filter((row) => row.readAt === null).length,
      },
    });
  });
  return state;
}

/** 낮인 때로 멈춰 두고 연다. 「오늘」 과 조용한 시간인지가 검사를 돌린 때에 따라 달라지지 않게 한다 */
async function openList(page: Page, now = "2026-12-24T10:30:00+09:00") {
  await page.clock.setFixedTime(new Date(now));
  await openScreen(page, "/notifications");
}

/** 새 알림이 온 것을 알려 열어 둔 목록을 다시 읽게 한다 */
async function reread(page: Page) {
  await page.evaluate(() =>
    window.dispatchEvent(new CustomEvent("notifications-changed")),
  );
}

async function narrow(page: Page, testInfo: TestInfo) {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
}

async function shoot(page: Page, testInfo: TestInfo, name: string) {
  await testInfo.attach(name, {
    body: await page.screenshot({ animations: "disabled" }),
    contentType: "image/png",
  });
}

test("알림 화면은 최근 것부터 밤사이로 묶어 보이고 갈 곳 없는 줄은 누를 수 없으며, 낮에 정한 조용한 시간은 따로 묶고 알림이 없으면 한 줄만 보인다 @both", async ({
  page,
}, testInfo) => {
  await narrow(page, testInfo);
  const state = await serve(page, MIXED);
  await openList(page);

  await test.step("알림 화면은 최근 것부터 보이고 밤마다 밤사이로 묶으며 갈 곳 없는 줄은 누를 수 없다", async () => {
    const rows = page.getByTestId("notification-item");
    await expect(rows).toHaveCount(6);
    for (const [index, row] of MIXED.entries())
      await expect(rows.nth(index)).toContainText(row.title);
    await expect(page.getByRole("heading", { level: 2 })).toHaveText([
      "오늘",
      "밤사이",
      "12월 22일 밤사이",
      "12월 22일",
    ]);
    const nights = page.getByRole("region", { name: "밤사이" });
    await expect(nights).toHaveCount(2);
    await expect(nights.nth(0).getByTestId("notification-item")).toHaveCount(2);
    await expect(nights.nth(1).getByTestId("notification-item")).toHaveCount(1);
    await expect(rows.filter({ hasText: "읽지 않음" })).toHaveCount(3);
    await expect(rows.nth(0)).toContainText("오전 10:10");

    await expect(rows.nth(1).getByRole("link")).toHaveCount(0);
    await expect(rows.nth(0).getByRole("link")).toHaveAttribute(
      "href",
      `/n/${MIXED[0].id}`,
    );
    expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);
    // 본문은 제목 아래 한 줄이고, 긴 글은 읽히는 만큼 보인 뒤 말줄임으로 끝난다.
    const title = (await rows.nth(1).getByText(MIXED[1].title).boundingBox())!;
    const body = rows.nth(1).getByTestId("notification-body");
    const bodyBox = (await body.boundingBox())!;
    expect(bodyBox.y).toBeGreaterThanOrEqual(title.y + title.height);
    expect(bodyBox.width).toBeGreaterThanOrEqual(150);
    expect(
      await body.evaluate((node) => getComputedStyle(node).textOverflow),
    ).toBe("ellipsis");
    // 줄 사이의 구분선 1px 만 다를 수 있다.
    const heights = [
      (await rows.nth(0).boundingBox())!.height,
      (await rows.nth(1).boundingBox())!.height,
    ];
    expect(Math.abs(heights[0] - heights[1])).toBeLessThanOrEqual(1);
    expect(await touchProblems(page)).toEqual([]);
    await shoot(page, testInfo, "list");
  });

  await test.step("낮에 정한 조용한 시간에 온 묶음은 조용한 시간이라고 적고 밤사이 묶음과 섞지 않는다", async () => {
    state.items = [
      item(1, "2026-12-24T05:30:00Z", QUIET),
      item(2, "2026-12-24T04:10:00Z", QUIET),
      // 같은 날 새벽이다.
      item(3, "2026-12-23T18:00:00Z", QUIET),
    ];
    await reread(page);
    const day = page.getByRole("region", { name: "조용한 시간" });
    const night = page.getByRole("region", { name: "밤사이" });
    await expect(day.getByTestId("notification-item")).toHaveCount(2);
    await expect(night.getByTestId("notification-item")).toHaveCount(1);
    await expect(day).not.toContainText("밤사이");
    await shoot(page, testInfo, "quiet-day");
  });

  await test.step("알림이 없으면 한 줄만 보이고 모두 읽음이 없다", async () => {
    state.items = [];
    await reread(page);
    await expect(page.getByText("아직 온 알림이 없어요")).toBeVisible();
    await expect(page.getByRole("button", { name: "모두 읽음" })).toHaveCount(
      0,
    );
    await shoot(page, testInfo, "empty");
  });
});

test("알림을 불러오지 못하면 다시 읽고, 모두 읽음의 실패와 성공을 알리며, 더 보기는 다음 쪽을 잇는다", async ({
  page,
}, testInfo) => {
  const state = await serve(page, MIXED);
  state.fail = true;
  await openList(page);

  await test.step("불러오지 못하면 알리고, 다시 읽기를 누르면 목록이 나온다", async () => {
    const failure = page.locator('[data-slot="load-failure"]');
    await expect(failure).toBeVisible();
    await expect(page.getByText("아직 온 알림이 없어요")).toHaveCount(0);
    await shoot(page, testInfo, "failure");
    state.fail = false;
    await failure.getByRole("button", { name: "다시 읽기" }).click();
    await expect(page.getByTestId("notification-item")).toHaveCount(6);
  });

  await test.step("모두 읽음이 실패하면 목록을 그대로 두고 알린다", async () => {
    await page.route("**/notifications", (route) =>
      route.request().method() === "POST" ? route.abort() : route.fallback(),
    );
    await page.getByRole("button", { name: "모두 읽음" }).click();
    await expect(
      page.getByText(
        "모두 읽음으로 바꾸지 못했어요. 잠시 뒤 다시 시도해 주세요.",
      ),
    ).toBeVisible();
    await expect(page.getByTestId("notification-item")).toHaveCount(6);
    await page.unroute("**/notifications");
  });

  await test.step("모두 읽음은 읽지 않은 것이 있을 때만 있고, 누르면 서버에서 바꾼 뒤 목록을 다시 읽는다", async () => {
    state.items = MIXED.filter((row) => row.readAt === null);
    await reread(page);
    const rows = page.getByTestId("notification-item");
    await expect(rows).toHaveCount(3);
    await expect(rows.filter({ hasText: "읽지 않음" })).toHaveCount(3);

    state.items = state.items.map((row) => ({
      ...row,
      readAt: "2026-12-24T02:00:00Z",
    }));
    const action = page.waitForResponse(
      (response) =>
        response.request().method() === "POST" &&
        response.request().headers()["next-action"] !== undefined,
    );
    const button = page.getByRole("button", { name: "모두 읽음" });
    await button.click();
    expect((await action).status()).toBe(200);
    await expect(button).toHaveCount(0);
    await expect(rows).toHaveCount(3);
    await expect(rows.filter({ hasText: "읽지 않음" })).toHaveCount(0);
    await expect(page.getByText("모두 읽음으로 바꾸지 못했어요")).toHaveCount(
      0,
    );
  });

  await test.step("목록을 다시 읽는 동안에는 더 보기를 누를 수 없고, 다 읽으면 새 알림이 맨 위에 보이고 더 보기가 다음 쪽을 잇는다", async () => {
    const rows = page.getByTestId("notification-item");
    // 목록은 편 줄 수만큼 다시 읽는다. 앞 조건의 줄이 남지 않게 한 번 비운다.
    state.items = [];
    await reread(page);
    await expect(rows).toHaveCount(0);
    state.items = MIXED.slice(1, 3);
    state.nextCursor = "next";
    state.more = MIXED.slice(3);
    await reread(page);
    const more = page.getByRole("button", { name: "더 보기" });
    await expect(rows).toHaveCount(2);
    await expect(more).toBeEnabled();

    let release = () => {};
    state.hold = new Promise<void>((resolve) => {
      release = resolve;
    });
    state.items = MIXED.slice(0, 3);
    await reread(page);
    await expect(more).toBeDisabled();
    release();
    await expect(rows).toHaveCount(3);
    await expect(rows.first()).toContainText(MIXED[0].title);

    // 더 보기는 다음 쪽을 뒤에 잇고 같은 밤이면 한 묶음에 넣는다.
    await more.click();
    await expect(rows).toHaveCount(6);
    await expect(page.getByTestId("notification-quiet")).toHaveCount(2);
    await expect(more).toHaveCount(0);
  });
});

test("이름 옆 종 단추는 읽지 않은 수를 보이고 알림 화면을 열며 이름과 한 줄을 덮지 않는다 @both", async ({
  page,
}, testInfo) => {
  await narrow(page, testInfo);
  const code = await signInAsNewPerson(page, testInfo, "bell", "종 보는 사람");
  await page.goto(`/agents/${code}`);
  await saveName(page, "토리");
  const state = await serve(page, MIXED);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  await exchange(page, "종 단추 검사", 1);

  const bell = page.getByTestId("notification-bell").filter({ visible: true });
  await expect(bell).toHaveAccessibleName("알림, 읽지 않음 3");
  const name = page
    .getByTestId(
      testInfo.project.name === "mobile"
        ? "top-bar-title"
        : "header-assistant-name",
    )
    .first();
  const [bellBox, nameBox] = [
    (await bell.boundingBox())!,
    (await name.boundingBox())!,
  ];
  expect(bellBox.width).toBeGreaterThanOrEqual(44);
  expect(bellBox.height).toBeGreaterThanOrEqual(44);
  expect(bellBox.x).toBeGreaterThanOrEqual(nameBox.x + nameBox.width);
  // 보이는 동그라미의 아래 끝이 이름 알약과 같아 아래 한 줄을 덮지 않는다.
  expect(
    Math.abs(bellBox.y + bellBox.height - (nameBox.y + nameBox.height)),
  ).toBeLessThanOrEqual(1);
  expect(await touchProblems(page)).toEqual([]);
  await shoot(page, testInfo, "bell");

  state.items = MIXED.map((row) => ({
    ...row,
    readAt: "2026-12-24T02:00:00Z",
  }));
  await bell.click();
  await expect(page).toHaveURL(/\/notifications$/);
  await expect(page.getByTestId("notification-item")).toHaveCount(6);
});

test("조용한 시간에 열면 언제까지 모아 두는지 알리고, 그 시간에 온 것은 오늘에 둔다 @both", async ({
  page,
}, testInfo) => {
  await narrow(page, testInfo);
  await page.route("**/api/push/settings", (route) =>
    route.fulfill({
      json: { quietHours: { enabled: true, start: "22:00", end: "07:00" } },
    }),
  );
  await serve(page, [
    item(1, "2026-12-24T14:40:00Z", { ...QUIET, ...UNREAD }),
    item(2, "2026-12-24T09:20:00Z"),
    item(3, "2026-12-23T18:00:00Z", QUIET),
  ]);
  await openList(page, "2026-12-24T23:50:00+09:00");
  await expect(
    page.getByText("오전 7시까지 소리 없이 모아 둬요"),
  ).toBeVisible();
  const today = page.getByRole("region", { name: "오늘" });
  await expect(today.getByTestId("notification-item")).toHaveCount(2);
  await expect(page.getByRole("region", { name: "밤사이" })).toHaveCount(1);
  await shoot(page, testInfo, "quiet-now");
});

test("조용한 시간 설정이 늦게 와도 그때까지 목록을 그리지 않아 줄이 밀리지 않는다", async ({
  page,
}) => {
  let release = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route("**/api/push/settings", async (route) => {
    await held;
    await route.fulfill({
      json: { quietHours: { enabled: true, start: "22:00", end: "07:00" } },
    });
  });
  await serve(page, MIXED);
  const listed = page.waitForResponse("**/api/notifications?*");
  // `openScreen` 은 뼈대가 없어질 때까지 기다리므로 쓰지 않는다.
  await page.clock.setFixedTime(new Date("2026-12-24T23:50:00+09:00"));
  await page.goto("/notifications");
  await (await listed).finished();
  // 읽지 않은 수가 와 단추가 보이면 목록 응답은 이미 반영됐다.
  await expect(page.getByRole("button", { name: "모두 읽음" })).toBeVisible();
  await expect(page.getByTestId("notification-item")).toHaveCount(0);
  release();
  await expect(page.getByTestId("notification-quiet-now")).toBeVisible();
  await expect(page.getByTestId("notification-item")).toHaveCount(6);
});

test("조용한 시간을 읽지 못해도 목록은 보이고 안내만 없다", async ({
  page,
}) => {
  await page.route("**/api/push/settings", (route) => route.abort());
  await serve(page, MIXED);
  await openList(page, "2026-12-24T23:50:00+09:00");
  await expect(page.getByTestId("notification-item")).toHaveCount(6);
  await expect(page.getByTestId("notification-quiet-now")).toHaveCount(0);
});

test("100줄을 넘게 편 뒤 새 알림이 와 다시 읽어도 편 줄과 보던 자리가 그대로다", async ({
  page,
}) => {
  let rows = Array.from({ length: 150 }, (_, index) =>
    item(
      index + 1,
      new Date(Date.UTC(2026, 11, 24) - index * 60_000).toISOString(),
    ),
  );
  // 서버처럼 한 번에 100줄까지만 주고, 커서 줄의 다음부터 잇는다.
  await page.route("**/api/notifications?*", (route) => {
    const query = new URL(route.request().url()).searchParams;
    const cursor = query.get("cursor");
    const from = cursor ? rows.findIndex((row) => row.id === cursor) + 1 : 0;
    const to = from + Math.min(100, Number(query.get("limit")));
    return route.fulfill({
      json: {
        items: rows.slice(from, to),
        nextCursor: to < rows.length ? rows[to - 1].id : null,
        unreadCount: 0,
      },
    });
  });
  await openList(page);
  const shown = page.getByTestId("notification-item");
  for (const count of [30, 60, 90, 120]) {
    await expect(shown).toHaveCount(count);
    if (count < 120)
      await page.getByRole("button", { name: "더 보기" }).click();
  }
  const last = page.getByText("알림 119", { exact: true });
  await last.scrollIntoViewIfNeeded();

  rows = [
    item(999, "2026-12-24T01:00:00Z", { title: "새로 온 알림" }),
    ...rows,
  ];
  await page.evaluate(() =>
    window.dispatchEvent(new CustomEvent("notifications-changed")),
  );
  await expect(shown.first()).toContainText("새로 온 알림");
  await expect(shown).toHaveCount(120);
  await expect(last).toBeInViewport();
  await page.getByRole("button", { name: "더 보기" }).click();
  await expect(shown).toHaveCount(150);
});

test("글자를 200% 로 키운 320px 에서 390px 까지 긴 알림 제목이 줄을 바꿔 모두 보이고 본문은 한 줄, 시각은 화면 안, 읽지 않음 점은 제목 옆에 남는다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 800 });
  const titles = [
    "「매주 월요일 아침에 지난주 메일과 일정 정리하기」 실행을 마쳤어요",
    "WeeklyReportSummaryForEveryMondayMorning",
  ];
  await serve(
    page,
    titles.map((title, index) =>
      item(index, "2026-12-24T01:10:00Z", {
        ...UNREAD,
        title,
        body: "본문이 길게 이어져 좁은 화면의 한 줄을 넘는 글이에요",
      }),
    ),
  );
  await openList(page);
  await page.locator("html").evaluate(LARGE_TEXT_WAYS["글자 200%"]);

  for (const width of [320, 360, 390])
    await test.step(`${width}px`, async () => {
      await page.setViewportSize({ width, height: 800 });
      for (const [index, title] of titles.entries()) {
        const row = page.getByTestId("notification-item").nth(index);
        const box = (await row.getByRole("link").boundingBox())!;
        for (const part of [row.getByText(title), row.locator("time")]) {
          // 말줄임이나 넘침이 있으면 글의 폭이 상자보다 크다.
          expect(
            await part.evaluate((node) => {
              const text = document.createRange();
              text.selectNodeContents(node);
              return (
                text.getBoundingClientRect().right -
                node.getBoundingClientRect().right
              );
            }),
          ).toBeLessThanOrEqual(1);
          const partBox = (await part.boundingBox())!;
          expect(partBox.x + partBox.width).toBeLessThanOrEqual(
            box.x + box.width,
          );
        }
        const titleBox = (await row.getByText(title).boundingBox())!;
        const dot = (await row.locator("span.bg-signal").boundingBox())!;
        expect(dot.x).toBeGreaterThanOrEqual(titleBox.x + titleBox.width);
        expect(dot.y).toBeGreaterThanOrEqual(titleBox.y);
        const lineHeight = await row
          .getByText(title)
          .evaluate((node) => parseFloat(getComputedStyle(node).lineHeight));
        // 제목의 첫 줄 높이 안이다.
        expect(dot.y + dot.height).toBeLessThanOrEqual(titleBox.y + lineHeight);
        const body = row.getByTestId("notification-body");
        expect(
          await body.evaluate(
            (node) =>
              node.clientHeight / parseFloat(getComputedStyle(node).lineHeight),
          ),
        ).toBeLessThanOrEqual(1.1);
        expect((await body.boundingBox())!.width).toBeGreaterThanOrEqual(100);
      }
      expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);
    });
});
