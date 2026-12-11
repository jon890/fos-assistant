/**
 * 화면 코드에 이름 첫 글자를 원 안에 그리는 배지가 다시 생기지 않는지 본다
 * (docs/features/chat/assistant-presence/spec.md 의 REQ6, design.md 의 「검증 전략」).
 *
 * 원 배지 부품을 지운 뒤 브라우저 테스트의 "배지가 0개다" 는 늘 참이라 다시 생기는 것을 막지 못한다. 그래서 원 배지 부품 이름과
 * 이름의 첫 글자를 꺼내는 식을 소스에서 찾는다. 앱 아이콘 그림(`web/src/lib/app-icon.tsx`)은 홈 화면 아이콘에 앱 이름 첫 글자를 그리는
 * 그림이라 예외다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");

const EXCLUDED = new Set(["web/src/lib/app-icon.tsx"]);

/** 원 배지 부품 이름과, 글자열에서 첫 글자를 꺼내는 식이다 */
const FORBIDDEN: readonly { name: string; pattern: RegExp }[] = [
  { name: "원 배지 부품 AgentBadge", pattern: /\bAgentBadge\b/ },
  { name: "이름 첫 글자 함수 initialOf", pattern: /\binitialOf\b/ },
  { name: "Array.from(…)[0]", pattern: /Array\.from\([^)]*\)\s*\[0\]/ },
  { name: "[...…][0]", pattern: /\[\.\.\.[\w.]+\]\s*\[0\]/ },
  { name: ".charAt(0)", pattern: /\.charAt\(0\)/ },
];

/** 금지 식이 든 파일과 그 식의 이름을 돌려준다. 읽는 방법을 받아 파일 없이도 시험한다. */
export function findLetterBadges(
  files: readonly string[],
  read: (file: string) => string,
): string[] {
  return files.flatMap((file) => {
    if (EXCLUDED.has(file) || !/\.(ts|tsx)$/.test(file)) return [];
    const text = read(file);
    return FORBIDDEN.filter(({ pattern }) => pattern.test(text)).map(
      ({ name }) => `${file}: ${name}`,
    );
  });
}

test("화면 코드에 원 배지 부품과 이름 첫 글자를 꺼내는 식이 없다", () => {
  const files = trackedWorktreeFiles(ROOT, ["web/src", "web/packages"]);
  assert.ok(files.length > 0, "검사할 파일 목록이 비었다");

  const offenders = findLetterBadges(files, (file) =>
    readFileSync(join(ROOT, file), "utf8"),
  );

  assert.deepEqual(
    offenders,
    [],
    `원 배지나 이름 첫 글자를 그리는 코드가 있다: ${offenders.join(", ")}`,
  );
});

test("금지 식이 든 파일은 그 식의 이름과 함께 돌려준다", () => {
  const contents: Record<string, string> = {
    "web/src/a.tsx": "<AgentBadge agent={agent} />",
    "web/src/b.ts": "const first = initialOf(name);",
    "web/src/c.tsx": "{Array.from(name)[0]?.toUpperCase()}",
    "web/src/d.tsx": "{[...agent.name][0]}",
    "web/src/e.tsx": "{agent.name.charAt(0)}",
    "web/src/ok.tsx":
      '<AgentAvatar agent={agent} mood="idle" motion="still" />',
  };

  const offenders = findLetterBadges(
    Object.keys(contents),
    (file) => contents[file]!,
  );

  assert.deepEqual(offenders, [
    "web/src/a.tsx: 원 배지 부품 AgentBadge",
    "web/src/b.ts: 이름 첫 글자 함수 initialOf",
    "web/src/c.tsx: Array.from(…)[0]",
    "web/src/d.tsx: [...…][0]",
    "web/src/e.tsx: .charAt(0)",
  ]);
});

test("앱 아이콘 그림은 앱 이름 첫 글자를 꺼내도 걸리지 않는다", () => {
  const offenders = findLetterBadges(
    ["web/src/lib/app-icon.tsx"],
    () => "return Array.from(name)[0];",
  );

  assert.deepEqual(offenders, []);
});
