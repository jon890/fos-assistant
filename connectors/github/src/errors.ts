import manifest from "../assistant.json";
import {
  ConnectorError,
  createConnectorReport,
} from "../../core/connector/errors.ts";

export type GithubErrorCode =
  | "GITHUB_NOT_CONNECTED"
  | "GITHUB_UNAUTHORIZED"
  | "GITHUB_REPO_NOT_ACCESSIBLE"
  | "GITHUB_PERMISSION_MISSING"
  | "GITHUB_CONTENTS_PERMISSION_MISSING"
  | "GITHUB_NOT_FOUND"
  | "GITHUB_UNKNOWN_LABEL"
  | "GITHUB_PULL_REQUEST_CHANGED"
  | "GITHUB_PROFILE_CHANGED"
  | "GITHUB_BRANCH_PROTECTED"
  | "GITHUB_PROFILE_TOO_LARGE"
  | "GITHUB_INVALID_INPUT"
  | "GITHUB_RATE_LIMITED"
  | "GITHUB_UNAVAILABLE"
  | "GITHUB_WRITE_UNKNOWN";

export class GithubError extends ConnectorError<GithubErrorCode> {}

export const report = createConnectorReport<GithubErrorCode>(manifest, {
  // 연결 칸을 다시 넣거나 단추로 다시 연결하면 풀리는 코드다.
  codes: ["GITHUB_NOT_CONNECTED", "GITHUB_UNAUTHORIZED"],
  message:
    "GitHub 연결이 필요합니다. 끝나지 않았고 결과가 없습니다. 대화에 뜬 GitHub 연결 카드에서 사용자가 연결을 마칠 때까지 다시 부르지 마세요. token 을 대화에 써 달라고 하지 마세요.",
});
