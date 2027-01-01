#!/usr/bin/env node
// 모든 검사 job 의 결과를 이름마다 판정한다. 하나라도 틀리면 종료 코드가 1 이다. Draft 실행은 판정을 요약에만 쓰고 0 으로 끝난다.
//
//   node scripts/ci/run/ci-required.ts   NEEDS(toJSON(needs)) 와 GitHub Actions 기본 환경값, GH_TOKEN 을 읽는다
//
// ci.yml 의 required job 이 부르고, 그 job 의 결과가 브랜치 보호가 읽는 check run 이 된다.
// 규칙과 까닭은 docs/adr/ADR-20261202-ci-job-selection.md 가 갖는다. CI 에서 의존 설치 없이 돌아 Node 내장 모듈만 쓴다.
import { appendFileSync, realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import {
  checkShards,
  githubApi,
  latestJobs,
  runJobsPath,
} from "../browser/browser-ci.mjs";
import { gate } from "../select/ci-paths.mjs";

type Need = { result?: string; outputs?: Record<string, string> };
export type Needs = Record<string, Need>;
export type Verdict = {
  name: string;
  pass: boolean;
  reason: string;
  reused?: true;
};
const REUSABLE = ["backend", "hermes", "browser", "e2e"];

type Required = {
  name: string;
  // needs.changes.outputs 의 판정 값 이름. 없으면 경로와 상관없이 늘 도는 검사다.
  flag?: string;
  // 함께 실행하거나 함께 건너뛰는 ci.yml 의 job. 재사용 workflow 를 부르는 job 은 안의 job 을 모은 결과를 갖는다.
  works: string[];
  // works 의 job 결과 대신 쓰는 값. web 은 quality job 안의 웹 검사 결과로 판정한다.
  result?: (needs: Needs) => string | undefined;
  // job 자체가 성공해야 하는 앞 job. web 은 웹 검사를 품은 quality job 이 성공해야 한다.
  requires?: string;
  // 판정 값이 true 일 때 폭별 shard 결과까지 본다.
  shards?: string;
};

/** 화면 폭마다 브라우저 검사를 나누는 수다. 휴대폰 폭은 `@both` 테스트만 돌아 데스크톱의 절반이 안 된다. */
export const SHARDS: Record<string, number> = { desktop: 2, mobile: 1 };

export const REQUIRED: Required[] = [
  { name: "quality", works: ["quality"] },
  { name: "backend", flag: "backend", works: ["backend"] },
  {
    name: "web",
    flag: "web",
    works: ["quality"],
    requires: "quality",
    result: (needs) => needs.quality?.outputs?.["web-result"],
  },
  { name: "browser-pure", flag: "browser-pure", works: ["browser-pure"] },
  {
    name: "browser-related",
    flag: "browser-related",
    works: ["browser-related"],
  },
  { name: "e2e", flag: "e2e", works: ["e2e"] },
  { name: "hermes", flag: "hermes", works: ["hermes"] },
  {
    name: "browser-mobile",
    flag: "browser",
    works: ["browser"],
    shards: "mobile",
  },
  {
    name: "browser-desktop",
    flag: "browser",
    works: ["browser"],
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

/** shard 조회 없이 이름마다 통과를 정한다. shard 를 봐야 하는 이름은 withShards 가 마저 본다. */
export function judge(
  needs: Needs,
  verifiedReuse: ReadonlySet<string> = new Set(),
): Verdict[] {
  const changes = needs.changes?.result;
  return REQUIRED.map((required) => {
    if (required.requires && needs[required.requires]?.result !== "success") {
      return {
        name: required.name,
        pass: false,
        reason: `${required.requires} job 이 성공하지 않았다: ${needs[required.requires]?.result || "없음"}`,
      };
    }
    const run = required.flag
      ? needs.changes?.outputs?.[required.flag]
      : "true";
    const result = required.result
      ? required.result(needs)
      : combined(needs, required.works);
    const work = required.works[0];
    // 현재 선택 값은 그대로다. 재검증된 검사 한 묶음의 실제 생략만 예외로 인정한다.
    if (
      changes === "success" &&
      run === "true" &&
      result === "skipped" &&
      required.works.length === 1 &&
      REUSABLE.includes(work) &&
      needs.changes?.outputs?.[`reuse-${work}`] === "true" &&
      needs.changes?.outputs?.["reuse-run-id"]
    ) {
      if (verifiedReuse.has(work)) {
        return {
          name: required.name,
          pass: true,
          reason: "같은 PR 의 merge 에서 성공한 작업을 다시 확인했다",
          reused: true,
        };
      }
      return {
        name: required.name,
        pass: false,
        reason: `이전 검사 결과 재사용을 재검증하지 못했다. 최신 main을 반영한 새 CI 실행이 필요하다, ${work}=skipped`,
      };
    }
    const verdict = gate({ changes, run, result });
    if (verdict.pass || changes !== "success")
      return { name: required.name, ...verdict };
    // 어느 job 때문인지 요약만 보고 알 수 있게 기대와 다른 job 을 함께 적는다.
    const expected = run === "false" ? "skipped" : "success";
    const wrong = required.works
      .filter((work) => needs[work]?.result !== expected)
      .map((work) => `${work}=${needs[work]?.result ?? "없음"}`);
    return {
      name: required.name,
      pass: false,
      reason: [verdict.reason, ...wrong].join(", "),
    };
  });
}

/** 폭별 shard 결과까지 봐야 하는 판정인지 정한다. */
function needsShards(verdict: Verdict, needs: Needs): string | undefined {
  const required = REQUIRED.find((entry) => entry.name === verdict.name);
  const ran =
    required?.flag && needs.changes?.outputs?.[required.flag] === "true";
  return verdict.pass && !verdict.reused && ran ? required?.shards : undefined;
}

/** 판정을 통과한 브라우저 이름의 폭별 shard 가 모두 한 번씩 성공했는지 본다. 실패한 shard 가 취소로 숨지 않게 한다. */
export function withShards(
  verdicts: Verdict[],
  needs: Needs,
  jobs: unknown[],
): Verdict[] {
  return verdicts.map((verdict) => {
    const project = needsShards(verdict, needs);
    if (!project) return verdict;
    try {
      checkShards(jobs, project, SHARDS[project]);
      return { ...verdict, reason: `${verdict.reason}. 모든 shard 성공` };
    } catch (error) {
      return { ...verdict, pass: false, reason: (error as Error).message };
    }
  });
}

type ShardJob = { name?: string; status?: string };

/** 끝난 shard 가 API 에 늦게 반영될 때 다시 조회하는 간격과 횟수다. 모두 8분이고 ci.yml 의 required 시간 한도보다 짧다. */
export const SHARD_WAIT_MS = 15_000;
export const SHARD_WAITS = 32;

/**
 * 폭별 shard 를 조회한다. needs 는 끝났다고 하는데 API 가 몇 분 동안 in_progress 로 돌려주는 때가 있어, 끝나지 않았다고 나온
 * shard 가 있으면 기다렸다 다시 조회한다. 끝난 shard 의 결과는 바꾸지 않고, 끝내 반영되지 않으면 마지막 조회로 판정해 실패로 둔다.
 */
export async function settledShards(
  projects: string[],
  fetchJobs: () => Promise<ShardJob[]>,
  wait: (ms: number) => Promise<void> = (ms) =>
    new Promise((done) => setTimeout(done, ms)),
): Promise<ShardJob[]> {
  const running = (jobs: ShardJob[]) =>
    jobs.some(
      (job) =>
        job.status !== "completed" &&
        projects.some((project) =>
          job.name?.startsWith(`browser-${project}-shard-`),
        ),
    );
  let jobs = await fetchJobs();
  for (let count = 0; count < SHARD_WAITS && running(jobs); count++) {
    console.log("끝난 shard 가 아직 도는 중으로 조회돼 다시 기다린다");
    await wait(SHARD_WAIT_MS);
    jobs = await fetchJobs();
  }
  return jobs;
}

async function main(): Promise<void> {
  const needs = JSON.parse(process.env.NEEDS ?? "{}") as Needs;
  // GitHub 에서 다시 확인한 base 판정기의 출력만 받는다. 없거나 잘못된 출력은 생략을 통과시키지 않는다.
  let verifiedReuse = new Set<string>();
  try {
    const groups = JSON.parse(process.env.VERIFIED_REUSE ?? "[]");
    if (
      Array.isArray(groups) &&
      groups.every((group) => REUSABLE.includes(group))
    )
      verifiedReuse = new Set(groups);
  } catch {
    /* 확인되지 않은 생략은 실패다 */
  }
  let verdicts = judge(needs, verifiedReuse);
  const projects = verdicts.flatMap(
    (verdict) => needsShards(verdict, needs) ?? [],
  );
  if (projects.length > 0) {
    let jobs: unknown[] = [];
    try {
      // 실패한 job 만 재실행하면 앞 attempt 에서 성공한 shard 는 다시 돌지 않는다. latestJobs 가 이름마다 마지막 attempt 만 남긴다.
      const api = githubApi(process.env.GH_TOKEN);
      jobs = await settledShards(projects, async () =>
        latestJobs(
          await api(
            "GET",
            runJobsPath(
              process.env.GITHUB_REPOSITORY,
              process.env.GITHUB_RUN_ID,
            ),
          ),
        ),
      );
    } catch (error) {
      // 조회하지 못하면 빈 목록으로 판정해 브라우저 이름을 실패로 두고, 나머지 이름의 결과도 낸다.
      console.error(
        `shard 결과를 조회하지 못했다: ${(error as Error).message}`,
      );
    }
    verdicts = withShards(verdicts, needs, jobs);
  }
  const label = (verdict: Verdict) => (verdict.pass ? "통과" : "실패");
  if (process.env.GITHUB_STEP_SUMMARY)
    appendFileSync(
      process.env.GITHUB_STEP_SUMMARY,
      [
        "| 검사 | 판정 | 까닭 |",
        "| --- | --- | --- |",
        ...verdicts.map(
          (verdict) =>
            `| ${verdict.name} | ${label(verdict)} | ${verdict.reason} |`,
        ),
        "",
      ].join("\n"),
    );
  for (const verdict of verdicts)
    console.log(`${label(verdict)} ${verdict.name}: ${verdict.reason}`);
  // Draft 실행은 필수 체크를 만들지 않는다(ci.yml 의 required 이름 식). 여기서 실패로 끝내면 같은 커밋을
  // Ready 로 바꿔 모두 통과해도 draft-checks 의 실패가 남아 머지 큐가 막는다. 실패는 검사 job 이 자기 이름으로 드러낸다.
  const draft = needs.changes?.outputs?.draft === "true";
  if (!draft && verdicts.some((verdict) => !verdict.pass)) process.exitCode = 1;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
