import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import {
  candidateShipping,
  candidateTotal,
  commitBlocked,
  commitLabel,
  hasSelectableOptions,
  initialPick,
  liveStage,
  missingOptionText,
  needsOptionStep,
  personStage,
  orderShipping,
  cardWarning,
  partlyBuyable,
  partlyNote,
  partlyRead,
  changedTotals,
  changeWarning,
  shippingWarning,
  totalName,
  totalUnread,
  pointsLimit,
  prefilledOptions,
  safeCommitBody,
  safeConfirmBody,
  safeLastChoice,
  safePreviewBody,
  selectableOption,
  nameBesideShowtime,
  showtimeNames,
  showtimeText,
  showtimeTitle,
  type ChoiceCandidate,
  type LastChoice,
} from "../../src/lib/last-choice.ts";
import {
  candidateOffer,
  discountOf,
  overBudget,
} from "../../src/lib/choice-benefit.ts";
import { safeProductOffer } from "../../src/lib/product-offer.ts";
import { offerLive } from "../../src/lib/offer-state.ts";

const OFFER = "0f0e0d0c-0b0a-4908-8706-050403020100";
const CARD = "1a2b3c4d-0000-4000-8000-000000000009";
const CARD2 = "1a2b3c4d-0000-4000-8000-00000000000a";

function view(overrides: Record<string, unknown> = {}) {
  return {
    stage: "READY",
    revision: 3,
    expiresAt: "2099-01-01T00:00:00Z",
    intent: "BUY",
    candidates: [
      {
        id: "c1",
        title: "합성 머그컵",
        store: "가게A",
        url: "https://shop.example/a/1",
        priceKrw: 15900,
        shippingKrw: 3000,
        available: true,
        options: [
          {
            id: "o1",
            group: "색상",
            label: "흰색",
            soldOut: false,
            extraKrw: 0,
          },
          { id: "o2", group: "색상", label: "검정", soldOut: true },
        ],
      },
    ],
    quantity: 1,
    budgetKrw: 20000,
    candidateId: "c1",
    optionIds: ["o1"],
    loading: false,
    conditions: {
      shippingKrw: 3000,
      discountKrw: 0,
      destination: "집",
      pointsSupported: true,
      balanceKrw: 5000,
      usableKrw: 2000,
      cardsSupported: true,
      cards: [
        { id: CARD, label: "합성카드 •••• 1234" },
        { id: CARD2, label: "다른카드 •••• 5678" },
      ],
      ready: true,
    },
    pointsKrw: 0,
    orderTotalKrw: 18900,
    chargeKrw: 18900,
    canPreview: true,
    canCommit: true,
    canConfirmPrice: false,
    canCancel: true,
    canRetry: false,
    ...overrides,
  };
}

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

/** 옵션을 고르기 전 후보의 합계가 예산을 넘는가 */
const over = (choice: LastChoice, candidate: ChoiceCandidate) =>
  overBudget(
    choice,
    candidateOffer(choice, candidate, {
      optionIds: [],
      quantity: choice.quantity,
    }).totalKrw,
  );

const parsed = (overrides: Record<string, unknown> = {}) =>
  safeLastChoice(withCombinations(view(overrides)));

test("마지막 선택 카드는 계약 칸만 옮기고 모양이 틀리면 버린다", () => {
  const choice = parsed();
  assert.equal(choice.stage, "READY");
  assert.equal(choice.conditions?.cards.length, 2);
  assert.throws(() => parsed({ stage: "PAID" }));
  assert.throws(() => parsed({ intent: "ORDER" }));
  assert.throws(() => parsed({ revision: 0 }));
  assert.throws(() =>
    parsed({
      candidates: [{ ...view().candidates[0], url: "http://shop.example" }],
    }),
  );
  assert.throws(() =>
    parsed({
      conditions: {
        ...view().conditions,
        cards: [{ id: "not-a-uuid", label: "x" }],
      },
    }),
  );
});

test("추천은 올바른 후보와 옵션일 때만 읽고 이전 카드도 읽을 수 있다", () => {
  const recommendation = {
    candidateId: "c1",
    optionIds: ["o1"],
    reason: "가격과 품질을 비교해 추천",
  };
  assert.deepEqual(parsed({ recommendation }).recommendation, recommendation);
  assert.equal(parsed().recommendation, undefined);
  assert.equal(
    parsed({ recommendation: { ...recommendation, candidateId: "missing" } })
      .recommendation,
    undefined,
  );
  assert.equal(
    parsed({ recommendation: { ...recommendation, optionIds: ["missing"] } })
      .recommendation,
    undefined,
  );
});

