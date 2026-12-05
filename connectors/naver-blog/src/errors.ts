import { filterPopupDiagnostics } from "./editor/popup.ts";

/** 도구가 내는 오류 코드. assistant.json 의 `errors` 표와 같은 이름이다. */
export type ErrorCode =
  | "NAVER_BLOG_INVALID_INPUT"
  | "NAVER_BLOG_PHOTO_INVALID"
  | "NAVER_BLOG_LOGIN_REQUIRED"
  | "NAVER_BLOG_BROWSER_UNREACHABLE"
  | "NAVER_BLOG_BROWSER_IN_USE"
  | "NAVER_BLOG_BUSY"
  | "NAVER_BLOG_JOB_NOT_FOUND"
  | "NAVER_BLOG_DRAFT_NOT_FOUND"
  | "NAVER_BLOG_EDITOR_IN_USE"
  | "NAVER_BLOG_EDITOR_CHANGED"
  | "NAVER_BLOG_PAGE_CHANGED"
  | "NAVER_BLOG_START_UNKNOWN"
  | "NAVER_BLOG_RSS_NOT_FOUND"
  | "NAVER_BLOG_RSS_INVALID"
  | "NAVER_BLOG_RSS_TIMEOUT"
  | "NAVER_BLOG_UNAVAILABLE";

/**
 * 사람에게 넘기는 단계와 남긴 탭이다. fos-ctx hook 이 이 칸을 보고 Control Plane 에 화면 넘기기를 알린다.
 * 어휘는 fos-assistant `docs/adr/ADR-20261111-connector-handoff.md` 의 「결정」 이 갖는다.
 */
export type Handoff =
  | { need: "login"; tab: string }
  /** 사람이 브라우저를 쥐어 중계가 거절했다. 탭을 만들기 전이면 탭이 없다(fos-assistant ADR-20261116 / browser-lock). */
  | { need: "human_browser"; tab?: string };

/**
 * 예상 밖 화면을 구조로 나눈 종류다. 화면 글은 읽지 않고 보이는 입력 칸과 글이 있는지만 본다.
 * `form` 은 비밀번호가 아닌 입력 칸이 보이는 화면(본인 확인, 인증), `notice` 는 입력 칸 없이 글만 있는 화면(공지, 점검, 오류 안내), `blank` 는 글도 없는 화면이다.
 */
export type ScreenKind = "form" | "notice" | "blank";

/** 코드만 싣는 오류. CDP 주소, 파일 경로, 브라우저가 준 원문을 담지 않는다. 넘기기 칸은 어휘와 탭 id 뿐이고, `screen` 은 정해진 종류뿐이다. */
export class ToolError extends Error {
  constructor(
    readonly code: ErrorCode,
    readonly handoff: Handoff | null = null,
    readonly screen: ScreenKind | null = null,
  ) {
    super(code);
  }
}

/** 사람이 브라우저를 넘겨받아 멈췄을 때의 고정 안내다. 사용자가 돌려줄 때까지 다시 부르지 않게 한다. */
const HUMAN_BROWSER_MESSAGE =
  "사용자가 「내 브라우저」를 직접 쓰고 있어 멈췄다. 요청한 일은 아직 끝나지 않았고 결과가 없다. " +
  "사용자에게 다 쓰면 「돌려주기」를 눌러 달라고 안내하고, 사용자가 돌려줬다고 하기 전에는 같은 도구를 다시 부르지 않는다.";

/** 모델이 화면 넘기기를 성공으로 읽지 않게 하는 고정 안내다. 화면 글이나 주소를 담지 않는다. */
const HANDOFF_MESSAGE =
  "사람이 해야 하는 화면에서 멈췄다. 요청한 일은 아직 끝나지 않았고 결과가 없다. " +
  "사용자에게 「내 브라우저」 에서 그 화면을 직접 마쳐 달라고 안내하고, 사용자가 마쳤다고 하기 전에는 같은 도구를 다시 부르지 않는다.";

/**
 * 화면 넘기기 결과다. `isError` 를 싣지 않는다.
 * Hermes 는 같은 서버의 `isError` 결과가 연속 3회면 60초 동안 그 서버의 호출을 막아, 사람이 풀고 돌아와도 막혀 있다.
 */
export function handoffResult(code: ErrorCode, handoff: Handoff) {
  return toolSuccess({
    status: "HUMAN_ACTION_REQUIRED",
    message:
      handoff.need === "human_browser"
        ? HUMAN_BROWSER_MESSAGE
        : HANDOFF_MESSAGE,
    handoff: {
      code,
      need: handoff.need,
      ...(handoff.tab ? { tab: handoff.tab } : {}),
    },
  });
}

/** 알 수 없는 예외는 원문을 버리고 `NAVER_BLOG_UNAVAILABLE` 로 바꾼다. 화면 넘기기는 오류가 아닌 결과다. */
export function toolFailure(error: unknown) {
  if (error instanceof ToolError && error.handoff)
    return handoffResult(error.code, error.handoff);
  const code =
    error instanceof ToolError ? error.code : "NAVER_BLOG_UNAVAILABLE";
  const screen = error instanceof ToolError ? error.screen : null;
  return {
    content: [
      {
        type: "text" as const,
        text: JSON.stringify({
          error: { code, ...(screen ? { screen } : {}) },
        }),
      },
    ],
    isError: true,
  };
}

export function toolSuccess(value: unknown) {
  return {
    content: [{ type: "text" as const, text: JSON.stringify(value) }],
  };
}

/**
 * 도구 처리 함수를 감싸 결과나 오류를 MCP 결과 모양으로 바꾼다.
 * 선언하지 않은 예외는 모델에게 `NAVER_BLOG_UNAVAILABLE` 로만 가므로, 도구 이름과 예외 종류를 `unknown` 단계 진단 줄로 남긴다.
 */
