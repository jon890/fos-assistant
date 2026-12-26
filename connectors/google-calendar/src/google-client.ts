import { fetchWithRetry, readFailure } from "../../core/runtime/retry.ts";
import {
  ALLOWED_CALLS,
  API_BASE,
  REQUEST_TIMEOUT_MS,
  RESPONSE_MAX_BYTES,
  TOKEN_URL,
  TOOL_DEADLINE_MS,
} from "./constants.ts";
import { errorClass } from "../../core/runtime/mcp-errors.ts";
import { GoogleCalendarError } from "./errors.ts";
import type { GoogleResponse } from "./resources.ts";
import {
  clearProxyEnvironment,
  type Env,
} from "../../core/runtime/mcp-runtime.ts";

export interface GoogleCalendarOptions {
  tokenUrl?: string;
  apiBase?: string;
  timeoutMs?: number;
  deadlineMs?: number;
  env?: Env;
}

/** 403 가운데 기다리면 풀리는 호출 한도의 까닭이다. Google 은 한도 초과를 429 와 403 두 가지로 답한다. */
const RATE_LIMIT_REASONS = new Set([
  "rateLimitExceeded",
  "userRateLimitExceeded",
  "quotaExceeded",
  "dailyLimitExceeded",
]);
/** 403 가운데 허락한 권한이 모자라 다시 연결해야 풀리는 까닭이다. */
const SCOPE_REASONS = new Set([
  "insufficientPermissions",
  "ACCESS_TOKEN_SCOPE_INSUFFICIENT",
]);

/** 403 가운데 이 캘린더나 일정을 바꿀 권한이 없는 까닭이다. */
const READ_ONLY_REASON = "requiredAccessLevel";
const NOT_ORGANIZER_REASON = "forbiddenForNonOrganizer";

type WriteCall =
  /** 새 일정이라 견줄 버전이 없다. */
  | { method: "POST"; path: string; body: unknown; etag?: undefined }
  | { method: "PATCH"; path: string; body: unknown; etag: string }
  | { method: "DELETE"; path: string; etag: string }
  | { method: "MOVE"; path: string; destination: string; etag: string };

/** 응답 본문을 상한까지만 읽는다. 넘으면 `RangeError` 다. */
async function bounded(response: Response): Promise<Uint8Array> {
  const length = Number(response.headers.get("content-length") ?? 0);
  if (Number.isFinite(length) && length > RESPONSE_MAX_BYTES)
    throw new RangeError("too_large");
  if (!response.body) return new Uint8Array();
  const reader = response.body.getReader();
  const parts: Uint8Array[] = [];
  let total = 0;
  try {
    while (true) {
      const next = await reader.read();
      if (next.done) break;
      total += next.value.byteLength;
      if (total > RESPONSE_MAX_BYTES) throw new RangeError("too_large");
      parts.push(next.value);
    }
  } finally {
    reader.releaseLock();
  }
  const result = new Uint8Array(total);
  let offset = 0;
  for (const part of parts) {
    result.set(part, offset);
    offset += part.byteLength;
  }
  return result;
}

/** 오류 본문의 까닭 낱말이다. 판정에만 쓰고 모델과 진단 줄에 넣지 않는다. */
function failureReasons(data: GoogleResponse | undefined): string[] {
  const error = data?.error;
  if (!error || typeof error !== "object") return [];
  return [error.errors, error.details]
    .flatMap((items) => (Array.isArray(items) ? items : []))
    .map((item) => item?.reason)
    .filter((reason): reason is string => typeof reason === "string");
}

/** 프로세스 하나가 쓰는 설정이다. 토큰과 전체 시간 상한은 도구 호출마다 새로 만드는 `GoogleCalendarCall` 이 갖는다. */
export class GoogleCalendar {
  readonly env: Env;
  readonly tokenUrl: string;
  readonly apiBase: string;
  readonly timeoutMs: number;
  readonly deadlineMs: number;
  constructor(options: GoogleCalendarOptions = {}) {
    clearProxyEnvironment();
    this.env = options.env ?? process.env;
    this.tokenUrl = options.tokenUrl ?? TOKEN_URL;
    this.apiBase = options.apiBase ?? API_BASE;
    this.timeoutMs = options.timeoutMs ?? REQUEST_TIMEOUT_MS;
    this.deadlineMs = options.deadlineMs ?? TOOL_DEADLINE_MS;
  }
  call() {
    return new GoogleCalendarCall(this);
  }
}

/**
 * 도구 호출 하나가 Google 에 보내는 요청들이다. 토큰은 이 호출에서 한 번 받아 메모리에서만 쓰고,
 * 요청마다 남은 전체 시간 안에서 제한 시간을 둔다.
 */
