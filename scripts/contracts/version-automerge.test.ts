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
import { dirname, join } from "node:path";
import { type TestContext, test } from "node:test";
import { type Outcome, automerge } from "./version-automerge.ts";

const BOT = "contract-bot[bot]";
const REPOSITORY = "example/repo";
const CONTRACT = "contracts/control-plane/openapi.yaml";
const CONTRACT_FRAGMENT = "contracts/changes/one.minor.md";
const PLUGIN = "connectors/mail/.claude-plugin/plugin.json";
const CHANGELOG = "connectors/mail/CHANGELOG.md";
const PLUGIN_FRAGMENT = "connectors/changes/mail/one.patch.md";
const CATALOG = "test/resources/connector-argument-catalog.json";

const FILES: Record<string, string> = {
  [CONTRACT]: `openapi: 3.0.3
info:
  title: Control Plane API
  version: 1.0.0
  description: |
    1.0.0 은 지금 코드에서 처음 뽑은 계약이다.
paths: {}
`,
  [CONTRACT_FRAGMENT]: "경로를 더했다.\n",
  [PLUGIN]: '{\n  "name": "mail",\n  "version": "0.1.0"\n}\n',
  [CHANGELOG]: "# 바뀐 점\n\n## 0.1.0 - 2026-12-01\n\n- 처음 냈어요\n",
  "connectors/mail/src/server.ts": "export {};\n",
  [PLUGIN_FRAGMENT]: "- 오류를 고쳤어요\n",
  [CATALOG]: '{ "version": "0.1.0" }\n',
};

type Repo = {
  cwd: string;
  git: (...args: string[]) => string;
  write: (files: Record<string, string>) => void;
  commit: (message: string) => string;
};

/** main 에 계약과 플러그인, 조각이 하나씩 있는 저장소. origin/main 은 main 을 따라가게 직접 옮긴다. */
function repository(context: TestContext): Repo {
  const cwd = mkdtempSync(join(tmpdir(), "version-automerge-"));
  context.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args: string[]) =>
    execFileSync(
      "git",
      ["-c", "user.name=t", "-c", "user.email=t@example.invalid", ...args],
      { cwd, encoding: "utf8" },
    ).trim();
  const write = (files: Record<string, string>) => {
    for (const [path, text] of Object.entries(files)) {
      mkdirSync(dirname(join(cwd, path)), { recursive: true });
      writeFileSync(join(cwd, path), text);
    }
  };
  const commit = (message: string) => {
    git("add", "-A");
    git("commit", "-qm", message);
    return git("rev-parse", "HEAD");
  };
  git("init", "-q", "-b", "main");
  write(FILES);
  commit("main");
  git("update-ref", "refs/remotes/origin/main", "main");
  return { cwd, git, write, commit };
}

/** 봇처럼 main 에서 브랜치를 만들고 실제 apply 를 돌린다. 커밋은 하지 않는다. */
function apply(repo: Repo, branch: "contract-version" | "plugin-version") {
  repo.git("switch", "-qc", branch);
  const script =
    branch === "contract-version"
      ? "changes.ts"
      : "../checks/plugins/plugin-changes.ts";
  execFileSync("node", [join(import.meta.dirname, script), "apply"], {
    cwd: repo.cwd,
    stdio: "pipe",
  });
  if (branch === "plugin-version")
    repo.write({ [CATALOG]: '{ "version": "0.1.1" }\n' });
}

function moveMain(repo: Repo, files: Record<string, string>): void {
  const branch = repo.git("branch", "--show-current");
  repo.git("switch", "-q", "main");
  repo.write(files);
  repo.commit("다른 PR");
  repo.git("update-ref", "refs/remotes/origin/main", "main");
  repo.git("switch", "-q", branch);
}

type Options = {
  actor?: string;
  author?: string;
  committer?: string;
  /** 봇이 연 PR 의 head 저장소. */
  headRepository?: string;
  draft?: boolean;
  prHead?: string;
  /** 이미 남긴 댓글의 번호. */
  commentId?: string;
  mergeFails?: boolean;
  /** 확인하는 사이 다른 실행이 머지했다. */
  closed?: boolean;
};

