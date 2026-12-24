import assert from "node:assert/strict";
import test from "node:test";
import {
  candidateOffer,
  consentText,
  defaultReason,
  effectivePrice,
  foldedComparisons,
  overBudget,
  pickOf,
  rewardOf,
  unlinkedComparisons,
} from "../../src/lib/choice-benefit.ts";
import {
  commitBlocked,
  initialPick,
  safeLastChoice,
} from "../../src/lib/last-choice.ts";

const CARD = "1a2b3c4d-0000-4000-8000-000000000009";
const CARD2 = "1a2b3c4d-0000-4000-8000-00000000000a";
const CONSENT = "1a2b3c4d-0000-4000-8000-00000000000c";

const option = (id: string, extraKrw: number, soldOut = false) => ({
  id,
  group: "맛",
  label: id === "lime" ? "라임" : id === "plain" ? "플레인" : "자몽",
  extraKrw,
  soldOut,
});
/** 옵션이 셋인 후보다 */
const water = {
  id: "water",
  title: "합성 탄산수",
  store: "가게A",
  url: "https://shop.example/water",
  priceKrw: 20000,
  shippingKrw: 0,
  available: true,
  options: [option("lime", 0), option("plain", 500), option("grape", 0, true)],
};
/** 값이 하나뿐인 옵션 묶음을 가진 후보다 */
const single = {
  ...water,
  id: "single",
  options: [option("lime", 0)],
};
const compared = (overrides: Record<string, unknown> = {}) => ({
  title: "합성 탄산수",
  candidateId: "water",
  optionIds: ["lime"],
  expectedTotalKrw: 17000,
  expectedRewardKrw: 700,
  ...overrides,
});
const conditions = {
  shippingKrw: 0,
  discountKrw: 0,
  pointsSupported: true,
  balanceKrw: 2000,
  usableKrw: 2000,
  cardsSupported: true,
  cards: [
    { id: CARD, label: "가상카드 •••• 1234" },
    { id: CARD2, label: "다른카드 •••• 5678" },
  ],
  ready: true,
};

const parsed = (overrides: Record<string, unknown> = {}) =>
  safeLastChoice({
    stage: "READY",
    revision: 3,
    expiresAt: "2099-01-01T00:00:00Z",
    intent: "BUY",
    candidates: [water, single],
    quantity: 1,
    requestedQuantity: 1,
    candidateId: "water",
    optionIds: ["lime"],
    loading: false,
    conditions,
    pointsKrw: 0,
    orderTotalKrw: 17000,
    chargeKrw: 17000,
    canPreview: true,
    canCommit: true,
    canConfirmPrice: false,
    canCancel: true,
    canRetry: false,
    ...overrides,
  });

const offerAt = (
  choice: ReturnType<typeof parsed>,
  optionIds: string[],
  quantity = 1,
  index = 0,
) => candidateOffer(choice, choice.candidates[index], { optionIds, quantity });

test("비교한 수량과 옵션이 모두 같을 때만 그 결제 예상액과 적립을 쓴다", () => {
  const choice = parsed({ comparisons: [compared()] });
  assert.equal(offerAt(choice, ["lime"]).totalKrw, 17000);
  assert.equal(offerAt(choice, ["lime"]).comparison?.expectedRewardKrw, 700);
  // 수량을 바꾸면 단가로 다시 계산하고 비교를 비운다.
  assert.deepEqual(offerAt(choice, ["lime"], 2), {
    totalKrw: 40000,
    comparison: null,
  });
  // 비교하지 않은 옵션은 추가 금액을 더해 계산한다.
  assert.deepEqual(offerAt(choice, ["plain"], 1), {
    totalKrw: 20500,
    comparison: null,
  });
  // 비교한 수량을 모르는 예전 카드도 비교를 쓰지 않는다.
  const old = parsed({ comparisons: [compared()], requestedQuantity: null });
  assert.equal(offerAt(old, ["lime"]).comparison, null);
});

test("두 명 예매는 한 명 값에 인원을 한 번만 곱하고, 비교한 전체 금액에는 다시 곱하지 않는다", () => {
  const movie = { ...water, id: "movie", priceKrw: 30000, options: [] };
  const comparison = compared({
    candidateId: "movie",
    optionIds: [],
    expectedTotalKrw: 60000,
  });
  const booking = { candidates: [movie], quantity: 2, requestedQuantity: 2 };
  assert.equal(offerAt(parsed(booking), [], 2).totalKrw, 60000);
  assert.equal(
    offerAt(parsed({ ...booking, comparisons: [comparison] }), [], 2).totalKrw,
    60000,
  );
});

