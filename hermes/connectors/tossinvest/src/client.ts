import {
  bounded,
  bodyCode,
  isTimeout,
  tokenErrorCode,
  apiErrorCode,
  type Exchange,
} from "./transport.ts";
import {
  validAccountSeq,
  API_BASE,
  REQUEST_TIMEOUT_MS,
  TOKEN_MARGIN_MS,
  TOKEN_MIN_TTL_MS,
} from "./constants.ts";
import { errorClass, TossinvestError } from "./errors.ts";
import {
  executeFinancial,
  type FinancialAuthorization,
} from "./financial-transport.ts";
import { clearProxyEnvironment, type Env } from "./runtime.ts";
import {
  operationFor,
  parseApiResponse,
  type Operation,
} from "./api-contract.ts";
import {
  queueRequest,
  observeRateLimit,
  clearRateLimits,
  withDeadline,
  clock,
} from "./rate-limit.ts";

export interface TossinvestOptions {
  apiBase?: string;
  timeoutMs?: number;
  env?: Env;
}
export interface RequestOptions {
  query?: URLSearchParams;
  /** 참이면 `X-Tossinvest-Account` 헤더에 `TOSSINVEST_ACCOUNT_SEQ` 를 싣는다. */
  account?: boolean;
}
/** 토큰 발급 응답을 이 시각(ms)까지만 쓴다. 토큰은 프로세스 메모리에만 둔다. */
interface CachedToken {
  value: string;
  expiresAt: number;
}

const RETRY_CODES = new Set(["token-revoked", "expired-token"]);

type Identity = {
  origin: string;
  clientId: string;
  secret: string;
  users: number;
  clearing: boolean;
  cached: CachedToken | null;
  issuing: Promise<string> | null;
};
// 객체 자체가 불투명 identity다. 비밀값이나 해시를 키, 파일, 로그에 남기지 않는다.
const identities = new Set<Identity>();
function sweep() {
  for (const state of identities) {
    if (
      state.clearing ||
      (state.cached && state.cached.expiresAt <= clock.now())
    )
      state.cached = null;
    if (!state.users && !state.issuing && !state.cached)
      identities.delete(state);
  }
}
export function clearClientState(origin?: string) {
  for (const state of identities) {
    // 병렬 요청 하나가 먼저 실패해도 나머지 요청의 마지막 참조가 끝나면 정리한다.
    if (!origin || state.origin === origin) state.clearing = true;
  }
  sweep();
  clearRateLimits(origin);
}
export function clientStateSize() {
  sweep();
  return identities.size;
}
process.once("exit", () => clearClientState());

/**
 * 응답 하나의 진단 칸. 상태와 본문 파싱 실패의 종류만 담는다. 본문 코드와 원문은 담지 않는다.
 * 400·401·403 처럼 코드만으로 까닭이 충분한 실패에도 같은 칸이 붙어, 어느 단계의 몇 번 상태였는지 남는다.
 */
function diagnosticOf(stage: string, exchange: Exchange, reason?: string) {
  return {
    stage,
    status: String(exchange.status),
    reason: exchange.malformed === undefined ? reason : "malformed",
    error_class: exchange.malformed,
  };
}

export class Tossinvest {
  readonly env: Env;
  readonly apiBase: string;
  readonly timeoutMs: number;

  constructor(options: TossinvestOptions) {
    clearProxyEnvironment();
    this.env = options.env ?? process.env;
    const url = new URL(options.apiBase ?? API_BASE);
    if (
      url.username ||
      url.password ||
      url.search ||
      url.hash ||
      url.pathname !== "/" ||
      (url.origin !== API_BASE &&
        !(
          url.protocol === "http:" &&
          ["127.0.0.1", "[::1]"].includes(url.hostname)
        ))
    )
      throw new TossinvestError("TOSSINVEST_INVALID_INPUT");
    this.apiBase = url.origin;
    this.timeoutMs = options.timeoutMs ?? REQUEST_TIMEOUT_MS;
  }

