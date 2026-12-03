/**
 * 진단 줄에 더하는 칸. 모델에게 가는 오류에는 싣지 않고 표준 오류에만 남긴다.
 * 값은 단계 이름, HTTP 상태 숫자, 까닭 낱말처럼 비밀이 아닌 것만 쓴다. 응답 본문, 계좌, 주문 값은 넣지 않는다.
 */
export type Diagnostic = Record<string, string | undefined>;

export type UpstreamError = { code: string; message: string; data?: object };

export class TossinvestError extends Error {
  constructor(
    readonly code: string,
    readonly diagnostic?: Diagnostic,
    readonly upstream?: UpstreamError,
  ) {
    super(code);
  }
}

/** 진단 줄의 칸 이름과 값. 대시보드 plugin 의 `connector_child_log` 가 받는 낱말 모양과 같다. */
const DIAGNOSTIC_WORD = /^[a-z0-9_.]{1,60}$/;
const DIAGNOSTIC_KEYS_MAX = 10;

/** 예외의 종류 이름을 소문자로 준다. `TimeoutError` 처럼 이름을 가진 예외는 그 이름을, 나머지는 클래스 이름을 쓴다. 메시지는 보지 않는다. */
export function errorClass(error: unknown) {
  if (!(error instanceof Error)) return "non_error";
  const name =
    error.name && error.name !== "Error" ? error.name : error.constructor.name;
  return name.toLowerCase();
}

/**
 * 표준 오류에 `{"tossinvest_diagnostic":{...}}` 한 줄을 남긴다. 낱말 모양이 아닌 값은 null 로 바꾼다.
 * 서버 시작 실패는 `tool` 이 `server` 다. 진단을 남기지 못해도 도구 결과는 그대로 돌려준다.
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
    process.stderr.write(
      `${JSON.stringify({ tossinvest_diagnostic: entry })}\n`,
    );
  } catch {
    // 진단 줄은 도구 결과보다 덜 중요하다.
  }
}

/** 모르는 예외는 서비스의 글을 싣지 않도록 코드 하나로만 돌려주고, 도구 이름과 예외 종류를 진단 줄로 남긴다. */
const fail = (tool: string, error: unknown) => {
  if (!(error instanceof TossinvestError))
    logDiagnostic(tool, { stage: "unknown", error_class: errorClass(error) });
  else if (error.diagnostic)
    logDiagnostic(tool, {
      code: error.code.toLowerCase(),
      ...error.diagnostic,
    });
  const code =
    error instanceof TossinvestError ? error.code : "TOSSINVEST_UNAVAILABLE";
  return {
    content: [
      {
        type: "text" as const,
        text: JSON.stringify({
          error: {
            code,
            upstream:
              error instanceof TossinvestError ? error.upstream : undefined,
          },
        }),
      },
    ],
    isError: true,
  };
};
const ok = (value: unknown) => ({
  content: [{ type: "text" as const, text: JSON.stringify(value) }],
  structuredContent: value as Record<string, unknown>,
});
export const guard = async (tool: string, work: () => Promise<unknown>) => {
  try {
    return ok(await work());
  } catch (error) {
    return fail(tool, error);
  }
};

/** 서버 시작 실패를 남긴다. 고정 코드 줄 뒤에 `stage: "start"` 진단 줄 하나를 더하고, 예외 메시지와 환경 값은 쓰지 않는다. */
export function logStartFailure(error: unknown) {
  try {
    process.stderr.write("TOSSINVEST_MCP_START_FAILED\n");
  } catch {
    // 시작 실패를 알리지 못해도 종료 코드는 그대로 남긴다.
  }
  logDiagnostic("server", { stage: "start", error_class: errorClass(error) });
}
