#!/usr/bin/env node
// main 에 머지된 뒤 저절로 시작한 `실제 모델 회귀`(.github/workflows/model-regress.yml)의 앞뒤 단계들이다. CI 만 부른다.
// 스택을 띄워 시나리오를 돌리는 단계는 model-regress.ts 가 갖는다. 여기의 단계는 모델 토큰을 받지 않는다.
//
//   previous   지난 실행이 남긴 상태 artifact 의 실행 번호를 찾는다
//   plan       지금 시작할지와 돌릴 시나리오의 순서를 정한다
//   settle     확인한 커밋과 남은 시나리오를 다음 실행이 읽을 파일로 남긴다
//   issues     틀린 시나리오를 이슈로 알린다
//
// 설계와 상태를 artifact 에 두는 까닭은 infra/local/README.md 의 "GitHub Actions 에서 한 번 돌리기" 가 갖는다.
import { spawnSync } from "node:child_process";
import {
  appendFileSync,
  existsSync,
  mkdirSync,
  readFileSync,
  writeFileSync,
} from "node:fs";
import { dirname } from "node:path";

import { SOURCE_ROOT } from "../../../infra/local/shared/config.ts";
import {
  changedFiles,
  chooseScenarios,
  loadScenarios,
} from "../../dev/regress/scenario.ts";
import { githubApi } from "../browser/browser-ci.mjs";
import { publishFailure } from "../browser/e2e-ci.mjs";
import {
  ALLOWED_SCENARIOS,
  isPause,
  publicStop,
  type MainResult,
} from "./model-regress.ts";

const WORKFLOW = ".github/workflows/model-regress.yml";
export const STATE_NAME = "model-regress-state";

/** 앞 실행이 시작된 뒤 이만큼 지나야 다시 시작한다(사용자 결정 2026-12-28). */
export const INTERVAL_MS = 2 * 60 * 60_000;

/** `commit` 까지 바뀐 것 가운데 `pending` 만 아직 확인하지 않았다는 뜻이다. */
export type State = { startedAt: string; commit: string; pending: string[] };

/** 모양이 다르면 상태가 없는 것으로 본다. 그러면 허용한 시나리오를 모두 다시 확인한다. */
export function parseState(text: string): State | undefined {
  try {
    const { startedAt, commit, pending } = JSON.parse(text) as State;
    if (
      Number.isNaN(Date.parse(startedAt)) ||
      !/^[0-9a-f]{40}$/.test(commit) ||
      !Array.isArray(pending)
    )
      return undefined;
    return {
      startedAt,
      commit,
      // 그 사이 허용 목록에서 빠진 시나리오는 돌리지 않는다
      pending: pending.filter((name) => ALLOWED_SCENARIOS.includes(name)),
    };
  } catch {
    return undefined;
  }
}

/** 지난번에 남은 것이 먼저고 새로 걸린 것이 뒤다. 새 머지가 이어져도 남은 시나리오가 밀리지 않는다. */
export const nextQueue = (pending: string[], touched: string[]): string[] => [
  ...new Set([...pending, ...touched]),
];

/**
 * 이번에 끝내지 못한 시나리오를 다음에 돌 순서다. 맨 앞의 것을 맨 뒤로 보낸다.
 * 혼자 시간 상한을 넘기는 시나리오가 늘 맨 앞에서 뒤의 것을 막지 않게 한다.
 */
export function leftover(queue: string[], finished: string[]): string[] {
  const rest = queue.filter((name) => !finished.includes(name));
  return [...rest.slice(1), ...rest.slice(0, 1)];
}

/** `human` 은 사람이 시작한 실행이 돌거나 기다릴 때 참이다. */
export function decide(
  state: State | undefined,
  queue: string[],
  human: boolean,
  now: number,
): { start: boolean; reason: string } {
  if (queue.length === 0)
    return { start: false, reason: "바뀐 파일에 걸린 시나리오가 없다" };
  if (state && now - Date.parse(state.startedAt) <= INTERVAL_MS)
    return {
      start: false,
      reason: "앞 실행이 시작된 지 두 시간이 넘지 않았다",
    };
  // 함께 기다리면 GitHub 이 먼저 기다리던 쪽을 취소한다
  if (human)
    return { start: false, reason: "사람이 시작한 실행이 돌거나 기다린다" };
  return { start: true, reason: `시나리오 ${queue.length}개를 돌린다` };
}

