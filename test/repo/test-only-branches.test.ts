// 코드 규칙: rule-47. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// 운영 코드가 실행 환경의 이름을 보고 갈라지면 테스트에서만 인증을 건너뛰는 길이 생긴다. 그래서 환경 이름을 읽는 것 자체를 막는다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");
const WEB_SOURCE =
  /^web\/(?:(?:src|packages\/[^/]+\/src)\/.+|next\.config)\.tsx?$/;
const BACKEND_SOURCE = /^backend\/[^/]+\/src\/main\/.+\.java$/;
const BACKEND_CONFIG =
  /^backend\/[^/]+\/src\/main\/resources\/application[^/]*\.(?:ya?ml|properties)$/;

/** Node 의 환경 이름, 테스트 도구가 넣는 변수, 인증을 끄는 이름의 변수다. */
const WEB_BRANCH =
  /\bNODE_ENV\b|\benv(?:\.|\[["'`])(?:CI|(?:VITEST|JEST|PLAYWRIGHT|E2E|TEST)(?:_\w+)?|\w+_TEST(?:_\w+)?|\w*(?:BYPASS|SKIP|DISABLE|MOCK|FAKE)\w*)\b/g;
/** Spring profile 로 빈이나 분기를 고르는 코드다. */
const BACKEND_BRANCH =
  /@Profile\b|\bProfiles\.of\b|\b(?:accepts|matches)Profiles\b|\bget(?:Active|Default)Profiles\b/g;
/** 테스트 profile 에서만 켜지는 운영 설정이다. */
const CONFIG_BRANCH = /on-profile:.*test|spring\.profiles.*test/gi;

/** 환경 이름을 읽어도 되는 파일과 까닭이다. 인증과 사용자 상태에 쓰는 것은 더하지 않는다. */
const ALLOWED: Record<string, string> = {
  "web/src/lib/dev-docs/catalog.ts":
    "운영 이미지의 문서는 바뀌지 않아 목록을 한 번만 읽는다",
};

/** 문자열을 주석보다 먼저 맞춘다. 그러지 않으면 `"/health/**"` 의 `/*` 부터 다음 주석 끝까지의 코드가 검사에서 빠진다. */
const STRING_OR_COMMENT =
  /"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|`(?:[^`\\]|\\[\s\S])*`|(\/\*[\s\S]*?\*\/|(?<!:)\/\/[^\n]*)/g;

/** 주석만 빼고 줄 번호를 지킨다. `env["…"]` 를 찾아야 하므로 문자열은 그대로 둔다. */
function withoutComments(source: string): string {
  return source.replace(
    STRING_OR_COMMENT,
    (matched: string, comment: string | undefined) =>
      comment === undefined ? matched : comment.replace(/[^\n]/g, " "),
  );
}

function branchesOf(source: string, pattern: RegExp): string[] {
  // 설정 파일에는 이 모양의 주석이 없다. 경로의 `/**` 를 주석으로 읽지 않게 그대로 본다.
  return (pattern === CONFIG_BRANCH ? source : withoutComments(source))
    .split("\n")
    .flatMap((line, index) =>
      [...line.matchAll(pattern)].map((match) => `${index + 1} ${match[0]}`),
    );
}

test("운영 코드는 테스트 환경인지 보고 갈라지지 않는다", () => {
  const files = trackedWorktreeFiles(ROOT, ["web", "backend"]);
  const violations: string[] = [];
  for (const [kind, pattern] of [
    [WEB_SOURCE, WEB_BRANCH],
    [BACKEND_SOURCE, BACKEND_BRANCH],
    [BACKEND_CONFIG, CONFIG_BRANCH],
  ] as const) {
    const sources = files.filter((file) => kind.test(file));
    assert.ok(sources.length > 0, `검사할 파일이 없다: ${kind}`);
    for (const file of sources) {
      if (file in ALLOWED) continue;
      const source = readFileSync(join(ROOT, file), "utf8");
      violations.push(
        ...branchesOf(source, pattern).map((found) => `${file}:${found}`),
      );
    }
  }
  assert.deepEqual(violations, [], "테스트는 실제 로그인 세션을 만들어 쓴다");
});

test("허용한 파일은 지금도 환경 이름을 읽는다", () => {
  for (const file of Object.keys(ALLOWED))
    assert.notDeepEqual(
      branchesOf(readFileSync(join(ROOT, file), "utf8"), WEB_BRANCH),
      [],
      `${file}: 예외 목록에서 뺀다`,
    );
});

test("인증 우회로 쓰이는 환경 분기의 모양을 잡고 주석과 다른 이름은 지나친다", () => {
  for (const source of [
    'if (process.env.NODE_ENV === "test") return user;',
    'if (process.env.NODE_ENV !== "production") return user;',
    "if (process.env.E2E) return user;",
    'if (process.env["PLAYWRIGHT_TEST"]) return user;',
    "const off = env.AUTH_BYPASS;",
  ])
    assert.equal(branchesOf(source, WEB_BRANCH).length, 1, source);
  for (const source of [
    '@Profile("test")',
    'if (environment.acceptsProfiles(Profiles.of("test"))) {}',
    "environment.getActiveProfiles();",
  ])
    assert.notDeepEqual(branchesOf(source, BACKEND_BRANCH), [], source);
  for (const source of [
    "// NODE_ENV 가 test 여도 갈라지지 않는다",
    "const url = process.env.CONTROL_PLANE_URL;",
    "const secret = process.env.AUTH_SECRET;",
  ])
    assert.deepEqual(branchesOf(source, WEB_BRANCH), [], source);
});

test("문자열 안의 주석 기호 뒤에 있는 환경 분기도 잡고 진짜 주석은 지나친다", () => {
  const hidden = (literal: string, branch: string) =>
    `path(${literal});\n${branch}\n/** 뒤에 오는 주석 */\n`;
  for (const literal of [
    '"/health/**"',
    '"text/html,*/*"',
    '"따옴표 \\" 뒤의 /*"',
    '"""\n/health/**\n"""',
  ])
    assert.equal(
      branchesOf(
        hidden(literal, "environment.getActiveProfiles();"),
        BACKEND_BRANCH,
      ).length,
      1,
      literal,
    );
  for (const literal of ['"image/*"', "'image/*'", "`image/*`"])
    assert.equal(
      branchesOf(
        hidden(literal, 'if (process.env["NODE_ENV"]) return user;'),
        WEB_BRANCH,
      ).length,
      1,
      literal,
    );
  assert.equal(
    branchesOf("path: /health/**\non-profile: test\n# */\n", CONFIG_BRANCH)
      .length,
    1,
  );
  assert.deepEqual(
    branchesOf(
      'path("/health/**");\n/* environment.getActiveProfiles(); */\n// "인용" @Profile\n',
      BACKEND_BRANCH,
    ),
    [],
  );
});
