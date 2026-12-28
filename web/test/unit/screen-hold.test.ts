import assert from "node:assert/strict";
import { test } from "node:test";
import { viewOnlyText } from "../../src/lib/screen-hold.ts";

test("사람 차례이거나 첫 owner 사건이 오기 전이면 볼 수만 있다는 글이 없다", () => {
  assert.equal(viewOnlyText("HUMAN", false), null);
  assert.equal(viewOnlyText(null, false), null);
});

test("비서나 승인한 작업이 쓰는 동안과 아무도 쓰지 않는 동안은 입력할 수 없는 까닭을 보인다", () => {
  assert.match(viewOnlyText("AGENT", false)!, /비서가 이 화면을 쓰는 중/);
  assert.match(viewOnlyText("APPROVED", false)!, /승인한 작업을 마무리하는 중/);
  assert.match(
    viewOnlyText("NONE", false)!,
    /볼 수만 있어요.*닫았다 다시 열면 입력할 수 있어요/,
  );
});

test("쓰는 일의 이름을 알면 어느 일이 화면을 쓰는지 이름으로 말한다", () => {
  assert.match(
    viewOnlyText("AGENT", false, "장보기")!,
    /^「장보기」 작업이 이 화면을 쓰는 중이에요\..*입력할 수 있어요\.$/,
  );
  assert.match(
    viewOnlyText("APPROVED", false, "메일 보내기")!,
    /^승인한 「메일 보내기」 작업을 마무리하는 중이에요\./,
  );
  assert.match(viewOnlyText("AGENT", false, null)!, /^비서가 이 화면을/);
});

test("넘긴 화면이 이미 없는 카드는 누가 쓰든 다시 열라고 하지 않고 비서에게 다시 부탁하라고 하며, 사람 차례에는 보이지 않는다", () => {
  for (const owner of ["AGENT", "APPROVED", "NONE"] as const) {
    const text = viewOnlyText(owner, true)!;
    assert.match(text, /이 카드로는 입력할 수 없어요.*다시 부탁해 주세요/);
    assert.doesNotMatch(text, /다시 열면/);
  }
  assert.equal(viewOnlyText("HUMAN", true), null);
  assert.equal(viewOnlyText(null, true), null);
});
