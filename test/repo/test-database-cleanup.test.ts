// DB 에 남긴 줄은 공통 리스너(DatabaseCleanupListener)가 되돌린다. 손으로 지우면 표가 늘 때마다 테스트를 함께 고쳐야 한다.
// 기준은 backend/docs/code-architecture.md 의 테스트 절이 갖는다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");
const TEST_SOURCE = /^backend\/.+\/src\/(?:test|testFixtures)\/.+\.java$/;

/** 준비나 뒷정리에서 직접 지워도 되는 파일과 그 까닭이다. 까닭이 없어지면 줄도 지운다. */
const EXCEPTIONS: Record<string, string> = {
  "backend/core/src/test/java/com/bifos/assistant/chat/ContentDraftSnapshotSchemaTest.java":
    "Spring 테스트 컨텍스트 없이 스키마만 띄워 공통 리스너가 돌지 않는다",
  "backend/core/src/test/java/com/bifos/assistant/chat/MediaObservationSchemaTest.java":
    "Spring 테스트 컨텍스트 없이 스키마만 띄워 공통 리스너가 돌지 않는다",
};

/** 문자열을 주석보다 먼저 맞춘다. 문자열 안의 `//` 를 주석으로 읽지 않기 위해서다. */
const STRING_OR_COMMENT =
  /"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|(\/\*[\s\S]*?\*\/|\/\/[^\n]*)/g;
const blank = (text: string) => text.replace(/[^\n]/g, " ");

/** 선언 식이 메서드로 읽을 수 있는 `else if (…) {` 같은 문장의 낱말이다. */
const KEYWORDS = new Set([
  "if",
  "for",
  "while",
  "switch",
  "catch",
  "synchronized",
  "try",
]);

type Method = { name: string; line: number; lifecycle: boolean; body: string };

/** 메서드의 선언과 본문을 나눈다. 괄호는 문자열을 지운 코드에서 세고 본문은 문자열을 남긴 코드에서 자른다. */
function methodsOf(source: string): Method[] {
  const text = source.replace(
    STRING_OR_COMMENT,
    (matched: string, comment: string | undefined) =>
      comment === undefined ? matched : blank(comment),
  );
  const code = text.replace(STRING_OR_COMMENT, blank);
  const methods: Method[] = [];
  const declaration =
    /((?:@\w+(?:\([^)]*\))?\s+)*)(?:(?:public|protected|private|static|final|synchronized)\s+)*[\w.<>[\],? ]*?[\w>\]]\s+(\w+)\s*\([^(){};]*\)\s*(?:throws\s+[\w.,\s]+)?\{/g;
  for (const match of code.matchAll(declaration)) {
    if (KEYWORDS.has(match[2])) continue;
    const start = match.index + match[0].length;
    let end = start;
    for (let depth = 1; end < code.length && depth > 0; end++) {
      if (code[end] === "{") depth++;
      else if (code[end] === "}") depth--;
    }
    const nameAt = match.index + match[0].lastIndexOf(`${match[2]}`);
    methods.push({
      name: match[2],
      line: code.slice(0, nameAt).split("\n").length,
      lifecycle: /@(?:Before|After)Each\b/.test(match[1]),
      body: text.slice(start, end),
    });
  }
  return methods;
}

