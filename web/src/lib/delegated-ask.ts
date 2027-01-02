/**
 * 맡은 에이전트가 일 카드에 올린 질문 카드의 값이다. 카드 응답의 모양은 `docs/features/agent/delegated-ask/design.md` 의 「카드 응답」,
 * 상태와 닫힘 문구는 같은 문서의 「질문의 상태」, 답 API 는 「답하기」 가 갖는다.
 *
 * 질문 모양은 비서의 선택 카드(`ask.ts`)와 같고 질문마다 왜 묻는지 한 줄과 권장 이유가 더해진다. 서버가 모양을 검사해 저장하므로 웹은
 * 그릴 수 있는 모양인지만 다시 확인하고, 틀린 카드는 버린다. 질문 글은 맡은 에이전트가 쓴 글이라 화면은 평문으로만 그린다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import type { AgentLabel } from "./delegation.ts";
import { keepValidRows } from "../../packages/shared/src/lib/control-plane-log.ts";
import {
  MAX_DESCRIPTION,
  MAX_HEADER,
  MAX_LABEL,
  MAX_OPTIONS,
  MAX_QUESTIONS,
  MAX_TEXT,
  type AskOption,
  type AskQuestion,
} from "./ask.ts";
import { emojiOf } from "./block-text.ts";

/** 질문의 상태다. 서버의 `AskState` 와 같은 값이다 */
export type DelegatedAskState = "OPEN" | "ANSWERED" | "CLOSED";

/** 닫힌 까닭이다. 그만둔 일이면 `STOPPED`, 실패하거나 다시 맡겨 끝난 일이면 `ENDED` 다 */
export type DelegatedAskClosedReason = "STOPPED" | "ENDED";

/**
 * 일 카드나 하위 작업 줄 안의 질문 카드 하나다. 서버의 `WorkAskView` 와 같은 모양이고, 질문 목록이 있어 그대로 선택 카드(`Ask`)로 그린다.
 * 화면은 웹 라우트가 읽은 값을 그대로 받으므로 칸 모양을 바꾸지 않는다
 */
export type DelegatedAsk = {
  /** 물은 실행 번호다. 답 API 의 주소에 쓴다 */
  askId: number;
  /** 물은 에이전트다. 줄의 맡은 에이전트와 다르면(손자의 질문) 화면이 이름표로 보인다 */
  agent: AgentLabel | null;
  questions: AskQuestion[];
  state: DelegatedAskState;
  /** 닫힘일 때만 있다 */
  closedReason: DelegatedAskClosedReason | null;
  /** 답한 뒤 질문마다 고른 값이다. 그 밖은 null 이다 */
  answers: string[][] | null;
  askedAt: string;
};

/** 답 API 의 성공 답이다. 서버의 `AskAnswerResponse` 다 */
export type AskAnswer = {
  askId: number;
  state: DelegatedAskState;
  answers: string[][] | null;
};

/**
 * 선택지 설명의 상한이다. 저장 선택지의 설명은 서버가 저장할 제목과 내용(서버의 `AskSave` 상한)으로 만들어 비서의 선택 카드보다 길다.
 * 짧게 잡으면 카드 전체가 버려진다
 */
const MAX_SHOWN_DESCRIPTION = 2400;

const STATES: readonly DelegatedAskState[] = ["OPEN", "ANSWERED", "CLOSED"];
const PATH = "/api/v1/chat/conversations/:id/tasks";

/** 카드 응답의 `asks` 를 계약대로 읽는다. 모양이 틀린 질문 카드는 버린다 */
export function safeDelegatedAsks(value: unknown): DelegatedAsk[] {
  return keepValidRows(
    Array.isArray(value) ? value : [],
    safeDelegatedAsk,
    PATH,
  );
}

/** 닫힌 질문 카드 아래의 한 줄이다(스펙 DECISION13) */
export function delegatedAskClosedText(
  reason: DelegatedAskClosedReason | null,
): string {
  return reason === "STOPPED" ? "그만둔 일이에요" : "끝나지 못한 일이에요";
}

/** 열린 질문을 그만둔 일의 닫힌 질문으로 바꾼다. 화면이 그만둔 카드와 줄을 서버보다 먼저 접을 때 쓴다 */
export function closeOpenAsks(asks: readonly DelegatedAsk[]): DelegatedAsk[] {
  return asks.map((ask) =>
    ask.state === "OPEN"
      ? { ...ask, state: "CLOSED", closedReason: "STOPPED" }
      : ask,
  );
}

/** 답 API 의 성공 답을 읽는다. 모양이 틀리면 null 이다 */
export function safeAskAnswer(value: unknown): AskAnswer | null {
  const row = record(value);
  if (row === null) return null;
  const state = row.state as DelegatedAskState;
  if (!isId(row.askId) || !STATES.includes(state)) return null;
  const answers = row.answers === null ? null : answerLists(row.answers);
  if (answers === undefined) return null;
  return { askId: row.askId, state, answers };
}

