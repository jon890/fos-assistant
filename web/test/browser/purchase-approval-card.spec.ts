import { expect, test } from "./fixtures.ts";
import { progressLine } from "./helpers.ts";
import {
  LARGE_TEXT_WAYS,
  largeTextProblems,
  type LargeTextWay,
} from "./large-text.ts";
import { touchProblems } from "./touch-targets.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 주문서 최종 구매 승인 카드(docs/features/connectors/purchase-flow/design.md 의 「PR4b 구매 승인 카드」).
 * 카드 목록과 결정 요청은 대역하고 대화는 실제로 만든다. 상품 이름, 카드 이름, 금액은 합성이다.
 */

const OFFER_ID = "1a2b3c4d-0000-4000-8000-0000000000a1";
const CARD_A = "2a2b3c4d-0000-4000-8000-0000000000a1";
const CARD_B = "2a2b3c4d-0000-4000-8000-0000000000b2";
const FAR = "2099-01-01T00:00:00Z";

type Points = {
  mode: "ALL" | "NONE";
  pointsKrw: number;
  chargeKrw: number;
  enabled: boolean;
};

const POINTS: Points[] = [
  { mode: "ALL", pointsKrw: 1500, chargeKrw: 39300, enabled: true },
  { mode: "NONE", pointsKrw: 0, chargeKrw: 40800, enabled: true },
];

/**
 * 승인 카드다. 화면이 옛 칸(`pointChoices`, `cards`)을 읽지 않는 것을 보려고 `facts` 와 `choices` 만 준다.
 * 포인트와 카드, 기본값은 묶음의 선택지와 `selected` 로 바꾼다.
 */
function approval({
  points = POINTS,
  cards = [
    { id: CARD_A, label: "합성 카드 가" },
    { id: CARD_B, label: "합성 카드 나" },
  ],
  defaultCardId = CARD_B as string | null,
  defaultPointsMode = "ALL",
  facts = [{ kind: "shipping", text: "집 (기본 배송지)" }] as unknown[],
  ...overrides
}: Record<string, unknown> & {
  points?: Points[];
  cards?: { id: string; label: string }[];
  defaultCardId?: string | null;
  defaultPointsMode?: string;
  facts?: unknown[];
} = {}) {
  const choices: unknown[] = [
    {
      kind: "points",
      selected: defaultPointsMode,
      options: points.map(({ mode, ...amounts }) => ({
        id: mode,
        label: mode === "ALL" ? "모두 쓰기" : "쓰지 않기",
        ...amounts,
      })),
    },
  ];
  if (cards.length > 0)
    choices.push({
      kind: "payment_method",
      selected: defaultCardId,
      options: cards,
    });
  return {
    offerId: OFFER_ID,
    revision: 1,
    expiresAt: FAR,
    title: "합성 두유 24팩",
    options: ["담백"],
    quantity: 2,
    orderTotalKrw: 40800,
    usablePointsKrw: 1500,
    status: "READY",
    facts,
    choices,
    ...overrides,
  };
}

function offer(purchaseApproval: Record<string, unknown> | null) {
  return {
    offerId: OFFER_ID,
    status: "CHOSEN",
    expiresAt: FAR,
    rootExecutionId: null,
    snapshot: {
      v: 1,
      title: "합성 두유 24팩",
      image_url: null,
      last_purchase: null,
      compare_url: null,
      sellers: [
        {
          store: "가게A",
          url: "https://shop.example/a/1",
          price_krw: 18900,
          options: [
            {
              name: "맛",
              values: [{ label: "담백", extra_krw: 0, sold_out: false }],
            },
          ],
          options_unknown: false,
          shipping: { fee_krw: 3000, free_over_krw: null },
          regional_extra: false,
        },
      ],
      others: [],
      defaults: null,
    },
    choice: { store: "가게A", total_krw: 40800, quantity: 2 },
    actionId: null,
    ...(purchaseApproval ? { purchaseApproval } : {}),
  };
}

