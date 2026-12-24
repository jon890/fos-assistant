// 코드 규칙: rule-54. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// 테스트 자원의 application.yml 은 클래스패스에서 실제 설정을 가려 smokeRun 이 테스트 설정으로 뜬다.
import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");
const HIDES_MAIN_CONFIG =
  /\/src\/(?!main\/)[^/]+\/resources\/(?:config\/)?application\.(?:ya?ml|properties)$/;

test("테스트 자원은 실제 설정과 같은 이름의 설정 파일을 두지 않는다", () => {
  const files = trackedWorktreeFiles(ROOT, ["backend"]).filter((file) =>
    file.includes("/resources/"),
  );
  assert.ok(files.length > 0, "검사할 자원 목록이 비었다");
  assert.deepEqual(
    files.filter((file) => HIDES_MAIN_CONFIG.test(file)),
    [],
    "application-test.yml 처럼 profile 이름을 붙인다",
  );
});

test("이름을 나누지 않은 테스트 설정만 잡는다", () => {
  for (const file of [
    "backend/app/src/test/resources/application.yml",
    "backend/core/src/testFixtures/resources/application.properties",
    "backend/core/src/test/resources/config/application.yaml",
  ])
    assert.match(file, HIDES_MAIN_CONFIG);
  for (const file of [
    "backend/core/src/main/resources/application.yml",
    "backend/core/src/testFixtures/resources/application-test.yml",
  ])
    assert.doesNotMatch(file, HIDES_MAIN_CONFIG);
});