/**
 * 답 라우트가 받을 `answers` 다. 질문마다 고른 선택지 이름이나 직접 입력한 글의 배열이다. 질문 수와 선택지 수의 상한(직접 입력 하나를 더한 수),
 * 글 길이 상한 안에서만 받는다. 질문과 맞는지는 Control Plane 이 본다. 틀리면 null 이다
 */
export function safeAnswersBody(value: unknown): string[][] | null {
  const answers = answerLists(value);
  if (
    answers === undefined ||
    answers.length === 0 ||
    answers.length > MAX_QUESTIONS ||
    answers.some(
      (values) =>
        values.length === 0 ||
        values.length > MAX_OPTIONS + 1 ||
        values.some(
          (text) => text.trim().length === 0 || text.length > MAX_TEXT,
        ),
    )
  )
    return null;
  return answers;
}

/** 번호는 질문별로 받고, 그 질문에 실제로 있는 선택지인지는 서버가 확인한다. */
export function validOptionIndexes(
  value: unknown,
  questions: number,
): value is number[][] {
  return (
    Array.isArray(value) &&
    value.length === questions &&
    value.every(
      (row) =>
        Array.isArray(row) &&
        row.length <= MAX_OPTIONS &&
        row.every(
          (index) =>
            Number.isInteger(index) && index >= 0 && index < MAX_OPTIONS,
        ),
    )
  );
}

function safeDelegatedAsk(value: unknown): DelegatedAsk | null {
  const row = record(value);
  if (row === null) return null;
  const state = row.state as DelegatedAskState;
  if (
    !isId(row.askId) ||
    !STATES.includes(state) ||
    typeof row.askedAt !== "string" ||
    !Array.isArray(row.questions)
  )
    return null;
  const questions = row.questions.map(safeQuestion);
  if (
    questions.length === 0 ||
    questions.length > MAX_QUESTIONS ||
    questions.some((question) => question === null)
  )
    return null;
  const answers =
    row.answers === null || row.answers === undefined
      ? null
      : answerLists(row.answers);
  if (answers === undefined) return null;
  const closedReason =
    row.closedReason === "STOPPED" || row.closedReason === "ENDED"
      ? row.closedReason
      : null;
  return {
    askId: row.askId,
    agent: record(row.agent) as AgentLabel | null,
    questions: questions as AskQuestion[],
    state,
    closedReason: state === "CLOSED" ? (closedReason ?? "ENDED") : null,
    answers: state === "ANSWERED" ? answers : null,
    askedAt: row.askedAt,
  };
}

function safeQuestion(value: unknown): AskQuestion | null {
  const row = record(value);
  if (row === null || !Array.isArray(row.options)) return null;
  const text = trimmed(row.text, MAX_TEXT);
  const header = trimmed(row.header, MAX_HEADER);
  const why = trimmed(row.why, MAX_TEXT);
  const reason = trimmed(row.reason, MAX_DESCRIPTION);
  if (
    text === undefined ||
    text === null ||
    header === undefined ||
    why === undefined ||
    reason === undefined ||
    row.options.length > MAX_OPTIONS
  )
    return null;
  const options = row.options.map(safeOption);
  if (options.some((option) => option === null)) return null;
  const labels = (options as AskOption[]).map((option) => option.label);
  // 같은 이름의 선택지가 둘이면 어느 것을 골랐는지 구분할 수 없다.
  if (new Set(labels).size !== labels.length) return null;
  return {
    header,
    text,
    multiple: row.multiple === true,
    options: options as AskOption[],
    why,
    reason: options.length === 0 ? null : reason,
  };
}

function safeOption(value: unknown): AskOption | null {
  const row = record(value);
  if (row === null) return null;
  const label = trimmed(row.label, MAX_LABEL);
  const description = trimmed(row.description, MAX_SHOWN_DESCRIPTION);
  if (label === undefined || label === null || description === undefined)
    return null;
  return {
    label,
    description,
    emoji: emojiOf(typeof row.emoji === "string" ? row.emoji : undefined),
    recommended: row.recommended === true,
  };
}

/** 앞뒤 공백을 지운 글이다. 비었거나 없으면 null, 글이 아니거나 상한을 넘으면 undefined 다 */
function trimmed(value: unknown, max: number): string | null | undefined {
  if (value === null || value === undefined) return null;
  if (typeof value !== "string") return undefined;
  const text = value.trim();
  if (text.length === 0) return null;
  return text.length > max ? undefined : text;
}

/** 글 배열의 배열이다. 모양이 틀리면 undefined 다 */
function answerLists(value: unknown): string[][] | undefined {
  if (!Array.isArray(value)) return undefined;
  if (
    !value.every(
      (values) =>
        Array.isArray(values) &&
        values.every((text) => typeof text === "string"),
    )
  )
    return undefined;
  return value as string[][];
}

function record(value: unknown): Record<string, unknown> | null {
  return value && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

function isId(value: unknown): value is number {
  return Number.isInteger(value) && (value as number) > 0;
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 일 카드 질문 칸을 모두 받는지 타입 검사가 본다 */
export const DELEGATED_ASK_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["WorkAskView"], DelegatedAsk>,
] = [{}];