test("비교 목록은 미확인 값과 숫자 형식이 틀린 칸을 비우고 정상적인 카드를 읽는다", () => {
  const choice = parsed({
    comparisons: [
      {
        title: "탄산수",
        store: "가게",
        configuration: "40병",
        unitCount: 40,
        unitLabel: "병",
        expectedTotalKrw: 20900,
        expectedRewardKrw: "모름",
        conditionalRewardKrw: 5375,
      },
    ],
  });
  assert.deepEqual(choice.comparisons, [
    {
      title: "탄산수",
      store: "가게",
      configuration: "40병",
      unitCount: 40,
      unitLabel: "병",
      expectedTotalKrw: 20900,
      conditionalRewardKrw: 5375,
    },
  ]);
  assert.equal(parsed().comparisons, undefined);
});

test("새 형식 카드는 제목만 든 원문과 마지막 선택으로 읽고 이전 판매처 카드는 그대로 읽는다", () => {
  const offer = safeProductOffer({
    offerId: OFFER,
    status: "OPEN",
    expiresAt: "2099-01-01T00:00:00Z",
    rootExecutionId: 7,
    snapshot: { title: "합성 머그컵" },
    choice: null,
    actionId: null,
    purchaseApproval: null,
    lastChoice: view({ stage: "CANDIDATES" }),
  });
  assert.equal(offer.snapshot.title, "합성 머그컵");
  assert.deepEqual(offer.snapshot.sellers, []);
  assert.equal(offer.lastChoice?.stage, "CANDIDATES");
  assert.equal(offer.purchaseApproval, null);
  // 마지막 선택이 없는 카드는 판매처 원문이 없으면 이전처럼 버린다
  assert.throws(() =>
    safeProductOffer({ ...offer, lastChoice: null, snapshot: { title: "x" } }),
  );
});

test("사람이 고르거나 확인할 단계만 확인할 일로 세고 시간이 지난 선택은 세지 않는다", () => {
  for (const stage of ["CANDIDATES", "OPTIONS", "READY", "PRICE"])
    assert.equal(personStage({ stage } as LastChoice), true, stage);
  for (const stage of ["READING", "CHOSEN", "DECLINED", "EXPIRED", "CLOSED"])
    assert.equal(personStage({ stage } as LastChoice), false, stage);
  assert.equal(liveStage({ stage: "EXPIRED" } as LastChoice), true);
  assert.equal(liveStage({ stage: "CHOSEN" } as LastChoice), false);
  assert.equal(
    offerLive({
      status: "CHOSEN",
      purchaseApproval: null,
      lastChoice: parsed({ stage: "PRICE" }),
    }),
    true,
  );
});

test("옵션 묶음에 값이 둘 이상일 때만 옵션 단계를 거치고 배송비를 더해 예산을 넘는 후보는 고를 수 없다", () => {
  const choice = parsed();
  const candidate = choice.candidates[0];
  assert.equal(needsOptionStep(candidate), true);
  assert.equal(
    needsOptionStep({ ...candidate, options: [candidate.options[0]] }),
    false,
  );
  assert.equal(over(choice, candidate), false);
  assert.equal(over(choice, { ...candidate, shippingKrw: 4200 }), true);
  assert.equal(over(parsed({ budgetKrw: null }), candidate), false);
});

test("옵션 추가 금액이 확인된 0원과 미확인 값을 구분한다", () => {
  const candidate = parsed().candidates[0];
  const unknown = { ...candidate.options[0], extraKrw: undefined };
  const known = { ...unknown, extraKrw: 0 };
  assert.equal(selectableOption(unknown), false);
  assert.equal(selectableOption(known), true);
  assert.equal(selectableOption({ ...known, soldOut: true }), false);
  assert.equal(
    hasSelectableOptions({ ...candidate, options: [unknown] }),
    false,
  );
  assert.equal(hasSelectableOptions({ ...candidate, options: [known] }), true);
  assert.equal(hasSelectableOptions({ ...candidate, options: [] }), true);
});

test("포인트 상한은 합계, 잔액, 허용액 가운데 가장 작은 값이고 잔액을 모르면 0원이다", () => {
  assert.equal(pointsLimit(parsed()), 2000);
  const known = view().conditions;
  assert.equal(
    pointsLimit(parsed({ conditions: { ...known, usableKrw: 99999 } })),
    5000,
  );
  assert.equal(
    pointsLimit(
      parsed({
        conditions: { ...known, balanceKrw: 99999, usableKrw: 99999 },
      }),
    ),
    18900,
  );
  assert.equal(
    pointsLimit(parsed({ conditions: { ...known, balanceKrw: null } })),
    0,
  );
});

