import assert from "node:assert/strict";
import test from "node:test";
import {
  countChanges,
  diffLines,
} from "../../packages/shared/src/lib/line-diff.ts";

test("같은 글은 모든 줄이 같은 줄이다", () => {
  const lines = diffLines("가\n나", "가\n나");
  assert.deepEqual(lines, [
    { kind: "same", text: "가" },
    { kind: "same", text: "나" },
  ]);
  assert.deepEqual(countChanges(lines), { added: 0, removed: 0 });
});

test("가운데 한 줄을 더하면 그 줄만 더한 줄이다", () => {
  assert.deepEqual(diffLines("가\n다", "가\n나\n다"), [
    { kind: "same", text: "가" },
    { kind: "added", text: "나" },
    { kind: "same", text: "다" },
  ]);
});

test("한 줄을 바꾸면 뺀 줄이 더한 줄보다 먼저 온다", () => {
  const lines = diffLines("가\n나\n다", "가\n너\n다");
  assert.deepEqual(lines, [
    { kind: "same", text: "가" },
    { kind: "removed", text: "나" },
    { kind: "added", text: "너" },
    { kind: "same", text: "다" },
  ]);
  assert.deepEqual(countChanges(lines), { added: 1, removed: 1 });
});

test("빈 글과 비교하면 빈 줄 하나를 빼고 모든 줄을 더한다", () => {
  assert.deepEqual(countChanges(diffLines("", "가\n나")), {
    added: 2,
    removed: 1,
  });
  assert.deepEqual(countChanges(diffLines("가\n나", "가")), {
    added: 0,
    removed: 1,
  });
});