/** `@BeforeEach`, `@AfterEach` 가 직접 또는 같은 파일의 도우미를 거쳐 DELETE FROM 을 부르는 메서드를 돌려준다. */
function cleanupDeletes(source: string): string[] {
  const methods = methodsOf(source);
  const deletes = (method: Method, seen: Set<Method>): boolean => {
    if (seen.has(method)) return false;
    seen.add(method);
    if (/\bdelete\s+from\b/i.test(method.body)) return true;
    // `이름(…)`, `this.이름(…)`, `this::이름` 을 같은 파일의 호출로 본다
    const called = new Set(
      [
        ...method.body.matchAll(
          /(?:(?<![\w.])|(?<![\w.])this\.)(\w+)\s*\(|(?<![\w.])this::(\w+)/g,
        ),
      ].map((call) => call[1] ?? call[2]),
    );
    return methods.some((next) => called.has(next.name) && deletes(next, seen));
  };
  return methods
    .filter((method) => method.lifecycle && deletes(method, new Set()))
    .map((method) => `${method.line} ${method.name}`);
}

test("백엔드 테스트의 준비와 뒷정리는 DELETE FROM 으로 DB 를 비우지 않는다", () => {
  const files = trackedWorktreeFiles(ROOT, ["backend"]).filter((file) =>
    TEST_SOURCE.test(file),
  );
  assert.ok(files.length > 0, "검사할 파일 목록이 비었다");

  const found = new Map(
    files
      .map(
        (file) =>
          [
            file,
            cleanupDeletes(readFileSync(join(ROOT, file), "utf8")),
          ] as const,
      )
      .filter(([, methods]) => methods.length > 0),
  );
  const violations = [...found]
    .filter(([file]) => !(file in EXCEPTIONS))
    .flatMap(([file, methods]) => methods.map((method) => `${file}:${method}`));
  assert.deepEqual(
    violations,
    [],
    `남긴 줄은 공통 리스너가 되돌리므로 지우는 줄을 뺀다. 리스너가 돌지 않는 테스트만 까닭과 함께 예외에 적는다:\n${violations.join("\n")}`,
  );
  assert.deepEqual(
    Object.keys(EXCEPTIONS).filter((file) => !found.has(file)),
    [],
    "더는 지우지 않는 파일이 예외에 남았다",
  );
});

test("직접 부르거나 같은 파일의 도우미를 거친 삭제를 대소문자와 줄바꿈에 상관없이 잡는다", () => {
  for (const [source, expected] of [
    [
      'class A {\n @AfterEach\n void end() { jdbc.update("DELETE FROM task"); }\n}',
      ["3 end"],
    ],
    [
      'class A {\n @BeforeEach\n void start() throws Exception { clean(); }\n private void clean() { rows(); }\n private void rows() { jdbc.update("delete from task"); }\n}',
      ["3 start"],
    ],
    [
      'class A {\n @AfterEach\n void end() {\n  jdbc.update("""\n    DELETE\n      FROM task\n    """);\n }\n}',
      ["3 end"],
    ],
    [
      'class A {\n @AfterEach\n void end() { if (x) { log("}"); } ids.forEach(id -> jdbc.update("DELETE FROM task WHERE id = ?", id)); }\n}',
      ["3 end"],
    ],
    [
      'class A {\n @AfterEach\n void end() { ids.forEach(this::remove); this.other(); }\n private void remove(Long id) { jdbc.update("DELETE FROM task WHERE id = ?", id); }\n}',
      ["3 end"],
    ],
    [
      'class A {\n @AfterEach\n void end() { this.clean(); }\n private void clean() { jdbc.update("DELETE FROM task"); }\n}',
      ["3 end"],
    ],
  ] as const) {
    assert.deepEqual(cleanupDeletes(source), expected, source);
  }
});

test("테스트 안의 삭제와 주석, 다른 객체의 같은 이름 메서드는 걸리지 않는다", () => {
  for (const source of [
    'class A {\n @Test\n void removes() { jdbc.update("DELETE FROM task"); }\n}',
    "class A {\n @AfterEach\n void end() { /* DELETE FROM task */ clock.reset(); // DELETE FROM task\n }\n}",
    'class A {\n @AfterEach\n void end() { store.clean(); }\n void clean() { jdbc.update("DELETE FROM task"); }\n}',
    'class A {\n @AfterEach\n void end() { if (held) { gate.open(); } }\n @Test\n void removes() { if (a) { b(); } else if (c) { jdbc.update("DELETE FROM task"); } }\n}',
  ]) {
    assert.deepEqual(cleanupDeletes(source), [], source);
  }
});
