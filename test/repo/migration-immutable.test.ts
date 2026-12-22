// 코드 규칙: rule-50. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import {
  existsSync,
  globSync,
  lstatSync,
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
const BACKEND_DIR = join(import.meta.dirname, "../../backend");

/**
 * 기준 스냅샷과 그 뒤 운영에 적용된 마이그레이션의 SHA-256 이다.
 *
 * Flyway 는 SQL 파일의 체크섬을 주석까지 포함해 계산하고, 기동할 때 적용 기록과 다르면 검증에서 멈춘다.
 * 그래서 적용된 파일은 주석 한 글자도 고치지 않는다. 2026-10-02 용어 변경이 V28 의 주석을 바꿔
 * 배포 직전에 되돌린 적이 있다. CI 는 빈 DB 에 처음부터 적용하므로 이 변화를 잡지 못한다.
 * 기준 스냅샷은 운영에서 돌지 않지만 새 설치가 옛 사슬과 같게 시작하는 근거라 함께 잠근다
 * (backend/docs/adr/ADR-20261216-migration-baseline.md).
 *
 * 새 마이그레이션을 운영에 배포한 뒤 그 파일을 이 목록에 더한다. 더하지 않은 새 파일은 검사하지 않는다.
 * SQL 파일은 파일명을, Java 소스는 src/main 기준 경로를 키로 쓴다.
 */
const LOCKED: Record<string, string> = JSON.parse(
  readFileSync(join(import.meta.dirname, "migration-checksums.json"), "utf8"),
);

const playbookSeedPattern =
  /PlaybookFormat|playbooks\/|--file--|task-knowledge/;

/** 공용 playbook 은 관리자 기능으로만 넣는다. 옛 시드 원문 폴더와 시드 클래스는 기준 스냅샷으로 합쳤다. */
function checkPlaybookSeeds(directory: string) {
  assert.ok(
    !existsSync(join(directory, "resources/playbooks")),
    "playbook 원문 폴더를 다시 만들지 않는다. 관리자 기능으로 등록한다.",
  );
  const java = join(directory, "java/db/migration");
  const seeds = existsSync(java)
    ? globSync("**/*.java", { cwd: java }).filter(
        (file) =>
          /playbook/i.test(file) ||
          playbookSeedPattern.test(readFileSync(join(java, file), "utf8")),
      )
    : [];
  assert.deepEqual(
    seeds,
    [],
    "playbook 시드 클래스는 만들지 않는다. 관리자 기능으로 등록한다.",
  );
  checkPlaybookSql(join(directory, "resources/db/migration"), LOCKED);
}

function checkPlaybookSql(directory: string, locked: Record<string, string>) {
  for (const file of globSync("**/*.sql", { cwd: directory })) {
    // 잠근 기준 스냅샷의 공용 playbook 파일은 옛 시드의 결과를 옮긴 것이라 예외다.
    if (Object.hasOwn(locked, file)) continue;
    // SQL 의 설명 주석은 작업 지식 설계 문서의 경로를 가리키기도 한다.
    const sql = readFileSync(join(directory, file), "utf8").replace(
      /^\s*--\s+.*$/gm,
      "",
    );
    assert.doesNotMatch(
      sql,
      /task-knowledge|--file--/i,
      `새 playbook SQL 시드는 만들지 않는다. 관리자 기능으로 등록한다: ${file}`,
    );
  }
}

// migration-versions.test.ts는 SQL만 둔 임시 저장소에 이 검사 파일을 복사해 실행한다.
test(
  "공용 playbook은 관리자 기능으로만 넣고 원문 폴더와 시드 클래스를 두지 않는다",
  { skip: !existsSync(join(MAIN_DIR, "resources/db/migration")) },
  () => checkPlaybookSeeds(MAIN_DIR),
);