test("포인트 2,000원을 쓰면 18,900원 중 16,900원 구매 진행이고 카드를 골라야 누를 수 있다", () => {
  const choice = parsed();
  assert.equal(
    commitLabel(choice, { pointsKrw: 2000, cardId: CARD }),
    "16,900원 구매 진행",
  );
  assert.equal(
    commitBlocked(choice, { pointsKrw: 2000, cardId: null }),
    "결제할 카드를 골라 주세요.",
  );
  assert.equal(commitBlocked(choice, { pointsKrw: 2000, cardId: CARD }), null);
  assert.match(
    commitBlocked(choice, { pointsKrw: 2001, cardId: CARD }) ?? "",
    /2,000원까지/,
  );
});

test("포인트로 전액을 내면 청구액은 0원이고 카드 없이 누를 수 있다", () => {
  const conditions = {
    ...view().conditions,
    balanceKrw: 50000,
    usableKrw: 50000,
  };
  const choice = parsed({ conditions });
  assert.equal(
    commitLabel(choice, { pointsKrw: 18900, cardId: null }),
    "포인트 18,900원으로 구매 진행",
  );
  assert.equal(commitBlocked(choice, { pointsKrw: 18900, cardId: null }), null);
});

test("준비만 맡겼으면 단추는 주문서 준비이고 포인트와 카드를 보지 않는다", () => {
  const choice = parsed({ intent: "PREPARE" });
  assert.equal(
    commitLabel(choice, { pointsKrw: 0, cardId: null }),
    "주문서 준비",
  );
  assert.equal(commitBlocked(choice, { pointsKrw: 0, cardId: null }), null);
});

test("서버가 단추를 끈 카드는 예산 초과와 읽지 못한 조건을 까닭으로 알린다", () => {
  assert.match(
    commitBlocked(parsed({ canCommit: false, orderTotalKrw: 21000 }), {
      pointsKrw: 0,
      cardId: CARD,
    }) ?? "",
    /예산 20,000원/,
  );
  assert.equal(
    commitBlocked(
      parsed({
        canCommit: false,
        conditions: { ...view().conditions, ready: false },
      }),
      { pointsKrw: 0, cardId: CARD },
    ),
    "결제 조건을 다 읽지 못했어요.",
  );
});

test("합계나 결제수단을 다 읽지 못해도 서버가 단추를 켰으면 읽은 금액으로 진행하고, 읽은 카드가 있을 때만 고르게 하며 포인트는 받지 않는다", () => {
  const partly = (conditions: Record<string, unknown>, rest = {}) =>
    parsed({
      orderTotalKrw: 17000,
      chargeKrw: 17000,
      conditions: {
        pointsSupported: false,
        cardsSupported: false,
        cards: [],
        ready: false,
        ...conditions,
      },
      ...rest,
    });
  const none = { pointsKrw: 0, cardId: null };
  const cardless = partly({});
  assert.equal(partlyBuyable(cardless), true);
  assert.equal(commitBlocked(cardless, none), null);
  assert.equal(commitLabel(cardless, none), "17,000원 구매 진행");
  const carded = partly({
    cardsSupported: true,
    cards: [{ id: CARD, label: "합성카드 •••• 1234" }],
    pointsSupported: true,
    balanceKrw: 5000,
    usableKrw: 5000,
  });
  assert.equal(commitBlocked(carded, none), "결제할 카드를 골라 주세요.");
  assert.equal(commitBlocked(carded, { pointsKrw: 0, cardId: CARD }), null);
  assert.equal(pointsLimit(carded), 0);
  const off = partly(
    { failureReason: "주문서를 열지 못했어요." },
    { canCommit: false, orderTotalKrw: undefined, chargeKrw: undefined },
  );
  assert.equal(partlyBuyable(off), false);
  assert.equal(commitBlocked(off, none), "주문서를 열지 못했어요.");
  assert.match(
    commitBlocked(
      partly({}, { canCommit: false, orderTotalKrw: 21000 }),
      none,
    ) ?? "",
    /예산 20,000원/,
  );
});

