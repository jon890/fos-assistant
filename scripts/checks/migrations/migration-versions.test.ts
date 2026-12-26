import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import {
  mkdtempSync,
  mkdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { dirname, join, resolve } from "node:path";
import { tmpdir } from "node:os";
import test from "node:test";

const script = resolve(import.meta.dirname, "./check-migration-versions.mjs");
const directory = "backend/core/src/main/resources/db/migration";

function check(added: string[], existing = ["V80__old.sql"], sql?: string) {
  const root = mkdtempSync(join(tmpdir(), "migration-versions-"));
  try {
    const migrations = join(root, directory);
    mkdirSync(migrations, { recursive: true });
    for (const file of existing)
      writeFileSync(join(migrations, file), "CREATE TABLE legacy (id INT);\n");
    const git = (...args: string[]) =>
      execFileSync("git", args, { cwd: root, stdio: "pipe" });
    git("init", "--quiet");
    git("add", ".");
    git(
      "-c",
      "user.name=Test",
      "-c",
      "user.email=test@example.com",
      "commit",
      "--quiet",
      "-m",
      "base",
    );
    for (const file of added)
      writeFileSync(join(migrations, file), sql ?? "SELECT 1;\n");
    const args = sql === undefined ? ["HEAD"] : ["--check-comments", "HEAD"];
    return spawnSync(process.execPath, [script, ...args], {
      cwd: root,
      encoding: "utf8",
    });
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
}

/** 기준 스냅샷과 Java 마이그레이션 폴더를 함께 둔 임시 저장소에서 검사한다. */
function checkBaseline(
  added: { sql?: string[]; java?: string[] },
  options: { snapshotAdded?: boolean; configured?: string } = {},
) {
  const root = mkdtempSync(join(tmpdir(), "migration-baseline-"));
  try {
    const migrations = join(root, directory);
    const java = join(root, "backend/core/src/main/java/db/migration");
    for (const dir of [migrations, java]) mkdirSync(dir, { recursive: true });
    const snapshot = () => {
      writeFileSync(
        join(migrations, "V20261001000001__baseline_schema.sql"),
        "SELECT 1;\n",
      );
      writeFileSync(
        join(migrations, "V20261001000002__baseline_playbooks.sql"),
        "SELECT 1;\n",
      );
    };
    writeFileSync(join(java, "V81__Old.java"), "class V81__Old {}\n");
    if (!options.snapshotAdded) snapshot();
    if (options.configured) {
      writeFileSync(
        join(root, "backend/core/src/main/resources/application.yml"),
        `spring:\n  flyway:\n    baseline-on-migrate: true\n    baseline-version: "${options.configured}"\n`,
      );
    }
    const git = (...args: string[]) =>
      execFileSync("git", args, { cwd: root, stdio: "pipe" });
    git("init", "--quiet");
    git("add", ".");
    git(
      "-c",
      "user.name=Test",
      "-c",
      "user.email=test@example.com",
      "commit",
      "--quiet",
      "-m",
      "base",
    );
    // 옛 파일을 지우는 PR 처럼 스냅샷을 이번 변경에서 db/migration 에 둔다.
    if (options.snapshotAdded) snapshot();
    for (const file of added.sql ?? [])
      writeFileSync(join(migrations, file), "SELECT 1;\n");
    for (const file of added.java ?? [])
      writeFileSync(join(java, file), "class Probe {}\n");
    return spawnSync(process.execPath, [script, "HEAD"], {
      cwd: root,
      encoding: "utf8",
    });
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
}

test("기준 버전보다 큰 새 SQL 과 Java 마이그레이션은 허용한다", () => {
  const result = checkBaseline({
    sql: ["V20261001000003__after.sql"],
    java: ["V20261001000004__After.java"],
  });
  assert.equal(result.status, 0, result.stderr);
});

test("스냅샷을 db/migration 에 두는 변경은 통과하고 그 뒤에도 기준 버전 이하의 새 파일을 거절한다", () => {
  const moved = checkBaseline({}, { snapshotAdded: true });
  assert.equal(moved.status, 0, moved.stderr);
  for (const snapshotAdded of [true, false]) {
    const result = checkBaseline(
      { sql: ["V20261001000000__late.sql"] },
      { snapshotAdded },
    );
    assert.equal(result.status, 1, String(snapshotAdded));
    assert.match(result.stderr, /기준 버전 20261001000002 이하/);
  }
});

test("기준 버전 이하의 새 SQL 과 Java 는 번호를 다시 예약하라고 거절한다", () => {
  for (const added of [
    { sql: ["V20261001000002__same.sql"] },
    { sql: ["V20261001000000__late.sql"] },
    { java: ["V20261001000001__Late.java"] },
  ]) {
    const result = checkBaseline(added);
    assert.equal(result.status, 1, JSON.stringify(added));
    assert.match(result.stderr, /기준 버전 20261001000002 이하/);
  }
});

test("운영 설정의 기준 버전이 스냅샷보다 높으면 그 버전 이하의 새 파일도 거절한다", () => {
  const configured = "20261001000005";
  const late = checkBaseline(
    { sql: ["V20261001000004__late.sql"] },
    { configured },
  );
  assert.equal(late.status, 1);
  assert.match(late.stderr, /기준 버전 20261001000005 이하/);
  const after = checkBaseline(
    { sql: ["V20261001000006__after.sql"] },
    { configured },
  );
  assert.equal(after.status, 0, after.stderr);
});

test("기존 숫자 버전과 이미 머지된 시각 버전은 그대로 허용한다", () => {
  assert.equal(
    check(
      [],
      ["V80__old.sql", "V82__merged.sql", "V20990101000000__merged.sql"],
    ).status,
    0,
  );
});

test("새 UTC 시각 버전과 뒤늦게 도착한 낮은 시각 버전을 허용한다", () => {
  assert.equal(
    check(
      ["V20261001000000__late.sql"],
      ["V80__old.sql", "V20261002000000__first.sql"],
    ).status,
    0,
  );
});

test("새 숫자 버전과 시각 형식 밖의 SQL 을 거절한다", () => {
  for (const file of [
    "V83__new.sql",
    "V20261001__short.sql",
    "R__repeat.sql",
    "wrong.sql",
    "V20261001000000__.sql",
  ]) {
    const result = check([file]);
    assert.equal(result.status, 1, file);
    assert.match(result.stderr, /형식/);
  }
});

test("같은 시각 버전과 기존 버전의 Flyway 표기 중복을 거절한다", () => {
  for (const files of [
    ["V20261001000000__a.sql", "V20261001000000__b.sql"],
    ["V080__copy.sql"],
    ["V80_0__copy.sql"],
  ]) {
    const result = check(files);
    assert.equal(result.status, 1);
    assert.match(result.stderr, /버전 중복/);
  }
});

/**
 * 기준 브랜치가 작업 브랜치보다 앞선 상황을 만든다. main 에만 있는 파일은 작업 트리에 없다.
 * 경로는 저장소 root 기준이다.
 */
function checkAgainstAdvancedBase(
  baseOnly: string[],
  added: string[],
  options: {
    fork?: string[];
    removedOnBase?: string[];
    removedHere?: string[];
    sql?: (file: string) => string;
  } = {},
) {
  const root = mkdtempSync(join(tmpdir(), "migration-merge-"));
  try {
    const git = (...args: string[]) =>
      execFileSync(
        "git",
        ["-c", "user.name=Test", "-c", "user.email=test@example.com", ...args],
        { cwd: root, stdio: "pipe" },
      );
    const write = (
      files: string[],
      sql: (file: string) => string = () => "SELECT 1;\n",
    ) => {
      for (const file of files) {
        mkdirSync(dirname(join(root, file)), { recursive: true });
        writeFileSync(join(root, file), sql(file));
      }
    };
    git("init", "--quiet");
    write([`${directory}/V80__old.sql`, ...(options.fork ?? [])]);
    git("add", ".");
    git("commit", "--quiet", "-m", "fork");
    git("branch", "work");
    write(baseOnly);
    for (const file of options.removedOnBase ?? []) rmSync(join(root, file));
    git("add", "--all");
    git("commit", "--quiet", "--allow-empty", "-m", "main");
    git("branch", "advanced");
    git("checkout", "--quiet", "work");
    mkdirSync(join(root, directory), { recursive: true });
    for (const file of options.removedHere ?? []) rmSync(join(root, file));
    write(added, options.sql);
    return spawnSync(process.execPath, [script, "advanced"], {
      cwd: root,
      encoding: "utf8",
    });
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
}

const javaDirectory = "backend/core/src/main/java/db/migration";
const stamp = "V20261001000000";

for (const [label, main, mine] of [
  [
    "SQL 과 SQL",
    `${directory}/${stamp}__a.sql`,
    `${directory}/${stamp}__b.sql`,
  ],
  [
    "main 의 Java 와 새 SQL",
    `${javaDirectory}/${stamp}__Seed.java`,
    `${directory}/${stamp}__b.sql`,
  ],
  [
    "main 의 SQL 과 새 Java",
    `${directory}/${stamp}__a.sql`,
    `${javaDirectory}/${stamp}__Seed.java`,
  ],
  [
    "Java 와 Java",
    `${javaDirectory}/${stamp}__One.java`,
    `${javaDirectory}/${stamp}__Two.java`,
  ],
] as const) {
  test(`기준 브랜치에만 있는 파일과 버전이 겹치면 두 파일을 알리고 거절한다: ${label}`, () => {
    const result = checkAgainstAdvancedBase([main], [mine]);
    assert.equal(result.status, 1, result.stdout);
    assert.ok(result.stderr.includes(`advanced:${main}`), result.stderr);
    assert.ok(result.stderr.includes(mine), result.stderr);
    assert.match(result.stderr, /번호를 다시 예약/);
  });
}

test("작업 트리 안의 SQL 과 Java, Java 와 Java 버전 겹침을 거절한다", () => {
  for (const added of [
    [`${directory}/${stamp}__a.sql`, `${javaDirectory}/${stamp}__Seed.java`],
    [
      `${javaDirectory}/${stamp}__One.java`,
      `${javaDirectory}/${stamp}__Two.java`,
    ],
  ]) {
    const result = checkAgainstAdvancedBase([], added);
    assert.equal(result.status, 1, result.stdout);
    assert.match(result.stderr, /버전 중복/);
  }
});

test("작업 브랜치나 기준 브랜치가 지우거나 이름을 바꾼 파일은 중복으로 세지 않는다", () => {
  const old = `${directory}/${stamp}__old.sql`;
  for (const renamed of [
    `${directory}/${stamp}__new.sql`,
    `${javaDirectory}/${stamp}__New.java`,
  ]) {
    const here = checkAgainstAdvancedBase([], [renamed], {
      fork: [old],
      removedHere: [old],
    });
    assert.equal(here.status, 0, here.stderr);
    const onBase = checkAgainstAdvancedBase([renamed], [], {
      fork: [old],
      removedOnBase: [old],
    });
    assert.equal(onBase.status, 0, onBase.stderr);
  }
});

test("기준 브랜치와 같은 경로의 파일은 모듈 이동 전 경로여도 중복으로 세지 않는다", () => {
  const file = `${directory}/${stamp}__a.sql`;
  const java = `${javaDirectory}/V20261001000001__Seed.java`;
  const result = checkAgainstAdvancedBase(
    [file.replace("backend/core/", "backend/"), java],
    [file, java],
  );
  assert.equal(result.status, 0, result.stderr);
});

test("새 SQL 에서 컬럼별 COMMENT 를 확인하며 주석과 제약 조건을 구별한다", () => {
  const file = "V20261001000000__comments.sql";
  const result = check(
    [file],
    undefined,
    `
    CREATE TABLE sample (
      id INT COMMENT '식별자',
      amount DECIMAL(8, 2) /* COMMENT '설명처럼 보이는 주석' */,
      state ENUM('COMMENT', 'a,b') COMMENT '   ',
      CONSTRAINT pk PRIMARY KEY (id)
    ) ENGINE = InnoDB;

    ALTER TABLE sample
      ADD COLUMN description VARCHAR(80) DEFAULT 'COMMENT ''가짜''; , )',
      ADD COLUMN enabled BOOLEAN COMMENT '켜졌는가',
      ADD INDEX ix_amount (amount) COMMENT '금액 색인';
  `,
  );
  assert.equal(result.status, 1);
  assert.deepEqual(result.stderr.trim().split("\n"), [
    `COMMENT 누락: ${directory}/${file} (컬럼 sample.amount)`,
    `COMMENT 누락: ${directory}/${file} (컬럼 sample.state)`,
    `COMMENT 누락: ${directory}/${file} (테이블 sample)`,
    `COMMENT 누락: ${directory}/${file} (컬럼 sample.description)`,
  ]);
});

test("새 SQL 에 설명이 있으면 main 에 이미 있는 SQL 의 옛 정의와 함께 통과한다", () => {
  const result = check(
    ["V20261001000000__comments.sql"],
    undefined,
    `
    CREATE TABLE IF NOT EXISTS sample (
      id INT COMMENT '식별자',
      PRIMARY KEY (id)
    ) COMMENT = '표 설명';
    ALTER TABLE sample ADD (
      first_value JSON COMMENT '첫 값',
      second_value VARCHAR(80) COMMENT '쉼표, 괄호), 인용부호 '' 포함'
    );
    ALTER TABLE sample ADD score DECIMAL(8, 2) COMMENT '점수';
  `,
  );
  assert.equal(result.status, 0, result.stderr);
});

test("존재하지 않는 날짜와 범위 밖 시각을 거절한다", () => {
  for (const stamp of [
    "20260230000000",
    "20261301000000",
    "20261001240000",
    "20261001006000",
    "20261001000060",
  ]) {
    const result = check([`V${stamp}__invalid.sql`]);
    assert.equal(result.status, 1, stamp);
    assert.match(result.stderr, /올바른 UTC/);
  }
});

test("지금보다 1일 넘게 미래인 시각을 거절한다", () => {
  const stamp = new Date(Date.now() + 2 * 24 * 60 * 60 * 1000)
    .toISOString()
    .replace(/\D/g, "")
    .slice(0, 14);
  const result = check([`V${stamp}__future.sql`]);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /1일 넘게 미래/);
});

test("1일 안의 시각은 허용하고 기준 ref 가 없으면 실패한다", () => {
  const stamp = new Date(Date.now() + 23 * 60 * 60 * 1000)
    .toISOString()
    .replace(/\D/g, "")
    .slice(0, 14);
  assert.equal(check([`V${stamp}__near.sql`]).status, 0);
  const result = spawnSync(
    process.execPath,
    [script, "refs/heads/missing-numbering-test"],
    { encoding: "utf8" },
  );
  assert.equal(result.status, 1);
});

test("기존 불변 검사도 시각 버전의 체크섬 변경을 잡는다", () => {
  const root = mkdtempSync(join(tmpdir(), "migration-checksums-"));
  try {
    mkdirSync(join(root, directory), { recursive: true });
    mkdirSync(join(root, "test/repo"), { recursive: true });
    const file = "V20261001000000__locked.sql";
    const sql = "SELECT 1;\n";
    writeFileSync(join(root, directory, file), sql);
    writeFileSync(
      join(root, "test/repo/migration-checksums.json"),
      JSON.stringify({
        [file]: createHash("sha256").update(sql).digest("hex"),
      }),
    );
    const immutable = join(root, "test/repo/migration-immutable.test.ts");
    writeFileSync(
      immutable,
      readFileSync(
        join(
          import.meta.dirname,
          "../../../test/repo/migration-immutable.test.ts",
        ),
      ),
    );
    // 부모의 테스트 IPC 를 물려받지 않고 별도 검사 프로세스의 종료 코드를 읽는다.
    const env = { ...process.env };
    delete env.NODE_TEST_CONTEXT;
    const run = () =>
      spawnSync(process.execPath, ["--test", immutable], {
        encoding: "utf8",
        env,
      });
    assert.equal(run().status, 0);
    writeFileSync(join(root, directory, file), `${sql}-- 바뀐 주석\n`);
    const result = run();
    assert.equal(result.status, 1);
    assert.match(result.stdout, /적용된 마이그레이션이 바뀌었다/);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

const evalDirectory = "backend/quality/src/main/resources/db/eval-migration";

test("평가 DB 와 비서 DB 는 이력이 따로라 두 폴더의 버전이 같아도 허용하고, 평가 DB 폴더 안의 겹침은 거절한다", () => {
  const apart = checkAgainstAdvancedBase(
    [`${directory}/${stamp}__a.sql`],
    [`${evalDirectory}/${stamp}__b.sql`],
  );
  assert.equal(apart.status, 0, apart.stderr);

  const overlapping = checkAgainstAdvancedBase(
    [`${evalDirectory}/${stamp}__a.sql`],
    [`${evalDirectory}/${stamp}__b.sql`],
  );
  assert.equal(overlapping.status, 1);
  assert.match(overlapping.stderr, /버전 중복/);
});

test("평가 DB 폴더의 새 SQL 도 UTC 시각 버전만 허용한다", () => {
  const result = checkAgainstAdvancedBase([], [`${evalDirectory}/V1__a.sql`]);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /YYYYMMDDHHMMSS/);
});

test("평가 DB 의 SQL 에 DROP 권한이 필요한 문장이 있으면 거절하고 주석의 낱말은 허용한다", () => {
  // 저장소를 만들고 검사를 돌리는 데 시간이 걸려, 문장마다 파일 하나로 두고 한 번에 검사한다
  const cases = [
    ["DROP TABLE eval_item;", 1],
    ["ALTER TABLE eval_item DROP COLUMN rule;", 1],
    ["TRUNCATE TABLE eval_item;", 1],
    ["RENAME TABLE eval_item TO eval_answer;", 1],
    ["ALTER TABLE eval_item RENAME TO eval_answer;", 1],
    ["UPDATE eval_run SET kind = '--'; DROP TABLE eval_item;", 1],
    ["INSERT INTO eval_item (note) VALUES ('it''s DROP');", 0],
    ["/* it's */ DROP TABLE eval_item; SELECT 'a';", 1],
    ["# it's\nDROP TABLE eval_item; SELECT 'a';", 1],
    ["SELECT \"it's\"; DROP TABLE eval_item; SELECT 'a';", 1],
    ["SELECT 'a\\\nb'; DROP TABLE eval_item; SELECT 'a';", 1],
    ['SELECT "--"; DROP TABLE eval_item;', 1],
    ["/*!80000 DROP TABLE eval_item */;", 1],
    ["/* DROP 을 쓰지 않는다 */ SELECT 1;", 0],
    ["ALTER TABLE eval_item RENAME COLUMN rule TO rule_text;", 0],
    ["ALTER TABLE eval_item RENAME  COLUMN rule TO rule_text;", 0],
    ["ALTER TABLE eval_item RENAME\n  INDEX idx_a TO idx_b;", 0],
    ["UPDATE eval_item SET score = TRUNCATE(score, 1);", 0],
    ["-- DROP 을 쓰지 않는다\nCREATE TABLE sample (id BIGINT);", 0],
  ] as const;
  const fileOf = (index: number) =>
    `${evalDirectory}/V202612261200${String(index).padStart(2, "0")}__case.sql`;
  const { status, stderr } = checkAgainstAdvancedBase(
    [],
    cases.map((_, index) => fileOf(index)),
    {
      sql: (file) =>
        cases[cases.findIndex((_, index) => fileOf(index) === file)][0],
    },
  );
  assert.equal(status, 1);
  for (const [index, [sql, refused]] of cases.entries())
    assert.equal(stderr.includes(fileOf(index)), refused === 1, sql);
});
