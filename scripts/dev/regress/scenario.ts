// 시나리오 파일을 읽고, 이번 실행에서 돌 것과 건너뛸 것을 고른다. 파일의 형식은 infra/local/README.md 가 갖는다.
import { spawnSync } from "node:child_process";

import { SOURCE_ROOT as ROOT } from "../../../infra/local/shared/config.ts";
import { readQualityBundles } from "../../../infra/local/shared/quality-bundles.ts";
import { RegressError } from "./error.ts";

export const DEFAULT_REPEAT = 3;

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
  const bundle = raw.bundle as
    | { id?: unknown; questions?: unknown }
    | undefined;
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

export function changedFiles(base: string): string[] {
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

/** 명령의 옵션이 정한 고르는 조건이다. `names` 와 `changed` 는 없으면 거르지 않는다. */
export type Choice = {
  names: string[] | null;
  changed: string[] | null;
  withHuman: boolean;
  resetDb: boolean;
};

/** 조건에 맞는 시나리오를 돌 것과 건너뛸 것으로 나눈다. 조건에 맞지 않는 것은 어느 쪽에도 없다. */
export function chooseScenarios(
  scenarios: Scenario[],
  { names, changed, withHuman, resetDb }: Choice,
): { chosen: Scenario[]; skipped: { scenario: string; reason: string }[] } {
  const chosen: Scenario[] = [];
  const skipped: { scenario: string; reason: string }[] = [];
  for (const scenario of scenarios) {
    if (names && !names.includes(scenario.name)) continue;
    if (changed && !touches(scenario, changed)) continue;
    const skip = (reason: string) =>
      skipped.push({ scenario: scenario.name, reason });
    if (scenario.disabled) skip(scenario.disabled);
    else if (scenario.human && !withHuman)
      skip("사람 계정 칸이라 --with-human 일 때만 돈다");
    else if (scenario.freshProfile && !resetDb)
      skip("반복마다 로컬 DB 와 profile 을 비우므로 --reset-db 일 때만 돈다");
    else chosen.push(scenario);
  }
  return { chosen, skipped };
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
