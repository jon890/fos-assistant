#!/usr/bin/env node
// `실제 모델 회귀` workflow(.github/workflows/model-regress.yml)에서 스택을 띄워 시나리오를 돌리는 단계들이다. CI 만 부른다.
// 설계와 토큰을 쓰는 범위는 infra/local/README.md 의 "GitHub Actions 에서 한 번 돌리기" 가 갖는다.
//
// 사람이 PR 하나를 골라 시작한 실행과 main 에서 저절로 시작한 실행(머지된 뒤, 하루 한 번)이 같은 단계를 쓴다.
// 앞뒤(앞 결과를 쓸지, 돌릴 시나리오 고르기, 남은 것 적기, 이슈)는 model-regress-main.ts 가 갖는다.
//
//   pin        돌릴 커밋을 고정한다. PR 이면 이 저장소의 열린 PR 이고 head 가 사람이 읽은 커밋이어야 하고, 저절로 시작했으면 main 의 커밋이다
//   scenario   시나리오 이름을 저장소의 목록, 허용 목록과 대조한다
//   up         스택을 띄운다. 토큰은 없다
//   token      Claude 구독 토큰을 스택의 "AI 구독" 에 넣는다. 토큰을 받는 유일한 단계다
//   run        시나리오를 하나씩 돌린다. 저절로 시작했으면 시간 상한이나 모델 한도에서 멈추고 나머지를 남긴다
//   report     허용한 칸만 골라 표로 남기고 결론을 종료 코드로 낸다
//
// 이 파일은 기본 브랜치의 것이 돈다. PR 이 허용 목록이나 공개할 칸을 바꿔도 그 PR 의 실행에는 쓰이지 않는다.
// 실행 로그는 누구나 읽는다. 스택과 회귀 실행기의 출력은 파일로만 받고, 여기서 정한 글만 화면에 낸다.
import { spawnSync } from "node:child_process";
import {
  appendFileSync,
  closeSync,
  existsSync,
  mkdirSync,
  openSync,
  readFileSync,
  readdirSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import { readQualityBundles } from "../../../infra/local/shared/quality-bundles.ts";

/** 출력해도 되는 글만 담은 오류다. 그 밖의 오류는 까닭을 숨기고 끝낸다. */
export class PublicError extends Error {}

const SHA = /^[0-9a-f]{40}$/;

/** main 에서 저절로 시작한 실행의 이벤트다. 머지된 뒤와 하루 한 번의 예약이다. */
export const MAIN_EVENTS: readonly string[] = ["workflow_run", "schedule"];

/** main 에서 저절로 시작한 실행인지다. 이벤트 이름은 GitHub 이 정한다. */
export const fromMain = () =>
  MAIN_EVENTS.includes(process.env.GITHUB_EVENT_NAME ?? "");

// ---------- 커밋 고정 ----------

export type PullView = {
  state?: unknown;
  head?: { sha?: unknown; repo?: { full_name?: unknown } | null };
};

export function pullNumber(text: string): string {
  if (!/^[1-9][0-9]{0,8}$/.test(text))
    throw new PublicError("PR 번호는 숫자만 받는다");
  return text;
}

/**
 * 돌려도 되는 PR 의 커밋이다. 다른 저장소의 PR 은 코드를 받기 전에 거절한다. 원본 저장소가 지워진 PR 도 거절한다.
 * `read` 는 시작한 사람이 읽은 커밋이다. 읽은 뒤에 push 된 코드가 토큰을 받지 않게, 지금 head 와 다르면 거절한다.
 */
export function pinnedCommit(
  pull: PullView,
  repository: string,
  read: string,
): string {
  if (!SHA.test(read))
    throw new PublicError("읽은 커밋은 소문자 SHA 40자리로 적는다");
  if (pull.head?.repo?.full_name !== repository)
    throw new PublicError("이 저장소의 브랜치가 아닌 PR 은 돌리지 않는다");
  if (pull.state !== "open") throw new PublicError("열린 PR 만 돌린다");
  const sha = pull.head.sha;
  if (typeof sha !== "string" || !SHA.test(sha))
    throw new PublicError("PR 의 커밋을 읽지 못했다");
  if (sha !== read)
    throw new PublicError(
      "PR 의 지금 커밋이 읽은 커밋과 다르다. 바뀐 코드를 읽고 다시 시작한다",
    );
  return sha;
}

/** 저절로 시작한 실행이 돌릴 커밋이다. 다른 브랜치나 포크의 커밋은 받을 길이 없다. */
export function mainCommit(env: NodeJS.ProcessEnv): string {
  const sha = env.GITHUB_SHA ?? "";
  if (env.GITHUB_REF !== "refs/heads/main" || !SHA.test(sha))
    throw new PublicError("저절로 시작한 실행은 main 의 커밋만 돌린다");
  return sha;
}

// ---------- 시나리오 ----------

/**
 * 지어낸 자료만 쓰는 것을 문항마다 읽어 확인한 시나리오다. 실제 사이트를 열거나 사람이 필요하거나 스택을 비우는 것은 넣지 않는다.
 * 시간 상한 안에 끝나기 어려운 것(16문항을 3번 도는 `invest-hypothesis-register`)도 넣지 않는다.
 * 새 시나리오는 문항을 읽어 확인한 뒤 여기 더하고, 기본 브랜치에 들어간 뒤에 돈다.
 */
export const ALLOWED_SCENARIOS: readonly string[] = [
  "chat-today-date",
  "connected-facts",
  "custom-suggestion",
  "exclusion-memory",
  "memory-save-result",
  "next-step-habit",
  "next-step-habit-purchase",
  "purchase-default-card",
  "purchase-last-choice-server",
  "purchase-refusal-text",
  "stopped-with-reason",
  "subtask-empty-result",
  "subtask-retry",
  "workspace-shell",
];

/** 저장소의 가짜 플러그인이다(infra/local/fake-plugins). */
const FAKE_CONNECTORS = new Set([
  "valuation-ontology",
  "gasang-securities",
  "gasang-ledger",
  "gasang-github",
]);
const RESERVED_HOST =
  /^(?:(?:.+\.)?example\.(?:com|net|org)|(?:.+\.)?(?:example|test|invalid|localhost))$/i;

/** 점으로 이은 이름이고 끝이 영문이다. 모르는 꼬리는 주소로 보아 거절하는 쪽에 둔다. */
const BARE_HOST = /[\p{L}\p{N}-]+(?:\.[\p{L}\p{N}-]+)*\.[a-z][a-z0-9-]+/giu;
const NOT_HOST =
  /^\d\.[a-z]+$|\.(?:txt|csv|sh|md|json|js|py|pdf|png|jpg|html|xlsx|log)$/i;

export type CheckedScenario = { repeat: number; questions: string[] };

type RawScenario = {
  human?: unknown;
  disabled?: unknown;
  freshProfile?: unknown;
  intervalMinutes?: unknown;
  repeat?: unknown;
  connectors?: unknown;
  useBundle?: string;
  bundle?: { questions: { id: string; turns: unknown }[] };
};

/** 그 checkout 의 묶음에서 시나리오를 읽어 돌려도 되는지 본다. PR 이 문항을 바꿨을 수 있어 허용한 이름도 모양을 다시 본다. */
export function checkScenario(
  name: string,
  { scenarios, files }: ReturnType<typeof readQualityBundles>,
): CheckedScenario {
  const found = scenarios.get(name);
  if (!found) throw new PublicError("그 이름의 시나리오가 PR 의 목록에 없다");
  if (!ALLOWED_SCENARIOS.includes(name))
    throw new PublicError(
      "이 시나리오는 GitHub Actions 에서 돌리지 않는다. 실제 사이트나 사람이 필요하거나 아직 확인하지 않은 것이다",
    );
  const raw = JSON.parse(found.text) as RawScenario;
  if (raw.human || raw.disabled || raw.freshProfile || raw.intervalMinutes)
    throw new PublicError(
      "사람이 필요하거나, 꺼졌거나, 스택을 비우거나, 사이에 쉬어야 하는 시나리오는 돌리지 않는다",
    );
  const connectors = Array.isArray(raw.connectors) ? raw.connectors : [];
  if (!connectors.every((id) => FAKE_CONNECTORS.has(id as string)))
    throw new PublicError("가짜 플러그인만 쓰는 시나리오를 돌린다");
  const bundle =
    raw.bundle ??
    (JSON.parse(files.get(`${raw.useBundle}.json`)!) as NonNullable<
      RawScenario["bundle"]
    >);
  const turns = JSON.stringify(bundle.questions.map((it) => it.turns));
  const hosts = [
    ...turns.matchAll(/https?:\/\/(?:[^\s/"'\\@]*@)?([^\s/:?#"'\\)]+)/gi),
  ].map((match) => match[1]);
  // 문항은 `cgv.co.kr` 처럼 스킴 없이도 사이트를 적는다. 파일 이름과 순번(`0.bought`)만 뺀다
  hosts.push(
    ...[...turns.matchAll(BARE_HOST)]
      .map((match) => match[0])
      .filter((name) => !NOT_HOST.test(name)),
  );
  if (!hosts.every((host) => RESERVED_HOST.test(host)))
    throw new PublicError("실제 사이트 주소가 있는 시나리오는 돌리지 않는다");
  if (turns.includes("내 브라우저"))
    throw new PublicError("사용자의 브라우저를 여는 시나리오는 돌리지 않는다");
  return {
    repeat: raw.repeat === undefined ? 3 : Number(raw.repeat),
    questions: bundle.questions.map((it) => it.id),
  };
}

// ---------- 공개할 결과 ----------

/** 표에 적는 실패 종류의 전부다. 여기 없는 글은 나가지 않는다. */
export const FAILURE_KINDS = [
  "모델 한도",
  "실행 실패",
  "시간 초과",
  "판정 실행 실패",
  "기준 미달",
  "환경 문제",
  "못 돌림",
  "판정한 문항 없음",
] as const;
export type FailureKind = (typeof FAILURE_KINDS)[number];

const LIMIT = /\b(?:PROVIDER_BLOCKED|MODEL_QUOTA_EXHAUSTED)\b/;
/** 한도에 걸린 반복에서는 함께 돌던 문항의 실행과 판정 모델도 실패한다. 이 종류만으로는 답이 틀렸다고 보지 않는다. */
const BY_LIMIT = ["모델 한도", "실행 실패", "판정 실행 실패"];
/** 답을 판정하지 못한 실패다. 다시 돌면 통과할 수 있다. */
const UNJUDGED_KINDS = [...BY_LIMIT, "환경 문제", "못 돌림"];

/** 판정까지 가지 못한 문항의 까닭 코드다(`EvalRunner`, `CheckReason`). 여기 없는 까닭은 답이 기준에 못 미친 것으로 본다. */
const UNJUDGED: Record<string, FailureKind> = {
  TIMED_OUT: "시간 초과",
  JUDGE_FAILED: "판정 실행 실패",
  ENVIRONMENT: "환경 문제",
  NOT_RUN: "못 돌림",
  CARD_FAILED: "실행 실패",
};

/**
 * 회귀 실행기가 적은 실패 글을 정해진 종류로 바꾼다. 글 자체는 버린다.
 * 평가 환경이 끊긴 것은 함께 남은 실행 오류나 한도 코드보다 먼저 본다.
 * 실행 오류가 있어도 서버가 답을 판정했으면(`판정`) 기준 미달이다. 한도에 가려 멈춤이 되지 않게 한다.
 */
export function failureKind(question: string, failure: string): FailureKind {
  if (question === "(실행)") return "환경 문제";
  if (question === "(칸 없음)") return "판정한 문항 없음";
  const codes = /^실행 실패\(([^)]*)\)/.exec(failure)?.[1];
  if (codes !== undefined) {
    if (failure.includes("), 판정 ")) return "기준 미달";
    const reason = /, 까닭 ([A-Z_]+)$/.exec(failure)?.[1] ?? "";
    if (reason === "ENVIRONMENT") return UNJUDGED.ENVIRONMENT;
    if (LIMIT.test(codes)) return "모델 한도";
    if (Object.hasOwn(UNJUDGED, reason)) return UNJUDGED[reason];
    return /\bTIMED_OUT\b/.test(codes) ? "시간 초과" : "실행 실패";
  }
  const reason = /^([A-Z_]+)(?:, 실행 오류\(|$)/.exec(failure)?.[1] ?? "";
  return Object.hasOwn(UNJUDGED, reason) ? UNJUDGED[reason] : "기준 미달";
}

/** 기준 미달을 나눠 적는 이름의 전부다. 여기 없는 채점 코드는 "그 밖" 으로만 적는다. */
export const MISSED_RULES = [
  "빠진 말",
  "쓰면 안 되는 말",
  "도구를 부르지 않음",
  "성공한 도구 호출 없음",
  "도구 성공 횟수 부족",
  "부르면 안 되는 도구",
  "도구 호출 횟수 초과",
  "묻지 않음",
  "뜻이 다름",
  "답 없음",
  "그 밖",
] as const;
export type MissedRule = (typeof MISSED_RULES)[number];

/** 서버의 채점 코드(`quality.expect.domain`)와 공개할 이름이다. */
const MISSED: ReadonlyMap<string, MissedRule> = new Map([
  ["MISSING_WORD", "빠진 말"],
  ["FORBIDDEN_WORD", "쓰면 안 되는 말"],
  ["MISSING_TOOL", "도구를 부르지 않음"],
  ["TOOL_NOT_SUCCEEDED", "성공한 도구 호출 없음"],
  ["TOO_FEW_CALLS", "도구 성공 횟수 부족"],
  ["FORBIDDEN_TOOL", "부르면 안 되는 도구"],
  ["TOOL_MAX_CALLS", "도구 호출 횟수 초과"],
  ["NO_ASK", "묻지 않음"],
  ["MEANING", "뜻이 다름"],
  ["NO_ANSWER", "답 없음"],
]);

/**
 * 기준 미달 하나가 어긴 기준의 이름이다. 횟수에는 정해진 이름만 센다.
 * 서버는 뜻 판정의 미달을 늘 혼자 돌려준다. 그 까닭에는 모델의 글이 들어, 다른 코드처럼 보이는 말이 있어도 세지 않는다.
 */
export function missedRules(failure: string): MissedRule[] {
  const judged = failure
    .replace(/^실행 실패\([^)]*\), 판정 /, "")
    .replace(/, 실행 오류\([^)]*\)$/, "");
  if (judged.startsWith("MEANING:")) return ["뜻이 다름"];
  const names = [...judged.matchAll(/(?:^|, )([A-Z][A-Z_]*)(?=[:,]|$)/g)].map(
    (match) => MISSED.get(match[1]) ?? "그 밖",
  );
  return names.length > 0 ? [...new Set(names)] : ["그 밖"];
}

/** 공개 글 하나의 최대 길이. 이보다 길면 뒤를 자르고 잘렸다고 적는다. */
export const PUBLIC_TEXT_LIMIT = 800;

const TOOL_NAME = /^[A-Za-z][A-Za-z0-9_]*$/;
const TOOL_CODES = new Set([
  "MISSING_TOOL",
  "FORBIDDEN_TOOL",
  "TOOL_NOT_SUCCEEDED",
  "TOO_FEW_CALLS",
  "TOOL_MAX_CALLS",
]);
/** 문항 기대에서 도구 이름만 읽는 칸이다. 인자나 다른 칸은 읽지 않는다. */
const TOOL_EXPECT_KEYS = [
  "tools",
  "noTools",
  "toolsSucceeded",
  "lastTurnNoTools",
  "lastTurnToolsSucceeded",
  "toolMaxCalls",
  "lastTurnToolMinCalls",
  "lastTurnMinCalls",
];

/**
 * 모델이 쓴 글을 데이터로만 보여 준다. 워크플로 명령, 멘션, HTML 로 읽히지 않게 바꾸고 길면 자른다.
 * 글이 아니거나 처리하지 못하면 null 이다. 없는 글을 만들지 않는다.
 */
export function showAsData(
  value: unknown,
  limit = PUBLIC_TEXT_LIMIT,
): string | null {
  try {
    if (typeof value !== "string") return null;
    if (!Number.isSafeInteger(limit) || limit < 1) throw new Error("길이");
    const text = value.replaceAll("\u0000", "").replace(/\r\n?/g, "\n").trim();
    if (!text) return null;
    const safe = text
      .replaceAll("&", "&amp;")
      .replaceAll("<", "&lt;")
      .replaceAll(">", "&gt;")
      .replaceAll("::", ":\u200b:")
      .replaceAll("##[", "##\u200b[")
      .replace(/@(?=[A-Za-z0-9_])/g, "@\u200b");
    const chars = [...safe];
    return chars.length > limit
      ? `${chars.slice(0, limit).join("")}…(잘림)`
      : safe;
  } catch {
    return null;
  }
}

function toolNamesOf(value: unknown, into: string[]): void {
  if (Array.isArray(value)) {
    for (const item of value)
      if (typeof item === "string" && TOOL_NAME.test(item)) into.push(item);
    return;
  }
  if (value && typeof value === "object")
    for (const key of Object.keys(value))
      if (TOOL_NAME.test(key)) into.push(key);
}

/** 문항 하나에서 공개할 질문, 답 기준, 도구 이름만 고른다. 시스템 글과 도구 인자는 읽지 않는다. */
export function publicQuestion(question: unknown): {
  text: string | null;
  meaning: string | null;
  tools: string[];
} {
  try {
    if (!question || typeof question !== "object")
      return { text: null, meaning: null, tools: [] };
    const row = question as { turns?: unknown; expect?: unknown };
    const texts: string[] = [];
    if (Array.isArray(row.turns))
      for (const turn of row.turns)
        if (
          turn &&
          typeof turn === "object" &&
          typeof (turn as { text?: unknown }).text === "string"
        )
          texts.push((turn as { text: string }).text);
    const tools: string[] = [];
    let meaning: string | null = null;
    if (row.expect && typeof row.expect === "object") {
      const expected = row.expect as Record<string, unknown>;
      if (typeof expected.meaning === "string" && expected.meaning.trim())
        meaning = expected.meaning;
      for (const key of TOOL_EXPECT_KEYS) toolNamesOf(expected[key], tools);
    }
    return {
      text: texts.length > 0 ? texts.join("\n") : null,
      meaning,
      tools: [...new Set(tools)],
    };
  } catch {
    return { text: null, meaning: null, tools: [] };
  }
}

/** 허용한 시나리오의 문항 원문이다. 허용하지 않은 이름은 빈 목록이다. */
export function questionPublic(
  name: string,
  packs: ReturnType<typeof readQualityBundles>,
): Map<string, ReturnType<typeof publicQuestion>> {
  if (!ALLOWED_SCENARIOS.includes(name)) return new Map();
  const found = packs.scenarios.get(name);
  if (!found) return new Map();
  try {
    const raw = JSON.parse(found.text) as RawScenario;
    const bundle =
      raw.bundle ??
      (JSON.parse(packs.files.get(`${raw.useBundle}.json`) ?? "null") as
        | RawScenario["bundle"]
        | null);
    const map = new Map<string, ReturnType<typeof publicQuestion>>();
    for (const question of bundle?.questions ?? []) {
      if (!question || typeof question.id !== "string") continue;
      map.set(question.id, publicQuestion(question));
    }
    return map;
  } catch {
    return new Map();
  }
}

/** 통과한 답 파일에서 비서 글만 고른다. 시스템 글과 다른 역할은 넣지 않는다. */
export function assistantAnswers(
  raw: unknown,
): { question: string; round: number; text: string }[] {
  try {
    if (!Array.isArray(raw)) return [];
    const answers = [];
    for (const item of raw) {
      if (!item || typeof item !== "object") continue;
      const row = item as {
        question?: unknown;
        round?: unknown;
        messages?: unknown;
      };
      if (typeof row.question !== "string" || !Number.isInteger(row.round))
        continue;
      if ((row.round as number) < 0 || !Array.isArray(row.messages)) continue;
      const parts: string[] = [];
      for (const message of row.messages) {
        if (!message || typeof message !== "object") continue;
        const msg = message as { role?: unknown; content?: unknown };
        if (msg.role !== "ASSISTANT" || typeof msg.content !== "string")
          continue;
        if (msg.content.trim()) parts.push(msg.content);
      }
      const text = showAsData(parts.join("\n"));
      if (text)
        answers.push({
          question: row.question,
          round: row.round as number,
          text,
        });
    }
    return answers;
  } catch {
    return [];
  }
}

/**
 * 기준 미달 글에서 도구 이름과 실패 이유를 읽는다. 목록에 없는 코드의 뒷부분은 적지 않는다.
 * 도구 이름 뒤에 붙은 인자는 버린다. 뜻 판정의 까닭은 모델의 글이라 데이터로만 적는다.
 */
export function readFailure(failure: string): {
  tools: string[];
  reason: string | null;
} {
  try {
    if (typeof failure !== "string") return { tools: [], reason: null };
    const judged = failure
      .replace(/^실행 실패\([^)]*\), 판정 /, "")
      .replace(/, 실행 오류\([^)]*\)$/, "");
    if (judged.startsWith("MEANING:")) {
      const reason = showAsData(judged.slice("MEANING:".length));
      return {
        tools: [],
        reason: reason ? `뜻이 다름: ${reason}` : "뜻이 다름",
      };
    }
    const marks = [...judged.matchAll(/(?:^|, )([A-Z][A-Z_]*)(?=[:,]|$)/g)];
    const tools: string[] = [];
    const reasons: string[] = [];
    for (let index = 0; index < marks.length; index += 1) {
      const code = marks[index][1];
      const label = MISSED.get(code);
      if (!label) continue;
      const start = (marks[index].index ?? 0) + marks[index][0].length;
      const end =
        index + 1 < marks.length
          ? (marks[index + 1].index ?? judged.length)
          : judged.length;
      const detail = judged
        .slice(start, end)
        .replace(/^:/, "")
        .replace(/,\s*$/, "");
      if (TOOL_CODES.has(code)) {
        const parsed =
          /^(?:lastTurn:)?([A-Za-z][A-Za-z0-9_]*(?:\|[A-Za-z][A-Za-z0-9_]*)*)(?::(\d+\/\d+))?$/.exec(
            detail,
          );
        const loose =
          /^(?:lastTurn:)?([A-Za-z][A-Za-z0-9_]*(?:\|[A-Za-z][A-Za-z0-9_]*)*)/.exec(
            detail,
          );
        const name = parsed?.[1] ?? loose?.[1] ?? "";
        for (const one of name.split("|"))
          if (one && !tools.includes(one)) tools.push(one);
        reasons.push(parsed?.[2] ? `${label} ${parsed[2]}` : label);
      } else if (
        (code === "MISSING_WORD" || code === "FORBIDDEN_WORD") &&
        detail &&
        detail !== "-"
      ) {
        const words = showAsData(detail);
        reasons.push(words ? `${label}: ${words}` : label);
      } else reasons.push(label);
    }
    return {
      tools,
      reason: reasons.length > 0 ? [...new Set(reasons)].join(", ") : null,
    };
  } catch {
    return { tools: [], reason: null };
  }
}

