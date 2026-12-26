// 도구 호출 하나가 서비스에 보내는 HTTP 요청이다. 허용 목록, 토큰 한 번 읽기, 시간 상한, 읽기 재시도, 응답 크기 상한, 결과 모름을 맡는다.
// 상태 숫자를 오류 코드로 바꾸는 일은 서비스마다 뜻이 달라 플러그인이 한다.
import { errorClass, type Diagnostic } from "../runtime/mcp-errors.ts";
import { clearProxyEnvironment } from "../runtime/mcp-runtime.ts";
import {
  fetchWithRetry,
  readFailure,
  type ReadFailure,
} from "../runtime/retry.ts";
import type { ConnectorError } from "./errors.ts";

/** 요청의 단계다. 진단 줄에 남고, `api` 단계의 쓰기만 결과를 모를 수 있다. */
type Stage = "token" | "api";

export type ServiceResponse = {
  ok: boolean;
  status: number;
  headers: Headers;
  /** JSON 본문이다. 본문이 비었거나, 실패 응답의 본문을 읽지 못했으면 없다. 모양은 쓰는 쪽이 확인한다. */
  data: unknown;
  /** 다시 읽어도 실패한 조회면 있다. */
  retry: ReadFailure;
  /** 보낸 쓰기가 5xx 로 끝나 서비스가 처리했는지 모르면 참이다. */
  outcomeUnknown: boolean;
};

export type ServiceCallOptions = {
  /** 요청을 끝내지 못했을 때 던질 플러그인의 오류다. 받은 `diagnostic` 과 `extra` 를 그대로 담는다. */
  unavailable: (
    diagnostic: Diagnostic,
    extra: { outcomeUnknown: boolean },
  ) => ConnectorError;
  apiBase: string;
  /** 보내도 되는 `메서드 경로` 의 전부다. 막을 것이 아니라 허용할 것을 적는다. */
  allowedCalls: readonly RegExp[];
  /** API 요청마다 붙일 머리말이다. Authorization 은 공통 구현이 붙인다. */
  headers: Record<string, string>;
  /** 요청 하나, 도구 호출 전체, 응답 본문의 상한이다. */
  timeoutMs: number;
  deadlineMs: number;
  responseMaxBytes: number;
  /** 지금 쓸 토큰을 읽는다. 호출마다 한 번만 부르고 메모리에만 둔다. */
  readToken: () => Promise<string>;
};

/** 응답 본문을 상한까지만 읽는다. 넘으면 `RangeError` 다. */
export async function readBounded(
  response: Response,
  maxBytes: number,
): Promise<Uint8Array> {
  const length = Number(response.headers.get("content-length") ?? 0);
  if (Number.isFinite(length) && length > maxBytes)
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
      if (total > maxBytes) throw new RangeError("too_large");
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

/** 도구 호출 하나의 요청들을 만든다. 전체 시간 상한은 이 함수를 부른 때부터 잰다. */
export function createServiceCall(options: ServiceCallOptions) {
  const deadline = performance.now() + options.deadlineMs;
  let tokenValue: Promise<string> | undefined;

  const unavailable = (diagnostic: Diagnostic, outcomeUnknown = false) =>
    options.unavailable(diagnostic, { outcomeUnknown });

  /** 요청 하나에 줄 제한 시간이다. 전체 시간이 다 됐으면 보내지 않고 던지므로 쓰기도 나가지 않은 것이 분명하다. */
  function timeout(stage: Stage) {
    const remaining = Math.floor(deadline - performance.now());
    if (remaining <= 0) throw unavailable({ stage, reason: "deadline" });
    return Math.min(options.timeoutMs, remaining);
  }

  /** 지금 쓸 토큰이다. 이 호출에서 한 번만 읽는다. */
  function token() {
    tokenValue ??= options.readToken();
    return tokenValue;
  }

  /**
   * 요청 하나를 보내고 상태와 본문을 돌려준다. 일시 실패한 조회만 한 번 더 보내고 쓰기는 다시 보내지 않는다.
   * 쓰기를 보낸 뒤 답을 받지 못했거나 읽지 못했으면 `outcomeUnknown` 이 참인 오류를 던진다.
   */
  async function fetchJson(
    stage: Stage,
    url: string,
    init: Omit<RequestInit, "signal" | "redirect"> & { method: string },
  ): Promise<ServiceResponse> {
    const timeoutMs = timeout(stage);
    const write = stage === "api" && init.method !== "GET";
    let response: Response;
    clearProxyEnvironment();
    try {
      response = await fetchWithRetry(url, {
        ...init,
        redirect: "manual",
        timeoutMs,
      });
    } catch (error) {
      throw unavailable(
        { stage, reason: "transport", error_class: errorClass(error) },
        write,
      );
    }
    let data: unknown;
    try {
      const raw = await readBounded(response, options.responseMaxBytes);
      if (raw.length) data = JSON.parse(new TextDecoder().decode(raw));
    } catch (error) {
      // 실패 응답의 본문은 읽지 못해도 상태로 판정한다.
      if (response.ok)
        throw unavailable(
          {
            stage,
            status: String(response.status),
            reason:
              error instanceof RangeError ? "too_large" : "malformed_body",
          },
          write,
        );
    }
    return {
      ok: response.ok,
      status: response.status,
      headers: response.headers,
      data,
      retry: readFailure(init.method, response),
      outcomeUnknown: write && response.status >= 500,
    };
  }

  /** 허용 목록 안의 API 요청 하나를 보낸다. 목록 밖의 메서드와 경로는 보내지 않는다. */
  async function api(
    method: string,
    path: string,
    request: {
      query?: Record<string, string | number>;
      headers?: Record<string, string>;
      body?: unknown;
    } = {},
  ) {
    if (
      !options.allowedCalls.some((allowed) => allowed.test(`${method} ${path}`))
    )
      throw unavailable({ stage: "api", reason: "call_not_allowed" });
    const authorization = `Bearer ${await token()}`;
    const query = new URLSearchParams(
      Object.entries(request.query ?? {}).map(([key, value]) => [
        key,
        String(value),
      ]),
    ).toString();
    const json = request.body !== undefined;
    return fetchJson(
      "api",
      `${options.apiBase}${path}${query ? `?${query}` : ""}`,
      {
        method,
        headers: {
          ...options.headers,
          ...request.headers,
          ...(json ? { "content-type": "application/json" } : {}),
          authorization,
        },
        body: json ? JSON.stringify(request.body) : undefined,
      },
    );
  }

  // `timeout` 과 `fetchJson` 은 `readToken` 이 토큰을 받을 때 쓴다. 허용 목록을 거치지 않으므로 도구에는 `api` 만 넘긴다.
  return { timeout, fetchJson, api };
}

export type ServiceCall = ReturnType<typeof createServiceCall>;
