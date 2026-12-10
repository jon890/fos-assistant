/**
 * web 서버가 Control Plane 을 부르다 실패한 것을 남기는 한 곳이다.
 *
 * <p>로그에는 예외 메시지와 응답 본문을 넣지 않는다. 메시지에 주소, 토큰, 사용자 글이 섞일 수 있다. 대신 단계,
 * 메서드, 번호를 지운 경로, HTTP 상태, 예외 종류와 그 원인의 종류(`ECONNREFUSED` 같은 코드)를 한 줄로 남긴다.
 * `@/auth` 를 읽지 않아 단위 테스트가 따로 부를 수 있게 `control-plane.ts` 와 나눠 둔다.
 */

/** 응답을 다 읽는 호출(`callControlPlane`)의 시간 한도다. Control Plane 의 가장 긴 동기 호출(플러그인 도구 실행 75초)보다 길게 둔다. */
export const CONTROL_PLANE_TIMEOUT_MS = 120_000;

/** 로그인 판정의 시간 한도다. 로그인 화면이 오래 멈추지 않게 짧게 둔다. */
export const SIGN_IN_TIMEOUT_MS = 10_000;

export type ControlPlaneStage =
  /** 환경 변수가 없어 호출을 만들지 못했다 */
  | "config"
  /** fetch 가 던졌다. 연결 실패와 시간 초과가 여기 든다 */
  | "fetch"
  /** 응답 상태로 판정하지 못했다 */
  | "status"
  /** 본문을 다 읽지 못했다 */
  | "body"
  /** 본문이 JSON 이 아니다 */
  | "parse"
  /** 계약에 맞지 않는 줄을 버렸다 */
  | "shape";

export type ControlPlaneFailure = {
  stage: ControlPlaneStage;
  path: string;
  method?: string;
  status?: number;
  error?: unknown;
  /** `shape` 에서 버린 줄 수 */
  dropped?: number;
};

const KEPT_SEGMENT = /^(?:[a-z][a-z-]*|v\d+)$/;
/** 이 이름 뒤의 경로는 사용자가 정한 파일 이름이라 통째로 지운다. */
const FILE_SEGMENTS = new Set(["files"]);

/**
 * 경로에서 번호와 사용자가 정한 값을 지운다.
 *
 * <p>질의 문자열은 버린다. 소문자와 `-` 로만 된 이름(`conversations`, `handoffs`)과 `v1` 같은 버전만 두고
 * 나머지 칸(번호, UUID, 메일 주소)은 `:id` 로 바꾼다. `files` 뒤는 파일 이름이라 `:path` 하나로 줄인다.
 */
