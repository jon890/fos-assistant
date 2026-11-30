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

/** MCP 서버 운영 코드의 자리. 플러그인 디렉터리마다 `src/` 가 서버 코드다. */
const SOURCE_DIRS = [/^hermes\/connectors\/[^/]+\/src\//, /^connectors\/career\/plugin\/src\//];

const STDOUT_WRITE = /\bconsole\.(log|info|debug|table|dir)\s*\(|\bprocess\.stdout\b/;

/** 표준 출력에 쓰는 줄을 `파일:줄` 로 돌려준다. 읽는 방법을 받아 파일 없이도 시험한다. */
export function findStdoutWrites(files: readonly string[], read: (file: string) => string): string[] {
  const found: string[] = [];
  for (const file of files) {
    if (!/\.(ts|js|mjs)$/.test(file) || /\.test\.ts$/.test(file)) continue;
    if (!SOURCE_DIRS.some((dir) => dir.test(file))) continue;
    read(file)
      .split("\n")
      .forEach((line, index) => {
        if (STDOUT_WRITE.test(line)) found.push(`${file}:${index + 1}`);
      });
  }
  return found;
}

test("플러그인 MCP 서버 운영 코드는 표준 출력에 쓰지 않는다", () => {
  const files = trackedWorktreeFiles(ROOT, ["hermes/connectors", "connectors/career/plugin/src"]);
  assert.ok(files.some((file) => SOURCE_DIRS[0]!.test(file)), "플러그인 src 를 찾지 못했다");
  assert.deepEqual(
    findStdoutWrites(files, (file) => readFileSync(join(ROOT, file), "utf8")),
    [],
  );
});

test("검사는 console.log 와 process.stdout 을 잡고 테스트 파일과 표준 오류는 넘긴다", () => {
  const sources: Record<string, string> = {
    "hermes/connectors/sample/src/server.ts": 'process.stderr.write("ok\\n");\nconsole.log("x");',
    "hermes/connectors/sample/src/tools.ts": "process.stdout.write(x);",
    "hermes/connectors/sample/src/tools.test.ts": 'console.log("test only");',
    "connectors/career/plugin/src/errors.ts": 'console.info("x");',
    "hermes/connectors/sample/scripts/build.ts": 'console.log("build");',
  };
  assert.deepEqual(findStdoutWrites(Object.keys(sources), (file) => sources[file]!), [
    "hermes/connectors/sample/src/server.ts:2",
    "hermes/connectors/sample/src/tools.ts:1",
    "connectors/career/plugin/src/errors.ts:1",
  ]);
});
