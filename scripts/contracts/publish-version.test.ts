import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { chmodSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { readRecordLines, readVersion } from "./changes.ts";

const ENTRY = `openapi: 3.0.3
info:
  title: Control Plane API
  version: 1.0.0
  description: |
    1.0.0 은 지금 코드에서 처음 뽑은 계약이다.
paths: {}
`;

function git(cwd: string, args: string[]): string {
  return execFileSync("git", args, {
    cwd,
    encoding: "utf8",
    env: {
      ...process.env,
      GIT_AUTHOR_NAME: "t",
      GIT_AUTHOR_EMAIL: "t@example.com",
      GIT_COMMITTER_NAME: "t",
      GIT_COMMITTER_EMAIL: "t@example.com",
    },
  });
}

function commitFile(cwd: string, file: string, body: string, message: string): void {
  mkdirSync(join(cwd, file, ".."), { recursive: true });
  writeFileSync(join(cwd, file), body);
  git(cwd, ["add", file]);
  git(cwd, ["commit", "-q", "-m", message]);
}

/** 옛 커밋에는 조각 하나, 최신 main 에는 조각 셋이 있는 원격과 그 클론을 만든다. */
function remoteWithThreeFragments(): { parent: string; root: string; bare: string } {
  const parent = mkdtempSync(join(tmpdir(), "contract-publish-"));
  const bare = join(parent, "bare.git");
  const root = join(parent, "work");
  git(parent, ["init", "-q", "--bare", "-b", "main", bare]);
  git(parent, ["init", "-q", "-b", "main", root]);
  commitFile(root, "contracts/control-plane/openapi.yaml", ENTRY, "첫 계약");
  commitFile(root, "contracts/changes/one.minor.md", "경로를 더했다.\n", "조각 하나");
  const old = git(root, ["rev-parse", "HEAD"]).trim();
  commitFile(root, "contracts/changes/two.patch.md", "설명을 고쳤다.\n", "조각 둘");
  commitFile(root, "contracts/changes/three.major.md", "큰 변경을 넣었다.\n", "조각 셋");
  git(root, ["remote", "add", "origin", bare]);
  git(root, ["push", "-q", "origin", "main"]);
  git(root, ["checkout", "-q", "--detach", old]);
  return { parent, root, bare };
}

function fakeGh(dir: string): void {
  const bin = join(dir, "bin");
  mkdirSync(bin, { recursive: true });
  writeFileSync(join(bin, "gh"), `#!/bin/bash
printf '%s\\n' "$*" >> "${dir}/gh.log"
if [ "$1" = "pr" ] && [ "$2" = "list" ]; then
  printf '%s\\n' '[]'
  exit 0
fi
exit 0
`);
  chmodSync(join(bin, "gh"), 0o755);
}

test("늦은 실행은 트리거 커밋이 아니라 최신 main 을 적용한다", () => {
  const { parent, root, bare } = remoteWithThreeFragments();
  const binParent = mkdtempSync(join(tmpdir(), "contract-gh-"));
  try {
    fakeGh(binParent);
    execFileSync("bash", [join(import.meta.dirname, "publish-version.sh")], {
      cwd: root,
      encoding: "utf8",
      env: {
        ...process.env,
        PATH: `${join(binParent, "bin")}:${process.env.PATH ?? ""}`,
        GITHUB_REPOSITORY: "jon890/fos-assistant",
        GITHUB_REPOSITORY_OWNER: "jon890",
        APP_SLUG: "contract-bot",
        GIT_AUTHOR_NAME: "t",
        GIT_AUTHOR_EMAIL: "t@example.com",
        GIT_COMMITTER_NAME: "t",
        GIT_COMMITTER_EMAIL: "t@example.com",
      },
    });
    const shown = git(bare, ["show", "contract-version:contracts/control-plane/openapi.yaml"]);
    assert.equal(readVersion(shown), "2.0.0");
    assert.equal(readRecordLines(shown)[0], "    2.0.0 은 큰 변경을 넣었다.");
    assert.equal(git(bare, ["ls-tree", "-r", "--name-only", "contract-version", "--", "contracts/changes"]).trim(), "");
  } finally {
    rmSync(parent, { recursive: true, force: true });
    rmSync(binParent, { recursive: true, force: true });
  }
});

test("푸시 직전에 main 이 바뀌면 그 main 으로 다시 적용한다", () => {
  const { parent, root, bare } = remoteWithThreeFragments();
  const binParent = mkdtempSync(join(tmpdir(), "contract-gh-"));
  const hook = join(binParent, "hook.sh");
  try {
    fakeGh(binParent);
    writeFileSync(hook, `#!/bin/bash
set -euo pipefail
if [ -f ${JSON.stringify(join(binParent, "ran"))} ]; then
  exit 0
fi
touch ${JSON.stringify(join(binParent, "ran"))}
git fetch -q origin main
git checkout -q -B main origin/main
printf '%s\\n' '한 줄을 더했다.' > contracts/changes/four.patch.md
git add contracts/changes/four.patch.md
git commit -q -m '조각 넷'
git push -q origin main
`);
    chmodSync(hook, 0o755);
    execFileSync("bash", [join(import.meta.dirname, "publish-version.sh")], {
      cwd: root,
      encoding: "utf8",
      env: {
        ...process.env,
        PATH: `${join(binParent, "bin")}:${process.env.PATH ?? ""}`,
        GITHUB_REPOSITORY: "jon890/fos-assistant",
        GITHUB_REPOSITORY_OWNER: "jon890",
        APP_SLUG: "contract-bot",
        CONTRACT_VERSION_RECHECK_HOOK: hook,
        GIT_AUTHOR_NAME: "t",
        GIT_AUTHOR_EMAIL: "t@example.com",
        GIT_COMMITTER_NAME: "t",
        GIT_COMMITTER_EMAIL: "t@example.com",
      },
    });
    const shown = git(bare, ["show", "contract-version:contracts/control-plane/openapi.yaml"]);
    assert.equal(readVersion(shown), "2.0.1");
    assert.equal(readRecordLines(shown)[0], "    2.0.1 은 한 줄을 더했다.");
  } finally {
    rmSync(parent, { recursive: true, force: true });
    rmSync(binParent, { recursive: true, force: true });
  }
});
