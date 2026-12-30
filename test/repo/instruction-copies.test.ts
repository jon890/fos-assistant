import assert from "node:assert/strict";
import { globSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

const BACKEND = join(
  dirname(fileURLToPath(import.meta.url)),
  "../..",
  "backend",
);
const PACKAGE =
  "core/src/main/java/com/bifos/assistant/instruction/application";
/** 사본은 빈 DB 의 첫 채우기만, 변경 파일은 기동 확인만 읽는다. */
const READERS = [
  `${PACKAGE}/InstructionChanges.java`,
  `${PACKAGE}/InstructionCopies.java`,
];
/** 사본을 읽는 클래스를 쓰는 곳이다. 배포 전 확인은 첫 채우기를 미리 보고 DB 와 다른 사본을 알리려고 읽는다. */
const COPY_USERS = [
  "app/src/main/java/com/bifos/assistant/InstructionCheckApplication.java",
  `${PACKAGE}/InstructionChanges.java`,
  `${PACKAGE}/InstructionCheck.java`,
  `${PACKAGE}/InstructionCopies.java`,
  `${PACKAGE}/InstructionStartup.java`,
];

/** 문자열 안에서 `instructions/` 폴더를 경로로 쓴 꼴이다. 주석의 문서 경로는 걸리지 않는다. */
const COPY_PATH = /"[^"\n]*(?<![\w-])instructions\/[^"\n]*"/;

function serverFiles(): string[] {
  return globSync(["**/src/main/**/*.java", "**/src/main/resources/*.yml"], {
    cwd: BACKEND,
    exclude: ["**/build/**", "**/.gradle/**"],
  });
}

function filesWith(pattern: RegExp): string[] {
  return serverFiles()
    .filter((file) => pattern.test(readFileSync(join(BACKEND, file), "utf8")))
    .sort();
}

test("지시문의 사본과 변경 파일은 첫 채우기와 기동 확인, 배포 전 확인 말고 어느 서버 코드도 읽지 않는다", () => {
  assert.deepEqual(filesWith(COPY_PATH), READERS);
  assert.deepEqual(filesWith(/\bInstructionCopies\b/), COPY_USERS);
});

test("사본 경로를 쓴 문자열만 찾는다", () => {
  assert.match(
    'Path.of("src/main/resources/db/instructions/sample.md")',
    COPY_PATH,
  );
  assert.match('load("classpath:instructions/*.md")', COPY_PATH);
  assert.doesNotMatch("/** db/instructions/README.md 가 갖는다 */", COPY_PATH);
  assert.doesNotMatch('path("/shared-instructions/preview")', COPY_PATH);
});
