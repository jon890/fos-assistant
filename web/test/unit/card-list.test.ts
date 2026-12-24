import assert from "node:assert/strict";
import test from "node:test";
import {
  afterRead,
  awaitRead,
  cardList,
  joinCardLists,
  looseInOrder,
  NO_READS,
  placeCards,
  readFor,
  updateRead,
  type CardReads,
} from "../../src/lib/card-list.ts";

type Card = { id: string; answer: number | null; open: boolean };

const UNDER: Card = { id: "under", answer: 3, open: false };
const HIDDEN: Card = { id: "hidden", answer: 9, open: true };
const HIDDEN_DONE: Card = { id: "hidden-done", answer: 9, open: false };
const NO_ANSWER: Card = { id: "no-answer", answer: null, open: true };
const CARDS = [UNDER, HIDDEN, HIDDEN_DONE, NO_ANSWER];
const SHOWN = new Set([3, 4]);
const ids = (cards: readonly Card[]) => cards.map((card) => card.id);
const placing = {
  answerOf: (card: Card) => card.answer,
  looseWhen: (card: Card) => card.open,
  needs: (card: Card) => card.open,
  versionOf: (card: Card, answer: number | null) => `${card.id}@${answer}`,
};

/** 원하는 때에 답하는 읽기다. */
function pending<T>() {
  let answer!: (value: T) => void;
  const promise = new Promise<T>((resolve) => (answer = resolve));
  return { promise, answer };
}

test("다시 읽은 뒤에 늦게 온 앞 응답은 버리고 새 응답만 남긴다", async () => {
  let reads: CardReads<string[]> = NO_READS;
  const receive = (result: { ok: true; data: string[] }) => {
    reads = afterRead(reads, "a", result);
  };
  const first = pending<{ ok: true; data: string[] }>();
  const second = pending<{ ok: true; data: string[] }>();
  const dropFirst = awaitRead(first.promise, receive);
  dropFirst();
  awaitRead(second.promise, receive);
  second.answer({ ok: true, data: ["새 카드"] });
  await second.promise;
  first.answer({ ok: true, data: ["옛 카드"] });
  await first.promise;
  await Promise.resolve();
  assert.deepEqual(readFor(reads, "a").data, ["새 카드"]);
});

test("대화를 옮기면 앞 대화에서 읽은 카드를 그리지 않고, 새 대화의 답을 받아야 읽었다고 한다", () => {
  const first = afterRead<string[]>(NO_READS, "a", { ok: true, data: ["a1"] });
  assert.deepEqual(readFor(first, "a"), {
    data: ["a1"],
    ready: true,
    answered: true,
  });
  const none = { data: null, ready: false, answered: false };
  assert.deepEqual(readFor(first, "b"), none);
  assert.deepEqual(readFor(first, null), none);
  assert.deepEqual(readFor(NO_READS, null), none);
  const moved = afterRead(first, "b", { ok: true, data: ["b1"] });
  assert.deepEqual(readFor(moved, "b").data, ["b1"]);
  assert.equal(readFor(moved, "a").data, null);
});

test("다시 읽기에 실패하면 떠 있던 카드를 남기고, 첫 읽기가 실패하면 답만 받은 것으로 본다", () => {
  const read = afterRead<string[]>(NO_READS, "a", { ok: true, data: ["a1"] });
  assert.deepEqual(readFor(afterRead(read, "a", { ok: false }), "a"), {
    data: ["a1"],
    ready: true,
    answered: true,
  });
  assert.deepEqual(readFor(afterRead(read, "b", { ok: false }), "b"), {
    data: null,
    ready: false,
    answered: true,
  });
});

test("단추의 응답은 그 대화의 목록에만 반영하고 다른 대화의 목록은 그대로 둔다", () => {
  const read = afterRead<string[]>(NO_READS, "a", { ok: true, data: ["a1"] });
  const change = (rows: string[]) => rows.map((row) => `${row}!`);
  assert.deepEqual(readFor(updateRead(read, "a", change), "a").data, ["a1!"]);
  assert.equal(updateRead(read, "b", change), read);
  assert.equal(updateRead(read, null, change), read);
});

test("띄운 답이 보이는 카드는 그 답 아래에만, 나머지는 조건에 맞는 것만 대화 맨 아래에 놓는다", () => {
  const placed = placeCards(CARDS, SHOWN, placing);
  assert.deepEqual(ids(placed.under(3)), ["under"]);
  assert.deepEqual(ids(placed.under(4)), []);
  assert.deepEqual(ids(placed.under(null)), []);
  assert.deepEqual(ids(placed.under(undefined)), []);
  assert.deepEqual(ids(placed.loose), ["hidden", "no-answer"]);
});