/** 스택은 Claude 구독으로만 돈다. 그 이름의 꼴이 아니면 적지 않는다. */
function publicModel(served: unknown): string {
  const model = String(served).split("/").at(-1)!;
  return /^(?:claude-[a-z]{1,20}(?:-[0-9]{1,8}){1,4}|sonnet)$/.test(model)
    ? model
    : "모름";
}

const count = (value: unknown): number => {
  const number = Number(value);
  if (!Number.isSafeInteger(number) || number < 0)
    throw new PublicError("결과 파일의 모양이 다르다");
  return number;
};

export type PublicCell = {
  name: string;
  passed: number;
  runs: number;
  seconds: number;
  models: string[];
  failures: Partial<Record<FailureKind, number>>;
  /** 기준 미달이 어긴 기준마다의 횟수다. 한 번에 여러 기준을 어길 수 있다 */
  missed: Partial<Record<MissedRule, number>>;
  /** 허용한 문항의 질문 원문. 근거가 없으면 없다 */
  questionText?: string;
  /** 문항이 정한 답의 뜻. 없는 문항은 없다 */
  meaningText?: string;
  /** 비서 답. 답 파일을 읽지 않았으면 없다 */
  answers?: { round: number; text: string }[];
  /** 이 칸의 문항 원문을 찾아 봤는지. 실행 칸은 보지 않는다 */
  looked: boolean;
  /** 문항이 적은 도구 이름 */
  specTools: string[];
  /** 실패 글에서 읽은 도구 이름. 인자는 없다 */
  failedTools: string[];
  /** 실패 이유. 횟수는 failures 와 missed 에 있다 */
  reasons: string[];
};

