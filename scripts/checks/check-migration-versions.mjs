#!/usr/bin/env node
// 코드 규칙: rule-50. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// main 에 없던 SQL 은 UTC 시각 버전을 쓴다. 기존 파일의 체크섬 검사는 별도로 유지한다.
import { execFileSync } from "node:child_process";
import { readdirSync, readFileSync } from "node:fs";
import { basename, resolve } from "node:path";
import { missingMigrationComments } from "./migration-comments.mjs";

const directory = "backend/core/src/main/resources/db/migration";
const legacyDirectory = "backend/src/main/resources/db/migration";
const args = process.argv.slice(2);
const checkComments = args.includes("--check-comments");
const [base = "origin/main"] = args.filter((arg) => arg !== "--check-comments");

function migrationRelative(file) {
  const normalized = String(file).replaceAll("\\", "/");
  const marker = "db/migration/";
  const index = normalized.lastIndexOf(marker);
  return index < 0 ? normalized : normalized.slice(index + marker.length);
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
  for (const relativeName of files) {
    const file = `${directory}/${relativeName}`;
    const name = basename(file);
    const version = /^V(.+?)__/.exec(name)?.[1];
    if (version && /^\d+(?:[._]\d+)*$/.test(version)) {
      // Flyway 는 선행 0 과 끝의 0 구간을 버리고 점과 밑줄을 같은 구분자로 읽는다.
      const parts = version
        .split(/[._]/)
        .map((part) => BigInt(part).toString());
      while (parts.length > 1 && parts.at(-1) === "0") parts.pop();
      const key = parts.join(".");
      if (versions.has(key))
        errors.push(`버전 중복: ${versions.get(key)}, ${file}`);
      else versions.set(key, file);
    }
    if (existing.has(relativeName)) continue;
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
  if (errors.length) throw new Error(errors.join("\n"));
  console.log(`마이그레이션 버전 검사 통과 (기준: ${base})`);
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
