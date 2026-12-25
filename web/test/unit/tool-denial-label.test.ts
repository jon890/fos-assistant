import assert from "node:assert/strict";
import { test } from "node:test";
import { toolDenialLabel } from "../../packages/admin/src/lib/quality-api.ts";

test("서버가 도구를 막은 이유를 코드 대신 쉬운 한국어로 보인다", () => {
  assert.equal(
    toolDenialLabel("NOT_READY"),
    "플러그인 연결이 준비되지 않았어요",
  );
});

test("화면이 모르는 이유가 와도 코드를 함께 적어 보인다", () => {
  assert.equal(
    toolDenialLabel("NEW_REASON"),
    "아직 설명이 없는 이유예요 (NEW_REASON)",
  );
  assert.equal(
    toolDenialLabel("toString"),
    "아직 설명이 없는 이유예요 (toString)",
  );
});
