#!/usr/bin/env node
// 필수 검사 이름마다 변경 판정과 검사 결과로 통과를 정하고, 그 이름의 check run 을 commit 에 남긴다.
//
//   node scripts/ci/ci-required.ts               NEEDS(toJSON(needs)), HEAD_SHA, GH_TOKEN 과 GitHub Actions 기본 환경값을 읽는다
//   node scripts/ci/ci-required.ts --only <이름>  그 이름만 판정하고 check run 을 만들지 않는다(Dependabot 실행용)
//
// 예전에는 필수 검사 이름마다 판정 job 을 하나씩 두었다(6개). job 마다 runner 를 기다리고 checkout 을 해
// 마지막 검사 뒤 중앙값 1.3분, 최대 12분을 더 썼다. 지금은 required job 하나가 모두 판정한다.
// 브랜치 보호는 이름과 앱(GitHub Actions)만 보므로 GITHUB_TOKEN 으로 만든 check run 도 job 과 같이 쓰인다.
// 규칙과 까닭은 docs/adr/ADR-20261012-ci-path-filter.md 가 갖는다. CI 에서 의존 설치 없이 돌아 Node 내장 모듈만 쓴다.
import { appendFileSync, realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { checkShards, githubApi, latestJobs, runJobsPath } from "./browser-ci.mjs";
import { gate } from "./ci-paths.mjs";

type Need = { result?: string; outputs?: Record<string, string> };
export type Needs = Record<string, Need>;
type Api = (method: string, path: string, body?: unknown) => Promise<any>;
export type Verdict = { name: string; pass: boolean; reason: string };

type Required = {
  name: string;
  // needs.changes.outputs 의 판정 값 이름
  flag: string;
  // 결과를 합칠 검사 job. 앞에서부터 success 가 아닌 첫 결과를 쓰고, 모두 success 면 success 다.
  works: string[];
  // works 의 job 결과 대신 쓰는 값. web 은 quality job 안의 웹 단계 결과로 판정한다.
  result?: (needs: Needs) => string | undefined;
  // job 자체가 성공해야 하는 앞 job. web 은 단계를 품은 quality job 이 성공해야 한다.
  requires?: string;
  // 판정 값이 true 일 때 폭별 shard 결과까지 본다.
  shards?: string;
};

export const SHARDS = 5;

export const REQUIRED: Required[] = [
  { name: "backend", flag: "backend", works: ["backend-tests"] },
  { name: "web", flag: "web", works: ["quality"], requires: "quality", result: (needs) => needs.quality?.outputs?.["web-result"] },
  { name: "e2e", flag: "e2e", works: ["e2e-tests"] },
  { name: "hermes", flag: "hermes", works: ["hermes-connectors", "hermes-python"] },
  { name: "browser-mobile", flag: "browser", works: ["browser-backend", "browser"], shards: "mobile" },
  { name: "browser-desktop", flag: "browser", works: ["browser-backend", "browser"], shards: "desktop" },
];

/** works 의 결과를 하나로 합친다. 모두 success 여야 success 다. */
export function combined(needs: Needs, works: string[]): string | undefined {
  const results = works.map((work) => needs[work]?.result);
  // 결과가 없는 job(undefined)도 success 가 아니다. find 는 undefined 를 찾아도 「없음」 과 구분하지 못해 index 로 고른다.
  const index = results.findIndex((result) => result !== "success");
  return index === -1 ? "success" : results[index];
}

/** shard 조회 없이 필수 검사 이름마다 통과를 정한다. shard 를 봐야 하는 이름은 shardCheck 가 마저 본다. */
export function judge(needs: Needs): Verdict[] {
  const changes = needs.changes?.result;
  return REQUIRED.map((required) => {
    if (required.requires && needs[required.requires]?.result !== "success") {
      return { name: required.name, pass: false, reason: `${required.requires} job 이 성공하지 않았다: ${needs[required.requires]?.result || "없음"}` };
    }
    const run = needs.changes?.outputs?.[required.flag];
    const result = required.result ? required.result(needs) : combined(needs, required.works);
    return { name: required.name, ...gate({ changes, run, result }) };
  });
}

/** 판정을 통과한 브라우저 이름의 폭별 shard 가 모두 한 번씩 성공했는지 본다. 실패한 shard 가 취소로 숨지 않게 한다. */
export function withShards(verdicts: Verdict[], needs: Needs, jobs: unknown[]): Verdict[] {
  return verdicts.map((verdict) => {
    const required = REQUIRED.find((entry) => entry.name === verdict.name);
    if (!verdict.pass || !required?.shards || needs.changes?.outputs?.[required.flag] !== "true") return verdict;
    try {
      checkShards(jobs, required.shards, SHARDS);
      return { ...verdict, reason: `${verdict.reason}. 모든 shard 성공` };
    } catch (error) {
      return { ...verdict, pass: false, reason: (error as Error).message };
    }
  });
}

/**
 * 이름마다 check run 을 남긴다. 같은 commit 에 이미 있으면 고친다.
 * 실패한 job 만 다시 돌리면 같은 이름이 둘 생겨, 머지 판정(merge-ready.mjs)이 앞의 실패를 계속 보기 때문이다.
 */
export async function publish(api: Api, repository: string, sha: string, verdicts: Verdict[], detailsUrl: string): Promise<void> {
  for (const verdict of verdicts) {
    const body = {
      name: verdict.name,
      status: "completed",
      conclusion: verdict.pass ? "success" : "failure",
      details_url: detailsUrl,
      output: { title: verdict.pass ? "통과" : "실패", summary: verdict.reason },
    };
    const found = await api("GET", `repos/${repository}/commits/${sha}/check-runs?check_name=${encodeURIComponent(verdict.name)}&per_page=100`);
    const existing = (found.check_runs ?? []).find((run: any) => run.app?.slug === "github-actions");
    if (existing) await api("PATCH", `repos/${repository}/check-runs/${existing.id}`, body);
    else await api("POST", `repos/${repository}/check-runs`, { ...body, head_sha: sha });
  }
}

/**
 * --only <이름> 이면 그 이름 하나만 판정하고 check run 을 만들지 않는다. 종료 코드가 판정이다.
 * Dependabot 이 연 실행은 GITHUB_TOKEN 이 읽기 전용이라 check run 을 만들 수 없어, 이름마다 job 을 두고 이 모드로 돌린다.
 */
export function onlyArgument(args: string[]): string | undefined {
  const index = args.indexOf("--only");
  if (index === -1) return undefined;
  const name = args[index + 1];
  if (!REQUIRED.some((required) => required.name === name)) throw new Error(`필수 검사 이름이 아니다: ${name ?? "없음"}`);
  return name;
}

async function main(args: string[]): Promise<void> {
  const needs = JSON.parse(process.env.NEEDS ?? "{}") as Needs;
  const only = onlyArgument(args);
  const repository = process.env.GITHUB_REPOSITORY ?? "";
  const sha = process.env.HEAD_SHA ?? "";
  if (!only && (!repository || !sha)) throw new Error("GITHUB_REPOSITORY 와 HEAD_SHA 가 있어야 한다");
  const api = githubApi(process.env.GH_TOKEN) as Api;
  let verdicts = judge(needs).filter((verdict) => !only || verdict.name === only);
  const shardNames = new Set(REQUIRED.filter((required) => required.shards && needs.changes?.outputs?.[required.flag] === "true").map((required) => required.name));
  if (verdicts.some((verdict) => shardNames.has(verdict.name))) {
    // 실패한 job 만 재실행하면 앞 attempt 에서 성공한 shard 는 다시 돌지 않는다. latestJobs 가 이름마다 마지막 attempt 만 남긴다.
    const jobs = latestJobs(await api("GET", runJobsPath(repository, process.env.GITHUB_RUN_ID)));
    verdicts = withShards(verdicts, needs, jobs);
  }
  if (!only) {
    const detailsUrl = `${process.env.GITHUB_SERVER_URL}/${repository}/actions/runs/${process.env.GITHUB_RUN_ID}`;
    await publish(api, repository, sha, verdicts, detailsUrl);
  }
  const table = ["| 필수 검사 | 결과 | 까닭 |", "| --- | --- | --- |",
    ...verdicts.map((verdict) => `| ${verdict.name} | ${verdict.pass ? "통과" : "실패"} | ${verdict.reason} |`)];
  if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${table.join("\n")}\n`);
  for (const verdict of verdicts) console.log(`${verdict.pass ? "통과" : "실패"} ${verdict.name}: ${verdict.reason}`);
  if (verdicts.some((verdict) => !verdict.pass)) process.exitCode = 1;
}

if (process.argv[1] && import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href) await main(process.argv.slice(2));