export function redactControlPlanePath(path: string): string {
  const bare = path.split(/[?#]/, 1)[0];
  const kept: string[] = [];
  for (const segment of bare.split("/")) {
    if (segment === "") {
      kept.push(segment);
      continue;
    }
    if (!KEPT_SEGMENT.test(segment)) {
      kept.push(":id");
      continue;
    }
    kept.push(segment);
    if (FILE_SEGMENTS.has(segment)) {
      kept.push(":path");
      break;
    }
  }
  return kept.join("/");
}

/** `name` 칸을 가진 오류 모양인지 본다. 다른 실행 영역에서 만든 오류도 `instanceof Error` 가 맞지 않아 칸으로 본다. */
function errorName(value: unknown): string | null {
  if (!value || typeof value !== "object") return null;
  const name = (value as { name?: unknown }).name;
  return typeof name === "string" ? name : null;
}

/** 오류의 종류만 꺼낸다. 메시지는 읽지 않는다. 원인이 있으면 그 종류와 `code`(`ECONNREFUSED`, `UND_ERR_*`)를 붙인다. */
export function describeError(error: unknown): string {
  const name = errorName(error);
  if (name === null) return `error=${typeof error}`;
  const parts = [`error=${name}`];
  const cause = (error as { cause?: unknown }).cause;
  if (cause && typeof cause === "object") {
    const causeName = errorName(cause);
    const code = (cause as { code?: unknown }).code;
    const codeText = typeof code === "string" ? code : null;
    if (causeName !== null)
      parts.push(`cause=${causeName}${codeText ? `/${codeText}` : ""}`);
    else if (codeText) parts.push(`cause=${codeText}`);
  }
  return parts.join(" ");
}

function describeFailure(failure: ControlPlaneFailure): string {
  const parts = [`[control-plane] stage=${failure.stage}`];
  if (failure.method) parts.push(`method=${failure.method}`);
  parts.push(`path=${redactControlPlanePath(failure.path)}`);
  if (failure.status !== undefined) parts.push(`status=${failure.status}`);
  if (failure.dropped !== undefined) parts.push(`dropped=${failure.dropped}`);
  if (failure.error !== undefined) parts.push(describeError(failure.error));
  return parts.join(" ");
}

export function warnControlPlane(failure: ControlPlaneFailure): void {
  console.warn(describeFailure(failure));
}

/** fetch 실패의 원인이 연결 거절인가. Node fetch 는 원인을 `cause` 에, 여러 주소를 시도하면 `cause.errors` 에 둔다. */
export function connectionRefused(error: unknown): boolean {
  const cause = (error as { cause?: { code?: unknown; errors?: unknown } })
    ?.cause;
  if (cause?.code === "ECONNREFUSED") return true;
  const errors = cause?.errors;
  return (
    Array.isArray(errors) &&
    errors.length > 0 &&
    errors.every(
      (item) => (item as { code?: unknown })?.code === "ECONNREFUSED",
    )
  );
}

/**
 * 연결 거절이 이 시간 넘게 이어지면 배포가 아니라 Control Plane 이 죽은 것으로 보고 에러로 남긴다.
 *
 * <p>배포 중 Control Plane 이 멈추는 시간(실측 15~19초)보다 넉넉하게 둔다. 열린 화면은 5초마다 SSE 를 다시
 * 열므로, 죽은 채로 이 시간이 지나면 다음 거절에서 에러가 남는다.
 */
export const REFUSED_ALERT_MS = 60_000;

/**
 * 거절 사이가 이 시간보다 벌어지면 앞 거절과 이어 세지 않는다.
 *
 * <p>`REFUSED_ALERT_MS` 의 두 배로 둔다. 브라우저는 뒤로 간 탭의 타이머를 1분 단위로 늦추므로, 그런 탭 하나만 열려
 * 있어도 Control Plane 이 죽어 있으면 거절이 이어진 것으로 센다.
 */
const REFUSED_GAP_MS = 2 * REFUSED_ALERT_MS;

/**
 * 이 web 서버 프로세스가 본 연결 거절이 언제부터 이어지는지다.
 *
 * <p>Control Plane 의 응답을 하나라도 받으면 비운다. 거절 사이가 `REFUSED_GAP_MS` 보다 벌어져도 새로 센다.
 * 한가한 동안 요청이 없어 응답을 받지 못한 채 다음 배포를 맞아도 앞 배포부터 이어진 것으로 세지 않는다.
 */
const refusals: { since: number | null; last: number } = {
  since: null,
  last: 0,
};

/** 거절 하나를 세고 거절이 이어진 시간(ms)을 돌려준다. */
function noteRefused(now: number): number {
  if (refusals.since === null || now - refusals.last > REFUSED_GAP_MS)
    refusals.since = now;
  refusals.last = now;
  return now - refusals.since;
}

/** 거절을 센 기록을 비운다. Control Plane 에 닿았을 때와 테스트 사이에 부른다. */
export function resetRefusals(): void {
  refusals.since = null;
  refusals.last = 0;
}

/**
 * 연결 거절을 남긴다. 배포 중 거절은 경고 한 줄이고, `REFUSED_ALERT_MS` 넘게 이어지면 에러 한 줄이다.
 * 둘 다 스택을 찍지 않는다.
 */
function logRefused(failure: ControlPlaneFailure): void {
  const refusedFor = noteRefused(Date.now());
  if (refusedFor < REFUSED_ALERT_MS) {
    console.warn(describeFailure(failure));
    return;
  }
  console.error(`${describeFailure(failure)} refused_for_ms=${refusedFor}`);
}

/** 부르는 쪽이 끊은 것인지 본다. 이때는 실패가 아니라 로그를 남기지 않는다. */
function abortedByCaller(signal: AbortSignal | null | undefined): boolean {
  return signal?.aborted === true;
}

export type ControlPlaneFetchOptions = {
  path: string;
  /**
   * `total` 은 본문을 다 읽을 때까지, `headers` 는 응답 머리가 올 때까지만 시간을 잰다. 끝나지 않는 스트림과
   * 크기를 모르는 업로드는 `none` 으로 둔다.
   */
  timeout: { mode: "total" | "headers"; ms: number } | { mode: "none" };
  fetchImpl?: typeof fetch;
};

/**
 * Control Plane 에 요청을 보내고 fetch 가 던지면 로그를 남긴 뒤 다시 던진다.
 *
 * <p>시간 한도는 부르는 쪽이 넘긴 `signal` 과 합친다. 시간이 다 되면 `TimeoutError` 로 끊긴다.
 */
export async function fetchControlPlane(
  url: string,
  init: RequestInit,
  options: ControlPlaneFetchOptions,
): Promise<Response> {
  const fetchImpl = options.fetchImpl ?? fetch;
  const callerSignal = init.signal ?? undefined;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let limit: AbortSignal | undefined;
  if (options.timeout.mode === "total") {
    limit = AbortSignal.timeout(options.timeout.ms);
  } else if (options.timeout.mode === "headers") {
    const controller = new AbortController();
    timer = setTimeout(
      () =>
        controller.abort(
          new DOMException(
            "응답 머리를 기다리다 시간이 다 됐다",
            "TimeoutError",
          ),
        ),
      options.timeout.ms,
    );
    limit = controller.signal;
  }
  const signal =
    limit && callerSignal
      ? AbortSignal.any([callerSignal, limit])
      : (limit ?? callerSignal);
  try {
    const response = await fetchImpl(url, { ...init, signal });
    resetRefusals();
    return response;
  } catch (error) {
    if (!abortedByCaller(callerSignal)) {
      const failure: ControlPlaneFailure = {
        stage: "fetch",
        method: init.method ?? "GET",
        path: options.path,
        error,
      };
      if (connectionRefused(error)) logRefused(failure);
      else warnControlPlane(failure);
    }
    throw error;
  } finally {
    if (timer !== undefined) clearTimeout(timer);
  }
}

/** 계약에 맞는 줄만 남기고, 버린 줄이 있으면 그 수를 남긴다. */
export function keepValidRows<T>(
  rows: readonly unknown[],
  read: (row: unknown) => T | null,
  path: string,
): T[] {
  const kept = rows.map(read).filter((row): row is T => row !== null);
  if (kept.length < rows.length)
    warnControlPlane({
      stage: "shape",
      path,
      dropped: rows.length - kept.length,
    });
  return kept;
}
