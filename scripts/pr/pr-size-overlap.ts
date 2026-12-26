// 이 PR 이 다른 열린 PR 의 커밋을 담고 있는지 본다. 담았으면 pr-size.mjs 가 그것을 뺀 크기로 등급을 정한다.
// 열린 PR 목록만 GitHub API 로 읽고(100개마다 한 번), 나머지는 커밋을 한 번에 받아 git 으로 비교한다.
import { execFileSync } from "node:child_process";
import { git } from "./review-range.ts";

export type OpenPull = {
  number: number;
  sha: string;
  ref: string;
  /** 포크가 아니라 이 저장소의 브랜치인지 */
  local: boolean;
};
export type Overlap =
  | { status: "none" }
  | { status: "found"; pulls: number[]; from: string }
  | { status: "unknown"; reason: string }
  // 네트워크를 쓰지 않기로 했거나, 볼 이력이 없는데 등급이 이미 보통이다.
  | { status: "skipped" };

const PAGE = 100;
const MAX_PAGES = 3;

/** gh 가 저장소의 remote 로 어느 저장소인지 정한다. */
export function openPulls(cwd = "."): OpenPull[] {
  const pulls: OpenPull[] = [];
  for (let page = 1; page <= MAX_PAGES; page++) {
    const found = JSON.parse(
      execFileSync(
        "gh",
        [
          "api",
          `repos/{owner}/{repo}/pulls?state=open&per_page=${PAGE}&page=${page}`,
          "--jq",
          "[.[] | {number, sha: .head.sha, ref: .head.ref, local: (.head.repo.full_name == .base.repo.full_name)}]",
        ],
        {
          cwd,
          encoding: "utf8",
          timeout: 15_000,
          stdio: ["ignore", "pipe", "ignore"],
        },
      ),
    ) as OpenPull[];
    pulls.push(...found);
    if (found.length < PAGE) return pulls;
  }
  throw new Error("열린 PR 이 너무 많다");
}

export function isShallow(cwd = "."): boolean {
  return git(cwd, ["rev-parse", "--is-shallow-repository"]).trim() === "true";
}

function has(cwd: string, sha: string): boolean {
  try {
    git(cwd, ["cat-file", "-e", `${sha}^{commit}`]);
    return true;
  } catch {
    return false;
  }
}

/** 비교할 커밋을 한 번에 받는다. deepen 이면 얕게 받은 이력도 채우되 파일 내용은 필요할 때만 받는다. */
function fetchCommits(cwd: string, shas: string[], deepen: boolean): void {
  if (shas.length === 0) return;
  execFileSync(
    "git",
    [
      "fetch",
      "--quiet",
      "--no-tags",
      "--no-write-fetch-head",
      ...(deepen ? ["--unshallow", "--filter=blob:none"] : []),
      "origin",
      ...shas,
    ],
    {
      cwd,
      timeout: 60_000,
      stdio: "ignore",
      env: { ...process.env, GIT_TERMINAL_PROMPT: "0" },
    },
  );
}

const revision = (cwd: string, name: string) =>
  git(cwd, ["rev-parse", name]).trim();

/** commit 이 이미 of 에 들어 있는지 */
const included = (cwd: string, commit: string, of: string) =>
  git(cwd, ["rev-list", "--max-count=1", commit, `^${of}`]).trim() === "";

function firstParents(cwd: string, base: string, head: string): Set<string> {
  return new Set(
    git(cwd, ["rev-list", "--first-parent", `${base}..${head}`]).split("\n"),
  );
}

/** CI 는 PR 을 기준 브랜치에 합친 커밋을 받는다. 그때 PR 의 끝은 둘째 부모다. */
function tipOf(cwd: string, base: string, head: string, own?: OpenPull) {
  const [commit, first, second] = git(cwd, [
    "rev-list",
    "--parents",
    "--max-count=1",
    head,
  ])
    .trim()
    .split(" ");
  const onBase = first === revision(cwd, base);
  return own && own.sha !== commit && second && onBase ? second : commit;
}

/**
 * 두 PR 이 함께 가진 커밋 가운데 상대 PR 의 것. 우리 위에 쌓은 PR 의 커밋은 고르지 않는다.
 * 상대가 그 뒤로 커밋을 더했으면 첫째 부모로 이어진 쪽을 주인으로 본다. 한쪽에서 갈라져 둘 다 이어졌으면 먼저 연 PR 이 주인이다.
 */
