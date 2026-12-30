import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

/**
 * 조건 지켜보기의 목록과 결과 메시지의 단추를 본다(condition-watch 스펙 REQ7, REQ8, REQ11, REQ12).
 *
 * <p>확인과 멈춤, 한 번만 이어서 하는 규칙은 backend `WatchTaskTest` 가 본다. 여기서는 서버가 주는 모양을 정해 화면이 그리고 부르는 것만 본다.
 */

const WATCH_ID = "0190f5b4-0000-7000-8000-00000000d001";
const BLOCKED_ID = "0190f5b4-0000-7000-8000-00000000d002";
const TURN_ID = "0190f5b4-0000-7000-8000-00000000d003";
const MESSAGE_ID = 9_000_000_050;
const ROOT = 9_300_050;

type State = "ACTIVE" | "PAUSED";

function task(id: string, title: string, overrides: Record<string, unknown>) {
  return {
    id,
    title,
    agentCode: "browser",
    agentName: "비서",
    instruction: "가상극장 토요일 저녁 회차를 본다",
    schedule: { type: "CRON", cron: "0 * * * *", fireAt: null },
    missedPolicy: "SKIP",
    notify: "ALWAYS",
    modelTier: null,
    state: "ACTIVE",
    nextFireAt: new Date(Date.now() + 3_600_000).toISOString(),
    lastFiredAt: null,
    contentHash: "hash",
    instructionUnconfirmed: false,
    instructionFromRequest: false,
    writeTarget: null,
    createdAt: new Date(Date.now() - 2 * 86_400_000).toISOString(),
    updatedAt: new Date().toISOString(),
    kind: "WATCH",
    dailyRuns: 24,
    lastCheck: null,
    ...overrides,
  };
}

/** 지켜보는 일 둘과 보통 작업 하나다. 멈추기와 다시 켜기가 목록과 하루 합계에 반영된다 */
async function routeTasks(page: Page, ended = false) {
  const states: Record<string, State> = {
    [WATCH_ID]: "ACTIVE",
    [BLOCKED_ID]: "PAUSED",
  };
  const calls: string[] = [];
  const seen = (state: string, blocked: boolean) => ({
    checkedAt: new Date(Date.now() - 20 * 60_000).toISOString(),
    state,
    blocked,
  });
  const tasks = () => [
    task(WATCH_ID, "가상극장 토요일 저녁 표", {
      state: states[WATCH_ID],
      ended,
      lastCheck: seen("아직 열린 회차가 없다", false),
    }),
    task(BLOCKED_ID, "가상상점 의자 값", {
      state: states[BLOCKED_ID],
      dailyRuns: 12,
      lastCheck: seen("비정상 접근 안내가 떴다", true),
    }),
    task(TURN_ID, "매일 아침 할 일 정리", {
      kind: "TURN",
      dailyRuns: 1,
      schedule: { type: "CRON", cron: "0 9 * * *", fireAt: null },
    }),
  ];
  await page.route(
    (url) => /^\/api\/tasks(\/[0-9a-f-]{36}(\/\w+)?)?$/.test(url.pathname),
    async (route: Route) => {
      const [, , , id, action] = new URL(route.request().url()).pathname.split(
        "/",
      );
      if (action === "pause" || action === "resume") {
        calls.push(`${action}:${id}`);
        states[id!] = action === "pause" ? "PAUSED" : "ACTIVE";
      }
      if (action === "runs") {
        await route.fulfill({ json: [] });
        return;
      }
      if (id) {
        await route.fulfill({ json: tasks().find((row) => row.id === id) });
        return;
      }
      const rows = tasks();
      await route.fulfill({
        json: {
          tasks: rows,
          dailyUsed: rows
            .filter((row) => row.state === "ACTIVE")
            .reduce((sum, row) => sum + row.dailyRuns, 0),
          dailyLimit: 48,
        },
      });
    },
  );
  return calls;
}

