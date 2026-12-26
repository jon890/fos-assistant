import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

/**
 * 서버를 Gradle 모듈로 더 나눌 때 모듈 이름을 손으로 적은 목록에서 새 모듈이 빠지면, 그 검사는 실패하지 않고 범위만 줄어든다.
 * settings.gradle.kts 의 모듈을 원본으로 삼아 그 목록들을 대조한다. 까닭은 ADR-20261225 / shared-crypto-modules 가 갖는다.
 */
const ROOT = fileURLToPath(new URL("../../", import.meta.url));
const read = (file: string) => readFileSync(join(ROOT, file), "utf8");

const include = /^include\((.+)\)$/m.exec(read("backend/settings.gradle.kts"));
assert.ok(include, "backend/settings.gradle.kts 의 include 를 찾지 못했다");
const MODULES = [...include[1].matchAll(/"([^"]+)"/g)].map((match) => match[1]);

/** 파일마다 모듈 하나가 있어야 하는 표기다. */
const LISTS: [string, (module: string) => string[]][] = [
  [".gitignore", (m) => [`backend/${m}/build/`]],
  ["backend/Dockerfile", (m) => [`COPY ${m} ./${m}\n`]],
  [
    ".github/workflows/ci-backend.yml",
    (m) => [`:${m}:test`, `backend/${m}/build/test-results`],
  ],
  [
    "scripts/checks/repo/quality-report.mjs",
    (m) =>
      ["main", "test", "testFixtures"]
        .filter((set) => existsSync(join(ROOT, `backend/${m}/src/${set}`)))
        .map((set) => `backend/${m}/build/reports/checkstyle/${set}.xml`),
  ],
  [
    "scripts/checks/migrations/migration-test-prune.ts",
    (m) => [`"backend/${m}/src/test/java"`],
  ],
  ["test/repo/connector-neutral.test.ts", (m) => [`"backend/${m}/src/main"`]],
  [
    "test/repo/doc-code-references.test.ts",
    (m) =>
      ["main", "test", "testFixtures"]
        .map((set) => `backend/${m}/src/${set}/java/com/bifos/assistant`)
        .filter((root) => existsSync(join(ROOT, root)))
        .map((root) => `"${root}"`),
  ],
  [
    "backend/app/src/test/java/com/bifos/assistant/architecture/SourceCodeRulesTest.java",
    (m) => [`"${m}/src/main/java"`],
  ],
  [
    "backend/app/src/test/java/com/bifos/assistant/architecture/SettingDefaultRulesTest.java",
    (m) => [`"${m}/src/main/java"`],
  ],
  [
    "test/repo/service-time-zone.test.ts",
    (m) =>
      ["java", "resources"]
        .map((kind) => `backend/${m}/src/main/${kind}`)
        .filter((root) => existsSync(join(ROOT, root)))
        .map((root) => `"${root}"`),
  ],
  [
    "backend/core/src/test/java/com/bifos/assistant/hermes/ModelAnswerFieldNamesTest.java",
    // 이 검사는 처음부터 admin 을 읽지 않는다. 모델이 답하는 JSON 을 admin 이 다루지 않는다.
    (m) => (m === "admin" ? [] : [`"${m}/src/main"`]),
  ],
  [
    "backend/app/src/test/java/com/bifos/assistant/connector/browserlock/BrowserApprovalQueueFlowTest.java",
    (m) => [`"${m}/src/main/java"`],
  ],
  [
    "backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginSubmitWatchCallersTest.java",
    (m) => [`Path.of("${m}/src/main/java")`],
  ],
];

test("서버의 Gradle 모듈은 모듈을 적은 검사 목록에 빠짐없이 있다", () => {
  assert.ok(MODULES.length > 0);
  const missing = LISTS.flatMap(([file, marks]) => {
    const text = read(file);
    return MODULES.flatMap(marks)
      .filter((mark) => !text.includes(mark))
      .map((mark) => `${file}: ${mark.trim()}`);
  });
  assert.deepEqual(missing, [], "목록에 새 모듈을 더한다");
});

test("Gradle 빌드는 모든 모듈에 재작성을 걸고 app 이 모든 모듈을 싣는다", () => {
  const build = read("backend/build.gradle.kts");
  const rewrite = /val rewriteTaskPaths = listOf\((.+?)\)/.exec(build)?.[1];
  assert.deepEqual(
    [...(rewrite ?? "").matchAll(/":([^"]+)"/g)].map((match) => match[1]),
    MODULES,
  );
  const app = build.slice(build.indexOf('project(":app") {'));
  for (const module of MODULES.filter((name) => name !== "app")) {
    assert.ok(
      app.includes(`add("implementation", project(":${module}"))`),
      `app 이 ${module} 의 운영 코드를 싣지 않는다`,
    );
    assert.match(
      app,
      new RegExp(`add\\("test\\w+", ${module}TestClasses\\)`),
      `구조 검사가 ${module} 의 테스트 클래스를 읽지 않는다`,
    );
  }
});