function takenFrom(
  cwd: string,
  base: string,
  tip: string,
  pull: OpenPull,
  own: number,
): string[] {
  if (pull.sha === tip) return [];
  return git(cwd, ["merge-base", "--all", tip, pull.sha])
    .trim()
    .split("\n")
    .filter((commit) => {
      if (commit === tip || included(cwd, commit, base)) return false;
      if (commit === pull.sha) return true;
      if (!firstParents(cwd, base, pull.sha).has(commit)) return false;
      return !firstParents(cwd, base, tip).has(commit) || pull.number < own;
    });
}

type Taken = { number: number; commit: string; whole: boolean };

/**
 * 같은 PR 위에 우리와 나란히 쌓은 PR 을 뺀다. 함께 가진 커밋은 아래 PR 의 것인데 그 PR 에서도 나온다.
 * 끝까지 담은 PR 은 남긴다. 일부만 겹친 PR 은 그 커밋을 먼저 연 PR 이 이미 설명하거나, 그 커밋이 다른 PR 의 끝이면 뺀다.
 */
function withoutSiblings(cwd: string, taken: Taken[]): Taken[] {
  return taken.filter(
    (entry) =>
      entry.whole ||
      !taken.some((other) => {
        if (other.number === entry.number) return false;
        if (other.whole && other.commit === entry.commit) return true;
        return (
          other.number < entry.number &&
          included(cwd, entry.commit, other.commit)
        );
      }),
  );
}

/** 기준 커밋에 다른 PR 의 커밋을 합친 커밋. 저장소에 가리키는 이름을 남기지 않는다. */
function mergeAll(cwd: string, ancestor: string, commits: string[]): string {
  return commits.reduce((from, commit) => {
    // 충돌이 나면 1 로 끝나지만 충돌 표시가 든 tree 를 그대로 낸다. 크기를 어림하는 데는 충분하다.
    const tree = git(
      cwd,
      ["merge-tree", "--write-tree", "--no-messages", from, commit],
      [0, 1],
    )
      .split("\n")[0]
      .trim();
    return git(cwd, [
      "-c",
      "user.name=pr-size",
      "-c",
      "user.email=pr-size@example.invalid",
      "commit-tree",
      tree,
      "-p",
      from,
      "-p",
      commit,
      "-m",
      "pr-size",
    ]).trim();
  }, ancestor);
}

/** 확인하지 못하면 던지지 않고 까닭을 돌려준다. 크기 재기는 전체 크기로 계속한다. */
export function findOverlap(
  base: string,
  head: string,
  {
    cwd = ".",
    number = Number(process.env.PR_NUMBER) || undefined,
    deepen = false,
    list = openPulls,
  }: {
    cwd?: string;
    number?: number;
    deepen?: boolean;
    list?: (cwd: string) => OpenPull[];
  } = {},
): Overlap {
  let step = "열린 PR 목록을 읽지 못함";
  try {
    const pulls = list(cwd);
    const branch = git(cwd, ["branch", "--show-current"]).trim();
    const own = pulls.find((pull) =>
      number ? pull.number === number : pull.local && pull.ref === branch,
    );
    const others = pulls.filter((pull) => pull !== own);
    step = "열린 PR 의 커밋을 받지 못함";
    const shas = [...new Set(others.map(({ sha }) => sha))];
    if (deepen) fetchCommits(cwd, [revision(cwd, head), ...shas], true);
    else
      fetchCommits(
        cwd,
        shas.filter((sha) => !has(cwd, sha)),
        false,
      );
    step = "열린 PR 과 커밋 이력을 비교하지 못함";
    const tip = number ? tipOf(cwd, base, head, own) : revision(cwd, head);
    const taken = withoutSiblings(
      cwd,
      others.flatMap((pull) =>
        takenFrom(cwd, base, tip, pull, own?.number ?? Infinity).map(
          (commit) => ({
            number: pull.number,
            commit,
            whole: commit === pull.sha,
          }),
        ),
      ),
    );
    if (taken.length === 0) return { status: "none" };
    const commits = git(cwd, [
      "merge-base",
      "--independent",
      ...new Set(taken.map(({ commit }) => commit)),
    ])
      .trim()
      .split("\n");
    return {
      status: "found",
      pulls: [...new Set(taken.map((entry) => entry.number))].toSorted(
        (a, b) => a - b,
      ),
      from: mergeAll(cwd, git(cwd, ["merge-base", base, head]).trim(), commits),
    };
  } catch {
    return { status: "unknown", reason: step };
  }
}