/** 기본 대화의 이력 끝에 지켜보기 결과 메시지와 그 뒤의 긴 답을 더한다 */
async function openRoomWithWatch(page: Page, halted: boolean, query = "") {
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("오늘 날씨 어때?");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  const result = {
    v: 1,
    kind: "WATCH",
    agent: { code: "browser", name: "비서" },
    lines: [
      { type: "WATCH_TITLE", text: "「가상극장 토요일 저녁 표」 소식이에요" },
      { type: "WATCH_NOTICE", text: "토요일 저녁 표가 나왔어요" },
      {
        type: "WATCH_STATE",
        text: "[가운데](https://evil.example.test) 좌석이 남았다",
        source: { kind: "WEB" },
        link: { kind: "ORIGINAL", url: "https://cinema.example.test/schedule" },
      },
    ],
    rootExecutionId: ROOT,
    detail: "",
    watch: { taskId: WATCH_ID, checkedAt: new Date().toISOString(), halted },
  };
  const row = (id: number, role: string, content: string) => ({
    id,
    role,
    content,
    senderName: null,
    executionId: role === "SYSTEM" ? ROOT : null,
    status: null,
    replacesMessageId: null,
    createdAt: new Date().toISOString(),
    delegations: [],
    deliveredResults: [],
    attachments: [],
    artifacts: [],
    reply: null,
    notice: null,
  });
  const tail = Array.from({ length: 80 }, (_, n) => `${n + 1}. 뒤에 온 줄`);
  await page.route(
    "**/api/chat/conversations/*/messages/page*",
    async (route: Route) => {
      const response = await route.fetch();
      const { messages } = (await response.json()) as {
        messages: Record<string, unknown>[];
      };
      await route.fulfill({
        response,
        json: asPage([
          ...messages,
          row(MESSAGE_ID, "SYSTEM", `[결과 메시지] ${JSON.stringify(result)}`),
          row(MESSAGE_ID + 1, "ASSISTANT", tail.join("\n")),
        ]),
      });
    },
  );
  await page.goto(`/${query}`);
  await expect(page).toHaveURL(CONVERSATION_URL);
  return page.getByTestId("result-message");
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("예약 작업 화면이 하루 합계와 지켜보는 일을 위에 보이고 목록에서 바로 멈추고 다시 켠다 @both", async ({
  page,
}, testInfo) => {
  const calls = await routeTasks(page);
  await page.goto("/tasks");

  await expect(page.getByTestId("daily-runs")).toHaveText(
    "하루 48번 가운데 25번을 쓰고 있어요",
  );
  const watches = page.getByTestId("watch-item");
  await expect(watches).toHaveCount(2);
  await expect(watches.first()).toContainText("1시간마다 · 하루 24번 · 3일째");
  await expect(watches.first()).toContainText("확인: 아직 열린 회차가 없다");
  await expect(page.getByTestId("task-item")).toHaveCount(1);

  // 사이트가 막아 멈춘 일은 까닭과 다시 켜면 생길 일을 보인다
  await expect(watches.nth(1)).toContainText("사이트가 접근을 막아 멈췄어요");
  await expect(watches.nth(1)).toContainText(
    "다시 켜면 다음 시각에 그 사이트에 다시 가요.",
  );

  const stop = watches.first().getByRole("button");
  await expect(stop).toHaveText("멈추기");
  // 손가락으로 누르는 폭은 44px, 넓은 화면은 36px 이다.
  expect((await stop.boundingBox())!.height).toBe(
    testInfo.project.name === "mobile" ? 44 : 36,
  );
  await stop.click();
  await expect(stop).toHaveText("다시 켜기");
  await expect(page.getByTestId("daily-runs")).toContainText("1번을");
  await stop.click();
  await expect(stop).toHaveText("멈추기");
  expect(calls).toEqual([`pause:${WATCH_ID}`, `resume:${WATCH_ID}`]);
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth - window.innerWidth,
    ),
  ).toBeLessThanOrEqual(0);
});

