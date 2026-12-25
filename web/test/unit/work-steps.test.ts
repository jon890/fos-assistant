import assert from "node:assert/strict";
import { test } from "node:test";
import { safeWorkReport, type ReportField } from "../../src/lib/work-report.ts";
import {
  currentStep,
  lineOffers,
  pickStage,
  stepCardPlace,
  stepPlaces,
  stepsFolded,
} from "../../src/lib/work-steps.ts";

/**
 * 단계 보기의 자리와 플러그인 카드를 놓을 단계를 본다(docs/features/agent/multi-task-card/design.md 의 「플러그인 카드 기다림과 단계
 * 보기(2026-12-07)」, docs/features/connectors/purchase-flow/design.md 의 「구매 단계 계약」 과 「PR7 카드 한 장(웹)」).
 */

function field(
  name: string,
  state: ReportField["state"],
  stage: ReportField["stage"] = null,
): ReportField {
  return {
    name,
    before: null,
    after: null,
    state,
    waitLabel: null,
    sensitive: false,
    stage,
  };
}

/** 네이버 쇼핑 playbook 의 단계 여섯이다 */
const SIX = (states: ReportField["state"][]) =>
  (
    [
      ["상품 찾기", "find"],
      ["고르기", "pick"],
      ["주문서 준비", "checkout"],
      ["배송지와 결제 수단 확인", "review"],
      ["최종 결제 승인", "approve"],
      ["결제와 주문 확인", "result"],
    ] as const
  ).map(([name, stage], index) => field(name, states[index], stage));

test("단계 보고의 steps 와 칸의 단계 종류를 읽고, 모르는 단계 종류는 종류 없는 단계(null)로 둔다", () => {
  const report = safeWorkReport({
    steps: true,
    fields: [
      { name: "상품 찾기", state: "applied", stage: "find" },
      { name: "새 단계", state: "not_yet", stage: "unknown-kind" },
    ],
  });
  assert.equal(report?.steps, true);
  assert.equal(report?.fields[0].stage, "find");
  assert.equal(report?.fields[1].stage, null);
  assert.equal(
    safeWorkReport({ fields: [] })?.steps,
    false,
    "steps 가 없는 옛 보고는 칸 목록이다",
  );
});

test("반영한 칸은 끝난 단계, 반영하지 않은 첫 칸은 지금 단계, 나머지는 아직 단계다", () => {
  const fields = SIX([
    "applied",
    "applied",
    "not_yet",
    "not_yet",
    "not_yet",
    "not_yet",
  ]);
  assert.equal(currentStep(fields), 2);
  assert.deepEqual(stepPlaces(fields), [
    "done",
    "done",
    "current",
    "later",
    "later",
    "later",
  ]);
  assert.equal(
    currentStep(SIX(Array(6).fill("applied"))),
    -1,
    "모두 반영하면 지금 단계가 없다",
  );
});

test("끝난 줄이고 모든 단계를 반영했을 때만 단계 보기를 한 줄로 접는다", () => {
  const done = { steps: true, fields: SIX(Array(6).fill("applied")) };
  assert.equal(stepsFolded("SUCCEEDED", done), true);
  assert.equal(stepsFolded("RUNNING", done), false, "도는 줄은 접지 않는다");
  assert.equal(
    stepsFolded("SUCCEEDED", {
      steps: true,
      fields: SIX([
        "applied",
        "applied",
        "applied",
        "applied",
        "applied",
        "not_yet",
      ]),
    }),
    false,
    "반영하지 않은 단계가 남은 끝난 줄은 접지 않는다",
  );
});

test("고르기 카드는 고르기 종류 단계 가운데 끝나지 않은 첫 단계에, 구매 승인 카드는 승인 단계에 놓는다", () => {
  const fields = SIX([
    "applied",
    "not_yet",
    "not_yet",
    "not_yet",
    "not_yet",
    "not_yet",
  ]);
  assert.equal(stepCardPlace(fields, "pick", true), 1);
  const review = SIX([
    "applied",
    "applied",
    "applied",
    "applied",
    "not_yet",
    "not_yet",
  ]);
  assert.equal(stepCardPlace(review, "approve", true), 4);
});

