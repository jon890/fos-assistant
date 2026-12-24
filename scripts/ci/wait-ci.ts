#!/usr/bin/env node
// 같은 commit 의 CI workflow(ci.yml) main push 실행이 끝나기를 기다리고, 그 결과를 이 job 의 결과로 낸다.
//
//   node scripts/ci/wait-ci.ts   GITHUB_REPOSITORY, GITHUB_SHA, GITHUB_RUN_ID, GH_TOKEN 을 읽는다. WAIT_CI_MINUTES 로 한도를 바꾼다
//
// --before-build 를 주면 기다리지 않고, 이미 취소되거나 실패한 CI 만 드러낸다.
// CI 가 더 새 commit 에 밀려 취소됐으면 이 게시 실행을 취소한다. 게시하지 않는 문서 commit 에 밀렸으면 그 CI 를 다시 돌린다.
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
  created_at?: string;
  run_started_at?: string;
};
export type Outcome =
  | { done: false; reason: string }
  | { done: true; pass: boolean; reason: string; cancelled?: Run };
/** superseded 는 더 새 게시가 이 commit 을 대신한다는 뜻이다. */
export type Result = {
  result: "pass" | "fail" | "superseded";
  reason: string;
};

export const WORKFLOW = "ci.yml";
export const PUBLISH_WORKFLOW = "publish-images.yml";

/** main push 실행의 목록. sha 를 주면 그 commit 의 것만 본다. */
export function runsPath(
  repository: string,
  sha?: string,
  workflow = WORKFLOW,
): string {
  const head = sha ? `head_sha=${sha}&` : "";
  return `repos/${repository}/actions/workflows/${workflow}/runs?${head}event=push&branch=main&per_page=10`;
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
    ...(run.conclusion === "cancelled" ? { cancelled: run } : {}),
  };
}

/**
 * 취소된 CI 를 어떻게 할지 정한다. main push 의 CI 는 도는 것과 가장 새 것만 남고 그 사이 것은 GitHub 이 취소한다.
 * - 더 새 게시가 있으면 그 게시가 이 commit 의 변경까지 담는다.
 * - 더 새 CI 만 있으면 게시하지 않는 문서 commit 에 밀린 것이다. 다시 돌리지 않으면 이 commit 은 배포되지 않는다.
 *   다시 돌린 옛 commit 의 CI 에 밀렸을 때도 같다. 다시 돌린 실행은 번호가 그대로라 시작 시각으로 본다.
 * - 둘 다 없으면 밀린 것이 아니라 누가 취소했다. 다시 돌리지 않고 실패로 드러낸다.
 */
export function afterCancel(
  ci: Run,
  publishRunId: number,
  ciRuns: readonly Run[],
  publishRuns: readonly Run[],
): "superseded" | "rerun" | "fail" {
  if (publishRuns.some((run) => run.id > publishRunId)) return "superseded";
  const pushedOut = ciRuns.some(
    (run) =>
      run.id > ci.id ||
      (run.id < ci.id &&
        (run.run_attempt ?? 1) > 1 &&
        Date.parse(run.run_started_at ?? "") >=
          Date.parse(ci.created_at ?? "")),
  );
  return pushedOut ? "rerun" : "fail";
}

export type Source = {
  publishRunId: number;
  /** 이 commit 의 CI 실행. */
  read: () => Promise<Run[]>;
  /** main 의 최근 CI 실행과 게시 실행. */
  latest: () => Promise<{ ci: Run[]; publish: Run[] }>;
  rerun: (id: number) => Promise<unknown>;
};

