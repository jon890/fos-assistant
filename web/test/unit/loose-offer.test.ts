import assert from "node:assert/strict";
import test from "node:test";
import { looseOffer, offerAwaiting } from "../../src/lib/loose-offer.ts";

const HIDDEN = {
  rootExecutionId: 9,
  status: "OPEN",
  purchaseApproval: null,
} as const;

test("띄운 답이 화면에 없는 상품 카드는 고를 수 있거나 승인을 기다릴 때만 대화 맨 아래에 둔다", () => {
  assert.equal(looseOffer(HIDDEN), true);
  assert.equal(looseOffer({ ...HIDDEN, status: "EXPIRED" }), false);
  const chosen = { ...HIDDEN, status: "CHOSEN" } as const;
  assert.equal(looseOffer(chosen), false);
  const ready = { ...chosen, purchaseApproval: { status: "READY" } } as const;
  assert.equal(looseOffer(ready), true);
  assert.equal(offerAwaiting(ready), true);
});

test("다른 결제가 끝나기를 기다리는 승인 카드는 띄운 답이 화면에 없어도 그려 그만둘 수 있게 하고, 확인할 일로는 세지 않는다", () => {
  const waiting = {
    ...HIDDEN,
    status: "CHOSEN",
    purchaseApproval: { status: "WAITING" },
  } as const;
  assert.equal(looseOffer(waiting), true);
  assert.equal(offerAwaiting(waiting), false);
});

test("조건의 수명이 먼저 지난 마지막 선택 카드는 상태가 열림이어도 대화 맨 아래에 두지 않는다", () => {
  const at = (stage: "CANDIDATES" | "READING" | "EXPIRED") =>
    looseOffer({ ...HIDDEN, lastChoice: { stage } });
  assert.equal(at("CANDIDATES"), true);
  assert.equal(at("READING"), true);
  assert.equal(at("EXPIRED"), false);
});
