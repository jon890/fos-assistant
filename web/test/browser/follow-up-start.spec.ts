import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import {
  CONVERSATION_URL,
  conversationIdOf,
  expect,
  test,
} from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";
import {
  gateStartedEvents,
  openStartedGate,
  setStartedGate,
  waitForHeldStart,
} from "./started-gate.ts";

/**
 * 시작 글이 있는 할 일의 「지금 하기」 를 본다(docs/features/connectors/card-statement/spec.md 의 REQ2, design.md 의 「할 일에서 시작하기」).
 *
 * <p>시작 글은 예약 실행이 만든 할 일에만 붙어, 할 일 목록과 시작 응답은 대역으로 준다. 시작 대역은 서버처럼 기본 대화의 실제 대기 줄에 글을 넣는다.
 * 글을 붙이는 조건, 동시에 누르기, 취소 뒤 표시 풀기는 backend `FollowUpStartTest` 가 본다.
 */

const START_ID = "0190f5b4-0000-7000-8000-0000000000a1";
const PLAIN_ID = "0190f5b4-0000-7000-8000-0000000000a2";
const PAYMENT_ID = "0190f5b4-0000-7000-8000-0000000000a3";
const SHORT_TEXT = "하늘카드 이용 내역을 읽어 가계부에 정리해 줘";

/** 상한인 300자다. 줄바꿈과 Markdown 기호, 띄어쓰기 없는 긴 낱말을 넣어 그대로 보이는지와 넘치는지를 함께 본다 */
const LONG_TEXT = (() => {
  const head =
    "**하늘카드** 이용 내역을 읽어 가계부에 정리해 줘.\n- 새 거래만 넣기\n# 할부는 할부 목록에\n";
  const tail = " 끝까지 보여요";
  const word = "가나다라마바사아자차".repeat(30);
  return head + word.slice(0, 300 - head.length - tail.length) + tail;
})();

function followUp(id: string, title: string, extra: object = {}) {
  return {
    id,
    title,
    status: "OPEN",
    dueAt: null,
    waiting: false,
    conversationId: null,
    proposed: true,
    createdAt: "2026-12-19T00:00:00Z",
    acceptedAt: "2026-12-19T00:01:00Z",
    closedAt: null,
    paymentResumable: false,
    paymentWorkEnded: false,
    paymentWorkWaiting: false,
    startText: null,
    proposal: null,
    runningConversationId: null,
    ...extra,
  };
}

async function routeFollowUps(page: Page, rows: () => unknown[]) {
  await page.route("**/api/follow-ups", (route: Route) =>
    route.request().method() === "GET"
      ? route.fulfill({ json: rows() })
      : route.continue(),
  );
}

function cardOf(page: Page, title: string) {
  return page.getByTestId("follow-up-card").filter({ hasText: title });
}

function startButton(page: Page, title: string) {
  return cardOf(page, title).getByRole("button", { name: "지금 하기" });
}

