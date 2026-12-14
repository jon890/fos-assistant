import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { pageExpression } from "../../browser-image/service/page-read.ts";
import {
  financialDomains,
  limits,
} from "../../browser-image/service/read-values.ts";

const source = readFileSync(
  new URL("../../browser-image/service/page-read.ts", import.meta.url),
  "utf8",
);

test("이미지 읽기 식의 생성 결과와 상한 및 금융 도메인을 대조한다", () => {
  assert.match(source, /export function pageExpression/);
  assert.match(pageExpression(), /MAX_TEXT/);
  assert.equal(limits.MAX_TEXT, 20000);
  assert.ok(financialDomains);
});
