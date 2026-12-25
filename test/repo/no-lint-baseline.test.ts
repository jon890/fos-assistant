// 코드 규칙: rule-45. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { existsSync, readdirSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

const ROOT = join(import.meta.dirname, "../..");

test("lint 와 Checkstyle 의 기존 위반 목록을 두지 않는다", () => {
  // oxlint 는 저장소 root 의 이 파일에 적힌 위반을 실패시키지 않는다. `--suppress-all` 이 만든다.
  assert.equal(
    existsSync(join(ROOT, "oxlint-suppressions.json")),
    false,
    "oxlint-suppressions.json 을 지우고 위반을 고친다",
  );
  assert.deepEqual(
    readdirSync(join(ROOT, "backend/config/checkstyle"))
      .filter((name) => !name.startsWith("."))
      .sort(),
    ["checkstyle.xml", "suppressions.xml"],
    "위반 목록을 따로 두지 않는다. 설계상 예외만 suppressions.xml 에 둔다",
  );
});
