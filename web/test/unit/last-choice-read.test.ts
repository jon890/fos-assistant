import assert from "node:assert/strict";
import test from "node:test";
import { commitBlocked, safeLastChoice } from "../../src/lib/last-choice.ts";

const CARD = "1a2b3c4d-0000-4000-8000-000000000009";

const option = {
  id: "o1",
  group: "색상",
  label: "흰색",
  soldOut: false,
  extraKrw: 0,
};
const candidate = {
  id: "c1",
  title: "합성 머그컵",
  store: "가게A",
  url: "https://shop.example/a/1",
  priceKrw: 15900,
  shippingKrw: 3000,
  available: true,
  options: [option],
};
const conditions = {
  shippingKrw: 3000,
  discountKrw: 0,
  pointsSupported: true,
  cardsSupported: true,
  cards: [{ id: CARD, label: "합성카드 •••• 1234" }],
  ready: true,
};

const parsed = (overrides: Record<string, unknown> = {}) =>
  safeLastChoice({
    stage: "READY",
    revision: 3,
    expiresAt: "2099-01-01T00:00:00Z",
    intent: "BUY",
    candidates: [candidate],
    quantity: 1,
    candidateId: "c1",
    optionIds: ["o1"],
    loading: false,
    conditions,
    pointsKrw: 0,
    orderTotalKrw: 18900,
    chargeKrw: 18900,
    canPreview: true,
    canCommit: true,
    canConfirmPrice: false,
    canCancel: true,
    canRetry: false,
    ...overrides,
  });

test("바뀐 금액은 네 금액만 옮기고 하나라도 없거나 틀리면 카드를 버린다", () => {
  const change = {
    previousTotalKrw: 18900,
    previousChargeKrw: 16900,
    orderTotalKrw: 19900,
    chargeKrw: 17900,
  };
  assert.deepEqual(
    parsed({ stage: "PRICE", change: { ...change, memo: "x" } }).change,
    change,
  );
  assert.equal(parsed({ change: null }).change, undefined);
  for (const totalUnread of [true, false])
    assert.deepEqual(
      parsed({ change: { ...change, totalUnread } }).change,
      totalUnread ? { ...change, totalUnread } : change,
    );
  for (const key of Object.keys(change))
    for (const wrong of [undefined, -1, 0.5, "18900", 1_000_000_000])
      assert.throws(
        () => parsed({ change: { ...change, [key]: wrong } }),
        `${key} ${String(wrong)}`,
      );
});

test("달라진 회차는 두 글을 모두 읽고, 하나라도 빠지거나 모양이 틀리면 알림 없이 승인받지 않게 카드를 받지 않는다", () => {
  const changedShowtime = {
    picked: "합성 영화 · 극장 A, 화요일 14:30 2관",
    current: "합성 영화 · 극장 A, 화요일 16:00 2관",
  };
  assert.deepEqual(
    parsed({ changedShowtime: { ...changedShowtime, memo: "x" } })
      .changedShowtime,
    changedShowtime,
  );
  assert.equal(parsed({ changedShowtime: null }).changedShowtime, undefined);
  for (const key of Object.keys(changedShowtime))
    for (const wrong of [undefined, "", 1])
      assert.throws(() =>
        parsed({ changedShowtime: { ...changedShowtime, [key]: wrong } }),
      );
});

test("옵션의 추가 금액은 할인이면 음수도 읽고 배송비와 상품 값은 음수를 받지 않는다", () => {
  const read = (extraKrw: unknown) =>
    parsed({
      candidates: [{ ...candidate, options: [{ ...option, extraKrw }] }],
    }).candidates[0].options[0].extraKrw;
  assert.equal(read(-1000), -1000);
  assert.equal(read(null), undefined);
  assert.throws(() => read(-1_000_000_000));
  assert.throws(() =>
    parsed({ candidates: [{ ...candidate, shippingKrw: -1 }] }),
  );
  assert.throws(() => parsed({ candidates: [{ ...candidate, priceKrw: -1 }] }));
});

test("옵션은 백 개, 카드는 스무 장, 수량은 아흔아홉 개까지만 읽는다", () => {
  const options = (count: number) => [
    {
      ...candidate,
      options: Array.from({ length: count }, (_, i) => ({
        ...option,
        id: `o${i}`,
      })),
    },
  ];
  const cards = (count: number) => ({
    ...conditions,
    cards: Array.from({ length: count }, () => conditions.cards[0]),
  });
  assert.equal(
    parsed({ candidates: options(100) }).candidates[0].options.length,
    100,
  );
  assert.throws(() => parsed({ candidates: options(101) }));
  assert.equal(parsed({ conditions: cards(20) }).conditions?.cards.length, 20);
  assert.throws(() => parsed({ conditions: cards(21) }));
  assert.equal(parsed({ quantity: 99 }).quantity, 99);
  assert.throws(() => parsed({ quantity: 100 }));
});

test("다 읽었다는 조건에 배송비나 할인이 없으면 카드를 버리고, 다 읽지 못한 조건은 까닭과 함께 읽는다", () => {
  for (const key of ["shippingKrw", "discountKrw"])
    assert.throws(() => parsed({ conditions: { ...conditions, [key]: null } }));
  const choice = parsed({
    canCommit: false,
    conditions: {
      ...conditions,
      ready: false,
      shippingKrw: null,
      discountKrw: null,
      failureReason: "주문서를 열지 못했어요.",
    },
  });
  assert.equal(
    commitBlocked(choice, { pointsKrw: 0, cardId: CARD }),
    "주문서를 열지 못했어요.",
  );
});

test("주문서만 준비하는 카드의 단추를 서버가 껐어도 합계를 모르거나 예산 안이면 까닭을 지어내지 않는다", () => {
  const blocked = (overrides: Record<string, unknown>) =>
    commitBlocked(
      parsed({ intent: "PREPARE", canCommit: false, ...overrides }),
      { pointsKrw: 0, cardId: null },
    );
  assert.equal(blocked({ orderTotalKrw: null, budgetKrw: 20000 }), null);
  assert.equal(blocked({ budgetKrw: 20000 }), null);
  assert.equal(blocked({ stage: "CHOSEN", budgetKrw: 100 }), null);
  assert.equal(
    blocked({ budgetKrw: 18000 }),
    "예산 18,000원을 넘어 고를 수 없어요.",
  );
});