test("옵션을 고르기 전에는 추천한 구성을, 추천이 없으면 살 수 있는 가장 싼 구성을 쓴다", () => {
  const comparisons = [
    compared(),
    compared({ optionIds: ["plain"], expectedTotalKrw: 16000 }),
    compared({ optionIds: ["grape"], expectedTotalKrw: 9000 }),
  ];
  // 품절인 자몽은 가장 싸도 대표로 쓰지 않는다.
  assert.equal(offerAt(parsed({ comparisons }), []).totalKrw, 16000);
  const recommendation = {
    candidateId: "water",
    optionIds: ["lime"],
    reason: "까닭",
  };
  assert.equal(
    offerAt(parsed({ comparisons, recommendation }), []).totalKrw,
    17000,
  );
  // 추천한 구성을 비교하지 않았으면 다른 구성의 값을 대신 보이지 않는다.
  assert.equal(
    offerAt(parsed({ comparisons: [comparisons[1]], recommendation }), [])
      .comparison,
    null,
  );
});

test("비교의 합계를 읽지 못했으면 옵션을 고르기 전에도 그 비교의 옵션 추가 금액을 더하고 예산도 그 금액으로 본다", () => {
  const choice = parsed({
    budgetKrw: 20400,
    comparisons: [compared({ optionIds: ["plain"], expectedTotalKrw: null })],
  });
  const offer = offerAt(choice, []);
  assert.deepEqual(offer.comparison?.optionIds, ["plain"]);
  assert.equal(offer.totalKrw, 20500);
  assert.equal(overBudget(choice, offer.totalKrw), true);
});

test("값이 하나뿐인 옵션의 추가 금액은 비교가 있든 없든 똑같이 더한다", () => {
  const candidates = [water, { ...single, options: [option("lime", 500)] }];
  const row = compared({
    candidateId: "single",
    optionIds: null,
    expectedTotalKrw: null,
  });
  const choice = parsed({ candidates, comparisons: [row] });
  assert.equal(offerAt(choice, [], 1, 1).totalKrw, 20500);
  assert.equal(offerAt(choice, [], 2, 1).totalKrw, 41000);
});

test("비교에서 뺀 구성은 가장 싸도 후보의 대표 값으로 쓰지 않는다", () => {
  const excluded = compared({
    optionIds: ["plain"],
    expectedTotalKrw: 9000,
    excludedReason: "낱개 가격이 더 비싸요",
  });
  assert.equal(
    offerAt(parsed({ comparisons: [excluded, compared()] }), []).totalKrw,
    17000,
  );
  assert.equal(
    offerAt(parsed({ comparisons: [excluded] }), []).comparison,
    null,
  );
});

test("값이 하나뿐인 옵션은 비교에 옵션을 적지 않아도 같은 구성으로 본다", () => {
  const choice = parsed({
    comparisons: [compared({ candidateId: "single", optionIds: null })],
  });
  assert.equal(offerAt(choice, [], 1, 1).totalKrw, 17000);
  assert.equal(offerAt(choice, ["lime"], 1, 1).totalKrw, 17000);
});

test("예산은 화면에 보이는 합계로 본다", () => {
  assert.equal(overBudget({ budgetKrw: 18000 }, 17000), false);
  assert.equal(overBudget({ budgetKrw: 18000 }, 20000), true);
  assert.equal(overBudget({}, 20000), false);
});

test("체감가는 합계와 적립을 모두 확인했을 때만 있고 확인한 0원과 읽지 못한 값을 구별한다", () => {
  assert.equal(effectivePrice(17000, 700), 16300);
  assert.equal(effectivePrice(17000, 0), 17000);
  assert.equal(effectivePrice(17000, undefined), undefined);
  assert.equal(effectivePrice(undefined, 700), undefined);
});

test("접힌 목록에는 뺀 상품과 후보에 붙이지 못한 비교만 두고 카드에 없는 후보를 가리키면 붙이지 않는다", () => {
  const choice = parsed({
    comparisons: [
      compared(),
      compared({
        title: "뺀 상품",
        candidateId: null,
        optionIds: null,
        excludedReason: "품절",
      }),
      compared({ title: "모르는 후보", candidateId: "missing" }),
      compared({ title: "모르는 옵션", optionIds: ["missing"] }),
    ],
  });
  assert.deepEqual(
    foldedComparisons(choice).map((row) => row.title),
    ["뺀 상품", "모르는 후보", "모르는 옵션"],
  );
  assert.equal(unlinkedComparisons(choice), false);
  const row = { title: "예전 비교", expectedTotalKrw: 1000 };
  assert.equal(unlinkedComparisons(parsed({ comparisons: [row] })), true);
  assert.equal(
    unlinkedComparisons(
      parsed({ comparisons: [{ ...row, excludedReason: "품절" }] }),
    ),
    false,
  );
  assert.equal(unlinkedComparisons(parsed()), false);
});

