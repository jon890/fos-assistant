import manifest from "../assistant.json";
import {
  createErrorReport,
  type Diagnostic,
} from "../../core/runtime/mcp-errors.ts";
import type { ReadFailure } from "../../core/runtime/retry.ts";

export type GoogleCalendarErrorCode =
  | "GOOGLE_CALENDAR_UNAUTHORIZED"
  | "GOOGLE_CALENDAR_FORBIDDEN"
  | "GOOGLE_CALENDAR_READ_ONLY"
  | "GOOGLE_CALENDAR_NOT_FOUND"
  | "GOOGLE_CALENDAR_TARGET_CHANGED"
  | "GOOGLE_CALENDAR_SERIES_NOT_ALLOWED"
  | "GOOGLE_CALENDAR_EVENT_NOT_EDITABLE"
  | "GOOGLE_CALENDAR_RESTORE_UNAVAILABLE"
  | "GOOGLE_CALENDAR_INVALID_INPUT"
  | "GOOGLE_CALENDAR_WRITE_UNKNOWN"
  | "GOOGLE_CALENDAR_UNAVAILABLE";

export class GoogleCalendarError extends Error {
  constructor(
    readonly code: GoogleCalendarErrorCode,
    readonly diagnostic?: Diagnostic,
    readonly retry?: ReadFailure,
    /** 모델이 다음 판단에 쓸 값이다. 달라진 일정이나 일정 링크처럼 도구 결과로 줄 수 있는 것만 넣는다. */
    readonly detail?: Record<string, unknown>,
  ) {
    super(code);
  }
}

export function invalid(): never {
  throw new GoogleCalendarError("GOOGLE_CALENDAR_INVALID_INPUT");
}

export const { guard, logFailure, logStartFailure } = createErrorReport({
  service: "GOOGLE_CALENDAR",
  ErrorType: GoogleCalendarError,
  errorFields: (error) => ({ ...error.detail, ...error.retry }),
  connection: {
    manifest,
    // 연결 칸을 다시 넣거나 단추로 다시 연결하면 풀리는 코드다.
    codes: ["GOOGLE_CALENDAR_UNAUTHORIZED"],
    message:
      "구글 캘린더 연결이 필요합니다. 일정을 읽지 못했고 결과가 없습니다. 일정이 없다고 답하지 마세요. 대화에 뜬 구글 캘린더 연결 카드에서 사용자가 연결을 마칠 때까지 다시 부르지 마세요. token 을 대화에 써 달라고 하지 마세요.",
  },
});