export class GoogleCalendarCall {
  private readonly deadline: number;
  private tokenValue?: Promise<string>;

  constructor(private readonly google: GoogleCalendar) {
    this.deadline = performance.now() + google.deadlineMs;
  }

  /** 요청에 줄 제한 시간이다. 전체 상한이 지났으면 요청을 보내지 않고 실패한다. */
  private timeout(stage: string) {
    const remaining = Math.floor(this.deadline - performance.now());
    if (remaining <= 0)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAVAILABLE", {
        stage,
        reason: "deadline",
      });
    return Math.min(this.google.timeoutMs, remaining);
  }

  /** 요청 하나를 보내고 상태와 JSON 객체를 돌려준다. 까닭은 모델에게 보내지 않는 진단 칸에 둔다. */
  private async send(
    stage: "token" | "api",
    url: string,
    init: RequestInit & { method: string },
  ) {
    const timeoutMs = this.timeout(stage);
    let response: Response;
    clearProxyEnvironment();
    try {
      response = await fetchWithRetry(url, {
        ...init,
        redirect: "manual",
        timeoutMs,
      });
    } catch (error) {
      throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAVAILABLE", {
        stage,
        reason: "transport",
        error_class: errorClass(error),
      });
    }
    const status = response.status;
    // 지우기는 본문 없이 성공한다.
    if (init.method === "DELETE" && status === 204)
      return { ok: true, status, data: {}, retry: undefined };
    let data: GoogleResponse | undefined;
    try {
      const value: unknown = JSON.parse(
        new TextDecoder().decode(await bounded(response)),
      );
      if (value && typeof value === "object" && !Array.isArray(value))
        data = value as GoogleResponse;
    } catch (error) {
      // 실패 응답은 본문을 읽지 못해도 상태로 판정한다.
      if (response.ok)
        throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAVAILABLE", {
          stage,
          status: String(status),
          reason: error instanceof RangeError ? "too_large" : "malformed_body",
        });
    }
    if (response.ok && !data)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAVAILABLE", {
        stage,
        status: String(status),
        reason: "not_object",
      });
    return {
      ok: response.ok,
      status,
      data: data ?? {},
      retry: readFailure(init.method, response),
    };
  }

  private token() {
    this.tokenValue ??= this.readToken();
    return this.tokenValue;
  }

  /**
   * 지금 쓸 access token 이다. 단추로 만든 연결은 실행기가 넣은 토큰 통로 주소에서 받고, 붙여 넣은 연결은 그 값이 비어
   * 세 칸으로 스스로 갱신한다(docs/features/connectors/connector-oauth/design.md 「선언」). 받은 토큰은 파일과 로그에 쓰지 않는다.
   */
  private async readToken(): Promise<string> {
    const env = this.google.env;
    const passage = env.GOOGLE_CALENDAR_OAUTH_TOKEN_URL?.trim();
    const result = passage
      ? await this.send("token", passage, {
          method: "GET",
          headers: { accept: "application/json" },
        })
      : await this.refresh(env);
    const status = String(result.status);
    if (!result.ok) {
      // 통로는 실패를 상태로만 답한다. 표식이 틀림(401), 연결 없음(404), 다시 연결 필요(409)는 다시 연결할 일이다.
      const rejected = passage
        ? [401, 404, 409].includes(result.status)
        : result.data.error === "invalid_grant" ||
          result.data.error === "invalid_client";
      throw new GoogleCalendarError(
        rejected
          ? "GOOGLE_CALENDAR_UNAUTHORIZED"
          : "GOOGLE_CALENDAR_UNAVAILABLE",
        { stage: "token", status, reason: passage ? "passage" : "refresh" },
        result.retry,
      );
    }
    const token = result.data.access_token;
    if (typeof token !== "string" || !token)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAVAILABLE", {
        stage: "token",
        reason: "no_access_token",
      });
    return token;
  }

  private refresh(env: Env) {
    const clientId = env.GOOGLE_CALENDAR_OAUTH_CLIENT_ID?.trim();
    const secret = env.GOOGLE_CALENDAR_OAUTH_CLIENT_SECRET?.trim();
    const refresh = env.GOOGLE_CALENDAR_OAUTH_REFRESH_TOKEN?.trim();
    if (!clientId || !secret || !refresh)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAUTHORIZED");
    return this.send("token", this.google.tokenUrl, {
      method: "POST",
      headers: {
        "content-type": "application/x-www-form-urlencoded",
        accept: "application/json",
      },
      body: new URLSearchParams({
        client_id: clientId,
        client_secret: secret,
        refresh_token: refresh,
        grant_type: "refresh_token",
      }),
    });
  }

  /** 허용 목록 안의 조회를 보내고 성공한 응답만 돌려준다. 실패는 까닭마다 다른 코드로 바꾼다. */
  async get(
    path: string,
    query: Record<string, string> = {},
  ): Promise<GoogleResponse> {
    if (!ALLOWED_CALLS.some((allowed) => allowed.test(`GET ${path}`)))
      throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAVAILABLE", {
        stage: "api",
        reason: "call_not_allowed",
      });
    const token = await this.token();
    const result = await this.send(
      "api",
      `${this.google.apiBase}${path}?${new URLSearchParams(query)}`,
      {
        method: "GET",
        headers: {
          authorization: `Bearer ${token}`,
          accept: "application/json",
        },
      },
    );
    if (result.ok) return result.data;
    return this.reject(result);
  }

  /**
   * 허용 목록 안의 쓰기를 한 번만 보낸다. 있는 일정을 바꾸는 요청은 모두 읽었을 때의 버전을 조건으로 보내고,
   * 참석자에게 알림이 가지 않게 한다. 보낸 뒤 처리됐는지 모르면 `GOOGLE_CALENDAR_WRITE_UNKNOWN` 이고 부른 쪽이 다시 읽어 확인한다.
   */
  async write(write: WriteCall): Promise<GoogleResponse> {
    const method = write.method === "MOVE" ? "POST" : write.method;
    if (
      !ALLOWED_CALLS.some((allowed) => allowed.test(`${method} ${write.path}`))
    )
      throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAVAILABLE", {
        stage: "api",
        reason: "call_not_allowed",
      });
    const token = await this.token();
    // 남은 시간이 없으면 보내지 않은 것이 분명하다. 아래의 결과를 모르는 실패와 섞지 않는다.
    this.timeout("api");
    const query = new URLSearchParams({
      sendUpdates: "none",
      ...(write.method === "MOVE" ? { destination: write.destination } : {}),
    });
    let result: Awaited<ReturnType<GoogleCalendarCall["send"]>>;
    try {
      result = await this.send(
        "api",
        `${this.google.apiBase}${write.path}?${query}`,
        {
          method,
          headers: {
            authorization: `Bearer ${token}`,
            accept: "application/json",
            ...("body" in write ? { "content-type": "application/json" } : {}),
            ...(write.etag ? { "if-match": write.etag } : {}),
          },
          ...("body" in write ? { body: JSON.stringify(write.body) } : {}),
        },
      );
    } catch (error) {
      throw new GoogleCalendarError(
        "GOOGLE_CALENDAR_WRITE_UNKNOWN",
        error instanceof GoogleCalendarError
          ? error.diagnostic
          : { stage: "api", error_class: errorClass(error) },
      );
    }
    if (result.ok) return result.data;
    if (result.status >= 500)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_WRITE_UNKNOWN", {
        stage: "api",
        status: String(result.status),
      });
    return this.reject(result);
  }

  /** 실패한 응답을 까닭마다 다른 코드로 바꾼다. */
  private reject(
    result: Awaited<ReturnType<GoogleCalendarCall["send"]>>,
  ): never {
    const diagnostic = { stage: "api", status: String(result.status) };
    if (result.status === 401)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAUTHORIZED", diagnostic);
    if (result.status === 403) {
      const reasons = failureReasons(result.data);
      if (reasons.some((reason) => RATE_LIMIT_REASONS.has(reason)))
        throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAVAILABLE", {
          ...diagnostic,
          reason: "rate_limit",
        });
      if (reasons.some((reason) => SCOPE_REASONS.has(reason)))
        throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAUTHORIZED", {
          ...diagnostic,
          reason: "scope",
        });
      if (reasons.includes(READ_ONLY_REASON))
        throw new GoogleCalendarError("GOOGLE_CALENDAR_READ_ONLY", diagnostic);
      if (reasons.includes(NOT_ORGANIZER_REASON))
        throw new GoogleCalendarError(
          "GOOGLE_CALENDAR_EVENT_NOT_EDITABLE",
          diagnostic,
        );
      throw new GoogleCalendarError("GOOGLE_CALENDAR_FORBIDDEN", diagnostic);
    }
    if (result.status === 404 || result.status === 410)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_NOT_FOUND", diagnostic);
    if (result.status === 400)
      throw new GoogleCalendarError(
        "GOOGLE_CALENDAR_INVALID_INPUT",
        diagnostic,
      );
    if (result.status === 412)
      throw new GoogleCalendarError(
        "GOOGLE_CALENDAR_TARGET_CHANGED",
        diagnostic,
      );
    // 429, 3xx(리디렉션을 따르지 않는다), 5xx 는 모두 잠시 뒤 다시 할 일이다.
    throw new GoogleCalendarError(
      "GOOGLE_CALENDAR_UNAVAILABLE",
      diagnostic,
      result.retry,
    );
  }
}
