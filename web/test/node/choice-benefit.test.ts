import assert from "node:assert/strict";
import test from "node:test";
import {
  candidateOffer,
  conflictReason,
  consentText,
  defaultReason,
  effectivePrice,
  foldedComparisons,
  otherCombinations,
  overBudget,
  pickOf,
  rewardOf,
  unlinkedComparisons,
} from "../../src/lib/choice-benefit.ts";
import {
  chargeOf,
  commitBlocked,
  commitLabel,
  initialPick,
  pointsBlocked,
  safeLastChoice,
  shownTotal,
  unread,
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

/** 조합을 따로 주지 않은 조건은 카드와 포인트에 상관없이 주문 합계가 같은 것으로 읽은 카드다 */
function withCombinations<T extends Record<string, unknown>>(choice: T): T {
  const terms = choice.conditions as Record<string, unknown> | undefined;
  if (!terms || "combinations" in terms) return choice;
  const read = {
    discountKrw: terms.discountKrw,
    orderTotalKrw: choice.orderTotalKrw,
  };
  return {
    ...choice,
    conditions: { ...terms, combinations: [{ pointsKrw: 0, ...read }, read] },
  };
}

const parsed = (overrides: Record<string, unknown> = {}) =>
  safeLastChoice(
    withCombinations({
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
    }),
  );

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

const FAMILY = { cardId: CARD, discountKrw: 2000, orderTotalKrw: 18000 };
const WHY = "카드 할인은 포인트와 함께 쓸 수 없어요";
/** 20,000원 상품이다. 가상카드는 2,000원 할인되지만 포인트와 함께 쓸 수 없고, 다른카드는 포인트 3,200원을 쓴 합계만 읽었다 */
const gift = (overrides: Record<string, unknown> = {}) =>
  parsed({
    orderTotalKrw: 20000,
    chargeKrw: undefined,
    conditions: {
      ...conditions,
      balanceKrw: 3200,
      usableKrw: 3200,
      combinations: [
        { pointsKrw: 0, ...FAMILY },
        { cardId: CARD, unavailableReason: WHY },
        {
          cardId: CARD2,
          pointsKrw: 3200,
          discountKrw: 0,
          orderTotalKrw: 20000,
        },
      ],
    },
    ...overrides,
  });

test("20,000원 상품에서 할인 카드는 18,000원, 포인트를 쓰는 카드는 16,800원이고 14,800원은 단추에 나오지 않는다", () => {
  const choice = gift();
  const discounted = { pointsKrw: 0, cardId: CARD };
  const points = { pointsKrw: 3200, cardId: CARD2 };
  assert.equal(commitLabel(choice, discounted), "18,000원 구매 진행");
  assert.equal(commitBlocked(choice, discounted), null);
  assert.equal(commitLabel(choice, points), "16,800원 구매 진행");
  assert.equal(commitBlocked(choice, points), null);
  const both = { pointsKrw: 3200, cardId: CARD };
  assert.equal(commitLabel(choice, both), "구매 진행");
  assert.equal(commitBlocked(choice, both), WHY);
});

test("합계를 읽지 않은 카드와 포인트는 금액 없이 막고 다른 조합의 합계로 셈하지 않는다", () => {
  const choice = gift();
  for (const pick of [
    { pointsKrw: 0, cardId: CARD2 },
    { pointsKrw: 1000, cardId: CARD2 },
  ]) {
    assert.equal(commitLabel(choice, pick), "구매 진행");
    assert.match(
      commitBlocked(choice, pick) ?? "",
      /합계를 아직 읽지 않았어요/,
    );
  }
});

test("기억한 포인트가 고른 카드와 함께 쓸 수 없으면 0원으로 두고 까닭을 숨기며, 쓸 수 있는 카드로 바꾸면 사람이 정한 포인트로 돌아온다", () => {
  const choice = gift({ cardId: CARD, pointsKrw: 3200 });
  assert.deepEqual(pickOf(choice, {}), { pointsKrw: 0, cardId: CARD });
  assert.deepEqual(pickOf(choice, { pointsKrw: 3200 }), {
    pointsKrw: 0,
    cardId: CARD,
  });
  assert.deepEqual(
    pickOf(choice, { pointsKrw: 3200, cardLabel: "다른카드 •••• 5678" }),
    { pointsKrw: 3200, cardId: CARD2 },
  );
  const reasoned = gift({
    cardId: CARD,
    pointsKrw: 3200,
    conditions: {
      ...choice.conditions,
      defaultReason: "포인트를 모두 써요",
    },
  });
  assert.equal(defaultReason(reasoned, pickOf(reasoned, {})), null);
});

test("고른 조합의 합계가 예산을 넘으면 막고, 기준 합계만 넘으면 할인한 조합은 막지 않는다", () => {
  const choice = gift({ budgetKrw: 19000 });
  assert.equal(commitBlocked(choice, { pointsKrw: 0, cardId: CARD }), null);
  assert.match(
    commitBlocked(choice, { pointsKrw: 3200, cardId: CARD2 }) ?? "",
    /예산 19,000원/,
  );
});

test("고른 카드로 포인트를 쓸 수 없으면 까닭과 함께 포인트를 쓸 수 있는 다른 카드의 합계를 알린다", () => {
  const choice = gift();
  assert.equal(pointsBlocked(choice, CARD), WHY);
  assert.equal(pointsBlocked(choice, CARD2), null);
  assert.deepEqual(otherCombinations(choice, { pointsKrw: 0, cardId: CARD }), [
    {
      label: "다른카드 •••• 5678",
      pointsKrw: 3200,
      orderTotalKrw: 20000,
      chargeKrw: 16800,
    },
  ]);
  assert.deepEqual(
    otherCombinations(choice, { pointsKrw: 3200, cardId: CARD2 }),
    [],
  );
});

test("합계 읽기는 고른 조합을 읽지 않았을 때만 두고 함께 쓸 수 없다고 읽은 조합에는 두지 않는다", () => {
  const choice = gift();
  assert.equal(unread(choice, { pointsKrw: 0, cardId: CARD2 }), true);
  assert.equal(unread(choice, { pointsKrw: 0, cardId: CARD }), false);
  assert.equal(unread(choice, { pointsKrw: 3200, cardId: CARD }), false);
  assert.equal(unread(choice, { pointsKrw: 0, cardId: null }), false);
  const none = gift({ conditions: { ...conditions, combinations: [] } });
  assert.equal(unread(none, { pointsKrw: 0, cardId: null }), true);
  assert.equal(shownTotal(choice, { pointsKrw: 0, cardId: CARD2 }), undefined);
  assert.equal(shownTotal(choice, { pointsKrw: 0, cardId: CARD }), 18000);
});

test("맡긴 카드는 다시 열어 제출한 뒤 닫히거나 만료돼도 조합의 18,000원이 아니라 서버가 확정한 19,400원을 보인다", () => {
  for (const stage of ["CHOSEN", "CLOSED", "EXPIRED"]) {
    const choice = gift({
      stage,
      committed: true,
      cardId: CARD,
      orderTotalKrw: 19400,
      chargeKrw: 19400,
    });
    assert.equal(shownTotal(choice, pickOf(choice, {})), 19400, stage);
  }
});

test("조합을 읽지 않은 옛 카드도 맡긴 뒤 닫히면 확정한 합계를 보인다", () => {
  const choice = gift({
    stage: "CLOSED",
    committed: true,
    cardId: CARD,
    orderTotalKrw: 18900,
    chargeKrw: 18900,
    conditions: { ...conditions, combinations: undefined },
  });
  assert.equal(shownTotal(choice, pickOf(choice, {})), 18900);
});

test("맡기지 않고 닫힌 카드는 카드 할인을 빼지 않은 기준 합계를 확정한 금액처럼 보이지 않는다", () => {
  const choice = gift({ stage: "CLOSED", cardId: CARD });
  assert.equal(shownTotal(choice, pickOf(choice, {})), 18000);
  assert.equal(shownTotal(choice, { pointsKrw: 0, cardId: CARD2 }), undefined);
});

/** 가상카드는 포인트 3,200원만 함께 쓸 수 없다고 읽었고 다른 금액은 읽지 않았다. 다른카드는 3,200원을 쓸 수 있다 */
const partial = (
  extra: Record<string, unknown>[] = [],
  terms: Record<string, unknown> = {},
) =>
  gift({
    cardId: CARD,
    conditions: {
      ...conditions,
      balanceKrw: 3200,
      usableKrw: 3200,
      ...terms,
      combinations: [
        ...extra,
        { pointsKrw: 0, ...FAMILY },
        { cardId: CARD, pointsKrw: 3200, unavailableReason: WHY },
        {
          cardId: CARD2,
          pointsKrw: 3200,
          discountKrw: 0,
          orderTotalKrw: 20000,
        },
      ],
    },
  });

test("고른 포인트 금액만 함께 쓸 수 없다고 읽었으면 그 까닭과 포인트를 줄이거나 카드를 바꾼 가능한 조합을 보인다", () => {
  const choice = partial();
  const pick = pickOf(choice, { pointsKrw: 3200 });
  assert.deepEqual(pick, { pointsKrw: 3200, cardId: CARD });
  assert.equal(conflictReason(choice, pick), WHY);
  assert.deepEqual(otherCombinations(choice, pick), [
    {
      label: "가상카드 •••• 1234",
      pointsKrw: 0,
      orderTotalKrw: 18000,
      chargeKrw: 18000,
    },
    {
      label: "다른카드 •••• 5678",
      pointsKrw: 3200,
      orderTotalKrw: 20000,
      chargeKrw: 16800,
    },
  ]);
});

test("기억한 포인트가 그 금액만 함께 쓸 수 없어 0원으로 비워졌어도 어느 금액이 왜 안 되는지와 포인트를 쓸 수 있는 조합을 보인다", () => {
  const choice = partial([], { refusedPointsKrw: 3200 });
  const pick = pickOf(choice, {});
  assert.deepEqual(pick, { pointsKrw: 0, cardId: CARD });
  assert.equal(conflictReason(choice, pick), `포인트 3,200원: ${WHY}`);
  assert.deepEqual(
    otherCombinations(choice, pick).map((row) => [row.label, row.pointsKrw]),
    [["다른카드 •••• 5678", 3200]],
  );
});

test("서버가 기억한 포인트를 비웠으면 같은 카드로 다른 금액을 쓸 수 있어도 까닭과 그 금액을 함께 보인다", () => {
  const choice = partial(
    [
      {
        cardId: CARD,
        pointsKrw: 3000,
        discountKrw: 2000,
        orderTotalKrw: 18000,
      },
    ],
    { refusedPointsKrw: 3200 },
  );
  const pick = pickOf(choice, {});
  assert.equal(conflictReason(choice, pick), `포인트 3,200원: ${WHY}`);
  assert.deepEqual(
    otherCombinations(choice, pick).map((row) => [
      row.label,
      row.pointsKrw,
      row.chargeKrw,
    ]),
    [
      ["가상카드 •••• 1234", 3000, 15000],
      ["다른카드 •••• 5678", 3200, 16800],
    ],
  );
});

test("카드로는 포인트를 전혀 쓸 수 없고 카드 없이 전액만 되면 까닭과 함께 카드 이름 없는 조합 한 줄을 보인다", () => {
  const choice = gift({
    cardId: CARD,
    conditions: {
      ...conditions,
      balanceKrw: 30000,
      usableKrw: 30000,
      refusedPointsKrw: 3200,
      combinations: [
        { pointsKrw: 0, ...FAMILY },
        { cardId: CARD, unavailableReason: WHY },
        { pointsKrw: 20000, discountKrw: 0, orderTotalKrw: 20000 },
      ],
    },
  });
  const pick = pickOf(choice, {});
  assert.equal(conflictReason(choice, pick), `포인트 3,200원: ${WHY}`);
  assert.deepEqual(otherCombinations(choice, pick), [
    {
      label: "카드 없이",
      pointsKrw: 20000,
      orderTotalKrw: 20000,
      chargeKrw: 0,
    },
  ]);
});

test("서버가 비운 포인트가 없으면 포인트를 쓰지 않는 카드에 안 되는 까닭을 먼저 보이지 않는다", () => {
  const choice = partial();
  assert.equal(conflictReason(choice, pickOf(choice, {})), null);
});

test("읽은 합계보다 큰 포인트는 읽지 않았다고 하지 않고 쓸 수 있는 한도를 알리며 합계 읽기를 두지 않는다", () => {
  const over = (row: Record<string, unknown>) =>
    gift({
      conditions: {
        ...conditions,
        balanceKrw: 30000,
        usableKrw: 30000,
        combinations: [{ discountKrw: 2000, orderTotalKrw: 18000, ...row }],
      },
    });
  const pick = { pointsKrw: 19000, cardId: CARD };
  const byCard = over({ cardId: CARD });
  assert.equal(
    commitBlocked(byCard, pick),
    "이 카드로는 포인트를 18,000원보다 적게 쓸 수 있어요.",
  );
  assert.equal(unread(byCard, pick), false);
  assert.equal(unread(byCard, { pointsKrw: 18000, cardId: CARD }), false);
  assert.equal(commitBlocked(byCard, { pointsKrw: 17999, cardId: CARD }), null);
  // 어느 카드로나 같은 합계면 카드 없이 전액까지 낼 수 있다.
  assert.equal(
    commitBlocked(over({}), pick),
    "포인트는 18,000원까지 쓸 수 있어요.",
  );
  assert.equal(
    commitBlocked(over({}), { pointsKrw: 18000, cardId: CARD }),
    null,
  );
  // 포인트를 쓰지 않은 합계만 읽었으면 전처럼 합계를 읽게 한다.
  assert.equal(unread(over({ cardId: CARD, pointsKrw: 0 }), pick), true);
});

test("카드의 줄만 읽었으면 포인트 전액은 카드 없는 다른 조합이라 합계 읽기를 두고, 카드 없는 줄을 읽은 뒤에만 한도나 결제를 정한다", () => {
  const whole = { pointsKrw: 20000, cardId: CARD };
  const reads = (...combinations: Record<string, unknown>[]) =>
    gift({
      conditions: {
        ...conditions,
        balanceKrw: 30000,
        usableKrw: 30000,
        combinations,
      },
    });
  for (const orderTotalKrw of [18000, 20000]) {
    const choice = reads({
      cardId: CARD,
      discountKrw: 20000 - orderTotalKrw,
      orderTotalKrw,
    });
    assert.equal(unread(choice, whole), true);
    assert.match(
      commitBlocked(choice, whole) ?? "",
      /합계를 아직 읽지 않았어요/,
    );
  }
  const card = { cardId: CARD, discountKrw: 2000, orderTotalKrw: 18000 };
  const paid = reads(card, {
    pointsKrw: 20000,
    discountKrw: 0,
    orderTotalKrw: 20000,
  });
  assert.equal(unread(paid, whole), false);
  assert.equal(commitBlocked(paid, whole), null);
  const refused = reads(card, { pointsKrw: 20000, unavailableReason: WHY });
  assert.equal(unread(refused, whole), false);
  assert.equal(commitBlocked(refused, whole), WHY);
  assert.equal(conflictReason(refused, whole), WHY);
});

test("카드를 받지 않는 주문에서 포인트 전액의 합계를 아직 읽지 않았으면 그만두라고 하지 않고 전액을 골라 합계를 읽으라고 안내한다", () => {
  const cardless = (
    whole: Record<string, unknown>[],
    terms: Record<string, unknown> = {},
  ) =>
    gift({
      conditions: {
        ...conditions,
        cardsSupported: false,
        cards: [],
        balanceKrw: 30000,
        usableKrw: 30000,
        ...terms,
        combinations: [
          { pointsKrw: 0, discountKrw: 0, orderTotalKrw: 20000 },
          ...whole,
        ],
      },
    });
  const none = { pointsKrw: 0, cardId: null };
  const all = { pointsKrw: 20000, cardId: null };
  const stop =
    "카드를 고를 수 없어 진행할 수 없어요. 그만두고 다른 후보를 찾아 주세요.";
  const notRead = cardless([]);
  assert.equal(
    commitBlocked(notRead, none),
    "카드를 고를 수 없어요. 포인트 전액을 고른 뒤 합계를 읽으면 진행할 수 있어요.",
  );
  assert.equal(unread(notRead, all), true);
  assert.match(commitBlocked(notRead, all) ?? "", /합계를 아직 읽지 않았어요/);
  const read = cardless([
    { pointsKrw: 20000, discountKrw: 0, orderTotalKrw: 20000 },
  ]);
  assert.equal(
    commitBlocked(read, none),
    "카드를 고를 수 없어요. 포인트를 전액 쓰면 진행할 수 있어요.",
  );
  assert.equal(commitBlocked(read, all), null);
  // 전액이 안 된다고 읽었거나 잔액이 모자라면 진행할 길이 없다.
  assert.equal(
    commitBlocked(
      cardless([{ pointsKrw: 20000, unavailableReason: WHY }]),
      none,
    ),
    stop,
  );
  assert.equal(
    commitBlocked(cardless([], { balanceKrw: 3000, usableKrw: 3000 }), none),
    stop,
  );
});

test("카드를 받지 않는 주문의 전액이 예산을 넘으면 합계를 읽기 전에도 읽은 뒤에도 진행할 수 있다고 하지 않고 예산을 넘는다고 알린다", () => {
  const rows = [{ pointsKrw: 0, discountKrw: 0, orderTotalKrw: 20000 }];
  const paid = { pointsKrw: 20000, discountKrw: 0, orderTotalKrw: 20000 };
  for (const combinations of [rows, [...rows, paid]]) {
    const order = (budgetKrw: number) =>
      gift({
        budgetKrw,
        conditions: {
          ...conditions,
          cardsSupported: false,
          cards: [],
          balanceKrw: 30000,
          usableKrw: 30000,
          combinations,
        },
      });
    for (const pointsKrw of [0, 20000])
      assert.equal(
        commitBlocked(order(19000), { pointsKrw, cardId: null }),
        "예산 19,000원을 넘어 고를 수 없어요.",
      );
    assert.match(
      commitBlocked(order(20000), { pointsKrw: 0, cardId: null }) ?? "",
      /진행할 수 있어요/,
    );
  }
});

test("보유 포인트가 주문 합계보다 많아도 다른 카드로 쓸 수 있는 가장 많은 포인트의 조합을 보인다", () => {
  const choice = gift({
    cardId: CARD,
    conditions: {
      ...conditions,
      balanceKrw: 30000,
      usableKrw: 30000,
      combinations: [
        {
          cardId: CARD,
          pointsKrw: 0,
          discountKrw: 0,
          orderTotalKrw: 20000,
        },
        { cardId: CARD, unavailableReason: WHY },
        { cardId: CARD2, discountKrw: 0, orderTotalKrw: 20000 },
      ],
    },
  });
  assert.deepEqual(
    otherCombinations(choice, { pointsKrw: 0, cardId: CARD }).map((row) => [
      row.label,
      row.pointsKrw,
      row.chargeKrw,
    ]),
    [["다른카드 •••• 5678", 19999, 1]],
  );
});

test("포인트를 쓰면 쿠폰이 빠져 카드의 합계가 기준 합계보다 커지면 기준 합계만큼의 포인트를 그 카드의 줄로 셈하고 가능한 조합으로도 보인다", () => {
  const choice = gift({
    cardId: CARD,
    orderTotalKrw: 18000,
    conditions: {
      ...conditions,
      balanceKrw: 30000,
      usableKrw: 30000,
      combinations: [
        { pointsKrw: 0, discountKrw: 2000, orderTotalKrw: 18000 },
        { unavailableReason: WHY },
        { cardId: CARD2, discountKrw: 0, orderTotalKrw: 20000 },
      ],
    },
  });
  const other = { pointsKrw: 18000, cardId: CARD2 };
  assert.equal(chargeOf(choice, other), 2000);
  assert.equal(commitBlocked(choice, other), null);
  // 읽은 카드의 줄이 없는 카드는 카드 없는 줄의 까닭을 보인다.
  assert.equal(commitBlocked(choice, { ...other, cardId: CARD }), WHY);
  assert.deepEqual(
    otherCombinations(choice, { pointsKrw: 0, cardId: CARD }).map((row) => [
      row.label,
      row.pointsKrw,
      row.chargeKrw,
    ]),
    [["다른카드 •••• 5678", 18000, 2000]],
  );
});

test("함께 쓸 수 있거나 아직 읽지 않은 포인트에는 안 되는 까닭을 보이지 않는다", () => {
  const choice = partial();
  for (const pick of [
    { pointsKrw: 3200, cardId: CARD2 },
    { pointsKrw: 1000, cardId: CARD },
  ]) {
    assert.equal(conflictReason(choice, pick), null);
    assert.deepEqual(otherCombinations(choice, pick), []);
  }
});

test("모양이 틀렸거나 목록에 없는 카드의 조합은 다른 조합으로 바꾸지 않고 버린다", () => {
  const read = { discountKrw: 0, orderTotalKrw: 20000 };
  const choice = gift({
    conditions: {
      ...conditions,
      combinations: [
        { cardId: CONSENT, pointsKrw: 0, ...read },
        { pointsKrw: -1, ...read },
        { pointsKrw: 0, discountKrw: 0 },
        { pointsKrw: 0, ...read, unavailableReason: "까닭" },
        { cardId: CARD, pointsKrw: 0, ...read },
      ],
    },
  });
  assert.deepEqual(choice.conditions?.combinations, [
    { cardId: CARD, pointsKrw: 0, ...read },
  ]);
});
