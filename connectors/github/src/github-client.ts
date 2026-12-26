import { fetchWithRetry, readFailure } from "../../core/runtime/retry.ts";
import {
  ALLOWED_CALLS,
  API_BASE,
  INSTALLATION_REPO_PAGES,
  INSTALLATIONS_MAX,
  PAGE_SIZE,
  REQUEST_TIMEOUT_MS,
  TOOL_DEADLINE_MS,
} from "./constants.ts";
import { errorClass } from "../../core/runtime/mcp-errors.ts";
import { GithubError } from "./errors.ts";
import { wholeNumber } from "./inputs.ts";
import {
  clearProxyEnvironment,
  type Env,
} from "../../core/runtime/mcp-runtime.ts";
import { bounded, readToken } from "./token.ts";

export interface GithubOptions {
  apiBase?: string;
  env?: Env;
  timeoutMs?: number;
  deadlineMs?: number;
}

/** 연결 방식이다. 토큰 통로 주소가 있으면 단추 연결(`oauth`), 비었으면 직접 입력(`token`)이다. */
export type AuthMode = "oauth" | "token";

/**
 * GitHub 응답에서 이 플러그인이 읽는 칸이다. 응답의 모양을 믿지 않으므로 모든 칸이 없을 수 있고,
 * 값의 종류는 쓰는 자리에서 다시 확인한다.
 */
export interface GithubData {
  id?: number;
  number?: number;
  login?: string;
  title?: string;
  state?: string;
  body?: string;
  name?: string;
  description?: string | null;
  full_name?: string;
  private?: boolean;
  html_url?: string;
  created_at?: string;
  updated_at?: string;
  comments?: number;
  total_count?: number;
  pull_request?: unknown;
  user?: GithubData;
  account?: GithubData;
  labels?: Array<GithubData | string>;
  items?: GithubData[];
  installations?: GithubData[];
  repositories?: GithubData[];
  draft?: boolean;
  merged?: boolean;
  ref?: string;
  sha?: string;
  head?: GithubData;
  base?: GithubData;
  changed_files?: number;
  additions?: number;
  deletions?: number;
  filename?: string;
  status?: string;
  patch?: string;
  commit_id?: string;
  submitted_at?: string;
  state_reason?: string | null;
  in_reply_to_id?: number;
  path?: string;
  line?: number | null;
}

export interface GithubResponse {
  status: number;
  data: GithubData | undefined;
  /** 응답의 Link 머리말이 다음 쪽을 가리키는가. */
  hasNext: boolean;
  rateLimited: boolean;
  retry?: ReturnType<typeof readFailure>;
}

export interface RequestOptions {
  query?: Record<string, string | number>;
  body?: unknown;
  /** 이 호출이 가리키는 저장소(`소유자/이름`)다. 403 과 404 를 닿는 저장소인지로 나누는 데 쓴다. */
  repo?: string;
  /** 참이면 422 도 닿는 저장소인지로 나눈다. GitHub 검색은 닿지 못하는 저장소를 422 로 답한다. */
  unprocessableMeansRepo?: boolean;
}

/** 프로세스 하나가 쓰는 설정이다. 토큰과 시간 상한은 도구 호출마다 새로 만드는 `GithubCall` 이 갖는다. */
export class Github {
  readonly env: Env;
  readonly apiBase: string;
  readonly timeoutMs: number;
  readonly deadlineMs: number;
  constructor(options: GithubOptions = {}) {
    clearProxyEnvironment();
    this.env = options.env ?? process.env;
    this.apiBase = options.apiBase ?? API_BASE;
    this.timeoutMs = options.timeoutMs ?? REQUEST_TIMEOUT_MS;
    this.deadlineMs = options.deadlineMs ?? TOOL_DEADLINE_MS;
  }
  call() {
    return new GithubCall(this);
  }
}

/**
 * 도구 호출 하나가 GitHub 에 보내는 요청들이다. 토큰은 이 호출에서 한 번 받아 메모리에서만 쓰고,
 * 요청마다 남은 전체 시간 안에서 제한 시간을 둔다. 프로세스 안의 다른 호출과 상태를 나누지 않는다.
 */
export class GithubCall {
  private readonly deadline: number;
  private tokenValue?: Promise<string>;
  private readonly reach = new Map<string, Promise<boolean>>();

  constructor(private readonly github: Github) {
    this.deadline = Date.now() + github.deadlineMs;
  }

  get auth(): AuthMode {
    return this.github.env.GITHUB_CONNECTOR_TOKEN_URL?.trim()
      ? "oauth"
      : "token";
  }

