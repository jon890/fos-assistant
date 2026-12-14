import assert from "node:assert/strict";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { shardFiles } from "../browser/shard-files.ts";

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
