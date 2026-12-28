import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import {
  chmodSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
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

function commitFile(
  cwd: string,
  file: string,
  body: string,
  message: string,
): void {
  mkdirSync(join(cwd, file, ".."), { recursive: true });
  writeFileSync(join(cwd, file), body);
  git(cwd, ["add", file]);
  git(cwd, ["commit", "-q", "-m", message]);
}

/** 옛 커밋에는 조각 하나, 최신 main 에는 조각 셋이 있는 원격과 그 클론을 만든다. */
function remoteWithThreeFragments(): {
  parent: string;
  root: string;
  bare: string;
} {
  const parent = mkdtempSync(join(tmpdir(), "contract-publish-"));
  const bare = join(parent, "bare.git");
  const root = join(parent, "work");
  git(parent, ["init", "-q", "--bare", "-b", "main", bare]);
  git(parent, ["init", "-q", "-b", "main", root]);
  commitFile(root, "contracts/control-plane/openapi.yaml", ENTRY, "첫 계약");
  commitFile(
    root,
    "contracts/changes/one.minor.md",
    "경로를 더했다.\n",
    "조각 하나",
  );
  const old = git(root, ["rev-parse", "HEAD"]).trim();
  commitFile(
    root,
    "contracts/changes/two.patch.md",
    "설명을 고쳤다.\n",
    "조각 둘",
  );
  commitFile(
    root,
    "contracts/changes/three.major.md",
    "큰 변경을 넣었다.\n",
    "조각 셋",
  );
  git(root, ["remote", "add", "origin", bare]);
  git(root, ["push", "-q", "origin", "main"]);
  git(root, ["checkout", "-q", "--detach", old]);
  return { parent, root, bare };
}

/** pr list 는 openPulls 를 JSON 으로 돌려주고, 그 밖의 호출은 기록만 한다. */
function fakeGh(dir: string, openPulls: unknown[] = []): void {
  const bin = join(dir, "bin");
  mkdirSync(bin, { recursive: true });
  writeFileSync(join(dir, "pr-list.json"), JSON.stringify(openPulls));
  writeFileSync(
    join(bin, "gh"),
    `#!/bin/bash
printf '%s\\n' "$*" >> "${dir}/gh.log"
if [ "$1" = "pr" ] && [ "$2" = "list" ]; then
  cat "${dir}/pr-list.json"
  exit 0
fi
exit 0
`,
  );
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
    const shown = git(bare, [
      "show",
      "contract-version:contracts/control-plane/openapi.yaml",
    ]);
    assert.equal(readVersion(shown), "2.0.0");
    assert.equal(readRecordLines(shown)[0], "    2.0.0 은 큰 변경을 넣었다.");
    assert.equal(
      git(bare, [
        "ls-tree",
        "-r",
        "--name-only",
        "contract-version",
        "--",
        "contracts/changes",
      ]).trim(),
      "",
    );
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
    writeFileSync(
      hook,
      `#!/bin/bash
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
`,
    );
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
    const shown = git(bare, [
      "show",
      "contract-version:contracts/control-plane/openapi.yaml",
    ]);
    assert.equal(readVersion(shown), "2.0.1");
    assert.equal(readRecordLines(shown)[0], "    2.0.1 은 한 줄을 더했다.");
  } finally {
    rmSync(parent, { recursive: true, force: true });
    rmSync(binParent, { recursive: true, force: true });
  }
});

test("gh pr list 가 app/<slug> 작성자로 돌려준 열린 버전 PR 이 있으면 새 PR 을 만들지 않는다", () => {
  const { parent, root } = remoteWithThreeFragments();
  const binParent = mkdtempSync(join(tmpdir(), "contract-gh-"));
  try {
    // 실제 gh pr list --json author 는 GitHub App 작성자를 app/<slug> 로 돌려준다.
    fakeGh(binParent, [
      {
        number: 1516,
        author: { is_bot: true, login: "app/contract-bot" },
        headRepositoryOwner: { login: "jon890" },
        isCrossRepository: false,
      },
    ]);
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
    const calls = readFileSync(join(binParent, "gh.log"), "utf8");
    assert.match(calls, /^pr list /m);
    assert.doesNotMatch(calls, /^pr create /m);
  } finally {
    rmSync(parent, { recursive: true, force: true });
    rmSync(binParent, { recursive: true, force: true });
  }
});