test("playbook 원문 폴더와 이름에 playbook이 없는 시드도 거절하고 일반 마이그레이션은 허용한다", (t) => {
  const directory = mkdtempSync(join(tmpdir(), "playbook-seeds-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const java = join(directory, "java/db/migration");
  mkdirSync(join(directory, "resources/db/migration"), { recursive: true });
  checkPlaybookSeeds(directory);
  mkdirSync(java, { recursive: true });
  writeFileSync(join(java, "V1__ordinary.java"), "class V1__ordinary {}");
  checkPlaybookSeeds(directory);
  const folder = join(
    directory,
    "resources/playbooks/example-org-seed-20261215000000",
  );
  mkdirSync(folder, { recursive: true });
  assert.throws(() => checkPlaybookSeeds(directory), /원문 폴더/);
  rmSync(join(directory, "resources/playbooks"), { recursive: true });
  writeFileSync(
    join(java, "V2__add_site.java"),
    'String root = "/playbooks/";',
  );
  assert.throws(() => checkPlaybookSeeds(directory), /playbook 시드 클래스/);
});

function checkPlaybookHistoryAccess(backend: string) {
  const inputs = globSync(
    ["**/src/main/**/*", "**/*.gradle.kts", "Dockerfile"],
    {
      cwd: backend,
      exclude: ["**/build/**", "**/.gradle/**"],
    },
  );
  for (const file of inputs) {
    const input = join(backend, file);
    if (!lstatSync(input).isFile()) continue;
    assert.ok(
      !readFileSync(input, "utf8").includes("playbook-history"),
      `서버나 빌드에서 이력 사본 폴더를 참조하지 않는다: ${file}`,
    );
  }
}

test("서버와 빌드는 공용 playbook 이력 사본 폴더를 참조하지 않는다", () => {
  checkPlaybookHistoryAccess(BACKEND_DIR);
});

test("저장소의 이력 사본은 허용하고 서버 코드에서 그 경로를 참조하면 거절한다", (t) => {
  const repo = mkdtempSync(join(tmpdir(), "playbook-history-guard-"));
  t.after(() => rmSync(repo, { recursive: true, force: true }));
  const history = join(repo, "playbook-history/example-org");
  mkdirSync(history, { recursive: true });
  writeFileSync(join(history, "PLAYBOOK.md"), "# 사본");
  const java = join(repo, "backend/core/src/main/java");
  mkdirSync(java, { recursive: true });
  checkPlaybookHistoryAccess(join(repo, "backend"));
  writeFileSync(
    join(java, "Example.java"),
    'class Example { String path = "playbook-history"; }',
  );
  assert.throws(
    () => checkPlaybookHistoryAccess(join(repo, "backend")),
    /Example\.java/,
  );
});

test("잠긴 SQL과 설명 주석은 허용하고 새 작업 지식 SQL 시드는 컬렉션이나 문서 key로 막는다", (t) => {
  const directory = mkdtempSync(join(tmpdir(), "playbook-sql-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const locked = { "V1__old.sql": "locked" };
  writeFileSync(join(directory, "V1__old.sql"), "SELECT 'task-knowledge';");
  const file = join(directory, "V2__new.sql");
  writeFileSync(
    file,
    "-- docs/features/memory/task-knowledge/design.md\nSELECT 1;",
  );
  checkPlaybookSql(directory, locked);
  for (const value of ["task-knowledge", "example-org--file--main"]) {
    writeFileSync(file, `INSERT INTO memory VALUES ('${value}');`);
    assert.throws(
      () => checkPlaybookSql(directory, locked),
      /새 playbook SQL 시드.*V2__new.sql/,
    );
  }
});

function assertLockedFiles(
  locked: Record<string, string>,
  directory = MAIN_DIR,
): void {
  const changed: string[] = [];
  for (const [file, expected] of Object.entries(locked)) {
    const path = file.endsWith(".sql")
      ? join(directory, "resources/db/migration", file)
      : join(directory, file);
    assert.ok(existsSync(path), `적용된 마이그레이션이 사라졌다: ${file}`);
    const actual = createHash("sha256")
      .update(readFileSync(path))
      .digest("hex");
    if (actual !== expected) changed.push(file);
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

test("잠근 SQL과 Java 마이그레이션의 수정과 삭제를 알린다", (t) => {
  const directory = mkdtempSync(join(tmpdir(), "migration-immutable-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  mkdirSync(join(directory, "resources/db/migration"), { recursive: true });
  mkdirSync(join(directory, "java/db/migration"), { recursive: true });
  const sql = "CREATE TABLE fixture (id BIGINT);";
  const java = "class V2__Fixture {}";
  const javaFile = "java/db/migration/V2__Fixture.java";
  writeFileSync(join(directory, "resources/db/migration/V1__fixture.sql"), sql);
  writeFileSync(join(directory, javaFile), java);
  const locked = {
    "V1__fixture.sql": createHash("sha256").update(sql).digest("hex"),
    [javaFile]: createHash("sha256").update(java).digest("hex"),
  };
  assertLockedFiles(locked, directory);
  writeFileSync(join(directory, javaFile), java + " ");
  assert.throws(
    () => assertLockedFiles(locked, directory),
    /마이그레이션이 바뀌었다.*V2__Fixture.java/,
  );
  unlinkSync(join(directory, "resources/db/migration/V1__fixture.sql"));
  assert.throws(
    () => assertLockedFiles(locked, directory),
    /마이그레이션이 사라졌다.*V1__fixture.sql/,
  );
});
