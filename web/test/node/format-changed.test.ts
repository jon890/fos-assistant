// 코드 규칙: rule-43. `pnpm format:check` 와 같은 명령(changed-files.mjs 로 고른 파일을 oxfmt 로 검사)이
// 실제 oxfmt 와 저장소 root 의 .oxfmtrc.json 으로 포맷 위반을 실패로 알리는지 본다.
// 임시 git 저장소에 설정을 복사하고 표본을 써서 돌린다. 저장소 파일은 건드리지 않는다.
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { cpSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { afterEach, beforeEach, test } from "node:test";

const WEB = fileURLToPath(new URL("../../", import.meta.url));
const OXFMT = join(WEB, "node_modules/.bin/oxfmt");
const SCRIPT = join(WEB, "scripts/changed-files.mjs");
const UNFORMATTED = "export const value = {a:1}\n";

let repo: string;

function git(...args: string[]): void {
  execFileSync("git", args, {
    cwd: repo,
    env: {
      ...process.env,
      GIT_CONFIG_GLOBAL: "/dev/null",
      GIT_CONFIG_NOSYSTEM: "1",
    },
  });
}

function write(file: string, content: string): void {
  mkdirSync(dirname(join(repo, file)), { recursive: true });
  writeFileSync(join(repo, file), content);
}

/** package.json 의 format:check 와 같은 인자로 돌린다. */
function formatCheck(): number | null {
  return spawnSync(
    "node",
    [SCRIPT, OXFMT, "--check", "--no-error-on-unmatched-pattern"],
    { cwd: join(repo, "web"), encoding: "utf8" },
  ).status;
}

beforeEach(() => {
  repo = mkdtempSync(join(tmpdir(), "format-changed-"));
  cpSync(join(WEB, "../.oxfmtrc.json"), join(repo, ".oxfmtrc.json"));
  write("web/src/base.ts", "export const base = 1;\n");
  git("init", "-q", "-b", "main");
  git("add", "-A");
  git(
    "-c",
    "user.name=test",
    "-c",
    "user.email=test@example.com",
    "commit",
    "-q",
    "-m",
    "base",
  );
  git("update-ref", "refs/remotes/origin/main", "HEAD");
});

afterEach(() => {
  rmSync(repo, { recursive: true, force: true });
});

test("이름에 공백이 있는 web 파일의 포맷 위반을 실패로 알린다", () => {
  write("web/src/a b.ts", UNFORMATTED);
  assert.equal(formatCheck(), 1);
});

test("포맷을 맞춘 이름에 공백이 있는 파일은 통과한다", () => {
  write("web/src/a b.ts", "export const value = { a: 1 };\n");
  assert.equal(formatCheck(), 0);
});

test("포맷 검사에서 뺀 web/test 파일만 바뀌면 위반이 있어도 통과한다", () => {
  write("web/test/sample.ts", UNFORMATTED);
  assert.equal(formatCheck(), 0);
});