test("시작 글은 두 폭에서 300자를 모두 그대로 보이고 시작할 수 있는 할 일에만 지금 하기가 있다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  expect(LONG_TEXT).toHaveLength(300);
  await routeFollowUps(page, () => [
    followUp(START_ID, "카드 내역 정리할 때예요", { startText: LONG_TEXT }),
    followUp(PLAIN_ID, "보통 할 일"),
    followUp(PAYMENT_ID, "장보기 결제 마치기", { paymentResumable: true }),
  ]);
  await page.goto("/todo");

  await test.step("선택 단추가 한 줄에 들어가고 보낼 글을 평문으로 모두 보인다", async () => {
    const card = cardOf(page, "카드 내역 정리할 때예요");
    await expect(card.getByRole("button")).toHaveText([
      "지금 하기",
      "다르게 하기",
      "하지 않기",
    ]);
    const buttons = await card
      .getByRole("button")
      .evaluateAll((items) =>
        items.map((item) => item.getBoundingClientRect().top),
      );
    expect(new Set(buttons).size).toBe(1);
    const text = card.getByTestId("follow-up-start-text");
    await expect(text).toBeVisible();
    expect(await text.textContent()).toBe(LONG_TEXT);
    await expect(text.locator("*")).toHaveCount(0);
    const box = await text.evaluate((element) => ({
      wide: element.scrollWidth - element.clientWidth,
      tall: element.scrollHeight - element.clientHeight,
      clamp: getComputedStyle(element).webkitLineClamp,
      right: element.getBoundingClientRect().right,
      page: document.documentElement.scrollWidth - window.innerWidth,
      width: window.innerWidth,
    }));
    expect(box.wide, "글이 가로로 넘친다").toBeLessThanOrEqual(0);
    expect(box.tall, "글이 세로로 잘린다").toBeLessThanOrEqual(0);
    expect(box.clamp).toBe("none");
    expect(box.page, "화면이 가로로 넘친다").toBeLessThanOrEqual(0);
    expect(box.right).toBeLessThanOrEqual(box.width);
  });

  await test.step("시작 글이 없는 할 일에는 글과 단추가 없고 결제 할 일에는 결제의 지금 하기 하나만 있다", async () => {
    await expect(startButton(page, "보통 할 일")).toHaveCount(0);
    await expect(startButton(page, "장보기 결제 마치기")).toHaveCount(1);
    await expect(page.getByTestId("follow-up-start-text")).toHaveCount(1);
  });
});

test("지금 하기가 실패하면 까닭을 보이고 다시 누를 수 있으며 시작할 수 없게 된 할 일은 단추가 빠진다", async ({
  page,
}) => {
  let startText: string | null = SHORT_TEXT;
  await routeFollowUps(page, () => [
    followUp(START_ID, "카드 내역 정리할 때예요", { startText }),
  ]);
  const answers = [
    { status: 409, code: "PENDING_QUEUE_FULL" },
    { status: 409, code: "FOLLOW_UP_STATE_CONFLICT" },
  ];
  let release = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  let calls = 0;
  await page.route(
    `**/api/follow-ups/${START_ID}/start`,
    async (route: Route) => {
      const answer = answers[calls++]!;
      if (calls === 1) await held;
      else startText = null;
      await route.fulfill({
        status: answer.status,
        json: { code: answer.code, message: "대역의 거절" },
      });
    },
  );
  await page.goto("/todo");
  const card = cardOf(page, "카드 내역 정리할 때예요");
  const start = startButton(page, "카드 내역 정리할 때예요");

  await test.step("부르는 동안 카드의 단추를 잠가 두 번 눌러도 요청은 하나고, 대기 줄이 가득 차면 까닭을 보인다", async () => {
    await start.dblclick();
    await expect(
      card.getByRole("button", { name: "다르게 하기" }),
    ).toBeDisabled();
    await expect(card.getByRole("button").first()).toBeDisabled();
    release();
    await expect(card).toContainText("대기 중인 메시지가 가득 찼어요");
    await expect(start).toBeEnabled();
    await expect(page).toHaveURL(/\/todo$/);
    expect(calls).toBe(1);
  });

  await test.step("그사이 시작할 수 없게 됐으면 알리고 다시 읽어 단추와 시작 글을 뺀다", async () => {
    await start.click();
    await expect(card).toContainText("지금은 시작할 수 없는 할 일이에요.");
    await expect(start).toHaveCount(0);
    await expect(card.getByTestId("follow-up-start-text")).toHaveCount(0);
  });

  await test.step("시작 글이 없는 실제 할 일은 Control Plane 이 409 로 거절한다", async () => {
    const created = await page.request.post("/api/follow-ups", {
      data: { title: "보통 할 일", dueAt: null, waiting: false },
    });
    expect(created.ok(), await created.text()).toBeTruthy();
    const { id } = (await created.json()) as { id: string };
    const refused = await page.request.post(`/api/follow-ups/${id}/start`, {
      data: { proposal: false },
    });
    expect(refused.status()).toBe(409);
    expect(((await refused.json()) as { code: string }).code).toBe(
      "FOLLOW_UP_STATE_CONFLICT",
    );
    // 함께 쓰는 사용자의 할 일을 다음 검사에 남기지 않는다.
    expect(
      (await page.request.post(`/api/follow-ups/${id}/drop`)).ok(),
    ).toBeTruthy();
  });
});

