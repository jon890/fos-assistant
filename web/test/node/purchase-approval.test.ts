import assert from "node:assert/strict";
import test from "node:test";
import {
  approveBody,
  initialPurchaseChoice,
  purchaseApprovalOpen,
  safePurchaseApproval,
  safePurchaseDecision,
  type PurchaseApproval,
} from "../../src/lib/purchase-approval.ts";
import { safeProductOffer } from "../../src/lib/product-offer.ts";

const OFFER = "0f0e0d0c-0b0a-4908-8706-050403020100";
const CARD_A = "1f0e0d0c-0b0a-4908-8706-050403020100";
const CARD_B = "2f0e0d0c-0b0a-4908-8706-050403020100";

type Points = {
  mode: "ALL" | "NONE";
  pointsKrw: number;
  chargeKrw: number;
  enabled: boolean;
};

/** 서버가 주는 모양이다. 옛 칸(`pointChoices`, `cards`)도 함께 오지만 화면은 `facts` 와 `choices` 만 읽는다 */
function raw({
  points = [
    { mode: "ALL", pointsKrw: 1000, chargeKrw: 17900, enabled: true },
    { mode: "NONE", pointsKrw: 0, chargeKrw: 18900, enabled: true },
  ] as Points[],
  cards = [
    { id: CARD_A, label: "신한 카드" },
    { id: CARD_B, label: "국민 카드" },
  ],
  defaultCardId = CARD_B as string | null,
  defaultPointsMode = "ALL",
  usablePointsKrw = 1000,
  status = "READY",
  facts = [{ kind: "shipping", text: "집 (기본 배송지)" }] as unknown[],
} = {}) {
  const groups: unknown[] = [
    {
      kind: "points",
      selected: defaultPointsMode,
      options: points.map((point) => ({
        id: point.mode,
        label: point.mode === "ALL" ? "모두 쓰기" : "쓰지 않기",
        pointsKrw: point.pointsKrw,
        chargeKrw: point.chargeKrw,
        enabled: point.enabled,
      })),
    },
  ];
  if (cards.length > 0)
    groups.push({
      kind: "payment_method",
      selected: defaultCardId,
      options: cards,
    });
  return {
    offerId: OFFER,
    revision: 2,
    expiresAt: "2026-12-08T10:30:00Z",
    title: "두유 24팩",
    options: ["190ml"],
    quantity: 1,
    orderTotalKrw: 18900,
    usablePointsKrw,
    pointChoices: points,
    cards,
    defaultCardId,
    defaultPointsMode,
    status,
    facts,
    choices: groups,
  };
}

/** 읽은 카드다. 서버 모양에서 옮겨야 할 칸만 남긴다 */
function approval(over: Parameters<typeof raw>[0] = {}): PurchaseApproval {
  const parsed = safePurchaseApproval(raw(over));
  assert.ok(parsed, "읽을 수 있는 카드");
  return parsed;
}

test("승인 카드는 서버 기본 포인트와 마지막 카드를 미리 고르고, 기본 포인트를 쓸 수 없으면 쓸 수 있는 선택지를 고른다", () => {
  assert.deepEqual(initialPurchaseChoice(approval()), {
    pointsMode: "ALL",
    cardId: CARD_B,
  });
  const noAll = approval({
    defaultCardId: null,
    points: [
      { mode: "ALL", pointsKrw: 1000, chargeKrw: 17900, enabled: false },
      { mode: "NONE", pointsKrw: 0, chargeKrw: 18900, enabled: true },
    ],
  });
  assert.deepEqual(initialPurchaseChoice(noAll), {
    pointsMode: "NONE",
    cardId: null,
  });
});

