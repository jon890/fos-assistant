import { fetchWithRetry, readFailure } from "../../core/runtime/retry.ts";
import {
  TOKEN_URL,
  API_BASE,
  UPLOAD_BASE,
  RESPONSE_MAX_BYTES,
} from "./constants.ts";
import { errorClass } from "../../core/runtime/mcp-errors.ts";
import { GmailError } from "./errors.ts";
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
 * Gmail 이 403 으로 답하는 호출 한도 초과의 까닭이다. 권한 문제가 아니라 뒤에 다시 하면 되는 일이다.
 * https://developers.google.com/workspace/gmail/api/guides/handle-errors
 */
const LIMIT_REASONS = new Set<unknown>([
  "userRateLimitExceeded",
  "rateLimitExceeded",
  "dailyLimitExceeded",
]);

function limitExceeded(data: GmailResponse | undefined) {
  const error = data?.error as { errors?: unknown } | null | undefined;
  return (
    Array.isArray(error?.errors) &&
    error.errors.some((item) => LIMIT_REASONS.has(item?.reason))
  );
}

/** 요청을 보낸 뒤 답을 받지 못했을 때의 코드다. 쓰기는 이미 됐을 수 있어 실패라고 하지 않는다. */
function unansweredCode(method: string, path: string) {
  if (method === "GET") return "GMAIL_UNAVAILABLE";
  return path === "/messages/send"
    ? "GMAIL_SEND_UNKNOWN"
    : "GMAIL_WRITE_UNKNOWN";
}

export class Gmail {
  readonly env: Env;
  readonly tokenUrl: string;
  readonly apiBase: string;
  readonly uploadBase: string;
  readonly timeoutMs: number;
  constructor(options: GmailOptions) {
    clearProxyEnvironment();
    this.env = options.env ?? process.env;
    this.tokenUrl = options.tokenUrl ?? TOKEN_URL;
    this.apiBase = options.apiBase ?? API_BASE;
    this.uploadBase = options.uploadBase ?? UPLOAD_BASE;
    this.timeoutMs = options.timeoutMs ?? 15_000;
  }
  /**
   * 요청 하나를 보내고 JSON 객체를 돌려준다. 실패는 선언된 코드로 바꾸고, 까닭은 모델에게 보내지 않는 진단 칸에 둔다.
   * 진단 칸은 단계(`token`, `api`), HTTP 상태 숫자, 예외 종류, 까닭 낱말뿐이다. 응답 본문과 주소는 넣지 않는다.
   */
  async request(
    url: string,
    init: RequestInit,
    tokenEndpoint = false,
    unavailable = "GMAIL_UNAVAILABLE",
    timeoutMs = this.timeoutMs,
  ): Promise<GmailResponse> {
    const stage = tokenEndpoint ? "token" : "api";
    let response: Response;
    clearProxyEnvironment();
    try {
      response = await fetchWithRetry(url, {
        ...init,
        redirect: "manual",
        timeoutMs,
      });
    } catch (error) {
      throw new GmailError(unavailable, undefined, {
        stage,
        reason: "transport",
        error_class: errorClass(error),
      });
    }
    const status = String(response.status);
    const retry = readFailure(init.method, response);
    if (retry) {
      await response.body?.cancel().catch(() => undefined);
      throw new GmailError(unavailable, retry, { stage, status });
    }
    let raw: Uint8Array;
    try {
      raw = await bounded(response, unavailable);
    } catch (error) {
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
      if (response.status === 403)
        throw limitExceeded(data)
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
