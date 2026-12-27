import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { HANDOFF_PRESS_AGAIN } from "../../src/lib/handoff.ts";
import { expect, test } from "./fixtures.ts";
import { HANDOFF, ID, STATE } from "./login-card-values.ts";
import { asPage } from "./message-pages.ts";

/**
 * 마침을 누른 카드가 언제 다시 보이는지다. 서버가 이어 가지 못하면 카드를 다시 열고 알림 줄을 남긴다. 화면은 카드를 누른 뒤에 생긴 알림 줄만 그 카드의
 * 실패로 본다. 알림 줄이 오는 때와 카드 종류를 모두 짝지어 본다.
 */

const LOGIN_DONE = { ...STATE, step: "DONE", fields: [] };

/** 카드 종류마다 넘기기의 종류, 카드의 표시, 상태를 주는 API 와 마친 상태다. 대화 안 카드는 마친 상태를 읽으면 스스로 닫기를 보낸다. */
const KINDS = {
  "화면 열기": { need: "DEVICE_CHECK", testId: "handoff-card", api: null },
  로그인: {
    need: "LOGIN",
    testId: "login-card",
    api: "login",
    state: LOGIN_DONE,
  },
  연결: {
    need: "CONNECTION",
    testId: "connection-card",
    api: "connection",
    state: {
      connectorId: "naver-shopping",
      connectorTitle: "네이버 쇼핑",
      status: "READY",
      saved: true,
      available: true,
      oauth: null,
      fields: [],
      examples: [],
      actionSummary: "DIRECT",
      secretCopied: false,
    },
  },
  간편인증: {
    need: "SIMPLE_AUTH",
    testId: "simple-auth-card",
    api: "simple-auth",
    state: {
      site: "gov.kr",
      siteName: "정부24",
      step: "DONE",
      apps: [],
      fields: [],
      app: "네이버",
      saved: false,
      saving: true,
      notice: "saved",
    },
  },
} as const;

type Kind = keyof typeof KINDS;

function gate() {
  let open = () => {};
  const opened = new Promise<void>((resolve) => {
    open = resolve;
  });
  return { open, opened };
}

