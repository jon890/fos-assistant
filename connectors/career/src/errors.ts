import {
  createErrorReport,
  type Diagnostic,
} from "../../core/runtime/mcp-errors.ts";
import type { ReadFailure } from "../../core/runtime/retry.ts";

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
    "검토한 뒤 프로필 저장소의 기본 branch 나 최신 커밋이 바뀌어 아무것도 쓰지 않았습니다. GitHub 프로필을 다시 읽고 변경안을 맞춘 뒤 새 head 로 다시 불러 주세요.",
  CAREER_GITHUB_PUBLISH_UNKNOWN:
    "GitHub 프로필이 갱신됐는지 확인하지 못했습니다. 다시 보내지 말고 GitHub 프로필을 다시 읽어 반영됐는지 확인해 주세요.",
  CAREER_GITHUB_UNAVAILABLE:
    "GitHub 이나 연결 서비스가 응답하지 않습니다. 잠시 뒤 다시 시도해 주세요.",
  CAREER_UNKNOWN_TOOL: "지원하지 않는 도구입니다.",
  CAREER_INTERNAL:
    "커리어 요청을 처리하지 못했습니다. 요청 내용을 확인해 주세요.",
} as const;

export type CareerErrorCode = keyof typeof messages;

export class CareerError extends Error {
  constructor(
    readonly code: CareerErrorCode,
    readonly details?: Record<string, unknown>,
    readonly diagnostic?: Diagnostic,
    readonly retry?: ReadFailure,
  ) {
    super(messages[code]);
  }
}

// 진단 줄만 공통 구현을 쓴다. 도구의 오류 결과는 사용자 문장을 담아 모양이 다르므로 safeError 가 만든다.
const report = createErrorReport({
  service: "CAREER",
  ErrorType: CareerError,
  errorFields: () => undefined,
});
export const { logFailure } = report;

export function safeError(error: unknown): { code: string; message: string } {
  if (error instanceof CareerError)
    return { code: error.code, message: error.message, ...error.retry };
  return { code: "CAREER_INTERNAL", message: messages.CAREER_INTERNAL };
}

/** 서버 시작 실패를 남긴다. 선언한 오류는 그 코드 한 줄만 쓰고, 나머지는 공통 구현의 시작 실패 줄을 쓴다. */
export function logStartFailure(error: unknown): void {
  if (!(error instanceof CareerError)) return report.logStartFailure(error);
  try {
    process.stderr.write(`${error.code}\n`);
  } catch {
    // 시작 실패를 알리지 못해도 종료 코드는 그대로 남긴다.
  }
}