export async function wait(
  source: Source,
  {
    deadlineMs,
    intervalMs,
    beforeBuild = false,
    now = Date.now,
    sleep = (ms: number) => new Promise((done) => setTimeout(done, ms)),
    log = console.log,
  }: {
    deadlineMs: number;
    intervalMs: number;
    /** 참이면 CI 가 끝나기를 기다리지 않고, 게시할 수 없는 것이 분명할 때만 막는다. */
    beforeBuild?: boolean;
    now?: () => number;
    sleep?: (ms: number) => Promise<unknown>;
    log?: (line: string) => void;
  },
): Promise<Result> {
  const end = now() + deadlineMs;
  let last = "";
  let seenCancelled = false;
  for (;;) {
    const outcome = decide(await source.read());
    let reason = outcome.reason;
    if (!outcome.done) {
      if (beforeBuild) return { result: "pass", reason };
      seenCancelled = false;
    } else if (!outcome.cancelled) {
      return { result: outcome.pass ? "pass" : "fail", reason };
    } else {
      const { ci, publish } = await source.latest();
      const next = afterCancel(
        outcome.cancelled,
        source.publishRunId,
        ci,
        publish,
      );
      if (next === "superseded")
        return {
          result: next,
          reason: `더 새 commit 의 게시가 대신한다. 이 commit 은 게시하지 않는다: ${outcome.cancelled.html_url}`,
        };
      if (next === "fail") return { result: next, reason };
      // 같은 push 의 게시 실행이 CI 보다 조금 늦게 생길 수 있어 한 번 더 본 뒤 다시 돌린다.
      if (seenCancelled) {
        await source.rerun(outcome.cancelled.id);
        reason = `게시하지 않는 commit 에 밀려 취소된 CI 를 다시 돌린다: ${outcome.cancelled.html_url}`;
      }
      seenCancelled = !seenCancelled;
    }
    if (reason !== last) log(reason);
    last = reason;
    if (now() + intervalMs > end)
      return {
        result: "fail",
        reason: `${Math.round(deadlineMs / 60000)}분 안에 CI 가 끝나지 않았다. 마지막 상태: ${reason}`,
      };
    await sleep(intervalMs);
  }
}

async function main(): Promise<void> {
  const repository = process.env.GITHUB_REPOSITORY ?? "";
  const sha = process.env.GITHUB_SHA ?? "";
  const publishRunId = Number(process.env.GITHUB_RUN_ID);
  if (!repository || !sha || !publishRunId)
    throw new Error(
      "GITHUB_REPOSITORY, GITHUB_SHA, GITHUB_RUN_ID 가 있어야 한다",
    );
  const token = process.env.GH_TOKEN;
  const api = githubApi(token);
  const list = async (path: string) =>
    ((await api("GET", path)) as { workflow_runs?: Run[] }).workflow_runs ?? [];
  /** 실행을 다시 돌리거나 취소한다. 응답 본문은 쓰지 않는다. */
  const act = async (id: number, action: "rerun" | "cancel") => {
    const response = await fetch(
      `https://api.github.com/repos/${repository}/actions/runs/${id}/${action}`,
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`,
          Accept: "application/vnd.github+json",
          "X-GitHub-Api-Version": "2022-11-28",
        },
      },
    );
    if (!response.ok)
      throw new Error(`실행 ${id} 의 ${action} 요청 실패: ${response.status}`);
  };
  const minutes = Number(process.env.WAIT_CI_MINUTES ?? "50");
  const { result, reason } = await wait(
    {
      publishRunId,
      read: () => list(runsPath(repository, sha)),
      latest: async () => ({
        ci: await list(runsPath(repository)),
        publish: await list(runsPath(repository, undefined, PUBLISH_WORKFLOW)),
      }),
      rerun: (id) => act(id, "rerun"),
    },
    {
      deadlineMs: minutes * 60_000,
      intervalMs: 20_000,
      beforeBuild: process.argv.includes("--before-build"),
    },
  );
  if (result === "pass") {
    console.log(reason);
    return;
  }
  if (result === "superseded") {
    console.log(`::notice title=Publish images::${reason}`);
    // 성공으로 끝내면 다음 단계가 태그를 달고, 실패로 끝내면 알림이 온다. 이 실행을 취소하고 멈출 때까지 기다린다.
    await act(publishRunId, "cancel");
    await new Promise((done) => setTimeout(done, 5 * 60_000));
    console.log("::error::취소를 요청했지만 5분 안에 멈추지 않았다");
  } else console.log(`::error::${reason}`);
  process.exitCode = 1;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
