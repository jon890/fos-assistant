import assert from "node:assert/strict";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { shardFiles, splitFiles } from "../browser/shard-files.ts";
import { checkTests } from "../browser/shard-report.ts";

test("긴 파일을 서로 나누고 새 파일도 한 번만 넣으며 제외한 파일은 넣지 않는다", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "browser-shard-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const files = [
    "long.spec.ts",
    "other.spec.ts",
    "new.spec.ts",
    "skip.spec.ts",
  ];
  for (const [index, name] of files.entries()) {
    writeFileSync(join(dir, name), "test(".repeat([5, 4, 0, 7][index]));
  }
  const groups = ["1/2", "2/2"].map((shard) => {
    const match = shardFiles(dir, shard, ["skip.spec.ts"]);
    assert.ok(Array.isArray(match));
    return files.filter((name) =>
      match.some((pattern) => pattern.test(join(dir, name))),
    );
  });
  assert.deepEqual(groups, [
    ["long.spec.ts"],
    ["other.spec.ts", "new.spec.ts"],
  ]);
});

test("범위 밖의 브라우저 shard 번호로 검사를 건너뛰지 않는다", () => {
  for (const shard of ["0/2", "3/2", "2", "1/2/3"]) {
    assert.throws(
      () => shardFiles(import.meta.dirname, shard),
      /번호가 잘못됐다/,
    );
  }
});

test("shard 안에서도 긴 파일을 나누고 입력 순서에 상관없이 같은 파일을 한 번씩 배정한다", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "browser-shard-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const files = ["b.spec.ts", "a.spec.ts", "c.spec.ts", "d.spec.ts"];
  files.forEach((name, i) =>
    writeFileSync(join(dir, name), "test(".repeat([4, 4, 2, 1][i])),
  );
  const groups = splitFiles(dir, files, 2);
  assert.deepEqual(groups, [
    ["a.spec.ts", "c.spec.ts"],
    ["b.spec.ts", "d.spec.ts"],
  ]);
  assert.deepEqual(splitFiles(dir, files.toReversed(), 2), groups);
  assert.deepEqual(splitFiles(dir, files, 1), [files.toSorted()]);
});

test("중첩된 테스트를 순서와 무관하게 대조하고 같은 수의 누락과 중복도 잡는다", () => {
  const spec = (id: string) => ({
    id,
    title: id,
    tests: [{ projectName: "desktop", results: [{ status: "passed" }] }],
  });
  const suites = (...ids: string[]) => [
    { specs: [spec("첫 검사")], suites: [{ specs: ids.map(spec) }] },
  ];
  const expected = suites("두 번째", "마지막");
  checkTests(expected, suites("마지막", "두 번째"));
  const empty = suites("두 번째", "마지막");
  empty[0].specs[0].tests[0].results = [];
  assert.throws(() => checkTests(expected, empty), /실행 결과가 없는/);
  assert.throws(() => checkTests(expected, suites("두 번째")), /마지막/);
  assert.throws(
    () => checkTests(expected, suites("두 번째", "두 번째")),
    /두 번째/,
  );
  assert.throws(
    () => checkTests(expected, suites("두 번째", "다른 검사")),
    /다른 검사/,
  );
  assert.throws(() => checkTests([], []), /비어/);
});
