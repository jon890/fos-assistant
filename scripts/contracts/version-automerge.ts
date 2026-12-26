#!/usr/bin/env node
// CI 를 통과한 버전 PR 을 머지할지 정하고 머지한다. version-automerge.yml 이 main 을 받은 자리에서 부른다.
//
//   node scripts/contracts/version-automerge.ts
//   GH_TOKEN, APP_SLUG, GITHUB_REPOSITORY, CI_BRANCH, CI_HEAD_SHA, CI_ACTOR 를 읽는다
//
// 아래가 모두 맞을 때만 머지한다. 하나라도 틀리면 까닭을 PR 댓글 하나에 남기고 사람에게 맡긴다.
// - 이 저장소의 봇 브랜치에서 봇이 연 PR 이고, CI 를 통과한 커밋이 지금 head 다.
// - 봇이 CI 를 시작했고, main 위에 봇의 커밋 하나만 있다.
// - 바뀐 파일과 내용이 PR 의 base 에서 조각을 반영한 결과와 같다.
// 필수 검사는 브랜치 보호가 막는다. 관리자 권한으로 넘기지 않는다.
// PR 의 파일은 git 객체로만 읽고 실행하지 않는다. Node 내장 모듈만 쓴다.
import { execFileSync } from "node:child_process";
import { pathToFileURL } from "node:url";
import {
  checkVersionPr,
  entryDate,
} from "../checks/plugins/check-plugin-versions.ts";
import {
  CHANGES_DIR,
  fragmentsAt,
  type Read,
  repositoryPlugins,
} from "../checks/plugins/plugin-changes.ts";
import { git, fragmentOrder, readTree } from "./changes-git.ts";
import {
  CHANGES_PREFIX,
  check,
  PLUGIN_VERSION_BRANCH,
  VERSION_BRANCH,
} from "./changes.ts";

const MARKER = "<!-- version-automerge -->";

/** gh 를 부른다. 테스트는 가짜를 넣는다. */
export type Gh = (args: string[]) => string;

export type CiRun = {
  repository: string;
  branch: string;
  headSha: string;
  /** CI 를 처음 시작한 계정. 커밋 작성자는 누구나 봇으로 적을 수 있어 push 한 계정을 함께 본다. */
  actor: string;
  /** 버전 봇의 로그인. `<slug>[bot]` 이다. */
  bot: string;
};

export type Outcome = {
  action: "merged" | "refused" | "skipped";
  reasons: string[];
};

type Pull = {
  number: number;
  draft: boolean;
  user: { login: string } | null;
  head: { sha: string; repo: { full_name: string } | null };
};

/** 두 커밋 사이에서 바뀐 경로. 고침과 지움이 아니거나 파일 종류, 권한이 바뀌면 errors 에 적는다. */
export function changedFiles(
  cwd: string,
  base: string,
  head: string,
): { paths: string[]; errors: string[] } {
  const fields = git(["diff", "--raw", "--no-renames", "-z", base, head], cwd)
    .split("\0")
    .filter(Boolean);
  const paths: string[] = [];
  const errors: string[] = [];
  for (let at = 0; at < fields.length; at += 2) {
    const [before, after, , , status] = fields[at].slice(1).split(" ");
    const path = fields[at + 1];
    paths.push(path);
    if (status !== "D" && !(status === "M" && before === after))
      errors.push(
        `버전 PR 은 있던 파일의 내용만 고치거나 조각을 지운다: ${path}`,
      );
  }
  return { paths, errors };
}