/** 보고서가 문항 원문과 답 파일을 건넬 때 쓴다. 없으면 결과 파일만 본다. */
export type PublicSource = {
  questions?: ReadonlyMap<string, ReturnType<typeof publicQuestion>>;
  answers?: unknown;
};
export type PublicResult = {
  outcome: "통과" | "실패" | "멈춤";
  /** 표 밖의 까닭이다. 정해진 글만 담는다 */
  reason?: string;
  /** 모델 한도에 걸렸을 때만 참이다 */
  limited?: boolean;
  /** 정한 반복만큼 돌지 않은 문항과 실제 횟수다 */
  missing: string[];
  cells: PublicCell[];
};

/** 회귀 결과(`result.json`)에서 공개할 칸만 골라 새로 만든다. 허용한 문항의 원문과 도구 이름, 실패 이유만 더한다. */
export function publicResult(
  record: unknown,
  { scenario, questions, repeat }: CheckedScenario & { scenario: string },
  commit: string,
  source?: PublicSource,
): PublicResult {
  const raw = record as {
    commit?: unknown;
    cells?: Record<string, unknown>[];
    stopped?: { reason?: unknown };
  };
  if (raw?.commit !== commit || !Array.isArray(raw.cells))
    return {
      outcome: "실패",
      reason: "이 커밋의 결과가 없다",
      missing: [],
      cells: [],
    };
  const savedAnswers =
    source && "answers" in source
      ? assistantAnswers(source.answers)
      : undefined;
  const cells = raw.cells.map((cell): PublicCell => {
    const question = String(cell.question);
    const known =
      questions.includes(question) ||
      question === "(실행)" ||
      question === "(칸 없음)";
    if (cell.scenario !== scenario || !known)
      throw new PublicError("결과에 모르는 칸이 있다");
    const failures: PublicCell["failures"] = {};
    const missed: PublicCell["missed"] = {};
    const failedTools: string[] = [];
    const reasons: string[] = [];
    for (const failure of cell.failures as unknown[]) {
      const kind = failureKind(question, String(failure));
      failures[kind] = (failures[kind] ?? 0) + 1;
      if (kind !== "기준 미달") continue;
      for (const rule of missedRules(String(failure)))
        missed[rule] = (missed[rule] ?? 0) + 1;
      const detail = readFailure(String(failure));
      for (const name of detail.tools)
        if (!failedTools.includes(name)) failedTools.push(name);
      if (detail.reason && !reasons.includes(detail.reason))
        reasons.push(detail.reason);
    }
    const special = question === "(실행)" || question === "(칸 없음)";
    const looked = source !== undefined && !special;
    const spec = looked ? source?.questions?.get(question) : undefined;
    const questionText = looked ? showAsData(spec?.text) : null;
    const meaningText = looked ? showAsData(spec?.meaning) : null;
    return {
      name: `${scenario}/${question}`,
      passed: count(cell.passed),
      runs: count(cell.runs),
      seconds: Math.round(count(cell.elapsedMs) / 1000),
      models: [...new Set((cell.models as unknown[]).map(publicModel))],
      failures,
      missed,
      ...(questionText ? { questionText } : {}),
      ...(meaningText ? { meaningText } : {}),
      ...(savedAnswers
        ? {
            answers: savedAnswers.flatMap((answer) =>
              answer.question === question
                ? [{ round: answer.round, text: answer.text }]
                : [],
            ),
          }
        : {}),
      looked,
      specTools: looked
        ? (spec?.tools ?? []).filter((name) => TOOL_NAME.test(name))
        : [],
      failedTools,
      reasons,
    };
  });
  // 회귀 실행기는 건너뛴 문항을 세지 않는다. 정한 문항이 정한 횟수만큼 돌았는지는 여기서 본다
  const missing = questions.flatMap((question) => {
    const name = `${scenario}/${question}`;
    const runs = cells.find((cell) => cell.name === name)?.runs ?? 0;
    return runs === repeat ? [] : [`${name}: ${runs}/${repeat}`];
  });
  const limited =
    LIMIT.test(String(raw.stopped?.reason ?? "")) ||
    cells.some((cell) => cell.failures["모델 한도"]);
  // 판정까지 간 실패와 환경 실패는 한도와 상관없이 실패다
  const failed = cells.some((cell) =>
    Object.keys(cell.failures).some(
      (kind) => !(limited && BY_LIMIT.includes(kind)),
    ),
  );
  if (limited)
    return failed
      ? {
          outcome: "실패",
          reason: "떨어진 칸이 있다. 모델 한도에도 걸려 끝까지 돌지 못했다",
          limited,
          missing,
          cells,
        }
      : {
          outcome: "멈춤",
          reason: LIMITED,
          limited,
          missing,
          cells,
        };
  const passed =
    !failed &&
    !raw.stopped &&
    cells.length > 0 &&
    missing.length === 0 &&
    cells.every((cell) => cell.passed === cell.runs);
  return { outcome: passed ? "통과" : "실패", missing, cells };
}

