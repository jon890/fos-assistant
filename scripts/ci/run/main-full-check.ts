#!/usr/bin/env node
// main push 의 CI 가 끝났을 때 전체 검사를 시작할지 정해 GITHUB_OUTPUT 에 start 로 낸다.
//
//   node scripts/ci/run/main-full-check.ts   GITHUB_REPOSITORY, GITHUB_SHA, GH_TOKEN 을 읽는다
//
// main-full-check.yml 이 부른다. 까닭은 docs/adr/ADR-20261202-ci-job-selection.md 가 갖는다. 의존 설치 없이 돌아 Node 내장 모듈만 쓴다.
import { appendFileSync, realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { githubApi } from "../browser/browser-ci.mjs";

export type FullRun = {
  head_sha: string;
  status: string;
  conclusion: string | null;
  created_at: string;
  run_started_at?: string;
};

/** 앞 전체 검사가 시작된 뒤 이만큼 지나야 다시 시작한다. */
export const INTERVAL_MS = 60 * 60_000;

/** main 에서 전체 검사를 도는 실행의 목록. 정기 실행과 수동 실행이 모든 검사를 돈다. */
export const fullRunsPath = (
  repository: string,
  event: "schedule" | "workflow_dispatch",
) =>
  `repos/${repository}/actions/workflows/ci.yml/runs?event=${event}&branch=main&per_page=20`;

const startedAt = (run: FullRun) =>
  Date.parse(run.run_started_at ?? run.created_at);

/** 도는 전체 검사가 없고, 마지막 시작에서 한 시간이 넘었고, main 의 지금 커밋을 아직 돌린 적이 없으면 시작한다. */
export function decide(
  runs: readonly FullRun[],
  head: string,
  now: number,
): { start: boolean; reason: string } {
  if (runs.some(({ status }) => status !== "completed"))
    return { start: false, reason: "돌거나 기다리는 전체 검사가 있다" };
  // 실패했거나 취소된 실행도 돌린 것으로 본다. 같은 커밋을 되풀이하지 않고, 실패는 이슈가 알린다.
  if (runs.some(({ head_sha }) => head_sha === head))
    return { start: false, reason: "이 커밋은 전체 검사를 이미 돌렸다" };
  // 이미 통과한 커밋을 건너뛴 실행도 성공으로 끝난다. 같은 커밋으로 먼저 성공한 실행이 있으면 전체를 돌린 것으로 세지 않는다.
  const ran = runs.filter(
    (run) =>
      !runs.some(
        (earlier) =>
          earlier.conclusion === "success" &&
          earlier.head_sha === run.head_sha &&
          startedAt(earlier) < startedAt(run),
      ),
  );
  const last = Math.max(...ran.map(startedAt));
  if (now - last <= INTERVAL_MS)
    return {
      start: false,
      reason: "마지막 전체 검사가 시작된 지 한 시간이 넘지 않았다",
    };
  return { start: true, reason: "main 의 전체 검사를 시작한다" };
}

async function main(): Promise<void> {
  const repository = process.env.GITHUB_REPOSITORY ?? "";
  const head = process.env.GITHUB_SHA ?? "";
  if (!repository || !head)
    throw new Error("GITHUB_REPOSITORY, GITHUB_SHA 가 있어야 한다");
  const api = githubApi(process.env.GH_TOKEN);
  const list = async (event: "schedule" | "workflow_dispatch") =>
    (
      (await api("GET", fullRunsPath(repository, event))) as {
        workflow_runs: FullRun[];
      }
    ).workflow_runs;
  const { start, reason } = decide(
    [...(await list("schedule")), ...(await list("workflow_dispatch"))],
    head,
    Date.now(),
  );
  console.log(reason);
  if (process.env.GITHUB_OUTPUT)
    appendFileSync(process.env.GITHUB_OUTPUT, `start=${start}\n`);
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
