import type { ReadFailure } from "../../retry.ts";
/**
 * 진단 줄에 더하는 칸. 모델에게 가는 오류에는 넣지 않고 표준 오류에만 남긴다.
 * 값은 단계 이름, HTTP 상태 숫자, 까닭 낱말처럼 비밀이 아닌 것만 쓴다. 응답 본문, 주소, 토큰, 사용자 글은 넣지 않는다.
 */
export type Diagnostic = Record<string, string | undefined>;

export type GithubErrorCode =
  | "GITHUB_NOT_CONNECTED"
  | "GITHUB_UNAUTHORIZED"
  | "GITHUB_REPO_NOT_ACCESSIBLE"
  | "GITHUB_PERMISSION_MISSING"
  | "GITHUB_NOT_FOUND"
  | "GITHUB_UNKNOWN_LABEL"
  | "GITHUB_PULL_REQUEST_CHANGED"
  | "GITHUB_INVALID_INPUT"
  | "GITHUB_RATE_LIMITED"
  | "GITHUB_UNAVAILABLE"
  | "GITHUB_WRITE_UNKNOWN";

export class GithubError extends Error {
  constructor(
    readonly code: GithubErrorCode,
    readonly diagnostic?: Diagnostic,
    /** 쓰기 요청을 보냈는데 GitHub 이 처리했는지 모르면 참이다. 도구가 읽기로 확인한다. */
    readonly outcomeUnknown = false,
    readonly retry?: ReadFailure,
  ) {
    super(code);
  }
}

/** 진단 줄의 칸 이름과 값. 대시보드 plugin 의 `connector_child_log` 가 받는 낱말 모양과 같다. */
const DIAGNOSTIC_WORD = /^[a-z0-9_.]{1,60}$/;
const DIAGNOSTIC_KEYS_MAX = 10;

/** 예외의 종류 이름을 소문자로 준다. 메시지는 보지 않는다. */
export function errorClass(error: unknown) {
  if (!(error instanceof Error)) return "non_error";
  const name =
    error.name && error.name !== "Error" ? error.name : error.constructor.name;
  return name.toLowerCase();
}

/**
 * 표준 오류에 `{"github_diagnostic":{...}}` 한 줄을 남긴다. 낱말 모양이 아닌 값은 null 로 바꿔 주소와 글이 새지 않게 한다.
 * 진단을 남기지 못해도 도구 결과는 그대로 돌려준다.
 */
export function logDiagnostic(tool: string | null, diagnostic: Diagnostic) {
  const safe = (value: string) => (DIAGNOSTIC_WORD.test(value) ? value : null);
  const entry: Record<string, string | null> = {
    tool: tool === null ? null : safe(tool),
  };
  for (const [key, value] of Object.entries(diagnostic)) {
    if (value === undefined || !DIAGNOSTIC_WORD.test(key)) continue;
    if (Object.keys(entry).length >= DIAGNOSTIC_KEYS_MAX) break;
    entry[key] = safe(value);
  }
  try {
    process.stderr.write(`${JSON.stringify({ github_diagnostic: entry })}\n`);
  } catch {
    // 진단 줄은 도구 결과보다 덜 중요하다.
  }
}

/** 실패의 코드와 까닭을 진단 줄로 남기고 모델에게 줄 코드를 돌려준다. 모르는 예외는 원문을 버린다. */
export function describeFailure(tool: string, error: unknown): GithubErrorCode {
  if (!(error instanceof GithubError)) {
    logDiagnostic(tool, { stage: "unknown", error_class: errorClass(error) });
    return "GITHUB_UNAVAILABLE";
  }
  if (error.diagnostic)
    logDiagnostic(tool, {
      code: error.code.toLowerCase(),
      ...error.diagnostic,
    });
  return error.code;
}

/** 서버 시작 실패를 남긴다. 고정 코드 줄 뒤에 `stage: "start"` 진단 줄 하나를 더하고, 예외 메시지와 환경 값은 쓰지 않는다. */
export function logStartFailure(error: unknown) {
  try {
    process.stderr.write("GITHUB_MCP_START_FAILED\n");
  } catch {
    // 시작 실패를 알리지 못해도 종료 코드는 그대로 남긴다.
  }
  logDiagnostic("server", { stage: "start", error_class: errorClass(error) });
}