test("주문서까지만 맡긴 일은 합계를 읽지 못해도 서버가 단추를 켰으면 준비를 맡기고, 꺼졌으면 사용자가 할 일을 알린다", () => {
  const none = { pointsKrw: 0, cardId: null };
  const prepare = (rest = {}) =>
    parsed({
      intent: "PREPARE",
      orderTotalKrw: 17000,
      chargeKrw: 17000,
      conditions: {
        pointsSupported: false,
        cardsSupported: true,
        cards: [{ id: CARD, label: "합성카드 •••• 1234" }],
        ready: false,
        failureReason: "주문서를 열지 못했어요.",
      },
      ...rest,
    });
  const open = prepare();
  assert.equal(commitBlocked(open, none), null);
  assert.equal(partlyBuyable(open), false);
  assert.match(
    partlyNote(open) ?? "",
    /^주문서를 열지 못했어요\. .*주문서 준비를 맡길 수 있어요\. .*직접 주문/,
  );
  const off = prepare({
    canCommit: false,
    orderTotalKrw: undefined,
    chargeKrw: undefined,
  });
  assert.equal(partlyNote(off), null);
  assert.equal(
    commitBlocked(off, none),
    "주문서를 열지 못했어요. 결제 조건을 다시 읽거나 상품 화면에서 직접 주문해 주세요.",
  );
  assert.equal(partlyNote(parsed({ intent: "PREPARE" })), null);
});

test("다 읽지 못한 카드는 맡길 수 있는지와 상관없이 모르는 배송비와 결제수단, 예산을 넘을 수 있음을 알린다", () => {
  const read = (conditions: Record<string, unknown>, rest = {}) =>
    parsed({
      budgetKrw: undefined,
      conditions: {
        pointsSupported: false,
        cardsSupported: false,
        cards: [],
        ready: false,
        ...conditions,
      },
      ...rest,
    });
  const unknown =
    "배송비를 확인하지 못했어요. 바로 결제되면 이 금액보다 더 나올 수 있어요.";
  const card = "쇼핑몰에 기본으로 정해 둔 카드와 할부로 결제될 수 있어요.";
  const none = { pointsKrw: 0, cardId: null };
  for (const canCommit of [true, false]) {
    const choice = read({}, { canCommit });
    assert.equal(partlyRead(choice), true);
    assert.equal(shippingWarning(choice), unknown);
    assert.equal(cardWarning(choice, none), card);
  }
  assert.equal(
    shippingWarning(read({}, { budgetKrw: 20000 })),
    `${unknown} 배송비를 더하면 예산 20,000원을 넘을 수도 있어요.`,
  );
  const change = {
    previousTotalKrw: 17000,
    previousChargeKrw: 17000,
    orderTotalKrw: 18000,
    chargeKrw: 18000,
  };
  assert.equal(totalUnread(read({})), true);
  assert.equal(totalUnread(read({}, { change })), false);
  assert.equal(
    totalUnread(read({}, { change: { ...change, totalUnread: true } })),
    true,
  );
  const readTotal = read({}, { change });
  assert.equal(
    changedTotals(readTotal),
    "읽은 금액 17,000원 → 주문 합계 18,000원",
  );
  assert.equal(changeWarning(readTotal), null);
  const unreadTotal = { ...change, totalUnread: true };
  assert.equal(
    changedTotals(read({}, { change: unreadTotal })),
    "읽은 금액 17,000원 → 18,000원",
  );
  assert.equal(changeWarning(read({}, { change: unreadTotal })), unknown);
  // 조건을 다 읽고 승인했어도 서버가 알린 값을 따른다.
  assert.equal(
    changedTotals(parsed({ change })),
    "주문 합계 17,000원 → 18,000원",
  );
  assert.equal(changeWarning(parsed({ change })), null);
  const counted = parsed({ change: unreadTotal });
  assert.equal(totalUnread(counted), true);
  assert.equal(changedTotals(counted), "읽은 금액 17,000원 → 18,000원");
  assert.equal(
    changeWarning(counted),
    "주문 합계를 읽지 못해 확인한 금액으로 계산했어요. 바로 결제되면 이 금액보다 더 나올 수 있어요.",
  );
  // 답을 기다리거나 거절한 카드는 앞 금액을, 받은 뒤에는 바뀐 금액을 보인다.
  for (const stage of ["PRICE", "DECLINED"]) {
    assert.equal(totalName(read({}, { stage, change })), "읽은 금액");
    assert.equal(totalName(parsed({ stage, change })), "주문 합계");
    assert.equal(
      totalName(parsed({ stage, change: unreadTotal })),
      "읽은 금액",
    );
  }
  assert.equal(totalName(read({}, { stage: "CHOSEN", change })), "주문 합계");
  assert.equal(totalName(read({}, { stage: "CHOSEN" })), "읽은 금액");
  assert.equal(discountOf(read({}), none), undefined);
  assert.equal(discountOf(read({ discountKrw: 1000 }), none), 1000);
  const known = read({
    shippingKrw: 0,
    cardsSupported: true,
    cards: [{ id: CARD, label: "합성카드 •••• 1234" }],
  });
  assert.equal(shippingWarning(known), null);
  assert.equal(cardWarning(known, none), null);
  const whole = parsed();
  assert.equal(partlyRead(whole), false);
  assert.equal(shippingWarning(whole), null);
  assert.equal(cardWarning(whole, none), null);
  const prepare = read({}, { intent: "PREPARE" });
  assert.equal(shippingWarning(prepare), null);
  assert.equal(cardWarning(prepare, none), null);
  const noShipping = {
    ...read({}),
    candidates: read({}).candidates.map((row) => ({
      ...row,
      noShipping: true,
    })),
  };
  assert.equal(shippingWarning(noShipping), null);
});

