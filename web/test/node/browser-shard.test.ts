import assert from "node:assert/strict";
import {
  mkdtempSync,
  readFileSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { SHARDS } from "../../../scripts/ci/run/ci-required.ts";
import { PURE_SPECS, shardFiles } from "../browser/shard-files.ts";

function tempDir(t: { after: (fn: () => void) => void }) {
  const dir = mkdtempSync(join(tmpdir(), "browser-shard-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function split(dir: string, shards: string[], bothWidthsOnly = false) {
  const files = readdirSync(dir).sort();
  return shards.map((shard) => {
    const match = shardFiles(dir, shard, { bothWidthsOnly });
    assert.ok(Array.isArray(match));
    return files.filter((name) =>
      match.some((pattern) => pattern.test(join(dir, name))),
    );
  });
}

function spec(titles: string[]) {
  return titles.map((title) => `test("${title}", async () => {});\n`).join("");
}

test("긴 파일을 서로 나누고 새 파일도 한 번만 넣는다", (t) => {
  const dir = tempDir(t);
  writeFileSync(join(dir, "long.spec.ts"), "test(".repeat(5));
  writeFileSync(join(dir, "other.spec.ts"), "test(".repeat(4));
  writeFileSync(join(dir, "new.spec.ts"), "");
  assert.deepEqual(split(dir, ["1/2", "2/2"]), [
    ["long.spec.ts"],
    ["new.spec.ts", "other.spec.ts"],
  ]);
});

test("휴대폰 폭 shard 는 @both 테스트가 있는 파일만 넣고 태그 비율만큼 시간을 센다", (t) => {
  const dir = tempDir(t);
  // 테스트는 많지만 @both 가 하나뿐인 파일은 가벼운 파일로 센다.
  writeFileSync(
    join(dir, "many.spec.ts"),
    spec(["a @both", "b", "c", "d", "e", "f"]),
  );
  writeFileSync(join(dir, "all.spec.ts"), spec(["a @both", "b @both"]));
  writeFileSync(join(dir, "half.spec.ts"), spec(["a @both", "b"]));
  writeFileSync(join(dir, "none.spec.ts"), spec(["a", "b", "c"]));
  assert.deepEqual(split(dir, ["1/2", "2/2"], true), [
    ["all.spec.ts"],
    ["half.spec.ts", "many.spec.ts"],
  ]);
});

test("실제 spec 을 나눈 묶음을 합치면 서버 없는 spec 을 뺀 목록과 같고 겹치지 않는다", () => {
  const dir = join(import.meta.dirname, "../browser");
  const all = readdirSync(dir).filter((name) => name.endsWith(".spec.ts"));
  for (const name of PURE_SPECS)
    assert.ok(all.includes(name), `목록에 없는 파일이 있다: ${name}`);
  const specs = all.filter((name) => !PURE_SPECS.includes(name));
  for (const bothWidthsOnly of [false, true]) {
    const count = bothWidthsOnly ? SHARDS.mobile : SHARDS.desktop;
    const shards = Array.from(
      { length: count },
      (_, index) => `${index + 1}/${count}`,
    );
    const groups = split(dir, shards, bothWidthsOnly);
    const merged = groups.flat().sort();
    assert.equal(new Set(merged).size, merged.length, "겹친 파일이 있다");
    for (const group of groups) assert.ok(group.length > 0, "빈 shard 가 있다");
    const expected = bothWidthsOnly
      ? specs.filter((name) =>
          /test\(\s*["'`][^"'`]* @both["'`]/.test(
            readFileSync(join(dir, name), "utf8"),
          ),
        )
      : specs;
    assert.deepEqual(merged, [...expected].sort());
  }
});

test("범위 밖의 브라우저 shard 번호로 검사를 건너뛰지 않는다", () => {
  for (const shard of ["0/2", "3/2", "2", "1/2/3"]) {
    assert.throws(
      () => shardFiles(import.meta.dirname, shard),
      /번호가 잘못됐다/,
    );
  }
});
