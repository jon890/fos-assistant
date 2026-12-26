import {
  createServiceCall,
  type ServiceCall,
  type ServiceResponse,
} from "../../core/connector/service-call.ts";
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

/** 오류 본문의 까닭 낱말이다. 판정에만 쓰고 모델과 진단 줄에 넣지 않는다. */
function failureReasons(data: GoogleResponse): string[] {
  const error = data.error;
  if (!error || typeof error !== "object") return [];
  return [error.errors, error.details]
    .flatMap((items) => (Array.isArray(items) ? items : []))
    .map((item) => item?.reason)
    .filter((reason): reason is string => typeof reason === "string");
}

/**
 * 응답 본문을 JSON 객체로 읽는다. 성공 응답이 객체가 아니면 실패로 끝내고, 실패 응답은 상태로 판정하므로 빈 객체로 둔다.
 * `write` 가 참이면 이미 보낸 쓰기라 결과를 모르는 실패다.
 */
function objectBody(
  stage: "token" | "api",
  { ok, status, data }: ServiceResponse,
  write = false,
): GoogleResponse {
  if (data && typeof data === "object" && !Array.isArray(data)) return data;
  if (!ok) return {};
  throw new GoogleCalendarError(
    "GOOGLE_CALENDAR_UNAVAILABLE",
    {
      stage,
      status: String(status),
      reason: data === undefined ? "malformed_body" : "not_object",
    },
    { outcomeUnknown: write },
  );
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
  private readonly service: ServiceCall;

  constructor(private readonly google: GoogleCalendar) {
    this.service = createServiceCall({
      unavailable: (diagnostic, extra) =>
        new GoogleCalendarError(
          "GOOGLE_CALENDAR_UNAVAILABLE",
          diagnostic,
          extra,
        ),
      apiBase: google.apiBase,
      allowedCalls: ALLOWED_CALLS,
      headers: { accept: "application/json" },
      timeoutMs: google.timeoutMs,
      deadlineMs: google.deadlineMs,
      responseMaxBytes: RESPONSE_MAX_BYTES,
      readToken: () => this.readToken(),
    });
  }

  /**
   * 지금 쓸 access token 이다. 단추로 만든 연결은 실행기가 넣은 토큰 통로 주소에서 받고, 붙여 넣은 연결은 그 값이 비어
   * 세 칸으로 스스로 갱신한다(docs/features/connectors/connector-oauth/design.md 「선언」). 받은 토큰은 파일과 로그에 쓰지 않는다.
   */
  private async readToken(): Promise<string> {
    const env = this.google.env;
    const passage = env.GOOGLE_CALENDAR_OAUTH_TOKEN_URL?.trim();
    const result = passage
      ? await this.service.fetchJson("token", passage, {
          method: "GET",
          headers: { accept: "application/json" },
        })
      : await this.refresh(env);
    const data = objectBody("token", result);
    const status = String(result.status);
    if (!result.ok) {
      // 통로는 실패를 상태로만 답한다. 표식이 틀림(401), 연결 없음(404), 다시 연결 필요(409)는 다시 연결할 일이다.
      const rejected = passage
        ? [401, 404, 409].includes(result.status)
        : data.error === "invalid_grant" || data.error === "invalid_client";
      throw new GoogleCalendarError(
        rejected
          ? "GOOGLE_CALENDAR_UNAUTHORIZED"
          : "GOOGLE_CALENDAR_UNAVAILABLE",
        { stage: "token", status, reason: passage ? "passage" : "refresh" },
        { retry: result.retry },
      );
    }
    const token = data.access_token;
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
    return this.service.fetchJson("token", this.google.tokenUrl, {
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
    const result = await this.service.api("GET", path, { query });
    const data = objectBody("api", result);
    return result.ok ? data : this.reject(result, data);
  }

  /**
   * 허용 목록 안의 쓰기를 한 번만 보낸다. 있는 일정을 바꾸는 요청은 모두 읽었을 때의 버전을 조건으로 보내고,
   * 참석자에게 알림이 가지 않게 한다. 보낸 뒤 처리됐는지 모르면 `GOOGLE_CALENDAR_WRITE_UNKNOWN` 이고 부른 쪽이 다시 읽어 확인한다.
   */
  async write(write: WriteCall): Promise<GoogleResponse> {
    const method = write.method === "MOVE" ? "POST" : write.method;
    let result: ServiceResponse;
    let data: GoogleResponse;
    try {
      result = await this.service.api(method, write.path, {
        query: {
          sendUpdates: "none",
          ...(write.method === "MOVE"
            ? { destination: write.destination }
            : {}),
        },
        headers: write.etag ? { "if-match": write.etag } : {},
        body: "body" in write ? write.body : undefined,
      });
      // 지우기는 본문 없이 성공한다.
      data =
        method === "DELETE" && result.status === 204
          ? {}
          : objectBody("api", result, true);
    } catch (error) {
      // 허용 목록, 토큰, 시간 상한에서 멈춘 쓰기는 나가지 않은 것이 분명하다. 결과를 모르는 실패와 섞지 않는다.
      if (error instanceof GoogleCalendarError && !error.outcomeUnknown)
        throw error;
      throw new GoogleCalendarError(
        "GOOGLE_CALENDAR_WRITE_UNKNOWN",
        error instanceof GoogleCalendarError
          ? error.diagnostic
          : { stage: "api", error_class: errorClass(error) },
      );
    }
    if (result.ok) return data;
    if (result.outcomeUnknown)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_WRITE_UNKNOWN", {
        stage: "api",
        status: String(result.status),
      });
    return this.reject(result, data);
  }

  /** 실패한 응답을 까닭마다 다른 코드로 바꾼다. */
  private reject(result: ServiceResponse, data: GoogleResponse): never {
    const diagnostic = { stage: "api", status: String(result.status) };
    if (result.status === 401)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAUTHORIZED", diagnostic);
    if (result.status === 403) {
      const reasons = failureReasons(data);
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
    throw new GoogleCalendarError("GOOGLE_CALENDAR_UNAVAILABLE", diagnostic, {
      retry: result.retry,
    });
  }
}