  private acquire(): Identity {
    sweep();
    const clientId = this.env.TOSSINVEST_CLIENT_ID?.trim();
    const secret = this.env.TOSSINVEST_CLIENT_SECRET?.trim();
    if (!clientId || !secret)
      throw new TossinvestError("TOSSINVEST_UNAUTHORIZED");
    let state = [...identities].find(
      (item) =>
        !item.clearing &&
        item.origin === this.apiBase &&
        item.clientId === clientId &&
        item.secret === secret,
    );
    if (!state) {
      state = {
        origin: this.apiBase,
        clientId,
        secret,
        users: 0,
        clearing: false,
        cached: null,
        issuing: null,
      };
      identities.add(state);
    }
    state.users++;
    return state;
  }
  private release(state: Identity) {
    state.users--;
    sweep();
  }
  private budget(state: Identity) {
    return `${state.origin}\n${state.clientId}`;
  }

  private async exchange(
    operation: Operation,
    path: string,
    init: RequestInit,
    deadline: number,
    state: Identity,
    beforeSend?: () => void,
  ): Promise<Exchange> {
    return queueRequest(
      this.budget(state),
      operation.group,
      deadline,
      async () => {
        clearProxyEnvironment();
        beforeSend?.();
        let response: Response;
        try {
          response = await fetch(`${this.apiBase}${path}`, {
            ...init,
            redirect: "manual",
            signal: AbortSignal.timeout(
              Math.max(1, Math.ceil(deadline - clock.now())),
            ),
          });
        } catch (error) {
          throw new TossinvestError("TOSSINVEST_NETWORK", {
            stage: "transport",
            error_class: errorClass(error),
          });
        }
        observeRateLimit(
          this.budget(state),
          operation.group,
          response.status,
          response.headers,
        );
        let raw: Uint8Array;
        try {
          raw = await bounded(response);
        } catch (error) {
          throw new TossinvestError(
            isTimeout(error) ? "TOSSINVEST_NETWORK" : "TOSSINVEST_UNAVAILABLE",
            {
              stage: "read",
              status: String(response.status),
              error_class: errorClass(error),
            },
          );
        }
        let data: any;
        let malformed: string | undefined;
        try {
          if (raw.length)
            data = parseApiResponse(
              new TextDecoder().decode(raw),
              operation,
              response.status,
            );
        } catch (error) {
          // 실패 응답은 본문이 JSON 이 아니어도 상태로 코드를 정하므로 여기서 던지지 않는다. 종류는 진단에 남긴다.
          data = undefined;
          malformed =
            error instanceof TossinvestError
              ? "response_contract"
              : errorClass(error);
        }
        return {
          status: response.status,
          ok: response.ok,
          data,
          empty: !raw.length,
          retryAfterMs: 0,
          ...(malformed === undefined ? {} : { malformed }),
        };
      },
    );
  }

  async token(): Promise<string> {
    const state = this.acquire();
    try {
      return await this.getToken(state, clock.now() + this.timeoutMs);
    } finally {
      this.release(state);
    }
  }
  private async getToken(state: Identity, deadline: number): Promise<string> {
    if (state.cached && state.cached.expiresAt > clock.now())
      return state.cached.value;
    state.cached = null;
    if (!state.issuing)
      state.issuing = this.issue(state, deadline).finally(() => {
        state.issuing = null;
        sweep();
      });
    return withDeadline(state.issuing, deadline);
  }
  private async issue(state: Identity, deadline: number): Promise<string> {
    const result = await this.exchange(
      operationFor("POST", "/oauth2/token"),
      "/oauth2/token",
      {
        method: "POST",
        headers: {
          "content-type": "application/x-www-form-urlencoded",
          accept: "application/json",
        },
        body: new URLSearchParams({
          grant_type: "client_credentials",
          client_id: state.clientId,
          client_secret: state.secret,
        }),
      },
      deadline,
      state,
    );
    if (!result.ok)
      throw new TossinvestError(
        tokenErrorCode(result),
        diagnosticOf("token", result),
      );
    const value = result.data?.access_token;
    const seconds = result.data?.expires_in;
    if (
      typeof value !== "string" ||
      !value ||
      result.data?.token_type !== "Bearer" ||
      !(
        (typeof seconds === "number" && Number.isSafeInteger(seconds)) ||
        typeof seconds === "string"
      )
    )
      throw new TossinvestError(
        "TOSSINVEST_UNAVAILABLE",
        diagnosticOf("token", result, "token_shape"),
      );
    let lifetime: bigint;
    try {
      lifetime = BigInt(seconds) * 1000n;
    } catch {
      throw new TossinvestError("TOSSINVEST_UNAVAILABLE", {
        stage: "token",
        reason: "token_lifetime",
      });
    }
    const now = clock.now();
    if (
      lifetime <= 0n ||
      lifetime > BigInt(Number.MAX_SAFE_INTEGER) - BigInt(Math.ceil(now))
    )
      throw new TossinvestError("TOSSINVEST_UNAVAILABLE", {
        stage: "token",
        reason: "token_lifetime",
      });
    const ms = Number(lifetime);
    const ttl =
      ms > TOKEN_MARGIN_MS
        ? ms - TOKEN_MARGIN_MS
        : Math.min(ms, Math.max(ms / 2, TOKEN_MIN_TTL_MS));
    state.cached = { value, expiresAt: now + ttl };
    return value;
  }
  private accountSeq(): string {
    const seq = this.env.TOSSINVEST_ACCOUNT_SEQ ?? "";
    if (!validAccountSeq(seq))
      throw new TossinvestError("TOSSINVEST_ACCOUNT_NOT_FOUND");
    return seq;
  }

