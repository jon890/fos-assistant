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

const approval = (over: Partial<PurchaseApproval> = {}): PurchaseApproval => ({
  offerId: OFFER,
  revision: 2,
  expiresAt: "2026-12-08T10:30:00Z",
  title: "두유 24팩",
  options: ["190ml"],
  quantity: 1,
  orderTotalKrw: 18900,
  usablePointsKrw: 1000,
  pointChoices: [
    { mode: "ALL", pointsKrw: 1000, chargeKrw: 17900, enabled: true },
    { mode: "NONE", pointsKrw: 0, chargeKrw: 18900, enabled: true },
  ],
  cards: [
    { id: CARD_A, label: "신한 카드" },
    { id: CARD_B, label: "국민 카드" },
  ],
  defaultCardId: CARD_B,
  defaultPointsMode: "ALL",
  status: "READY",
  ...over,
});

test("승인 카드는 서버 기본 포인트와 마지막 카드를 미리 고르고, 기본 포인트를 쓸 수 없으면 쓸 수 있는 선택지를 고른다", () => {
  assert.deepEqual(initialPurchaseChoice(approval()), {
    pointsMode: "ALL",
    cardId: CARD_B,
  });
  const noAll = approval({
    defaultCardId: null,
    pointChoices: [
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
    pointChoices: [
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

test("승인 카드 응답은 계약 칸만 옮기고, 금액 합이 주문 금액과 다르거나 모양이 틀리면 버린다", () => {
  assert.deepEqual(
    safePurchaseApproval({ ...approval(), extra: "x" }),
    approval(),
  );
  assert.equal(
    safePurchaseApproval({
      ...approval(),
      pointChoices: [
        { mode: "ALL", pointsKrw: 1000, chargeKrw: 18900, enabled: true },
      ],
    }),
    null,
    "사용액과 청구액 합이 주문 금액과 다름",
  );
  assert.equal(
    safePurchaseApproval({ ...approval(), status: "PAID" }),
    null,
    "모르는 상태",
  );
  assert.equal(
    safePurchaseApproval({
      ...approval(),
      cards: [
        { id: CARD_A, label: "a" },
        { id: CARD_A, label: "b" },
      ],
    }),
    null,
    "겹친 카드 번호",
  );
  assert.equal(
    safePurchaseApproval({ ...approval(), defaultCardId: OFFER })?.defaultCardId,
    null,
    "목록에 없는 기본 카드는 미리 고르지 않음",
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
    safeProductOffer({ ...offer, purchaseApproval: approval() })
      .purchaseApproval,
    approval(),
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
