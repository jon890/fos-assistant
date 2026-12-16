import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { limits } from "../../browser-image/service/read-values.ts";

const pageReadScript = readFileSync(
  new URL(
    "../../backend/core/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java",
    import.meta.url,
  ),
  "utf8",
);

test("Control Plane과 이미지의 페이지 읽기 상한이 같다", () => {
  for (const [name, limit] of Object.entries(limits)) {
    const match = pageReadScript.match(
      new RegExp(`static final int ${name} = ([0-9_]+);`),
    );
    assert.ok(match, `${name} 상한이 Java에 있다`);
    assert.equal(Number(match[1].replaceAll("_", "")), limit, name);
  }
});
