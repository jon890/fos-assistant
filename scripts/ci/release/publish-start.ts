#!/usr/bin/env node
// main 의 CI 를 통과한 커밋의 이미지 게시를 시작하고, 게시 job 안에서 그 통과를 다시 확인한다.
//
//   node scripts/ci/release/publish-start.ts start   GITHUB_REPOSITORY, GH_TOKEN, CI_RUN(끝난 CI 실행의 JSON)을 읽는다
//   node scripts/ci/release/publish-start.ts check   GITHUB_REPOSITORY, GITHUB_SHA, GITHUB_RUN_ID, GH_TOKEN 을 읽는다. 게시하면 안 되는 커밋이면 실패한다
//
// 게시 실행은 push 마다 건너뛴 채 생기고, start 가 그것을 다시 돌려야 게시한다. 다시 돌린 실행은 처음의 커밋을 그대로 쓰므로
// 출처 증명의 커밋이 이미지의 커밋과 같다. 까닭은 docs/adr/ADR-20261201-publish-images.md 가 갖는다. Node 내장 모듈만 쓴다.
import { realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { githubApi } from "../browser/browser-ci.mjs";

export type Run = {
  id: number;
  head_sha: string;
  head_branch: string | null;
  event: string;
  status: string;
  conclusion: string | null;
  run_attempt?: number;
  html_url: string;
};
export type ChangedFile = { filename: string; previous_filename?: string };

/** main push 실행의 목록. sha 를 주면 그 커밋의 것만 본다. */
export function runsPath(
  repository: string,
  workflow: "ci.yml" | "publish-images.yml",
  sha?: string,
): string {
  const head = sha ? `head_sha=${sha}&` : "";
  return `repos/${repository}/actions/workflows/${workflow}/runs?${head}event=push&branch=main&per_page=100`;
}

/** main 에 push 해서 돈 CI 가 성공으로 끝났는지. PR, 포크, 정기와 수동 실행의 CI 는 받지 않는다. */
export const passedOnMain = (run: Run) =>
  run.event === "push" &&
  run.head_branch === "main" &&
  run.status === "completed" &&
  run.conclusion === "success";

const newest = (runs: readonly Run[]): Run | undefined =>
  runs.toSorted((a, b) => b.id - a.id)[0];

/** 게시를 마쳤거나 하고 있는지. 첫 시도는 push 때 생겨 건너뛰는 것이라 세지 않는다. */
const publishes = (run: Run) =>
  run.conclusion === "success" ||
  ((run.run_attempt ?? 1) > 1 && run.status !== "completed");

export type Decision =
  | { start: false; reason: string }
  | { start: true; run: Run; base: string | null };

/**
 * 통과한 커밋 가운데 가장 새 것을 고른다. 방금 끝난 CI 의 커밋만 보면, 겹쳐 뜬 두 시작이 옛 커밋으로 새 게시를 밀어낼 수 있다.
 * base 는 앞서 게시한 커밋이다. 게시 여부는 base 부터 이 커밋까지 바뀐 파일로 정하므로 사이에 CI 가 취소된 코드 커밋도 빠지지 않는다.
 */
export function decide(
  ciRuns: readonly Run[],
  publishRuns: readonly Run[],
): Decision {
  const ci = newest(ciRuns.filter(passedOnMain));
  if (!ci) return { start: false, reason: "main 에서 통과한 CI 가 아직 없다" };
  const run = newest(
    publishRuns.filter(({ head_sha }) => head_sha === ci.head_sha),
  );
  if (!run) throw new Error(`${ci.head_sha} 의 게시 실행이 없다`);
  if (publishes(run))
    return {
      start: false,
      reason: `이미 게시했거나 하고 있다: ${run.html_url}`,
    };
  const last = newest(publishRuns.filter(publishes));
  // 실행 번호는 push 한 순서로 커진다. 뒤 커밋을 게시한 다음 옛 커밋을 게시하면 운영 쪽이 되돌아갈 수 있다.
  if (last && last.id > run.id)
    return {
      start: false,
      reason: `더 새 커밋의 게시가 이 변경을 담는다: ${last.html_url}`,
    };
  return { start: true, run, base: last?.head_sha ?? null };
}

// 이 파일만 바꾼 커밋은 게시하지 않는다. 게시가 없으면 배포도 시작되지 않는다. 하나라도 밖에 있으면 게시한다.
const NOT_IN_IMAGES = [
  /^(?:docs|tasks|(?:backend|web|hermes|browser)\/docs|connectors\/(?:[^/]+\/)?docs)\//,
  // 플러그인 바뀐 점 조각은 배포 묶음에 들지 않는다.
  /^connectors\/changes\//,
  // 사용자 브라우저 이미지는 게시할 때 빌드하지 않지만 browser/ 만 바꾼 커밋도 게시한다.
  // 묶음의 browser_image_inputs 가 바뀌어야 운영 저장소가 그 커밋으로 이미지를 빌드한다.
  /^\.github\/workflows\/browser-image\.yml$/,
  /^LICENSE$/,
  /(?:^|\/)(?:README|README\.en|AGENTS|CLAUDE)\.md$/,
];
/** 비교 API 가 내는 파일 수의 상한이다. 여기에 닿으면 나머지를 모르므로 게시한다. */
const COMPARE_LIMIT = 300;

export function needsPublish(files: readonly ChangedFile[]): boolean {
  return (
    files.length >= COMPARE_LIMIT ||
    files
      .flatMap(({ filename, previous_filename }) => [
        filename,
        ...(previous_filename ? [previous_filename] : []),
      ])
      .some((file) => !NOT_IN_IMAGES.some((pattern) => pattern.test(file)))
  );
}

export type Api = (method: string, path: string) => Promise<unknown>;

const listRuns = async (api: Api, path: string) =>
  ((await api("GET", path)) as { workflow_runs?: Run[] }).workflow_runs ?? [];

/** 시작했는지와 그 까닭을 한 줄로 낸다. finished 는 방금 끝난 CI 다. 목록에 늦게 나올 수 있어 함께 본다. */
export async function start(
  api: Api,
  repository: string,
  finished: Run,
): Promise<string> {
  const decision = decide(
    [finished, ...(await listRuns(api, runsPath(repository, "ci.yml")))],
    await listRuns(api, runsPath(repository, "publish-images.yml")),
  );
  if (!decision.start) return decision.reason;
  const { run, base } = decision;
  if (base) {
    const { files } = (await api(
      "GET",
      `repos/${repository}/compare/${base}...${run.head_sha}?per_page=1`,
    )) as { files?: ChangedFile[] };
    if (files && !needsPublish(files))
      return `앞서 게시한 ${base} 뒤로 문서만 바뀌었다`;
  }
  const path = `repos/${repository}/actions/runs/${run.id}`;
  try {
    await api("POST", `${path}/rerun`);
  } catch (error) {
    // 겹쳐 뜬 다른 시작이 같은 실행을 먼저 돌렸으면 할 일이 없다.
    const now = (await api("GET", path)) as Run;
    if (!publishes(now)) throw error;
    return `다른 시작이 먼저 게시를 돌렸다: ${run.html_url}`;
  }
  return `${run.head_sha} 의 게시를 시작했다: ${run.html_url}`;
}

/**
 * 게시 job 이 이 커밋을 게시해도 되는지 확인한다. 사람이 옛 실행을 다시 돌릴 수 있어 더 새 게시가 끝났는지도 본다.
 * 끝난 CI 가 목록에 늦게 나올 수 있어 잠깐 되풀이한다.
 */
export async function check(
  api: Api,
  repository: string,
  sha: string,
  publishRunId: number,
  sleep = (ms: number): Promise<unknown> =>
    new Promise((done) => setTimeout(done, ms)),
): Promise<Run> {
  const newer = newest(
    (await listRuns(api, runsPath(repository, "publish-images.yml"))).filter(
      ({ id, conclusion }) => id > publishRunId && conclusion === "success",
    ),
  );
  if (newer)
    throw new Error(
      `더 새 커밋을 이미 게시해 옛 커밋을 게시하지 않는다: ${newer.html_url}`,
    );
  for (let tries = 0; ; tries += 1) {
    const ci = newest(await listRuns(api, runsPath(repository, "ci.yml", sha)));
    if (ci && ci.head_sha === sha && passedOnMain(ci)) return ci;
    if (tries === 5)
      throw new Error(
        `${sha} 의 main CI 가 통과하지 않아 게시하지 않는다: ${ci?.html_url ?? "CI 실행이 없다"}`,
      );
    await sleep(20_000);
  }
}

async function main(): Promise<void> {
  const [command] = process.argv.slice(2);
  const repository = process.env.GITHUB_REPOSITORY ?? "";
  if (!repository) throw new Error("GITHUB_REPOSITORY 가 있어야 한다");
  const api: Api = githubApi(process.env.GH_TOKEN);
  if (command === "start") {
    const finished = JSON.parse(process.env.CI_RUN ?? "") as Run;
    console.log(await start(api, repository, finished));
  } else if (command === "check") {
    const sha = process.env.GITHUB_SHA ?? "";
    const publishRunId = Number(process.env.GITHUB_RUN_ID);
    if (!sha || !publishRunId)
      throw new Error("GITHUB_SHA, GITHUB_RUN_ID 가 있어야 한다");
    const ci = await check(api, repository, sha, publishRunId);
    console.log(`CI 가 통과했다: ${ci.html_url}`);
  } else throw new Error("사용법: publish-start.ts start|check");
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