test("VERSION_* 를 주면 플러그인 조각을 plugin-version 브랜치와 그 제목의 PR 로 올린다", () => {
  const parent = mkdtempSync(join(tmpdir(), "plugin-publish-"));
  const bare = join(parent, "bare.git");
  const root = join(parent, "work");
  const binParent = mkdtempSync(join(tmpdir(), "plugin-gh-"));
  try {
    git(parent, ["init", "-q", "--bare", "-b", "main", bare]);
    git(parent, ["init", "-q", "-b", "main", root]);
    commitFile(
      root,
      "connectors/mail/.claude-plugin/plugin.json",
      '{\n  "name": "mail",\n  "version": "0.1.0"\n}\n',
      "플러그인",
    );
    commitFile(
      root,
      "connectors/mail/CHANGELOG.md",
      "# 바뀐 점\n\n## 0.1.0 - 2026-12-01\n\n- 시작했어요\n",
      "기록",
    );
    commitFile(
      root,
      "connectors/changes/mail/search.minor.md",
      "- 찾을 수 있어요\n",
      "조각",
    );
    commitFile(
      root,
      "test/resources/connector-argument-catalog.json",
      "{}\n",
      "계약 자료",
    );
    // 조각이 main 에 들어오면 workflow 가 깨어나고, 남은 조각을 새 자리에서 찾는다.
    const workflow = readFileSync(
      join(import.meta.dirname, "../../.github/workflows/version-plugin.yml"),
      "utf8",
    );
    assert.ok(workflow.includes('      - "connectors/changes/**"\n'));
    assert.ok(
      workflow.includes(
        "git ls-tree -r --name-only origin/main -- connectors/changes)",
      ),
    );
    const versionPaths = /^ +VERSION_PATHS: (.+)$/m.exec(workflow)?.[1] ?? "";
    git(root, ["remote", "add", "origin", bare]);
    git(root, ["push", "-q", "origin", "main"]);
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
        VERSION_BRANCH: "plugin-version",
        VERSION_APPLY: join(
          import.meta.dirname,
          "..",
          "checks",
          "plugins",
          "plugin-changes.ts",
        ),
        VERSION_PATHS: versionPaths,
        VERSION_TITLE: "docs(docs): 플러그인 바뀐 점 조각을 버전에 반영한다",
        VERSION_SUMMARY: "플러그인 조각을 반영한다.",
        GIT_AUTHOR_NAME: "t",
        GIT_AUTHOR_EMAIL: "t@example.com",
        GIT_COMMITTER_NAME: "t",
        GIT_COMMITTER_EMAIL: "t@example.com",
      },
    });
    const shown = git(bare, [
      "show",
      "plugin-version:connectors/mail/.claude-plugin/plugin.json",
    ]);
    assert.equal(JSON.parse(shown).version, "0.2.0");
    assert.equal(
      git(bare, [
        "ls-tree",
        "-r",
        "--name-only",
        "plugin-version",
        "--",
        "connectors/changes",
      ]).trim(),
      "",
    );
    // 버전 PR 은 버전과 CHANGELOG.md, 조각 지우기만 담는다.
    assert.equal(
      git(bare, [
        "diff",
        "--name-status",
        "--no-renames",
        "main",
        "plugin-version",
      ]).trim(),
      [
        "D\tconnectors/changes/mail/search.minor.md",
        "M\tconnectors/mail/.claude-plugin/plugin.json",
        "M\tconnectors/mail/CHANGELOG.md",
      ]
        .sort((a, b) => a.slice(2).localeCompare(b.slice(2)))
        .join("\n"),
    );
    const log = readFileSync(join(binParent, "gh.log"), "utf8");
    assert.match(log, /--head plugin-version/);
    assert.match(log, /플러그인 바뀐 점 조각을 버전에 반영한다/);
  } finally {
    rmSync(parent, { recursive: true, force: true });
    rmSync(binParent, { recursive: true, force: true });
  }
});
