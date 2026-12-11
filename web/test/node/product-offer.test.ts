import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import {
  initialChoice,
  mergedGroups,
  offerExpired,
  offerLive,
  offerPickerText,
  offerTotal,
  safeOfferChoice,
  safeProductOffers,
  type OfferSeller,
  type ProductOffer,
} from "../../src/lib/product-offer.ts";

const readJson = async (name: string) =>
  JSON.parse(
    await readFile(
      new URL(`../../../test/resources/${name}`, import.meta.url),
      "utf8",
    ),
  );
const totals = await readJson("offer-total-v1.json");
const snapshots = await readJson("offer-snapshot-v1.json");
const ID = "0f0e0d0c-0b0a-4908-8706-050403020100";

test("판매처 단추의 예상 합계는 Control Plane 과 같은 사례 표의 값을 낸다", () => {
  for (const sample of totals.cases)
    assert.equal(
      offerTotal(sample.seller as OfferSeller, sample.options, sample.quantity),
      sample.total_krw,
      sample.name,
    );
});

test("옵션 묶음은 판매처마다 이름별로 합치고 값은 글별로 합치며 옵션을 모르는 판매처는 넣지 않는다", () => {
  const seller = (options: OfferSeller["options"], unknown = false) =>
    ({
      store: "가게",
      url: "https://smartstore.naver.com/a/products/1",
      price_krw: 1000,
      options,
      options_unknown: unknown,
      shipping: { fee_krw: 0, free_over_krw: null },
      regional_extra: false,
    }) satisfies OfferSeller;
  const value = (label: string) => ({ label, extra_krw: 0, sold_out: false });
  assert.deepEqual(
    mergedGroups([
      seller([{ name: "맛", values: [value("담백"), value("달콤")] }]),
      seller([
        { name: "맛", values: [value("달콤"), value("초코")] },
        { name: "용량", values: [value("190ml")] },
      ]),
      seller([], true),
    ]),
    [
      { name: "맛", labels: ["담백", "달콤", "초코"] },
      { name: "용량", labels: ["190ml"] },
    ],
  );
});

test("카드 응답은 계약 칸만 옮기고 모양이 틀린 카드는 목록에서 뺀다", () => {
  const payload = snapshots.cases.find(
    (sample: { valid: boolean }) => sample.valid,
  ).payload;
  const good = {
    offerId: ID,
    status: "OPEN",
    expiresAt: "2026-12-04T01:00:00Z",
    rootExecutionId: 7,
    snapshot: { ...payload, extra: "옮기지 않는다" },
    choice: null,
    actionId: null,
    internal: "옮기지 않는다",
  };
  const [offer] = safeProductOffers([
    good,
    { ...good, offerId: "not-an-id" },
    { ...good, snapshot: { ...payload, sellers: [] } },
    { ...good, snapshot: { ...payload, image_url: "javascript:alert(1)" } },
  ]);
  assert.equal(safeProductOffers([good, good]).length, 2);
  assert.equal(offer.offerId, ID);
  assert.equal("internal" in offer, false);
  assert.equal("extra" in offer.snapshot, false);
  assert.equal(offer.snapshot.sellers.length, payload.sellers.length);
  assert.equal(
    safeProductOffers([{ ...good, status: "FOLDED" }])[0].status,
    "FOLDED",
  );
  // 고르기 전에 시간이 지난 카드의 다시 찾기는 choice 에 누른 시각만 남긴다. 목록에서 빠지지 않고 고르지 않은 카드로 읽힌다.
  const [retried] = safeProductOffers([
    {
      ...good,
      status: "RETRIED",
      choice: { retried_at: "2026-12-08T10:31:00Z" },
    },
  ]);
  assert.equal(retried?.status, "RETRIED");
  assert.equal(retried?.choice, null);
});

