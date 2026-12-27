import {
  createErrorReport,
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
