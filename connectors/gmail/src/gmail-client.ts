import { fetchWithRetry, readFailure } from "../../core/runtime/retry.ts";
import {
  TOKEN_URL,
  API_BASE,
  UPLOAD_BASE,
  RESPONSE_MAX_BYTES,
  READ_LIMIT_MS,
} from "./constants.ts";
import { errorClass } from "../../core/runtime/mcp-errors.ts";
import {
  DAILY_LIMIT,
  DEADLINE,
  deadlineError,
  GmailError,
  isOutcomeUnknown,
  withNothingChanged,
} from "./errors.ts";
import { BodyStore } from "./body-store.ts";
import type { GmailResponse, Label } from "./resources.ts";
import {
  clearProxyEnvironment,
  type Env,
} from "../../core/runtime/mcp-runtime.ts";

export interface GmailOptions {
  tokenUrl?: string;
  apiBase?: string;
  uploadBase?: string;
  timeoutMs?: number;
  env?: Env;
  /** 읽기 상한을 재는 시계(밀리초)와 요청을 보내는 함수다. 테스트가 바꿔 넣어 기다리지 않고 지연을 흉내 낸다. */
  now?: () => number;
  send?: typeof fetchWithRetry;
}
async function bounded(response: Response, error: string): Promise<Uint8Array> {
  const length = Number(response.headers.get("content-length") ?? 0);
  if (Number.isFinite(length) && length > RESPONSE_MAX_BYTES)
    throw new GmailError(error);
  if (!response.body) return new Uint8Array();
  const reader = response.body.getReader();
  const parts: Uint8Array[] = [];
  let total = 0;
  try {
    while (true) {
      const next = await reader.read();
      if (next.done) break;
      total += next.value.byteLength;
      if (total > RESPONSE_MAX_BYTES) throw new GmailError(error);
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
/**
 * Gmail 이 403 으로 답하는, 하루 한도로 확인되지 않은 호출 한도의 까닭이다. 권한 문제가 아니라 잠시 뒤 다시 하면 되는 일이다.
 * https://developers.google.com/workspace/gmail/api/guides/handle-errors
 */
const LIMIT_REASONS = new Set<unknown>([
  "userRateLimitExceeded",
  "rateLimitExceeded",
]);
/** 하루 한도의 까닭이다. 초기화되거나 앱 주인이 콘솔에서 한도를 올릴 때까지 다시 불러도 되지 않는다. */
const DAILY_LIMIT_REASONS = new Set<unknown>(["dailyLimitExceeded"]);

function hasReason(data: GmailResponse | undefined, reasons: Set<unknown>) {
  const error = data?.error as { errors?: unknown } | null | undefined;
  return (
    Array.isArray(error?.errors) &&
    error.errors.some((item) => reasons.has(item?.reason))
  );
}

/** 하루 한도인지 가르려고 읽는 429 의 본문이다. 읽지 못하면 까닭을 모르는 것으로 둔다. */
async function failureBody(
  response: Response,
): Promise<GmailResponse | undefined> {
  try {
    const raw = await bounded(response, "GMAIL_UNAVAILABLE");
    return JSON.parse(new TextDecoder().decode(raw)) as GmailResponse;
  } catch {
    await response.body?.cancel().catch(() => undefined);
    return undefined;
  }
}

/** 요청을 보낸 뒤 답을 받지 못했을 때의 코드다. 쓰기는 이미 됐을 수 있어 실패라고 하지 않는다. */
function unansweredCode(method: string, path: string) {
  if (method === "GET") return "GMAIL_UNAVAILABLE";
  return path === "/messages/send"
    ? "GMAIL_SEND_UNKNOWN"
    : "GMAIL_WRITE_UNKNOWN";
}

/** 도구 호출 하나가 쓰는 클라이언트다. 읽기 상한을 이 값이 가지므로 호출끼리 함께 쓰지 않는다. */
export class Gmail {
  readonly env: Env;
  readonly tokenUrl: string;
  readonly apiBase: string;
  readonly uploadBase: string;
  readonly timeoutMs: number;
  private readonly now: () => number;
  private readonly send: typeof fetchWithRetry;
  private readonly startedAt: number;
  private readLimitMs = READ_LIMIT_MS;
  private writing = false;
  /** 메일함이 바뀌었거나 바뀌었을 수 있는가. Gmail 이 거절한 쓰기는 세지 않는다. */
  private touched = false;
  /** 나눠 읽는 본문을 두는 곳이다. 서버가 도구 호출마다 같은 것을 넘긴다. */
  readonly bodies: BodyStore;
  constructor(options: GmailOptions, bodies = new BodyStore(options.now)) {
    this.bodies = bodies;
    clearProxyEnvironment();
    this.env = options.env ?? process.env;
    this.tokenUrl = options.tokenUrl ?? TOKEN_URL;
    this.apiBase = options.apiBase ?? API_BASE;
    this.uploadBase = options.uploadBase ?? UPLOAD_BASE;
    this.timeoutMs = options.timeoutMs ?? 15_000;
    this.now = options.now ?? (() => performance.now());
    this.send = options.send ?? fetchWithRetry;
    this.startedAt = this.now();
  }
  /** 이 도구 호출의 읽기를 모두 합친 상한을 바꾼다. 부른 때가 아니라 도구 호출을 시작한 때부터 잰다. */
  limitReads(milliseconds: number) {
    this.readLimitMs = milliseconds;
  }
  /**
   * 요청 하나에 줄 시간이다. 읽기는 읽기 상한의 남은 시간까지만 준다.
   * 상한이 지나면 읽기와 첫 쓰기를 보내지 않고 던지므로 아무것도 바뀌지 않은 것이 분명하다.
   * 쓰기는 요청 상한을 모두 준다. 일찍 끊으면 됐는지 모르는 결과가 늘어난다. 쓰기를 시작한 뒤의 다음 묶음도 막지 않는다.
   */
  private allowance(stage: string, write: boolean, timeoutMs: number) {
    if (write && this.writing) return timeoutMs;
    const remaining = Math.floor(
      this.startedAt + this.readLimitMs - this.now(),
    );
    if (remaining <= 0) throw deadlineError(stage);
    if (!write) return Math.min(timeoutMs, remaining);
    this.writing = true;
    return timeoutMs;
  }
  /**
   * 요청 하나를 보내고 JSON 객체를 돌려준다. 실패는 선언된 코드로 바꾸고, 까닭은 모델에게 보내지 않는 진단 칸에 둔다.
   * 진단 칸은 단계(`token`, `api`), HTTP 상태 숫자, 예외 종류, 까닭 낱말뿐이다. 응답 본문과 주소는 넣지 않는다.
   */
  async request(
    ...args: Parameters<Gmail["exchange"]>
  ): Promise<GmailResponse> {
    const [, init, tokenEndpoint] = args;
    const write = !tokenEndpoint && init.method !== "GET";
    try {
      const data = await this.exchange(...args);
      this.touched ||= write;
      return data;
    } catch (error) {
      this.touched ||= write && isOutcomeUnknown(error);
      throw error;
    }
  }
  /** 도구가 끝까지 처리하지 못한 실패다. 메일함을 바꾸기 전이면 바뀐 메일이 없다고 적는다. 적지 않으면 모델이 바뀌었는지 모른다고 답한다. */
  failure(error: unknown) {
    return this.touched ? error : withNothingChanged(error);
  }
  private async exchange(
    url: string,
    init: RequestInit,
    tokenEndpoint = false,
    unavailable = "GMAIL_UNAVAILABLE",
    timeoutMs = this.timeoutMs,
  ): Promise<GmailResponse> {
    const stage = tokenEndpoint ? "token" : "api";
    // 토큰 갱신은 POST 지만 메일함을 바꾸지 않으므로 읽기로 센다.
    const write = !tokenEndpoint && init.method !== "GET";
    const allowedMs = this.allowance(stage, write, timeoutMs);
    /** 요청 상한이 아니라 읽기 상한의 남은 시간이 요청을 끊었는가. */
    const cut = (error: unknown) =>
      allowedMs < timeoutMs && errorClass(error) === "timeouterror";
    let response: Response;
    clearProxyEnvironment();
    try {
      response = await this.send(url, {
        ...init,
        redirect: "manual",
        timeoutMs: allowedMs,
      });
    } catch (error) {
      if (cut(error)) throw deadlineError(stage);
      throw new GmailError(unavailable, undefined, {
        stage,
        reason: "transport",
        error_class: errorClass(error),
      });
    }
    const status = String(response.status);
    const retry = readFailure(init.method, response);
    if (retry) {
      if (
        response.status === 429 &&
        !tokenEndpoint &&
        hasReason(await failureBody(response), DAILY_LIMIT_REASONS)
      )
        throw new GmailError(DAILY_LIMIT, undefined, { stage, status });
      await response.body?.cancel().catch(() => undefined);
      // 남은 시간이 짧아 다시 보내지 못했을 수 있으므로 까닭에 읽기 상한을 적는다.
      throw new GmailError(unavailable, retry, {
        stage,
        status,
        reason: allowedMs < timeoutMs ? DEADLINE : undefined,
      });
    }
    let raw: Uint8Array;
    try {
      raw = await bounded(response, unavailable);
    } catch (error) {
      if (cut(error)) throw deadlineError(stage);
      throw new GmailError(unavailable, undefined, {
        stage,
        status,
        reason: error instanceof GmailError ? "too_large" : "read",
        error_class:
          error instanceof GmailError ? undefined : errorClass(error),
      });
    }
    let data: GmailResponse | undefined = undefined;
    let malformed = false;
    try {
      if (raw.length) data = JSON.parse(new TextDecoder().decode(raw));
    } catch {
      data = undefined;
      malformed = true;
    }
    if (!response.ok) {
      if (tokenEndpoint)
        throw data?.error === "invalid_grant" ||
          data?.error === "invalid_client"
          ? new GmailError("GMAIL_UNAUTHORIZED")
          : new GmailError("GMAIL_UNAVAILABLE", undefined, { stage, status });
      if (response.status === 401) throw new GmailError("GMAIL_UNAUTHORIZED");
      if (
        (response.status === 403 || response.status === 429) &&
        hasReason(data, DAILY_LIMIT_REASONS)
      )
        throw new GmailError(DAILY_LIMIT, undefined, { stage, status });
      if (response.status === 403)
        throw hasReason(data, LIMIT_REASONS)
          ? new GmailError("GMAIL_UNAVAILABLE", undefined, {
              stage,
              status,
              reason: "limit_exceeded",
            })
          : new GmailError("GMAIL_FORBIDDEN");
      if (response.status === 400 || response.status === 404)
        throw new GmailError("GMAIL_INVALID_INPUT");
      // 429, 3xx(리디렉션을 따르지 않는다), 5xx 는 모두 잠시 뒤 다시 할 일이라 코드는 하나이고 상태는 진단 줄로 가른다.
      throw new GmailError(
        response.status >= 500 ? unavailable : "GMAIL_UNAVAILABLE",
        undefined,
        { stage, status },
      );
    }
    if (raw.length === 0) return {};
    if (!data || typeof data !== "object" || Array.isArray(data))
      throw new GmailError(unavailable, undefined, {
        stage,
        status,
        reason: malformed ? "malformed_json" : "not_object",
      });
    return data;
  }
  /**
   * 지금 쓸 access token 이다. 단추로 만든 연결은 실행기가 토큰 통로 주소를 `GMAIL_OAUTH_TOKEN_URL` 에 넣고,
   * 붙여 넣은 연결은 그 값이 비어 세 칸으로 스스로 갱신한다(docs/features/connectors/connector-oauth/design.md 「선언」).
   */
  async token() {
    const passage = this.env.GMAIL_OAUTH_TOKEN_URL?.trim();
    if (passage) return this.passageToken(passage);
    const clientId = this.env.GMAIL_OAUTH_CLIENT_ID?.trim(),
      secret = this.env.GMAIL_OAUTH_CLIENT_SECRET?.trim(),
      refresh = this.env.GMAIL_OAUTH_REFRESH_TOKEN?.trim();
    if (!clientId || !secret || !refresh)
      throw new GmailError("GMAIL_UNAUTHORIZED");
    const body = new URLSearchParams({
      client_id: clientId,
      client_secret: secret,
      refresh_token: refresh,
      grant_type: "refresh_token",
    });
    const result = await this.request(
      this.tokenUrl,
      {
        method: "POST",
        headers: {
          "content-type": "application/x-www-form-urlencoded",
          accept: "application/json",
        },
        body,
      },
      true,
    );
    if (typeof result.access_token !== "string" || !result.access_token)
      throw new GmailError("GMAIL_UNAVAILABLE", undefined, {
        stage: "token",
        reason: "no_access_token",
      });
    return result.access_token;
  }
  /**
   * 지금 연결을 가르는 값이다. 비밀값이 들어 있으므로 지문으로 바꿔서만 쓴다.
   * 토큰 통로의 주소는 다른 계정으로 다시 연결해도 같을 수 있어 받은 토큰으로 가른다. 토큰이 바뀌면 다른 연결로 본다.
   * 붙여 넣은 연결은 호출마다 새 토큰을 받으므로 연결 값으로 가른다.
   */
  connection(accessToken: string) {
    if (this.env.GMAIL_OAUTH_TOKEN_URL?.trim()) return accessToken;
    return JSON.stringify([
      this.env.GMAIL_OAUTH_CLIENT_ID,
      this.env.GMAIL_OAUTH_REFRESH_TOKEN,
    ]);
  }
  /**
   * 토큰 통로에서 access token 을 받는다. 도구 호출마다 받고 어디에도 두지 않는다.
   * 통로는 실패를 본문 없이 상태로 답한다. 표식이 틀림(401), 연결 없음(404), 다시 연결 필요(409)는 다시 연결할 일이고,
   * 갱신 못 함(503)과 그 밖의 실패는 잠시 뒤 다시 할 일이다.
   */
  async passageToken(url: string) {
    let result: GmailResponse;
    try {
      result = await this.request(
        url,
        { method: "GET", headers: { accept: "application/json" } },
        true,
      );
    } catch (error) {
      const status =
        error instanceof GmailError ? error.diagnostic?.status : undefined;
      if (status === "401" || status === "404" || status === "409")
        throw new GmailError("GMAIL_UNAUTHORIZED", undefined, {
          stage: "token",
          status,
          reason: "passage",
        });
      throw error;
    }
    if (typeof result.access_token !== "string" || !result.access_token)
      throw new GmailError("GMAIL_UNAVAILABLE", undefined, {
        stage: "token",
        reason: "no_access_token",
      });
    return result.access_token;
  }
  async api(
    path: string,
    method = "GET",
    query?: URLSearchParams,
    body?: unknown,
    accessToken?: string,
  ) {
    const token = accessToken ?? (await this.token());
    const url = `${this.apiBase}${path}${query ? `?${query}` : ""}`;
    return this.request(
      url,
      {
        method,
        headers: {
          authorization: `Bearer ${token}`,
          accept: "application/json",
          ...(body === undefined ? {} : { "content-type": "application/json" }),
        },
        body: body === undefined ? undefined : JSON.stringify(body),
      },
      false,
      unansweredCode(method, path),
    );
  }
  /** 조립한 메일 원문을 올리기 주소로 한 번 보낸다. 보낸 뒤의 실패는 갔는지 모르는 것이라 다시 보내지 않는다. */
  async sendRaw(source: string, accessToken: string, timeoutMs: number) {
    return this.request(
      `${this.uploadBase}/messages/send?uploadType=media`,
      {
        method: "POST",
        headers: {
          authorization: `Bearer ${accessToken}`,
          accept: "application/json",
          "content-type": "message/rfc822",
        },
        body: source,
      },
      false,
      "GMAIL_SEND_UNKNOWN",
      timeoutMs,
    );
  }
  async labelList(accessToken?: string) {
    const result = await this.api(
      "/labels",
      "GET",
      undefined,
      undefined,
      accessToken,
    );
    return (result.labels ?? []).filter(
      (label): label is Label =>
        typeof label?.id === "string" && typeof label?.name === "string",
    );
  }
  async resolve(tokenLabels: Label[], names: string[]) {
    const byName = new Map(tokenLabels.map((label) => [label.name, label.id]));
    const byId = new Map(tokenLabels.map((label) => [label.id, label.id]));
    const system = new Map<string, string>();
    for (const label of tokenLabels)
      if (String(label.type).toLowerCase() === "system") {
        system.set(String(label.id).toUpperCase(), label.id);
        system.set(String(label.name).toUpperCase(), label.id);
      }
    return names.map((name) => {
      const value =
        byName.get(name) ??
        byId.get(name) ??
        system.get(name.toUpperCase()) ??
        undefined;
      if (!value) throw new GmailError("GMAIL_INVALID_INPUT");
      return value;
    });
  }
}