test("승인 본문은 카드 청구가 있으면 등록 카드를 요구하고, 포인트로 전액을 내면 카드를 비운다", () => {
  assert.deepEqual(approveBody(approval(), "ALL", CARD_A), {
    revision: 2,
    decision: "APPROVE",
    pointsMode: "ALL",
    cardId: CARD_A,
  });
  assert.equal(approveBody(approval(), "NONE", null), null, "카드 없음");
  assert.equal(
    approveBody(approval(), "NONE", "9f0e0d0c-0b0a-4908-8706-050403020100"),
    null,
    "목록에 없는 카드",
  );
  assert.equal(approveBody(approval(), null, CARD_A), null, "포인트 미선택");
  const full = approval({
    usablePointsKrw: 20000,
    cards: [],
    defaultCardId: null,
    points: [
      { mode: "ALL", pointsKrw: 18900, chargeKrw: 0, enabled: true },
      { mode: "NONE", pointsKrw: 0, chargeKrw: 18900, enabled: false },
    ],
  });
  assert.deepEqual(approveBody(full, "ALL", CARD_A), {
    revision: 2,
    decision: "APPROVE",
    pointsMode: "ALL",
    cardId: null,
  });
  assert.equal(approveBody(full, "NONE", null), null, "고를 수 없는 조합");
});

test("승인 카드는 READY 이고 서버 만료 시각 전일 때만 열린다", () => {
  const at = Date.parse("2026-12-08T10:00:00Z");
  assert.equal(purchaseApprovalOpen(approval(), at), true);
  assert.equal(
    purchaseApprovalOpen(approval(), Date.parse("2026-12-08T10:30:00Z")),
    false,
  );
  assert.equal(
    purchaseApprovalOpen(approval({ status: "EXECUTING" }), at),
    false,
  );
});

test("승인 카드 응답은 facts 와 choices 만 옮기고 옛 칸은 읽지 않으며, 금액 합이 주문 금액과 다르거나 모양이 틀리면 버린다", () => {
  const read = safePurchaseApproval({ ...raw(), extra: "x" });
  assert.deepEqual(read, {
    offerId: OFFER,
    revision: 2,
    expiresAt: "2026-12-08T10:30:00Z",
    title: "두유 24팩",
    options: ["190ml"],
    quantity: 1,
    orderTotalKrw: 18900,
    usablePointsKrw: 1000,
    status: "READY",
    facts: [{ kind: "shipping", text: "집 (기본 배송지)" }],
    choices: [
      {
        kind: "points",
        selected: "ALL",
        options: [
          {
            id: "ALL",
            label: "모두 쓰기",
            pointsKrw: 1000,
            chargeKrw: 17900,
            enabled: true,
          },
          {
            id: "NONE",
            label: "쓰지 않기",
            pointsKrw: 0,
            chargeKrw: 18900,
            enabled: true,
          },
        ],
      },
      {
        kind: "payment_method",
        selected: CARD_B,
        options: [
          { id: CARD_A, label: "신한 카드" },
          { id: CARD_B, label: "국민 카드" },
        ],
      },
    ],
  });
  const {
    pointChoices: _p,
    cards: _c,
    defaultCardId: _d,
    defaultPointsMode: _m,
    ...withoutOld
  } = raw();
  assert.deepEqual(
    safePurchaseApproval(withoutOld),
    read,
    "옛 칸 없이도 같은 카드",
  );
  assert.equal(
    safePurchaseApproval({ ...raw(), choices: undefined }),
    null,
    "고를 묶음 없음",
  );
  assert.equal(
    safePurchaseApproval(
      raw({
        points: [
          { mode: "ALL", pointsKrw: 1000, chargeKrw: 18900, enabled: true },
        ],
      }),
    ),
    null,
    "사용액과 청구액 합이 주문 금액과 다름",
  );
  assert.equal(
    safePurchaseApproval(raw({ status: "PAID" })),
    null,
    "모르는 상태",
  );
  assert.equal(
    safePurchaseApproval(
      raw({
        cards: [
          { id: CARD_A, label: "a" },
          { id: CARD_A, label: "b" },
        ],
      }),
    ),
    null,
    "겹친 카드 번호",
  );
  const twice = raw();
  assert.equal(
    safePurchaseApproval({
      ...twice,
      choices: [...twice.choices, twice.choices[0]],
    }),
    null,
    "같은 종류 묶음이 둘",
  );
  assert.deepEqual(
    initialPurchaseChoice(approval({ defaultCardId: OFFER })),
    { pointsMode: "ALL", cardId: null },
    "목록에 없는 기본 카드는 미리 고르지 않음",
  );
  const unknown = raw();
  assert.deepEqual(
    safePurchaseApproval({
      ...unknown,
      choices: [
        ...unknown.choices,
        { kind: "gift_card", options: [{ id: "x", label: "상품권" }] },
      ],
    })?.choices.map((group) => group.kind),
    ["points", "payment_method"],
    "모르는 묶음은 빼고 그린다",
  );
});

