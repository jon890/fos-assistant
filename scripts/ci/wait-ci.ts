#!/usr/bin/env node
// 같은 commit 의 CI workflow(ci.yml) main push 실행이 끝나기를 기다리고, 그 결과를 이 job 의 결과로 낸다.
//
//   node scripts/ci/wait-ci.ts   GITHUB_REPOSITORY, GITHUB_SHA, GH_TOKEN 을 읽는다. WAIT_CI_MINUTES 로 한도를 바꾼다
//
// 이미지 게시 workflow 가 게시 전에 부른다. 예전에는 ci.yml 을 workflow_call 로 한 번 더 돌려 main push 마다
// 같은 검사가 두 번 돌았다. 운영 배포가 ci.yml 의 push 실행을 읽으므로 그 실행을 하나뿐인 검사로 두고 여기서 기다린다.
// 근거는 docs/adr/ADR-20261201-publish-images.md 가 갖는다. 의존 설치 없이 돌아 Node 내장 모듈만 쓴다.
import { realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { githubApi } from "./browser-ci.mjs";

export type Run = {
  id: number;
  status: string;
  conclusion: string | null;
  html_url: string;
  run_attempt?: number;
};
export type Outcome =
  | { done: false; reason: string }
  | { done: true; pass: boolean; reason: string };

export const WORKFLOW = "ci.yml";

export function runsPath(repository: string, sha: string): string {
  return `repos/${repository}/actions/workflows/${WORKFLOW}/runs?head_sha=${sha}&event=push&branch=main&per_page=10`;
}

/** 가장 최근 실행으로 판정한다. 실행이 아직 없거나 도는 중이면 더 기다린다. */
export function decide(runs: Run[]): Outcome {
  const run = [...runs].sort((a, b) => b.id - a.id)[0];
  if (!run)
    return { done: false, reason: "같은 commit 의 CI push 실행이 아직 없다" };
  if (run.status !== "completed")
    return {
      done: false,
      reason: `CI 실행이 ${run.status} 이다: ${run.html_url}`,
    };
  if (run.conclusion === "success")
    return {
      done: true,
      pass: true,
      reason: `CI 가 통과했다: ${run.html_url}`,
    };
  return {
    done: true,
    pass: false,
    reason: `CI 가 ${run.conclusion ?? "결과 없음"} 으로 끝나 게시하지 않는다: ${run.html_url}`,
  };
}

export async function wait(
  read: () => Promise<Run[]>,
  {
    deadlineMs,
    intervalMs,
    now = Date.now,
    sleep = (ms: number) => new Promise((done) => setTimeout(done, ms)),
    log = console.log,
  }: {
    deadlineMs: number;
    intervalMs: number;
    now?: () => number;
    sleep?: (ms: number) => Promise<unknown>;
    log?: (line: string) => void;
  },
): Promise<{ pass: boolean; reason: string }> {
  const end = now() + deadlineMs;
  let last = "";
  for (;;) {
    const outcome = decide(await read());
    if (outcome.done) return outcome;
    if (outcome.reason !== last) log(outcome.reason);
    last = outcome.reason;
    if (now() + intervalMs > end)
      return {
        pass: false,
        reason: `${Math.round(deadlineMs / 60000)}분 안에 CI 가 끝나지 않았다. 마지막 상태: ${outcome.reason}`,
      };
    await sleep(intervalMs);
  }
}

async function main(): Promise<void> {
  const repository = process.env.GITHUB_REPOSITORY ?? "";
  const sha = process.env.GITHUB_SHA ?? "";
  if (!repository || !sha)
    throw new Error("GITHUB_REPOSITORY 와 GITHUB_SHA 가 있어야 한다");
  const api = githubApi(process.env.GH_TOKEN);
  const minutes = Number(process.env.WAIT_CI_MINUTES ?? "50");
  const result = await wait(
    async () =>
      (
        (await api("GET", runsPath(repository, sha))) as {
          workflow_runs?: Run[];
        }
      ).workflow_runs ?? [],
    { deadlineMs: minutes * 60_000, intervalMs: 20_000 },
  );
  if (result.pass) console.log(result.reason);
  else {
    console.log(`::error::${result.reason}`);
    process.exitCode = 1;
  }
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
