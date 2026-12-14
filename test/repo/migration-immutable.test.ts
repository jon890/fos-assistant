// 코드 규칙: rule-50. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import {
  existsSync,
  globSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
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

// 관리자 기능으로 전환하기 전에 배포한 원문과 시드만 허용한다. 체크섬 갱신과 별개로 고정한다.
const playbookFolders = [
  "29cm-co-kr-seed-20261206142832",
  "browser-open-first-20261206142814",
  "browser-payment-handoff-20261206142823",
  "browser-seed-20261206142748",
  "browser-single-screen-20261206142809",
  "cgv-co-kr-seed-20261206142833",
  "coupang-cleanup-20261206142748",
  "coupang-login-url-20261206142813",
  "coupang-seed-20261206142728",
  "coupang-shopping-20261206142834",
  "coupang-terms-20261206142820",
  "gov24-seed-20261206142830",
  "kt-membership-seed-20261206142833",
  "lottecinema-co-kr-seed-20261206142833",
  "megabox-co-kr-seed-20261206142833",
  "musinsa-com-seed-20261206142832",
  "naver-blog-seed-20261206142728",
  "naver-shopping-append-20261206142758",
  "naver-shopping-browser-20261206142829",
  "naver-shopping-cleanup-20261206142748",
  "naver-shopping-seed-20261206142728",
  "naver-shopping-single-screen-20261206142809",
  "oliveyoung-cleanup-20261206142748",
  "oliveyoung-seed-20261206142728",
  "oliveyoung-shopping-20261206142834",
];
const playbookMigrations = [
  "V20261206142728__SeedServicePlaybooks.java",
  "V20261206142748__SeedBrowserPlaybook.java",
  "V20261206142758__AppendPlaybookSections.java",
  "V20261206142809__browser_single_screen_playbooks.java",
  "V20261206142813__coupang_login_playbook.java",
  "V20261206142814__browser_open_first_playbook.java",
  "V20261206142820__coupang_terms_playbook.java",
  "V20261206142823__browser_payment_handoff_playbook.java",
  "V20261206142829__shopping_browser_playbook.java",
  "V20261206142830__gov24_playbook.java",
  "V20261206142832__seed_musinsa_29cm_playbooks.java",
  "V20261206142833__movie_booking_playbooks.java",
  "V20261206142834__shopping_browser_playbooks.java",
];

function checkPlaybookSeeds(directory: string) {
  const folders = readdirSync(join(directory, "resources/playbooks")).sort();
  assert.deepEqual(
    folders,
    playbookFolders,
    "기존 playbook 폴더만 유지한다. 새 원문은 관리자 기능으로 등록한다.",
  );
  const java = join(directory, "java/db/migration");
  const seeds = globSync("**/*.java", { cwd: java })
    .filter(
      (file) =>
        /playbook/i.test(file) ||
        /PlaybookFormat|playbooks\/|--file--|SeedServicePlaybooks|AppendPlaybookSections/.test(
          readFileSync(join(java, file), "utf8"),
        ),
    )
    .sort();
  assert.deepEqual(
    seeds,
    playbookMigrations,
    "새 playbook 시드 클래스는 만들지 않는다. 관리자 기능으로 등록한다.",
  );
  checkPlaybookSql(join(directory, "resources/db/migration"), LOCKED);
}

function checkPlaybookSql(directory: string, locked: Record<string, string>) {
  for (const file of globSync("**/*.sql", { cwd: directory })) {
    if (Object.hasOwn(locked, file)) continue;
    // 기존 SQL의 설명 주석은 작업 지식 설계 문서의 경로를 가리키기도 한다.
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
  "공용 playbook은 관리자 기능으로만 넣고 기존 원문 폴더와 시드 클래스만 남긴다",
  {
    skip:
      !existsSync(join(MAIN_DIR, "java")) &&
      !existsSync(join(MAIN_DIR, "resources/playbooks")),
  },
  () => checkPlaybookSeeds(MAIN_DIR),
);

test("새 버전 폴더와 이름에 playbook이 없는 시드도 거절하고 일반 마이그레이션은 허용한다", (t) => {
  const directory = mkdtempSync(join(tmpdir(), "playbook-seeds-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const root = join(directory, "resources/playbooks");
  const java = join(directory, "java/db/migration");
  mkdirSync(join(directory, "resources/db/migration"), { recursive: true });
  mkdirSync(java, { recursive: true });
  for (const name of playbookFolders)
    mkdirSync(join(root, name), { recursive: true });
  for (const name of playbookMigrations) writeFileSync(join(java, name), "");
  writeFileSync(join(java, "V1__ordinary.java"), "class V1__ordinary {}");
  checkPlaybookSeeds(directory);
  const extra = join(root, "example-org-seed-20261215000000");
  mkdirSync(extra);
  assert.throws(() => checkPlaybookSeeds(directory), /기존 playbook 폴더/);
  rmSync(extra, { recursive: true });
  writeFileSync(
    join(java, "V2__add_site.java"),
    'String root = "/playbooks/";',
  );
  assert.throws(() => checkPlaybookSeeds(directory), /새 playbook 시드/);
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