test("숨었던 답이 다시 보이면 맨 아래 카드가 그 답 아래로 옮겨 가고 변경 표시도 바뀐다", () => {
  const before = placeCards(CARDS, SHOWN, placing);
  const after = placeCards(CARDS, new Set([3, 9]), placing);
  assert.deepEqual(ids(after.under(9)), ["hidden", "hidden-done"]);
  assert.deepEqual(ids(after.loose), ["no-answer"]);
  assert.notEqual(after.version, before.version);
});

test("화면에 없는 답을 물으면 카드를 내지 않고, 요청 카드 자리에 그리는 종류만 낸다", () => {
  assert.deepEqual(ids(placeCards(CARDS, SHOWN, placing).under(9)), []);
  const request = placeCards(CARDS, SHOWN, { ...placing, underHidden: true });
  assert.deepEqual(ids(request.under(9)), ["hidden", "hidden-done"]);
});

test("맨 아래 조건과 차례를 주지 않으면 자리 없는 카드를 모두 읽은 차례로 놓고, 차례를 주면 그 차례로 놓는다", () => {
  const { answerOf, versionOf } = placing;
  const plain = placeCards(CARDS, SHOWN, { answerOf, versionOf });
  assert.deepEqual(ids(plain.loose), ["hidden", "hidden-done", "no-answer"]);
  const ordered = placeCards(CARDS, SHOWN, {
    answerOf,
    versionOf,
    looseOrder: (a, b) => b.id.localeCompare(a.id),
  });
  assert.deepEqual(ids(ordered.loose), ["no-answer", "hidden-done", "hidden"]);
  assert.deepEqual(ids(CARDS), ["under", "hidden", "hidden-done", "no-answer"]);
});

test("셈은 자리와 상관없이 조건에 맞는 카드를 세고, 조건이 없으면 0 이다", () => {
  assert.equal(placeCards(CARDS, SHOWN, placing).count, 2);
  const { answerOf, versionOf } = placing;
  assert.equal(placeCards(CARDS, SHOWN, { answerOf, versionOf }).count, 0);
});

test("변경 표시에는 카드마다 놓인 답이 들어가고 null 인 카드는 빠진다", () => {
  const placed = placeCards(CARDS, SHOWN, {
    ...placing,
    versionOf: (card, answer) =>
      card.id === "hidden-done" ? null : `${card.id}@${answer}`,
  });
  assert.equal(placed.version, "under@3,hidden@null,no-answer@null");
});

test("여러 종류를 합치면 준 차례대로 놓고 셈을 더하며, 어느 하나가 바뀌어도 변경 표시가 바뀐다", () => {
  const draw = (cards: Card[], prefix: string) =>
    cardList(cards, SHOWN, {
      ...placing,
      render: (card) => `${prefix}:${card.id}`,
    });
  const one = draw(CARDS, "one");
  const two = draw([UNDER, NO_ANSWER], "two");
  const joined = joinCardLists([one, two]);
  assert.deepEqual(joined.forAnswer(3), ["one:under", "two:under"]);
  assert.deepEqual(joined.loose, [
    { answer: 9, node: "one:hidden" },
    { answer: null, node: "one:no-answer" },
    { answer: null, node: "two:no-answer" },
  ]);
  assert.equal(joined.count, 3);
  assert.notEqual(
    joined.version,
    joinCardLists([one, draw([UNDER], "two")]).version,
  );
});

test("합친 목록은 알림 진입이 기다리는 종류를 모두 읽어야 준비되고, 기다리지 않는 종류는 막지 않는다", () => {
  const list = cardList(CARDS, SHOWN, { ...placing, render: () => null });
  assert.equal(joinCardLists([list]).ready, true);
  assert.equal(joinCardLists([list, { ...list, ready: true }]).ready, true);
  assert.equal(joinCardLists([list, { ...list, ready: false }]).ready, false);
});

test("맨 아래에 모인 여러 종류의 카드는 띄운 답이 오래된 것부터 놓고, 답을 모르는 카드는 뒤에 둔다", () => {
  assert.deepEqual(
    looseInOrder([
      { answer: 30, node: "지금 로그인" },
      { answer: null, node: "답을 모르는 카드" },
      { answer: 10, node: "옛 상품 고르기" },
      { answer: 20, node: "구매 일" },
      { answer: 20, node: "같은 답의 승인" },
    ]),
    [
      "옛 상품 고르기",
      "구매 일",
      "같은 답의 승인",
      "지금 로그인",
      "답을 모르는 카드",
    ],
  );
});
