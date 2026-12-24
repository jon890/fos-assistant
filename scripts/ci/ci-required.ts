#!/usr/bin/env node
// 모든 검사 job 의 결과를 이름마다 판정한다. 하나라도 틀리면 종료 코드가 1 이다. Draft 의 가벼운 실행은 판정을 요약에만 쓰고 0 으로 끝난다.
//
//   node scripts/ci/ci-required.ts   NEEDS(toJSON(needs)) 와 GitHub Actions 기본 환경값, GH_TOKEN 을 읽는다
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
} from "./browser-ci.mjs";
import { gate } from "./ci-paths.mjs";

type Need = { result?: string; outputs?: Record<string, string> };
export type Needs = Record<string, Need>;
export type Verdict = { name: string; pass: boolean; reason: string };

type Required = {
  name: string;
  // needs.changes.outputs 의 판정 값 이름. 없으면 경로와 상관없이 늘 도는 검사다.
  flag?: string;
  // 함께 실행하거나 함께 건너뛰는 ci.yml 의 job. 재사용 workflow 를 부르는 job 은 안의 job 을 모은 결과를 갖는다.
  works: string[];
  // works 의 job 결과 대신 쓰는 값. web 은 quality job 안의 웹 단계 결과로 판정한다.
  result?: (needs: Needs) => string | undefined;
  // job 자체가 성공해야 하는 앞 job. web 은 단계를 품은 quality job 이 성공해야 한다.
  requires?: string;
  // 판정 값이 true 일 때 폭별 shard 결과까지 본다.
  shards?: string;
};

export const SHARDS = 3;

export const REQUIRED: Required[] = [
  { name: "unit", works: ["unit"] },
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
    const run = required.flag
      ? needs.changes?.outputs?.[required.flag]
      : "true";
    const result = required.result
      ? required.result(needs)
      : combined(needs, required.works);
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
  return verdict.pass && ran ? required?.shards : undefined;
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
      checkShards(jobs, project, SHARDS);
      return { ...verdict, reason: `${verdict.reason}. 모든 shard 성공` };
    } catch (error) {
      return { ...verdict, pass: false, reason: (error as Error).message };
    }
  });
}

type Run = {
  id: number;
  status: string;
  run_started_at: string;
  display_title: string;
};

/**
 * 취소된 이 실행의 판정을 다른 실행이 대신하는지 본다.
 * PR 의 head 가 바뀌었거나, 같은 커밋에서 뒤에 시작한 실행이 끝나지 않았으면 그 실행이 `required` 를 낸다.
 */
export function replaced(
  runs: Run[],
  runId: number,
  pr: { number: number; headSha: string; currentSha: string },
): boolean {
  if (pr.currentSha !== pr.headSha) return true;
  const own = runs.find((run) => run.id === runId);
  return runs.some(
    (run) =>
      run.id !== runId &&
      run.display_title.startsWith(`PR #${pr.number}: `) &&
      run.status !== "completed" &&
      own !== undefined &&
      run.run_started_at >= own.run_started_at,
  );
}

/** 이 실행의 PR 과 같은 커밋의 CI 실행을 조회해 replaced 로 정한다. 조회하지 못하면 대신할 실행이 없다고 본다. */
async function isReplaced(): Promise<boolean> {
  const { GITHUB_REPOSITORY, GITHUB_RUN_ID, PR_NUMBER, HEAD_SHA, GH_TOKEN } =
    process.env;
  if (!PR_NUMBER || !HEAD_SHA) return false;
  try {
    const api = githubApi(GH_TOKEN);
    const repo = `repos/${GITHUB_REPOSITORY}`;
    const pull = await api("GET", `${repo}/pulls/${PR_NUMBER}`);
    const { workflow_runs: runs } = await api(
      "GET",
      `${repo}/actions/workflows/ci.yml/runs?event=pull_request&head_sha=${HEAD_SHA}&per_page=100`,
    );
    return replaced(runs, Number(GITHUB_RUN_ID), {
      number: Number(PR_NUMBER),
      headSha: HEAD_SHA,
      currentSha: pull.head.sha,
    });
  } catch (error) {
    console.error(`대신할 실행을 조회하지 못했다: ${(error as Error).message}`);
    return false;
  }
}

async function main(): Promise<void> {
  const needs = JSON.parse(process.env.NEEDS ?? "{}") as Needs;
  // 이 조건은 ci.yml 의 required 이름 식이 cancelled-checks 를 고르는 조건과 같다.
  const cancelled = Object.values(needs).some(
    ({ result }) => result === "cancelled",
  );
  if (
    needs.changes?.outputs?.light !== "true" &&
    cancelled &&
    (await isReplaced())
  ) {
    const notice = "취소된 실행이다. 뒤 실행이 `required` 를 판정한다.";
    if (process.env.GITHUB_STEP_SUMMARY)
      appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${notice}\n`);
    console.log(notice);
    return;
  }
  let verdicts = judge(needs);
  if (verdicts.some((verdict) => needsShards(verdict, needs))) {
    let jobs: unknown[] = [];
    try {
      // 실패한 job 만 재실행하면 앞 attempt 에서 성공한 shard 는 다시 돌지 않는다. latestJobs 가 이름마다 마지막 attempt 만 남긴다.
      const api = githubApi(process.env.GH_TOKEN);
      jobs = latestJobs(
        await api(
          "GET",
          runJobsPath(process.env.GITHUB_REPOSITORY, process.env.GITHUB_RUN_ID),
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
  // Draft 의 가벼운 실행은 필수 체크를 만들지 않는다(ci.yml 의 required 이름 식). 여기서 실패로 끝내면 같은 커밋을
  // Ready 로 바꿔 모두 통과해도 draft-checks 의 실패가 남아 머지 큐가 막는다. 실패는 검사 job 이 자기 이름으로 드러낸다.
  const light = needs.changes?.outputs?.light === "true";
  if (!light && verdicts.some((verdict) => !verdict.pass)) process.exitCode = 1;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