export async function guard(tool: string, work: () => Promise<unknown>) {
  try {
    return toolSuccess(await work());
  } catch (error) {
    if (!(error instanceof ToolError))
      logToolDiagnostic(
        tool,
        { name: errorClass(error), stage: "unknown" },
        false,
      );
    return toolFailure(error);
  }
}

/**
 * 예외의 종류 이름을 소문자로 준다. `TimeoutError` 처럼 이름을 가진 예외는 그 이름을, 나머지는 클래스 이름을 쓴다. 메시지는 보지 않는다.
 * 대시보드 plugin 의 `connector_child_log` 가 소문자 낱말만 옮기므로 진단 줄과 작업 상태에는 이 값을 쓴다.
 */
export function errorClass(error: unknown) {
  if (!(error instanceof Error)) return "non_error";
  const name =
    error.name && error.name !== "Error" ? error.name : error.constructor.name;
  return name.toLowerCase();
}

/** 진단 줄에 싣는 클래스 이름 하나. 태그와 앞 클래스 둘을 이은 모양(`div.layer_x.is_show`)만 받는다. */
const CLASS_NAME = /^[A-Za-z0-9_.-]{1,80}$/;
/** 진단 줄에 싣는 칸. 그 밖의 칸은 버린다. */
const DIAGNOSIS_FIELDS = [
  "publish_button",
  "covered_by",
  "category_button",
  "category_covered_by",
] as const;
const DIAGNOSIS_LAYERS = 8;
const MESSAGE_MAX = 100;

/** 대시보드 plugin 의 `connector_child_log` 가 받는 낱말 모양. */
const DIAGNOSTIC_WORD = /^[a-z0-9_.]{1,60}$/;

function wordOnly(value: unknown) {
  return typeof value === "string" && DIAGNOSTIC_WORD.test(value)
    ? value
    : null;
}

/**
 * 서버 시작 실패를 남긴다. 고정 코드 줄 뒤에 `stage: "start"` 진단 줄 하나를 더하고, 예외 메시지와 환경 값은 쓰지 않는다.
 */
export function logStartFailure(error: unknown) {
  try {
    process.stderr.write("NAVER_BLOG_MCP_START_FAILED\n");
  } catch {
    // 시작 실패를 알리지 못해도 종료 코드는 그대로 남긴다.
  }
  logToolDiagnostic(
    "server",
    { name: errorClass(error), stage: "start" },
    false,
  );
}

/** 클래스 이름 모양이 아닌 값은 버린다. 주소와 블로그 아이디, 글이 이 줄로 새지 않게 하는 마지막 관문이다. */
function classOnly(value: unknown) {
  return typeof value === "string" && CLASS_NAME.test(value) ? value : null;
}

function safeDiagnosis(raw: unknown) {
  if (typeof raw !== "object" || raw === null) return undefined;
  const source = raw as Record<string, unknown>;
  const safe: Record<string, string | null | string[]> = {};
  for (const field of DIAGNOSIS_FIELDS)
    if (field in source) safe[field] = classOnly(source[field]);
  if (Array.isArray(source.layers))
    safe.layers = source.layers
      .map(classOnly)
      .filter((name): name is string => name !== null)
      .slice(0, DIAGNOSIS_LAYERS);
  return safe;
}

/**
 * 편집기 단계의 실패를 표준 오류에 한 줄 JSON 으로 남긴다. 모델에게 가는 오류에는 코드만 실려, 어느 단계에서 막혔는지는 이 줄로만 알 수 있다.
 * 도구 이름, 편집기 오류 코드, 단계, 고정 문구, 화면 진단(클래스 이름), 알림 진단(종류, 상자 클래스, 알려진 단추 이름, 닫아 보았는지)만 싣는다.
 * 주소, 블로그 아이디, 글, 브라우저가 준 원문, 파일 경로는 싣지 않는다. 문구에 `/`, `@`, `\` 가 있거나 100자를 넘으면 문구를 버린다.
 * 편집기 오류가 아닌 예외는 소문자 클래스 이름(`error_class`)과, 주어지면 단계(`stage`)만 남긴다.
 */
export function logToolDiagnostic(
  tool: string,
  error: {
    code?: string;
    stage?: string;
    message?: string;
    extra?: Record<string, unknown>;
    name?: string;
  },
  editor: boolean,
) {
  const entry: Record<string, unknown> = { tool };
  if (editor) {
    entry.editor_code = classOnly(error.code);
    entry.stage = classOnly(error.stage);
    const message = String(error.message ?? "");
    entry.message =
      message.length <= MESSAGE_MAX && !/[/@\\]/.test(message) ? message : null;
    const diagnosis = safeDiagnosis(error.extra?.diagnosis);
    if (diagnosis) entry.diagnosis = diagnosis;
    // 화면을 덮은 알림의 종류와 단추 이름. 알려진 이름만 싣고 알림의 글은 싣지 않는다.
    const popup = filterPopupDiagnostics(error.extra?.popup_diagnostics);
    if (popup) entry.popup_diagnostics = popup;
  } else {
    // 이 줄은 승인한 실행에서도 나온다. 대시보드 필터가 받는 낱말 모양이 아닌 값은 null 로 바꿔 줄 전체가 버려지지 않게 한다.
    entry.error_class = wordOnly(error.name?.toLowerCase());
    if (error.stage !== undefined) entry.stage = wordOnly(error.stage);
  }
  try {
    process.stderr.write(
      `${JSON.stringify({ naver_blog_diagnostic: entry })}\n`,
    );
  } catch {
    // 진단을 남기지 못해도 도구 결과는 그대로 돌려준다.
  }
}
