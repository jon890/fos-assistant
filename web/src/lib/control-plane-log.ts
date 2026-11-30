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

export function warnControlPlane(failure: ControlPlaneFailure): void {
  const parts = [`[control-plane] stage=${failure.stage}`];
  if (failure.method) parts.push(`method=${failure.method}`);
  parts.push(`path=${redactControlPlanePath(failure.path)}`);
  if (failure.status !== undefined) parts.push(`status=${failure.status}`);
  if (failure.dropped !== undefined) parts.push(`dropped=${failure.dropped}`);
  if (failure.error !== undefined) parts.push(describeError(failure.error));
  console.warn(parts.join(" "));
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
    return await fetchImpl(url, { ...init, signal });
  } catch (error) {
    if (!abortedByCaller(callerSignal))
      warnControlPlane({
        stage: "fetch",
        method: init.method ?? "GET",
        path: options.path,
        error,
      });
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
