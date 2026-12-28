import assert from "node:assert/strict";
import test from "node:test";
import { fastPlan } from "./check-local-select.ts";

test("문서만 바꾸면 웹 단계와 Gradle 품질 검사, 품질 단계를 모두 건너뛴다", () => {
  const plan = fastPlan([
    "docs/prd.md",
    "AGENTS.md",
    "backend/docs/data-schema.md",
  ]);
  assert.deepEqual(
    { web: plan.web, gradle: plan.gradle, quality: plan.quality },
    { web: false, gradle: false, quality: false },
  );
  assert.deepEqual(plan.tests, []);
  assert.match(plan.skipped.join("\n"), /eval-bundles/);
  assert.match(plan.skipped.join("\n"), /profile-install/);
});

test("web 만 바꾸면 웹 단계와 품질의 웹 검사만 돈다", () => {
  const plan = fastPlan(["web/src/app/page.tsx"]);
  assert.deepEqual(
    { web: plan.web, gradle: plan.gradle, quality: plan.quality },
    { web: true, gradle: false, quality: true },
  );
  assert.match(plan.skipped.join("\n"), /arch-test/);
});

test("web 단위 테스트만 바꾸면 품질 단계도 건너뛴다", () => {
  const plan = fastPlan(["web/test/node/a.test.ts"]);
  assert.deepEqual(
    { web: plan.web, gradle: plan.gradle, quality: plan.quality },
    { web: true, gradle: false, quality: false },
  );
});

test("backend 만 바꾸면 웹 단계를 건너뛰고 구조 규칙과 Gradle 품질 검사를 돈다", () => {
  const plan = fastPlan([
    "backend/core/src/main/java/com/bifos/assistant/A.java",
  ]);
  assert.deepEqual(
    { web: plan.web, gradle: plan.gradle, quality: plan.quality },
    { web: false, gradle: true, quality: true },
  );
});

test("--all 이거나 비교 기준이 없거나 바뀐 파일이 없거나 판정할 수 없는 파일이면 웹과 품질 단계가 모두 돈다", () => {
  for (const plan of [
    fastPlan(["docs/prd.md"], true),
    fastPlan(null),
    fastPlan([]),
    fastPlan(["unknown/new.sh"]),
  ]) {
    assert.deepEqual(
      { web: plan.web, gradle: plan.gradle, quality: plan.quality },
      { web: true, gradle: true, quality: true },
    );
  }
});

test("특정 경로의 테스트는 자기 입력을 바꿨을 때만 돈다", () => {
  assert.deepEqual(
    fastPlan(["backend/quality/src/main/resources/quality/bundles/demo.json"])
      .tests,
    ["eval-bundles"],
  );
  assert.deepEqual(
    fastPlan(["hermes/plugins/dashboard-profile-api/profiles.py"]).tests,
    ["profile-install"],
  );
  assert.deepEqual(fastPlan(["hermes/plugins/fos-ctx/new_module.py"]).tests, [
    "profile-install",
  ]);
  assert.deepEqual(
    fastPlan(["backend/core/src/main/java/db/migration/V1.java"]).tests,
    ["purge-classification"],
  );
  assert.deepEqual(
    fastPlan([
      "backend/quality/src/main/resources/quality/bundles-extra/demo.json",
      "hermes/plugins/fos-ctx-extra/a.py",
    ]).tests,
    [],
  );
});

test("--all 이거나 비교 기준이 없으면 특정 경로의 테스트도 모두 돈다", () => {
  // 대상 목록 자체는 check-local-select.ts 가 갖는다. 모두 고르는지만 본다.
  const tests = fastPlan(null).tests;
  assert.ok(tests.includes("purge-classification"));
  assert.ok(tests.includes("connector-contract"));
  assert.deepEqual(fastPlan(["docs/prd.md"], true).tests, tests);
  assert.deepEqual(fastPlan([]).tests, []);
});

test("플러그인 README 변경은 계약 검사를 고르고 이름이 비슷한 경로는 건너뛴다", () => {
  assert.deepEqual(fastPlan(["connectors/gmail/README.md"]).tests, [
    "connector-contract",
  ]);
  assert.deepEqual(fastPlan(["connectors-extra/demo/README.md"]).tests, []);
});

test("플러그인 버전 파일, CHANGELOG, assistant.json 이 바뀌면 계약과 인자 카탈로그를 함께 검사한다", () => {
  for (const file of [
    "connectors/gmail/.claude-plugin/plugin.json",
    "connectors/gmail/CHANGELOG.md",
    "connectors/tossinvest/assistant.json",
  ]) {
    assert.deepEqual(
      fastPlan([file]).tests,
      ["connector-contract", "plugin-catalog"],
      file,
    );
  }
});

test("플러그인의 다른 파일만 바뀌면 인자 카탈로그 테스트를 건너뛰고 까닭을 남긴다", () => {
  const plan = fastPlan([
    "connectors/gmail/src/index.ts",
    "connectors/README.md",
    "web/CHANGELOG.md",
    "connectors/gmail/docs/CHANGELOG.md",
  ]);
  assert.ok(!plan.tests.includes("plugin-catalog"));
  assert.ok(plan.skipped.includes("plugin-catalog: 변경이 없어 건너뛴다."));
});

test("계약이나 변경 조각을 바꾸면 계약 변경 조각 검사가 돈다", () => {
  for (const file of [
    "contracts/control-plane/openapi.yaml",
    "contracts/control-plane/chat/turn.yaml",
    "contracts/changes/chat-card.patch.md",
    "contracts/README.md",
  ]) {
    assert.ok(fastPlan([file]).tests.includes("contract-fragments"), file);
  }
});

test("계약 밖만 바꾸면 계약 변경 조각 검사를 건너뛰고 까닭을 남긴다", () => {
  const plan = fastPlan([
    "backend/core/src/main/java/com/bifos/assistant/A.java",
    "docs/features/platform/api-contracts/design.md",
    "scripts/contracts/changes.ts",
  ]);
  assert.ok(!plan.tests.includes("contract-fragments"));
  assert.ok(plan.skipped.includes("contract-fragments: 변경이 없어 건너뛴다."));
});

test("플러그인 바뀐 점 조각만 바꾸면 플러그인 계약 검사도 돌지 않는다", () => {
  const plan = fastPlan(["connectors/changes/gmail/search.minor.md"]);
  assert.deepEqual(plan.tests, []);
  assert.deepEqual(fastPlan(["connectors/gmail/src/server.ts"]).tests, [
    "connector-contract",
  ]);
});
