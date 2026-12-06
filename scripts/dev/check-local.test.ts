import assert from "node:assert/strict";
import test from "node:test";
import { catalogInputsChanged, fastPlan } from "./check-local-select.ts";

test("문서만 바꾸면 웹 단계와 Gradle 품질 검사, 품질 단계를 모두 건너뛴다", () => {
  const plan = fastPlan(["docs/prd.md", "AGENTS.md", "backend/docs/data-schema.md"]);
  assert.deepEqual({ web: plan.web, gradle: plan.gradle, quality: plan.quality }, { web: false, gradle: false, quality: false });
  assert.equal(plan.skipped.length, 3);
});

test("web 만 바꾸면 웹 단계와 품질의 웹 검사만 돈다", () => {
  const plan = fastPlan(["web/src/app/page.tsx"]);
  assert.deepEqual({ web: plan.web, gradle: plan.gradle, quality: plan.quality }, { web: true, gradle: false, quality: true });
  assert.match(plan.skipped.join("\n"), /arch-test/);
});

test("web 단위 테스트만 바꾸면 품질 단계도 건너뛴다", () => {
  const plan = fastPlan(["web/test/node/a.test.ts"]);
  assert.deepEqual({ web: plan.web, gradle: plan.gradle, quality: plan.quality }, { web: true, gradle: false, quality: false });
});

test("backend 만 바꾸면 웹 단계를 건너뛰고 구조 규칙과 Gradle 품질 검사를 돈다", () => {
  const plan = fastPlan(["backend/core/src/main/java/com/bifos/assistant/A.java"]);
  assert.deepEqual({ web: plan.web, gradle: plan.gradle, quality: plan.quality }, { web: false, gradle: true, quality: true });
});

test("--all 이거나 비교 기준이 없거나 바뀐 파일이 없거나 판정할 수 없는 파일이면 모두 돈다", () => {
  for (const plan of [fastPlan(["docs/prd.md"], true), fastPlan(null), fastPlan([]), fastPlan(["unknown/new.sh"])]) {
    assert.deepEqual(plan, { web: true, gradle: true, quality: true, skipped: [] });
  }
});

test("플러그인 버전 파일, CHANGELOG, assistant.json 이 바뀌거나 비교 기준이 없으면 인자 카탈로그 테스트를 돈다", () => {
  for (const file of ["connectors/gmail/.claude-plugin/plugin.json", "connectors/naver-blog/CHANGELOG.md", "connectors/tossinvest/assistant.json"]) {
    assert.equal(catalogInputsChanged([file]), true, file);
  }
  assert.equal(catalogInputsChanged(null), true);
});

test("플러그인의 다른 파일이나 다른 모듈만 바뀌면 인자 카탈로그 테스트를 건너뛴다", () => {
  assert.equal(catalogInputsChanged([]), false);
  assert.equal(catalogInputsChanged(["connectors/gmail/src/index.ts", "connectors/README.md", "docs/CHANGELOG.md", "connectors/gmail/docs/CHANGELOG.md"]), false);
});