/** 앞 단계가 멈춘 실행의 결과다. 끝난 반복이 남았으면 그 칸과 모자란 횟수도 적고, 결론은 늘 실패다. */
export function stoppedResult(
  reason: string,
  record: unknown,
  checked: CheckedScenario & { scenario: string },
  commit: string,
  source?: PublicSource,
): PublicResult {
  const { missing, cells } =
    record === undefined
      ? { missing: [], cells: [] }
      : publicResult(record, checked, commit, source);
  return { outcome: "실패", reason: publicStop(reason), missing, cells };
}

function asLines(label: string, text: string): string[] {
  const parts = text.split("\n");
  if (parts.length === 1) return [`- ${label}: ${parts[0]}`];
  return [`- ${label}:`, ...parts.map((line) => `      ${line}`)];
}

/** 표 아래에 붙이는 원문이다. 근거가 없는 칸은 만들지 않는다. */
function evidenceLines(cell: PublicCell): string[] {
  try {
    if (
      !cell.looked &&
      cell.failedTools.length === 0 &&
      cell.reasons.length === 0
    )
      return [];
    const lines: string[] = [];
    if (cell.looked) {
      lines.push(
        ...(cell.questionText
          ? asLines("질문", cell.questionText)
          : ["- 질문: 원문 없음"]),
      );
      if (cell.meaningText) lines.push(...asLines("답 기준", cell.meaningText));
      if (cell.answers && cell.answers.length === 0)
        lines.push("- 답: 원문 없음");
      for (const answer of cell.answers ?? [])
        lines.push(...asLines(`답 ${answer.round}회`, answer.text));
      if (cell.specTools.length > 0)
        lines.push(`- 도구: ${cell.specTools.join(", ")}`);
    }
    if (cell.failedTools.length > 0)
      lines.push(`- 실패 도구: ${cell.failedTools.join(", ")}`);
    if (cell.reasons.length > 0)
      lines.push(`- 실패 이유: ${cell.reasons.join(" / ")}`);
    return lines;
  } catch {
    return ["- 원문을 표시하지 못했다"];
  }
}

