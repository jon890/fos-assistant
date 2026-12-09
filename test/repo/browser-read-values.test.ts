import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { limits, financialDomains } from "../../browser-image/service/read-values.ts";

test("이미지의 읽기 상한과 금융 도메인이 Control Plane 원본과 같다", () => {
  const root = new URL("../../backend/core/src/main/", import.meta.url);
  const source = readFileSync(new URL("java/com/bifos/assistant/browser/application/PageReadScript.java", root), "utf8");
  const keys = [...source.matchAll(/replace\("__([A-Z_]+)__", String.valueOf\(([A-Z_]+)\)\)/g)].map(match => match[2]);
  assert.deepEqual(Object.keys(limits).sort(), keys.sort());
  for (const [key, value] of Object.entries(limits)) {
    const raw = source.match(new RegExp(key + " = ([0-9_]+)"))?.[1];
    assert.equal(Number(raw?.replaceAll("_", "")), value, key);
  }
  assert.deepEqual(financialDomains, JSON.parse(readFileSync(new URL("resources/browser/financial-domains.json", root), "utf8")));
});
