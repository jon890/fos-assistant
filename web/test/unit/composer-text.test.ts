import assert from "node:assert/strict";
import { test } from "node:test";
import { insertPastedText } from "../../src/components/chat/composer-text.ts";

test("첨부로 바꾸지 못한 붙여넣은 글은 붙여 넣던 자리에 들어가고 커서는 글 끝에 선다", () => {
  assert.deepEqual(insertPastedText("앞뒤", 1, 1, "가운데"), {
    value: "앞가운데뒤",
    caret: 4,
  });
});

test("붙여 넣을 때 고른 글은 되돌린 글로 바뀐다", () => {
  assert.deepEqual(insertPastedText("앞[고른 글]뒤", 1, 7, "새 글"), {
    value: "앞새 글뒤",
    caret: 4,
  });
});
