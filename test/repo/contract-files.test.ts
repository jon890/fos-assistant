import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { dirname, join, normalize } from "node:path";
import test from "node:test";

const ROOT = "contracts/control-plane";
const ENTRY = "openapi.yaml";
const COMMON = "common";

/** 영역 폴더로 둘 수 있는 이름이다. `/internal` 은 기능 영역이 아니고 common 은 둘 이상의 영역이 쓰는 스키마다. */
const AREAS = new Set([
  ...Object.keys(
    JSON.parse(readFileSync("scripts/docs/feature-areas.json", "utf8")).areas,
  ),
  "internal",
  COMMON,
]);

/** 계약 폴더 기준 파일 경로가 `<영역>/<도메인>.yaml` 이나 진입 파일인지 본다. */
function placeProblem(file: string): string | undefined {
  if (file === ENTRY) return undefined;
  const match = /^([a-z]+)\/(?:[a-z][a-z0-9-]*\.yaml|README\.md)$/.exec(file);
  if (match && AREAS.has(match[1])) return undefined;
  return `${file}: 계약은 <영역>/<도메인>.yaml 에 둔다`;
}

/** 도메인 파일은 자기 파일과 자기 영역의 common.yaml, 공용 폴더 common/ 만 가리킨다. 진입 파일은 모두 가리킬 수 있다. */
function refProblems(file: string, text: string): string[] {
  if (file === ENTRY) return [];
  const area = dirname(file);
  const problems: string[] = [];
  for (const [, target] of text.matchAll(/\$ref: *['"]?([^'"#\s]+)#/g)) {
    const to = normalize(join(area, target));
    const allowed =
      to === file ||
      dirname(to) === COMMON ||
      (area !== COMMON && to === `${area}/common.yaml`);
    if (!allowed)
      problems.push(
        `${file}: 다른 도메인의 ${to} 를 직접 가리킨다. 함께 쓰는 스키마는 common 으로 옮긴다`,
      );
  }
  return problems;
}

test("계약 파일은 영역 폴더의 도메인 파일로만 둔다", () => {
  const files = readdirSync(ROOT, { recursive: true, withFileTypes: true })
    .filter((entry) => entry.isFile())
    .map((entry) => join(entry.parentPath, entry.name).slice(ROOT.length + 1));
  assert.ok(files.includes(ENTRY));
  assert.ok(files.length > 1);
  assert.deepEqual(files.map(placeProblem).filter(Boolean), []);
});

test("도메인 파일은 다른 도메인 파일을 직접 가리키지 않는다", () => {
  const files = readdirSync(ROOT, { recursive: true, encoding: "utf8" }).filter(
    (file) => file.endsWith(".yaml"),
  );
  assert.deepEqual(
    files.flatMap((file) =>
      refProblems(file, readFileSync(join(ROOT, file), "utf8")),
    ),
    [],
  );
});

test("영역 폴더 밖의 파일과 모르는 영역을 잡는다", () => {
  for (const file of ["chat.yaml", "paths/chat.yaml", "chat/turn/send.yaml"])
    assert.ok(placeProblem(file), file);
  for (const file of [ENTRY, "chat/turn.yaml", "internal/README.md"])
    assert.equal(placeProblem(file), undefined, file);
});

test("다른 도메인을 직접 가리키는 참조를 잡고 common 을 거친 참조는 받는다", () => {
  const ref = (target: string) => `$ref: '${target}#/components/schemas/A'\n`;
  for (const target of [
    "../agent/skill.yaml",
    "./handoff.yaml",
    "../agent/common.yaml",
  ])
    assert.equal(refProblems("chat/turn.yaml", ref(target)).length, 1, target);
  for (const target of ["", "./common.yaml", "../common/error.yaml"])
    assert.deepEqual(refProblems("chat/turn.yaml", ref(target)), [], target);
  assert.equal(
    refProblems("common/a.yaml", ref("../chat/turn.yaml")).length,
    1,
  );
  assert.deepEqual(refProblems("common/a.yaml", ref("./error.yaml")), []);
  // 따옴표가 없는 참조와 한 줄로 적은 참조도 읽는다.
  assert.equal(
    refProblems("chat/turn.yaml", "items: { $ref: ../memory/memory.yaml#/x }")
      .length,
    1,
  );
});
