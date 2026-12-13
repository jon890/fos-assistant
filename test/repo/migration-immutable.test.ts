// 코드 규칙: rule-50. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import {
  existsSync,
  globSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

const MAIN_DIR = join(import.meta.dirname, "../../backend/core/src/main");

/**
 * 이미 운영에 적용된 마이그레이션과 입력 리소스의 SHA-256 이다.
 *
 * Flyway 는 SQL 파일의 체크섬을 주석까지 포함해 계산하고, 기동할 때 적용 기록과 다르면 검증에서 멈춘다.
 * 그래서 적용된 파일은 주석 한 글자도 고치지 않는다. 2026-10-02 용어 변경이 V28 의 주석을 바꿔
 * 배포 직전에 되돌린 적이 있다. CI 는 빈 DB 에 처음부터 적용하므로 이 변화를 잡지 못한다.
 *
 * 새 마이그레이션을 운영에 배포한 뒤 그 파일을 이 목록에 더한다. 더하지 않은 새 파일은 검사하지 않는다.
 * SQL 파일은 기존 파일명을 쓰고, COMMENT 리소스는 comments/파일명.tsv를 키로 쓴다.
 * Java 소스와 playbook 원문은 src/main 기준 경로를 쓴다.
 */
const LOCKED: Record<string, string> = JSON.parse(
  readFileSync(join(import.meta.dirname, "migration-checksums.json"), "utf8"),
);

function assertLockedFiles(
  locked: Record<string, string>,
  directory = MAIN_DIR,
): void {
  const changed: string[] = [];
  for (const [file, expected] of Object.entries(locked)) {
    const path = file.startsWith("comments/")
      ? join(directory, "resources/db", file)
      : file.endsWith(".sql")
        ? join(directory, "resources/db/migration", file)
        : join(directory, file);
    assert.ok(existsSync(path), `적용된 마이그레이션이 사라졌다: ${file}`);
    const actual = createHash("sha256")
      .update(readFileSync(path))
      .digest("hex");
    if (actual !== expected) changed.push(file);
  }
  // 같은 버전의 새 원문도 Flyway 가 읽는 파일 목록과 체크섬을 바꾼다.
  const versions = new Set(
    Object.keys(locked).flatMap(
      (file) =>
        file.match(/^resources\/playbooks\/[^/]+-(\d{14})\//)?.[1] ?? [],
    ),
  );
  for (const version of versions) {
    for (const file of globSync(`resources/playbooks/*-${version}/**/*.md`, {
      cwd: directory,
    })) {
      assert.ok(
        Object.hasOwn(locked, file),
        `적용된 마이그레이션에 원문이 추가됐다: ${file}`,
      );
    }
  }
  assert.deepEqual(
    changed,
    [],
    `적용된 마이그레이션이 바뀌었다. 되돌린다: ${changed.join(", ")}`,
  );
}

test("적용된 마이그레이션 파일은 내용이 바뀌지 않는다", () => {
  assertLockedFiles(LOCKED);
});

test("잠근 COMMENT 리소스의 수정과 삭제도 기존 SQL 파일과 함께 검사한다", () => {
  const directory = mkdtempSync(join(tmpdir(), "schema-comments-immutable-"));
  const resource = "comments/V20261016075220.tsv";
  try {
    const db = join(directory, "resources/db");
    mkdirSync(join(db, "migration"), { recursive: true });
    mkdirSync(join(db, "comments"));
    const sql = "CREATE TABLE fixture (id BIGINT);";
    const tsv = "fixture\t*\t검사 테이블\n";
    writeFileSync(join(db, "migration/V1__fixture.sql"), sql);
    writeFileSync(join(db, resource), tsv);
    const locked = {
      "V1__fixture.sql": createHash("sha256").update(sql).digest("hex"),
      [resource]: createHash("sha256").update(tsv).digest("hex"),
    };
    assertLockedFiles(locked, directory);
    writeFileSync(join(db, resource), tsv.replace("검사", "바꾼"));
    assert.throws(
      () => assertLockedFiles(locked, directory),
      /마이그레이션이 바뀌었다.*comments\/V20261016075220.tsv/,
    );
    unlinkSync(join(db, resource));
    assert.throws(
      () => assertLockedFiles(locked, directory),
      /마이그레이션이 사라졌다.*comments\/V20261016075220.tsv/,
    );
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
});

test("적용된 playbook 원문을 수정하거나 삭제하거나 같은 버전에 추가하면 경로와 이유를 알린다", () => {
  const directory = mkdtempSync(join(tmpdir(), "playbook-immutable-"));
  const folder = "resources/playbooks/example-seed-20261206142728";
  const file = folder + "/handoff.md";
  const locked = { [file]: createHash("sha256").update("원문").digest("hex") };
  try {
    mkdirSync(join(directory, folder), { recursive: true });
    writeFileSync(join(directory, file), "원문");
    assertLockedFiles(locked, directory);
    writeFileSync(join(directory, file), "변경");
    assert.throws(
      () => assertLockedFiles(locked, directory),
      /마이그레이션이 바뀌었다.*handoff.md/,
    );
    unlinkSync(join(directory, file));
    assert.throws(
      () => assertLockedFiles(locked, directory),
      /마이그레이션이 사라졌다.*handoff.md/,
    );
    writeFileSync(join(directory, file), "원문");
    writeFileSync(join(directory, folder, "extra.md"), "추가");
    assert.throws(
      () => assertLockedFiles(locked, directory),
      /원문이 추가됐다.*extra.md/,
    );
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
});
