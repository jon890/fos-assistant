// 플러그인의 MCP 서버가 함께 쓰는 도구 결과와 오류, 진단 줄이다. 빌드가 플러그인마다의 묶음 파일에 넣는다.
// 이 자리에는 node_modules 가 없으므로 npm 패키지를 import 하지 않는다.

/**
 * 진단 줄에 더하는 칸. 모델에게 가는 오류에는 넣지 않고 표준 오류에만 남긴다.
 * 값은 단계 이름, HTTP 상태 숫자, 까닭 낱말처럼 비밀이 아닌 것만 쓴다.
 * 응답 본문, 주소, 토큰, 계좌, 주문 값, 사용자 글은 넣지 않는다.
 */
export type Diagnostic = Record<string, string | undefined>;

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

type DeclaredError = Error & { code: string; diagnostic?: Diagnostic };

type ErrorReportOptions<Failure extends DeclaredError> = {
  /** 오류 코드의 접두어다. `GMAIL` 처럼 대문자와 밑줄로 쓰고, 진단 줄의 이름은 이 값의 소문자다. */
  service: string;
  /** 플러그인이 선언한 코드를 갖는 예외 클래스다. 그 밖의 예외는 원문을 버리고 `<service>_UNAVAILABLE` 로 돌려준다. */
  ErrorType: abstract new (...args: never[]) => Failure;
  /** 모델에게 주는 오류 객체에서 `code` 뒤에 붙일 칸이다. */
  errorFields: (error: Failure) => object | undefined;
  /** 참이면 성공 결과를 `structuredContent` 에도 담는다. */
  structuredContent?: boolean;
  /**
   * 승인 없이 도는 읽기 도구가 `codes` 로 멈추면 오류 대신 연결 넘기기 결과를 낸다. 대화에 연결 카드가 뜬다
   * (connectors/README.md 의 연결 칸 넘기기 계약). 확인 도구는 등록 전에 값이 맞는지 보는 도구라 오류로 둔다.
   */
  connection?: {
    manifest: {
      tools: Record<string, { risk: string }>;
      verify: { tool: string };
    };
    codes: readonly string[];
    message: string;
  };
};

/** 플러그인 하나의 도구 결과와 진단 줄을 만드는 함수들이다. */
export function createErrorReport<Failure extends DeclaredError>({
  service,
  ErrorType,
  errorFields,
  structuredContent = false,
  connection,
}: ErrorReportOptions<Failure>) {
  const diagnosticName = `${service.toLowerCase()}_diagnostic`;

  /**
   * 표준 오류에 `{"<service 소문자>_diagnostic":{...}}` 한 줄을 남긴다. 서버 시작 실패는 `tool` 이 `server` 다.
   * 낱말 모양이 아닌 값은 null 로 바꿔 주소와 글이 새지 않게 한다. 진단을 남기지 못해도 도구 결과는 그대로 돌려준다.
   */
  function logDiagnostic(tool: string | null, diagnostic: Diagnostic) {
    const safe = (value: string) =>
      DIAGNOSTIC_WORD.test(value) ? value : null;
    const entry: Record<string, string | null> = {
      tool: tool === null ? null : safe(tool),
    };
    for (const [key, value] of Object.entries(diagnostic)) {
      if (value === undefined || !DIAGNOSTIC_WORD.test(key)) continue;
      if (Object.keys(entry).length >= DIAGNOSTIC_KEYS_MAX) break;
      entry[key] = safe(value);
    }
    try {
      process.stderr.write(`${JSON.stringify({ [diagnosticName]: entry })}\n`);
    } catch {
      // 진단 줄은 도구 결과보다 덜 중요하다.
    }
  }

  /** 서버 시작 실패를 남긴다. 고정 코드 줄 뒤에 `stage: "start"` 진단 줄 하나를 더하고, 예외 메시지와 환경 값은 쓰지 않는다. */
  function logStartFailure(error: unknown) {
    try {
      process.stderr.write(`${service}_MCP_START_FAILED\n`);
    } catch {
      // 시작 실패를 알리지 못해도 종료 코드는 그대로 남긴다.
    }
    logDiagnostic("server", { stage: "start", error_class: errorClass(error) });
  }

  const text = (value: unknown) => ({
    content: [{ type: "text" as const, text: JSON.stringify(value) }],
  });
  const ok = (value: unknown) => ({
    ...text(value),
    ...(structuredContent
      ? { structuredContent: value as Record<string, unknown> }
      : undefined),
  });

  /** 도구 실패의 진단 줄을 남긴다. 모르는 예외는 늘, 선언한 오류는 진단 칸을 가졌을 때만 남긴다. */
  function logFailure(tool: string, error: unknown) {
    if (!(error instanceof ErrorType))
      logDiagnostic(tool, { stage: "unknown", error_class: errorClass(error) });
    else if (error.diagnostic)
      logDiagnostic(tool, {
        code: error.code.toLowerCase(),
        ...error.diagnostic,
      });
  }

  /** 모르는 예외는 서비스의 글이 나가지 않도록 코드 하나로만 돌려준다. */
  function fail(tool: string, error: unknown) {
    logFailure(tool, error);
    const declared = error instanceof ErrorType ? error : undefined;
    const code = declared ? declared.code : `${service}_UNAVAILABLE`;
    if (
      connection?.codes.includes(code) &&
      connection.manifest.tools[tool]?.risk === "READ" &&
      tool !== connection.manifest.verify.tool
    )
      return ok({
        status: "HUMAN_ACTION_REQUIRED",
        message: connection.message,
        handoff: { code, need: "connection" },
      });
    return {
      ...text({ error: { code, ...(declared && errorFields(declared)) } }),
      isError: true,
    };
  }

  /** 도구의 일을 돌려 MCP 결과로 싼다. 예외를 밖으로 던지지 않는다. */
  async function guard(tool: string, work: () => Promise<unknown>) {
    try {
      return ok(await work());
    } catch (error) {
      return fail(tool, error);
    }
  }

  return { guard, logDiagnostic, logFailure, logStartFailure };
}