/** PR 의 변경이 base 에서 조각을 반영한 결과와 다른 점. 비면 같다. */
export function changeErrors(
  cwd: string,
  branch: string,
  base: string,
  head: string,
  bot: string,
): string[] {
  const { paths, errors } = changedFiles(cwd, base, head);
  if (branch === VERSION_BRANCH) {
    const baseTree = readTree(base, cwd);
    const fragments = [...baseTree.keys()].filter((path) =>
      path.startsWith(CHANGES_PREFIX),
    );
    errors.push(
      ...check({
        base: baseTree,
        head: readTree(head, cwd),
        headRef: branch,
        author: bot,
        bot,
        fragmentOrder: fragmentOrder(base, fragments, cwd),
        diffPaths: paths,
      }),
    );
    return errors;
  }
  if (branch !== PLUGIN_VERSION_BRANCH)
    return [`버전 봇의 브랜치가 아니다: ${branch}`];
  const readAt =
    (rev: string): Read =>
    (path) => {
      try {
        return execFileSync("git", ["show", `${rev}:${path}`], {
          cwd,
          encoding: "utf8",
          maxBuffer: 64 * 1024 * 1024,
          stdio: ["ignore", "pipe", "ignore"],
        });
      } catch {
        return null;
      }
    };
  const plugins = repositoryPlugins(cwd);
  const readHead = readAt(head);
  const touched = plugins.filter((plugin) =>
    paths.includes(`${plugin.root}/CHANGELOG.md`),
  );
  errors.push(
    ...checkVersionPr(
      plugins,
      paths,
      { readBase: readAt(base), readCurrent: readHead },
      fragmentOrder(base, fragmentsAt(cwd, base), cwd),
      entryDate(touched, readHead),
    ),
  );
  return errors;
}

/** base 뒤에 main 이 이 PR 과 겹쳐 바뀌었는지. rebuild 는 봇이 곧 PR 을 다시 만든다는 뜻이다. */
export function staleness(
  cwd: string,
  branch: string,
  base: string,
  main: string,
  paths: readonly string[],
): "fresh" | "rebuild" | "drift" {
  const prefix = branch === VERSION_BRANCH ? CHANGES_PREFIX : CHANGES_DIR;
  const list = (rev: string) =>
    git(["ls-tree", "-r", "-z", rev, "--", prefix], cwd);
  if (list(base) !== list(main)) return "rebuild";
  if (paths.length === 0) return "fresh";
  return git(["diff", "--name-only", base, main, "--", ...paths], cwd) === ""
    ? "fresh"
    : "drift";
}

/** 같은 PR 에 댓글을 하나만 두고 고쳐 쓴다. */
function comment(gh: Gh, run: CiRun, number: number, text: string): void {
  const issues = `repos/${run.repository}/issues`;
  const id = gh([
    "api",
    "--paginate",
    `${issues}/${number}/comments`,
    "--jq",
    `.[] | select(.user.login == "${run.bot}" and (.body | startswith("${MARKER}"))) | .id`,
  ])
    .trim()
    .split("\n")[0];
  const target = id
    ? ["-X", "PATCH", `${issues}/comments/${id}`]
    : ["-X", "POST", `${issues}/${number}/comments`];
  gh(["api", ...target, "-f", `body=${MARKER}\n${text}`, "--silent"]);
}

