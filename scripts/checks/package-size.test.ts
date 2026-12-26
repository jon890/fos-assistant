import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { oversized, report, sourceFiles } from "./package-size.ts";

const files = (folder: string, count: number) =>
  Array.from({ length: count }, (_, i) => `${folder}/C${i}.java`);

test("기준을 넘은 패키지만 많은 순서로 알리고 package-info 와 다른 파일은 세지 않는다", () => {
  assert.deepEqual(
    oversized(
      [
        ...files("a/application/service", 2),
        "a/application/service/package-info.java",
        "a/application/service/note.md",
        ...files("a/application/support", 3),
        ...files("b/infra", 4),
      ],
      2,
    ),
    [
      { name: "b.infra", count: 4 },
      { name: "a.application.support", count: 3 },
    ],
  );
});

test("알릴 것이 없으면 요약을 비우고, 있으면 패키지와 개수를 적는다", () => {
  assert.equal(report([]), "");
  const text = report([{ name: "b.infra", count: 16 }]);
  assert.match(text, /나눌 때가 된/);
  assert.match(text, /\| `b\.infra` \| 16 \|/);
});

test("여러 Gradle 모듈의 운영 소스를 함께 읽고 테스트 소스와 소스 없는 폴더는 건너뛴다", () => {
  const root = mkdtempSync(join(tmpdir(), "package-size-"));
  const write = (path: string) => {
    mkdirSync(join(root, path, ".."), { recursive: true });
    writeFileSync(join(root, path), "");
  };
  write("backend/core/src/main/java/com/bifos/assistant/a/A.java");
  write("backend/user/src/main/java/com/bifos/assistant/a/B.java");
  write("backend/core/src/test/java/com/bifos/assistant/a/ATest.java");
  write("backend/core/build.gradle.kts");
  const java = sourceFiles(root).filter((file) => file.endsWith(".java"));
  assert.deepEqual(java.toSorted(), ["a/A.java", "a/B.java"]);
});
