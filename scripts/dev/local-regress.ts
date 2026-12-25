#!/usr/bin/env node
// 로컬 실제 검증 스택에서 시나리오를 실제 모델로 돌리고, 칸마다 통과 횟수와 비용을 남긴다.
// 시나리오는 기능의 품질 묶음에서 읽는다. 형식과 쓰는 법은 infra/local/README.md 가 갖는다.
//
//   node scripts/dev/local-regress.ts                      # 사람 없이 도는 시나리오 전체
//   node scripts/dev/local-regress.ts --scenario chat-today-date --repeat 1
//   node scripts/dev/local-regress.ts --changed            # 바꾼 파일에 걸린 시나리오만(PR 열기 전)
//   node scripts/dev/local-regress.ts --with-human         # 사람 계정 칸도 돈다. 사람 단계 앞에서 멈춰 기다린다
//   node scripts/dev/local-regress.ts schedule install     # 맥에서 밤마다 사람 없이 도는 칸 전체를 돌린다(launchd)
//   node scripts/dev/local-regress.ts --slot a ...          # 슬롯 a 의 스택에 돈다. 없으면 기본 슬롯이고, 연결된 워크트리에서는 멈춘다
//
// 이 명령을 무거운 검사 대기열(orch slot heavy)로 감싸지 않는다. 스택을 다시 띄우는 구간만 스스로 대기열을 거치고,
// 모델의 답을 기다리는 동안에는 자리를 쥐지 않는다. 대신 평가는 이 머신에서 한 번에 한 건만 돈다(EVAL_LOCK).
//
// 결과는 저장소 밖 결과 자리에 실행마다 남기고, 직전 실행과 비교해 새로 실패한 칸을 맨 위에 보인다.
// 답 본문, 토큰, 개인 정보는 남기지 않는다. 평가 API 가 주는 판정 코드, 실행 오류 코드, 도구 수, 토큰 수, 모델 이름만 남긴다.
import { spawnSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { homedir, tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { createInterface } from "node:readline/promises";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";

import {
  CONTAINER_PREFIX,
  dataPaths,
  DATA_ROOT,
  EVAL_LOCK,
  SLOT,
} from "../../infra/local/shared/config.ts";
import {
  BASE_URL,
  EVALUATION_PROFILE,
  EVALUATION_USER_TIMEOUT_MS,
  LocalApiError,
  adminToken,
  call,
  evaluationToken,
  requestEvaluationUser,
} from "../../infra/local/shared/api.ts";
import {
  acquireLockInTurn,
  ensureModelRoute,
  fosMcpState,
  pinnedModelProblem,
  modelRouteProblem,
  shareWithEvaluationUser,
  writeBundles,
} from "../../infra/local/local-stack.ts";
import { readQualityBundles } from "../../infra/local/shared/quality-bundles.ts";
import {
  BlockCallError,
  callRequestBlock,
  type ProxyCall,
} from "../../infra/local/shared/request-block.ts";
import type { BlockReport } from "../../infra/local/docker/request-block.ts";
import type { EvalView, ItemUsage } from "./run-eval.ts";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
export const RESULT_ROOT =
  process.env.FOS_LOCAL_REGRESS_HOME ??
  join(homedir(), ".local/share/fos-assistant/regress");
/** 붙인 연결을 떼는 요청을 거듭 보내는 횟수다. Hermes 가 바쁘면 한 번에 떼지 못한다. */
const DETACH_TRIES = 3;
const POLL_MS = 5_000;
/** 시나리오 한 번의 기다림 상한이다. 묶음의 문항 상한이 먼저 끊으므로 넉넉히 둔다. */
const RUN_WAIT_MS = 60 * 60_000;
export const DEFAULT_REPEAT = 3;

/**
 * 결과 폴더 이름이다. 시각 뒤에 슬롯 이름을 붙인다.
 * 두 슬롯이 같은 밀리초에 시작하면 시각만으로는 한 보고서가 다른 보고서를 덮는다(실측). 시각이 앞이라 이름순이 시간순이다.
 */
export function resultDirName(startedAt: string, slot: string): string {
  const stamp = startedAt.replace(/[:.]/g, "-");
  return slot === "default" ? stamp : `${stamp}-${slot}`;
}
const PLIST_LABEL = "com.fos-assistant.local-regress";
const MCP_WAIT_MS = 8 * 60_000;

class RegressError extends Error {}

/** 붙인 가짜 플러그인을 다 떼지 못했다. 다음 시나리오가 그 도구를 받으므로 남은 시나리오를 멈춘다. */
export class LeftoverError extends RegressError {}

/** 요청 막기를 켠 채 두었다. 남은 시나리오까지 막히고, 끄면 아직 도는 일의 요청이 나갈 수 있어 멈춘다. */
export class BlockLeftError extends RegressError {}

/** 시나리오 파일의 모양이다. `bundle` 은 품질 묶음 형식 그대로이고, `useBundle` 은 운영 묶음 id 다. */
export type Scenario = {
  name: string;
  title: string;
  repeat: number;
  /** 반복 사이에 기다리는 분. 실제 사이트를 짧은 시간에 거듭 열어 계정이 잠기지 않게 한다 */
  intervalMinutes: number;
  human: boolean;
  humanSteps: string[];
  paths: string[];
  sources: string[];
  bundleId: string | null;
  disabled: string | null;
  /** 반복마다 `reset-db` 로 비운 뒤 평가 사용자와 profile 을 새로 만들고 곧바로 돈다. 로컬 데이터를 지우므로 `--reset-db` 일 때만 돈다 */
  freshProfile: boolean;
  /** 이 시나리오를 도는 동안만 평가 사용자의 전문 에이전트에 붙일 플러그인 id 다. 로컬 스택의 가짜 플러그인만 적는다 */
  connectors: string[];
  /** 도는 동안 브라우저 밖으로 나가지 않게 막을 주소의 패턴이다. 비어 있으면 막지 않는다 */
  blockRequests: string[];
  /** 사람 계정으로 돌릴 문항. `human` 시나리오가 로컬 묶음을 적었을 때만 있다 */
  questions: HumanQuestion[];
};

/** 사람 계정 실행기가 보낼 문항이다. 묶음 문항의 차례 글과 기대만 쓴다. */
export type HumanQuestion = {
  id: string;
  turns: string[];
  expect: Record<string, unknown>;
};

export function parseScenario(
  name: string,
  text: string,
  sources: string[] = [],
): Scenario {
  const raw = JSON.parse(text) as Record<string, unknown>;
  const bundle = raw.bundle as { id?: unknown } | undefined;
  const bundleId =
    typeof bundle?.id === "string"
      ? bundle.id
      : typeof raw.useBundle === "string"
        ? raw.useBundle
        : null;
  const disabled = typeof raw.disabled === "string" ? raw.disabled : null;
  if (bundleId === null && disabled === null)
    throw new RegressError(
      `${name}: bundle 이나 useBundle 이 없으면 disabled 까닭을 적는다`,
    );
  if (bundle && !String(bundle.id).startsWith("local-"))
    throw new RegressError(`${name}: 로컬 묶음 id 는 local- 로 시작한다`);
  const repeat = raw.repeat === undefined ? DEFAULT_REPEAT : Number(raw.repeat);
  if (!Number.isInteger(repeat) || repeat < 1)
    throw new RegressError(`${name}: repeat 는 1 이상의 정수다`);
  const intervalMinutes =
    raw.intervalMinutes === undefined ? 0 : Number(raw.intervalMinutes);
  if (!Number.isFinite(intervalMinutes) || intervalMinutes < 0)
    throw new RegressError(`${name}: intervalMinutes 는 0 이상이다`);
  const human = raw.human === true;
  if (human && !bundle && disabled === null)
    throw new RegressError(
      `${name}: 사람 계정 시나리오는 로컬 묶음(bundle)으로 적는다. 운영 묶음은 평가 사용자로만 돈다`,
    );
  const questions: HumanQuestion[] =
    human && bundle ? humanQuestions(name, bundle) : [];
  return {
    name,
    title: typeof raw.title === "string" ? raw.title : name,
    repeat,
    intervalMinutes,
    human,
    humanSteps: Array.isArray(raw.humanSteps) ? raw.humanSteps.map(String) : [],
    paths: Array.isArray(raw.paths) ? raw.paths.map(String) : [],
    sources,
    bundleId,
    disabled,
    freshProfile: raw.freshProfile === true,
    connectors: Array.isArray(raw.connectors) ? raw.connectors.map(String) : [],
    blockRequests: blockPatterns(name, raw.blockRequests),
    questions,
  };
}

/**
 * 호스트 뒤에 경로가 있고 `*` 로 끝나는 패턴이다. 주소 전체와 견주므로 이 꼴이 아니면 `/` 나 질의가 붙은 요청을 놓친다.
 * 브라우저는 호스트를 소문자와 punycode 로, 경로를 percent 인코딩으로 바꿔 보내므로 호스트의 대문자와 ASCII 밖의 글자도 받지 않는다.
 */
const BLOCK_PATTERN =
  /^(?=[!-~]+$)(?:https?:\/\/[^/?#A-Z]+|\*(?::\/\/)?[^/?#A-Z]*)\/(?!\/).*\*$/;

/** 막을 주소의 패턴이다. 잘못 적은 값을 넘기면 막지 않은 채 돌게 되므로 거절한다. */
function blockPatterns(name: string, raw: unknown): string[] {
  if (raw === undefined) return [];
  if (
    !Array.isArray(raw) ||
    raw.length === 0 ||
    !raw.every((it) => typeof it === "string" && BLOCK_PATTERN.test(it))
  )
    throw new RegressError(
      `${name}: blockRequests 는 https:// 나 * 로 시작하고, 호스트 뒤에 경로가 있으며 * 로 끝나는 주소 패턴을 하나 이상 적는다(예: https://order.example.test/*). 호스트는 소문자로, 한글은 브라우저가 보내는 대로 인코딩해 적는다(도메인은 punycode, 경로는 %EC%9E%A5 꼴)`,
    );
  return raw;
}

/** 묶음 문항에서 사람 계정 실행기가 쓰는 차례 글과 기대를 꺼낸다. 차례 동작과 카드 누르기는 사람이 하므로 받지 않는다. */
function humanQuestions(
  name: string,
  bundle: { questions?: unknown },
): HumanQuestion[] {
  const list = Array.isArray(bundle.questions) ? bundle.questions : [];
  return list.map((question: Record<string, unknown>) => {
    const turns = Array.isArray(question.turns) ? question.turns : [];
    if (
      turns.some(
        (turn: Record<string, unknown>) =>
          typeof turn.text !== "string" ||
          Object.keys(turn).some((key) => key !== "text"),
      )
    )
      throw new RegressError(
        `${name}: 사람 계정 문항 ${String(question.id)} 의 차례는 text 만 적는다`,
      );
    return {
      id: String(question.id),
      turns: turns.map((turn: { text: string }) => turn.text),
      expect: (question.expect ?? {}) as Record<string, unknown>,
    };
  });
}

export function loadScenarios(): Scenario[] {
  return [...readQualityBundles().scenarios]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([name, { text, sources }]) => parseScenario(name, text, sources));
}

/** 시나리오를 정의하거나 문항을 가져온 파일과 경로 앞머리를 확인한다. */
export function touches(scenario: Scenario, changed: string[]): boolean {
  return changed.some(
    (file) =>
      scenario.sources.includes(file) ||
      scenario.paths.some((prefix) => file.startsWith(prefix)),
  );
}

function changedFiles(base: string): string[] {
  const run = (args: string[]) =>
    spawnSync("git", args, { cwd: ROOT, encoding: "utf-8" })
      .stdout.split("\n")
      .filter(Boolean);
  return [
    ...new Set([
      ...run(["diff", "--name-only", `${base}...HEAD`]),
      ...run(["diff", "--name-only", "HEAD"]),
      ...run(["ls-files", "--others", "--exclude-standard"]),
    ]),
  ];
}

// ---------- 결과 ----------

/** 칸 하나(시나리오의 문항 하나)의 반복 결과다. */
export type Cell = {
  scenario: string;
  question: string;
  runs: number;
  passed: number;
  /** 실행이 실패해 답을 판정하지 않은 횟수다. `runs` 에는 들고 `passed` 에는 들지 않는다. 전 기록에는 없다 */
  errored?: number;
  failures: string[];
  elapsedMs: number;
  executions: number;
  toolCalls: number;
  inputTokens: number;
  outputTokens: number;
  models: string[];
};

export type RunRecord = {
  startedAt: string;
  commit: string;
  cells: Cell[];
  skipped: { scenario: string; reason: string }[];
  /** 실행 실패 때문에 남은 반복을 멈췄을 때만 있다 */
  stopped?: { reason: string; unfinished: string[] };
  /** 요청 막기를 켜고 돈 회차마다 하나다. 막은 것이 없어도 남긴다 */
  blocks?: BlockedRound[];
};

/** 한 회차에서 막은 요청의 경로와 횟수다. 주소의 질의 문자열은 남기지 않는다. */
export type BlockedRound = { scenario: string; round: number } & Pick<
  BlockReport,
  "blocked" | "broken"
>;

/** 연이은 실행 실패를 세고, 남은 반복을 멈춰야 하면 그 까닭을 갖는다. */
export type FailureStreak = { count: number; stop: string | null };

/** `FAILED` 가 이만큼 연이어 나오면 멈춘다. 한도인 것을 알리지 못하고 `FAILED` 로 오는 실패도 있다. */
const STOP_STREAK = 3;

export const newStreak = (): FailureStreak => ({ count: 0, stop: null });

/** 다시 돌려도 같은 까닭으로 실패하는 제공자 쪽 오류 코드와 그 뜻이다. 한 번만 나와도 남은 반복을 멈춘다. */
const PROVIDER_STOPS: Record<string, string> = {
  PROVIDER_BLOCKED: "모델 제공자의 계정이 모두 막혀",
  MODEL_QUOTA_EXHAUSTED: "고른 모델의 사용 한도가 차서",
};

/** 문항 한 번의 실행 오류 코드를 연이은 실패에 더한다. `errored` 가 거짓이면 연이음이 끊긴다. */
function trackFailure(
  streak: FailureStreak,
  codes: string[],
  errored: boolean,
): void {
  const failed = codes.some((code) =>
    ["FAILED", "RUN_FAILED", "HERMES_RUN_FAILED"].includes(code),
  );
  streak.count = errored && failed ? streak.count + 1 : 0;
  const providerStop = codes.find((code) => code in PROVIDER_STOPS);
  if (providerStop)
    streak.stop ??= `${PROVIDER_STOPS[providerStop]}(${providerStop}) 멈췄다`;
  else if (streak.count >= STOP_STREAK)
    streak.stop ??=
      "실행이 연이어 실패해 멈췄다. 모델 제공자의 한도와 상태를 먼저 확인한다";
}

/** 답이 틀린 횟수다. 실행이 실패한 횟수는 넣지 않는다. */
const wrongCount = (cell: Cell) =>
  cell.runs - cell.passed - (cell.errored ?? 0);

const executionFailure = (codes: string[]) => `실행 실패(${codes.join(", ")})`;

/** 판정 결과 없이 실패를 적을 칸이다. `failure` 를 주면 한 번 돈 실패 칸이다. */
function emptyCell(scenario: string, question: string, failure?: string): Cell {
  return {
    scenario,
    question,
    runs: failure ? 1 : 0,
    passed: 0,
    failures: failure ? [failure] : [],
    elapsedMs: 0,
    executions: 0,
    toolCalls: 0,
    inputTokens: 0,
    outputTokens: 0,
    models: [],
  };
}

const cellKey = (cell: { scenario: string; question: string }) =>
  `${cell.scenario}/${cell.question}`;

/** 평가 한 번의 문항들을 칸에 더한다. 건너뛴 문항은 세지 않는다. */
export function addEval(
  cells: Map<string, Cell>,
  scenario: string,
  view: Pick<EvalView, "items">,
  streak: FailureStreak = newStreak(),
): void {
  for (const item of view.items) {
    if (item.status === "SKIPPED") continue;
    const key = cellKey({ scenario, question: item.question });
    const cell = cells.get(key) ?? {
      scenario,
      question: item.question,
      runs: 0,
      passed: 0,
      failures: [],
      elapsedMs: 0,
      executions: 0,
      toolCalls: 0,
      inputTokens: 0,
      outputTokens: 0,
      models: [],
    };
    cell.runs += 1;
    const codes = [...(item.usage?.errorCodes ?? [])];
    // 실행 오류 코드 없이 끝난 실패도 서버의 판정 까닭이 실행 실패면 답이 틀린 것이 아니다
    if (codes.length === 0 && ["RUN_FAILED", "BUSY"].includes(item.reasonCode!))
      codes.push(item.reasonCode!);
    // 서버가 답을 판정한 문항(자식 실행만 실패)은 한도일 수 있는 코드일 때만 실행 실패다. 그 밖은 답이 틀린 것이다
    const judged =
      item.failures.length > 0 &&
      !["RUN_FAILED", "BUSY"].includes(item.reasonCode!);
    const errored =
      item.status !== "PASSED" &&
      codes.length > 0 &&
      (!judged || codes.some((c) => c === "FAILED" || c in PROVIDER_STOPS));
    trackFailure(streak, codes, errored);
    if (item.status === "PASSED") cell.passed += 1;
    else if (errored) {
      cell.errored = (cell.errored ?? 0) + 1;
      cell.failures.push(
        [
          executionFailure(codes),
          ...(judged ? [`판정 ${item.failures.join(", ")}`] : []),
          // 평가 환경이 끊긴 것처럼 서버가 따로 가른 까닭이 실행 오류 코드에 가려지지 않게 함께 남긴다
          ...(!judged &&
          item.reasonCode &&
          item.reasonCode !== "RUN_FAILED" &&
          !codes.includes(item.reasonCode)
            ? [`까닭 ${item.reasonCode}`]
            : []),
        ].join(", "),
      );
    } else {
      const reason =
        item.failures.length > 0
          ? item.failures.join(", ")
          : (item.reasonCode ?? item.status);
      cell.failures.push(
        codes.length > 0 ? `${reason}, 실행 오류(${codes.join(", ")})` : reason,
      );
    }
    cell.elapsedMs += item.elapsedMs;
    const usage: ItemUsage | null | undefined = item.usage;
    if (usage) {
      cell.executions += usage.executions;
      cell.toolCalls += usage.toolCalls;
      cell.inputTokens += usage.inputTokens;
      cell.outputTokens += usage.outputTokens;
      for (const served of usage.served) {
        const model = [served.provider, served.model].filter(Boolean).join("/");
        if (model && !cell.models.includes(model)) cell.models.push(model);
      }
    }
    cells.set(key, cell);
  }
}

/**
 * 이번에 한 번이라도 틀렸고 그 칸의 가장 최근 결과는 모두 통과였던 칸이다. 전에 없던 칸은 새 칸이라 넣지 않는다.
 * 실행 하나가 아니라 칸마다 가장 최근 결과와 비교한다. 낮에 일부 시나리오만 돌린 실행이 밤 실행의 기준을 가리지 않게 하려는 것이다.
 */
export function newFailures(current: Cell[], previous: Cell[] | null): Cell[] {
  if (!previous) return [];
  const before = new Map(previous.map((cell) => [cellKey(cell), cell]));
  return current.filter((cell) => {
    const old = before.get(cellKey(cell));
    return (
      wrongCount(cell) > 0 &&
      old !== undefined &&
      wrongCount(old) === 0 &&
      old.passed > 0
    );
  });
}

export function render(record: RunRecord, fresh: Cell[]): string {
  const lines = [
    `# 로컬 회귀 ${record.startedAt}`,
    "",
    `commit ${record.commit.slice(0, 12)}`,
    "",
  ];
  if (record.stopped) {
    lines.push("## 중간에 멈췄다", "", record.stopped.reason, "");
    for (const left of record.stopped.unfinished) lines.push(`- ${left}`);
    lines.push("");
  }
  const errored = record.cells.filter((cell) => cell.errored);
  if (errored.length > 0) {
    lines.push("## 실행이 실패해 반복을 채우지 못한 칸", "");
    for (const cell of errored)
      lines.push(
        `- ${cellKey(cell)}: 실행 실패 ${cell.errored}번. 판정한 ${cell.runs - cell.errored!}번 중 ${cell.passed}번 통과`,
      );
    lines.push("");
  }
  lines.push(
    fresh.length > 0
      ? `## 새로 실패한 칸 ${fresh.length}개`
      : "## 새로 실패한 칸 없음",
    "",
  );
  for (const cell of fresh)
    lines.push(
      `- ${cellKey(cell)}: ${cell.passed}/${cell.runs} 통과. ${cell.failures.join(" / ")}`,
    );
  lines.push(
    "",
    "## 칸마다 결과와 비용",
    "",
    "| 칸 | 통과 | 실행 실패 | 실패 내용 | 모델 | 모델 호출 | 도구 호출 | 입력 토큰 | 출력 토큰 | 걸린 시간(초) |",
    "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |",
  );
  for (const cell of record.cells)
    lines.push(
      `| ${cellKey(cell)} | ${cell.passed}/${cell.runs} | ${cell.errored ?? 0} | ${cell.failures.join(" / ") || "-"} | ${cell.models.join(", ") || "-"} | ${cell.executions} | ${cell.toolCalls} | ${cell.inputTokens} | ${cell.outputTokens} | ${Math.round(cell.elapsedMs / 1000)} |`,
    );
  const total = record.cells.reduce(
    (sum, cell) => ({
      in: sum.in + cell.inputTokens,
      out: sum.out + cell.outputTokens,
      calls: sum.calls + cell.executions,
    }),
    { in: 0, out: 0, calls: 0 },
  );
  lines.push(
    "",
    `합계: 모델 호출 ${total.calls}, 입력 토큰 ${total.in}, 출력 토큰 ${total.out}`,
  );
  if (record.blocks) {
    lines.push("", "## 막은 요청", "");
    for (const { scenario, round, blocked, broken } of record.blocks) {
      const total = blocked.reduce((sum, { count }) => sum + count, 0);
      lines.push(`- ${scenario} ${round}번째 회차: ${total}번`);
      for (const { path, count } of blocked)
        lines.push(`  - ${path}: ${count}번`);
      for (const reason of broken)
        lines.push(`  - 막기가 끊긴 적이 있다: ${reason}`);
    }
  }
  if (record.skipped.length > 0) {
    lines.push("", "## 돌리지 않은 시나리오", "");
    for (const skip of record.skipped)
      lines.push(`- ${skip.scenario}: ${skip.reason}`);
  }
  return lines.join("\n") + "\n";
}

/**
 * 끝난 반복까지의 결과를 `progress.json` 에 남긴다. 밖에서 시간 상한으로 끊겨도 앞 반복을 잃지 않는다.
 * 다 돈 기록(`result.json`)과 이름을 달리해, 끊긴 실행이 다음 실행의 비교 기준이 되지 않게 한다.
 */
export function writeProgress(dir: string, record: RunRecord): void {
  mkdirSync(dir, { recursive: true });
  const draft = join(dir, "progress.json.tmp");
  writeFileSync(draft, JSON.stringify(record, null, 2) + "\n");
  renameSync(draft, join(dir, "progress.json"));
}

/** 지난 실행 기록을 오래된 것부터 읽는다. */
function pastRecords(): RunRecord[] {
  if (!existsSync(RESULT_ROOT)) return [];
  return readdirSync(RESULT_ROOT)
    .filter((name) => existsSync(join(RESULT_ROOT, name, "result.json")))
    .sort()
    .map(
      (name) =>
        JSON.parse(
          readFileSync(join(RESULT_ROOT, name, "result.json"), "utf-8"),
        ) as RunRecord,
    );
}

/** 칸마다 가장 최근 결과다. 기록이 없으면 null 이다. */
export function latestCells(records: RunRecord[]): Cell[] | null {
  if (records.length === 0) return null;
  const latest = new Map<string, Cell>();
  for (const record of records)
    for (const cell of record.cells) {
      // 판정한 답이 하나도 없는 결과는 품질을 말해 주지 않아 앞 기준을 남긴다
      if (cell.errored && cell.passed === 0 && wrongCount(cell) === 0) continue;
      latest.set(cellKey(cell), cell);
    }
  return [...latest.values()];
}

// ---------- 머신 자원 ----------

/**
 * 평가 한 건을 이 머신에서 혼자 돌린다. 워크트리와 슬롯이 달라도 앞의 평가가 끝나기를 기다린다.
 * 반복 사이의 쉬는 시간과 사람 단계에는 잡지 않는다. 수십 분을 쥐면 다른 작업의 평가가 모두 멈춘다.
 * 스택을 다시 띄우는 일도 이 잠금 밖에서 한다. 무거운 검사 대기열이 길면 그동안 다른 평가가 모두 멈춘다.
 */
export async function withEvalLock<T>(
  label: string,
  work: () => Promise<T>,
  lock: string = EVAL_LOCK,
): Promise<T> {
  const release = await acquireLockInTurn(
    "평가",
    lock,
    () =>
      `슬롯 ${SLOT.name}, ${label}, ${new Date().toTimeString().slice(0, 5)} 시작, pid ${process.pid}, ${ROOT}`,
  );
  try {
    return await work();
  } finally {
    release();
  }
}

/**
 * 무거운 구간의 앞에 붙일 명령이다. `orch` 가 없는 머신에서는 비어 있어 대기열 없이 바로 돈다.
 * 스택 기동은 오래 걸려 짧은 검사와 다른 줄(`--long`)에 선다. 그 옵션을 모르는 옛 `orch` 에는 주지 않는다.
 */
export function heavyPrefix(): string[] {
  const queue = ["slot", "heavy"];
  const help = spawnSync("orch", [...queue, "--help"], { encoding: "utf-8" });
  if (help.status !== 0) return [];
  const lane = help.stdout.includes("--long") ? ["--long"] : [];
  return ["orch", ...queue, ...lane, "--"];
}

/** 스택을 다시 띄우는 `local-stack.ts` 명령만 무거운 검사 대기열에서 돌린다. 명령이 끝나면 자리도 반납된다. */
export function runStack(args: string[]): void {
  const [command, ...rest] = [
    ...heavyPrefix(),
    process.execPath,
    join(ROOT, "infra/local/local-stack.ts"),
    // 빠지면 기본 슬롯을 다룬다
    "--slot",
    SLOT.name,
    ...args,
  ];
  // 표준 출력에는 보고서만 쓴다. 대기열이 알리는 진행 줄은 표준 오류로 보낸다
  const { status } = spawnSync(command, rest, {
    cwd: ROOT,
    stdio: ["ignore", 2, "inherit"],
  });
  if (status !== 0) throw new RegressError(`local-stack ${args[0]} 실패`);
}

// ---------- 요청 막기 ----------

const firstLine = (error: unknown) => (error as Error).message.split("\n")[0];

/**
 * 막기를 끈다. 중계는 막던 브라우저를 Control Plane 모르게 끄므로, Control Plane 으로 먼저 끈다. 그러지 않으면 줄이 켜짐으로 남아
 * 다음 회차의 첫 브라우저 호출이 되살리기 상한에 걸리거나 켜기에 실패한다.
 */
async function turnOff(
  ask: ProxyCall,
  stopBrowsers: () => Promise<void>,
): Promise<BlockReport> {
  await stopBrowsers();
  return ask("DELETE");
}

/** 실패한 켜기를 되돌린다. 답을 받지 못한 켜기도 중계에서는 이어져 막기가 남을 수 있다. 다른 실행이 켠 막기는 끄지 않는다. */
async function undoBlock(
  ask: ProxyCall,
  stopBrowsers: () => Promise<void>,
): Promise<void> {
  const { owner } = ask("GET");
  if (owner !== null && owner !== process.pid)
    throw new RegressError(`다른 회귀 실행(pid ${owner})이 켠 막기다`);
  await turnOff(ask, stopBrowsers);
}

/**
 * 시나리오가 막을 주소를 적었으면 막기를 켠 채 `work` 를 돌고, 막은 것을 기록에 더한다.
 * 켜지 못하면 `work` 를 부르지 않고 막기를 끈 뒤 던진다. `work` 가 실패하면 서버에서 일이 더 돌 수 있어 막기를 켠 채 둔다.
 */
export async function withRequestBlock<T>(
  scenario: Pick<Scenario, "name" | "blockRequests">,
  round: number,
  record: Pick<RunRecord, "blocks">,
  work: () => Promise<T>,
  ask: ProxyCall = callRequestBlock,
  stopBrowsers: () => Promise<void> = stopRunningBrowsers,
): Promise<T> {
  if (scenario.blockRequests.length === 0) return work();
  try {
    ask("PUT", { patterns: scenario.blockRequests, owner: process.pid });
  } catch (error) {
    const reason = `요청 막기를 켜지 못해 회차를 시작하지 않았다. ${firstLine(error)}`;
    try {
      await undoBlock(ask, stopBrowsers);
    } catch (left) {
      throw new BlockLeftError(
        `${reason}. 켜졌을 수 있는 막기를 끄지도 못해 멈춘다. ${firstLine(left)}`,
      );
    }
    throw new RegressError(reason);
  }
  const note = ({ blocked, broken }: BlockReport) =>
    (record.blocks ??= []).push({
      scenario: scenario.name,
      round,
      blocked,
      broken,
    });
  let result: T;
  let report: BlockReport;
  try {
    result = await work();
    report = await turnOff(ask, stopBrowsers);
  } catch (error) {
    try {
      note(ask("GET"));
    } catch {
      // 횟수를 읽지 못해도 원래 까닭을 알린다
    }
    throw new BlockLeftError(
      `${firstLine(error)}. 하던 일이 더 돌 수 있어 요청 막기를 켠 채 두고 멈춘다`,
    );
  }
  note(report);
  if (report.broken.length > 0)
    throw new RegressError(
      `요청 막기가 중간에 끊겨 회차를 실패로 센다: ${report.broken.join(", ")}`,
    );
  return result;
}

function isAlive(pid: number): boolean {
  try {
    process.kill(pid, 0);
    return true;
  } catch (error) {
    return (error as NodeJS.ErrnoException).code === "EPERM";
  }
}

/** 앞 실행이 켠 채 둔 막기를 끈다. 막아야 할 일이 아직 돌면 끄지 않고 멈춘다. */
export async function clearLeftBlock(
  evalRunning: () => Promise<boolean>,
  ask: ProxyCall = callRequestBlock,
  stopBrowsers: () => Promise<void> = stopRunningBrowsers,
): Promise<void> {
  let owner: number | null;
  try {
    ({ owner } = ask("GET"));
  } catch (error) {
    // 막기 길이 없는 옛 중계다. 막을 주소를 적은 시나리오는 켜기에서 멈춘다
    if (error instanceof BlockCallError && error.status === 404) return;
    throw new RegressError(
      `요청 막기가 남았는지 읽지 못했다. 슬롯을 local-stack 의 up 으로 다시 띄운 뒤 돌린다. ${firstLine(error)}`,
    );
  }
  if (owner === null) return;
  if (isAlive(owner))
    throw new RegressError(
      `이 슬롯에서 다른 회귀 실행(pid ${owner})이 요청을 막으며 돌고 있다. 끝난 뒤 다시 돌린다`,
    );
  if (await evalRunning())
    throw new RegressError(
      "앞 실행이 시작한 평가가 요청 막기를 켠 채 아직 돌고 있다. 끝난 뒤 다시 돌린다",
    );
  await turnOff(ask, stopBrowsers);
}

// ---------- Control Plane 호출 ----------

async function anyEvalRunning(): Promise<boolean> {
  const response = await call(adminToken(), "GET", "/admin/quality/evals");
  if (!response.ok)
    throw new RegressError(
      `도는 평가가 있는지 읽지 못했다: HTTP ${response.status}`,
    );
  const { items } = (await response.json()) as { items: EvalView[] };
  return items.some(({ status }) => status === "RUNNING");
}

/** 켜지거나 꺼지는 중인 브라우저가 끝나기를 기다리는 상한이다. 끄기 하나는 30초까지 걸린다. */
const STOP_WAIT_MS = 90_000;

/** 이 슬롯에서 켜진 브라우저를 모두 관리자 끄기로 끈다. 켜지거나 꺼지는 중이면 끝날 때까지 기다린다. */
export async function stopRunningBrowsers(
  request: typeof call = call,
  token: string = adminToken(),
  pollMs = 1_000,
): Promise<void> {
  const deadline = Date.now() + STOP_WAIT_MS;
  for (;;) {
    const response = await request(token, "GET", "/admin/browsers");
    if (!response.ok)
      throw new RegressError(
        `켜진 브라우저를 읽지 못했다: HTTP ${response.status}`,
      );
    const rows = (await response.json()) as { id: number; status: string }[];
    const left = rows.filter(({ status }) =>
      ["STARTING", "RUNNING", "STOPPING"].includes(status),
    );
    if (left.length === 0) return;
    if (Date.now() > deadline)
      throw new RegressError("켜진 브라우저를 Control Plane 으로 끄지 못했다");
    // 다른 전이와 겹쳐 거절되면 다음 차례에 다시 읽는다
    for (const { id, status } of left)
      if (status === "RUNNING")
        await request(token, "POST", `/admin/browsers/${id}/stop`);
    await new Promise((done) => setTimeout(done, pollMs));
  }
}

async function runEval(
  token: string,
  bundleId: string,
  pin: Record<string, unknown>,
): Promise<EvalView> {
  const started = await call(token, "POST", "/admin/quality/evals", {
    bundles: [bundleId],
    ...pin,
  });
  if (started.status !== 202) {
    const parsed = (await started.json().catch(() => ({}))) as {
      code?: string;
    };
    throw new RegressError(
      `평가를 시작하지 못했다: HTTP ${started.status} ${parsed.code ?? ""}`,
    );
  }
  let view = (await started.json()) as EvalView;
  const deadline = Date.now() + RUN_WAIT_MS;
  while (view.status === "RUNNING") {
    if (Date.now() > deadline)
      throw new RegressError(`평가 ${view.publicId} 가 끝나지 않았다`);
    await new Promise((done) => setTimeout(done, POLL_MS));
    view = (await (
      await call(token, "GET", `/admin/quality/evals/${view.publicId}`)
    ).json()) as EvalView;
  }
  return view;
}

/** 사람 계정 실행기의 대화 한 차례 상한이다. 서버의 사람 기다림 실행 한도(5분)보다 넉넉히 둔다. */
const HUMAN_TURN_TIMEOUT_MS = 10 * 60_000;

/** 대화 보내기 응답에서 실행이 실패했다고 알려 주는 오류 코드다. */
const RUN_ERROR_CODES = new Set([
  ...Object.keys(PROVIDER_STOPS),
  "HERMES_RUN_FAILED",
  "HERMES_RUN_TIMEOUT",
  "HERMES_BUSY",
  "HERMES_UNAVAILABLE",
]);

class ExecutionFailed extends Error {
  code: string;
  constructor(code: string) {
    super(code);
    this.code = code;
  }
}

/**
 * 사람 계정 칸 하나를 돈다. 관리자 본인 계정으로 차례 글을 보내고, 사람 단계(로그인 값, 2차 인증, 결제 비밀번호)는
 * 멈춰서 사람이 로컬 web 에서 마치기를 기다린 뒤 본인 대화 판정 API 로 판정한다. 결제 비밀번호와 최종 결제 승인은 사람이 직접 한다.
 * 문항의 첫 글은 대화 번호 없이 보내므로 서버가 그 계정의 기본 대화로 보낸다. 새 대화를 만들지 않아
 * 앞 문항과 앞 반복의 글과 답이 뒤 문항에도 보인다.
 */
async function runHuman(
  token: string,
  scenario: Scenario,
  round: number,
  repeat: number,
  prompt: ReturnType<typeof createInterface>,
  cells: Map<string, Cell>,
  streak: FailureStreak,
  record: RunRecord,
): Promise<string[]> {
  console.error(
    `[${scenario.name} ${round}/${repeat}] 사람이 할 단계:\n${scenario.humanSteps.map((step) => `  - ${step}`).join("\n")}`,
  );
  console.error(
    "이 확인이 보내는 글은 로그인한 계정의 기본 대화에 남고, 앞 문항의 답이 뒤 문항에도 보인다. 원하지 않으면 Ctrl+C 로 멈춘다.",
  );
  await prompt.question("시작 전에 할 단계를 마쳤으면 Enter 를 누른다: ");
  return withRequestBlock(scenario, round, record, async () => {
    const left = await askHuman(token, scenario, round, prompt, cells, streak);
    if (scenario.blockRequests.length > 0)
      await prompt.question(
        "비서가 하던 일이 모두 멈췄으면 Enter 를 누른다. 누르면 브라우저를 끄고 요청 막기를 끈다: ",
      );
    return left;
  });
}

/** 사람 계정 칸의 문항을 차례로 보내고 판정한다. 멈춰서 돌지 못한 문항을 돌려준다. */
async function askHuman(
  token: string,
  scenario: Scenario,
  round: number,
  prompt: ReturnType<typeof createInterface>,
  cells: Map<string, Cell>,
  streak: FailureStreak,
): Promise<string[]> {
  for (const [index, question] of scenario.questions.entries()) {
    if (streak.stop)
      return scenario.questions
        .slice(index)
        .map(
          (left) =>
            `${scenario.name}/${left.id}: ${round}번째 반복을 못 돌았다`,
        );
    const key = `${scenario.name}/${question.id}`;
    const cell = cells.get(key) ?? emptyCell(scenario.name, question.id);
    const since = new Date().toISOString();
    const started = Date.now();
    cell.runs += 1;
    try {
      let conversationId: string | undefined;
      for (const text of question.turns) {
        const response = await fetch(`${BASE_URL}/api/v1/chat/messages`, {
          method: "POST",
          headers: {
            Authorization: `Bearer ${token}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            text,
            ...(conversationId ? { conversationId } : {}),
          }),
          signal: AbortSignal.timeout(HUMAN_TURN_TIMEOUT_MS),
        });
        if (!response.ok) {
          const { code } = (await response.json().catch(() => ({}))) as {
            code?: string;
          };
          if (code && RUN_ERROR_CODES.has(code))
            throw new ExecutionFailed(code);
          throw new RegressError(`글을 보내지 못했다: HTTP ${response.status}`);
        }
        conversationId = ((await response.json()) as { conversationId: string })
          .conversationId;
      }
      await prompt.question(
        `[${key}] 로컬 web 의 대화에서 카드와 사람 단계를 마치고, 이어 간 일이 끝나면 Enter 를 누른다(결제 비밀번호와 최종 결제 승인은 사람만 한다): `,
      );
      const judged = await call(token, "POST", "/admin/quality/self-judge", {
        conversation: conversationId,
        since,
        expect: question.expect,
      });
      if (judged.status === 404)
        throw new RegressError(
          "본인 대화 판정이 꺼져 있다. local-stack up 으로 띄운 스택에서 돌린다",
        );
      if (!judged.ok)
        throw new RegressError(`판정하지 못했다: HTTP ${judged.status}`);
      const verdict = (await judged.json()) as {
        passed: boolean;
        failures: string[];
      };
      trackFailure(streak, [], false);
      if (verdict.passed) cell.passed += 1;
      else cell.failures.push(verdict.failures.join(", ") || "RULES");
    } catch (error) {
      if (error instanceof ExecutionFailed) {
        trackFailure(streak, [error.code], true);
        cell.errored = (cell.errored ?? 0) + 1;
        cell.failures.push(executionFailure([error.code]));
      } else cell.failures.push((error as Error).message.split("\n")[0]);
    }
    cell.elapsedMs += Date.now() - started;
    cells.set(key, cell);
  }
  return [];
}

/**
 * 평가 전용 사용자를 준비한다. 이미 있으면 그대로 쓴다.
 * 있던 profile 은 Control Plane 을 다시 띄운 뒤 MCP 연결이 쉬고 있을 수 있어 다시 붙을 때까지 기다린다.
 *
 * `fresh` 는 방금 비운 스택에 profile 을 새로 만드는 경우다. 이때는 기다리지 않는다. Control Plane 이 MCP 토큰을 profile 만들기 요청에 함께 보내 만들기 안에서 MCP 가 붙는다
 * (hermes/docs/contract/profile-provisioning.md 의 "MCP 토큰은 틀보다 먼저 넣는다"). 그 순서가 깨지면 `fresh-profile-tools` 시나리오가 잡는다.
 */
async function ensureEvaluationUser(
  token: string,
  fresh = false,
  pinnedProvider?: string,
): Promise<void> {
  const response = await requestEvaluationUser(token);
  if (response.status !== 200 && response.status !== 409)
    throw new RegressError(
      `평가 사용자를 준비하지 못했다: HTTP ${response.status}`,
    );
  await shareWithEvaluationUser(pinnedProvider);
  // 새 profile 은 만들기 안에서 MCP 가 붙으므로 기다리지 않는다. 기다리면 fresh-profile-tools 가 지키려는 결함을 가린다
  if (fresh) return;
  // Control Plane 을 다시 띄운 뒤 Hermes 기록에 끊긴 연결이 남을 틈을 준다
  await new Promise((done) => setTimeout(done, POLL_MS));
  await waitForMcp();
}

/** 가짜 플러그인이 받는 자리표시 값이다. 가짜 서버는 값을 보지 않고 실제 서버로 보내지도 않는다. */
const FAKE_CONNECTION_VALUES: Record<string, Record<string, string>> = {
  "valuation-ontology": { token: `fwb_${"0".repeat(43)}` },
  "gasang-securities": { key: "placeholder" },
  "gasang-ledger": { key: "placeholder" },
};
/**
 * 붙인 연결은 Control Plane 이 반영 지연(기본 150초) 뒤에 스스로 확인해 준비됨으로 바꾼다.
 * 회차마다 비서에서 뗐다 다시 붙이면 그 서버를 껐다 켜느라 반영 지연을 두 번 지나 6분쯤 걸린다.
 */
const BINDING_WAIT_MS = 10 * 60_000;

/**
 * 평가 사용자에게 로컬 가짜 플러그인을 연결하고, 되돌리는 함수를 돌려준다.
 * 연결하면 서버가 붙일 에이전트를 정한다. 보통은 기본 비서에 붙고, 셸이 필요한 독립 기능만 자기 에이전트가 생긴다. 실행기는 응답이 알려 준 에이전트에서 준비를 기다린다.
 * 다른 시나리오에 도구가 남지 않게 끝나면 연결과, 연결하면서 생긴 에이전트를 지운다. 돌려주는 함수가 그 일을 하고, 거듭 시도해도
 * 지우지 못한 것의 이름을 준다. 하나가 실패해도 나머지는 지운다.
 */
export async function attachConnectors(
  token: () => string,
  connectors: string[],
  request = call,
  wait = (ms: number) => new Promise((done) => setTimeout(done, ms)),
): Promise<() => Promise<string[]>> {
  const send = async (method: string, route: string, body?: unknown) => {
    const response = await request(token(), method, route, body, {
      timeoutMs: EVALUATION_USER_TIMEOUT_MS,
    });
    if (!response.ok)
      throw new RegressError(
        `${method} ${route} 실패: HTTP ${response.status}`,
      );
    return response;
  };
  if (connectors.length === 0) return async () => [];
  for (const id of connectors)
    if (!Object.hasOwn(FAKE_CONNECTION_VALUES, id))
      throw new RegressError(`${id}: 로컬 가짜 플러그인만 붙일 수 있다`);
  const codes = async () =>
    ((await (await send("GET", "/agents")).json()) as { code: string }[]).map(
      (agent) => agent.code,
    );
  const before = new Set(await codes());
  const created = async () => (await codes()).filter((it) => !before.has(it));
  const attached: string[] = [];
  /** `gone` 은 이미 없다는 응답이다. 없으면 지운 것과 같다. */
  const removed = async (route: string, gone: number[]) => {
    for (let tried = 1; ; tried++) {
      const response = await request(token(), "DELETE", route, undefined, {
        timeoutMs: EVALUATION_USER_TIMEOUT_MS,
      }).catch(() => null);
      if (response?.ok || (response && gone.includes(response.status)))
        return true;
      if (tried === DETACH_TRIES) return false;
      await wait(POLL_MS);
    }
  };
  const detach = async () => {
    const left: string[] = [];
    for (const id of attached.splice(0))
      // 등록이 확인 단계에서 실패해 연결이 만들어지지 않았으면 서버가 400 을 준다. 본문이 없는 요청이라 다른 뜻의 400 은 없다
      if (!(await removed(`/connections/${id}`, [400, 404])))
        left.push(`연결 ${id}`);
    let agents: string[] | null = null;
    for (let tried = 1; agents === null && tried <= DETACH_TRIES; tried++) {
      if (tried > 1) await wait(POLL_MS);
      agents = await created().catch(() => null);
    }
    if (agents === null) left.push("새로 생긴 에이전트(목록을 읽지 못함)");
    for (const code of agents ?? [])
      if (!(await removed(`/agents/${code}`, [404])))
        left.push(`에이전트 ${code}`);
    return left;
  };
  try {
    const agentOf = new Map<string, string>();
    for (const id of connectors) {
      attached.push(id);
      const response = await send("POST", `/connections/${id}`, {
        values: FAKE_CONNECTION_VALUES[id],
      });
      const { bindings, attachment } = (await response.json()) as {
        bindings: { agentCode: string }[];
        attachment?: { reason: string | null } | null;
      };
      if (bindings.length === 0)
        throw new RegressError(
          `${id}: 에이전트에 붙지 않았다(${attachment?.reason ?? "까닭 없음"})`,
        );
      agentOf.set(id, bindings[0].agentCode);
    }
    for (let waited = 0; ; waited += POLL_MS) {
      const ready = new Set<string>();
      for (const agent of new Set(agentOf.values())) {
        // 컴퓨터가 바쁘면 Hermes 가 늦어 503 이 온다. 읽지 못했으면 준비 전으로 보고 다시 읽는다
        const response = await request(
          token(),
          "GET",
          `/agents/${agent}/connections`,
          undefined,
          { timeoutMs: EVALUATION_USER_TIMEOUT_MS },
        );
        if (!response.ok) continue;
        const view = (await response.json()) as {
          connections: { connectorId: string; status: string | null }[];
        };
        for (const item of view.connections)
          if (
            agentOf.get(item.connectorId) === agent &&
            item.status === "READY"
          )
            ready.add(item.connectorId);
      }
      const waiting = connectors.filter((id) => !ready.has(id));
      if (waiting.length === 0) return detach;
      if (waited >= BINDING_WAIT_MS)
        throw new RegressError(
          `붙인 가짜 플러그인이 준비되지 않았다: ${waiting.join(", ")}`,
        );
      await wait(POLL_MS);
    }
  } catch (error) {
    const left = await detach();
    if (left.length > 0)
      throw new LeftoverError(
        `${(error as Error).message.split("\n")[0]}. ${leftoverText(left)}`,
      );
    throw error;
  }
}

const leftoverText = (left: string[]) =>
  `가짜 플러그인을 떼지 못했다: ${left.join(", ")}`;

/** DB 와 Control Plane 이 만든 profile 을 비우고 다시 띄운다. 끝나면 Control Plane 이 답할 때까지 기다린다. */
async function resetStack(): Promise<void> {
  runStack(["reset-db"]);
  const deadline = Date.now() + 5 * 60_000;
  while (Date.now() < deadline) {
    const health = await fetch(`${BASE_URL}/actuator/health`, {
      signal: AbortSignal.timeout(5_000),
    }).catch(() => null);
    if (health?.ok) return;
    await new Promise((done) => setTimeout(done, POLL_MS));
  }
  throw new RegressError("reset-db 뒤 Control Plane 이 답하지 않는다");
}

/**
 * 평가 profile 의 Control Plane MCP 연결이 마지막에 어떤 상태였는지 그 profile 의 agent.log 에서 읽는다.
 * Control Plane 을 다시 띄우면(`up backend`) 그동안 연결이 실패해 Hermes 가 연결을 쉬게 두고, 1~5분 안에 다시 붙인다(2026-12-15 실측).
 * 컨테이너 표준 출력은 읽지 않는다. fos-ctx 가 MCP 모듈의 INFO 를 거기 내지 않아 다시 붙었다는 줄이 없다.
 * 파일이나 줄이 없으면 unknown 이다.
 */
export function evaluationMcpState(
  hermesHome: string,
): "connected" | "down" | "unknown" {
  const file = join(
    hermesHome,
    "profiles",
    EVALUATION_PROFILE,
    "logs/agent.log",
  );
  return fosMcpState(existsSync(file) ? readFileSync(file, "utf-8") : "");
}

/** 평가 profile 의 Control Plane MCP 연결이 끊긴 채면 다시 붙을 때까지 기다린다. 상한을 넘기면 경고만 하고 돈다. */
async function waitForMcp(): Promise<void> {
  const read = () => evaluationMcpState(dataPaths(DATA_ROOT).hermesHome);
  if (read() !== "down") return;
  console.error(
    "[local-regress] 평가 profile 의 Control Plane MCP 연결이 끊겨 있다. Hermes 가 다시 붙일 때까지 기다린다",
  );
  const deadline = Date.now() + MCP_WAIT_MS;
  while (Date.now() < deadline) {
    await new Promise((done) => setTimeout(done, POLL_MS));
    if (read() === "connected") return;
  }
  console.error(
    "[local-regress] 경고: MCP 연결을 확인하지 못했다. 칸이 도구 없이 실패할 수 있다",
  );
}

/** 이 checkout 의 시나리오 묶음이 도는 Control Plane 이 기동 때 읽은 묶음과 같으면 참이다(backend 의 fos-local.bundles 라벨). */
function bundlesLoaded(): boolean {
  const running = spawnSync(
    "docker",
    [
      "inspect",
      "-f",
      '{{index .Config.Labels "fos-local.bundles"}}',
      `${CONTAINER_PREFIX}backend`,
    ],
    { encoding: "utf-8" },
  );
  if (running.status !== 0) return false;
  const scratch = mkdtempSync(join(tmpdir(), "fos-local-bundles-"));
  try {
    return writeBundles(scratch) === running.stdout.trim();
  } finally {
    rmSync(scratch, { recursive: true, force: true });
  }
}

// ---------- 밤 실행 예약 ----------

/** 원래 checkout 의 자리다. 워크트리에서 불러도 같은 값이다. */
function mainCheckout(): string {
  const common = spawnSync(
    "git",
    ["rev-parse", "--path-format=absolute", "--git-common-dir"],
    { cwd: ROOT, encoding: "utf-8" },
  ).stdout.trim();
  return dirname(common);
}

/**
 * launchd 는 로그인 셸의 PATH 를 주지 않는다. 밤 실행이 부르는 docker, java, git 과 지금 node 의 폴더를 PATH 로 넣는다.
 * java 는 Gradle 이 쓰는 Java 25 여야 하므로 지금 셸에서 찾은 것을 쓴다.
 */
function nightlyPath(): string {
  const dirs = [dirname(process.execPath)];
  for (const tool of ["docker", "java", "git"]) {
    const found = spawnSync("sh", ["-c", `command -v ${tool}`], {
      encoding: "utf-8",
    }).stdout.trim();
    if (!found)
      throw new RegressError(`${tool} 을 찾지 못했다. 밤 실행에 필요하다`);
    dirs.push(dirname(found));
  }
  // 없어도 예약한다. 있으면 밤에 스택을 다시 띄울 때도 무거운 검사 대기열을 거친다
  const orch = spawnSync("sh", ["-c", "command -v orch"], {
    encoding: "utf-8",
  }).stdout.trim();
  if (orch) dirs.push(dirname(orch));
  dirs.push("/usr/bin", "/bin", "/usr/sbin", "/sbin");
  return [...new Set(dirs)].join(":");
}

/** 예약 실행이 새 실패를 남기는 자리다. 코디네이터가 보는 원래 checkout 의 `.orch/` 아래다. */
function alertDir(): string {
  return join(mainCheckout(), ".orch/local-regress");
}

export function plist(
  node: string,
  script: string,
  cwd: string,
  logDir: string,
  path: string,
): string {
  return `<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>${PLIST_LABEL}</string>
  <key>ProgramArguments</key>
  <array><string>${node}</string><string>${script}</string><string>--nightly</string></array>
  <key>WorkingDirectory</key><string>${cwd}</string>
  <key>EnvironmentVariables</key><dict><key>PATH</key><string>${path}</string></dict>
  <key>StartCalendarInterval</key><dict><key>Hour</key><integer>3</integer><key>Minute</key><integer>0</integer></dict>
  <key>StandardOutPath</key><string>${logDir}/nightly.log</string>
  <key>StandardErrorPath</key><string>${logDir}/nightly.log</string>
</dict>
</plist>
`;
}

function schedule(action: string | undefined): void {
  const file = join(homedir(), "Library/LaunchAgents", `${PLIST_LABEL}.plist`);
  if (action === "install") {
    // 워크트리에서 예약하면 그 워크트리를 지운 뒤 밤 실행이 말없이 멈춘다. 원래 checkout 에서만 예약한다
    if (resolve(ROOT) !== resolve(mainCheckout()))
      throw new RegressError(
        `밤 실행은 원래 checkout(${mainCheckout()})에서 예약한다. 워크트리를 지우면 예약이 멈추기 때문이다`,
      );
    mkdirSync(RESULT_ROOT, { recursive: true });
    mkdirSync(dirname(file), { recursive: true });
    spawnSync("launchctl", ["unload", file], { stdio: "ignore" });
    writeFileSync(
      file,
      plist(
        process.execPath,
        join(ROOT, "scripts/dev/local-regress.ts"),
        ROOT,
        RESULT_ROOT,
        nightlyPath(),
      ),
    );
    if (
      spawnSync("launchctl", ["load", file], { stdio: "inherit" }).status !== 0
    )
      throw new RegressError("launchctl load 실패");
    console.log(`매일 03:00 에 ${ROOT} 에서 돈다. 예약 파일: ${file}`);
  } else if (action === "remove") {
    spawnSync("launchctl", ["unload", file], { stdio: "ignore" });
    if (existsSync(file)) writeFileSync(file, "");
    spawnSync("rm", ["-f", file]);
    console.log("예약을 지웠다");
  } else throw new RegressError("schedule install 이나 schedule remove 다");
}

// ---------- 실행 ----------

const USAGE = `사용법: node scripts/dev/local-regress.ts [--slot <이름>] [--scenario <이름>]... [--changed [--base <브랜치>]] [--with-human] [--reset-db] [--repeat <횟수>]
                                        [--provider <provider> --model <모델> | --tier <단계>] [--nightly]
       node scripts/dev/local-regress.ts schedule <install|remove>
결과 자리: ${RESULT_ROOT}. 종료 코드: 0 모두 통과, 1 실패한 칸이 있다, 2 사용법이나 환경 오류`;

async function main(argv: string[]): Promise<number> {
  if (argv[0] === "schedule") {
    schedule(argv[1]);
    return 0;
  }
  const { values } = parseArgs({
    args: argv,
    options: {
      scenario: { type: "string", multiple: true },
      changed: { type: "boolean" },
      base: { type: "string" },
      "with-human": { type: "boolean" },
      repeat: { type: "string" },
      provider: { type: "string" },
      model: { type: "string" },
      tier: { type: "string" },
      nightly: { type: "boolean" },
      "reset-db": { type: "boolean" },
      // 값은 infra/local/shared/config.ts 가 명령 인자에서 바로 읽는다. 여기서는 받기만 한다
      slot: { type: "string" },
      help: { type: "boolean", short: "h" },
    },
  });
  if (values.help) {
    console.log(USAGE);
    return 0;
  }
  const repeatOverride =
    values.repeat === undefined ? null : Number(values.repeat);
  if (
    repeatOverride !== null &&
    (!Number.isInteger(repeatOverride) || repeatOverride < 1)
  )
    throw new RegressError("--repeat 는 1 이상의 정수다");
  if ((values.provider === undefined) !== (values.model === undefined))
    throw new RegressError("--provider 와 --model 은 함께 준다");
  const pin = values.model
    ? {
        model: {
          provider: values.provider,
          model: values.model,
          reasoningEffort: null,
        },
      }
    : values.tier
      ? { tier: values.tier }
      : {};

  // 감싸면 평가 차례와 모델의 답을 기다리는 내내 무거운 자리를 쥔다
  if (process.env.HEAVY_SLOT_HELD)
    throw new RegressError(
      "orch slot heavy 로 감싸지 않고 부른다. 스택을 다시 띄우는 구간만 스스로 대기열을 거친다",
    );

  const record: RunRecord = {
    startedAt: new Date().toISOString(),
    commit: spawnSync("git", ["rev-parse", "HEAD"], {
      cwd: ROOT,
      encoding: "utf-8",
    }).stdout.trim(),
    cells: [],
    skipped: [],
  };
  const changed = values.changed
    ? changedFiles(values.base ?? "origin/main")
    : null;
  const chosen: Scenario[] = [];
  for (const scenario of loadScenarios()) {
    if (values.scenario && !values.scenario.includes(scenario.name)) continue;
    if (changed && !touches(scenario, changed)) continue;
    if (scenario.disabled)
      record.skipped.push({
        scenario: scenario.name,
        reason: scenario.disabled,
      });
    else if (scenario.human && !values["with-human"])
      record.skipped.push({
        scenario: scenario.name,
        reason: "사람 계정 칸이라 --with-human 일 때만 돈다",
      });
    else if (scenario.freshProfile && !values["reset-db"])
      record.skipped.push({
        scenario: scenario.name,
        reason:
          "반복마다 로컬 DB 와 profile 을 비우므로 --reset-db 일 때만 돈다",
      });
    else chosen.push(scenario);
  }

  // 사람 계정 칸은 관리자 본인 대화로 보내 평가 API 의 모델 고정이 닿지 않는다. 다른 모델의 결과를 고정한 모델의 결과로 남기지 않게 거절한다
  const pinnedHuman = chosen.filter((scenario) => scenario.human);
  if (Object.keys(pin).length > 0 && pinnedHuman.length > 0)
    throw new RegressError(
      `사람 계정 시나리오(${pinnedHuman.map((scenario) => scenario.name).join(", ")})는 관리자 본인 대화로 돌아 --provider, --model, --tier 를 적용하지 못한다. 모델 고정 없이 돌리거나 --scenario 로 사람 칸을 뺀다`,
    );
  if (chosen.length === 0)
    throw new RegressError(
      `돌릴 시나리오가 없다. 고른 조건에 맞는 시나리오가 없거나 모두 꺼져 있다(${record.skipped.map((skip) => skip.scenario).join(", ") || "없음"})`,
    );
  const health = await fetch(`${BASE_URL}/actuator/health`, {
    signal: AbortSignal.timeout(5_000),
  }).catch(() => null);
  if (!health?.ok)
    throw new RegressError(
      `슬롯 ${SLOT.name} 의 로컬 스택이 떠 있지 않다. node infra/local/local-stack.ts --slot ${SLOT.name} up 을 먼저 돌린다`,
    );
  // 시나리오 묶음이 바뀌었으면 Control Plane 이 다시 읽어야 한다. up 이 묶음을 다시 쓰고 바뀐 컨테이너만 다시 띄운다.
  // 도는 Control Plane 이 이미 같은 묶음을 읽었으면 up 을 부르지 않는다. 다른 worker 가 띄운 스택을 이 checkout 의
  // compose 설정으로 다시 만들지 않으려는 것이다
  if (!bundlesLoaded()) runStack(["up", "backend"]);
  // 고정한 모델은 바꾸지 않는다. 쓸 수 없는 provider 로 모든 칸을 실패시키기 전에 멈춘다
  const pinProblem = pinnedModelProblem(values.provider);
  if (pinProblem)
    throw new RegressError(
      `--provider ${values.provider} 를 지금 쓸 수 없다. 지금 쓰는 모델은 ${pinProblem}. 모델 고정 없이 돌리면 쓸 수 있는 provider 로 돈다`,
    );
  await clearLeftBlock(anyEvalRunning);
  await ensureModelRoute();
  const modelProblem = modelRouteProblem();
  if (modelProblem) throw new RegressError(modelProblem);
  await ensureEvaluationUser(adminToken(), false, values.provider);

  const cells = new Map<string, Cell>();
  const prompt = values["with-human"]
    ? createInterface({ input: process.stdin, output: process.stderr })
    : null;
  const streak = newStreak();
  const rounds = new Map<string, number>();
  const dir = join(RESULT_ROOT, resultDirName(record.startedAt, SLOT.name));
  const unrun: string[] = [];
  for (const scenario of chosen) {
    const repeat = repeatOverride ?? scenario.repeat;
    for (let round = 1; round <= repeat && !streak.stop; round++) {
      if (round > 1 && scenario.intervalMinutes > 0) {
        console.error(
          `[${scenario.name}] 실제 사이트를 거듭 열지 않게 ${scenario.intervalMinutes}분 기다린다`,
        );
        await new Promise((done) =>
          setTimeout(done, scenario.intervalMinutes * 60_000),
        );
      }
      console.error(`[${scenario.name} ${round}/${repeat}] 도는 중`);
      rounds.set(scenario.name, round);
      let left: string[] = [];
      try {
        if (scenario.human && prompt) {
          // 사람 계정 칸은 평가 사용자가 아니라 로그인한 관리자 본인 계정으로 보낸다. 본인 데이터는 지우거나 되돌리지 않는다
          unrun.push(
            ...(await runHuman(
              adminToken(),
              scenario,
              round,
              repeat,
              prompt,
              cells,
              streak,
              record,
            )),
          );
          continue;
        }
        if (scenario.freshProfile) await resetStack();
        const view = await withEvalLock(
          `${scenario.name} ${round}/${repeat}`,
          async () => {
            // 빈 DB 에서 평가 사용자와 그 profile 을 새로 만들고 기다리지 않고 곧바로 돈다. 새 사용자의 첫 대화와 같은 순서다.
            // 만든 뒤에 차례를 기다리면 그 순서가 깨지므로 잠금 안에서 만든다
            if (scenario.freshProfile)
              await ensureEvaluationUser(adminToken(), true, values.provider);
            // 차례를 오래 기다려도 만료되지 않게 토큰은 잠금을 잡은 뒤 만든다
            const detach = await attachConnectors(
              evaluationToken,
              scenario.connectors,
            );
            try {
              return await withRequestBlock(scenario, round, record, () =>
                runEval(adminToken(), scenario.bundleId!, pin),
              );
            } finally {
              // 떼지 못해도 던지지 않는다. 다 돈 평가 결과나 원래 오류를 덮지 않게 한다
              left = await detach();
            }
          },
        );
        addEval(cells, scenario.name, view, streak);
      } catch (error) {
        const key = `${scenario.name}/(실행)`;
        const cell = cells.get(key) ?? emptyCell(scenario.name, "(실행)");
        cell.runs += 1;
        cell.failures.push((error as Error).message.split("\n")[0]);
        cells.set(key, cell);
        if (error instanceof LeftoverError || error instanceof BlockLeftError)
          streak.stop ??= error.message;
      }
      if (left.length > 0) {
        console.error(leftoverText(left));
        streak.stop ??= leftoverText(left);
      }
      writeProgress(dir, { ...record, cells: [...cells.values()] });
    }
  }
  prompt?.close();
  if (streak.stop)
    record.stopped = {
      reason: streak.stop,
      unfinished: [
        ...unrun,
        ...unfinishedScenarios(chosen, rounds, repeatOverride),
      ],
    };
  // 돌았는데 판정한 칸이 하나도 없는 시나리오는 실패로 센다. 모든 문항이 건너뜀이면 아무것도 확인하지 못한 것이다
  for (const scenario of chosen)
    if (
      rounds.has(scenario.name) &&
      ![...cells.values()].some((cell) => cell.scenario === scenario.name)
    )
      cells.set(
        `${scenario.name}/(칸 없음)`,
        emptyCell(
          scenario.name,
          "(칸 없음)",
          "판정한 문항이 없다. 모든 문항이 건너뜀이다",
        ),
      );
  record.cells = [...cells.values()];

  const fresh = newFailures(record.cells, latestCells(pastRecords()));
  mkdirSync(dir, { recursive: true });
  writeFileSync(
    join(dir, "result.json"),
    JSON.stringify(record, null, 2) + "\n",
  );
  const text = render(record, fresh);
  writeFileSync(join(dir, "report.md"), text);
  console.log(text);
  console.error(`결과: ${join(dir, "report.md")}`);
  const errored = record.cells.filter((cell) => cell.errored).length;
  if (errored > 0)
    console.error(
      `실행이 실패한 칸이 ${errored}개다. 답이 틀린 것으로 세지 않았다`,
    );
  if (record.stopped) console.error(record.stopped.reason);
  if (values.nightly && (fresh.length > 0 || errored > 0 || record.stopped)) {
    const alerts = alertDir();
    mkdirSync(alerts, { recursive: true });
    writeFileSync(
      join(alerts, `new-failures-${record.startedAt.slice(0, 10)}.md`),
      text,
    );
  }
  return !record.stopped &&
    record.cells.every((cell) => cell.passed === cell.runs)
    ? 0
    : 1;
}

/** 반복을 다 시작하지 못한 시나리오와 시작한 횟수다. */
export function unfinishedScenarios(
  chosen: Pick<Scenario, "name" | "repeat">[],
  rounds: Map<string, number>,
  repeatOverride: number | null,
): string[] {
  return chosen.flatMap((scenario) => {
    const repeat = repeatOverride ?? scenario.repeat;
    const done = rounds.get(scenario.name) ?? 0;
    return done < repeat ? [`${scenario.name}: 반복 ${done}/${repeat}`] : [];
  });
}

/** 밤 실행이 돌지 못했으면 그 까닭을 알림 자리에 남긴다. 아무 기록 없이 멈추면 코디네이터가 모른다. */
function alertRunFailure(error: unknown): void {
  const alerts = alertDir();
  mkdirSync(alerts, { recursive: true });
  const message = error instanceof Error ? error.message : String(error);
  writeFileSync(
    join(alerts, `run-failed-${new Date().toISOString().slice(0, 10)}.md`),
    `# 로컬 회귀 밤 실행이 돌지 못했다\n\n${message}\n`,
  );
}

if (import.meta.main) {
  const argv = process.argv.slice(2);
  main(argv).then(
    (code) => process.exit(code),
    (error: unknown) => {
      if (argv.includes("--nightly")) alertRunFailure(error);
      console.error(
        error instanceof RegressError
          ? `${error.message}\n\n${USAGE}`
          : error instanceof LocalApiError
            ? error.message
            : error,
      );
      process.exit(2);
    },
  );
}