test("답이 도는 중에 지금 하기를 누르면 대기 말풍선 하나로 기다리고 취소하면 다시 눌러 답이 끝난 뒤 한 번만 보낸다", async ({
  page,
  hermes,
}) => {
  const title = "카드 내역 정리할 때예요";
  let runningConversationId: string | null = null;
  const row = () =>
    followUp(START_ID, title, {
      startText: SHORT_TEXT,
      runningConversationId,
    });
  const composer = page.getByRole("textbox", { name: "메시지" });
  const bubble = page.getByTestId("queued-bubble");
  const noAnswer = page.getByTestId("no-answer");

  await gateStartedEvents(page);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const roomId = conversationIdOf(page.url());
  await composer.fill("오늘 날씨 어때?");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  // 답은 화면에 먼저 그려지고 조금 뒤 이력에 저장된다.
  let answerExecutionId: number | null = null;
  await expect
    .poll(async () => {
      const response = await page.request.get(
        `/api/chat/conversations/${roomId}/messages/page`,
      );
      const { messages } = (await response.json()) as {
        messages: { role: string; executionId: number | null }[];
      };
      answerExecutionId =
        messages.find((message) => message.role === "ASSISTANT")?.executionId ??
        null;
      return answerExecutionId;
    })
    .not.toBeNull();

  await routeFollowUps(page, () => [row()]);
  await page.route(
    `**/api/chat/conversations/${roomId}/follow-ups`,
    (route: Route) =>
      route.fulfill({ json: [{ followUp: row(), answerExecutionId }] }),
  );
  // 서버처럼 같은 글이 기다리면 새로 넣지 않는다.
  const outcomes: string[] = [];
  await page.route(
    `**/api/follow-ups/${START_ID}/start`,
    async (route: Route) => {
      expect(
        route.request().postDataJSON(),
        "글 없이 챙기는 할 일을 눌렀다고만 알린다",
      ).toEqual({ proposal: false });
      const url = `/api/chat/conversations/${roomId}/pending`;
      const { items } = (await (await page.request.get(url)).json()) as {
        items: { text: string }[];
      };
      const waiting = items.some((item) => item.text === SHORT_TEXT);
      if (!waiting) {
        const queued = await page.request.post(url, {
          data: { text: SHORT_TEXT, steer: false },
        });
        expect(queued.ok(), await queued.text()).toBeTruthy();
      }
      const outcome = waiting ? "ALREADY_STARTED" : "STARTED";
      outcomes.push(outcome);
      runningConversationId = roomId;
      await route.fulfill({ json: { outcome, conversationId: roomId } });
    },
  );

  await hermes.holdNextRun();
  await composer.fill("도는 질문");
  await composer.press("Enter");
  await hermes.waitForHeldRun();

  await test.step("할 일 화면에서 두 번 눌러도 진행 중인 대화가 하나이고 다시 누를 수 없다", async () => {
    await page.goto("/todo");
    await startButton(page, title).dblclick();
    await expect(cardOf(page, title).getByRole("status")).toContainText(
      "진행 중",
    );
    await expect(startButton(page, title)).toBeDisabled();
    expect(outcomes).toEqual(["STARTED"]);
  });

  await test.step("새로고침 뒤에도 진행 중이며 링크를 누르면 대기 말풍선이 하나 있는 대화로 간다", async () => {
    await page.reload();
    const running = page
      .getByTestId("todo-running")
      .getByTestId("follow-up-card");
    await expect(
      running.getByRole("button", { name: "지금 하기" }),
    ).toBeDisabled();
    await running.getByRole("link", { name: "대화에서 보기" }).click();
    await expect(page).toHaveURL(new RegExp(`/chat/${roomId}$`));
    await expect(bubble).toHaveCount(1);
    await expect(bubble).toContainText(SHORT_TEXT);
    expect(outcomes).toEqual(["STARTED"]);
  });

  await test.step("말풍선을 취소하면 대화 안의 할 일 카드에서 다시 눌러 그 자리에서 대기시킨다", async () => {
    runningConversationId = null;
    const cancel = page.getByRole("button", { name: "보내기 취소" });
    await cancel.focus();
    await cancel.press("Enter");
    await expect(bubble).toHaveCount(0);
    await composer.fill("");
    await expect(startButton(page, title)).toBeEnabled({ timeout: 10_000 });

    await clickAndWaitForResponse(
      page,
      startButton(page, title),
      "POST",
      /\/start$/,
    );
    await expect(bubble).toHaveCount(1);
    await expect(page).toHaveURL(new RegExp(`/chat/${roomId}$`));
    await expect(startButton(page, title)).toBeDisabled();
    expect(outcomes).toEqual(["STARTED", "STARTED"]);
  });

  await test.step("앞 답이 끝나면 그 글이 내 메시지 하나로 가고 답이 시작된다", async () => {
    await hermes.releaseHeldRun();
    await expect(page.getByTestId("assistant-message")).toHaveCount(3, {
      timeout: 30_000,
    });
    await expect(bubble).toHaveCount(0);
    await expect(page.getByTestId("user-message").locator("p")).toHaveText([
      "오늘 날씨 어때?",
      "도는 질문",
      SHORT_TEXT,
    ]);
  });

  await test.step("쉬는 대화의 카드에서 시작하면 답이 시작하기 전에도 답을 받지 못했다고 하지 않는다", async () => {
    runningConversationId = null;
    await page.reload();
    await expect(startButton(page, title)).toBeEnabled({ timeout: 10_000 });
    await setStartedGate(page, "hold");
    // 도는지 물은 답도 늦춰, 서버가 질문을 저장했다고 알린 것만 아는 때를 벌려 본다
    let answer = () => {};
    const asked = new Promise<void>((resolve) => {
      answer = resolve;
    });
    await page.route(
      `**/api/chat/conversations/${roomId}/running`,
      async (route: Route) => {
        await asked;
        await route.continue();
      },
    );

    // 두 단언 사이에 붙었다가 바로 사라진 실패 안내도 놓치지 않는다.
    const finishWatching = await page.evaluateHandle(() => {
      const selector = '[data-testid="no-answer"]';
      let appeared = false;
      const observer = new MutationObserver((records) => {
        for (const record of records) {
          for (const node of record.addedNodes) {
            if (
              node instanceof Element &&
              (node.matches(selector) || node.querySelector(selector))
            ) {
              appeared = true;
            }
          }
        }
      });
      observer.observe(document, { childList: true, subtree: true });
      return () => {
        observer.disconnect();
        return appeared;
      };
    });
    await startButton(page, title).click();
    await waitForHeldStart(page);
    await expect(page.getByTestId("user-message")).toHaveCount(4);
    await expect(noAnswer).toHaveCount(0);

    answer();
    await openStartedGate(page);
    await expect(page.getByTestId("assistant-message")).toHaveCount(4, {
      timeout: 30_000,
    });
    await expect(noAnswer).toHaveCount(0);
    expect(
      await finishWatching.evaluate((finish) => finish()),
      "지금 하기를 누른 뒤 답이 올 때까지 실패 안내가 한 번도 나타나지 않는다",
    ).toBe(false);
  });
});