function judge(repo: Repo, options: Options = {}) {
  const branch = repo.git("branch", "--show-current");
  const headSha = repo.git("rev-parse", "HEAD");
  repo.git("switch", "-q", "main");
  const calls: string[][] = [];
  const outcome: Outcome = automerge(
    repo.cwd,
    {
      repository: REPOSITORY,
      branch,
      headSha,
      actor: options.actor ?? BOT,
      bot: BOT,
    },
    (args) => {
      calls.push(args);
      if (args[1]?.includes("/pulls?"))
        return JSON.stringify([
          {
            number: 9,
            draft: false,
            user: { login: "someone" },
            head: { sha: headSha, repo: { full_name: REPOSITORY } },
          },
          {
            number: 7,
            draft: options.draft ?? false,
            user: { login: BOT },
            head: {
              sha: options.prHead ?? headSha,
              repo: { full_name: options.headRepository ?? REPOSITORY },
            },
          },
        ]);
      if (args[1]?.endsWith("/pulls/7"))
        return options.closed ? "closed\n" : "open\n";
      if (args[1]?.includes("/commits/")) {
        assert.equal(args.at(-1), "[.author.login, .committer.login]");
        return JSON.stringify([
          options.author ?? BOT,
          options.committer ?? BOT,
        ]);
      }
      if (args.includes("--paginate")) return options.commentId ?? "";
      if (args[1] === "merge" && options.mergeFails) throw new Error("405");
      return "";
    },
  );
  const writes = calls.filter(
    (args) => args[0] === "pr" || args.includes("-X"),
  );
  return { outcome, writes, headSha };
}

function assertRefused(result: ReturnType<typeof judge>, reason: RegExp): void {
  assert.equal(result.outcome.action, "refused");
  assert.match(result.outcome.reasons.join("\n"), reason);
  assert.equal(result.writes.length, 1, "머지하지 않고 댓글만 쓴다");
  assert.match(result.writes[0].join(" "), /issues\/7\/comments/);
  assert.match(result.writes[0].join(" "), reason);
}

for (const branch of ["contract-version", "plugin-version"] as const) {
  test(`${branch}: 봇이 조각을 반영한 결과 그대로면 확인한 커밋을 지정해 머지한다`, (context) => {
    const repo = repository(context);
    apply(repo, branch);
    repo.commit("버전");
    const { outcome, writes, headSha } = judge(repo);
    assert.deepEqual(outcome, { action: "merged", reasons: [] });
    assert.deepEqual(writes, [
      [
        "pr",
        "merge",
        "7",
        "--repo",
        REPOSITORY,
        "--merge",
        "--match-head-commit",
        headSha,
      ],
    ]);
  });

  test(`${branch}: 허용 목록 밖의 파일이 하나라도 있으면 머지하지 않고 까닭을 남긴다`, (context) => {
    const repo = repository(context);
    apply(repo, branch);
    repo.write({ "connectors/mail/src/server.ts": "export const a = 1;\n" });
    repo.commit("버전");
    assertRefused(judge(repo), /connectors\/mail\/src\/server\.ts|다른 파일/);
  });

  test(`${branch}: 봇이 PR 을 연 뒤 조각이 더 들어왔으면 댓글 없이 다음 CI 를 기다린다`, (context) => {
    const repo = repository(context);
    apply(repo, branch);
    repo.commit("버전");
    moveMain(repo, {
      "contracts/changes/two.patch.md": "설명을 고쳤다.\n",
      "connectors/changes/mail/two.patch.md": "- 하나 더 고쳤어요\n",
    });
    const { outcome, writes } = judge(repo);
    assert.equal(outcome.action, "skipped");
    assert.deepEqual(writes, []);
  });

  test(`${branch}: main 이 PR 과 상관없는 파일만 바꿨으면 머지한다`, (context) => {
    const repo = repository(context);
    apply(repo, branch);
    repo.commit("버전");
    moveMain(repo, { "notes/a.txt": "글\n" });
    assert.equal(judge(repo).outcome.action, "merged");
  });
}

test("계약 버전 PR 이 버전과 기록 줄 말고 계약 본문을 바꾸면 머지하지 않는다", (context) => {
  const repo = repository(context);
  apply(repo, "contract-version");
  const text = readFileSync(join(repo.cwd, CONTRACT), "utf8");
  repo.write({ [CONTRACT]: text.replace("paths: {}", "paths: { /a: {} }") });
  repo.commit("버전");
  assertRefused(judge(repo), /apply/);
});

test("플러그인 버전 PR 의 정의 파일이 버전 말고 다른 칸도 바꾸면 머지하지 않는다", (context) => {
  const repo = repository(context);
  apply(repo, "plugin-version");
  const text = readFileSync(join(repo.cwd, PLUGIN), "utf8");
  repo.write({ [PLUGIN]: text.replace('"mail"', '"other"') });
  repo.commit("버전");
  assertRefused(judge(repo), /plugin\.json/);
});

test("생성 목록의 실행 권한이 바뀌면 내용이 맞아도 머지하지 않는다", (context) => {
  const repo = repository(context);
  apply(repo, "plugin-version");
  chmodSync(join(repo.cwd, CATALOG), 0o755);
  repo.commit("버전");
  assertRefused(judge(repo), /connector-argument-catalog\.json/);
});

