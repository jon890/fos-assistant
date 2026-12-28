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
  let state = gate();
  const answer = gate();
  const failure = gate();
  const older = gate();
  const closes: unknown[] = [];
  let current: object = api === null ? {} : KINDS[kind].state;
  let refusedSubmit = false;
  let refusedClose: string | null = null;
  // 이어 가기를 미루는 동안이나 다시 연 뒤나 서버 목록에는 열린 카드로 있다
  await page.route(`${base}/handoffs`, (route: Route) =>
    route.fulfill({
      json: [{ ...HANDOFF, need, originExecutionId: executionId }],
    }),
  );
  if (api !== null)
    await page.route(`**/handoffs/${ID}/${api}`, async (route: Route) => {
      await state.opened;
      if (route.request().method() === "POST" && refusedSubmit)
        return route.fulfill({
          status: 409,
          json: { code: "BROWSER_LOGIN_BUSY", message: "busy" },
        });
      return route.fulfill({ json: current });
    });
  await page.route(`**/handoffs/${ID}/close`, async (route: Route) => {
    closes.push(route.request().postDataJSON());
    if (closes.length === 1) await answer.opened;
    if (refusedClose !== null)
      return route.fulfill({
        status: 409,
        json: { code: refusedClose, message: "refused" },
      });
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
    openState: () => state.open(),
    /** 다시 그린 카드가 상태를 읽지 못한 채 기다리게 한다. `openState` 가 푼다 */
    holdState: () => {
      state = gate();
    },
    refuseSubmit: () => {
      refusedSubmit = true;
    },
    refuseClose: (code = "CONVERSATION_BUSY") => {
      refusedClose = code;
    },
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

const SUBMIT_FAILED = "로그인하는 중이에요. 잠시 뒤 다시 해 주세요.";
const CLOSE_REFUSED = "답변이 끝나면 다시 눌러 주세요.";
const STOP_FAILED = "업데이트 중이에요. 잠시 뒤 다시 해 주세요.";
const APPROVAL = {
  ...KINDS.간편인증.state,
  step: "APPROVAL",
  notice: null,
  saving: false,
};

test("다시 열린 로그인 카드에서 값을 새로 보내 실패하면 다시 누르라는 글 대신 새 까닭을 보인다", async ({
  page,
}) => {
  const { card, answer, fail, press, setState, refuseSubmit } = await openCard(
    page,
    "로그인",
  );
  await press();
  answer();
  await expect(card).toHaveCount(0);
  setState(STATE);
  fail();
  await expect(card).toContainText(HANDOFF_PRESS_AGAIN);
  refuseSubmit();
  await card.getByLabel("아이디").fill("user");
  await card.getByLabel("비밀번호", { exact: true }).fill("not-a-secret");
  await card.getByRole("button", { name: "네이버로 로그인" }).click();
  await expect(card).toContainText(SUBMIT_FAILED);
  await expect(card).not.toContainText(HANDOFF_PRESS_AGAIN);
});

test("다시 열린 로그인 카드의 로그인이 새로 끝나면 아직 마치지 못했다고 하지 않고 저절로 마친다", async ({
  page,
}) => {
  await page.clock.install();
  const { card, closes, answer, fail, press, setState } = await openCard(
    page,
    "로그인",
  );
  await press();
  answer();
  await expect(card).toHaveCount(0);
  setState(STATE);
  fail();
  await expect(card).toContainText(HANDOFF_PRESS_AGAIN);
  setState(LOGIN_DONE);
  // 저절로 마치면 까닭도 지워진다. 시계를 멈춰 끝난 것을 읽은 뒤 마치기 전의 카드를 본다
  await page.clock.pauseAt((await page.evaluate(() => Date.now())) + 1_000);
  await page.clock.runFor(2_100);
  await expect(card.getByRole("textbox")).toHaveCount(0);
  expect(closes).toHaveLength(1);
  await expect(card).not.toContainText(HANDOFF_PRESS_AGAIN);
  await expect(card).not.toContainText("아직 마치지 못했어요");
  await page.clock.runFor(2_000);
  await expect.poll(() => closes.length).toBe(2);
});

test("승인 전에 누른 마침이 거절된 간편인증 카드도 승인이 끝나면 저절로 한 번 마친다", async ({
  page,
}) => {
  await page.clock.install();
  const { card, closes, answer, setState, openState, refuseClose } =
    await openCard(page, "간편인증");
  setState(APPROVAL);
  refuseClose();
  openState();
  answer();
  await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
  await expect.poll(() => closes.length).toBe(1);
  await expect(card).toContainText(CLOSE_REFUSED);
  setState(KINDS.간편인증.state);
  await page.clock.runFor(5_000);
  await expect.poll(() => closes.length).toBe(2);
  // 저절로 보낸 마침도 거절됐다. 끝난 상태에 머무는 동안 되풀이하지 않는다
  await expect(
    card.getByRole("button", { name: "다 했어요", exact: true }),
  ).toBeVisible();
  await page.clock.runFor(6_000);
  expect(closes).toHaveLength(2);
});

/**
 * 저절로 보낸 마침이 카드를 닫지 못한 뒤다. 카드가 서버에 열려 있는 한 사람이 다시 누를 단추가 있어야 한다. 새로 고치면 화면이 앞 일을 모르므로 저절로 한 번 더
 * 보낸다.
 */
const LEFT_OPEN = {
  "거절된 뒤": { reason: CLOSE_REFUSED, refused: true },
  "이어 가지 못해 다시 열린 뒤": {
    reason: HANDOFF_PRESS_AGAIN,
    refused: false,
  },
} as const;
const MOVES = ["그 자리에 두면", "다른 화면에 갔다 오면"] as const;

for (const kind of ["로그인", "간편인증", "연결"] as const)
  for (const [when, { reason, refused }] of Object.entries(LEFT_OPEN)) {
    const leaveOpen = async (page: Page) => {
      await page.clock.install();
      const opened = await openCard(page, kind);
      if (refused) opened.refuseClose();
      await opened.press();
      opened.answer();
      if (!refused) opened.fail();
      await expect(opened.card).toContainText(reason);
      return opened;
    };

    for (const move of MOVES)
      test(`${kind} 카드의 저절로 보낸 마침이 ${when} ${move} 다시 보내지 않고 까닭과 다시 누를 단추, 그만두기를 보인다`, async ({
        page,
      }) => {
        const { card, again, closes } = await leaveOpen(page);
        if (move === "다른 화면에 갔다 오면") {
          await page.locator('a[href="/todo"]').first().click();
          await expect(page).toHaveURL(/\/todo$/);
          await page.goBack();
        }
        await expect(again).toBeVisible();
        await page.clock.runFor(5_000);
        await expect(card).toContainText(reason);
        await expect(
          card.getByRole("button", { name: "그만할래요" }),
        ).toBeVisible();
        expect(closes).toHaveLength(1);
        await again.click();
        await expect.poll(() => closes.length).toBe(2);
      });

    test(`${kind} 카드의 저절로 보낸 마침이 ${when} 그만두기도 실패하면 앞 까닭 대신 그만두지 못한 까닭을 보이고 다시 누를 수 있다`, async ({
      page,
    }) => {
      const { card, again, closes, refuseClose } = await leaveOpen(page);
      const stop = card.getByRole("button", { name: "그만할래요" });
      refuseClose("SERVICE_UPDATING");
      await stop.click();
      await expect.poll(() => closes.length).toBe(2);
      expect(closes[1]).toEqual({ outcome: "STOP" });
      await expect(card).toContainText(STOP_FAILED);
      await expect(card).not.toContainText(reason);
      await expect(again).toBeVisible();
      await expect(stop).toBeVisible();
    });

    test(`${kind} 카드의 저절로 보낸 마침이 ${when} 새로 고치면 저절로 한 번만 더 보낸다`, async ({
      page,
    }) => {
      const { card, again, closes } = await leaveOpen(page);
      await page.reload();
      // 새로 연 대화의 연결 카드는 접혀 있고, 펼쳐야 상태를 읽는다
      if (kind === "연결")
        await card.getByRole("button", { name: "연결하기" }).click();
      await page.clock.runFor(3_000);
      await expect.poll(() => closes.length).toBe(2);
      if (refused) await expect(again).toBeVisible();
      else await expect(card).toHaveCount(0);
      await page.clock.runFor(5_000);
      expect(closes).toHaveLength(2);
    });
  }

test("마침이 거절된 로그인 카드에 갔다 와서 상태를 읽기 전에 누른 그만두기가 실패하면, 앞 까닭 대신 그만두지 못한 까닭을 보인다", async ({
  page,
}) => {
  await page.clock.install();
  const opened = await openCard(page, "로그인");
  const { card, again, closes } = opened;
  opened.refuseClose();
  await opened.press();
  opened.answer();
  await expect(card).toContainText(CLOSE_REFUSED);
  opened.holdState();
  await page.locator('a[href="/todo"]').first().click();
  await expect(page).toHaveURL(/\/todo$/);
  await page.goBack();
  opened.refuseClose("SERVICE_UPDATING");
  await card.getByRole("button", { name: "그만할래요" }).click();
  await expect.poll(() => closes.length).toBe(2);
  opened.openState();
  await expect(again).toBeVisible();
  await expect(card).toContainText(STOP_FAILED);
  await expect(card).not.toContainText(CLOSE_REFUSED);
});

for (const kind of ["로그인", "간편인증", "연결"] as const)
  test(`새로 연 ${kind} 카드의 상태를 읽기 전에 누른 그만두기가 실패하면, 끝난 카드여도 저절로 마치지 않고 그만두지 못한 까닭을 보인다`, async ({
    page,
  }) => {
    await page.clock.install();
    const { card, again, closes, answer, openState, refuseClose } =
      await openCard(page, kind);
    await page.goto(page.url().replace(/\?.*$/, ""));
    refuseClose("SERVICE_UPDATING");
    answer();
    await card.getByRole("button", { name: "그만할래요" }).click();
    await expect.poll(() => closes.length).toBe(1);
    await expect(card).toContainText(STOP_FAILED);
    openState();
    if (kind === "연결")
      await card.getByRole("button", { name: "연결하기" }).click();
    await expect(again).toBeVisible();
    await expect(card).toContainText(STOP_FAILED);
    await page.clock.runFor(5_000);
    expect(closes).toEqual([{ outcome: "STOP" }]);
  });

test("다시 넣어 달라는 로그인 카드는 앞서 실패한 그만두기를 지워, 값을 저장하면 저절로 한 번 마친다", async ({
  page,
}) => {
  await page.clock.install();
  const opened = await openCard(page, "로그인");
  const { card, closes } = opened;
  await page.goto(page.url().replace(/\?.*$/, ""));
  opened.setState({ ...STATE, step: "DONE", notice: "reenter" });
  opened.refuseClose("SERVICE_UPDATING");
  opened.answer();
  await card.getByRole("button", { name: "그만할래요" }).click();
  await expect.poll(() => closes.length).toBe(1);
  await expect(card).toContainText(STOP_FAILED);
  opened.openState();
  await card.getByRole("button", { name: "네이버 로그인하기" }).click();
  await card.getByLabel("아이디").fill("user");
  await card.getByLabel("비밀번호", { exact: true }).fill("not-a-secret");
  opened.setState(LOGIN_DONE);
  // 시계를 멈추지 않으면 끝난 상태를 읽고 1.5초 뒤 마침이 저절로 나가, 확인이 늦으면 마침이 거절된 뒤의 카드를 본다
  await page.clock.pauseAt((await page.evaluate(() => Date.now())) + 1_000);
  await card.getByRole("button", { name: "저장", exact: true }).click();
  await expect(card).toContainText("로그인했어요");
  await expect(card).not.toContainText(STOP_FAILED);
  await page.clock.runFor(5_000);
  await expect.poll(() => closes.length).toBe(2);
  expect(closes).toEqual([{ outcome: "STOP" }, { outcome: "DONE_AUTO" }]);
});