  /** 요청 하나의 제한 시간이다. 보내기 전에 전체 시간이 다 됐으면 쓰기도 나가지 않았으므로 결과를 모르는 실패가 아니다. */
  private timeout(stage: string) {
    const remaining = this.deadline - Date.now();
    if (remaining <= 0)
      throw new GithubError("GITHUB_UNAVAILABLE", {
        stage,
        reason: "deadline",
      });
    return Math.min(this.github.timeoutMs, remaining);
  }

  /**
   * 지금 쓸 토큰이다. 이 호출에서 한 번만 읽는다.
   */
  token() {
    this.tokenValue ??= readToken(this.github.env, () => this.timeout("token"));
    return this.tokenValue;
  }

  /**
   * 요청 하나를 보내고 상태와 본문을 돌려준다. 상태를 코드로 바꾸지 않는다. 허용 목록 밖의 메서드와 경로는 보내지 않는다.
   * 쓰기 요청을 보낸 뒤 답을 받지 못했으면 `outcomeUnknown` 을 참으로 둔 오류를 던진다. 쓰기를 스스로 다시 보내지 않는다.
   */
  async send(
    method: string,
    path: string,
    options: RequestOptions = {},
  ): Promise<GithubResponse> {
    if (!ALLOWED_CALLS.some((allowed) => allowed.test(`${method} ${path}`)))
      throw new GithubError("GITHUB_UNAVAILABLE", {
        stage: "api",
        reason: "call_not_allowed",
      });
    const write = method !== "GET";
    const token = await this.token();
    const query = new URLSearchParams(
      Object.entries(options.query ?? {}).map(([key, value]) => [
        key,
        String(value),
      ]),
    ).toString();
    const timeoutMs = this.timeout("api");
    let response: Response;
    clearProxyEnvironment();
    try {
      response = await fetchWithRetry(
        `${this.github.apiBase}${path}${query ? `?${query}` : ""}`,
        {
          method,
          headers: {
            authorization: `Bearer ${token}`,
            accept: "application/vnd.github+json",
            "x-github-api-version": "2022-11-28",
            "user-agent": "fos-assistant-github-plugin",
            ...(options.body === undefined
              ? {}
              : { "content-type": "application/json" }),
          },
          body:
            options.body === undefined
              ? undefined
              : JSON.stringify(options.body),
          redirect: "manual",
          timeoutMs,
        },
      );
    } catch (error) {
      throw new GithubError(
        "GITHUB_UNAVAILABLE",
        { stage: "api", reason: "transport", error_class: errorClass(error) },
        write,
      );
    }
    const status = String(response.status);
    let data: GithubData | undefined = undefined;
    try {
      const raw = await bounded(response);
      if (raw.length) data = JSON.parse(new TextDecoder().decode(raw));
    } catch (error) {
      // 실패 응답의 본문은 쓰지 않으므로 읽지 못해도 상태로 판정한다.
      if (response.ok)
        throw new GithubError(
          "GITHUB_UNAVAILABLE",
          {
            stage: "api",
            status,
            reason:
              error instanceof RangeError ? "too_large" : "malformed_body",
          },
          write,
        );
    }
    return {
      status: response.status,
      retry: readFailure(method, response),
      data,
      hasNext: /rel="next"/.test(response.headers.get("link") ?? ""),
      rateLimited:
        response.status === 429 ||
        (response.status === 403 &&
          (response.headers.get("x-ratelimit-remaining") === "0" ||
            response.headers.has("retry-after"))),
    };
  }

  /** 요청을 보내고 성공한 응답만 돌려준다. 실패는 까닭마다 다른 코드로 바꾼다(design.md 의 "오류"). */
  async api(
    method: string,
    path: string,
    options: RequestOptions = {},
  ): Promise<GithubResponse> {
    const response = await this.send(method, path, options);
    if (response.status >= 200 && response.status < 300) return response;
    throw await this.failure(response, method !== "GET", options);
  }

