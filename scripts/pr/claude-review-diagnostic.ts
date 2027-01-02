// 실패한 리뷰의 실행 기록에서 원인 분류에 쓸 SDK 메타데이터만 얻는다.
// 실제 리뷰 결과나 성공 여부를 게시하지 않는다. 실행 기록 원문도 출력하지 않는다.
import {
  closeSync,
  constants,
  fstatSync,
  openSync,
  readFileSync,
} from "node:fs";
import { join, resolve } from "node:path";
import { pathToFileURL } from "node:url";

// Claude Agent SDK 가 정의한 값만 출력하고 처음 보는 값은 알 수 없음으로 남긴다.
const ASSISTANT_ERRORS = new Set([
  "authentication_failed",
  "oauth_org_not_allowed",
  "account_on_hold",
  "billing_error",
  "rate_limit",
  "overloaded",
  "invalid_request",
  "model_not_found",
  "server_error",
  "max_output_tokens",
  "cloud_credential_error",
  "unknown",
]);
const RESULT_SUBTYPES = new Set([
  "success",
  "error_max_turns",
  "error_during_execution",
  "error_max_budget_usd",
  "error_max_structured_output_retries",
]);
const MAX_BYTES = 64 * 1024 * 1024;

type Fields = Record<string, unknown>;

function fields(value: unknown): Fields | null {
  return value && typeof value === "object" && !Array.isArray(value)
    ? (value as Fields)
    : null;
}

function category(value: unknown, allowed: Set<string>) {
  if (value == null) return null;
  return typeof value === "string" && allowed.has(value) ? value : "unknown";
}

/** 이전 답변이나 자유 문구에서 오류 번호를 추측하지 않는다. */
export function reviewDiagnostic(text: string) {
  let data: unknown;
  try {
    data = JSON.parse(text);
  } catch {
    return { state: "invalid-transcript" };
  }
  if (!Array.isArray(data)) return { state: "invalid-transcript" };
  const messages = data.map(fields).filter((message) => message !== null);
  const resultAt = messages.findLastIndex(({ type }) => type === "result");
  if (resultAt < 0) return { state: "no-result" };
  const result = messages[resultAt];
  const beforeResult = messages.slice(0, resultAt);
  const assistantAt = beforeResult.findLastIndex(
    ({ type }) => type === "assistant",
  );
  const assistant = beforeResult[assistantAt];
  const status = result.api_error_status;
  const subtype = category(result.subtype, RESULT_SUBTYPES);
  const isError = typeof result.is_error === "boolean" ? result.is_error : null;
  // 429만으로는 순간 요청 제한과 구독 사용량 소진을 가를 수 없다.
  const previousAnswer = beforeResult
    .slice(0, assistantAt)
    .findLastIndex(({ type }) => type === "assistant");
  const limit = fields(
    messages
      .slice(previousAnswer + 1, resultAt)
      .findLast(({ type }) => type === "rate_limit_event")?.rate_limit_info,
  );
  const quotaExhausted =
    messages.length === data.length &&
    messages.every((message) => typeof message.type === "string") &&
    messages.findIndex(({ type }) => type === "result") === resultAt &&
    resultAt === messages.length - 1 &&
    subtype === "success" &&
    isError === true &&
    result.structured_output == null &&
    assistant?.error === "rate_limit" &&
    (status == null || status === 429) &&
    limit?.status === "rejected" &&
    [
      "five_hour",
      "seven_day",
      "seven_day_opus",
      "seven_day_sonnet",
      "overage",
    ].some((kind) => kind === limit.rateLimitType);
  return {
    state: "result-metadata",
    ...(quotaExhausted ? { quotaExhausted: true } : {}),
    subtype,
    isError,
    assistantError: category(assistant?.error, ASSISTANT_ERRORS),
    apiErrorStatus:
      typeof status === "number" &&
      Number.isInteger(status) &&
      status >= 400 &&
      status <= 599
        ? status
        : null,
    hasStructuredOutput: result.structured_output != null,
    hasModelUsage: Object.keys(fields(result.modelUsage) ?? {}).length > 0,
  };
}

/** 실행 기록을 읽지 못했거나 판정에 필요한 칸이 없으면 사용량 소진으로 간주하지 않는다. */
export function isQuotaExhausted(
  diagnostic: ReturnType<typeof actionDiagnostic>,
): boolean {
  return "quotaExhausted" in diagnostic && diagnostic.quotaExhausted === true;
}

/** action 이 남긴 임시 파일 하나만 읽는다. 경로나 읽기 오류의 원문도 출력하지 않는다. */
export function actionDiagnostic(file?: string, runnerTemp?: string) {
  if (!file || !runnerTemp) return { state: "transcript-unavailable" };
  const expected = resolve(join(runnerTemp, "claude-execution-output.json"));
  if (resolve(file) !== expected) return { state: "transcript-unavailable" };
  let fd: number | undefined;
  try {
    fd = openSync(
      expected,
      constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK,
    );
    const stat = fstatSync(fd);
    if (!stat.isFile() || stat.size > MAX_BYTES)
      return { state: "transcript-unavailable" };
    return reviewDiagnostic(readFileSync(fd, "utf8"));
  } catch {
    return { state: "transcript-unavailable" };
  } finally {
    if (fd != null) closeSync(fd);
  }
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
  console.log(
    JSON.stringify(
      actionDiagnostic(process.env.EXECUTION_FILE, process.env.RUNNER_TEMP),
    ),
  );
}
