// 코드 규칙: rule-91. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { blankFences } from "./markdown.ts";

/**
 * 지금 동작 문서와 에이전트 지침이 프레임워크와 런타임 버전을 적지 않는지 본다.
 * 버전은 빌드 파일(`.tool-versions`, `backend/gradle/libs.versions.toml`, `web/package.json`, CI 설정)이 갖는다.
 * ADR, archive, CHANGELOG, 마이그레이션과 기능의 spec.md, design.md, tasks/ 는 그때의 근거와 측정 기록이라 보지 않는다.
 * Hermes 버전은 소스를 읽어 확인한 기록으로 쓰이는 곳이 많아 이 검사에 넣지 않는다.
 */
const ROOT = join(import.meta.dirname, "../..");

/** 이름 뒤에 버전 숫자가 오면 버전 표기로 본다. 소문자 `node`, `python` 은 명령에 자주 나와 넣지 않는다. */
export const VERSIONED =
  /\b(Spring Boot|Java|JDK|Gradle|MySQL|Next\.js|React|Tailwind|Node(?:\.js)?|Python|Bun|TypeScript|pnpm|Flyway|NextAuth)[ -]?v?\d+(?:\.\d+)*\b/;

/** 줄 끝의 예외 표기다. 실측 기록처럼 버전이 근거인 줄에 까닭을 적어 둔다. */
const VERSION_OK = /<!--\s*version-ok:(.*?)-->\s*$/;

const EXCLUDED = [
  /(^|\/)adr\//,
  /archive/i,
  /(^|\/)CHANGELOG\.md$/,
  /\/db\/migration\//,
  /^docs\/features\/.+\/(spec|design)\.md$/,
  /(^|\/)tasks\//,
  // 사용자 일을 돕는 스킬 묶음의 본문이다. 이 저장소의 스택을 말하지 않는다.
  /^hermes\/skill-packages\//,
  /^test\/repo\/doc-versions\.test\.ts$/,
];

export function isTarget(file: string): boolean {
  if (!/\.(md|txt)$/.test(file)) return false;
  return !EXCLUDED.some((pattern) => pattern.test(file));
}

/** 버전 표기가 있는 줄 번호(1부터)와 이유가 빈 예외 표기의 줄 번호를 낸다. */
export function findVersions(text: string): {
  versions: number[];
  emptyReasons: number[];
} {
  const versions: number[] = [];
  const emptyReasons: number[] = [];
  blankFences(text).forEach((line, index) => {
    const ok = VERSION_OK.exec(line);
    if (ok) {
      if (ok[1].trim() === "") emptyReasons.push(index + 1);
      return;
    }
    if (VERSIONED.test(line)) versions.push(index + 1);
  });
  return { versions, emptyReasons };
}

test("버전 표기를 잡고 예외 표기와 코드 펜스는 건너뛴다", () => {
  assert.deepEqual(
    findVersions("Spring Boot 4 와 MySQL 을 쓴다.").versions,
    [1],
  );
  assert.deepEqual(
    findVersions("Next.js 16, React 19, Tailwind v4").versions,
    [1],
  );
  assert.deepEqual(findVersions("Java 21 소스").versions, [1]);
  assert.deepEqual(
    findVersions(
      "Spring Boot 와 MySQL 을 쓴다. 버전은 `.tool-versions` 가 갖는다.",
    ).versions,
    [],
  );
  assert.deepEqual(
    findVersions("Python 3.13 에서 본다 <!-- version-ok: 소스 확인 기록 -->")
      .versions,
    [],
  );
  assert.deepEqual(
    findVersions("Python 3.13 <!-- version-ok: -->").emptyReasons,
    [1],
  );
  assert.deepEqual(findVersions("```\nMySQL 8.4\n```").versions, []);
  assert.equal(isTarget(["docs", "adr", "ADR-1.md"].join("/")), false);
  assert.equal(
    isTarget(["backend", "docs", "adr", "ADR-1.md"].join("/")),
    false,
  );
  assert.equal(isTarget("docs/features/chat/chat/design.md"), false);
  assert.equal(isTarget("docs/features/chat/chat/README.md"), true);
  assert.equal(
    isTarget(".github/workflows/architecture-audit-prompt.txt"),
    true,
  );
});

test("지금 동작 문서와 에이전트 지침은 프레임워크와 런타임 버전을 적지 않는다", () => {
  const files = execFileSync("git", ["ls-files"], {
    cwd: ROOT,
    encoding: "utf8",
  })
    .split("\n")
    .filter(isTarget);
  const problems: string[] = [];
  for (const file of files) {
    let text: string;
    try {
      text = readFileSync(join(ROOT, file), "utf8");
    } catch {
      continue; // 지운 뒤 아직 커밋하지 않은 파일과 깨진 링크는 다른 검사가 본다.
    }
    const { versions, emptyReasons } = findVersions(text);
    for (const line of versions)
      problems.push(`${file}:${line}: 버전 대신 빌드 파일을 가리킨다`);
    for (const line of emptyReasons)
      problems.push(`${file}:${line}: version-ok 표기에 까닭이 없다`);
  }
  assert.deepEqual(problems, []);
});
