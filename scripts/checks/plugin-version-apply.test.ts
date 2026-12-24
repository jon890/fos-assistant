// 버전 봇의 VERSION_APPLY 가 조각 반영 뒤 카탈로그 producer 를 부르는지 확인한다. producer 는 가짜 PYTHON 으로 바꾼다.
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  chmodSync,
  existsSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

const SCRIPT = join(import.meta.dirname, "plugin-version-apply.ts");

/** 받은 인자를 calls 파일에 쓰고 exit 로 끝나는 가짜 Python 을 둔 빈 폴더에서 body 를 돌린다. */
function withDir(
  exit: number,
  body: (cwd: string, python: string, calls: string) => void,
) {
  const cwd = mkdtempSync(join(tmpdir(), "plugin-version-apply-"));
  try {
    const calls = join(cwd, "calls.txt");
    const python = join(cwd, "fake-python");
    writeFileSync(python, `#!/bin/sh\necho "$@" >> "${calls}"\nexit ${exit}\n`);
    chmodSync(python, 0o755);
    body(cwd, python, calls);
  } finally {
    rmSync(cwd, { recursive: true, force: true });
  }
}

function gitRepo(cwd: string) {
  const git = (...args: string[]) => execFileSync("git", args, { cwd });
  git("init", "-q");
  git(
    "-c",
    "user.name=t",
    "-c",
    "user.email=t@example.test",
    "commit",
    "-q",
    "--allow-empty",
    "-m",
    "init",
  );
}

function run(cwd: string, python: string, ...args: string[]) {
  return spawnSync(process.execPath, [SCRIPT, ...args], {
    cwd,
    encoding: "utf8",
    env: { ...process.env, PYTHON: python },
  });
}

test("apply 가 끝나면 카탈로그 계약 자료 producer 를 한 번 부른다", () => {
  withDir(0, (cwd, python, calls) => {
    gitRepo(cwd);
    const result = run(cwd, python, "apply", "--date", "2026-12-11");
    assert.equal(result.status, 0, result.stdout + result.stderr);
    assert.match(
      readFileSync(calls, "utf8"),
      /hermes\/plugins\/dashboard-profile-api\/tests\/fixtures\/export_argument_catalog\.py\n$/,
    );
  });
});

test("apply 가 아닌 명령은 producer 를 부르지 않고 2 로 끝난다", () => {
  withDir(0, (cwd, python, calls) => {
    const result = run(cwd, python, "check");
    assert.equal(result.status, 2);
    assert.equal(existsSync(calls), false);
  });
});

test("조각 반영이 실패하면 producer 를 부르지 않고 실패로 끝난다", () => {
  withDir(0, (cwd, python, calls) => {
    // git 저장소가 아니라 조각 목록을 읽지 못한다.
    const result = run(cwd, python, "apply");
    assert.notEqual(result.status, 0);
    assert.equal(existsSync(calls), false);
  });
});

test("producer 가 실패하면 실패로 끝나 봇이 낡은 자료로 PR 을 올리지 않는다", () => {
  withDir(3, (cwd, python, calls) => {
    gitRepo(cwd);
    const result = run(cwd, python, "apply");
    assert.notEqual(result.status, 0);
    assert.equal(existsSync(calls), true);
  });
});