type Artifact = {
  expired: boolean;
  created_at: string;
  workflow_run: {
    id: number;
    head_branch: string;
    repository_id: number;
    head_repository_id: number;
  } | null;
};
type Run = { event: string; path: string; status: string };

/**
 * 상태를 남긴 가장 최근 실행의 번호다. artifact 는 이름만으로 찾으므로 다른 브랜치나 포크의 PR 이 같은 이름으로 올린 것을 거른다.
 * PR 의 코드가 도는, 사람이 시작한 실행이 올린 것도 받지 않는다.
 */
export async function previousRun(
  artifacts: Artifact[],
  readRun: (id: number) => Promise<Run>,
): Promise<number | undefined> {
  const candidates = artifacts
    .filter(
      ({ expired, workflow_run: run }) =>
        !expired &&
        run?.head_branch === "main" &&
        run.head_repository_id === run.repository_id,
    )
    .toSorted((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at));
  for (const { workflow_run: found } of candidates) {
    const run = await readRun(found!.id);
    if (run.event === "workflow_run" && run.path.split("@")[0] === WORKFLOW)
      return found!.id;
  }
  return undefined;
}

export type Failure = { name: string; lines: string[] };

/** 이슈로 알릴 실패다. 모델 한도와 시간 상한에서 멈춘 것은 넣지 않는다. */
export function reportable(
  result: MainResult | undefined,
  job: string,
): Failure[] {
  // 결과 없이 끝난 실행이다. 취소는 실패가 아니다
  if (!result && job === "cancelled") return [];
  const stopped = result ? result.stopped : publicStop("");
  return [
    ...(result?.failures ?? []).map(({ scenario, lines }) => ({
      name: scenario,
      lines,
    })),
    ...(stopped && !isPause(stopped)
      ? [{ name: "(실행)", lines: [`- 까닭: ${publicStop(stopped)}`] }]
      : []),
  ];
}

export const ISSUE = {
  id: "model-regress",
  label: "실제 모델 실패",
  description: "main 에서 저절로 돈 실제 모델 회귀에서 발견한 실패",
  handling:
    "이 이슈는 main 에 머지된 뒤 저절로 돈 실제 모델 회귀의 실패다. 같은 시나리오를 로컬 스택에서 돌려 까닭을 본다. 고치거나, 고치지 않는 까닭을 적어 닫는다. 시나리오에 걸린 파일이 다시 바뀌면 다시 돈다.",
};

const required = (key: string): string => {
  const value = process.env[key];
  if (!value) throw new Error(`${key} 가 없다`);
  return value;
};

const output = (key: string, value: string | number | boolean) =>
  appendFileSync(required("GITHUB_OUTPUT"), `${key}=${value}\n`);

const readResult = (): MainResult | undefined =>
  process.env.RESULT
    ? (JSON.parse(process.env.RESULT) as MainResult)
    : undefined;

const isAncestor = (commit: string, of: string) =>
  spawnSync("git", ["merge-base", "--is-ancestor", commit, of], {
    cwd: SOURCE_ROOT,
  }).status === 0;

async function previous(): Promise<void> {
  const repository = `repos/${required("GITHUB_REPOSITORY")}`;
  const api = githubApi(required("GH_TOKEN"));
  const { artifacts } = (await api(
    "GET",
    `${repository}/actions/artifacts?name=${STATE_NAME}&per_page=100`,
  )) as { artifacts: Artifact[] };
  const id = await previousRun(
    artifacts,
    async (run) =>
      (await api("GET", `${repository}/actions/runs/${run}`)) as Run,
  );
  console.log(id ? `지난 상태: 실행 ${id}` : "지난 상태가 없다");
  output("run_id", id ?? "");
}

