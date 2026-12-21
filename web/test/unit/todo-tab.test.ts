import assert from "node:assert/strict";
import test from "node:test";
import { todoTabHref, todoTabOf } from "../../src/lib/todo-tab.ts";

test("주소의 tab 이 recommend 면 「추천」 이고, 없거나 모르는 값이나 여러 값이면 「진행 상황」 이다", () => {
  assert.equal(todoTabOf("recommend"), "recommend");
  assert.equal(todoTabOf(undefined), "progress");
  assert.equal(todoTabOf("progress"), "progress");
  assert.equal(todoTabOf("unknown"), "progress");
  assert.equal(todoTabOf(["recommend", "recommend"]), "progress");
});

test("「진행 상황」 주소는 질의 없는 /todo 이고 「추천」 은 tab 질의를 남긴다", () => {
  assert.equal(todoTabHref("progress"), "/todo");
  assert.equal(todoTabHref("recommend"), "/todo?tab=recommend");
});