test("합계를 읽고 등록 카드만 읽지 못했으면 카드 없이 진행하고, 정해 둔 카드로 결제될 수 있음을 알린다. 카드를 받지 않는 주문이면 알리지 않는다", () => {
  const none = { pointsKrw: 0, cardId: null };
  const without = (cardsSupported: boolean) =>
    parsed({ conditions: { ...view().conditions, cardsSupported, cards: [] } });
  const choice = without(true);
  assert.equal(partlyRead(choice), false);
  assert.equal(commitBlocked(choice, none), null);
  assert.equal(
    cardWarning(choice, none),
    "쇼핑몰에 기본으로 정해 둔 카드와 할부로 결제될 수 있어요.",
  );
  assert.equal(cardWarning(without(false), none), null);
});

test("확인한 카드가 하나뿐이면 그 카드를 미리 고르고 둘 이상이면 고르지 않는다", () => {
  assert.equal(initialPick(parsed()).cardId, null);
  const one = { ...view().conditions, cards: [view().conditions.cards[0]] };
  assert.equal(initialPick(parsed({ conditions: one })).cardId, CARD);
  assert.equal(initialPick(parsed({ cardId: CARD2 })).cardId, CARD2);
});

test("서버 라우트는 계약 칸만 옮기고 금액이나 틀린 값을 받지 않는다", () => {
  const body = {
    revision: 3,
    candidateId: "c1",
    optionIds: ["o1"],
    quantity: 2,
    pointsKrw: 2000,
    cardId: CARD,
  };
  assert.deepEqual(safePreviewBody({ ...body, chargeKrw: 1 }), body);
  assert.equal(safePreviewBody({ ...body, quantity: 100 }), null);
  assert.equal(safePreviewBody({ ...body, cardId: "x" }), null);
  assert.equal(safePreviewBody({ ...body, pointsKrw: -1 }), null);
  assert.deepEqual(safeCommitBody({ ...body, intent: "BUY" }), {
    ...body,
    intent: "BUY",
  });
  assert.equal(safeCommitBody(body), null);
  assert.equal(safeCommitBody({ ...body, intent: "PAY" }), null);
  assert.deepEqual(safeConfirmBody({ revision: 4, accept: false, x: 1 }), {
    revision: 4,
    accept: false,
  });
  assert.equal(safeConfirmBody({ revision: 4, accept: "yes" }), null);
});

test("후보 합계와 예산 판단은 요청한 수량을 곱한 뒤 배송비를 더한다", () => {
  const choice = parsed({ quantity: 2, budgetKrw: 30000 });
  const candidate = choice.candidates[0];
  assert.equal(candidateTotal(candidate, 2), 15900 * 2 + 3000);
  assert.equal(over(choice, candidate), true);
  assert.equal(
    over(parsed({ quantity: 1, budgetKrw: 30000 }), candidate),
    false,
  );
});

test("포인트로 전액을 내면 단추는 쓰는 포인트를 적는다", () => {
  const conditions = {
    ...view().conditions,
    balanceKrw: 50000,
    usableKrw: 50000,
  };
  assert.equal(
    commitLabel(parsed({ conditions }), { pointsKrw: 18900, cardId: null }),
    "포인트 18,900원으로 구매 진행",
  );
});

test("카드를 고를 수 없는 사이트에서 포인트 일부만 쓰면 전액을 쓰면 진행할 수 있다고 알린다", () => {
  const conditions = {
    ...view().conditions,
    balanceKrw: 50000,
    usableKrw: 50000,
    cardsSupported: false,
    cards: [],
  };
  const choice = parsed({ conditions });
  assert.equal(
    commitBlocked(choice, { pointsKrw: 2000, cardId: null }),
    "카드를 고를 수 없어요. 포인트를 전액 쓰면 진행할 수 있어요.",
  );
  assert.equal(commitBlocked(choice, { pointsKrw: 18900, cardId: null }), null);
});

