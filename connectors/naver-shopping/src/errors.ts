import manifest from "../assistant.json";

/** 도구가 내는 오류 코드. assistant.json 의 `errors` 표와 같은 이름이다. */
export type ErrorCode =
  | "NAVER_SHOPPING_INVALID_INPUT"
  | "NAVER_SHOPPING_BROWSER_UNREACHABLE"
  | "NAVER_SHOPPING_BROWSER_IN_USE"
  | "NAVER_SHOPPING_LOGIN_REQUIRED"
  | "NAVER_SHOPPING_CAPTCHA"
  | "NAVER_SHOPPING_DEVICE_CHECK"
  | "NAVER_SHOPPING_NOT_FOUND"
  | "NAVER_SHOPPING_PAGE_CHANGED"
  | "NAVER_SHOPPING_UNAVAILABLE"
  | "NAVER_SHOPPING_OPTION_MISMATCH"
  | "NAVER_SHOPPING_OPTIONS_UNKNOWN"
  | "NAVER_SHOPPING_SOLD_OUT"
  | "NAVER_SHOPPING_NOT_BUYABLE"
  | "NAVER_SHOPPING_PRICE_CHANGED"
  | "NAVER_SHOPPING_CLAIM_REJECTED"
  | "NAVER_SHOPPING_CHECKOUT_FAILED"
  | "NAVER_SHOPPING_TAB_GONE"
  | "NAVER_SHOPPING_SEARCH_READ_FAILED"
  | "NAVER_SHOPPING_PRODUCT_READ_FAILED"
  | "NAVER_SHOPPING_PREPARE_PRICE_UNREADABLE"
  | "NAVER_SHOPPING_START_PRICE_UNREADABLE"
  | "NAVER_SHOPPING_BUY_BUTTON_UNREADABLE"
  | "NAVER_SHOPPING_SHEET_TAB_GONE";

/**
 * 사람에게 넘기는 단계와 남긴 탭이다. fos-ctx hook 이 이 칸을 보고 Control Plane 에 화면 넘기기를 알린다.
 * 모양은 docs/features/connectors/naver-shopping/design.md 의 「플러그인 결과(공통 계약)」 가 갖는다.
 */
export type Handoff =
  | {
      need: "login" | "captcha" | "device_check" | "unexpected_page";
      tab: string;
    }
  /** 사람이 브라우저를 쥐어 중계가 거절했다. 탭을 만들기 전이면 탭이 없다(fos-assistant ADR-20261116 / browser-lock). */
  | { need: "human_browser"; tab?: string };

/**
 * 승인한 채우기가 사람이 해야 하는 화면에서 claim 전에 멈췄을 때 이어 갈 단계다. Control Plane 은 뜻을 모르고 이어 갈 때 그대로 돌려준다.
 * `product` 는 남긴 탭에서 상품 화면부터 다시 가는 것이다(fos-assistant browser-cowork 설계 「PR4 이어 가기」).
 * `start` 는 나눈 흐름의 첫 단계를 그 탭에서 다시 하는 것이다(purchase-flow 설계 「PR1 주문서 채우기를 둘로 나눈다」).
 */
export type Resume = { step: "product" | "start" };

/** 코드만 싣는 오류. 중계 주소, 검색어, 화면의 글, 브라우저가 준 원문을 담지 않는다. 넘기기 칸은 어휘와 탭 id 뿐이다. */
export class ToolError extends Error {
  constructor(
    readonly code: ErrorCode,
    readonly handoff: Handoff | null = null,
    readonly resume: Resume | null = null,
    readonly details?: { viewport_width: number; narrow_layout: boolean },
  ) {
    super(code);
  }
}

/**
 * 채우기가 주문서 단계에서 멈춘 실패다. 결과는 `NAVER_SHOPPING_CHECKOUT_FAILED` 와 같고, 멈춘 지점의 고정 낱말(`reason`)을 진단 줄에만 싣는다.
 * 낱말은 코드가 정한 어휘이고 화면 글을 담지 않는다. 관문(`DIAGNOSTIC_WORD`)에 맞지 않으면 진단 줄에서 버려진다.
 */
export class StepFailed extends ToolError {
  constructor(readonly reason: string) {
    super("NAVER_SHOPPING_CHECKOUT_FAILED");
  }
}

/** 사람이 브라우저를 넘겨받아 멈췄을 때의 고정 안내다. 사용자가 돌려줄 때까지 다시 부르지 않게 한다. */
const HUMAN_BROWSER_MESSAGE =
  "사용자가 「내 브라우저」를 직접 쓰고 있어 멈췄다. 요청한 일은 아직 끝나지 않았고 결과가 없다. " +
  "사용자에게 다 쓰면 「돌려주기」를 눌러 달라고 안내하고, 사용자가 돌려줬다고 하기 전에는 같은 도구를 다시 부르지 않는다.";

/**
 * 모델이 화면 넘기기를 성공으로 읽지 않게 하는 안내다. 고정 글이고 화면 글이나 주소를 담지 않는다.
 * 사람이 푼 뒤에 이어 가는 일은 스킬과 카드의 「다 했어요」 가 맡는다.
 */
const HANDOFF_MESSAGE =
  "사람이 해야 하는 화면에서 멈췄다. 요청한 일은 아직 끝나지 않았고 결과가 없다. " +
  "사용자에게 「내 브라우저」 에서 그 화면을 직접 마쳐 달라고 안내하고, 사용자가 마쳤다고 하기 전에는 같은 도구를 다시 부르지 않는다.";