async function plan(): Promise<void> {
  const file = required("STATE_FILE");
  const head = required("GITHUB_SHA");
  const state = existsSync(file)
    ? parseState(readFileSync(file, "utf-8"))
    : undefined;
  // 옛 실행을 다시 돌린 것이다. 더 새 커밋까지 본 상태를 되돌리지 않는다
  const outdated =
    state !== undefined &&
    state.commit !== head &&
    isAncestor(head, state.commit);
  // 확인한 커밋을 모르면 허용한 시나리오를 모두 한 번 확인한다
  const known = state !== undefined && isAncestor(state.commit, head);
  const touched = known
    ? chooseScenarios(loadScenarios(), {
        names: null,
        changed: changedFiles(state.commit),
        withHuman: false,
        resetDb: false,
      }).chosen.map(({ name }) => name)
    : outdated
      ? []
      : [...ALLOWED_SCENARIOS];
  const queue = nextQueue(
    state?.pending ?? [],
    touched.filter((name) => ALLOWED_SCENARIOS.includes(name)),
  );
  const { workflow_runs: humans } = (await githubApi(required("GH_TOKEN"))(
    "GET",
    `repos/${required("GITHUB_REPOSITORY")}/actions/workflows/model-regress.yml/runs?event=workflow_dispatch&per_page=20`,
  )) as { workflow_runs: Run[] };
  const now = Date.now();
  const { start, reason } = outdated
    ? { start: false, reason: "더 새 커밋을 이미 확인했다" }
    : decide(
        state,
        queue,
        humans.some(({ status }) => status !== "completed"),
        now,
      );
  const excluded = touched.filter((name) => !ALLOWED_SCENARIOS.includes(name));
  const text = [
    `- 판정: ${reason}`,
    `- 확인한 커밋: ${state?.commit ?? "없음"}`,
    `- 돌 차례: ${queue.join(", ") || "없음"}`,
    `- 걸렸지만 허용 목록에 없어 돌지 않는 시나리오: ${excluded.join(", ") || "없음"}`,
    "",
  ].join("\n");
  console.log(text);
  appendFileSync(required("GITHUB_STEP_SUMMARY"), text);
  output("start", start);
  output("queue", queue.join(" "));
  output("started_at", new Date(now).toISOString());
}

function settle(): void {
  const file = required("STATE_FILE");
  const state: State = {
    startedAt: required("STARTED_AT"),
    commit: required("GITHUB_SHA"),
    pending: leftover(
      required("QUEUE").split(" "),
      readResult()?.finished ?? [],
    ),
  };
  mkdirSync(dirname(file), { recursive: true });
  writeFileSync(file, JSON.stringify(state) + "\n");
  console.log(`남은 시나리오: ${state.pending.join(", ") || "없음"}`);
}

async function issues(): Promise<void> {
  if (
    process.env.GITHUB_EVENT_NAME !== "workflow_run" ||
    process.env.GITHUB_REF !== "refs/heads/main"
  )
    throw new Error("main 에서 저절로 시작한 실행에서만 실패 이슈를 등록한다");
  const api = githubApi(required("GH_TOKEN"));
  const context = {
    repository: required("GITHUB_REPOSITORY"),
    runId: required("GITHUB_RUN_ID"),
    attempt: required("GITHUB_RUN_ATTEMPT"),
    serverUrl: required("GITHUB_SERVER_URL"),
  };
  const commit = `- 커밋: \`${required("GITHUB_SHA")}\``;
  for (const { name, lines } of reportable(
    readResult(),
    required("JOB_RESULT"),
  ))
    await publishFailure(name, api, context, ISSUE, [commit, ...lines]);
}

if (import.meta.main) {
  const steps = new Map(Object.entries({ previous, plan, settle, issues }));
  const step = steps.get(process.argv[2] ?? "");
  if (!step) throw new Error("previous, plan, settle, issues 중 하나를 준다");
  await step();
}