/** cwd 는 main 을 받은 저장소이고 origin/main 과 CI 를 통과한 커밋이 있어야 한다. */
export function automerge(cwd: string, run: CiRun, gh: Gh): Outcome {
  const skip = (reason: string): Outcome => ({
    action: "skipped",
    reasons: [reason],
  });
  const owner = run.repository.split("/")[0];
  const pulls = JSON.parse(
    gh([
      "api",
      `repos/${run.repository}/pulls?state=open&base=main&head=${owner}:${run.branch}`,
    ]),
  ) as Pull[];
  const pull = pulls.find(
    (item) =>
      item.user?.login === run.bot &&
      item.head.repo?.full_name === run.repository,
  );
  if (!pull) return skip("봇이 연 버전 PR 이 없다.");
  if (pull.head.sha !== run.headSha)
    return skip("CI 를 통과한 커밋이 지금 head 가 아니다.");
  if (pull.draft) return skip("Draft 라 머지하지 않는다.");

  const refuse = (reasons: string[]): Outcome => {
    // 같은 커밋의 다른 실행이 먼저 머지했으면 틀린 댓글을 남기지 않는다.
    const state = gh([
      "api",
      `repos/${run.repository}/pulls/${pull.number}`,
      "--jq",
      ".state",
    ]).trim();
    if (state === "closed") return skip("그사이 PR 이 닫혔거나 머지됐다.");
    comment(
      gh,
      run,
      pull.number,
      [
        "자동으로 머지하지 않았다. 사람이 확인한다.",
        "",
        ...reasons.map((reason) => `- ${reason}`),
        "",
        "버전 workflow 를 수동 실행하면 봇이 최신 main 에서 PR 을 다시 만든다. 사람이 더한 커밋은 사라진다.",
      ].join("\n"),
    );
    return { action: "refused", reasons };
  };

  const main = git(["rev-parse", "origin/main"], cwd).trim();
  const base = git(["merge-base", main, run.headSha], cwd).trim();
  const reasons: string[] = [];
  if (run.actor !== run.bot)
    reasons.push(
      "봇이 아닌 계정이 CI 를 시작했다. 이 브랜치에 push 했거나 PR 상태를 바꿨다.",
    );
  const commits = git(["rev-list", `${base}..${run.headSha}`], cwd)
    .split("\n")
    .filter(Boolean);
  if (commits.length !== 1)
    reasons.push(`봇의 커밋 하나만 있어야 하는데 ${commits.length}개다.`);
  for (const sha of commits.slice(0, 20)) {
    const logins = JSON.parse(
      gh([
        "api",
        `repos/${run.repository}/commits/${sha}`,
        "--jq",
        "[.author.login, .committer.login]",
      ]),
    ) as (string | null)[];
    if (logins.some((login) => login !== run.bot))
      reasons.push(`봇이 만들지 않은 커밋이 있다: ${sha.slice(0, 10)}`);
  }
  if (reasons.length > 0) return refuse(reasons);

  const { paths } = changedFiles(cwd, base, run.headSha);
  const state = staleness(cwd, run.branch, base, main, paths);
  if (state === "rebuild")
    return skip(
      "main 의 조각이 바뀌었다. 버전 workflow 가 PR 을 다시 만들면 그 CI 뒤에 본다.",
    );
  let errors: string[];
  try {
    errors = changeErrors(cwd, run.branch, base, run.headSha, run.bot);
  } catch (error) {
    errors = [error instanceof Error ? error.message : String(error)];
  }
  if (errors.length > 0) return refuse(errors);
  if (state === "drift")
    return refuse([
      "PR 이 고친 파일이 그 뒤 main 에서도 바뀌었다. 최신 main 에서 다시 만들어야 한다.",
    ]);

  // --match-head-commit: 확인한 뒤 새 커밋이 올라왔으면 머지하지 않는다.
  try {
    gh([
      "pr",
      "merge",
      String(pull.number),
      "--repo",
      run.repository,
      "--merge",
      "--match-head-commit",
      run.headSha,
    ]);
  } catch {
    return refuse([
      "조건은 맞지만 GitHub 이 머지를 거절했다. 까닭은 이 workflow 의 실행 기록에 있다.",
    ]);
  }
  return { action: "merged", reasons: [] };
}

function required(name: string): string {
  const value = process.env[name];
  if (!value) throw new Error(`${name} 이 필요하다`);
  return value;
}

function main(): void {
  const cwd = process.cwd();
  const run: CiRun = {
    repository: required("GITHUB_REPOSITORY"),
    branch: required("CI_BRANCH"),
    headSha: required("CI_HEAD_SHA"),
    actor: required("CI_ACTOR"),
    bot: `${required("APP_SLUG")}[bot]`,
  };
  if (!/^[0-9a-f]{40}$/.test(run.headSha))
    throw new Error("CI_HEAD_SHA 가 커밋이 아니다");
  // 공개 저장소라 인증 없이 받는다. 봇이 브랜치를 이미 다시 만들었어도 커밋 자체를 받는다.
  git(["fetch", "-q", "origin", "main", run.headSha], cwd);
  const outcome = automerge(cwd, run, (args) =>
    execFileSync("gh", args, {
      encoding: "utf8",
      maxBuffer: 64 * 1024 * 1024,
      stdio: ["ignore", "pipe", "inherit"],
    }),
  );
  const label = {
    merged: "머지했다",
    refused: "거절했다",
    skipped: "넘어갔다",
  };
  console.log([label[outcome.action], ...outcome.reasons].join("\n"));
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  try {
    main();
  } catch (error) {
    console.error(error instanceof Error ? error.message : String(error));
    process.exitCode = 1;
  }
}