test("보여 주기만 하는 칸은 모양이 틀리면 그 칸만 버리고 카드는 남기며 후보는 서버 한도인 스무 개까지 받는다", () => {
  const candidate = {
    ...view().candidates[0],
    arrival: "내일\u0007도착",
    lastPaidAt: "x".repeat(41),
    compareUrl: "http://not-https.example",
  };
  const choice = parsed({
    candidates: [candidate],
    conditions: { ...view().conditions, destination: "집\n" },
  });
  assert.equal(choice.candidates[0].arrival, undefined);
  assert.equal(choice.candidates[0].lastPaidAt, "x".repeat(41));
  assert.equal(choice.candidates[0].compareUrl, undefined);
  assert.equal(choice.conditions?.destination, undefined);
  const many = Array.from({ length: 20 }, (_, i) => ({
    ...view().candidates[0],
    id: `c${i}`,
  }));
  assert.equal(parsed({ candidates: many }).candidates.length, 20);
  assert.throws(() =>
    parsed({ candidates: [...many, { ...many[0], id: "c20" }] }),
  );
});

/** 좌석이 여럿이고 관람권은 하나뿐인 영화 회차다 */
const seats = (soldOut: Partial<Record<string, boolean>> = {}) =>
  parsed({
    candidates: [
      {
        ...view().candidates[0],
        options: [
          { id: "g7", group: "좌석", label: "G7" },
          { id: "g8", group: "좌석", label: "G8" },
          { id: "adult", group: "관람권", label: "성인" },
        ].map((option) => ({
          ...option,
          extraKrw: 0,
          soldOut: soldOut[option.id] ?? false,
        })),
      },
    ],
    optionIds: [],
  }).candidates[0];
const recommend = (optionIds: string[], candidateId = "c1") => ({
  candidateId,
  optionIds,
  reason: "가운데 자리예요",
});

test("추천한 후보는 추천한 옵션을 미리 고르고 값이 하나뿐인 옵션은 추천이 없어도 고른다", () => {
  const candidate = seats();
  assert.deepEqual(prefilledOptions(candidate, recommend(["g8", "adult"])), {
    좌석: "g8",
    관람권: "adult",
  });
  assert.deepEqual(prefilledOptions(candidate, undefined), {
    관람권: "adult",
  });
  // 다른 후보의 추천은 이 후보의 옵션을 고르지 않는다.
  assert.deepEqual(prefilledOptions(candidate, recommend(["g8"], "c2")), {
    관람권: "adult",
  });
});

test("추천한 구성이 품절이거나 옵션 값과 맞지 않으면 추천한 옵션을 하나도 고르지 않는다", () => {
  const onlyTicket = { 관람권: "adult" };
  assert.deepEqual(
    prefilledOptions(seats({ g8: true }), recommend(["g8", "adult"])),
    onlyTicket,
  );
  assert.deepEqual(
    prefilledOptions(seats(), recommend(["없는 좌석", "adult"])),
    onlyTicket,
  );
  // 한 묶음에서 둘을 추천하면 어느 쪽인지 알 수 없다.
  assert.deepEqual(
    prefilledOptions(seats(), recommend(["g7", "g8", "adult"])),
    onlyTicket,
  );
  // 하나뿐인 값도 품절이면 고르지 않고, 그 값이 든 추천의 좌석도 고르지 않는다.
  assert.deepEqual(
    prefilledOptions(seats({ adult: true }), recommend(["g8", "adult"])),
    {},
  );
});

test("아직 고르지 않은 옵션 묶음의 이름을 알맞은 조사로 알리고 모두 골랐으면 알리지 않는다", () => {
  const candidate = seats();
  assert.equal(
    missingOptionText(candidate, { 관람권: "adult" }),
    "좌석을 골라 주세요",
  );
  assert.equal(missingOptionText(candidate, {}), "좌석, 관람권을 골라 주세요");
  assert.equal(
    missingOptionText(candidate, { 좌석: "g7", 관람권: "adult" }),
    null,
  );
  const sizes = {
    ...candidate,
    options: candidate.options.map((option) => ({ ...option, group: "크기" })),
  };
  assert.equal(missingOptionText(sizes, {}), "크기를 골라 주세요");
});