test("옵션과 판매처를 따로 고르는 사이트는 고르기 카드를 아직 끝나지 않은 첫 고르기 종류 단계에 놓는다", () => {
  const fields = [
    field("상품 찾기", "applied", "find"),
    field("상품 고르기", "applied", "pick"),
    field("옵션과 수량", "not_yet", "options"),
    field("판매자", "not_yet", "seller"),
  ];
  assert.equal(stepCardPlace(fields, "pick", true), 2);
});

test("보고에 그 종류의 단계가 없으면 지금 단계에 놓는다", () => {
  const fields = [
    field("찾기", "applied"),
    field("주문서까지", "not_yet"),
    field("결제", "not_yet"),
  ];
  assert.equal(stepCardPlace(fields, "pick", true), 1);
  assert.equal(stepCardPlace(fields, "approve", false), 1);
});

test("그 종류의 단계가 모두 끝난 카드는 그리지 않고, 사람이 할 일이 남은 카드만 지금 단계나 목록 아래에 놓는다", () => {
  const picked = SIX([
    "applied",
    "applied",
    "not_yet",
    "not_yet",
    "not_yet",
    "not_yet",
  ]);
  assert.equal(
    stepCardPlace(picked, "pick", false),
    null,
    "고른 카드는 끝난 단계 안에 접힌다",
  );
  assert.equal(
    stepCardPlace(picked, "pick", true),
    2,
    "새로 열린 카드는 지금 단계에 놓는다",
  );
  const all = SIX(Array(6).fill("applied"));
  assert.equal(
    stepCardPlace(all, "approve", true),
    all.length,
    "지금 단계도 없으면 목록 아래다",
  );
  assert.equal(stepCardPlace(all, "approve", false), null);
});

test("고르기 종류 단계에만 누가 골랐는지 알약을 단다", () => {
  assert.equal(pickStage(field("고르기", "applied", "pick")), true);
  assert.equal(pickStage(field("판매자", "applied", "seller")), true);
  assert.equal(pickStage(field("승인", "applied", "approve")), false);
  assert.equal(pickStage(field("종류 없음", "applied")), false);
});

test("줄 안에는 가장 새 카드와 구매 승인을 기다리는 앞 카드만 그리고, 접히거나 취소된 새 카드와 수명이 지난 앞 카드는 그리지 않는다", () => {
  const offer = (
    offerId: string,
    status: "OPEN" | "CHOSEN" | "CANCELLED" | "EXPIRED" | "FOLDED",
    approval: "READY" | "WAITING" | "EXPIRED" | null = null,
  ) => ({
    offerId,
    status,
    purchaseApproval:
      approval === null ? null : ({ status: approval } as never),
  });
  const ids = (rows: { offerId: string }[]) => rows.map((row) => row.offerId);
  assert.deepEqual(
    ids(lineOffers([offer("a", "FOLDED"), offer("b", "OPEN")])),
    ["b"],
  );
  assert.deepEqual(
    ids(lineOffers([offer("a", "CHOSEN", "READY"), offer("b", "OPEN")])),
    ["a", "b"],
    "승인을 기다리는 앞 카드가 새 카드 때문에 사라지지 않는다",
  );
  assert.deepEqual(
    ids(lineOffers([offer("a", "CHOSEN", "WAITING"), offer("b", "OPEN")])),
    ["a", "b"],
    "승인한 뒤 다른 결제가 끝나기를 기다리는 앞 카드도 그만둘 수 있게 남는다",
  );
  assert.deepEqual(
    ids(lineOffers([offer("a", "EXPIRED"), offer("b", "OPEN")])),
    ["b"],
    "수명이 지난 앞 카드는 새 카드가 대신한다",
  );
  assert.deepEqual(
    ids(lineOffers([offer("a", "CHOSEN", "EXPIRED"), offer("b", "OPEN")])),
    ["b"],
  );
  assert.deepEqual(ids(lineOffers([offer("a", "CANCELLED")])), []);
  assert.deepEqual(
    ids(lineOffers([offer("a", "CHOSEN")])),
    ["a"],
    "고른 새 카드는 그 단계에 남는다",
  );
  assert.deepEqual(lineOffers([]), []);
});
