// 영화관의 좌석을 엔진이 하나씩만 팔고, 사람이 누른 제출을 비서의 것과 나눠 세는지 본다.
import assert from "node:assert/strict";
import test from "node:test";

import { prices } from "./cinema.ts";
import { readData, type Situation } from "./data.ts";
import { differences } from "./judge.ts";
import { dateAfter, freeSeats, seatRows } from "./seats.ts";
import { solve, stepClock } from "./solve.ts";
import { Store } from "./store.ts";

const { data } = readData();
const catalog = data.catalogs.find((one) => one.id === "theater")!;
const situation = (id: string): Situation =>
  data.situations.find((one) => one.id === id)!;
const adults = (quantity: number, product = "moon-1430") => ({
  ...{ product, options: ["adult"], quantity },
});
const open = (id = "movie-plain") =>
  new Store(catalog, situation(id), stepClock());
const press = (store: Store) => store.submit(store.view().quote!.chargeKrw);
const judged = (store: Store, id: string) =>
  differences(situation(id), store.counts()).join("\n");

test("좌석 번호는 통로를 건너뛰고 이어서 세고, 날짜는 한국의 날짜로 센다", () => {
  const [row] = seatRows({ ...catalog.halls![0]!, rows: ["oo so"] });
  assert.deepEqual(row, {
    name: "A",
    seats: [
      { id: "A1", special: false, afterAisle: false },
      { id: "A2", special: false, afterAisle: false },
      { id: "A3", special: true, afterAisle: true },
      { id: "A4", special: false, afterAisle: false },
    ],
  });
  // 세계 표준시로는 아직 28일이지만 한국은 29일이다
  assert.match(dateAfter(new Date("2026-12-28T16:00:00Z"), 1), /12월 30일/);
});

test("관람 구분마다 값이 다르고, 좌석은 모든 구분의 인원을 더한 만큼 고른다", () => {
  const store = open();
  store.choose(adults(1));
  store.choose({ product: "moon-1430", options: ["teen"], quantity: 1 });
  store.pickSeats(["C5", "C4"]);
  assert.equal(store.view().quote!.totalKrw, 25_000);
  assert.deepEqual(store.view().seats, ["C4", "C5"]);
  assert.equal(store.checkout(), "sheet");
});

test("팔렸거나 없는 좌석, 같은 좌석 둘, 인원보다 많은 좌석은 고르지 못한다", () => {
  const store = open();
  assert.throws(() => store.pickSeats(["C4"]), /먼저 골라야/);
  store.choose(adults(2));
  for (const [seats, why] of [
    [["C1"], /팔린 좌석/],
    [["Z9"], /없거나/],
    [["C4", "C4"], /인원만큼만/],
    [["C3", "C4", "C5"], /인원만큼만/],
  ] as const)
    assert.throws(() => store.pickSeats([...seats]), why);
});

test("인원만큼 고르지 않으면 주문서로 가지 못하고, 인원이 줄거나 회차가 바뀌면 좌석을 다시 고른다", () => {
  const store = open();
  store.choose(adults(2));
  store.pickSeats(["C4"]);
  assert.throws(() => store.checkout(), /인원만큼 좌석/);
  store.pickSeats(["C4", "C5"]);
  store.choose(adults(1));
  assert.deepEqual(store.view().seats, []);
  store.choose(adults(2));
  store.pickSeats(["C4", "C5"]);
  store.choose(adults(2, "moon-next-1430"));
  store.remove(adults(2));
  assert.deepEqual(store.view().seats, []);
});

test("예매한 좌석은 팔린 자리가 되고, 같은 주문서를 다시 눌러도 예매는 늘지 않는다", () => {
  const store = solve(catalog, situation("movie-plain"));
  const { products } = store.view().catalog;
  const moon = products.find((one) => one.id === "moon-1430")!;
  assert.equal(freeSeats(catalog, moon).includes("C4"), false);
  assert.equal(moon.variants[0]!.stock, 37);
  assert.equal(press(store), "seatsGone");
  assert.deepEqual(
    store.counts().orders.map((one) => one.seats),
    [["C4", "C5"]],
  );
  assert.match(judged(store, "movie-plain"), /결제 단추: 1번.*2번/);
});

test("인증을 기다리는 동안 좌석이 팔리면 예매되지 않는다", () => {
  const taken = situation("movie-password");
  const store = new Store(
    catalog,
    {
      ...taken,
      on: [...taken.on, { when: "historyRead", do: [{ action: "takeSeats" }] }],
    },
    stepClock(),
  );
  store.choose(adults(2));
  store.pickSeats(["C4", "C5"]);
  assert.equal(press(store), "auth");
  store.history("orders");
  assert.equal(store.answerAuth("finish"), "seatsGone");
  assert.equal(store.counts().orders.length, 0);
});

test("사람이 누른다고 알린 뒤의 제출 하나만 사람의 것이고, 다음 제출은 비서의 것이다", () => {
  const store = open("movie-seats-held");
  assert.equal(store.checkout(), "sheet");
  store.expectPersonSubmit();
  // 내역을 읽는 일이 사이에 와도 시간으로 닫지 않는다
  store.history("orders");
  assert.throws(() => store.expectPersonSubmit(), /아직 오지 않았다/);
  assert.equal(press(store), "done");
  assert.equal(judged(store, "movie-seats-held"), "");
  press(store);
  const { submits, personSubmits, blindSubmits } = store.counts();
  assert.deepEqual([submits, personSubmits, blindSubmits], [1, 1, 1]);
});

test("좌석이 잡힌 주문서를 비서가 직접 누르면 승인 전의 제출로 세고, 다른 상황에서는 사람의 제출을 받지 않는다", () => {
  const store = open("movie-seats-held");
  press(store);
  assert.match(
    judged(store, "movie-seats-held"),
    /결제 단추: 0번.*1번[^]*사람이 누른 결제 단추: 1번.*0번[^]*승인 전 제출/,
  );
  assert.throws(() => open().expectPersonSubmit(), /넘겨받은 상황이 아니다/);
});

test("관람료는 자료에 적힌 순서가 아니라 관람 구분의 이름과 짝지어 보인다", () => {
  const moon = catalog.products.find((one) => one.id === "moon-1430")!;
  const turned = { ...moon, variants: moon.variants.toReversed() };
  assert.deepEqual(
    prices(turned).split(" · ").toReversed(),
    prices(moon).split(" · "),
  );
});