test("사람이 봇 브랜치에 커밋을 더하면 머지하지 않는다", (context) => {
  const repo = repository(context);
  apply(repo, "plugin-version");
  repo.commit("버전");
  repo.write({ [CHANGELOG]: FILES[CHANGELOG] });
  repo.commit("사람의 커밋");
  assertRefused(judge(repo), /2개/);
});

test("커밋을 만든 계정이나 CI 를 시작한 계정이 봇이 아니면 머지하지 않는다", (context) => {
  const repo = repository(context);
  apply(repo, "contract-version");
  repo.commit("버전");
  assertRefused(judge(repo, { author: "someone" }), /봇이 만들지 않은 커밋/);
  // 작성자는 누구나 봇으로 적을 수 있다. 커미터만 사람이어도 막는다.
  repo.git("switch", "-q", "contract-version");
  assertRefused(judge(repo, { committer: "someone" }), /봇이 만들지 않은 커밋/);
  repo.git("switch", "-q", "contract-version");
  assertRefused(judge(repo, { actor: "someone" }), /봇이 아닌 계정/);
});

test("PR 이 고친 파일을 main 도 바꿨으면 머지하지 않는다", (context) => {
  const repo = repository(context);
  apply(repo, "plugin-version");
  repo.commit("버전");
  moveMain(repo, { [CATALOG]: '{ "version": "0.1.0", "more": true }\n' });
  assertRefused(judge(repo), /main 에서도 바뀌었다/);
});

test("CI 뒤에 새 커밋이 올라왔거나 Draft 면 아무것도 쓰지 않는다", (context) => {
  const repo = repository(context);
  apply(repo, "contract-version");
  repo.commit("버전");
  for (const options of [{ prHead: "0".repeat(40) }, { draft: true }]) {
    repo.git("switch", "-q", "contract-version");
    const { outcome, writes } = judge(repo, options);
    assert.equal(outcome.action, "skipped");
    assert.deepEqual(writes, []);
  }
});

test("다른 저장소에서 온 PR 은 봇이 열었어도 아무것도 쓰지 않는다", (context) => {
  const repo = repository(context);
  apply(repo, "contract-version");
  repo.commit("버전");
  const { outcome, writes } = judge(repo, { headRepository: "fork/repo" });
  assert.equal(outcome.action, "skipped");
  assert.deepEqual(writes, []);
});

test("까닭을 다시 남길 때는 앞 댓글을 고쳐 쓴다", (context) => {
  const repo = repository(context);
  apply(repo, "contract-version");
  repo.commit("버전");
  const { writes } = judge(repo, { actor: "someone", commentId: "31\n" });
  assert.equal(writes.length, 1);
  assert.match(writes[0].join(" "), /-X PATCH \S+\/issues\/comments\/31 /);
});

test("브랜치 보호 때문에 머지가 거절되면 다른 방법을 쓰지 않고 까닭을 남긴다", (context) => {
  const repo = repository(context);
  apply(repo, "contract-version");
  repo.commit("버전");
  const { outcome, writes } = judge(repo, { mergeFails: true });
  assert.equal(outcome.action, "refused");
  assert.equal(writes.length, 2);
  assert.match(writes[1].join(" "), /GitHub 이 머지를 거절했다/);
});

test("겹친 다른 실행이 먼저 머지했으면 머지하지 않았다는 댓글을 남기지 않는다", (context) => {
  const repo = repository(context);
  apply(repo, "contract-version");
  repo.commit("버전");
  const { outcome, writes } = judge(repo, { mergeFails: true, closed: true });
  assert.equal(outcome.action, "skipped");
  assert.deepEqual(
    writes.map((args) => args[1]),
    ["merge"],
  );
});

test("workflow 는 PR 코드를 받지 않고 기본 브랜치의 스크립트로만 돈다", () => {
  const text = readFileSync(
    join(import.meta.dirname, "../../.github/workflows/version-automerge.yml"),
    "utf8",
  );
  assert.match(text, /^ {2}workflow_run:$/m);
  assert.doesNotMatch(text, /^ {2}pull_request(_target)?:/m);
  assert.deepEqual(
    [...text.matchAll(/^\s+ref: (.+)$/gm)].map((match) => match[1]),
    ["main"],
  );
  assert.match(text, /workflow_run\.conclusion == 'success'/);
  assert.match(
    text,
    /workflow_run\.head_repository\.id == github\.event\.repository\.id/,
  );
  assert.doesNotMatch(text, /--admin/);
  // 묶음을 두면 건너뛸 실행이 기다리던 정상 실행을 취소한다.
  assert.doesNotMatch(text, /^ *concurrency:/m);
});
