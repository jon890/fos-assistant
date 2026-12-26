// 이 PR 이 커밋을 담고 있는 다른 열린 PR 을 찾는다. 그 PR 을 먼저 머지하라고 알리기만 하고 크기에서 빼지 않는다.
import { execFileSync, spawnSync } from "node:child_process";
import { git } from "./review-range.ts";

export type OpenPull = {
  number: number;
  sha: string;
  ref: string;
  /** 포크가 아니라 이 저장소의 브랜치인지 */
  local: boolean;
};

/** gh 가 저장소의 remote 로 어느 저장소인지 정한다. */
export function openPulls(cwd = "."): OpenPull[] {
  const lines = execFileSync(
    "gh",
    [
      "api",
      "--paginate",
      "repos/{owner}/{repo}/pulls?state=open&per_page=100",
      "--jq",
      ".[] | {number, sha: .head.sha, ref: .head.ref, local: (.head.repo.full_name == .base.repo.full_name)}",
    ],
    {
      cwd,
      encoding: "utf8",
      timeout: 15_000,
      stdio: ["ignore", "pipe", "ignore"],
    },
  );
  return lines
    .split("\n")
    .filter(Boolean)
    .map((line) => JSON.parse(line) as OpenPull);
}

/** 비교할 커밋을 한 번에 받는다. 얕게 받은 저장소면 이력도 채우되 파일 내용은 필요할 때만 받는다. */
function fetchCommits(cwd: string, shas: string[], shallow: boolean): void {
  if (shas.length === 0) return;
  execFileSync(
    "git",
    [
      "fetch",
      "--quiet",
      "--no-tags",
      "--no-write-fetch-head",
      ...(shallow ? ["--unshallow", "--filter=blob:none"] : []),
      "origin",
      ...shas,
    ],
    {
      cwd,
      // CI 단계의 제한 1분보다 짧게 끝나야 찾지 못해도 등급과 라벨이 남는다.
      timeout: 30_000,
      stdio: "ignore",
      env: { ...process.env, GIT_TERMINAL_PROMPT: "0" },
    },
  );
}

/**
 * 먼저 머지할 PR 의 번호. 끝까지 담은 PR 과, 함께 가진 커밋을 우리보다 먼저 연 PR 이다.
 * 여러 PR 이 같은 커밋을 가졌으면 가장 먼저 연 PR 의 것으로 본다.
 * 찾지 못해도 던지지 않는다. 안내 한 줄이 빠질 뿐 등급은 그대로다.
 */
export function firstToMerge(
  base: string,
  head: string,
  {
    cwd = ".",
    number = Number(process.env.PR_NUMBER) || undefined,
    list = openPulls,
    big = true,
  }: {
    cwd?: string;
    number?: number;
    list?: (cwd: string) => OpenPull[];
    big?: boolean;
  } = {},
): number[] {
  const run = (...args: string[]) => git(cwd, args).trim();
  const included = (commit: string, of: string) =>
    run("rev-list", "--max-count=1", commit, `^${of}`) === "";
  try {
    // CI 는 커밋 두 개만 받아 온다. 큰 PR 만 이력을 더 받아 찾는다.
    const shallow = run("rev-parse", "--is-shallow-repository") === "true";
    if (shallow && !big) return [];
    const pulls = list(cwd).toSorted((a, b) => a.number - b.number);
    const branch = run("branch", "--show-current");
    const own = pulls.find((pull) =>
      number ? pull.number === number : pull.local && pull.ref === branch,
    );
    const others = pulls.filter(({ sha }) => sha !== own?.sha);
    const known = (sha: string) =>
      spawnSync("git", ["cat-file", "-e", `${sha}^{commit}`], { cwd })
        .status === 0;
    fetchCommits(
      cwd,
      shallow
        ? [run("rev-parse", head), ...others.map(({ sha }) => sha)]
        : others.map(({ sha }) => sha).filter((sha) => !known(sha)),
      shallow,
    );
    return others
      .filter((pull) =>
        run("merge-base", "--all", head, pull.sha)
          .split("\n")
          .some((commit) => {
            if (commit === own?.sha || included(commit, base)) return false;
            if (commit === pull.sha) return true;
            const owner = pulls.find(({ sha }) => included(commit, sha));
            return owner === pull && pull.number < (own?.number ?? Infinity);
          }),
      )
      .map((pull) => pull.number);
  } catch (error) {
    console.error(`먼저 머지할 PR 을 찾지 못했다: ${String(error)}`);
    return [];
  }
}
