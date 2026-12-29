#!/usr/bin/env node
// `실제 모델 회귀`(.github/workflows/model-regress.yml)의 앞뒤 단계들이다. CI 만 부른다.
// 스택을 띄워 시나리오를 돌리는 단계는 model-regress.ts 가 갖는다. 여기의 단계는 모델 토큰을 받지 않는다.
//
//   previous   지난 실행이 남긴 상태 artifact 의 실행 번호를 찾는다
//   plan       입력이 그대로인 시나리오는 앞 결과를 쓰고, 지금 시작할지와 돌릴 시나리오의 순서를 정한다
//   settle     확인한 커밋과 남은 시나리오, 시나리오마다의 결과를 다음 실행이 읽을 파일로 남긴다
//   issues     틀린 시나리오를 이슈로 알린다
//
// 설계와 상태를 artifact 에 두는 까닭은 infra/local/README.md 의 "GitHub Actions 에서 한 번 돌리기" 가 갖는다.
import { execFileSync, spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import {
  appendFileSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";

import { SOURCE_ROOT } from "../../../infra/local/shared/config.ts";
import { readQualityBundles } from "../../../infra/local/shared/quality-bundles.ts";
import {
  changedFiles,
  chooseScenarios,
  parseScenario,
  touches,
  type Scenario,
} from "../../dev/regress/scenario.ts";
import { githubApi } from "../browser/browser-ci.mjs";
import { publishFailure } from "../browser/e2e-ci.mjs";
import { isDoc } from "../select/docs-only.ts";
import {
  ALLOWED_SCENARIOS,
  MAIN_EVENTS,
  fromMain,
  isPause,
  publicStop,
  pullCommit,
  type MainResult,
} from "./model-regress.ts";

const WORKFLOW = ".github/workflows/model-regress.yml";
export const STATE_NAME = "model-regress-state";

/** 머지된 뒤의 실행은 앞 실행이 시작된 지 이만큼 지나야 다시 시작한다(사용자 결정 2026-12-28). */
export const INTERVAL_MS = 2 * 60 * 60_000;
/** 정기 검사가 입력이 그대로여도 다시 확인하는 때다. 같은 이름의 모델이 밖에서 달라지는 것을 잡는다. */
export const RECHECK_MS = 7 * 24 * 60 * 60_000;

// ---------- 시나리오의 입력 ----------

/**
 * 모든 시나리오의 실행에 닿는 경로 앞머리다. 어떤 시나리오의 `paths` 에 있어도 나머지 시나리오의 입력에서 빠지지 않게 여기 적는다.
 */
export const COMMON_INPUTS: readonly string[] = [
  // 스택과, 답하는 모델과 판단 모델의 이름과 추론 강도다. Claude Code 의 버전이 별칭 `sonnet` 의 실제 모델을 정한다
  "infra/local/",
  // 에이전트 profile 의 틀과 plugin 이다
  "hermes/",
  // 공통 지침의 절과 도구 설명이다
  "instructions/",
  // 대화 처리, 실행 기록, 지침 조립, 도구 선언, 설정처럼 여러 시나리오가 함께 지나는 서버 코드다
  "backend/core/src/main/",
];

/** 비서의 답에 닿지 않는 것이 분명한 파일이다. 문서와 테스트, 평가가 거치지 않는 화면이다. 여기 없으면 모르는 파일로 본다. */
const unrelated = (file: string) =>
  isDoc(file) ||
  /(?:^|\/)(?:tests?|testFixtures)\/|\.test\.ts$|^web\/src\//.test(file);

/**
 * 시나리오마다 입력의 값이다. 모델 설정, 비서가 받는 글, 코드, 문항과 통과 기준 가운데 하나라도 바뀌면 달라진다.
 * 걸린 파일은 `--changed` 와 같은 함수로 고른다. 여기서 도는 시나리오에 걸리지 않는 파일은 영향을 알 수 없어 모든 시나리오에 넣는다.
 * 다른 시나리오의 문항 파일만 뺀다. `tree` 는 `git ls-tree -r` 의 줄이다. 줄마다 파일의 이름과 내용의 해시가 있다.
 */
export function inputValues(
  scenarios: Scenario[],
  tree: string[],
): Map<string, string> {
  const files = tree.map((line) => ({
    line,
    file: line.slice(line.indexOf("\t") + 1),
  }));
  const allowed = scenarios.filter(({ name }) =>
    ALLOWED_SCENARIOS.includes(name),
  );
  const questions = new Set(scenarios.flatMap(({ sources }) => sources));
  const unknown = (file: string) =>
    !questions.has(file) && !allowed.some((it) => touches(it, [file]));
  const common = new Set(
    files.filter(
      ({ file }) =>
        !unrelated(file) &&
        (COMMON_INPUTS.some((prefix) => file.startsWith(prefix)) ||
          unknown(file)),
    ),
  );
  return new Map(
    allowed.map((scenario) => {
      const hash = createHash("sha256");
      for (const it of files)
        if (common.has(it) || touches(scenario, [it.file]))
          hash.update(`${it.line}\0`);
      return [scenario.name, hash.digest("hex")];
    }),
  );
}

/** 그 checkout 의 시나리오다. 실행하지 않고 묶음 파일만 읽는다. */
const scenariosIn = (root: string): Scenario[] =>
  [...readQualityBundles(root).scenarios].map(([name, { text, sources }]) =>
    parseScenario(name, text, sources),
  );

const git = (root: string, ...args: string[]) =>
  execFileSync("git", args, {
    cwd: root,
    encoding: "utf-8",
    maxBuffer: 64 * 1024 * 1024,
    stdio: ["ignore", "pipe", "ignore"],
  });

export const inputsIn = (root: string) =>
  inputValues(
    scenariosIn(root),
    git(root, "ls-tree", "-r", "-z", "HEAD").split("\0").filter(Boolean),
  );

// ---------- 상태 ----------

/** 시나리오 하나를 끝까지 확인한 결과다. 틀렸으면 `pass` 가 없다. */
export type Result = {
  /** 돌았을 때의 입력의 값이다 */
  value: string;
  environment?: { cause: string; count: number; notice: string };
  pass?: { commit: string; models: string[]; count: number; at: string };
};
export type Results = Record<string, Result>;

/**
 * `commit` 까지 바뀐 것 가운데 `pending` 만 아직 확인하지 않았다는 뜻이다.
 * 정기 검사가 끝내지 못한 재확인도 `pending` 에 남아 다음 정기 검사를 기다린다.
 */
export type State = {
  startedAt: string;
  commit: string;
  pending: string[];
  results: Results;
};

const isCommit = (value: unknown) => /^[0-9a-f]{40}$/.test(String(value));

// 한두 번의 일시 장애에는 재시도 기회를 주고 세 번째부터 같은 입력의 반복 비용을 막는다.
const PAUSE_AFTER = 3;
const stackCause = (reason?: string) =>
  reason && publicStop(reason).startsWith("스택을 띄우지 못했다(")
    ? reason
    : undefined;

function validEnvironment(it: Result) {
  const env = it.environment;
  return (
    env === undefined ||
    (env &&
      !it.pass &&
      (env.cause === "환경 문제" || !!stackCause(env.cause)) &&
      Number.isInteger(env.count) &&
      env.count > 0 &&
      env.count <= PAUSE_AFTER &&
      /^\d+:\d+$/.test(env.notice))
  );
}

/** 모양이 다른 결과와 허용 목록에서 빠진 시나리오의 결과는 버린다. 버린 시나리오는 다시 돈다. */
const parseResults = (raw: object): Results =>
  Object.fromEntries(
    Object.entries(raw as Results).filter(
      ([name, it]) =>
        ALLOWED_SCENARIOS.includes(name) &&
        /^[0-9a-f]{64}$/.test(it?.value) &&
        validEnvironment(it) &&
        (it.pass === undefined ||
          (isCommit(it.pass.commit) &&
            Array.isArray(it.pass.models) &&
            Number.isInteger(it.pass.count) &&
            !Number.isNaN(Date.parse(it.pass.at)))),
    ),
  );

/** 모양이 다르면 상태가 없는 것으로 본다. 그러면 허용한 시나리오를 모두 다시 확인한다. */
export function parseState(text: string): State | undefined {
  try {
    const { startedAt, commit, pending, results } = JSON.parse(text) as State;
    if (
      Number.isNaN(Date.parse(startedAt)) ||
      !isCommit(commit) ||
      !Array.isArray(pending) ||
      typeof results !== "object" ||
      results === null
    )
      return undefined;
    return {
      startedAt,
      commit,
      // 그 사이 허용 목록에서 빠진 시나리오는 돌리지 않는다
      pending: pending.filter((name) => ALLOWED_SCENARIOS.includes(name)),
      results: parseResults(results),
    };
  } catch {
    return undefined;
  }
}

/** 지난번에 남은 것이 먼저고 새로 걸린 것이 뒤다. 새 머지가 이어져도 남은 시나리오가 밀리지 않는다. */
export const nextQueue = (pending: string[], touched: string[]): string[] => [
  ...new Set([...pending, ...touched]),
];

/** 그대로 써도 되는 앞 결과다. 입력이 같고 정한 횟수를 모두 통과한 것만 준다. */
export const reusable = (
  result: Result | undefined,
  value: string | undefined,
  repeat: number | undefined,
): Result["pass"] =>
  result?.pass && result.value === value && result.pass.count === repeat
    ? result.pass
    : undefined;

/** 통과한 지 이레가 넘었는지다. 통과하지 않았으면 거짓이다. */
const stale = (pass: Result["pass"], now: number) =>
  now - Date.parse(pass?.at ?? "") > RECHECK_MS;

/** 사람이 고른 PR 에 쓸 앞 결과다. 이레가 넘은 통과는 쓰지 않고 다시 돌린다. */
export function reusableForPull(
  result: Result | undefined,
  value: string | undefined,
  repeat: number | undefined,
  now: number,
): Result["pass"] {
  const pass = reusable(result, value, repeat);
  return stale(pass, now) ? undefined : pass;
}

/** 정기 검사가 더 돌 시나리오다. */
type Daily = { changed: string[]; old: string[] };

/**
 * 입력이 달라졌는데 아직 돌지 않은 것(`changed`)과, 통과한 지 이레가 넘은 것을 오래된 순서로(`old`) 고른다.
 * 틀린 것은 입력이 그대로면 다시 돌지 않는다. 열린 이슈가 이미 알린다.
 */
export function dailyQueue(
  results: Results,
  values: ReadonlyMap<string, string>,
  now: number,
): Daily {
  const names = [...values.keys()];
  const changed = names.filter(
    (name) => results[name]?.value !== values.get(name),
  );
  const passedAt = (name: string) => Date.parse(results[name].pass!.at);
  const old = names
    .filter((name) => !changed.includes(name) && stale(results[name].pass, now))
    .toSorted((a, b) => passedAt(a) - passedAt(b));
  return { changed, old };
}

/**
 * 이번에 돌 순서(`queue`)와 앞 결과를 그대로 쓸 시나리오(`reused`)다. `daily` 는 정기 검사일 때만 준다.
 * 정기 검사는 남은 것을 종류로 나누지 않고 남은 순서대로 먼저 돈다. 다시 세우면 멈춘 하나가 뒤의 것을 매일 막는다.
 * 머지된 뒤의 실행은 그 재확인을 돌지 않고 `waiting` 으로 넘겨 순서를 지킨다.
 */
export function chooseQueue(
  pending: string[],
  touched: string[],
  passOf: (name: string) => Result["pass"],
  daily?: Daily,
  paused: string[] = [],
): { queue: string[]; reused: string[]; waiting: string[] } {
  const wanted = nextQueue(pending, touched);
  const queue = nextQueue(
    wanted.filter((name) => !passOf(name) || daily?.old.includes(name)),
    daily ? [...daily.changed, ...daily.old] : [],
  );
  return {
    queue: queue.filter((name) => !paused.includes(name)),
    reused: wanted.filter((name) => !queue.includes(name)),
    waiting: nextQueue(
      daily ? [] : pending.filter((name) => passOf(name)),
      paused,
    ),
  };
}

/** 이번에 끝까지 확인한 시나리오의 결과를 앞 결과에 덮는다. 틀린 시나리오는 앞의 통과도 지운다. */
export function settledResults(
  before: Results,
  values: ReadonlyMap<string, string>,
  result: MainResult | null,
  commit: string,
  at: string,
): Results {
  const results = { ...before };
  for (const name of result?.finished ?? []) {
    const value = values.get(name);
    if (value === undefined) continue;
    const pass = result?.passed.find(({ scenario }) => scenario === name);
    results[name] = {
      value,
      ...(pass
        ? { pass: { commit, models: pass.models, count: pass.count, at } }
        : {}),
    };
  }
  return results;
}

/**
 * 이번에 끝내지 못한 시나리오를 다음에 돌 순서다. 맨 앞의 것을 맨 뒤로 보낸다.
 * 혼자 시간 상한을 넘기는 시나리오가 늘 맨 앞에서 뒤의 것을 막지 않게 한다.
 */
export function leftover(queue: string[], finished: string[]): string[] {
  const rest = queue.filter((name) => !finished.includes(name));
  return [...rest.slice(1), ...rest.slice(0, 1)];
}

/**
 * 지금 시작하지 않을 까닭이다. 시작해도 되면 undefined 다. `human` 은 사람이 시작한 실행이 돌거나 기다릴 때 참이다.
 * 하루 한 번의 정기 검사(`daily`)는 두 시간 간격을 보지 않는다. 머지가 잦은 날에도 빠지지 않게 한다.
 */
export function reasonToWait(
  state: State | undefined,
  queue: string[],
  human: boolean,
  now: number,
  daily = false,
): string | undefined {
  if (queue.length === 0) return "새로 돌 시나리오가 없다";
  if (!daily && state && now - Date.parse(state.startedAt) <= INTERVAL_MS)
    return "앞 실행이 시작된 지 두 시간이 넘지 않았다";
  // 함께 기다리면 GitHub 이 먼저 기다리던 쪽을 취소한다
  return human ? "사람이 시작한 실행이 돌거나 기다린다" : undefined;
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
    if (MAIN_EVENTS.includes(run.event) && run.path.split("@")[0] === WORKFLOW)
      return found!.id;
  }
  return undefined;
}

/** 이슈용 공개 줄에서 시나리오와 정해진 분류만 읽는다. 문항명과 모델은 상태에 넣지 않는다. */
const environmentName = (line: string) =>
  /^- ([^/]+)\/.+?: 통과 \d+\/\d+, (?:[^()]*?, )?환경 문제 \d+번(?:, | \(|$)/.exec(
    line,
  )?.[1];

const belongsTo = (line: string, name: string) =>
  line.startsWith(`- ${name}/`) || line.startsWith(`- 못 돌린 문항: ${name}/`);

/** 취소나 한도로 일부 결과만 오면 실제로 돌았다는 기록이 있는 차례만 갱신한다. */
function attempted(queue: string[], result: MainResult | null) {
  if (!result) return [];
  if (stackCause(result.stopped)) return queue.slice(0, 1);
  return queue.filter(
    (name) =>
      result.finished.includes(name) ||
      result.unjudged?.some((line) => belongsTo(line, name)),
  );
}

/** 스택이 시작되지 않으면 첫 차례에만 실패를 센다. 뒤에서 기다리던 시나리오까지 쉬게 하지 않는다. */
export function recordEnvironment(
  before: Results,
  values: ReadonlyMap<string, string>,
  queue: string[],
  result: MainResult | null,
  run: string,
): Results {
  const results = { ...before };
  const stack = stackCause(result?.stopped);
  const affected = new Set(result?.unjudged?.map(environmentName));
  for (const name of attempted(queue, result)) {
    const old = before[name];
    if (old?.environment) delete results[name];
    const value = values.get(name);
    // 뒤 차례의 한도나 취소는 이미 확인한 환경 오류를 무효로 만들지 않는다.
    if (!value || !result || result.finished.includes(name)) continue;
    const cause = stack ?? (affected.has(name) ? "환경 문제" : undefined);
    if (!cause) continue;
    const prior =
      old?.value === value && old.environment?.cause === cause
        ? old.environment
        : undefined;
    const count = (prior?.count ?? 0) + 1;
    results[name] = {
      value,
      environment: {
        cause,
        count,
        notice: prior && count < PAUSE_AFTER ? prior.notice : run,
      },
    };
  }
  return results;
}

type Post = { user?: { login: string }; body?: string };
type OpenIssue = Post & {
  number: number;
  state: string;
  pull_request?: unknown;
};

/** 실패한 작업만 다시 돌려도 실행 번호는 같다. 같은 실행의 다른 시나리오나 원인은 따로 알린다. */
function noticeKey(name: string, result: Result) {
  const { notice, cause, count } = result.environment!;
  const run = notice.split(":")[0];
  return createHash("sha256")
    .update(
      JSON.stringify([run, name, result.value, cause, count === PAUSE_AFTER]),
    )
    .digest("hex");
}

/** 상태를 먼저 올리므로 이슈 등록이 실패했을 수 있다. 열린 이슈에 자동 실행이 남긴 표시가 있어야만 이어 센다. */
export async function openNotices(
  api: ReturnType<typeof githubApi>,
  repository: string,
) {
  const prefix = `repos/${repository}/issues`;
  const open = (await api(
    "GET",
    `${prefix}?state=open&labels=${encodeURIComponent(ISSUE.label)}&per_page=100`,
  )) as OpenIssue[];
  const notices = new Set<string>();
  const collect = (post: Post) => {
    if (post.user?.login !== "github-actions[bot]") return;
    for (const match of (post.body ?? "").matchAll(
      /<!-- model-regress-environment:([0-9a-f]{64}) -->/g,
    ))
      notices.add(match[1]);
  };
  const marker = `<!-- model-regress-failure:${createHash("sha256").update("(실행)").digest("hex")} -->`;
  for (const issue of open) {
    if (
      issue.state !== "open" ||
      issue.pull_request ||
      !Number.isSafeInteger(issue.number) ||
      issue.user?.login !== "github-actions[bot]" ||
      !issue.body?.includes(marker)
    )
      continue;
    collect(issue);
    const comments = (await api(
      "GET",
      `${prefix}/${issue.number}/comments?per_page=100`,
    )) as Post[];
    comments.forEach(collect);
  }
  return notices;
}

/** 이슈 종료, 입력 변경, 조회 실패 때는 앞 횟수도 지우고 다시 확인한다. */
export async function pausedScenarios(
  results: Results,
  values: ReadonlyMap<string, string>,
  api: ReturnType<typeof githubApi>,
  repository: string,
) {
  const names = Object.keys(results).filter(
    (name) => results[name].environment,
  );
  if (!names.length) return [];
  const notices = await openNotices(api, repository).catch(
    () => new Set<string>(),
  );
  return names.filter((name) => {
    const { value, environment } = results[name];
    if (
      value !== values.get(name) ||
      !notices.has(noticeKey(name, results[name]))
    ) {
      delete results[name];
      return false;
    }
    return environment!.count === PAUSE_AFTER;
  });
}

export type Failure = { name: string; lines: string[] };

/** 이슈로 알릴 실패다. 모델 한도와 시간 상한에서 멈춘 것은 넣지 않는다. */
export function reportable(
  result: MainResult | null,
  job: string,
  results: Results = {},
  queue: string[] = [],
  stateSaved = true,
  sent: ReadonlySet<string> = new Set(),
): Failure[] {
  // 결과 없이 끝난 실행이다. 취소는 실패가 아니다
  if (!result && job === "cancelled") return [];
  const stopped = result ? result.stopped : publicStop("");
  const notices: string[] = [];
  const repeated = new Set<string>();
  for (const name of attempted(queue, result)) {
    const env = results[name]?.environment;
    if (!env) continue;
    const key = noticeKey(name, results[name]);
    if (env.count === 1 && !sent.has(key)) {
      notices.push(`<!-- model-regress-environment:${key} -->`);
      continue;
    }
    repeated.add(name);
    if (stateSaved && env.count === PAUSE_AFTER && !sent.has(key))
      notices.push(
        `<!-- model-regress-environment:${key} -->`,
        `- ${name}: ${env.cause} 연속 ${PAUSE_AFTER}회로 자동 검사를 쉽니다. 입력이 달라지거나 이 이슈를 닫으면 다시 시작합니다.`,
      );
  }
  const remaining = (result?.unjudged ?? []).filter(
    (line) => ![...repeated].some((name) => belongsTo(line, name)),
  );
  const duplicate =
    repeated.size > 0 &&
    (stackCause(stopped) ||
      (stopped?.startsWith("회귀 실행기가 멈췄다.") && remaining.length === 0));
  const halted = [
    ...(stopped && !isPause(stopped) && !duplicate
      ? [`- 까닭: ${publicStop(stopped)}`]
      : []),
    ...remaining,
    ...notices,
  ];
  return [
    ...(result?.failures ?? []).map(({ scenario, lines }) => ({
      name: scenario,
      lines,
    })),
    ...(halted.length > 0 ? [{ name: "(실행)", lines: halted }] : []),
  ];
}

export const ISSUE = {
  id: "model-regress",
  label: "실제 모델 실패",
  description: "main 에서 저절로 돈 실제 모델 회귀에서 발견한 실패",
  handling:
    "이 이슈는 main 에서 저절로 돈 실제 모델 회귀의 실패다. 같은 시나리오를 로컬 스택에서 돌려 까닭을 본다. 고치거나, 고치지 않는 까닭을 적어 닫는다. 시나리오에 걸린 파일이 다시 바뀌면 다시 돈다. `(실행)` 이슈의 시나리오는 파일이 바뀌지 않아도 다음 실행이나 다음 정기 검사에서 다시 돈다. 같은 환경 문제가 세 번 이어지면 입력이 달라지거나 이 이슈를 닫을 때까지 해당 시나리오만 쉰다.",
};

const required = (key: string): string => {
  const value = process.env[key];
  if (!value) throw new Error(`${key} 가 없다`);
  return value;
};

const output = (key: string, value: string | number | boolean) =>
  appendFileSync(required("GITHUB_OUTPUT"), `${key}=${value}\n`);

const readResult = () =>
  JSON.parse(process.env.RESULT || "null") as MainResult | null;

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

/** 앞 결과를 쓴 시나리오를 요약에 적을 줄이다. */
const reusedLine = (name: string, pass: NonNullable<Result["pass"]>) =>
  `- 앞 결과를 씀: \`${name}\` 커밋 \`${pass.commit}\`, ${pass.at}, 모델 ${pass.models.join(", ") || "모름"}, 문항마다 ${pass.count}/${pass.count}`;

function show(lines: string[]): void {
  const text = [...lines, ""].join("\n");
  console.log(text);
  appendFileSync(required("GITHUB_STEP_SUMMARY"), text);
}

const readState = (): State | undefined => {
  const file = required("STATE_FILE");
  return existsSync(file) ? parseState(readFileSync(file, "utf-8")) : undefined;
};

/** 고정한 PR 커밋에서 그 시나리오의 앞 결과를 쓸 수 있는지 본다. 파일만 읽고 PR 의 코드를 돌리지 않는다. */
function reusableInPull(state: State, name: string, sha: string) {
  try {
    const root = join(mkdtempSync(join(tmpdir(), "model-regress-")), "pull");
    git(SOURCE_ROOT, "fetch", "--no-tags", "origin", sha);
    git(SOURCE_ROOT, "worktree", "add", "--detach", root, sha);
    const repeat = scenariosIn(root).find((it) => it.name === name)?.repeat;
    return reusableForPull(
      state.results[name],
      inputsIn(root).get(name),
      repeat,
      Date.now(),
    );
  } catch {
    // PR 의 글이 오류에 섞일 수 있어 내용은 적지 않는다. 값을 모르면 앞 결과를 쓰지 않는다
    console.log("PR 의 입력을 읽지 못해 앞 결과를 쓰지 않는다");
    return undefined;
  }
}

/** 사람이 고른 PR 이다. main 에서 저절로 돈 앞 결과와 입력이 같고 이레가 넘지 않았으면 시작하지 않는다. 이 실행의 결과는 상태에 적지 않는다. */
async function planPull(): Promise<void> {
  const sha = await pullCommit();
  const name = required("SCENARIO");
  const state = readState();
  const pass =
    process.env.FORCE === "true" || !state
      ? undefined
      : reusableInPull(state, name, sha);
  show(
    pass
      ? [
          reusedLine(name, pass),
          `- 고른 커밋 \`${sha}\` 의 입력이 그대로라 모델을 부르지 않았다`,
        ]
      : ["- 판정: 시작한다"],
  );
  output("start", pass === undefined);
}

async function plan(): Promise<void> {
  if (!fromMain()) return planPull();
  const head = required("GITHUB_SHA");
  const daily = process.env.GITHUB_EVENT_NAME === "schedule";
  const now = Date.now();
  const state = readState();
  // 옛 실행을 다시 돌린 것이다. 더 새 커밋까지 본 상태를 되돌리지 않는다
  const outdated =
    state !== undefined &&
    state.commit !== head &&
    isAncestor(head, state.commit);
  // 확인한 커밋을 모르면 허용한 시나리오를 모두 한 번 확인한다
  const known = state !== undefined && isAncestor(state.commit, head);
  const scenarios = scenariosIn(SOURCE_ROOT);
  const touched = known
    ? chooseScenarios(scenarios, {
        names: null,
        changed: changedFiles(state.commit),
        withHuman: false,
        resetDb: false,
      }).chosen.map(({ name }) => name)
    : outdated
      ? []
      : [...ALLOWED_SCENARIOS];
  const results = state?.results ?? {};
  const values = inputsIn(SOURCE_ROOT);
  const paused = await pausedScenarios(
    results,
    values,
    githubApi(required("GH_TOKEN")),
    required("GITHUB_REPOSITORY"),
  );
  const passOf = (name: string) =>
    reusable(
      results[name],
      values.get(name),
      scenarios.find((it) => it.name === name)?.repeat,
    );
  const { queue, reused, waiting } = chooseQueue(
    state?.pending ?? [],
    touched.filter((name) => ALLOWED_SCENARIOS.includes(name)),
    passOf,
    daily ? dailyQueue(results, values, now) : undefined,
    paused,
  );
  const { workflow_runs: humans } = (await githubApi(required("GH_TOKEN"))(
    "GET",
    `repos/${required("GITHUB_REPOSITORY")}/actions/workflows/model-regress.yml/runs?event=workflow_dispatch&per_page=20`,
  )) as { workflow_runs: Run[] };
  const human = humans.some(({ status }) => status !== "completed");
  const wait = outdated
    ? "더 새 커밋을 이미 확인했다"
    : reasonToWait(state, queue, human, now, daily);
  const excluded = touched.filter((name) => !ALLOWED_SCENARIOS.includes(name));
  show([
    `- 판정: ${wait ?? "시작한다"}`,
    `- 확인한 커밋: ${state?.commit ?? "없음"}`,
    `- 돌 차례: ${queue.join(", ") || "없음"}`,
    ...reused.map((name) => reusedLine(name, passOf(name)!)),
    `- 걸렸지만 허용 목록에 없어 돌지 않는 시나리오: ${excluded.join(", ") || "없음"}`,
  ]);
  output("start", wait === undefined);
  output("queue", queue.join(" "));
  output("waiting", waiting.join(" "));
  output("results", JSON.stringify(results));
  output("started_at", new Date(now).toISOString());
  output("attempt", required("GITHUB_RUN_ATTEMPT"));
}

function settle(): void {
  const file = required("STATE_FILE");
  const commit = required("GITHUB_SHA");
  const startedAt = required("STARTED_AT");
  const result = readResult();
  const values = inputsIn(SOURCE_ROOT);
  const queue = required("QUEUE").split(" ");
  const before = recordEnvironment(
    JSON.parse(required("RESULTS")) as Results,
    values,
    queue,
    result,
    `${process.env.GITHUB_RUN_ID}:${process.env.GITHUB_RUN_ATTEMPT}`,
  );
  const state: State = {
    startedAt,
    commit,
    // 재확인은 정기 검사에서만 돈다. 머지된 뒤에도 도는 나머지보다 앞에 두어 멈추는 것에 막히지 않게 한다
    pending: [
      ...(process.env.WAITING ?? "").split(" ").filter(Boolean),
      ...leftover(queue, result?.finished ?? []),
    ],
    results: settledResults(before, values, result, commit, startedAt),
  };
  mkdirSync(dirname(file), { recursive: true });
  writeFileSync(file, JSON.stringify(state) + "\n");
  console.log(`남은 시나리오: ${state.pending.join(", ") || "없음"}`);
}

async function issues(): Promise<void> {
  if (!fromMain() || process.env.GITHUB_REF !== "refs/heads/main")
    throw new Error("main 에서 저절로 시작한 실행에서만 실패 이슈를 등록한다");
  const api = githubApi(required("GH_TOKEN"));
  const context = {
    repository: required("GITHUB_REPOSITORY"),
    runId: required("GITHUB_RUN_ID"),
    attempt: required("GITHUB_RUN_ATTEMPT"),
    serverUrl: required("GITHUB_SERVER_URL"),
  };
  const commit = `- 커밋: \`${required("GITHUB_SHA")}\``;
  const sent =
    context.attempt === "1"
      ? new Set<string>()
      : await openNotices(api, context.repository).catch(
          () => new Set<string>(),
        );
  for (const { name, lines } of reportable(
    readResult(),
    required("JOB_RESULT"),
    readState()?.results,
    required("QUEUE").split(" "),
    process.env.STATE_SAVED === "true",
    sent,
  ))
    await publishFailure(name, api, context, ISSUE, [commit, ...lines]);
}

if (import.meta.main) {
  const steps = new Map(Object.entries({ previous, plan, settle, issues }));
  const step = steps.get(process.argv[2] ?? "");
  if (!step) throw new Error("previous, plan, settle, issues 중 하나를 준다");
  await step();
}