test("후보 카드의 배송비는 배송 없음이면 없고, 0원이면 무료배송, 모르면 아직 모른다고 알린다", () => {
  const fee = (shipping: Record<string, unknown>) => {
    const { shippingKrw: _, ...row } = view().candidates[0];
    return candidateShipping(
      parsed({ candidates: [{ ...row, ...shipping }] }).candidates[0],
    );
  };
  assert.equal(fee({ noShipping: true }), null);
  assert.equal(fee({ noShipping: true, shippingKrw: 0 }), null);
  assert.equal(fee({ shippingKrw: 0 }), "무료배송");
  assert.equal(fee({}), "배송비는 아직 몰라요. 고르면 주문서에서 확인해요.");
  assert.equal(fee({ shippingKrw: 3000 }), "배송비 3,000원 포함");
});

test("마지막 확인 카드의 배송비는 배송 없음이면 없고, 0원이면 무료, 모르면 줄을 두지 않으며, 주문서에 붙은 배송비는 숨기지 않는다", () => {
  const fee = (noShipping: boolean, shippingKrw: number | null) =>
    orderShipping(
      parsed({
        candidates: [{ ...view().candidates[0], shippingKrw: 0, noShipping }],
        conditions: { ...view().conditions, ready: false, shippingKrw },
      }),
    );
  assert.equal(fee(true, 0), null);
  assert.equal(fee(false, 0), "무료");
  assert.equal(fee(false, null), null);
  assert.equal(fee(false, 3000), "3,000원");
  assert.equal(fee(true, 3000), "3,000원");
});

const showtime = (overrides: Record<string, unknown> = {}) => ({
  id: "t1",
  title: "합성 영화 09:20",
  store: "극장 A",
  url: "https://shop.example/t/1",
  noShipping: true,
  available: true,
  options: [],
  slotGroup: "극장 A, 화요일",
  slotLabel: "09:20",
  ...overrides,
});

test("금액을 모르는 회차는 합계와 예산에서 빠진다", () => {
  const priced = view().candidates[0];
  const card = safeLastChoice(
    view({
      stage: "CANDIDATES",
      budgetKrw: 1,
      candidates: [
        showtime(),
        priced,
        showtime({ id: "t2", slotGroup: "극장 B, 화요일" }),
        showtime({ id: "t3", slotLabel: "11:50" }),
      ],
      candidateId: undefined,
      optionIds: [],
      conditions: undefined,
      canCommit: false,
    }),
  );
  const [first] = card.candidates;
  assert.equal("priceKrw" in first, false);
  assert.equal(candidateTotal(first, 2), undefined);
  const { totalKrw } = candidateOffer(card, first, {
    optionIds: [],
    quantity: 2,
  });
  assert.equal(totalKrw, undefined);
  assert.equal(overBudget(card, totalKrw), false);
});

test("한 묶음에 영화가 둘 이상일 때만 이름을 주고, 이름에 적힌 시각은 다른 영화로 보지 않는다", () => {
  const names = (...rows: Record<string, unknown>[]) => [
    ...showtimeNames(
      rows.map((row, index) => ({
        ...(showtime({ id: `t${index}`, ...row }) as ChoiceCandidate),
      })),
    ).values(),
  ];
  assert.deepEqual(
    names({}, { title: "합성 영화 (11:50)", slotLabel: "11:50" }),
    [],
  );
  assert.deepEqual(
    names(
      { slotLabel: "09:20 1관" },
      { title: "합성 영화 2관 09:20", slotLabel: "09:20 2관" },
    ),
    [],
  );
  assert.deepEqual(
    names({}, { title: "다른 영화 11:50", slotLabel: "11:50" }),
    ["합성 영화", "다른 영화"],
  );
  // 이름이 회차 글뿐이면 시각이 달라도 다른 영화로 세지 않는다
  assert.deepEqual(
    names(
      { title: "극장 A 화요일 14:30 2관", slotLabel: "14:30 2관" },
      { title: "극장 A 화요일 16:00 2관", slotLabel: "16:00 2관" },
      { title: "18:00", slotLabel: "18:00" },
    ),
    [],
  );
  // 상영관을 읽지 못해 단추 글에 영화 이름을 넣은 회차다. 이름을 두 번 보이지 않는다
  assert.deepEqual(
    names(
      { title: "합성 영화", slotLabel: "14:30 합성 영화" },
      { title: "다른 작품", slotLabel: "14:30 다른 작품" },
      { title: "셋째 작품", slotLabel: "16:00" },
    ),
    ["셋째 작품"],
  );
});

