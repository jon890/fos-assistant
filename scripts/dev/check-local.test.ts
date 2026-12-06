import assert from "node:assert/strict";
import test from "node:test";
import { fastPlan } from "./check-local.ts";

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
