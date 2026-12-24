import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import test from "node:test";
import { jobsFor } from "./ci-paths.mjs";
import { isDoc, isDocsOnly } from "./docs-only.ts";

test("스펙과 설계, ADR, 모듈 문서만 바꾸면 문서만 바꾼 PR 이다", () => {
  assert.equal(
    isDocsOnly([
      "docs/features/chat/chat/spec.md",
      "docs/features/chat/chat/tasks/plan1/index.json",
      "docs/adr/INDEX.md",
      "backend/docs/data-schema.md",
      "web/AGENTS.md",
      "README.en.md",
    ]),
    true,
  );
});

test("문서가 아닌 파일이 하나라도 섞이거나 바뀐 파일을 찾지 못하면 전체 테스트를 돌린다", () => {
  assert.equal(isDocsOnly([]), false);
  for (const file of [
    "backend/core/src/main/java/A.java",
    "contracts/openapi.yaml",
    "scripts/ci/ci-paths.mjs",
    "docs/tool.ts",
  ])
    assert.equal(isDocsOnly(["docs/prd.md", file]), false, file);
});

test("비서의 실행이나 다른 검사가 읽는 글은 문서로 보지 않는다", () => {
  for (const file of [
    "hermes/plugins/example/skills/example/SKILL.md",
    "hermes/docs/contract/runs-api.md",
    "connectors/github/README.md",
    "playbook/browser/PLAYBOOK.md",
    "plugin-changes/example.md",
  ])
    assert.equal(isDoc(file), false, file);
});

test("저장소의 문서 가운데 무거운 CI 검사의 입력인 것은 없다", () => {
  const files = execFileSync("git", ["ls-files", "-z"], { encoding: "utf8" })
    .split("\0")
    .filter(isDoc);
  assert.ok(files.length > 0);
  assert.deepEqual(
    files.filter((file) => jobsFor(file).length > 0),
    [],
  );
});

test("문서만 바꾼 PR 의 unit 은 문서를 읽는 테스트를 돌리고 나머지 단위 테스트를 건너뛴다", () => {
  const ci = readFileSync(".github/workflows/ci.yml", "utf8");
  const unit = ci.split(/^ {2}unit:\n/m)[1].split(/^ {2}[\w-]+:\n/m)[0];
  const step = (name: string) =>
    unit.split(`- name: ${name}\n`)[1]?.split(/^ {6}- /m)[0] ?? "";
  assert.match(step("문서만 바꿨는지 보기"), /docs-only\.ts HEAD\^1/);
  assert.match(
    step("문서 테스트"),
    /if: steps\.docs\.outputs\.docs-only == 'true'[\s\S]*test\/repo\/\*\*\/\*\.test\.ts[\s\S]*scripts\/ci\/feature-covers\.test\.ts/,
  );
  for (const name of ["저장소 단위 테스트", "브라우저 이미지 단위 테스트"])
    assert.match(
      step(name),
      /if: steps\.docs\.outputs\.docs-only != 'true'/,
      name,
    );
});
