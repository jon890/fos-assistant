import assert from "node:assert/strict";
import test from "node:test";
import { savedByLabel } from "../../packages/admin/src/lib/shared-instructions-api.ts";

test("마지막으로 고친 사람은 배포, 지운 사용자, 고친 적 없음을 나눈다", () => {
  const at = "2026-12-04T01:00:00Z";
  assert.equal(savedByLabel("관리자", at, null), "관리자");
  assert.equal(savedByLabel(null, at, null), "지운 사용자");
  assert.equal(savedByLabel(null, at, "SEED"), "첫 채우기");
  assert.equal(savedByLabel(null, at, "CHANGE"), "배포로 바뀜");
  assert.equal(savedByLabel(null, null, null), "-");
});
