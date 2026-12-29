import {
  createErrorReport,
  errorClass,
  type Diagnostic,
} from "../../core/runtime/mcp-errors.ts";
import { ID, BLOCKED } from "./constants.ts";

export class GmailError extends Error {
  constructor(
    readonly code: string,
    readonly extra?: Record<string, unknown>,
    readonly diagnostic?: Diagnostic,
  ) {
    super(code);
  }
}

/** 읽기 상한에 닿은 실패의 진단 까닭이다. */
export const DEADLINE = "deadline";

/** 읽기 상한에 닿아 멈췄다. 쓰기를 보내기 전에만 생기므로 아무것도 바뀌지 않았다. */
export const deadlineError = (stage: string) =>
  new GmailError("GMAIL_UNAVAILABLE", undefined, { stage, reason: DEADLINE });
export const isDeadline = (error: unknown) =>
  error instanceof GmailError && error.diagnostic?.reason === DEADLINE;

/** 구글이 오늘 쓸 수 있는 호출을 다 썼다고 답했다. 하루 한도로 확인되지 않은 호출 한도(`GMAIL_UNAVAILABLE`)와 나눠 알린다. */
export const DAILY_LIMIT = "GMAIL_DAILY_LIMIT";
export const isDailyLimit = (error: unknown) =>
  error instanceof GmailError && error.code === DAILY_LIMIT;

/** 보낸 쓰기의 답을 받지 못해 됐는지 모르는 실패인가. */
export const isOutcomeUnknown = (error: unknown) =>
  !(error instanceof GmailError) || error.code.endsWith("_UNKNOWN");

/**
 * 메일함을 바꾸기 전에 멈춘 실패에 바뀐 메일이 0통이라고 적는다. 부르는 쪽(`Gmail.failure`)이 바꾸기 전인지 확인한다.
 * 모르는 예외는 `GMAIL_UNAVAILABLE` 로 바꾸고 종류만 진단 칸에 남긴다. 예외의 글에는 메일의 내용이나 주소가 섞일 수 있다.
 * 까닭이 코드로 분명한 다른 실패는 그대로 둔다.
 */
export function withNothingChanged(error: unknown) {
  if (!(error instanceof GmailError))
    return new GmailError(
      "GMAIL_UNAVAILABLE",
      { changed_count: 0 },
      { stage: "unknown", error_class: errorClass(error) },
    );
  if (error.code !== "GMAIL_UNAVAILABLE" && !isDailyLimit(error)) return error;
  return new GmailError(
    error.code,
    { ...error.extra, changed_count: 0 },
    error.diagnostic,
  );
}

const service = "GMAIL";

/** 연결 칸 넘기기(`connection`)를 쓰지 않아 `createConnectorReport` 로 만들지 않는다. */
export const report = {
  service,
  ...createErrorReport({
    service,
    ErrorType: GmailError,
    errorFields: (error) => error.extra,
  }),
};
export const { guard, logDiagnostic, logFailure, logStartFailure } = report;

export const id = (value: string) => {
  if (!ID.test(value)) throw new GmailError("GMAIL_INVALID_INPUT");
  return value;
};
export const strings = (value: string) =>
  value
    .split(",")
    .map((item) => item.trim())
    .filter(Boolean);
export const blocked = (labels: string[]) =>
  labels.some((label) => BLOCKED.has(label.toUpperCase()));
export const codePoints = (value: string) => Array.from(value).length;
export const truncateCodePoints = (value: string, limit: number) =>
  Array.from(value).slice(0, limit).join("");
