#!/usr/bin/env node
// 코드 규칙: rule-50. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// main 에 없던 SQL 은 UTC 시각 버전을 쓴다. 기존 파일의 체크섬 검사는 별도로 유지한다.
// 작업 트리와 기준 브랜치의 SQL, Java 마이그레이션을 합쳐 같은 버전의 다른 파일이 없어야 한다.
// 비서 DB 와 평가 DB 는 이력이 따로라 폴더마다 따로 본다. 평가 DB 의 계정에는 DROP 권한이 없어 그 폴더의 SQL 에 DROP, TRUNCATE, 표 이름 바꾸기를 쓰지 않는다.
// 비서 DB 의 main 에 없던 SQL 과 Java 마이그레이션은 기준 버전보다 커야 한다(backend/docs/adr/ADR-20261216-migration-baseline.md).
import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { basename, resolve } from "node:path";
import { missingMigrationComments } from "./migration-comments.mjs";

const directory = "backend/core/src/main/resources/db/migration";
const evalDirectory = "backend/quality/src/main/resources/db/eval-migration";
const legacyDirectory = "backend/src/main/resources/db/migration";
const javaDirectory = "backend/core/src/main/java/db/migration";
const legacyJavaDirectory = "backend/src/main/java/db/migration";
const applicationYml = "backend/core/src/main/resources/application.yml";
/** 비서 DB 다. 경로를 옮기기 전의 폴더와 Java 마이그레이션도 함께 본다. */
const assistantDb = {
  sql: directory,
  java: javaDirectory,
  sources: [
    [legacyDirectory, ".sql"],
    [legacyJavaDirectory, ".java"],
    [directory, ".sql"],
    [javaDirectory, ".java"],
  ],
};
/** 평가 DB 다. 처음부터 이 폴더에 있었고 기준 스냅샷이 없다. */
const evalDb = { sql: evalDirectory, sources: [[evalDirectory, ".sql"]] };
const args = process.argv.slice(2);
const checkComments = args.includes("--check-comments");
const [base = "origin/main"] = args.filter((arg) => arg !== "--check-comments");