test("확인 줄은 글이 있는 줄만 옮기고 틀린 줄은 카드를 버리지 않고 뺀다", () => {
  assert.deepEqual(
    approval({
      facts: [
        { kind: "shipping", text: "집 (기본 배송지)" },
        { kind: "note", text: "" },
        { kind: "delivery" },
        "x",
        { kind: "delivery", text: "내일 도착" },
      ],
    }).facts,
    [
      { kind: "shipping", text: "집 (기본 배송지)" },
      { kind: "delivery", text: "내일 도착" },
    ],
  );
  assert.deepEqual(
    safePurchaseApproval({ ...raw(), facts: undefined })?.facts,
    [],
    "칸이 없으면 빈 목록",
  );
});

test("상품 카드는 승인 칸이 없으면 null 로, 틀린 승인 칸이면 승인 칸만 빼고 옮긴다", () => {
  const offer = {
    offerId: OFFER,
    status: "CHOSEN",
    expiresAt: "2026-12-08T10:00:00Z",
    rootExecutionId: 3,
    snapshot: {
      title: "두유",
      image_url: null,
      last_purchase: null,
      compare_url: null,
      sellers: [
        {
          store: "가게",
          url: "https://smartstore.naver.com/a/products/1",
          price_krw: 1000,
          options: [],
          options_unknown: false,
          shipping: { fee_krw: 0, free_over_krw: null },
          regional_extra: false,
        },
      ],
      others: [],
      defaults: null,
    },
    choice: null,
    actionId: null,
  };
  assert.equal(safeProductOffer(offer).purchaseApproval, null);
  assert.deepEqual(
    safeProductOffer({ ...offer, purchaseApproval: raw() }).purchaseApproval,
    approval(),
  );
  assert.equal(
    safeProductOffer({
      ...offer,
      status: "RETRIED",
      choice: { retried_at: "2026-12-08T10:31:00Z" },
    }).choice,
    null,
    "고르기 전 다시 찾기는 누른 시각만 있어 고르지 않은 카드로 읽는다",
  );
  assert.equal(
    safeProductOffer({ ...offer, status: "RETRIED" }).status,
    "RETRIED",
    "다시 찾기를 누른 카드도 목록에 남는다",
  );
  assert.equal(
    safeProductOffer({ ...offer, purchaseApproval: { revision: 1 } })
      .purchaseApproval,
    null,
  );
});

test("결정 본문은 승인에만 포인트와 카드를 받고, 그 밖의 칸이나 틀린 값은 거절한다", () => {
  assert.deepEqual(
    safePurchaseDecision({
      revision: 2,
      decision: "APPROVE",
      pointsMode: "NONE",
      cardId: CARD_A,
    }),
    { revision: 2, decision: "APPROVE", pointsMode: "NONE", cardId: CARD_A },
  );
  assert.deepEqual(safePurchaseDecision({ revision: 2, decision: "STOP" }), {
    revision: 2,
    decision: "STOP",
  });
  for (const bad of [
    { revision: 2, decision: "MANUAL", pointsMode: "ALL" },
    { revision: 2, decision: "APPROVE" },
    { revision: 0, decision: "STOP" },
    { revision: 2, decision: "PAY" },
    { revision: 2, decision: "APPROVE", pointsMode: "ALL", cardId: "x" },
    { revision: 2, decision: "STOP", amountKrw: 1 },
  ])
    assert.equal(safePurchaseDecision(bad), null, JSON.stringify(bad));
});