  private async failure(
    response: GithubResponse,
    write: boolean,
    options: RequestOptions,
  ): Promise<GithubError> {
    const status = response.status;
    const diagnostic = { stage: "api", status: String(status) };
    if (status === 401)
      return new GithubError("GITHUB_UNAUTHORIZED", diagnostic);
    if (response.rateLimited)
      return new GithubError(
        "GITHUB_RATE_LIMITED",
        diagnostic,
        false,
        response.retry,
      );
    // 5xx 로 끝난 쓰기는 GitHub 이 처리했을 수 있다.
    if (status >= 500)
      return new GithubError(
        "GITHUB_UNAVAILABLE",
        diagnostic,
        write,
        response.retry,
      );
    const repoMatters =
      status === 403 ||
      status === 404 ||
      (status === 422 && options.unprocessableMeansRepo === true);
    if (repoMatters && options.repo) {
      // GitHub 은 App 을 설치하지 않은 비공개 저장소를 404 로, 공개 저장소의 쓰기를 403 으로 답할 수 있어 상태 숫자만으로 나누지 않는다.
      if (!(await this.reachable(options.repo))) {
        // App 을 설치하지 않은 공개 저장소는 읽을 수 있다. 그 저장소의 없는 번호를 읽은 것이면 저장소가 아니라 번호가 틀린 것이다.
        const publicRead =
          !write &&
          status === 404 &&
          this.auth === "oauth" &&
          (await this.visible(options.repo));
        if (!publicRead)
          return new GithubError("GITHUB_REPO_NOT_ACCESSIBLE", diagnostic);
      }
    }
    if (status === 403)
      return new GithubError("GITHUB_PERMISSION_MISSING", diagnostic);
    if (status === 404 || status === 410)
      return new GithubError("GITHUB_NOT_FOUND", diagnostic);
    // 리디렉션은 따르지 않는다. 이름이 바뀌었거나 옮겨진 저장소다.
    if (status >= 300 && status < 400)
      return new GithubError(
        options.repo ? "GITHUB_REPO_NOT_ACCESSIBLE" : "GITHUB_UNAVAILABLE",
        diagnostic,
      );
    if (status >= 400)
      return new GithubError("GITHUB_INVALID_INPUT", diagnostic);
    return new GithubError("GITHUB_UNAVAILABLE", diagnostic);
  }

  /**
   * 그 저장소가 이 연결이 닿는 저장소인가. 단추 연결은 App 설치의 저장소 목록에서 찾고, 직접 입력한 token 은 저장소 조회로 본다
   * (design.md 의 "연결 방식마다의 저장소 조회"). 읽지 못하면 `GITHUB_UNAVAILABLE` 이다.
   */
  reachable(repo: string) {
    const key = repo.toLowerCase();
    let found = this.reach.get(key);
    if (!found) {
      found = this.auth === "oauth" ? this.installed(key) : this.visible(repo);
      this.reach.set(key, found);
    }
    return found;
  }

  private accessFailure(response: GithubResponse) {
    const diagnostic = { stage: "access", status: String(response.status) };
    if (response.status === 401)
      return new GithubError("GITHUB_UNAUTHORIZED", diagnostic);
    if (response.rateLimited)
      return new GithubError(
        "GITHUB_RATE_LIMITED",
        diagnostic,
        false,
        response.retry,
      );
    return new GithubError(
      "GITHUB_UNAVAILABLE",
      diagnostic,
      false,
      response.retry,
    );
  }

  private async visible(repo: string) {
    const response = await this.send("GET", `/repos/${repo}`);
    if (response.status === 200) return true;
    if (response.rateLimited || response.status === 401)
      throw this.accessFailure(response);
    // 없는 저장소, 옮겨진 저장소, token 이 볼 수 없는 저장소다.
    if (
      response.status === 404 ||
      response.status === 403 ||
      (response.status >= 300 && response.status < 400)
    )
      return false;
    throw this.accessFailure(response);
  }

  /** 이 사용자가 볼 수 있는 App 설치다. 설치는 소유자 계정마다 하나다. */
  async installations(): Promise<Array<{ id: number; owner: string }>> {
    const response = await this.send("GET", "/user/installations", {
      query: { per_page: PAGE_SIZE },
    });
    if (response.status !== 200) throw this.accessFailure(response);
    const items = Array.isArray(response.data?.installations)
      ? response.data.installations
      : [];
    return items
      .filter(
        (item) =>
          wholeNumber(item?.id, 0) > 0 &&
          typeof item?.account?.login === "string",
      )
      .slice(0, INSTALLATIONS_MAX)
      .map((item) => ({ id: item.id!, owner: item.account!.login! }));
  }

  /** 설치 하나가 고른 저장소의 한 쪽이다. */
  async installationRepositories(id: number, page: number) {
    const response = await this.send(
      "GET",
      `/user/installations/${id}/repositories`,
      { query: { per_page: PAGE_SIZE, page } },
    );
    if (response.status !== 200) throw this.accessFailure(response);
    const repositories: GithubData[] = Array.isArray(
      response.data?.repositories,
    )
      ? response.data.repositories
      : [];
    const total = wholeNumber(response.data?.total_count, repositories.length);
    return { repositories, total, hasNext: response.hasNext };
  }

  private async installed(repo: string) {
    const owner = repo.split("/")[0];
    for (const installation of await this.installations()) {
      if (installation.owner.toLowerCase() !== owner) continue;
      for (let page = 1; page <= INSTALLATION_REPO_PAGES; page += 1) {
        const { repositories, hasNext } = await this.installationRepositories(
          installation.id,
          page,
        );
        if (
          repositories.some(
            (item) =>
              typeof item?.full_name === "string" &&
              item.full_name.toLowerCase() === repo,
          )
        )
          return true;
        if (!hasNext) break;
      }
    }
    return false;
  }
}