/**
 * 화면 넘기기 결과다. `isError` 를 싣지 않는다.
 * Hermes 는 같은 서버의 `isError` 결과가 연속 3회면 60초 동안 그 서버의 호출을 막는다. 사람이 풀고 돌아와도 막혀 있으므로,
 * 사람이 해야 하는 화면은 실패가 아닌 결과로 돌려준다. 성공으로 읽히지 않게 `status` 와 `message` 로 멈췄다고 밝힌다.
 */
export function handoffResult(
  code: ErrorCode,
  handoff: Handoff,
  resume: Resume | null = null,
) {
  return {
    content: [
      {
        type: "text" as const,
        text: JSON.stringify({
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
          ...(resume && handoff.tab ? { resume } : {}),
        }),
      },
    ],
  };
}

/** 알 수 없는 예외는 원문을 버리고 `NAVER_SHOPPING_UNAVAILABLE` 로 바꾼다. 화면 넘기기는 오류가 아닌 결과다. */
export function toolFailure(error: unknown) {
  if (error instanceof ToolError && error.handoff)
    return handoffResult(error.code, error.handoff, error.resume);
  const code =
    error instanceof ToolError ? error.code : "NAVER_SHOPPING_UNAVAILABLE";
  const contract = manifest.errors[code];
  const workaround =
    typeof contract === "object" &&
    "recovery" in contract &&
    contract.recovery === "workaround";
  const details = error instanceof ToolError ? error.details : undefined;
  return {
    content: [
      {
        type: "text" as const,
        text: JSON.stringify({
          error: { code, ...details },
          ...(workaround
            ? {
                message:
                  "그 사이트의 작업 지식에서 막히는 곳과 우회를 읽고 화면 도구로 이어 간다. 다른 길은 3번까지 시도한다. " +
                  "안 되면 시도한 길과 막힌 곳을 알려 사람에게 넘긴다. 승인과 주문서 확인, 결제는 정해진 절차를 따른다.",
              }
            : {}),
        }),
      },
    ],
    isError: true,
  };
}

/**
 * 도구 처리 함수를 감싸 결과나 오류를 MCP 결과 모양으로 바꾼다.
 * 선언하지 않은 예외는 모델에게 `NAVER_SHOPPING_UNAVAILABLE` 로만 가므로, 도구 이름과 예외 종류를 `unknown` 단계 진단 줄로 남긴다.
 */
export async function guard(tool: string, work: () => Promise<unknown>) {
  try {
    return {
      content: [{ type: "text" as const, text: JSON.stringify(await work()) }],
    };
  } catch (error) {
    if (!(error instanceof ToolError))
      logDiagnostic(tool, "unknown", [], diagnosticCode(error));
    return toolFailure(error);
  }
}

/** 진단 줄의 칸 이름, 단계, 오류 이름. 영문 소문자, 숫자, `_`, `.` 만 받는다. 주소와 화면 글이 섞이지 않게 하는 마지막 관문이다. */
const DIAGNOSTIC_WORD = /^[a-z0-9_.]{1,60}$/;

/**
 * 진단 줄에 실을 오류 이름. 선언한 오류는 코드를, 알 수 없는 예외는 예외 종류 이름만 소문자로 바꿔 준다.
 * 예외 메시지, 주소, 화면 글은 싣지 않는다. 관문(`DIAGNOSTIC_WORD`)에 맞지 않는 이름은 `logDiagnostic` 이 버린다.
 */
export function diagnosticCode(error: unknown) {
  if (error instanceof ToolError) return error.code.toLowerCase();
  if (error instanceof Error) return error.constructor.name.toLowerCase();
  return "non_error";
}

/**
 * 표준 오류에 한 줄 JSON 을 남긴다. 모델에게 가는 오류는 코드만 싣는다.
 * 도구 이름, 단계, 찾지 못한 칸 이름, 오류 이름(`diagnosticCode`)만 싣고 주소, 검색어, 화면 글, ticket 은 싣지 않는다.
 * `extra` 는 같은 관문을 지나는 고정 칸이다. 채우기의 실행 시각(`at`), 실행 연결 키(`run`), 멈춘 지점(`reason`)이 쓴다.
 */
export function logDiagnostic(
  tool: string,
  stage: string,
  missing: string[] = [],
  code?: string,
  extra: Record<string, string | undefined> = {},
) {
  const safe = (value: string) => (DIAGNOSTIC_WORD.test(value) ? value : null);
  const entry = {
    tool: safe(tool),
    stage: safe(stage),
    missing: missing.map(safe).filter(Boolean).slice(0, 10),
    ...(code === undefined ? {} : { code: safe(code) }),
    ...Object.fromEntries(
      Object.entries(extra)
        .filter(
          (pair): pair is [string, string] =>
            pair[1] !== undefined && DIAGNOSTIC_WORD.test(pair[0]),
        )
        .map(([name, value]) => [name, safe(value)]),
    ),
  };
  try {
    process.stderr.write(
      `${JSON.stringify({ naver_shopping_diagnostic: entry })}\n`,
    );
  } catch {
    // 진단을 남기지 못해도 도구 결과는 그대로 돌려준다.
  }
}

/** 서버 시작 실패를 남긴다. 고정 코드 줄 뒤에 `start` 단계 진단 줄 하나를 더하고, 예외 메시지와 환경 값은 쓰지 않는다. */
export function logStartFailure(error: unknown) {
  try {
    process.stderr.write("NAVER_SHOPPING_MCP_START_FAILED\n");
  } catch {
    // 시작 실패를 알리지 못해도 종료 코드는 그대로 남긴다.
  }
  logDiagnostic("server", "start", [], diagnosticCode(error));
}