const failureText = (
  { failures, missed }: Pick<PublicCell, "failures" | "missed">,
  shown: (kind: FailureKind) => boolean = () => true,
): string => {
  const rules = MISSED_RULES.filter((rule) => missed[rule])
    .map((rule) => `${rule} ${missed[rule]}번`)
    .join(", ");
  return FAILURE_KINDS.filter((kind) => failures[kind] && shown(kind))
    .map(
      (kind) =>
        `${kind} ${failures[kind]}번${kind === "기준 미달" && rules ? `(${rules})` : ""}`,
    )
    .join(", ");
};

export function renderPublic(
  result: PublicResult,
  about: { commit: string; scenario: string; repeat: number },
): string {
  const models = [...new Set(result.cells.flatMap((cell) => cell.models))];
  const lines = [
    `## 실제 모델 회귀: ${result.outcome}${result.outcome === "멈춤" ? "(통과가 아니다. 끝까지 돌지 못했다)" : ""}`,
    "",
    `- 시나리오: \`${about.scenario}\``,
    `- 커밋: \`${about.commit}\``,
    `- 모델: ${models.join(", ") || "모름"}`,
    `- 정한 반복: ${about.repeat}번`,
    ...(result.reason ? [`- 까닭: ${result.reason}`] : []),
    ...(result.missing.length > 0
      ? [`- 못 돌린 문항: ${result.missing.join(", ")}`]
      : []),
  ];
  if (result.cells.length > 0)
    lines.push(
      "",
      "| 칸 | 통과 | 실패 종류 | 모델 | 걸린 시간(초) |",
      "| --- | --- | --- | --- | --- |",
      ...result.cells.map(
        (cell) =>
          `| ${cell.name} | ${cell.passed}/${cell.runs} | ${failureText(cell) || "-"} | ${cell.models.join(", ") || "-"} | ${cell.seconds} |`,
      ),
    );
  for (const cell of result.cells) {
    const extra = evidenceLines(cell);
    if (extra.length === 0) continue;
    lines.push("", `### ${cell.name}`, ...extra);
  }
  return lines.join("\n") + "\n";
}

