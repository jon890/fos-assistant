// 코드 규칙: rule-54. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// 테스트가 요청마다 만든 HttpClient 를 try-with-resources 로 닫으면 가상 스레드에서 close() 가 수 초 멈춘 적이 있다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");
const TEST_SOURCE = /\/src\/(?:test|testFixtures)\/.+\.java$/;
/** 자원 선언의 타입이 HttpClient 이거나, 초깃값에서 HttpClient 를 만든다. */
const CLOSES_CLIENT =
  /\bHttpClient\s+\w+\s*=|\bHttpClient\s*\.\s*(?:newHttpClient|newBuilder)\b/;

/** 주석과 문자열 안의 괄호와 이름을 검사에서 뺀다. 줄 번호를 지키려고 줄바꿈은 남긴다. */
function codeOnly(source: string): string {
  return source.replace(
    /\/\*[\s\S]*?\*\/|\/\/[^\n]*|"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'/g,
    (skipped) => skipped.replace(/[^\n]/g, " "),
  );
}

/** HttpClient 를 자원으로 여는 try 문의 줄 번호를 돌려준다. */
function closingTryLines(source: string): number[] {
  const code = codeOnly(source);
  const lines: number[] = [];
  for (const match of code.matchAll(/\btry\s*\(/g)) {
    const start = match.index + match[0].length;
    let depth = 1;
    let end = start;
    while (end < code.length && depth > 0) {
      if (code[end] === "(") depth++;
      else if (code[end] === ")") depth--;
      end++;
    }
    if (CLOSES_CLIENT.test(code.slice(start, end)))
      lines.push(code.slice(0, match.index).split("\n").length);
  }
  return lines;
}

test("백엔드 테스트는 HttpClient 를 try-with-resources 로 닫지 않고 공용 클라이언트를 쓴다", () => {
  const files = trackedWorktreeFiles(ROOT, ["backend"]).filter((file) =>
    TEST_SOURCE.test(file),
  );
  assert.ok(files.length > 0, "검사할 파일 목록이 비었다");

  const violations = files.flatMap((file) =>
    closingTryLines(readFileSync(join(ROOT, file), "utf8")).map(
      (line) => `${file}:${line}`,
    ),
  );

  assert.deepEqual(
    violations,
    [],
    `HttpClient 를 닫는 테스트가 있다. 클래스의 static final HttpClient 하나를 함께 쓴다: ${violations.join(", ")}`,
  );
});

test("HttpClient 를 자원으로 여는 모양은 선언 방식과 줄바꿈이 달라도 잡는다", () => {
  for (const source of [
    "try (var client = HttpClient.newHttpClient()) {}",
    "try (HttpClient client = factory()) {}",
    "try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {}",
    "try (var server = open();\n     var client = java.net.http.HttpClient\n         .newHttpClient()) {}",
  ]) {
    assert.deepEqual(closingTryLines(source), [1], source);
  }
});

test("공용 클라이언트와 다른 자원, 주석과 문자열 안의 모양은 걸리지 않는다", () => {
  for (const source of [
    "private static final HttpClient HTTP = HttpClient.newHttpClient();",
    "try (var body = stream()) { HttpClient.newHttpClient(); }",
    "try { HTTP.send(request, handler); } finally {}",
    "// try (var client = HttpClient.newHttpClient()) {}",
    'String code = "try (var client = HttpClient.newHttpClient()) {}";',
  ]) {
    assert.deepEqual(closingTryLines(source), [], source);
  }
});
