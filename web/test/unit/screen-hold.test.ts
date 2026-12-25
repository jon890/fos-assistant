import assert from "node:assert/strict";
import { test } from "node:test";
import { viewOnlyText } from "../../src/lib/screen-hold.ts";

test("사람 차례이거나 첫 owner 사건이 오기 전이면 볼 수만 있다는 글이 없다", () => {
  assert.equal(viewOnlyText("HUMAN"), null);
  assert.equal(viewOnlyText(null), null);
});

test("비서나 승인한 작업이 쓰는 동안과 아무도 쓰지 않는 동안은 입력할 수 없는 까닭을 보인다", () => {
  assert.match(viewOnlyText("AGENT")!, /비서가 이 화면을 쓰는 중/);
  assert.match(viewOnlyText("APPROVED")!, /승인한 작업을 마무리하는 중/);
  assert.match(
    viewOnlyText("NONE")!,
    /볼 수만 있어요.*닫았다 다시 열면 입력할 수 있어요/,
  );
});
