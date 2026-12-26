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
import { dirname, join } from "node:path";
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
 * 비서 DB 의 SQL 은 파일명을, Java 소스는 core 의 src/main 기준 경로를, 평가 DB 의 SQL 은 backend 기준 경로를 키로 쓴다.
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

/** 따옴표 안의 세미콜론에서는 나누지 않는다. */
function sqlStatements(sql: string): string[] {
  return sql.match(/(?:'(?:[^'\\]|\\.|'')*'|[^;'])+/gs) ?? [];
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
    // 지우기는 시드가 아니다. 글을 넣거나 고치는 문장만 본다.
    const seeds = sqlStatements(sql).filter(
      (statement) =>
        /\b(insert|update|replace)\b/i.test(statement) &&
        /task-knowledge|--file--/i.test(statement),
    );
    assert.deepEqual(
      seeds,
      [],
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

/**
 * 저장소 루트의 playbook 폴더를 가리키는 표현이다. playbook 은 서버에서도 흔한 낱말이라 경로로 쓴 꼴만 찾는다.
 * 차례대로 `playbook/…`, `…/playbook`, 따옴표로 끝나는 이름, 설정 파일의 값이다.
 * browser-playbook/ 같은 다른 폴더 이름은 걸리지 않는다.
 */
const playbookFolderPattern =
  /(?<![\w-])playbook\/|\/playbook(?![\w-])|(?<![\w-])playbook["'`]|[:=][ \t]*playbook[ \t]*(?:$|[}#])/m;
/** 구매 일 결과 JSON 의 필드 이름이다. 폴더를 가리키지 않는다. */
const playbookJsonField = /\.put\("playbook",|\boutcome\.path\("playbook"\)/g;
/** 빌드 파일에는 `COPY playbook /app` 처럼 따옴표 없이도 쓰므로 홀로 쓴 이름도 찾는다. */
const playbookWord = /(?<![\w-])playbook(?![\w-])/;

function checkPlaybookCopyAccess(backend: string) {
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
    const text = readFileSync(input, "utf8").replace(playbookJsonField, "");
    const buildFile = /(?:\.gradle\.kts|Dockerfile)$/.test(file);
    assert.ok(
      !playbookFolderPattern.test(text) &&
        !(buildFile && playbookWord.test(text)),
      `서버나 빌드에서 playbook 사본 폴더를 참조하지 않는다: ${file}`,
    );
  }
}

test("서버와 빌드는 공용 playbook 사본 폴더를 참조하지 않는다", () => {
  checkPlaybookCopyAccess(BACKEND_DIR);
});

test("저장소의 사본은 허용하고 서버 코드, 설정, 마이그레이션, 빌드 파일에서 그 경로를 참조하면 거절한다", (t) => {
  const repo = mkdtempSync(join(tmpdir(), "playbook-copies-guard-"));
  t.after(() => rmSync(repo, { recursive: true, force: true }));
  const copies = join(repo, "playbook/example-org");
  mkdirSync(copies, { recursive: true });
  writeFileSync(join(copies, "PLAYBOOK.md"), "# 사본");
  const backend = join(repo, "backend");
  const java = "core/src/main/java/Example.java";
  const migration = "core/src/main/java/db/migration/V2__add_site.java";
  const config = "app/src/main/resources/application.yml";
  const build = "core/build.gradle.kts";
  for (const file of [java, migration, config, build, "Dockerfile"])
    mkdirSync(dirname(join(backend, file)), { recursive: true });

  for (const [file, text] of [
    [
      java,
      "/** 공용 playbook 은 docs/features/browser/browser-playbook/ 을 본다. */",
    ],
    [java, 'json.put("playbook", version); outcome.path("playbook");'],
    [config, "bundle: playbook:browser#all"],
  ]) {
    writeFileSync(join(backend, file), text);
    checkPlaybookCopyAccess(backend);
    rmSync(join(backend, file));
  }
  for (const [file, text] of [
    [java, 'Path.of("playbook/browser/PLAYBOOK.md")'],
    [java, 'Path.of("..", "playbook")'],
    [java, 'root.resolve("../playbook")'],
    [migration, 'Files.walk(Path.of("../../playbook"))'],
    [config, "playbook-dir: ../playbook"],
    [config, "playbook-dir: playbook"],
    [config, "playbook-dir: ${PLAYBOOK_DIR:playbook}"],
    [build, 'from(rootProject.file("../playbook"))'],
    ["Dockerfile", "COPY playbook /app/copies"],
  ]) {
    writeFileSync(join(backend, file), text);
    assert.throws(
      () => checkPlaybookCopyAccess(backend),
      /playbook 사본 폴더를 참조하지 않는다/,
      `${file}: ${text}`,
    );
    rmSync(join(backend, file));
  }
});

test("잠긴 SQL과 설명 주석, 지우기는 허용하고 글을 넣거나 고치는 새 작업 지식 SQL 시드는 컬렉션이나 문서 key로 막는다", (t) => {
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
  const deletion =
    "DELETE FROM memory WHERE collection = 'task-knowledge' AND title = 'a;b';";
  writeFileSync(file, `${deletion}\nUPDATE memory SET revision = 1;`);
  checkPlaybookSql(directory, locked);
  for (const value of ["task-knowledge", "example-org--file--main"]) {
    for (const seed of [
      `INSERT INTO memory VALUES ('${value}');`,
      `INSERT INTO memory VALUES ('첫 줄; 둘째 줄', '${value}');`,
      `update memory set content = '새 글' where document_key = '${value}';`,
    ]) {
      writeFileSync(file, `${deletion}\n${seed}`);
      assert.throws(
        () => checkPlaybookSql(directory, locked),
        /새 playbook SQL 시드.*V2__new.sql/,
      );
    }
  }
});

function assertLockedFiles(
  locked: Record<string, string>,
  directory = MAIN_DIR,
  backend = BACKEND_DIR,
): void {
  const changed: string[] = [];
  for (const [file, expected] of Object.entries(locked)) {
    // 평가 DB 의 SQL 은 비서 DB 와 폴더가 달라 backend 기준 경로를 키로 쓴다
    const path = file.startsWith("quality/")
      ? join(backend, file)
      : file.endsWith(".sql")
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

test("잠근 평가 DB의 SQL이 바뀌면 알린다", (t) => {
  const backend = mkdtempSync(join(tmpdir(), "migration-immutable-"));
  t.after(() => rmSync(backend, { recursive: true, force: true }));
  const file = "quality/src/main/resources/db/eval-migration/V1__fixture.sql";
  const sql = "CREATE TABLE fixture (id BIGINT);";
  mkdirSync(dirname(join(backend, file)), { recursive: true });
  writeFileSync(join(backend, file), sql);
  const locked = { [file]: createHash("sha256").update(sql).digest("hex") };
  assertLockedFiles(locked, MAIN_DIR, backend);
  writeFileSync(join(backend, file), `${sql} `);
  assert.throws(
    () => assertLockedFiles(locked, MAIN_DIR, backend),
    /마이그레이션이 바뀌었다.*V1__fixture.sql/,
  );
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
