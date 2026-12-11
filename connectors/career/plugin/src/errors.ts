export type FetchLike = (
  input: string | URL | Request,
  init?: RequestInit,
) => Promise<Response>;

/** Hermes가 치환하지 않은 환경 변수는 빈 값으로 읽는다. */
export function configuredValue(value: string | undefined): string | undefined {
  const trimmed = value?.trim();
  return !trimmed || trimmed.startsWith("${") ? undefined : trimmed;
}

// 사용자에게는 정해진 문구만 보여 주고 서비스 응답 본문과 토큰은 숨긴다.
const messages = {
  CAREER_INVALID_RESPONSE:
    "응답 형식을 확인할 수 없습니다. 요청을 반복하지 말고 GitHub 프로필을 다시 읽어 확인해 주세요.",
  CAREER_INVALID_INPUT: "도구 입력을 확인해 주세요.",
  CAREER_GITHUB_NOT_CONFIGURED:
    "GitHub 연결이 없거나 설정이 틀렸습니다. 연결 설정에서 GitHub token 을 넣거나 GitHub 단추로 연결해 주세요.",
  CAREER_GITHUB_UNAUTHORIZED:
    "GitHub token 이 거절됐거나 다시 연결해야 합니다. 연결 설정에서 GitHub token 을 다시 넣거나 GitHub 단추로 다시 연결해 주세요.",
  CAREER_GITHUB_FORBIDDEN:
    "연결한 GitHub 계정의 프로필 저장소(계정 이름과 같은 이름의 저장소)가 없거나 token 에 그 저장소 권한이 없습니다. GitHub 에서 저장소를 만들거나 token 권한을 확인해 주세요.",
  CAREER_GITHUB_CONFLICT:
    "그 사이 프로필 저장소에 다른 커밋이 올라왔습니다. 다시 읽은 뒤 갱신해 주세요.",
  CAREER_GITHUB_STALE_REVIEW:
    "검토한 뒤 프로필 저장소의 기본 branch 나 최신 커밋이 바뀌어 아무것도 쓰지 않았습니다. GitHub 프로필을 다시 읽고 변경안을 맞춘 뒤 새로 승인받아 주세요.",
  CAREER_GITHUB_PUBLISH_UNKNOWN:
    "GitHub 프로필이 갱신됐는지 확인하지 못했습니다. 다시 보내지 말고 GitHub 프로필을 다시 읽어 반영됐는지 확인해 주세요.",
  CAREER_GITHUB_UNAVAILABLE:
    "GitHub 이나 연결 서비스가 응답하지 않습니다. 잠시 뒤 다시 시도해 주세요.",
  CAREER_BROWSER_UNREACHABLE:
    "「내 브라우저」 에 닿지 못했습니다. 비서 웹의 「내 브라우저」 가 켜져 있는지 확인해 주세요.",
  CAREER_BROWSER_IN_USE:
    "「내 브라우저」 를 사람이 직접 쓰고 있습니다. 돌려준 뒤 다시 시도해 주세요.",
  CAREER_WANTED_LOGIN_REQUIRED:
    "원티드 로그인이 필요합니다. 「내 브라우저」 에서 원티드에 로그인한 뒤 이력서를 다시 읽어 주세요.",
  CAREER_WANTED_PAGE_CHANGED:
    "원티드 화면이 예상과 달라 멈췄습니다. 원티드 화면에서 직접 고쳐 주세요.",
  CAREER_WANTED_RESUME_NOT_FOUND:
    "원티드 이력서를 찾지 못했습니다. 이력서 목록을 다시 읽어 주세요.",
  CAREER_UNKNOWN_TOOL: "지원하지 않는 도구입니다.",
  CAREER_INTERNAL:
    "커리어 요청을 처리하지 못했습니다. 요청 내용을 확인해 주세요.",
} as const;

export type CareerErrorCode = keyof typeof messages;

/**
 * 진단 줄에 더하는 칸. 모델에게 가는 오류(`details` 포함)에는 싣지 않고 표준 오류에만 남긴다.
 * 값은 단계 이름, HTTP 상태 숫자, 예외 종류처럼 비밀이 아닌 것만 쓴다. token, 응답 본문, 이력서 내용은 넣지 않는다.
 */
export type Diagnostic = Record<string, string | undefined>;

export class CareerError extends Error {
  constructor(
    readonly code: CareerErrorCode,
    readonly details?: Record<string, unknown>,
    readonly diagnostic?: Diagnostic,
  ) {
    super(messages[code]);
  }
}

/** 진단 줄의 칸 이름과 값. 대시보드 plugin 의 `connector_child_log` 가 받는 낱말 모양과 같다. */
const DIAGNOSTIC_WORD = /^[a-z0-9_.]{1,60}$/;
const DIAGNOSTIC_KEYS_MAX = 10;

/** 예외의 종류 이름을 소문자로 준다. `TimeoutError` 처럼 이름을 가진 예외는 그 이름을, 나머지는 클래스 이름을 쓴다. 메시지는 보지 않는다. */
export function errorClass(error: unknown): string {
  if (!(error instanceof Error)) return "non_error";
  const name =
    error.name && error.name !== "Error" ? error.name : error.constructor.name;
  return name.toLowerCase();
}

/**
 * 표준 오류에 `{"career_diagnostic":{...}}` 한 줄을 남긴다. 낱말 모양이 아닌 값은 null 로 바꾼다.
 * 서버 시작 실패는 `tool` 이 `server` 다. 진단을 남기지 못해도 도구 결과는 그대로 돌려준다.
 */
export function logDiagnostic(
  tool: string | null,
  diagnostic: Diagnostic,
): void {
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
    process.stderr.write(`${JSON.stringify({ career_diagnostic: entry })}\n`);
  } catch {
    // 진단 줄은 도구 결과보다 덜 중요하다.
  }
}

/** 도구가 실패로 끝날 때 남길 진단 줄. 선언하지 않은 예외는 늘, 선언된 오류는 진단 칸을 가졌을 때만 남긴다. */
export function logToolFailure(tool: string, error: unknown): void {
  if (!(error instanceof CareerError))
    logDiagnostic(tool, { stage: "unknown", error_class: errorClass(error) });
  else if (error.diagnostic)
    logDiagnostic(tool, {
      code: error.code.toLowerCase(),
      ...error.diagnostic,
    });
}

export function safeError(error: unknown): { code: string; message: string } {
  if (error instanceof CareerError)
    return { code: error.code, message: error.message };
  return { code: "CAREER_INTERNAL", message: messages.CAREER_INTERNAL };
}

/**
 * 서버 시작 실패를 남긴다. 정해진 진단 코드 줄만 쓰고 예외와 환경 변수를 출력하지 않는다.
 * 모르는 시작 실패는 `CAREER_MCP_START_FAILED` 줄 뒤에 `stage: "start"` 진단 줄로 예외 종류를 더한다.
 */
export function logStartFailure(error: unknown): void {
  try {
    process.stderr.write(
      `${error instanceof CareerError ? error.code : "CAREER_MCP_START_FAILED"}\n`,
    );
  } catch {
    // 시작 실패를 알리지 못해도 종료 코드는 그대로 남긴다.
  }
  if (!(error instanceof CareerError))
    logDiagnostic("server", { stage: "start", error_class: errorClass(error) });
}
