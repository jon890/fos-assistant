import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import {
  limits,
  financialDomains,
} from "../../browser-image/service/read-values.ts";
import { render, RESOURCE } from "../../scripts/dev/generate-page-read.ts";

const root = new URL("../../backend/core/src/main/", import.meta.url);

test("Control Plane 의 읽기 식 리소스가 이미지의 원본에서 다시 만든 것과 바이트까지 같다", () => {
  assert.equal(
    readFileSync(RESOURCE, "utf8"),
    render(),
    "node scripts/dev/generate-page-read.ts 로 다시 만든다",
  );
});

test("Control Plane 이 답을 옮길 때 쓰는 상한과 금융 도메인이 이미지의 원본과 같다", () => {
  const source = readFileSync(
    new URL(
      "java/com/bifos/assistant/browser/application/PageReadScript.java",
      root,
    ),
    "utf8",
  );
  for (const [key, value] of Object.entries(limits)) {
    const raw = source.match(new RegExp(" " + key + " = ([0-9_]+);"))?.[1];
    assert.equal(Number(raw?.replaceAll("_", "")), value, key);
  }
  assert.deepEqual(
    financialDomains,
    JSON.parse(
      readFileSync(
        new URL("resources/browser/financial-domains.json", root),
        "utf8",
      ),
    ),
  );
});
