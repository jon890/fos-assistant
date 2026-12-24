import assert from "node:assert/strict";
import test from "node:test";
import { isoToSeoulInput, seoulInputToIso } from "../../src/lib/attention.ts";

test("기한 입력은 서울의 벽시계로 읽고 그대로 되돌린다", () => {
  assert.equal(seoulInputToIso("2026-10-05T18:00"), "2026-10-05T09:00:00.000Z");
  assert.equal(isoToSeoulInput("2026-10-05T09:00:00Z"), "2026-10-05T18:00");
  assert.equal(isoToSeoulInput(null), "");
});

test("빈 기한이나 형식이 틀린 기한은 없는 기한이다", () => {
  assert.equal(seoulInputToIso(""), null);
  assert.equal(seoulInputToIso("내일"), null);
});
