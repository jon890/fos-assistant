import { expect, test } from "./fixtures.ts";
import { HANDOFF, STATE } from "./login-card-fixture.ts";
import { asPage, messagePages } from "./message-pages.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 로그인, 상품 고르기, 구매 일 카드가 섞인 대화를 새로 고쳤을 때의 순서를 본다(docs/features/chat/chat-flow-only/flow.md 의 「카드의 자리」).
 * 대화와 답은 실제로 만들고 카드 목록은 대역한다. 새로 고친 뒤 마지막 답만 받은 것은 페이지 조회를 잘라 만든다.
 */

const FAR = "2099-01-01T00:00:00Z";
const LOGIN_OLD = "0190f5b4-0000-7000-8000-0000000000a1";
const LOGIN_NOW = "0190f5b4-0000-7000-8000-0000000000a2";

type Row = { id: number; role: string; executionId: number | null };

async function conversationWithAnswers(page: Page, answers: number) {
  let conversationId: string | undefined;
  for (let index = 0; index < answers; index++) {
    const sent = await page.request.post("/api/chat", {
      data: {
        conversationId,
        text: `카드 순서 ${index} ${Date.now()}`,
        agentCode: "browser",
      },
    });
    expect(sent.ok()).toBeTruthy();
    ({ conversationId } = (await sent.json()) as { conversationId: string });
  }
  const { messages } = (await (
    await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    )
  ).json()) as { messages: Row[] };
  const roots = messages.flatMap((row) =>
    row.role === "ASSISTANT" && row.executionId !== null
      ? [row.executionId]
      : [],
  );
  expect(roots).toHaveLength(answers);
  return { conversationId: conversationId as string, messages, roots };
}

/** 화면에 그린 답과 카드를 위에서부터 읽는다. */
function flow(page: Page) {
  return page
    .getByTestId("message-scroll")
    .evaluate((root) =>
      [
        ...root.querySelectorAll(
          '[data-testid="assistant-message"], [data-handoff-card], [data-product-offer], [data-task-key]',
        ),
      ].map(
        (element) =>
          element.getAttribute("data-handoff-card") ??
          element.getAttribute("data-product-offer") ??
          element.getAttribute("data-task-key") ??
          "답",
      ),
    );
}

test("로그인, 상품 고르기, 구매 카드가 섞인 대화를 새로 고쳐도 만든 순서대로 보이고 시간이 지난 카드는 내려오지 않는다", async ({
  page,
}) => {
  const { conversationId, messages, roots } = await conversationWithAnswers(
    page,
    5,
  );
  const [expired, offered, loggedOld, buying, latest] = roots;
  const base = `**/api/chat/conversations/${conversationId}`;
  // 서버처럼 최신 것부터 준다.
  await page.route(`${base}/handoffs*`, (route) =>
    route.fulfill({
      json: [
        {
          ...HANDOFF,
          handoffId: LOGIN_NOW,
          originExecutionId: latest,
          createdAt: "2026-12-24T05:00:00Z",
        },
        {
          ...HANDOFF,
          handoffId: LOGIN_OLD,
          originExecutionId: loggedOld,
          createdAt: "2026-12-24T03:00:00Z",
        },
      ],
    }),
  );
  await page.route("**/handoffs/*/login", (route) =>
    route.fulfill({ json: STATE }),
  );
  await page.route(`${base}/product-offers`, (route) =>
    route.fulfill({
      json: [
        {
          offerId: "1a2b3c4d-0000-4000-8000-0000000000b1",
          status: "OPEN",
          expiresAt: FAR,
          rootExecutionId: offered,
          choice: null,
          actionId: null,
          snapshot: {
            v: 1,
            title: "합성 영화표",
            image_url: null,
            last_purchase: null,
            compare_url: null,
            sellers: [
              {
                store: "가게A",
                url: "https://shop.example/a/1",
                price_krw: 14000,
                options: [],
                options_unknown: false,
                shipping: { fee_krw: 0, free_over_krw: null },
                regional_extra: false,
              },
            ],
            others: [],
            defaults: { options: [], quantity: 1 },
          },
        },
      ],
    }),
  );
  await page.route(`${base}/tasks`, (route) =>
    route.fulfill({
      json: {
        recheckAt: null,
        cards: [
          taskCardFixture({
            taskId: expired + 1000,
            answerExecutionId: expired,
            state: "TIMED_OUT",
            startedAt: "2026-12-24T01:00:00Z",
          }),
          taskCardFixture({
            taskId: buying + 1000,
            answerExecutionId: buying,
            state: "NEEDS_ACTION",
            startedAt: "2026-12-24T04:00:00Z",
          }),
        ],
      },
    }),
  );
  const offer = "1a2b3c4d-0000-4000-8000-0000000000b1";
  const timedOutTask = `task:${expired + 1000}`;
  const buyingTask = `task:${buying + 1000}`;

  await test.step("답이 모두 보이면 카드마다 띄운 답 자리에 있다", async () => {
    await page.goto(`/chat/${conversationId}`);
    await expect
      .poll(async () => (await flow(page)).filter((row) => row !== "답"))
      .toEqual([timedOutTask, offer, LOGIN_OLD, buyingTask, LOGIN_NOW]);
  });

  await test.step("새로 고쳐 마지막 답만 받아도 남은 카드의 순서가 같고 시간이 지난 카드는 없다", async () => {
    await page.route(messagePages(conversationId), (route) =>
      route.fulfill({ json: asPage(messages.slice(-2), true) }),
    );
    await page.reload();
    await expect
      .poll(() => flow(page))
      .toEqual(["답", LOGIN_NOW, offer, LOGIN_OLD, buyingTask]);
  });
});