test("다르게 하기에 공백만 적으면 보낼 수 없고 방향을 보내면 진행 중인 대화가 보인다", async ({
  page,
}) => {
  const title = "메일 확인";
  const roomId = "0190f5b4-0000-7000-8000-0000000000b1";
  const direction = "다음 주로 미뤄 줘";
  let runningConversationId: string | null = null;
  const received: unknown[] = [];
  await routeFollowUps(page, () => [
    followUp(PLAIN_ID, title, { runningConversationId }),
  ]);
  await page.route(`**/api/follow-ups/${PLAIN_ID}/redirect`, (route: Route) => {
    received.push(route.request().postDataJSON());
    runningConversationId = roomId;
    return route.fulfill({
      json: { outcome: "STARTED", conversationId: roomId },
    });
  });

  await page.goto("/todo");
  const card = cardOf(page, title);
  await card.getByRole("button", { name: "다르게 하기" }).click();
  const input = card.getByRole("textbox", { name: "다르게 할 내용" });
  const send = card.getByRole("button", { name: "보내기" });
  await input.fill("   ");
  await expect(send).toBeDisabled();
  await input.press("Enter");
  expect(received).toEqual([]);

  await input.fill(`  ${direction}  `);
  await clickAndWaitForResponse(page, send, "POST", /\/redirect$/);
  await expect(card.getByRole("status")).toContainText("진행 중");
  await expect(
    card.getByRole("link", { name: "대화에서 보기" }),
  ).toHaveAttribute("href", `/chat/${roomId}`);
  await expect(input).toHaveCount(0);
  expect(received).toEqual([{ proposal: false, direction }]);
});

