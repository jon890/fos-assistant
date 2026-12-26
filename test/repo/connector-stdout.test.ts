/**
 * 플러그인 MCP 서버의 운영 코드가 표준 출력에 쓰지 않는지 본다.
 *
 * stdio MCP 서버는 표준 출력을 프로토콜 통로로 쓴다. 진단이나 로그를 그곳에 쓰면 Hermes 가 받는 JSON-RPC 흐름이 깨지고,
 * 진단 줄은 표준 오류(`process.stderr.write`)로만 남긴다. 테스트 파일은 대상이 아니다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");

/** MCP 서버 운영 코드의 자리. 플러그인 디렉터리마다 `src/` 가 서버 코드이고, `connectors/core/runtime/` 과 `connectors/core/connector/` 는 묶음에 함께 들어가는 공통 코드다. */
const SOURCE_DIRS = [
  /^connectors\/[^/]+\/src\//,
  /^connectors\/career\/plugin\/src\//,
  /^connectors\/core\/(runtime|connector)\//,
];

// console 의 표준 출력 메서드, Node 와 Bun 의 표준 출력 객체다. `console.error`·`console.warn` 은 표준 오류라 넘긴다.
// 여러 줄로 나뉜 `console\n.log(` 도 잡도록 파일 전체에서 찾는다.
const STDOUT_WRITE =
  /\bconsole\s*\.\s*(log|info|debug|table|dir|dirxml|count|group|groupCollapsed|time|timeLog|timeEnd)\s*\(|\bprocess\.stdout\b|\bBun\.stdout\b/g;

/** 표준 출력에 쓰는 줄을 `파일:줄` 로 돌려준다. 읽는 방법을 받아 파일 없이도 시험한다. */
export function findStdoutWrites(
  files: readonly string[],
  read: (file: string) => string,
): string[] {
  const found: string[] = [];
  for (const file of files) {
    if (!/\.[cm]?[jt]sx?$/.test(file) || /\.test\.[cm]?[jt]sx?$/.test(file))
      continue;
    if (!SOURCE_DIRS.some((dir) => dir.test(file))) continue;
    const text = read(file);
    for (const match of text.matchAll(STDOUT_WRITE)) {
      const line = text.slice(0, match.index).split("\n").length;
      found.push(`${file}:${line}`);
    }
  }
  return found;
}

test("플러그인 MCP 서버 운영 코드는 표준 출력에 쓰지 않는다", () => {
  const files = trackedWorktreeFiles(ROOT, ["connectors"]);
  assert.ok(
    files.some((file) => SOURCE_DIRS[0]!.test(file)),
    "플러그인 src 를 찾지 못했다",
  );
  assert.deepEqual(
    findStdoutWrites(files, (file) => readFileSync(join(ROOT, file), "utf8")),
    [],
  );
});

test("검사는 console 의 표준 출력 메서드와 process.stdout, Bun.stdout 을 잡고 테스트 파일과 표준 오류는 넘긴다", () => {
  const sources: Record<string, string> = {
    "connectors/sample/src/server.ts":
      'process.stderr.write("ok\\n");\nconsole.log("x");',
    "connectors/sample/src/tools.ts": "process.stdout.write(x);",
    "connectors/sample/src/tools.test.ts": 'console.log("test only");',
    "connectors/career/plugin/src/errors.ts": 'console.info("x");',
    "connectors/core/runtime/sample.ts": 'console.log("shared");',
    "connectors/core/connector/sample.ts": 'console.log("shared");',
    "connectors/sample/scripts/build.ts": 'console.log("build");',
    "connectors/sample/src/split.mts": 'const a = 1;\nconsole\n  .count("x");',
    "connectors/sample/src/bun.ts": "await Bun.write(Bun.stdout, x);",
    "connectors/sample/src/ok.ts":
      'console.error("stderr"); console.warn("stderr");',
  };
  assert.deepEqual(
    findStdoutWrites(Object.keys(sources), (file) => sources[file]!),
    [
      "connectors/sample/src/server.ts:2",
      "connectors/sample/src/tools.ts:1",
      "connectors/career/plugin/src/errors.ts:1",
      "connectors/core/runtime/sample.ts:1",
      "connectors/core/connector/sample.ts:1",
      "connectors/sample/src/split.mts:2",
      "connectors/sample/src/bun.ts:1",
    ],
  );
});