/** 열린 카드 하나가 있는 대화를 연다. 카드의 상태, 닫기 응답, 새 알림 줄, 지난 메시지는 테스트가 정한 때에 준다. */
async function openCard(page: Page, kind: Kind) {
  const { need, testId, api } = KINDS[kind];
  const created = await page.request.post("/api/chat", {
    data: { text: `다시 열린 카드 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  const base = `**/api/chat/conversations/${conversationId}`;
  const state = gate();
  const answer = gate();
  const failure = gate();
  const older = gate();
  const closes: unknown[] = [];
  let current: object = api === null ? {} : KINDS[kind].state;
  // 이어 가기를 미루는 동안이나 다시 연 뒤나 서버 목록에는 열린 카드로 있다
  await page.route(`${base}/handoffs`, (route: Route) =>
    route.fulfill({
      json: [{ ...HANDOFF, need, originExecutionId: executionId }],
    }),
  );
  if (api !== null)
    await page.route(`**/handoffs/${ID}/${api}`, async (route: Route) => {
      await state.opened;
      return route.fulfill({ json: current });
    });
  await page.route(`**/handoffs/${ID}/close`, async (route: Route) => {
    closes.push(route.request().postDataJSON());
    if (closes.length === 1) await answer.opened;
    return route.fulfill({ json: { result: "RESUMED" } });
  });
  let streams = 0;
  await page.route(`${base}/events`, async (route: Route) => {
    streams += 1;
    if (streams > 1) return new Promise(() => {});
    await failure.opened;
    await route.fulfill({
      status: 200,
      contentType: "text/event-stream",
      body: `data: ${JSON.stringify({ type: "system", messageId: 90_300_001, text: HANDOFF_PRESS_AGAIN })}\n\n`,
    });
  });
  await page.route(`${base}/messages/page*`, async (route: Route) => {
    const response = await route.fetch();
    const read = (await response.json()) as { messages: { id: number }[] };
    if (new URL(route.request().url()).searchParams.get("before") === null)
      return route.fulfill({ response, json: asPage(read.messages, true) });
    await older.opened;
    const old = {
      id: 1,
      role: "SYSTEM",
      content: HANDOFF_PRESS_AGAIN,
      senderName: null,
      executionId: null,
      hasChildren: false,
      switchedTo: null,
      replacesMessageId: null,
      attachments: [],
      artifacts: [],
      activity: null,
      status: null,
      createdAt: "2026-11-01T00:00:00Z",
    };
    return route.fulfill({ status: 200, json: asPage([old]) });
  });
  await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
  const card = page.getByTestId(testId);
  await expect(card).toBeVisible();
  const again = card.getByRole("button", { name: "다 했어요", exact: true });
  return {
    card,
    again,
    closes,
    answer: answer.open,
    fail: failure.open,
    loadOlder: older.open,
    setState: (next: object) => {
      current = next;
    },
    /** 마침을 보낸다. 대화 안 카드는 마친 상태를 읽으면 스스로 보내고, 그 밖의 카드는 단추를 누른다. */
    press: async () => {
      state.open();
      if (api === null) await again.click();
      await expect.poll(() => closes.length).toBe(1);
    },
  };
}

for (const kind of Object.keys(KINDS) as Kind[]) {
  const screenCard = KINDS[kind].api === null;

  test(`${kind} 카드는 누르기 전부터 있던 실패 알림 줄 때문에 다시 뜨지 않는다`, async ({
    page,
  }) => {
    const { card, closes, answer, fail, press } = await openCard(page, kind);
    fail();
    await expect(page.getByText(HANDOFF_PRESS_AGAIN).first()).toBeVisible();
    await press();
    answer();
    await expect(card).toHaveCount(0);
    expect(closes).toHaveLength(1);
  });

  for (const [when, answered] of [
    ["닫기 응답보다 먼저", false],
    ["닫기 응답 뒤에", true],
  ] as const)
    test(`${kind} 카드는 누른 뒤 실패 알림 줄이 ${when} 오면 새로 고침 없이 보이고 한 번 더 누를 수 있다`, async ({
      page,
    }) => {
      await page.clock.install();
      const { card, again, closes, answer, fail, press } = await openCard(
        page,
        kind,
      );
      await press();
      if (answered) {
        answer();
        await expect(card).toHaveCount(0);
      }
      fail();
      await expect(page.getByText(HANDOFF_PRESS_AGAIN).first()).toBeVisible();
      answer();

      await expect(again).toBeVisible();
      if (!screenCard) await expect(card).toContainText(HANDOFF_PRESS_AGAIN);
      // 마친 상태로 다시 그려져도 스스로 닫기를 되풀이하지 않는다
      await page.clock.runFor(5_000);
      await expect(again).toBeVisible();
      expect(closes).toHaveLength(1);
      await again.click();
      await expect.poll(() => closes.length).toBe(2);
    });

  test(`${kind} 카드는 누른 뒤 옛 실패 알림 줄을 불러와도 다시 뜨지 않는다`, async ({
    page,
  }) => {
    const { card, closes, answer, loadOlder, press } = await openCard(
      page,
      kind,
    );
    await press();
    // 닫기 응답을 기다리는 사이에 지난 메시지가 들어온다
    loadOlder();
    await expect(page.getByText(HANDOFF_PRESS_AGAIN).first()).toBeAttached();
    answer();
    await expect(card).toHaveCount(0);
    expect(closes).toHaveLength(1);
  });
}

test("다시 열린 로그인 카드는 서버가 다른 단계를 알려도 다시 눌러야 하는 까닭을 남긴다", async ({
  page,
}) => {
  const { card, answer, fail, press, setState } = await openCard(
    page,
    "로그인",
  );
  await press();
  answer();
  await expect(card).toHaveCount(0);
  setState(STATE);
  fail();
  await expect(card.getByRole("textbox").first()).toBeVisible();
  await expect(card).toContainText(HANDOFF_PRESS_AGAIN);
});