function migrationRelative(file) {
  const normalized = String(file).replaceAll("\\", "/");
  return normalized.replace(/^.*db\/(?:eval-)?migration\//, "");
}

/** Flyway 처럼 선행 0 과 끝의 0 구간을 버리고 점과 밑줄을 같은 구분자로 읽은 숫자 목록이다. 숫자 버전이 아니면 null 이다. */
function versionParts(name) {
  const version = /^V(.+?)__/.exec(name)?.[1];
  if (!version || !/^\d+(?:[._]\d+)*$/.test(version)) return null;
  const parts = version.split(/[._]/).map((part) => BigInt(part));
  while (parts.length > 1 && parts.at(-1) === 0n) parts.pop();
  return parts;
}

function compareVersions(left, right) {
  for (let index = 0; index < Math.max(left.length, right.length); index++) {
    const a = left[index] ?? 0n;
    const b = right[index] ?? 0n;
    if (a !== b) return a < b ? -1 : 1;
  }
  return 0;
}

/** 스냅샷 파일 이름 표시다. 스냅샷 파일 이름을 바꿀 때 이 표시를 남긴다. */
const baselineName = /^V[^_]+__baseline_[a-z_]+\.sql$/;

/**
 * 기준 버전이다. 스냅샷 파일 가운데 가장 높은 버전과 application.yml 의 spring.flyway.baseline-version 가운데 큰 쪽이다.
 * 운영 이력을 새로 시작한 DB 는 이 버전 이하를 기준 아래로 보고 돌리지 않는다. 스냅샷이 없으면 null 이다.
 */
function baselineVersion() {
  const names = existsSync(resolve(directory))
    ? readdirSync(resolve(directory)).filter((name) => baselineName.test(name))
    : [];
  const configured = existsSync(resolve(applicationYml))
    ? /^\s*baseline-version:\s*"?([\d._]+)"?\s*$/m.exec(
        readFileSync(resolve(applicationYml), "utf8"),
      )?.[1]
    : undefined;
  if (configured) names.push(`V${configured}__configured.sql`);
  const versions = names
    .map(versionParts)
    .filter(Boolean)
    .sort(compareVersions);
  return names.some((name) => baselineName.test(name))
    ? (versions.at(-1) ?? null)
    : null;
}

function listed(revision, dir) {
  return execFileSync(
    "git",
    ["ls-tree", "-r", "--name-only", "-z", revision, "--", dir],
    {
      encoding: "utf8",
    },
  )
    .split("\0")
    .filter(Boolean);
}

function revisionFiles(revision, sources) {
  return new Map(
    sources.flatMap(([dir, extension]) =>
      listed(revision, dir)
        .filter((file) => file.endsWith(extension))
        .map((file) => [migrationRelative(file), file]),
    ),
  );
}

/** 기준과 작업 브랜치의 공통 조상이다. 공통 조상이 없으면 null 이고, 그때는 지운 파일을 가려내지 않는다. */
function mergeBase(revision) {
  try {
    return execFileSync("git", ["merge-base", revision, "HEAD"], {
      encoding: "utf8",
      stdio: "pipe",
    }).trim();
  } catch (error) {
    if (error.status === 1) return null;
    throw error;
  }
}

function worktreeFiles(dir, extension) {
  if (!existsSync(resolve(dir))) return [];
  return readdirSync(resolve(dir), { recursive: true })
    .map((name) => String(name).replaceAll("\\", "/"))
    .filter((name) => name.endsWith(extension));
}

/** DB 하나의 폴더를 검사하고 찾은 문제를 돌려준다. */
function problems({ sql: directory, java: javaDirectory, sources }) {
  // 기준 커밋은 이동 전 경로를, 작업 트리는 core 경로를 쓴다. 비교 키는 db/migration 아래 상대 경로다.
  const baseFiles = revisionFiles(base, sources);
  const ancestor = mergeBase(base);
  const ancestorFiles = ancestor ? revisionFiles(ancestor, sources) : new Map();
  const files = worktreeFiles(directory, ".sql");
  const javaFiles = javaDirectory ? worktreeFiles(javaDirectory, ".java") : [];
  const versions = new Map();
  const errors = [];
  const latest = Date.now() + 24 * 60 * 60 * 1000;
  const baseline = javaDirectory ? baselineVersion() : null;
  // 기준 버전 이하의 새 파일은 새 설치에서만 돌고 이력을 새로 시작한 운영 DB 에서는 기준 아래라 돌지 않아 두 DB 가 갈린다.
  function rejectBelowBaseline(file, parts) {
    if (baseline && parts && compareVersions(parts, baseline) <= 0) {
      errors.push(
        `기준 버전 ${baseline.join(".")} 이하의 새 마이그레이션이다. 번호를 다시 예약한다: ${file}`,
      );
    }
  }
  // 합친 뒤 남을 파일만 센다. 공통 조상에 있던 파일이 한쪽에 없으면 그쪽이 지웠거나 이름을 바꾼 것이다.
  const worktree = new Map([
    ...files.map((name) => [name, `${directory}/${name}`]),
    ...javaFiles.map((name) => [name, `${javaDirectory}/${name}`]),
  ]);
  const removedByBase = (name) =>
    ancestorFiles.has(name) && !baseFiles.has(name);
  const merged = new Map();
  for (const [name, file] of baseFiles) {
    if (ancestorFiles.has(name) && !worktree.has(name)) continue;
    merged.set(name, `${base}:${file}`);
  }
  for (const [name, file] of worktree) {
    if (!removedByBase(name)) merged.set(name, file);
  }
  for (const [relativeName, file] of merged) {
    const parts = versionParts(basename(relativeName));
    if (!parts) continue;
    const key = parts.join(".");
    if (versions.has(key))
      errors.push(
        `버전 중복 ${key}: ${versions.get(key)}, ${file}. 새로 더한 쪽의 번호를 다시 예약한다`,
      );
    else versions.set(key, file);
  }
  for (const relativeName of files) {
    const file = `${directory}/${relativeName}`;
    const name = basename(file);
    const parts = versionParts(name);
    if (baseFiles.has(relativeName) || removedByBase(relativeName)) continue;
    // 스냅샷 자신은 기준 버전 이하여도 새 마이그레이션이 아니다.
    if (!baselineName.test(name)) rejectBelowBaseline(file, parts);
    const match = /^V([1-9]\d{13})__.+\.sql$/.exec(name);
    if (!match) {
      errors.push(
        `새 파일은 V<YYYYMMDDHHMMSS>__<설명>.sql 형식이어야 한다: ${file}`,
      );
      continue;
    }
    const stamp = match[1];
    const iso = `${stamp.slice(0, 4)}-${stamp.slice(4, 6)}-${stamp.slice(6, 8)}T${stamp.slice(8, 10)}:${stamp.slice(10, 12)}:${stamp.slice(12, 14)}Z`;
    const instant = new Date(iso);
    if (
      !Number.isFinite(instant.getTime()) ||
      instant.toISOString().replace(/\D/g, "").slice(0, 14) !== stamp
    ) {
      errors.push(`올바른 UTC 날짜와 시각이 아니다: ${file}`);
    } else if (instant.getTime() > latest) {
      errors.push(`시각이 지금보다 1일 넘게 미래다: ${file}`);
    }
    if (checkComments) {
      for (const object of missingMigrationComments(
        readFileSync(file, "utf8"),
      )) {
        errors.push("COMMENT 누락: " + file + " (" + object + ")");
      }
    }
  }
  // Java 마이그레이션은 형식 검사를 하지 않지만 기준 버전 아래로 들어오면 운영에서 돌지 않는 것은 같다.
  for (const relativeName of javaFiles) {
    if (baseFiles.has(relativeName) || removedByBase(relativeName)) continue;
    rejectBelowBaseline(
      `${javaDirectory}/${relativeName}`,
      versionParts(basename(relativeName)),
    );
  }
  return errors;
}

/** DROP 권한이 있어야 도는 문장이다. 표 이름 바꾸기와 비우기도 든다. 칸과 인덱스의 이름 바꾸기, TRUNCATE() 함수는 아니다. */
const NEEDS_DROP =
  /\bDROP\b|\bTRUNCATE\b(?!\s*\()|\bRENAME\b(?!\s+(?:COLUMN|INDEX|KEY)\b)/i;

/** 글자 값과 주석이다. 함께 찾아야 값 안의 `--` 나 주석 안의 따옴표에 속지 않는다. MySQL 이 실행하는 주석은 남긴다. */
const LITERAL_OR_COMMENT =
  /'(?:[^'\\]|\\[\s\S]|'')*'|"(?:[^"\\]|\\[\s\S]|"")*"|\/\*(?!!)[\s\S]*?\*\/|#.*$|--.*$/gm;

/** 글자 값과 주석을 뺀 SQL 에 DROP 권한이 필요한 문장이 있는 평가 DB 의 파일이다. */
function evalDrops() {
  return worktreeFiles(evalDirectory, ".sql")
    .map((name) => `${evalDirectory}/${name}`)
    .filter((file) =>
      NEEDS_DROP.test(
        readFileSync(resolve(file), "utf8").replace(LITERAL_OR_COMMENT, ""),
      ),
    )
    .map(
      (file) =>
        `평가 DB 의 계정에는 DROP 권한이 없다. DROP, TRUNCATE, 표 이름 바꾸기를 쓰지 않는다: ${file}`,
    );
}

try {
  const errors = [
    ...problems(assistantDb),
    ...problems(evalDb),
    ...evalDrops(),
  ];
  if (errors.length) throw new Error(errors.join("\n"));
  console.log(`마이그레이션 버전 검사 통과 (기준: ${base})`);
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
