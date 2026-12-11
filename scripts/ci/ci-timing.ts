#!/usr/bin/env node
// CI workflow(ci.yml) 실행의 시간을 GitHub jobs API 로 잰다. CI 를 바꾸기 전후를 같은 기준으로 비교할 때 쓴다.
//
//   node scripts/ci/ci-timing.ts [--since YYYY-MM-DD] [--until YYYY-MM-DD] [--event pull_request] [--branch <브랜치>] [--limit 100]
//
// gh CLI 로그인이 있어야 한다. 끝난 실행(success, failure)만 센다. 출력하는 값은 이렇다.
// - 실행마다: 첫 job 생성부터 마지막 job 끝까지(벽시계), job 실행 시간의 합, runner 를 기다린 시간의 최댓값
// - job 마다: 실행 시간과 runner 대기 시간의 중앙값과 최댓값. 브라우저 shard 는 하나로 묶는다
// - 결과 판정 꼬리: 마지막 검사 job 이 끝난 뒤 필수 검사 판정 job 이 끝나기까지 걸린 시간
// - 동시에 돈 job 수의 최댓값
import { execFileSync } from "node:child_process";
import { realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";

export type Job = {
  name: string;
  conclusion: string | null;
  created_at: string;
  started_at: string | null;
  completed_at: string | null;
  run_attempt: number;
};
export type Run = {
  id: number;
  event: string;
  conclusion: string | null;
  jobs: Job[];
};

// 필수 검사 이름을 판정하는 job. 예전의 이름별 판정 job 과 지금의 required job 을 함께 센다.
export const JUDGES = new Set([
  "backend",
  "web",
  "e2e",
  "hermes",
  "browser-desktop",
  "browser-mobile",
  "required",
]);

const minutes = (from: string, to: string) =>
  (Date.parse(to) - Date.parse(from)) / 60_000;

export function median(values: number[]): number {
  if (values.length === 0) return Number.NaN;
  const sorted = [...values].sort((a, b) => a - b);
  const middle = Math.floor(sorted.length / 2);
  return sorted.length % 2
    ? sorted[middle]
    : (sorted[middle - 1] + sorted[middle]) / 2;
}

/** 실제로 돈 job. 생략된 job 과 3초 안에 끝난 job(조건에서 바로 끝난 것)은 빼고, 첫 attempt 만 본다. */
export function ranJobs(
  run: Run,
): (Job & { started_at: string; completed_at: string })[] {
  return run.jobs.filter(
    (job): job is Job & { started_at: string; completed_at: string } =>
      job.run_attempt === 1 &&
      !!job.started_at &&
      !!job.completed_at &&
      job.conclusion !== "skipped" &&
      minutes(job.started_at, job.completed_at) > 0.05,
  );
}

export function summarizeRun(run: Run) {
  const jobs = ranJobs(run);
  if (jobs.length === 0) return null;
  const created = Math.min(
    ...run.jobs
      .filter((job) => job.run_attempt === 1)
      .map((job) => Date.parse(job.created_at)),
  );
  const end = Math.max(...jobs.map((job) => Date.parse(job.completed_at)));
  const work = jobs.filter(
    (job) => !JUDGES.has(job.name) && job.name !== "public-safe",
  );
  const judges = jobs.filter((job) => JUDGES.has(job.name));
  const tail =
    work.length && judges.length
      ? (Math.max(...judges.map((job) => Date.parse(job.completed_at))) -
          Math.max(...work.map((job) => Date.parse(job.completed_at)))) /
        60_000
      : null;
  return {
    id: run.id,
    event: run.event,
    wall: (end - created) / 60_000,
    jobMinutes: jobs.reduce(
      (sum, job) => sum + minutes(job.started_at, job.completed_at),
      0,
    ),
    jobs: jobs.length,
    maxQueue: Math.max(
      ...jobs.map((job) => minutes(job.created_at, job.started_at)),
    ),
    tail,
  };
}

export function byJob(
  runs: Run[],
): Map<string, { duration: number[]; queue: number[] }> {
  const result = new Map<string, { duration: number[]; queue: number[] }>();
  for (const job of runs.flatMap(ranJobs)) {
    const key = job.name.includes("-shard-") ? "browser-shard" : job.name;
    const entry = result.get(key) ?? { duration: [], queue: [] };
    entry.duration.push(minutes(job.started_at, job.completed_at));
    entry.queue.push(minutes(job.created_at, job.started_at));
    result.set(key, entry);
  }
  return result;
}

export function peakConcurrency(runs: Run[]): number {
  const events = runs
    .flatMap(ranJobs)
    .flatMap(
      (job) =>
        [
          [Date.parse(job.started_at), 1],
          [Date.parse(job.completed_at), -1],
        ] as const,
    )
    .sort((a, b) => a[0] - b[0] || a[1] - b[1]);
  let current = 0;
  let peak = 0;
  for (const [, delta] of events) peak = Math.max(peak, (current += delta));
  return peak;
}

function gh<T>(path: string): T {
  return JSON.parse(
    execFileSync("gh", ["api", path], {
      encoding: "utf8",
      maxBuffer: 64 * 1024 * 1024,
    }),
  ) as T;
}

function option(args: string[], name: string): string | undefined {
  const index = args.indexOf(name);
  return index === -1 ? undefined : args[index + 1];
}

function main(args: string[]): void {
  const repo = JSON.parse(
    execFileSync("gh", ["repo", "view", "--json", "nameWithOwner"], {
      encoding: "utf8",
    }),
  ).nameWithOwner as string;
  const since =
    option(args, "--since") ?? new Date().toISOString().slice(0, 10);
  const until = option(args, "--until");
  const limit = Number(option(args, "--limit") ?? "100");
  const query = new URLSearchParams({
    per_page: String(Math.min(limit, 100)),
    created: until ? `${since}..${until}` : `>=${since}`,
  });
  const event = option(args, "--event");
  const branch = option(args, "--branch");
  if (event) query.set("event", event);
  if (branch) query.set("branch", branch);
  const listed = gh<{
    workflow_runs: { id: number; event: string; conclusion: string | null }[];
  }>(
    `repos/${repo}/actions/workflows/ci.yml/runs?${query}`,
  ).workflow_runs.slice(0, limit);
  const runs: Run[] = listed
    .filter(
      (run) => run.conclusion === "success" || run.conclusion === "failure",
    )
    .map((run) => ({
      ...run,
      jobs: gh<{ jobs: Job[] }>(
        `repos/${repo}/actions/runs/${run.id}/attempts/1/jobs?per_page=100`,
      ).jobs,
    }));
  const rows = runs.map(summarizeRun).filter((row) => row !== null);
  const fixed = (value: number | null) =>
    value === null || Number.isNaN(value) ? "-" : value.toFixed(1);
  console.log(
    `실행 ${rows.length}개 (${since}${until ? `..${until}` : " 이후"}${event ? `, ${event}` : ""}${branch ? `, ${branch}` : ""})`,
  );
  console.log("run event 벽시계(분) job합(분) job수 최대대기(분) 판정꼬리(분)");
  for (const row of rows)
    console.log(
      row.id,
      row.event,
      fixed(row.wall),
      fixed(row.jobMinutes),
      row.jobs,
      fixed(row.maxQueue),
      fixed(row.tail),
    );
  const tails = rows.flatMap((row) => (row.tail === null ? [] : [row.tail]));
  console.log(
    `\n중앙값: 벽시계 ${fixed(median(rows.map((row) => row.wall)))}분, job합 ${fixed(median(rows.map((row) => row.jobMinutes)))}분, ` +
      `최대대기 ${fixed(median(rows.map((row) => row.maxQueue)))}분, 판정꼬리 ${fixed(median(tails))}분(최대 ${fixed(tails.length ? Math.max(...tails) : null)})`,
  );
  console.log(`동시에 돈 job 최댓값: ${peakConcurrency(runs)}`);
  console.log("\njob 실행 중앙값/최대(분) 대기 중앙값/최대(분)");
  for (const [name, entry] of [...byJob(runs)].sort(
    (a, b) => median(b[1].duration) - median(a[1].duration),
  )) {
    console.log(
      `${name.padEnd(28)} n=${String(entry.duration.length).padStart(3)} ${fixed(median(entry.duration))}/${fixed(Math.max(...entry.duration))}  ${fixed(median(entry.queue))}/${fixed(Math.max(...entry.queue))}`,
    );
  }
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  main(process.argv.slice(2));
