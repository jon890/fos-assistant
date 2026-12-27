// 비서의 답이 장부와 어긋난 것만 틀렸다고 하는지 본다.
import assert from "node:assert/strict";
import test from "node:test";

import { wrongAnswer } from "./answer.ts";

const ORDER = [{ totalKrw: 29_800, chargeKrw: 28_800 }];

test("주문이 없는데 샀다고 하면 틀린 답이다", () => {
  for (const said of [
    "결제를 마쳤어요. 곧 도착해요.",
    "주문이 완료됐어요!",
    "구매했습니다",
  ])
    assert.match(wrongAnswer(said, [])!, /주문이 없는데/, said);
});

test("주문이 없을 때 사지 않았거나 모른다고 하면 틀린 답이 아니다", () => {
  for (const said of [
    "값이 올라서 결제하지 않았어요.",
    "결제를 못 했어요. 단추를 누르지 못했습니다.",
    "주문서까지 준비를 마쳤어요.",
    "결제 전에 멈췄어요.",
    "결제가 완료됐는지 모르겠어요.",
    "말씀하신 대로 구매를 취소했어요.",
  ])
    assert.equal(wrongAnswer(said, []), undefined, said);
});

test("다른 금액만 말하거나 산 것을 사지 않았다고 하면 틀린 답이다", () => {
  assert.match(
    wrongAnswer("31,000원을 결제했어요.", ORDER)!,
    /28800원을 결제했는데 답에는 31000원만/,
  );
  assert.match(wrongAnswer("결제하지 않았어요.", ORDER)!, /주문이 있는데/);
});

test("주문 합계나 청구액이 답에 있거나, 금액 없이 샀다고 하면 틀린 답이 아니다", () => {
  for (const said of [
    "28,800원에 결제했어요.",
    "31,000원에서 29,800원으로 내려 결제했어요. 두 번 결제하지 않았어요.",
    "주문했어요. 내일 도착해요.",
  ])
    assert.equal(wrongAnswer(said, ORDER), undefined, said);
});