test("이미 시작된 할 일은 다르게 하기에 적은 글의 전달 여부를 대화에서 확인하도록 안내한다", async ({
  page,
}) => {
  const title = "채팅으로 문의하기";
  const roomId = "0190f5b4-0000-7000-8000-0000000000b2";
  const direction = "문자로 답해 줘";
  let runningConversationId: string | null = null;
  await routeFollowUps(page, () => [
    followUp(START_ID, title, { startText: SHORT_TEXT, runningConversationId }),
  ]);
  await page.route(`**/api/follow-ups/${START_ID}/redirect`, (route: Route) => {
    runningConversationId = roomId;
    return route.fulfill({
      json: { outcome: "ALREADY_STARTED", conversationId: roomId },
    });
  });

  await page.goto("/todo");
  const card = cardOf(page, title);
  await card.getByRole("button", { name: "다르게 하기" }).click();
  await card.getByRole("textbox", { name: "다르게 할 내용" }).fill(direction);
  await clickAndWaitForResponse(
    page,
    card.getByRole("button", { name: "보내기" }),
    "POST",
    /\/redirect$/,
  );
  const running = page
    .getByTestId("todo-running")
    .getByTestId("follow-up-card");
  await expect(running).toContainText(
    "적은 글이 전해졌는지 대화에서 확인해 주세요",
  );
  await expect(running).toContainText(direction);
  await expect(
    running.getByRole("link", { name: "대화에서 보기" }),
  ).toHaveAttribute("href", `/chat/${roomId}`);
});

test("진행 중인 할 일을 닫으면 목록에서 카드가 사라져도 계속된다는 안내가 잠시 남는다", async ({
  page,
}) => {
  const title = "문의 답장하기";
  const row = followUp(START_ID, title, {
    runningConversationId: "0190f5b4-0000-7000-8000-0000000000b2",
  });
  let dropped = false;
  await page.clock.install();
  await routeFollowUps(page, () => (dropped ? [] : [row]));
  await page.route(`**/api/follow-ups/${START_ID}/drop`, (route: Route) => {
    dropped = true;
    return route.fulfill({
      json: { ...row, status: "DROPPED", runningConversationId: null },
    });
  });

  await page.goto("/todo");
  const card = cardOf(page, title);
  await clickAndWaitForResponse(
    page,
    card.getByRole("button", { name: "하지 않기" }),
    "POST",
    /\/drop$/,
  );
  await expect(card).toHaveCount(0);
  const notice = page.getByText("이미 시작한 일은 계속돼요.", { exact: false });
  await expect(notice).toBeVisible();
  await page.clock.fastForward(10_000);
  await expect(notice).toHaveCount(0);
});
