import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import { test } from "node:test";

const GLOBALS_CSS = join(import.meta.dirname, "../../src/app/globals.css");

test("휴대폰 키보드가 올라온 동안 넘겨받은 화면의 덮개는 보이는 화면의 위치와 높이를 따른다", async () => {
  /** 아이폰에서 키보드가 얇은 줄을 가리면(handoff-screen 스펙 REQ2, DECISION23) 이 규칙이 빠진 것이다. */
  const css = await readFile(GLOBALS_CSS, "utf8");
  const start = css.indexOf('html[data-keyboard="open"] [data-screen-stage]');
  assert.notEqual(
    start,
    -1,
    "globals.css 에 넘겨받은 화면의 키보드 규칙이 없다",
  );
  const block = css.slice(start, css.indexOf("}", start));
  assert.match(block, /top:\s*var\(--keyboard-viewport-top/);
  assert.match(block, /height:\s*var\(--keyboard-viewport-height/);
  const media = css.lastIndexOf("@media", start);
  assert.match(css.slice(media, start), /width < 1024px/);
});