// ---------- main 에서 저절로 돈 결과 ----------

/** 시나리오를 여럿 돌린 결과다. 기록하는 job 에 이 값만 넘긴다. */
export type MainResult = {
  /** 끝까지 확인한 시나리오다. 틀린 것도 다시 돌리지 않으므로 여기 든다 */
  finished: string[];
  /** 정한 횟수를 모두 통과한 시나리오다. 입력이 그대로면 다음 실행이 이 결과를 쓴다 */
  passed: { scenario: string; models: string[]; count: number }[];
  /** 틀린 시나리오와 이슈에 적을 줄이다 */
  failures: { scenario: string; lines: string[] }[];
  /** 답을 판정하지 못해 남긴 시나리오를 이슈에 적을 줄이다 */
  unjudged: string[];
  /** 다 돌지 못한 까닭이다. 정해진 글만 담는다 */
  stopped?: string;
};

/** 결함이 아니라 다음 실행이 이어서 돌면 되는 멈춤이다. */
export const isPause = (stopped: string) =>
  stopped === LIMITED || stopped === overTime("run");

/** 시나리오의 실패를 이슈에 적을 줄이다. 한도에 걸렸으면 한도 때문일 수 있는 실패는 넣지 않는다. */
function failureLines(result: PublicResult, limited = false): string[] {
  const shown = (kind: string) => !(limited && BY_LIMIT.includes(kind));
  return [
    ...(result.missing.length > 0 && !limited
      ? [`- 못 돌린 문항: ${result.missing.join(", ")}`]
      : []),
    ...result.cells.flatMap((cell) => {
      const kinds = failureText(cell, shown);
      return kinds
        ? [
            `- ${cell.name}: 통과 ${cell.passed}/${cell.runs}, ${kinds} (${cell.models.join(", ") || "모델 모름"})`,
            ...evidenceLines(cell).map((line) => `  ${line}`),
          ]
        : [];
    }),
  ];
}

/**
 * 돌린 순서대로 끝난 시나리오와 틀린 시나리오를 가른다. `read` 는 다 돈 기록만 돌려주고, 돌지 않았거나 끊긴 시나리오는 undefined 다.
 * 실패가 답을 판정하지 못한 것뿐이면 끝난 것으로 보지 않는다. 한도가 실행 실패로만 와서 마지막 한두 번이 깨질 때가 있다.
 */
export function mainResult(
  checked: ReadonlyMap<string, CheckedScenario>,
  read: (scenario: string) => unknown,
  commit: string,
  stop?: string,
  sourceFor?: (scenario: string) => PublicSource,
): MainResult & { results: [string, PublicResult][] } {
  const finished: string[] = [];
  const passed: MainResult["passed"] = [];
  const failures: MainResult["failures"] = [];
  const unjudged: PublicResult[] = [];
  const results: [string, PublicResult][] = [];
  let stopped = stop === undefined ? undefined : publicStop(stop);
  for (const [scenario, it] of checked) {
    const record = read(scenario) as { stopped?: unknown } | undefined;
    if (record === undefined) break;
    let source: PublicSource | undefined;
    try {
      source = sourceFor?.(scenario);
    } catch {
      source = undefined;
    }
    const result = publicResult(record, { ...it, scenario }, commit, source);
    results.push([scenario, result]);
    const kinds = result.cells.flatMap((cell) => Object.keys(cell.failures));
    const wrong = kinds.some((kind) => !UNJUDGED_KINDS.includes(kind));
    if (record.stopped) stopped = result.limited ? LIMITED : HALTED;
    if (wrong || (kinds.length === 0 && !record.stopped)) {
      finished.push(scenario);
      if (result.outcome === "실패")
        failures.push({
          scenario,
          lines: failureLines(result, result.limited),
        });
      if (result.outcome === "통과")
        passed.push({
          scenario,
          models: [...new Set(result.cells.flatMap((cell) => cell.models))],
          count: it.repeat,
        });
    } else unjudged.push(result);
    if (record.stopped) break;
  }
  if (results.length < checked.size) stopped ??= publicStop("");
  return {
    finished,
    passed,
    failures,
    // 한도에 걸린 실행에서는 앞 시나리오의 실행 실패도 한도 때문일 수 있다. 환경 문제는 그대로 알린다
    unjudged: unjudged.flatMap((it) => failureLines(it, stopped === LIMITED)),
    results,
    ...(stopped ? { stopped } : {}),
  };
}

function renderMain(
  { finished, failures, stopped, results }: ReturnType<typeof mainResult>,
  checked: ReadonlyMap<string, CheckedScenario>,
  commit: string,
): string {
  const left = [...checked.keys()].filter((name) => !finished.includes(name));
  return [
    `## main 확인: 끝낸 시나리오 ${finished.length}개, 틀린 시나리오 ${failures.length}개, 남은 시나리오 ${left.length}개`,
    "",
    `- 커밋: \`${commit}\``,
    `- 멈춘 까닭: ${stopped ?? "없음"}`,
    `- 다음 실행이 이어서 돌 시나리오: ${left.join(", ") || "없음"}`,
    "",
    ...results.map(([scenario, result]) =>
      renderPublic(result, { commit, scenario, ...checked.get(scenario)! }),
    ),
  ].join("\n");
}

// ---------- 스택 ----------

/** `local-stack.ts` 의 오래 걸리는 단계 이름이다. 띄우다 멈춘 자리를 알릴 때 이 이름만 적는다. */
export const STACK_STAGES = [
  "build-hermes-base",
  "build-browser",
  "build-browser-user",
  "build-connectors",
  "build-sandbox",
  "build-backend",
  "build-images",
  "network-up",
  "compose-up",
  "restart-hermes",
  "wait-hermes",
];

/** 띄우기의 기록에서 정해진 까닭만 고른다. 기록 자체는 보이지 않는다. */
export function stackFailure(log: string): string {
  const stage = STACK_STAGES.find((name) =>
    log.includes(`${name} 실패 (exit `),
  );
  const disk = /no space left on device/i.test(log);
  return `스택을 띄우지 못했다(${stage ?? "단계 모름"}${disk ? ", 디스크 부족" : ""})`;
}

const STEP_MINUTES = { up: 70, run: 90 } as const;
const overTime = (name: keyof typeof STEP_MINUTES) =>
  `${name} 단계가 시간 상한 ${STEP_MINUTES[name]}분을 넘었다`;
