#!/usr/bin/env node
// 필수 검사 이름 하나를 변경 판정과 검사 결과로 판정한다. 종료 코드가 판정이다.
//
//   node scripts/ci/ci-required.ts <이름>   NEEDS(toJSON(needs)) 와 GitHub Actions 기본 환경값, GH_TOKEN 을 읽는다
//
// ci.yml 의 이름별 판정 job(required-backend 등)이 자기 이름으로 부르고, 그 job 의 결과가 같은 이름의 check run 이 된다.
// 규칙과 까닭은 docs/adr/ADR-20261202-ci-job-selection.md 가 갖는다. CI 에서 의존 설치 없이 돌아 Node 내장 모듈만 쓴다.
import { appendFileSync, realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import {
  checkShards,
  githubApi,
  latestJobs,
  runJobsPath,
} from "./browser-ci.mjs";
import { gate } from "./ci-paths.mjs";

type Need = { result?: string; outputs?: Record<string, string> };
export type Needs = Record<string, Need>;
export type Verdict = { name: string; pass: boolean; reason: string };

type Required = {
  name: string;
  // needs.changes.outputs 의 판정 값 이름
  flag: string;
  // 함께 실행하거나 함께 건너뛰는 검사 job.
  works: string[];
  // works 의 job 결과 대신 쓰는 값. web 은 quality job 안의 웹 단계 결과로 판정한다.
  result?: (needs: Needs) => string | undefined;
  // job 자체가 성공해야 하는 앞 job. web 은 단계를 품은 quality job 이 성공해야 한다.
  requires?: string;
  // 판정 값이 true 일 때 폭별 shard 결과까지 본다.
  shards?: string;
};

export const SHARDS = 3;
export const BACKEND_JOBS = [
  "backend-unit-core",
  "backend-unit-connector",
  "backend-unit-chat",
  "backend-unit-rest",
  "backend-mysql-1",
  "backend-mysql-2",
  "backend-login-icon-image",
];
export const BROWSER_SHARDS = ["desktop", "mobile"].flatMap((project) =>
  Array.from(
    { length: SHARDS },
    (_, index) => `browser-${project}-shard-${index + 1}`,
  ),
);

export const REQUIRED: Required[] = [
  { name: "backend", flag: "backend", works: BACKEND_JOBS },
  {
    name: "web",
    flag: "web",
    works: ["quality"],
    requires: "quality",
    result: (needs) => needs.quality?.outputs?.["web-result"],
  },
  { name: "e2e", flag: "e2e", works: ["e2e-tests"] },
  {
    name: "hermes",
    flag: "hermes",
    works: ["hermes-connectors", "hermes-python"],
  },
  {
    name: "browser-mobile",
    flag: "browser",
    works: ["browser-backend", ...BROWSER_SHARDS],
    shards: "mobile",
  },
  {
    name: "browser-desktop",
    flag: "browser",
    works: ["browser-backend", ...BROWSER_SHARDS],
    shards: "desktop",
  },
];

/** 모두 성공했거나 모두 생략됐을 때에만 그 결과를 쓴다. */
export function combined(needs: Needs, works: string[]): string | undefined {
  const results = works.map((work) => needs[work]?.result);
  if (results.every((result) => result === "success")) return "success";
  if (results.every((result) => result === "skipped")) return "skipped";
  const index = results.findIndex(
    (result) => result !== "success" && result !== "skipped",
  );
  return index === -1 ? "mixed" : results[index];
}

/** shard 조회 없이 필수 검사 이름마다 통과를 정한다. shard 를 봐야 하는 이름은 shardCheck 가 마저 본다. */
export function judge(needs: Needs): Verdict[] {
  const changes = needs.changes?.result;
  return REQUIRED.map((required) => {
    if (required.requires && needs[required.requires]?.result !== "success") {
      return {
        name: required.name,
        pass: false,
        reason: `${required.requires} job 이 성공하지 않았다: ${needs[required.requires]?.result || "없음"}`,
      };
    }
    const run = needs.changes?.outputs?.[required.flag];
    const result = required.result
      ? required.result(needs)
      : combined(needs, required.works);
    return { name: required.name, ...gate({ changes, run, result }) };
  });
}

/** 판정을 통과한 브라우저 이름의 폭별 shard 가 모두 한 번씩 성공했는지 본다. 실패한 shard 가 취소로 숨지 않게 한다. */
export function withShards(
  verdicts: Verdict[],
  needs: Needs,
  jobs: unknown[],
): Verdict[] {
  return verdicts.map((verdict) => {
    const required = REQUIRED.find((entry) => entry.name === verdict.name);
    if (
      !verdict.pass ||
      !required?.shards ||
      needs.changes?.outputs?.[required.flag] !== "true"
    )
      return verdict;
    try {
      checkShards(jobs, required.shards, SHARDS);
      return { ...verdict, reason: `${verdict.reason}. 모든 shard 성공` };
    } catch (error) {
      return { ...verdict, pass: false, reason: (error as Error).message };
    }
  });
}

/** 인자로 받은 필수 검사 이름. REQUIRED 에 없는 이름이면 오류다. */
export function nameArgument(args: string[]): string {
  const name = args[0];
  if (!REQUIRED.some((required) => required.name === name))
    throw new Error(`필수 검사 이름이 아니다: ${name ?? "없음"}`);
  return name;
}

async function main(args: string[]): Promise<void> {
  const needs = JSON.parse(process.env.NEEDS ?? "{}") as Needs;
  const name = nameArgument(args);
  let verdicts = judge(needs).filter((verdict) => verdict.name === name);
  const required = REQUIRED.find((entry) => entry.name === name)!;
  if (
    verdicts[0].pass &&
    required.shards &&
    needs.changes?.outputs?.[required.flag] === "true"
  ) {
    // 실패한 job 만 재실행하면 앞 attempt 에서 성공한 shard 는 다시 돌지 않는다. latestJobs 가 이름마다 마지막 attempt 만 남긴다.
    const api = githubApi(process.env.GH_TOKEN);
    const jobs = latestJobs(
      await api(
        "GET",
        runJobsPath(process.env.GITHUB_REPOSITORY, process.env.GITHUB_RUN_ID),
      ),
    );
    verdicts = withShards(verdicts, needs, jobs);
  }
  const [verdict] = verdicts;
  if (process.env.GITHUB_STEP_SUMMARY)
    appendFileSync(
      process.env.GITHUB_STEP_SUMMARY,
      `${verdict.name}: ${verdict.pass ? "통과" : "실패"}. ${verdict.reason}\n`,
    );
  console.log(
    `${verdict.pass ? "통과" : "실패"} ${verdict.name}: ${verdict.reason}`,
  );
  if (!verdict.pass) process.exitCode = 1;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main(process.argv.slice(2));