test("적립은 고른 카드와 포인트의 줄만 쓰고 카드의 줄이 없을 때만 어느 카드로나 받는 줄을 쓴다", () => {
  const choice = parsed({
    conditions: {
      ...conditions,
      rewards: [
        { pointsKrw: 0, expectedRewardKrw: 100 },
        { cardId: CARD, pointsKrw: 0, expectedRewardKrw: 900 },
        // 목록에 없는 카드의 줄은 어느 카드로나 받는 적립으로 바뀌지 않는다.
        { cardId: CONSENT, pointsKrw: 2000, expectedRewardKrw: 5000 },
      ],
    },
  });
  const reward = (pointsKrw: number, cardId: string | null) =>
    rewardOf(choice, { pointsKrw, cardId })?.expectedRewardKrw;
  assert.equal(reward(0, CARD), 900);
  assert.equal(reward(0, CARD2), 100);
  assert.equal(reward(0, null), 100);
  assert.equal(reward(2000, CARD), undefined);
});

test("포인트로 전액을 내면 카드의 적립 줄을 쓰지 않는다", () => {
  const choice = parsed({
    orderTotalKrw: 2000,
    conditions: {
      ...conditions,
      rewards: [{ cardId: CARD, pointsKrw: 2000, expectedRewardKrw: 50 }],
    },
  });
  assert.equal(rewardOf(choice, { pointsKrw: 2000, cardId: CARD }), null);
});

test("비서가 카드를 비워 두라고 하면 카드가 하나뿐이어도 고르지 않고 구매를 막는다", () => {
  const one = { ...conditions, cards: [conditions.cards[0]] };
  const choice = parsed({ conditions: { ...one, leaveCardEmpty: true } });
  assert.equal(initialPick(choice).cardId, null);
  assert.equal(
    commitBlocked(choice, initialPick(choice)),
    "결제할 카드를 골라 주세요.",
  );
  assert.equal(initialPick(parsed({ conditions: one })).cardId, CARD);
});

test("사람이 바꾼 카드와 포인트만 새 목록에 맞춰 남기고 없는 카드는 비워 둔다", () => {
  const renewed = "1a2b3c4d-0000-4000-8000-00000000000b";
  const cards = [
    { id: renewed, label: "가상카드 •••• 1234" },
    { id: CARD2, label: "다른카드 •••• 5678" },
  ];
  const choice = parsed({
    cardId: CARD2,
    pointsKrw: 2000,
    conditions: { ...conditions, usableKrw: 1500, cards },
  });
  // 바꾸지 않은 값은 서버의 새 기본값을 따른다.
  assert.deepEqual(pickOf(choice, {}), { pointsKrw: 1500, cardId: CARD2 });
  assert.deepEqual(pickOf(choice, { cardLabel: "가상카드 •••• 1234" }), {
    pointsKrw: 1500,
    cardId: renewed,
  });
  assert.deepEqual(pickOf(choice, { pointsKrw: 0 }), {
    pointsKrw: 0,
    cardId: CARD2,
  });
  // 새 한도를 넘는 포인트는 한도로 줄인다.
  assert.equal(pickOf(choice, { pointsKrw: 1900 }).pointsKrw, 1500);
  const gone = parsed({ conditions: { ...conditions, cards: [cards[1]] } });
  assert.equal(pickOf(gone, { cardLabel: "가상카드 •••• 1234" }).cardId, null);
});

test("고른 까닭은 비서가 고른 값 그대로일 때만 보인다", () => {
  const choice = parsed({
    cardId: CARD,
    conditions: { ...conditions, defaultReason: "기억한 카드로 골랐어요" },
  });
  assert.equal(
    defaultReason(choice, initialPick(choice)),
    "기억한 카드로 골랐어요",
  );
  assert.equal(defaultReason(choice, { pointsKrw: 0, cardId: CARD2 }), null);
  // 카드는 그대로 두고 포인트만 바꿔도 보이지 않는다.
  assert.equal(defaultReason(choice, { pointsKrw: 1000, cardId: CARD }), null);
});

test("동의 기록은 상태마다 다른 글로 알리고 형식이 틀린 줄만 버린다", () => {
  const row = { id: CONSENT, store: "가게A", coupon: "1,000원 쿠폰" };
  const choice = parsed({
    consents: [
      { ...row, state: "RECEIVED" },
      { ...row, state: "NOT_RECEIVED" },
      { ...row, state: "TRYING" },
      { ...row, state: "ALREADY" },
    ],
  });
  assert.deepEqual(choice.consents?.map(consentText), [
    "가게A 소식 받기에 동의하고 쿠폰을 받았어요 (1,000원 쿠폰)",
    "가게A 소식 받기에 동의했지만 쿠폰은 받지 못했어요 (1,000원 쿠폰)",
    "가게A 소식 받기에 동의했을 수 있어요",
  ]);
});