test("지켜보는 일의 상세에서 지시문은 읽기 전용이고 종류가 정한 알림, 놓친 실행, 모델 단계 칸이 없다", async ({
  page,
}) => {
  await routeTasks(page);
  await page.goto(`/tasks/${BLOCKED_ID}`);
  const instruction = page.getByLabel("지시", { exact: true });
  await expect(instruction).toHaveValue("가상극장 토요일 저녁 회차를 본다");
  await expect(instruction).not.toBeEditable();
  await expect(page.getByText("조건은 대화에서 바꿔 주세요")).toBeVisible();
  await expect(page.getByLabel("이름", { exact: true })).toBeEditable();
  // 화면 머리에도 「알림」 이름이 있어 폼의 칸은 id 로 찾는다
  for (const id of ["task-notify", "task-missed-policy", "task-model-tier"])
    await expect(page.locator(`#${id}`)).toHaveCount(0);
  await expect(page.getByLabel("시각", { exact: true })).not.toContainText(
    "한 번",
  );
  await expect(
    page.getByText("사이트가 접근을 막아 멈췄어요", { exact: false }),
  ).toBeVisible();
});

test("알림으로 들어오면 결과 메시지로 가고 이어서 하기와 그만 지켜보기를 누른다 @both", async ({
  page,
}) => {
  const calls = await routeTasks(page);
  const resumed: string[] = [];
  await page.route("**/api/tasks/watch-results/*/resume", (route: Route) => {
    resumed.push(new URL(route.request().url()).pathname);
    return route.fulfill({
      json: {
        outcome: "ALREADY_RUNNING",
        target: null,
        queue: null,
        conversationId: null,
        defaultChat: null,
      },
    });
  });
  const result = await openRoomWithWatch(page, false, `?result=${ROOT}`);

  // 뒤에 긴 답이 있어도 그 결과 메시지로 가고 주소의 값은 지운다
  await expect(result.getByTestId("watch-resume")).toBeInViewport();
  await expect(page).not.toHaveURL(/result=/);
  // 화면에서 읽은 글은 링크로 그리지 않고, 검사를 통과한 출처만 링크다
  await expect(result.getByRole("link")).toHaveCount(1);
  await expect(result.getByRole("link")).toHaveAttribute(
    "href",
    "https://cinema.example.test/schedule",
  );

  await result.getByTestId("watch-resume").click();
  await expect(result.getByTestId("watch-notice")).toHaveText(
    "이미 이어 가고 있어요",
  );
  expect(resumed).toEqual([`/api/tasks/watch-results/${MESSAGE_ID}/resume`]);
  expect(calls).toEqual([]);

  await result.getByTestId("watch-pause").click();
  await expect(result.getByTestId("watch-paused")).toHaveText(
    "지켜보기를 멈췄어요",
  );
  await expect(result.getByTestId("watch-pause")).toHaveCount(0);
  expect(calls).toEqual([`pause:${WATCH_ID}`]);
});

test("종료일이 지난 지켜보기의 결과 메시지는 그만 지켜보기 대신 끝났다고 보인다", async ({
  page,
}) => {
  await routeTasks(page, true);
  const result = await openRoomWithWatch(page, false);
  await expect(result.getByTestId("watch-ended")).toHaveText(
    "종료일이 되어 끝났어요",
  );
  await expect(result.getByTestId("watch-resume")).toBeVisible();
  await expect(result.getByTestId("watch-pause")).toHaveCount(0);
});

test("사이트가 막아 멈춘 결과 메시지에는 이어서 하기 대신 목록 링크가 있다", async ({
  page,
}) => {
  await routeTasks(page);
  const result = await openRoomWithWatch(page, true);
  await expect(result.getByTestId("watch-list-link")).toHaveAttribute(
    "href",
    "/tasks",
  );
  await expect(result.getByTestId("watch-resume")).toHaveCount(0);
  await expect(result.getByTestId("watch-pause")).toHaveCount(0);
});
