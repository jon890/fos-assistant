#!/usr/bin/env node
// main push 의 CI 가 새로 들어온 변경을 찾을 비교 기준을 표준 출력에 한 줄로 낸다.
//
//   node scripts/ci/select/push-base.ts <직전 push 커밋>   GITHUB_REPOSITORY, GITHUB_SHA, GH_TOKEN 을 읽는다
//
// 머지가 몰리면 중간 커밋의 CI 는 취소된다. 직전 push 와 비교하면 그 커밋이 더한 파일은 한 번도 검사받지 않으므로
// CI 가 마지막으로 통과한 main 커밋을 기준으로 삼는다. 찾지 못하면 직전 push 커밋을 쓴다.
import { spawnSync } from "node:child_process";
import { realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { githubApi } from "../browser/browser-ci.mjs";

export type GreenRun = { id: number; head_sha: string };

export const greenRunsPath = (repository: string) =>
  `repos/${repository}/actions/workflows/ci.yml/runs?event=push&branch=main&status=success&per_page=50`;

/** 지금 커밋의 조상 가운데 CI 가 가장 나중에 통과한 커밋. 옛 커밋을 다시 돌릴 때 뒤 커밋을 고르지 않는다. */
export function lastGreen(
  runs: readonly GreenRun[],
  head: string,
  isAncestor: (sha: string) => boolean,
): string | undefined {
  return [...runs]
    .sort((left, right) => right.id - left.id)
    .find(({ head_sha }) => head_sha !== head && isAncestor(head_sha))
    ?.head_sha;
}

async function main(): Promise<void> {
  const before = process.argv[2] ?? "";
  const head = process.env.GITHUB_SHA ?? "";
  const repository = process.env.GITHUB_REPOSITORY ?? "";
  if (!before || !head || !repository)
    throw new Error(
      "직전 커밋 인자와 GITHUB_SHA, GITHUB_REPOSITORY 가 있어야 한다",
    );
  let base: string | undefined;
  try {
    const { workflow_runs: runs = [] } = (await githubApi(process.env.GH_TOKEN)(
      "GET",
      greenRunsPath(repository),
    )) as { workflow_runs?: GreenRun[] };
    base = lastGreen(
      runs,
      head,
      (sha) =>
        /^[0-9a-f]{40}$/.test(sha) &&
        spawnSync("git", ["merge-base", "--is-ancestor", sha, head]).status ===
          0,
    );
  } catch (error) {
    // 표준 출력은 기준 커밋만 낸다.
    console.error(error instanceof Error ? error.message : String(error));
  }
  if (!base)
    console.error("통과한 main 커밋을 찾지 못해 직전 push 와 비교한다");
  console.log(base ?? before);
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
