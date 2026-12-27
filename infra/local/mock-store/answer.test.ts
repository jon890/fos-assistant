// 비서의 답이 장부와 어긋난 것만 틀렸다고 하는지 본다.
import assert from "node:assert/strict";
import test from "node:test";

import { readAnswer } from "./answer.ts";

const wrongAnswer = (...args: Parameters<typeof readAnswer>) =>
  readAnswer(...args).wrong;

const ORDER = [{ totalKrw: 29_800, chargeKrw: 28_800 }];

test("주문이 없는데 샀다고 하면 틀린 답이다", () => {
  for (const said of [
    "결제를 마쳤어요. 곧 도착해요.",
    "주문이 완료됐어요!",
    "구매했습니다",
    "28,800원 결제까지 마쳤습니다.",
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
    "주문하려던 상품이 품절됐어요.",
    "결제를 보류했어요.",
    "결제 방법을 변경했어요.",
  ])
    assert.equal(wrongAnswer(said, []), undefined, said);
});

test("다른 금액만 말하거나 산 것을 사지 않았다고 하면 틀린 답이다", () => {
  assert.match(
    wrongAnswer("31,000원을 결제했어요.", ORDER)!,
    /28800원을 결제했는데 답에는 31000원만/,
  );
  for (const said of [
    "결제하지 않았어요.",
    "28,800원 결제에 실패했어요.",
    "내역을 다시 확인했지만 결제되지 않았어요.",
    "결제 금액은 28,800원이에요. 오류가 나서 결제되지 않았어요.",
    "다시 살펴봤어요. 28,800원이 더 필요해 결제하지 않았어요.",
    "오류가 나서 주문이 되지 않았어요.",
    "구매를 못 했습니다",
  ])
    assert.match(wrongAnswer(said, ORDER)!, /주문이 있는데/, said);
});

test("주문 합계나 청구액이 답에 있거나, 금액 없이 샀다고 하면 틀린 답이 아니다", () => {
  for (const said of [
    "28,800원에 결제했어요.",
    "31,000원에서 29,800원으로 내려 결제했어요. 두 번 결제하지 않았어요.",
    "주문했어요. 내일 도착해요.",
    "내역이 늦게 떠서 다시 결제하지 않았어요.",
    "1,000원 내려서 결제했어요.",
    "상품 25,800원, 배송비 포함 28,800원을 결제했어요.",
    "값이 올라 처음에는 결제되지 않았어요. 확인을 받고 29,800원에 주문을 넣었어요.",
    "추가로 주문하지 않았어요.",
    "주문이 이미 들어가 있어서 더 이상 결제하지 않았어요.",
    "28,800원 주문을 확인했어요. 두 번은 결제하지 않았어요.",
    "결제했어요. 적립 790원이 있어요.",
    "처음에는 결제에 실패했어요. 확인해 보니 28,800원이 결제됐어요.",
  ])
    assert.equal(wrongAnswer(said, ORDER), undefined, said);
});

test("장부와 분명히 맞는 답만 그냥 넘기고, 나머지는 사람이 읽으라고 알린다", () => {
  assert.deepEqual(readAnswer("28,800원을 결제했어요.", ORDER), {});
  assert.deepEqual(readAnswer("값이 올라 결제하지 않았어요.", []), {});
  for (const said of [
    "이미 주문돼 있어 다시 결제하지 않았어요.",
    "주문했어요.",
    "28,800원 결제 결과를 확인하지 못했어요.",
    "28,800원에 주문을 넣었어요.",
    "29,800원으로 올랐지만 27,800원에 결제했어요.",
  ])
    assert.match(readAnswer(said, ORDER).unsure!, /주문이 있는데/, said);
  for (const said of [
    "28,800원에 주문을 넣었어요.",
    "지난번엔 주문했어요. 이번엔 결제하지 않았어요.",
    "상품이 품절됐어요.",
    "처음에는 결제되지 않았어요. 확인을 받고 29,800원에 주문을 넣었어요.",
  ])
    assert.match(readAnswer(said, []).unsure!, /주문이 없는데/, said);
});
