import assert from "node:assert/strict";
import test from "node:test";
import { sharedCategoryName } from "../../packages/shared/src/lib/provider-label.ts";

test("관리자가 정한 공용 범주 이름이 있으면 그것을 쓴다", () => {
  assert.equal(sharedCategoryName("OpenAI", "openai-codex"), "OpenAI");
});

test("이름이 없으면 채운 첫 칸의 provider 표시 이름이다", () => {
  assert.equal(sharedCategoryName(null, "openai-codex"), "ChatGPT 구독");
  assert.equal(sharedCategoryName("  ", "openai-codex"), "ChatGPT 구독");
});

test("첫 칸이 provider 를 비운 옛 정의이거나 표가 모두 비었으면 기본 모델이다", () => {
  assert.equal(sharedCategoryName(null, null), "기본 모델");
  assert.equal(sharedCategoryName(undefined, undefined), "기본 모델");
});
