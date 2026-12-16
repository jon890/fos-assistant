#!/usr/bin/env node
// 코드 규칙: rule-50. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// main 에 없던 SQL 은 UTC 시각 버전을 쓴다. 기존 파일의 체크섬 검사는 별도로 유지한다.
// main 에 없던 SQL 과 Java 마이그레이션은 기준 스냅샷 버전보다 커야 한다(backend/docs/adr/ADR-20261216-migration-baseline.md).
import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { basename, resolve } from "node:path";
import { missingMigrationComments } from "./migration-comments.mjs";

const directory = "backend/core/src/main/resources/db/migration";
const legacyDirectory = "backend/src/main/resources/db/migration";
const javaDirectory = "backend/core/src/main/java/db/migration";
const baselineDirectory = "backend/core/src/main/resources/db/baseline";
const args = process.argv.slice(2);
const checkComments = args.includes("--check-comments");
const [base = "origin/main"] = args.filter((arg) => arg !== "--check-comments");

function migrationRelative(file) {
  const normalized = String(file).replaceAll("\\", "/");
  const marker = "db/migration/";
  const index = normalized.lastIndexOf(marker);
  return index < 0 ? normalized : normalized.slice(index + marker.length);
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

/** 스냅샷 파일 이름 표시다. 옛 파일을 지우는 PR 이 스냅샷을 db/migration 으로 옮겨도 같은 이름으로 기준 버전을 찾는다. */
const baselineName = /^V[^_]+__baseline_[a-z_]+\.sql$/;

/**
 * 기준 스냅샷 파일 가운데 가장 높은 버전이다. 운영 이력을 새로 시작할 때의 기준 버전과 같다.
 * 옛 파일이 있는 동안은 db/baseline 에, 지운 뒤에는 db/migration 에 있다. 어디에도 없으면 null 이다.
 */
function baselineVersion() {
  const names = [baselineDirectory, directory]
    .filter((dir) => existsSync(resolve(dir)))
    .flatMap((dir) => readdirSync(resolve(dir)))
    .filter((name) => baselineName.test(name));
  const versions = names
    .map(versionParts)
    .filter(Boolean)
    .sort(compareVersions);
  return versions.at(-1) ?? null;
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

try {
  // 기준 커밋은 이동 전 경로를, 작업 트리는 core 경로를 쓴다. 비교 키는 db/migration 아래 상대 경로다.
  const existing = new Set(
    [...listed(base, directory), ...listed(base, legacyDirectory)].map(
      migrationRelative,
    ),
  );
  const files = readdirSync(resolve(directory), { recursive: true })
    .map((name) => String(name).replaceAll("\\", "/"))
    .filter((name) => name.endsWith(".sql"));
  const versions = new Map();
  const errors = [];
  const latest = Date.now() + 24 * 60 * 60 * 1000;
  const baseline = baselineVersion();
  // 기준 스냅샷이 옛 사슬을 그 버전까지 담는다. 그 이하의 새 파일은 새 설치에서 건너뛰고 운영에만 돌아 두 DB 가 갈린다.
  function rejectBelowBaseline(file, parts) {
    if (baseline && parts && compareVersions(parts, baseline) <= 0) {
      errors.push(
        `기준 스냅샷 버전 ${baseline.join(".")} 이하의 새 마이그레이션이다. 번호를 다시 예약한다: ${file}`,
      );
    }
  }
  for (const relativeName of files) {
    const file = `${directory}/${relativeName}`;
    const name = basename(file);
    const parts = versionParts(name);
    if (parts) {
      const key = parts.join(".");
      if (versions.has(key))
        errors.push(`버전 중복: ${versions.get(key)}, ${file}`);
      else versions.set(key, file);
    }
    if (existing.has(relativeName)) continue;
    // db/baseline 에서 옮겨 온 스냅샷 자신은 기준 버전 이하여도 새 마이그레이션이 아니다.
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
  // Java 마이그레이션은 형식 검사를 하지 않지만 기준 버전 아래로 들어오면 새 설치에서 돌지 않는 것은 같다.
  // 옛 파일이 남아 스냅샷이 db/baseline 에 있는 동안은 기준보다 큰 Java 도 거절한다. 스냅샷 뒤 경로를 흉내 내는 테스트가 SQL 만 옮긴다.
  const interim = existsSync(resolve(baselineDirectory));
  if (existsSync(resolve(javaDirectory))) {
    const existingJava = new Set(listed(base, javaDirectory));
    for (const name of readdirSync(resolve(javaDirectory))) {
      const file = `${javaDirectory}/${name}`;
      if (!name.endsWith(".java") || existingJava.has(file)) continue;
      rejectBelowBaseline(file, versionParts(name));
      const parts = versionParts(name);
      if (
        interim &&
        baseline &&
        parts &&
        compareVersions(parts, baseline) > 0
      ) {
        errors.push(
          `옛 마이그레이션을 지우기 전에는 기준 스냅샷 뒤의 마이그레이션을 SQL 로만 쓴다: ${file}`,
        );
      }
    }
  }
  if (errors.length) throw new Error(errors.join("\n"));
  console.log(`마이그레이션 버전 검사 통과 (기준: ${base})`);
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
