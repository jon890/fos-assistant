import assert from "node:assert/strict";
import { test } from "node:test";
import { escapeFolds } from "../../src/components/browser/use-screen-escape.ts";

test("넘겨받은 화면이 열린 동안 Esc 는 화면을 접는다", () => {
  /** 스펙 REQ5, DECISION37 의 Esc 가 화면을 접지 않으면 깨진다. */
  assert.equal(escapeFolds({ key: "Escape", isComposing: false }, false), true);
});

test("다른 키와 한글 조합 중의 Esc 는 화면을 접지 않는다", () => {
  /** 글자를 넣다 조합을 끝내는 Esc 로 화면이 닫히면 깨진다. */
  assert.equal(escapeFolds({ key: "Enter", isComposing: false }, false), false);
  assert.equal(escapeFolds({ key: "Escape", isComposing: true }, false), false);
});

test("화면 밖의 확인 창이나 메뉴가 열려 있으면 그 층이 Esc 를 받게 넘긴다", () => {
  /** 답장 메뉴나 스킬 목록을 닫으려던 Esc 가 화면까지 접으면 깨진다. */
  assert.equal(escapeFolds({ key: "Escape", isComposing: false }, true), false);
});