test("금액이 없는 쇼핑 후보와 묶음이나 시각이 없는 회차는 받지 않고, 0원은 모르는 금액으로 바꾸지 않는다", () => {
  const read = (candidate: unknown) =>
    safeLastChoice(
      view({
        stage: "CANDIDATES",
        candidates: [candidate],
        candidateId: undefined,
        optionIds: [],
        conditions: undefined,
        canCommit: false,
      }),
    );
  for (const wrong of [
    { noShipping: undefined },
    { slotGroup: undefined },
    { slotLabel: "" },
    { options: view().candidates[0].options },
    { priceKrw: -1 },
  ])
    assert.throws(() => read(showtime(wrong)));
  const priced = read(showtime({ priceKrw: 0 })).candidates[0];
  assert.equal(priced.priceKrw, 0);
  assert.equal(showtimeText(priced), "극장 A, 화요일 09:20");
  const bare = read(showtime({ priceKrw: 9000, slotGroup: undefined }))
    .candidates[0];
  assert.equal(showtimeText(bare), undefined);
  assert.equal(nameBesideShowtime(bare), "합성 영화 09:20");
});

test("회차 줄에 있는 말을 후보 이름에서 빼고, 고르기 전 카드 제목은 공통인 이름이나 물음이다", () => {
  const row = (overrides: Record<string, unknown> = {}) =>
    showtime(overrides) as unknown as ChoiceCandidate;
  assert.equal(nameBesideShowtime(row()), "합성 영화");
  assert.equal(
    nameBesideShowtime(row({ title: "합성 영화 (극장 A 화요일 09:20)" })),
    "합성 영화",
  );
  // 날짜와 같은 낱말이 영화 이름에 있으면 지우지 않는다
  assert.equal(
    nameBesideShowtime(row({ title: "화요일 밤 09:20" })),
    "화요일 밤",
  );
  assert.equal(nameBesideShowtime(row({ title: "09:20" })), "09:20");
  const later = { title: "합성 영화 11:50", slotLabel: "11:50" };
  assert.equal(showtimeTitle([row(), row(later)]), "합성 영화");
  assert.equal(
    showtimeTitle([row(), row({ ...later, title: "다른 영화 11:50" })]),
    "어느 회차로 볼까요?",
  );
  assert.equal(showtimeTitle([row({ priceKrw: 9000 })]), undefined);
});

test("금액을 모두 읽은 카드도 회차가 여럿이면 고르기 전 제목에 첫 회차를 쓰지 않고, 상품 카드와 회차가 하나인 카드는 그대로다", () => {
  const row = (overrides: Record<string, unknown> = {}) =>
    showtime({ priceKrw: 9000, ...overrides }) as unknown as ChoiceCandidate;
  const later = { id: "later", title: "합성 영화 11:50", slotLabel: "11:50" };
  assert.equal(showtimeTitle([row(), row(later)]), "합성 영화");
  assert.equal(
    showtimeTitle([row(), row({ ...later, title: "다른 영화 11:50" })]),
    "어느 회차로 볼까요?",
  );
  // 같은 회차의 자리만 다르면 회차를 묻지 않는다
  assert.equal(
    showtimeTitle([row(), row({ id: "seat", title: "합성 영화 09:20 뒷줄" })]),
    undefined,
  );
  const goods = { slotGroup: undefined, slotLabel: undefined };
  assert.equal(
    showtimeTitle([row(goods), row({ ...later, ...goods })]),
    undefined,
  );
});

const showtimeTable = JSON.parse(
  readFileSync(
    new URL("../../../test/fixtures/showtime-names.json", import.meta.url),
    "utf8",
  ),
) as {
  cases: {
    name: string;
    title: string;
    slotGroup: string;
    slotLabel: string;
    shown: string;
  }[];
  pairs: {
    name: string;
    slotLabel: string;
    titles: string[];
    distinct: boolean;
    buttons: (string | null)[];
  }[];
};

for (const { name, shown, ...row } of showtimeTable.cases)
  test(`회차 줄과 함께 보일 영화 이름은 서버와 같은 표를 따른다: ${name}`, () => {
    assert.equal(
      nameBesideShowtime(showtime(row) as unknown as ChoiceCandidate),
      shown,
    );
  });

for (const {
  name,
  slotLabel,
  titles,
  distinct,
  buttons,
} of showtimeTable.pairs)
  test(`단추 글이 같은 두 회차가 이름으로 구별되는지는 서버와 같은 표를 따른다: ${name}`, () => {
    const names = showtimeNames(
      titles.map(
        (title, index) =>
          showtime({
            id: `t${index}`,
            title,
            slotLabel,
          }) as unknown as ChoiceCandidate,
      ),
    );
    const shown = titles.map((_, index) => names.get(`t${index}`) ?? null);
    assert.deepEqual(shown, buttons);
    assert.equal(shown[0] !== shown[1], distinct);
  });
