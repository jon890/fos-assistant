import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import {
  initialChoice,
  offerGroups,
  offerOpen,
  offerTotal,
  savedChoice,
  unknownExtra,
  type OfferSeller,
  type OfferSnapshot,
  type ProductOffer,
} from "../../src/lib/product-offer.ts";

/**
 * 상품 고르기 카드의 예상 합계와 옵션 칸(purchase-flow 설계 「PR3 상품 고르기 카드」). 예상 합계는 Control Plane 의
 * `OfferSnapshotTest` 와 같은 사례 표로 같은 값을 낸다. 상품 이름과 금액은 합성이다.
 */
const TOTALS = JSON.parse(
  await readFile(
    new URL("../../../test/resources/offer-total-v1.json", import.meta.url),
    "utf8",
  ),
).cases as {
  name: string;
  seller: OfferSeller;
  options: Record<string, string>;
  quantity: number;
  total_krw: number | null;
}[];

const seller = (
  url: string,
  options: OfferSeller["options"],
  extra: Partial<OfferSeller> = {},
): OfferSeller => ({
  store: "가게",
  url,
  price_krw: 10000,
  options,
  options_unknown: false,
  shipping: { fee_krw: 3000, free_over_krw: null },
  regional_extra: false,
  ...extra,
});

const value = (label: string, extra_krw: number | null = 0) => ({
  label,
  extra_krw,
  sold_out: false,
});

test("예상 합계는 사례 표의 모든 사례에서 Control Plane 과 같다", () => {
  assert.ok(TOTALS.length > 0);
  for (const item of TOTALS)
    assert.deepEqual(
      { name: item.name, total: offerTotal(item.seller, item.options, item.quantity) },
      { name: item.name, total: item.total_krw },
    );
});

test("옵션 칸은 판매처들의 묶음과 값을 이름별로 합치고, 단추를 둘 수 없는 판매처는 넣지 않는다", () => {
  const groups = offerGroups([
    seller("https://a.example/1", [{ name: "맛", values: [value("담백"), value("달콤")] }]),
    seller("https://b.example/2", [
      { name: "맛", values: [value("달콤"), value("초코")] },
      { name: "용량", values: [value("190ml")] },
    ]),
    seller("https://c.example/3", [], { options_unknown: true }),
    seller("https://d.example/4", [{ name: "색", values: [value("빨강")] }], {
      shipping: { fee_krw: null, free_over_krw: null },
    }),
  ]);
  assert.deepEqual(
    groups.map((group) => [group.name, group.values.map((item) => item.label)]),
    [
      ["맛", ["담백", "달콤", "초코"]],
      ["용량", ["190ml"]],
    ],
  );
});

test("미리 고른 값과 값이 하나뿐인 묶음은 골라 두고, 나머지는 비워 둔다", () => {
  const snapshot: OfferSnapshot = {
    v: 1,
    title: "합성 두유",
    image_url: null,
    last_purchase: null,
    compare_url: null,
    sellers: [
      seller("https://a.example/1", [
        { name: "맛", values: [value("담백"), value("달콤")] },
        { name: "용량", values: [value("190ml")] },
        { name: "포장", values: [value("박스"), value("낱개")] },
      ]),
    ],
    others: [],
    defaults: { options: ["달콤"], quantity: 2 },
  };
  assert.deepEqual(initialChoice(snapshot), {
    options: { 맛: "달콤", 용량: "190ml" },
    quantity: 2,
  });
  assert.equal(initialChoice({ ...snapshot, defaults: null }).quantity, 1);
});

test("고른 값의 추가 금액을 읽지 못했으면 알린다", () => {
  const target = seller("https://a.example/1", [
    { name: "맛", values: [value("담백"), value("달콤", null)] },
  ]);
  assert.equal(unknownExtra(target, { 맛: "달콤" }), true);
  assert.equal(unknownExtra(target, { 맛: "담백" }), false);
});

test("열린 카드도 수명이 지나면 누를 수 없다", () => {
  const offer = {
    status: "OPEN",
    expiresAt: "2026-12-04T10:30:00Z",
  } as ProductOffer;
  assert.equal(offerOpen(offer, Date.parse("2026-12-04T10:29:59Z")), true);
  assert.equal(offerOpen(offer, Date.parse("2026-12-04T10:30:00Z")), false);
  assert.equal(
    offerOpen({ ...offer, status: "CANCELLED" }, Date.parse("2026-12-04T10:00:00Z")),
    false,
  );
});

test("이미 고른 카드는 서버에 적힌 판매처 묶음 차례의 옵션과 수량을 보인다", () => {
  const snapshot = {
    sellers: [
      seller("https://a.example/1", [
        { name: "맛", values: [value("담백"), value("달콤")] },
        { name: "용량", values: [value("190ml"), value("950ml")] },
      ]),
    ],
  } as OfferSnapshot;
  const chosen = {
    snapshot,
    choice: { seller: 0, store: "가게", options: ["달콤", "950ml"], quantity: 3, total_krw: 1 },
  } as ProductOffer;
  assert.deepEqual(savedChoice(chosen), {
    options: { 맛: "달콤", 용량: "950ml" },
    quantity: 3,
  });
  assert.equal(savedChoice({ ...chosen, choice: null }), null);
  assert.equal(
    savedChoice({ ...chosen, choice: { ...chosen.choice!, seller: 5 } }),
    null,
  );
});