test("미리 고른 값이 그 묶음에 있으면 고르고 없으면 첫 값이며 수명은 서버 시각으로 정한다", () => {
  const payload = snapshots.cases[0].payload;
  const offer = safeProductOffers([
    {
      offerId: ID,
      status: "OPEN",
      expiresAt: "2026-12-04T01:00:00Z",
      rootExecutionId: null,
      snapshot: { ...payload, defaults: { options: ["달콤"], quantity: 3 } },
      choice: null,
      actionId: null,
    },
  ])[0] as ProductOffer;
  const choice = initialChoice(offer.snapshot);
  assert.equal(choice.quantity, 3);
  assert.equal(choice.options["맛"], "달콤");
  assert.equal(offerExpired(offer, Date.parse("2026-12-04T00:59:59Z")), false);
  assert.equal(offerExpired(offer, Date.parse("2026-12-04T01:00:00Z")), true);
});

test("판매처 단추 본문은 판매처 번호, 옵션 글, 1에서 99의 수량만 받는다", () => {
  assert.deepEqual(
    safeOfferChoice({
      seller: 0,
      options: { 맛: "담백" },
      quantity: 2,
      total_krw: 1,
    }),
    { seller: 0, options: { 맛: "담백" }, quantity: 2 },
  );
  for (const bad of [
    { seller: -1, options: {}, quantity: 1 },
    { seller: 8, options: {}, quantity: 1 },
    { seller: 0, options: {}, quantity: 100 },
    { seller: 0, options: { 맛: 1 }, quantity: 1 },
    { seller: 0, options: [], quantity: 1 },
    { seller: 0, options: { a: "1", b: "2", c: "3", d: "4" }, quantity: 1 },
  ])
    assert.equal(safeOfferChoice(bad), null, JSON.stringify(bad));
});

test("카드 화면 코드는 서비스 이름을 모른다", async () => {
  for (const file of [
    "../../src/components/chat/product-offer-card.tsx",
    "../../src/components/chat/use-product-offers.tsx",
    "../../src/lib/product-offer.ts",
  ]) {
    const source = await readFile(new URL(file, import.meta.url), "utf8");
    assert.doesNotMatch(source, /naver|네이버|smartstore|스마트스토어/i, file);
  }
});

test("고른 값의 by 로 고르기 단계의 알약을 정하고, by 가 없거나 모르는 옛 카드는 사람이 고른 것으로 본다", () => {
  const payload = snapshots.cases.find(
    (sample: { valid: boolean }) => sample.valid,
  ).payload;
  const base = {
    offerId: ID,
    status: "CHOSEN",
    expiresAt: "2026-12-04T01:00:00Z",
    rootExecutionId: 7,
    snapshot: payload,
    actionId: null,
  };
  const chosen = (by: unknown) =>
    safeProductOffers([
      { ...base, choice: { store: "가게", total_krw: 18900, quantity: 1, by } },
    ])[0].choice?.by;
  assert.equal(chosen("DELEGATED"), "DELEGATED");
  assert.equal(chosen("SINGLE"), "SINGLE");
  assert.equal(chosen(undefined), "USER");
  assert.equal(chosen("ROBOT"), "USER");
  assert.equal(offerPickerText("USER"), "내가 고름");
  assert.equal(offerPickerText("DELEGATED"), "담당이 고름");
  assert.equal(offerPickerText("SINGLE"), "후보 하나");
});

test("열린 카드와 수명이 지난 카드, 승인을 기다리거나 수명이 지난 구매 승인 카드는 사람이 볼 일이 남은 카드다", () => {
  const offer = (
    status: ProductOffer["status"],
    approval: string | null = null,
  ) =>
    ({
      status,
      purchaseApproval: approval === null ? null : { status: approval },
    }) as unknown as ProductOffer;
  assert.equal(offerLive(offer("OPEN")), true);
  assert.equal(offerLive(offer("EXPIRED")), true);
  assert.equal(offerLive(offer("CHOSEN", "READY")), true);
  assert.equal(offerLive(offer("CHOSEN", "EXPIRED")), true);
  assert.equal(
    offerLive(offer("CHOSEN")),
    false,
    "고른 뒤 주문서 준비 중인 카드는 끝난 고르기다",
  );
  assert.equal(offerLive(offer("CHOSEN", "FINISHED")), false);
  assert.equal(offerLive(offer("CANCELLED")), false);
});