const NO_ANSWER = "토큰을 저장하지 못했다(스택이 답하지 않음)";
const NOT_REFLECTED = "저장한 토큰이 스택에 반영되지 않았다";
const RUNNER_FAILED = "회귀 실행기가 돌지 못했다";
const LIMITED = "모델 한도에 걸려 멈췄다";
const HALTED =
  "회귀 실행기가 멈췄다. 실행이 연이어 실패했거나 환경을 되돌리지 못했다. 모델 한도인지는 확인되지 않았다";

/** 앞 단계가 파일에 남긴 까닭 가운데 정해 둔 글만 돌려준다. PR 의 코드도 그 파일을 고칠 수 있어 그대로 옮기지 않는다. */
export function publicStop(reason: string): string {
  const fixed = [
    overTime("up"),
    overTime("run"),
    NO_ANSWER,
    NOT_REFLECTED,
    RUNNER_FAILED,
    LIMITED,
    HALTED,
    ...["", ...STACK_STAGES].flatMap((stage) =>
      ["", "no space left on device"].map((disk) =>
        stackFailure(`${stage} 실패 (exit 1) ${disk}`),
      ),
    ),
  ];
  return fixed.includes(reason) ||
    /^토큰을 저장하지 못했다 \(HTTP \d{3}\)$/.test(reason)
    ? reason
    : "앞 단계가 멈췄다(까닭 모름)";
}

/** 스택과 회귀 실행기에 줄 환경이다. PR 의 코드이므로 workflow 의 토큰과 명령 파일 자리를 넘기지 않는다. */
export function childEnv(env: NodeJS.ProcessEnv): NodeJS.ProcessEnv {
  return Object.fromEntries(
    Object.entries(env).filter(
      ([key]) =>
        !/^(?:GITHUB_|ACTIONS_|RUNNER_|GH_|MODEL_REGRESS_|CLAUDE_|ANTHROPIC_)/.test(
          key,
        ),
    ),
  );
}

const required = (key: string): string => {
  const value = process.env[key];
  if (!value) throw new PublicError(`${key} 가 없다`);
  return value;
};

const workFile = (name: string): string => {
  const dir = required("MODEL_REGRESS_WORK");
  mkdirSync(dir, { recursive: true });
  return join(dir, name);
};

/** 앞 단계가 멈춘 까닭을 남겨 report 가 적게 한다. */
const leaveStop = (reason: string) =>
  writeFileSync(workFile("stopped.txt"), reason);
function stop(reason: string): never {
  leaveStop(reason);
  throw new PublicError(reason);
}

/** 고정한 커밋의 스크립트를 돌린다. 출력은 파일로만 받는다. `over` 는 시간 상한에 끊겼을 때 참이다. */
function runTarget(
  name: keyof typeof STEP_MINUTES,
  args: string[],
  timeout = STEP_MINUTES[name] * 60_000,
  env: NodeJS.ProcessEnv = {},
): { status: number | null; log: string; over: boolean } {
  const file = workFile(`${name}.log`);
  const out = openSync(file, "w", 0o600);
  const result = spawnSync(process.execPath, args, {
    cwd: required("MODEL_REGRESS_TARGET"),
    env: { ...childEnv(process.env), ...env },
    stdio: ["ignore", out, out],
    timeout,
  });
  closeSync(out);
  return {
    status: result.status,
    log: readFileSync(file, "utf-8"),
    over:
      (result.error as NodeJS.ErrnoException | undefined)?.code === "ETIMEDOUT",
  };
}

/** 돌릴 시나리오를 도는 순서대로 확인한다. 사람이 시작한 실행은 하나만 받는다. */
function target(): Map<string, CheckedScenario> {
  const names = fromMain()
    ? required("QUEUE").split(" ")
    : [required("SCENARIO")];
  const bundles = readQualityBundles(required("MODEL_REGRESS_TARGET"));
  return new Map(names.map((name) => [name, checkScenario(name, bundles)]));
}

/** 사람이 고른 PR 의 커밋이다. 돌려도 되는 PR 이 아니면 거절한다. */
export async function pullCommit(): Promise<string> {
  const number = pullNumber(process.env.PR_NUMBER ?? "");
  const read = process.env.READ_COMMIT ?? "";
  const repository = required("GITHUB_REPOSITORY");
  const response = await fetch(
    `https://api.github.com/repos/${repository}/pulls/${number}`,
    {
      headers: {
        Accept: "application/vnd.github+json",
        Authorization: `Bearer ${required("GH_TOKEN")}`,
      },
      signal: AbortSignal.timeout(30_000),
    },
  );
  if (!response.ok)
    throw new PublicError(`PR 을 읽지 못했다 (HTTP ${response.status})`);
  return pinnedCommit((await response.json()) as PullView, repository, read);
}

async function pin(): Promise<void> {
  const sha = fromMain() ? mainCommit(process.env) : await pullCommit();
  appendFileSync(required("GITHUB_OUTPUT"), `sha=${sha}\n`);
  console.log(`커밋 ${sha} 로 고정했다`);
}

function up(): void {
  workFile("");
  // 로그인하지 않는 자리표시 주소다. 관리자 호출은 스택이 만든 비밀값으로 서명한다
  writeFileSync(
    required("FOS_LOCAL_ENV"),
    "ASSISTANT_FIRST_ADMIN_EMAIL=regress@quality.invalid\n",
    { mode: 0o600 },
  );
  const { status, log, over } = runTarget("up", [
    "infra/local/local-stack.ts",
    "up",
  ]);
  if (over) stop(overTime("up"));
  if (status !== 0) stop(stackFailure(log));
  console.log("스택을 띄웠다");
}

type Request = (
  token: string,
  method: string,
  route: string,
  body?: unknown,
) => Promise<Response>;

/** 토큰을 요청 본문으로만 넣는다. Claude 범주가 켜지기 전이면 409 이므로 감시가 켤 때까지 다시 한다. */
export async function saveToken(
  value: string,
  provider: string,
  admin: () => string,
  request: Request,
  wait: (ms: number) => Promise<unknown> = sleep,
): Promise<void> {
  let status = 0;
  for (let attempt = 0; attempt < 24; attempt += 1) {
    if (attempt > 0) await wait(5_000);
    const response = await request(
      admin(),
      "PUT",
      `/ai-subscriptions/${provider}`,
      {
        value,
      },
    );
    await response.body?.cancel();
    if (response.ok) return;
    status = response.status;
    if (status !== 409) break;
  }
  throw new PublicError(`토큰을 저장하지 못했다 (HTTP ${status})`);
}

