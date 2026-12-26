import manifest from "../assistant.json";
import {
  createErrorReport,
  type Diagnostic,
} from "../../core/runtime/mcp-errors.ts";
import type { ReadFailure } from "../../core/runtime/retry.ts";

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

export const { guard, logStartFailure } = createErrorReport({
  service: "GITHUB",
  ErrorType: GithubError,
  errorFields: (error) => error.retry,
  connection: {
    manifest,
    // 연결 칸을 다시 넣거나 단추로 다시 연결하면 풀리는 코드다.
    codes: ["GITHUB_NOT_CONNECTED", "GITHUB_UNAUTHORIZED"],
    message:
      "GitHub 연결이 필요합니다. 끝나지 않았고 결과가 없습니다. 대화에 뜬 GitHub 연결 카드에서 사용자가 연결을 마칠 때까지 다시 부르지 마세요. token 을 대화에 써 달라고 하지 마세요.",
  },
});