/** 대화를 만들고 카드 목록과 승인 줄 읽기를 대역한 뒤 연다. 결정 요청 본문을 모은다. */
async function openWith(
  page: Page,
  card: Record<string, unknown>,
  decide: (
    body: Record<string, unknown>,
    state: State,
  ) => {
    status: number;
    json: unknown;
  },
) {
  const created = await page.request.post("/api/chat", {
    data: { text: `구매 승인 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
  const state: State = { conversationId, offers: [card], decisions: [] };
  await page.route(
    `**/api/chat/conversations/${conversationId}/product-offers`,
    (route) => route.fulfill({ json: state.offers }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) => route.fulfill({ json: [] }),
  );
  await page.route(
    `**/api/product-offers/${OFFER_ID}/purchase-approval`,
    (route) => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      state.decisions.push(body);
      return route.fulfill(decide(body, state));
    },
  );
  await page.goto(`/chat/${conversationId}`);
  await expect(page.getByTestId("purchase-approval")).toBeVisible();
  return state;
}

type State = {
  conversationId: string;
  offers: Record<string, unknown>[];
  decisions: Record<string, unknown>[];
};

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("다른 결제를 기다리는 카드는 기다린다고 알리고 고르는 칸과 결제 단추 없이 그만두기만 누를 수 있다", async ({
  page,
}) => {
  const state = await openWith(page, offer(approval()), (body, current) => {
    const stop = (body as { decision: string }).decision === "STOP";
    const next = offer(approval({ status: stop ? "FINISHED" : "WAITING" }));
    current.offers = [next];
    return { status: 200, json: next };
  });
  const section = page.getByTestId("purchase-approval");
  await section.getByTestId("purchase-approval-approve").click();

  await expect(section).toHaveAttribute("data-status", "WAITING");
  await expect(section.getByTestId("purchase-approval-status")).toContainText(
    "다른 결제가 끝나기를 기다리고 있어요",
  );
  for (const id of ["approve", "manual", "card", "points-NONE"])
    await expect(section.getByTestId(`purchase-approval-${id}`)).toHaveCount(0);

  await section.getByTestId("purchase-approval-stop").click();
  await expect(section).toHaveAttribute("data-status", "FINISHED");
  expect(state.decisions.at(-1)).toEqual({ revision: 1, decision: "STOP" });
});

test("다른 결제를 기다리는 사이 주문서의 수명이 지나면 서버를 다시 부르지 않아도 만료로 바뀐다", async ({
  page,
}) => {
  const lifeMs = 60_000;
  await page.clock.install();
  const expiresAt = new Date(Date.now() + lifeMs).toISOString();
  await openWith(
    page,
    offer(approval({ status: "WAITING", expiresAt })),
    () => ({ status: 500, json: {} }),
  );
  const section = page.getByTestId("purchase-approval");
  await expect(section).toHaveAttribute("data-status", "WAITING");
  await page.clock.fastForward(lifeMs);
  await expect(section).toHaveAttribute("data-status", "EXPIRED");
  await expect(section.getByTestId("purchase-approval-status")).toContainText(
    "다시 찾아 달라고 말씀해 주세요",
  );
  await expect(section.getByTestId("purchase-approval-stop")).toHaveCount(0);
});

test("결제 확인 카드는 주문서 조건과 고른 포인트, 카드로만 승인하고 금액이 바뀌면 다시 묻는다 @both", async ({
  page,
}) => {
  await test.step("주문서에서 읽은 조건과 포인트, 마지막 카드를 보이고 포인트와 카드를 바꿔 승인하면 금액 없이 개정과 고른 값만 보낸다", async () => {
    await openWith(page, offer(approval()), (_, state) => {
      const executing = offer(approval({ status: "EXECUTING" }));
      state.offers = [executing];
      return { status: 200, json: executing };
    });
    const section = page.getByTestId("purchase-approval");
    await expect(section.getByTestId("purchase-approval-title")).toHaveText(
      "합성 두유 24팩",
    );
    await expect(section).toContainText("담백");
    await expect(section).toContainText("2개");
    await expect(section.getByTestId("purchase-approval-total")).toHaveText(
      "40,800원",
    );
    // 배송지는 주문서에서 읽은 이름 한 줄이고 바꿀 수 없다(스펙 REQ11, DECISION34).
    const shipping = section.getByTestId("purchase-approval-fact");
    await expect(shipping).toHaveText("집 (기본 배송지)");
    await expect(shipping).toHaveAttribute("data-kind", "shipping");
    await expect(section.getByText("배송지", { exact: true })).toBeVisible();
    await expect(
      section.getByTestId("purchase-approval-points-ALL"),
    ).toBeChecked();
    await expect(section).toContainText("모두 쓰기 (1,500원)");
    await expect(section.getByTestId("purchase-approval-card")).toHaveValue(
      CARD_B,
    );
    await expect(section.getByTestId("purchase-approval-charge")).toHaveText(
      "카드 청구 39,300원",
    );

    await section.getByTestId("purchase-approval-points-NONE").check();
    await expect(section.getByTestId("purchase-approval-charge")).toHaveText(
      "카드 청구 40,800원",
    );
    await section.getByTestId("purchase-approval-card").selectOption(CARD_A);
    const approve = section.getByTestId("purchase-approval-approve");
    await expect(approve).toHaveText("40,800원 결제");
    // 결제는 이 카드의 결제 단추를 누를 때만 한다는 안내가 단추 바로 위에 있다(스펙 REQ13)
    const notice = section.getByTestId("purchase-approval-notice");
    await expect(notice).toHaveText(
      "결제는 이 카드의 결제 단추를 누를 때만 해요.",
    );
    const noticeBox = await notice.boundingBox();
    const approveBox = await approve.boundingBox();
    expect(noticeBox!.y + noticeBox!.height).toBeLessThanOrEqual(approveBox!.y);
    const sent = page.waitForRequest((request) =>
      request.url().endsWith("/purchase-approval"),
    );
    await approve.click();
    expect((await sent).postDataJSON()).toEqual({
      revision: 1,
      decision: "APPROVE",
      pointsMode: "NONE",
      cardId: CARD_A,
    });
    await expect(section).toHaveAttribute("data-status", "EXECUTING");
    await expect(section.getByTestId("purchase-approval-status")).toContainText(
      "결제를 진행하고 있어요",
    );
    await expect(section.getByTestId("purchase-approval-approve")).toHaveCount(
      0,
    );
  });

  await test.step("포인트로 전액을 내면 카드 칸을 숨기고 카드 없이 승인하며, 쓸 수 없는 조합은 고를 수 없다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const state = await openWith(
      page,
      offer(
        approval({
          usablePointsKrw: 50000,
          defaultCardId: null,
          points: [
            { mode: "ALL", pointsKrw: 40800, chargeKrw: 0, enabled: true },
            { mode: "NONE", pointsKrw: 0, chargeKrw: 40800, enabled: false },
          ],
        }),
      ),
      () => ({ status: 200, json: offer(approval({ status: "EXECUTING" })) }),
    );
    const section = page.getByTestId("purchase-approval");
    await expect(
      section.getByTestId("purchase-approval-points-NONE"),
    ).toBeDisabled();
    await expect(section.getByTestId("purchase-approval-card")).toHaveCount(0);
    await expect(section).toContainText(
      "포인트로 모두 내서 카드는 쓰지 않아요.",
    );
    await section.getByTestId("purchase-approval-approve").click();
    await expect
      .poll(() => state.decisions)
      .toEqual([
        { revision: 1, decision: "APPROVE", pointsMode: "ALL", cardId: null },
      ]);
  });

  await test.step("마지막 카드를 확인하지 못했으면 카드를 고르기 전까지 결제 단추를 끈다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await openWith(page, offer(approval({ defaultCardId: null })), () => ({
      status: 500,
      json: { code: "INTERNAL_ERROR" },
    }));
    const section = page.getByTestId("purchase-approval");
    await expect(section.getByTestId("purchase-approval-card")).toHaveValue("");
    await expect(
      section.getByTestId("purchase-approval-approve"),
    ).toBeDisabled();
    await section.getByTestId("purchase-approval-card").selectOption(CARD_A);
    await expect(
      section.getByTestId("purchase-approval-approve"),
    ).toBeEnabled();
    // 결제 단추와 그 옆의 직접 결제, 그만두기가 서로의 자리를 받지 않는다.
    expect(
      await touchProblems(page, '[data-testid="purchase-approval"]'),
    ).toEqual([]);
  });

  await test.step("주문서 금액이 바뀌어 개정이 오르면 옛 승인을 거절받고 새 금액과 다시 확인 안내를 서버 기본값으로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await openWith(page, offer(approval()), (_, state) => {
      state.offers = [
        offer(
          approval({
            revision: 2,
            orderTotalKrw: 41800,
            points: [
              { mode: "ALL", pointsKrw: 1500, chargeKrw: 40300, enabled: true },
              { mode: "NONE", pointsKrw: 0, chargeKrw: 41800, enabled: true },
            ],
          }),
        ),
      ];
      return {
        status: 409,
        json: { code: "PRODUCT_OFFER_NOT_OPEN", message: "" },
      };
    });
    const section = page.getByTestId("purchase-approval");
    await section.getByTestId("purchase-approval-points-NONE").check();
    await section.getByTestId("purchase-approval-approve").click();
    await expect(section).toHaveAttribute("data-revision", "2");
    await expect(section.getByTestId("purchase-approval-total")).toHaveText(
      "41,800원",
    );
    await expect(
      section.getByTestId("purchase-approval-changed"),
    ).toBeVisible();
    // 새 개정은 고른 값을 서버 기본값으로 돌린다.
    await expect(
      section.getByTestId("purchase-approval-points-ALL"),
    ).toBeChecked();
    await expect(section.getByTestId("purchase-approval-approve")).toHaveText(
      "40,300원 결제",
    );
  });
});

test("결제 확인은 한 번만 보내고 수명이 지나면 막으며 자리를 옮겨도 고른 값이 남는다 @both", async ({
  page,
}) => {
  await test.step("직접 결제할게요와 그만두기는 포인트와 카드 없이 결정만 보내고 끝난 카드로 바꾼다", async () => {
    const state = await openWith(page, offer(approval()), (_, current) => {
      const finished = offer(approval({ status: "FINISHED" }));
      current.offers = [finished];
      return { status: 200, json: finished };
    });
    const section = page.getByTestId("purchase-approval");
    await section.getByTestId("purchase-approval-manual").click();
    await expect(section.getByTestId("purchase-approval-status")).toHaveText(
      "이 주문서의 확인을 마쳤어요.",
    );
    expect(state.decisions).toEqual([{ revision: 1, decision: "MANUAL" }]);
    await expect(section.getByTestId("purchase-approval-stop")).toHaveCount(0);
  });

  await test.step("수명이 지난 승인 카드는 결제 단추 없이 다시 찾아 달라고 안내한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await openWith(
      page,
      offer(approval({ expiresAt: "2020-01-01T00:00:00Z" })),
      () => ({ status: 500, json: {} }),
    );
    const section = page.getByTestId("purchase-approval");
    await expect(section).toHaveAttribute("data-status", "EXPIRED");
    await expect(section.getByTestId("purchase-approval-status")).toContainText(
      "다시 찾아 달라고 말씀해 주세요",
    );
    await expect(section.getByTestId("purchase-approval-approve")).toHaveCount(
      0,
    );
  });

  await test.step("띄운 답이 화면에 없어도 승인을 기다리는 카드는 대화 맨 아래에 그리고 확인할 일로 센다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const waiting = { ...offer(approval()), rootExecutionId: 987654321 };
    await openWith(page, waiting, () => ({ status: 500, json: {} }));
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
  });

  await test.step("결제 단추를 두 번 빨리 눌러도 승인 요청은 한 번만 가고, 진행 중에는 이미 승인한 조건으로 진행한다고 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    let release: () => void = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    const state = await openWith(page, offer(approval()), () => ({
      status: 200,
      json: offer(approval({ status: "EXECUTING" })),
    }));
    let approvals = 0;
    await page.route(
      `**/api/product-offers/${OFFER_ID}/purchase-approval`,
      async (route) => {
        approvals += 1;
        await held;
        const executing = offer(approval({ status: "EXECUTING" }));
        state.offers = [executing];
        return route.fulfill({ json: executing });
      },
    );
    const section = page.getByTestId("purchase-approval");
    await section.getByTestId("purchase-approval-approve").dblclick();
    await expect.poll(() => approvals).toBe(1);
    release();
    await expect(section.getByTestId("purchase-approval-status")).toHaveText(
      "이미 승인한 조건으로 결제를 진행하고 있어요. 결과는 대화로 알려 드릴게요.",
    );
    expect(approvals).toBe(1);
  });

  await test.step("카드가 대화 맨 아래에서 띄운 답 아래로 자리를 옮겨 다시 그려져도 같은 개정에서 고른 포인트와 카드가 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const state = await openWith(
      page,
      { ...offer(approval()), rootExecutionId: 987654321 },
      () => ({
        status: 409,
        json: { code: "PRODUCT_OFFER_NOT_OPEN", message: "" },
      }),
    );
    const section = page.getByTestId("purchase-approval");
    await section.getByTestId("purchase-approval-points-NONE").check();
    await section.getByTestId("purchase-approval-card").selectOption(CARD_A);
    // 화면에 있는 답이 띄운 카드로 다시 읽히면 카드가 맨 아래에서 그 답 아래로 옮겨 다시 그려진다.
    const { messages } = (await (
      await page.request.get(
        `/api/chat/conversations/${state.conversationId}/messages/page`,
      )
    ).json()) as { messages: { role: string; executionId: number | null }[] };
    const answer = messages.find(
      (message) => message.role === "ASSISTANT",
    )?.executionId;
    expect(answer).toBeTruthy();
    state.offers = [{ ...offer(approval()), rootExecutionId: answer }];
    // 옮기기 전 칸에 표시를 달아 둔다. 다시 그려진 칸에는 이 표시가 없다.
    await section.evaluate((element) =>
      element.setAttribute("data-before-move", ""),
    );
    await section.getByTestId("purchase-approval-approve").click();
    await expect.poll(() => state.decisions.length).toBe(1);

    // 옛 칸이 빠지고 띄운 답 아래에 새로 그려진 칸 하나만 남을 때까지 기다린 뒤 고른 값을 본다.
    await expect(page.locator("[data-before-move]")).toHaveCount(0);
    const moved = page.getByTestId("purchase-approval");
    await expect(moved).toHaveCount(1);
    await expect(
      moved.getByTestId("purchase-approval-points-NONE"),
    ).toBeChecked();
    await expect(moved.getByTestId("purchase-approval-card")).toHaveValue(
      CARD_A,
    );
    await expect(moved.getByTestId("purchase-approval-approve")).toHaveText(
      "40,800원 결제",
    );
  });
});

for (const way of Object.keys(LARGE_TEXT_WAYS) as LargeTextWay[])
  test(`${way}: 최종 결제 확인 카드의 단추 글자가 360px 에서 잘리지 않고 가로로 넘치지 않는다`, async ({
    page,
  }) => {
    await openWith(page, offer(approval()), () => ({
      status: 500,
      json: { code: "INTERNAL_ERROR" },
    }));
    expect(await largeTextProblems(page, way)).toEqual([]);
  });