async function token(): Promise<void> {
  const value = required("CLAUDE_CODE_OAUTH_TOKEN");
  // 슬롯의 자리는 환경 변수로 정해지므로 쓰는 단계에서만 불러온다
  const { adminToken, call } =
    await import("../../../infra/local/shared/api.ts");
  const { DATA_ROOT, dataPaths } =
    await import("../../../infra/local/shared/config.ts");
  const { SUBSCRIPTION, sourceToken } =
    await import("../../../infra/local/model-account/personal-subscription.ts");
  try {
    await saveToken(value, SUBSCRIPTION.id, adminToken, call);
  } catch (error) {
    stop(error instanceof PublicError ? error.message : NO_ANSWER);
  }
  // 회귀 실행기는 관리자 profile 에 토큰이 있을 때 모델을 Claude 로 맞춘다. 반영이 늦으면 여기서 기다린다
  const home = dataPaths(DATA_ROOT).hermesHome;
  for (let i = 0; i < 24 && sourceToken(home) === undefined; i += 1)
    await sleep(5_000);
  if (sourceToken(home) === undefined) stop(NOT_REFLECTED);
  console.log("토큰을 스택에 넣었다");
}

/** 시나리오마다 결과 자리를 나눈다. 여럿을 돌려도 어느 시나리오의 기록인지 자리로 안다. */
const resultHome = (scenario: string) =>
  join(required("FOS_LOCAL_REGRESS_HOME"), scenario);

function run(): void {
  const deadline = Date.now() + STEP_MINUTES.run * 60_000;
  for (const scenario of target().keys()) {
    const left = deadline - Date.now();
    const { status, over } =
      left <= 0
        ? { status: null, over: true }
        : runTarget(
            "run",
            ["scripts/dev/local-regress.ts", "--scenario", scenario],
            left,
            { FOS_LOCAL_REGRESS_HOME: resultHome(scenario) },
          );
    if (over && fromMain()) {
      // 끝난 시나리오까지만 적고 나머지는 다음 실행이 이어서 돈다
      leaveStop(overTime("run"));
      break;
    }
    if (over) stop(overTime("run"));
    // 1 은 통과하지 못한 칸이 있다는 뜻이다. 결론은 report 가 낸다
    if (status !== 0 && status !== 1) stop(RUNNER_FAILED);
    // 한도나 연이은 실행 실패로 멈췄으면 다음 시나리오도 같은 까닭으로 실패한다
    if (
      (readRun(scenario, FINISHED).record as { stopped?: unknown } | undefined)
        ?.stopped
    )
      break;
  }
  console.log("시나리오를 돌렸다");
}

const FINISHED = ["result.json"];

/**
 * 그 시나리오의 가장 최근 기록과, 같은 자리의 답 파일이다.
 * 다 돌지 못한 것도 읽으려면 끝난 반복까지의 `progress.json` 을 함께 준다.
 * 답 파일을 읽지 못하면 빈 목록이다. 답을 만들지 않는다.
 */
function readRun(
  scenario: string,
  files: string[],
): { record: unknown; answers: unknown } {
  const root = resultHome(scenario);
  const latest = existsSync(root)
    ? readdirSync(root)
        .sort()
        .flatMap((dir) => files.map((name) => join(root, dir, name)))
        .filter((file) => existsSync(file))
        .at(-1)
    : undefined;
  if (!latest) return { record: undefined, answers: [] };
  const answersFile = join(dirname(latest), "answers.json");
  let answers: unknown = [];
  if (existsSync(answersFile)) {
    try {
      answers = JSON.parse(readFileSync(answersFile, "utf8"));
    } catch {
      answers = [];
    }
  }
  return { record: JSON.parse(readFileSync(latest, "utf8")), answers };
}

function sourceOf(
  scenario: string,
  packs: ReturnType<typeof readQualityBundles>,
  answers: unknown,
): PublicSource {
  return { questions: questionPublic(scenario, packs), answers };
}

function report(): number {
  const commit = required("TARGET_SHA");
  if (!SHA.test(commit)) throw new PublicError("커밋이 틀렸다");
  const checked = target();
  const file = workFile("stopped.txt");
  const stopped = existsSync(file) ? readFileSync(file, "utf-8") : undefined;
  if (fromMain()) return reportMain(checked, commit, stopped);
  const [[scenario, it]] = checked;
  const about = { ...it, scenario };
  const loaded = readRun(scenario, ["progress.json", ...FINISHED]);
  const packs = readQualityBundles(required("MODEL_REGRESS_TARGET"));
  const source = sourceOf(scenario, packs, loaded.answers);
  const result: PublicResult =
    stopped === undefined
      ? publicResult(loaded.record, about, commit, source)
      : stoppedResult(stopped, loaded.record, about, commit, source);
  show(renderPublic(result, { commit, scenario, repeat: it.repeat }));
  if (result.outcome === "멈춤")
    console.log("::warning::모델 한도에 걸려 끝까지 돌지 못했다");
  return result.outcome === "실패" ? 1 : 0;
}

/** 기록하는 job 에 넘길 값도 낸다. 한도와 시간 상한에서 멈춘 것은 실패로 끝내지 않는다. */
function reportMain(
  checked: Map<string, CheckedScenario>,
  commit: string,
  stop?: string,
): number {
  const packs = readQualityBundles(required("MODEL_REGRESS_TARGET"));
  const runs = new Map(
    [...checked.keys()].map((scenario) => [
      scenario,
      readRun(scenario, FINISHED),
    ]),
  );
  const result = mainResult(
    checked,
    (scenario) => runs.get(scenario)?.record,
    commit,
    stop,
    (scenario) => sourceOf(scenario, packs, runs.get(scenario)?.answers ?? []),
  );
  show(renderMain(result, checked, commit));
  const { finished, passed, failures, unjudged, stopped } = result;
  const output: MainResult = {
    finished,
    passed,
    failures,
    unjudged,
    stopped,
  };
  appendFileSync(
    required("GITHUB_OUTPUT"),
    `result=${JSON.stringify(output)}\n`,
  );
  if (stopped) console.log(`::warning::${stopped}`);
  return failures.length + unjudged.length > 0 || (stopped && !isPause(stopped))
    ? 1
    : 0;
}

function show(text: string): void {
  console.log(text);
  appendFileSync(required("GITHUB_STEP_SUMMARY"), text);
}

if (import.meta.main) {
  const steps: Record<string, () => unknown> = {
    pin,
    scenario: () => {
      target();
      console.log("시나리오를 확인했다");
    },
    up,
    token,
    run,
    report,
  };
  try {
    const step = steps[process.argv[2] ?? ""];
    if (!step)
      throw new PublicError(
        "pin, scenario, up, token, run, report 중 하나를 준다",
      );
    const code = await step();
    process.exit(typeof code === "number" ? code : 0);
  } catch (error) {
    // 정해진 글이 아니면 내용이 섞였을 수 있어 종류만 알린다
    console.error(
      error instanceof PublicError
        ? error.message
        : "예상하지 못한 오류로 멈췄다",
    );
    process.exit(2);
  }
}