  /** 승인 검증을 제공하지 않는 저수준 내부 transport다. 호출자가 guard와 본문 검증을 맡는다.
   * 단일 전송과 deadline 은 financial-transport 가, 토큰 identity 의 확보와 반납은 이 wrapper 가 맡는다. */
  async financial(
    method: "POST" | "DELETE",
    path: string,
    body: unknown,
    authorization: FinancialAuthorization,
  ): Promise<any> {
    const account = this.accountSeq();
    const state = this.acquire();
    try {
      return await executeFinancial(
        {
          timeoutMs: this.timeoutMs,
          account,
          getToken: (deadline) => this.getToken(state, deadline),
          exchange: (operation, target, init, deadline, beforeSend) =>
            this.exchange(operation, target, init, deadline, state, beforeSend),
        },
        method,
        path,
        body,
        authorization,
      );
    } finally {
      this.release(state);
    }
  }

  /** GET의 429와 토큰 재발급을 각각 한 번만 허용해 전송은 최대 세 번이다. */
  async request(path: string, options: RequestOptions = {}): Promise<any> {
    const operation = operationFor("GET", path);
    const account = options.account ? this.accountSeq() : null;
    const state = this.acquire();
    const deadline = clock.now() + this.timeoutMs;
    try {
      let rateRetried = false;
      let tokenRetried = false;
      let token = await this.getToken(state, deadline);
      for (let sent = 0; sent < 3; sent++) {
        const query = options.query?.toString();
        const headers: Record<string, string> = {
          authorization: `Bearer ${token}`,
          accept: "application/json",
        };
        if (account !== null) headers["x-tossinvest-account"] = account;
        const response = await this.exchange(
          operation,
          `${path}${query ? `?${query}` : ""}`,
          { method: "GET", headers },
          deadline,
          state,
        );
        if (response.status === 429 && !rateRetried) {
          rateRetried = true;
          continue;
        }
        if (
          response.status === 401 &&
          RETRY_CODES.has(bodyCode(response.data)) &&
          !tokenRetried
        ) {
          tokenRetried = true;
          if (state.cached?.value === token) state.cached = null;
          token = await this.getToken(state, deadline);
          continue;
        }
        if (
          response.status === 401 &&
          tokenRetried &&
          bodyCode(response.data) === "token-revoked"
        )
          throw new TossinvestError("TOSSINVEST_UNAVAILABLE", {
            stage: "api",
            status: "401",
            reason: "token_revoked_again",
          });
        if (!response.ok)
          throw new TossinvestError(
            apiErrorCode(response),
            diagnosticOf("api", response),
          );
        if (
          !response.data ||
          typeof response.data !== "object" ||
          Array.isArray(response.data)
        )
          throw new TossinvestError(
            "TOSSINVEST_UNAVAILABLE",
            diagnosticOf("api", response, "not_object"),
          );
        return response.data;
      }
      throw new TossinvestError("TOSSINVEST_UNAVAILABLE", {
        stage: "api",
        reason: "retries_exhausted",
      });
    } finally {
      this.release(state);
    }
  }
}
