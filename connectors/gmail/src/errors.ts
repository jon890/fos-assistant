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

export const { guard, logDiagnostic, logFailure, logStartFailure } =
  createErrorReport({
    service: "GMAIL",
    ErrorType: GmailError,
    errorFields: (error) => error.extra,
  });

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
