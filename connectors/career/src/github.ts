import { errorClass } from "../../core/runtime/mcp-errors.ts";
import { fetchWithRetry, readFailure } from "../../core/runtime/retry.ts";
import { z } from "zod";
import { CareerError, type CareerErrorCode, type FetchLike } from "./errors.ts";

const apiBase = "https://api.github.com";
const readmePath = "README.md";
const chartPath = "agent-usage.svg";

// GitHub 계정 이름 규칙. 받은 login 이 이 모양이 아니면 응답을 믿지 않는다.
const userSchema = z.object({
  login: z.string().regex(/^[A-Za-z0-9-]{1,39}$/),
});
const repoSchema = z.object({ default_branch: z.string().min(1) });
const refSchema = z.object({ object: z.object({ sha: z.string().min(1) }) });
const commitSchema = z.object({ tree: z.object({ sha: z.string().min(1) }) });
const shaSchema = z.object({ sha: z.string().min(1) });
const contentSchema = z.object({
  content: z.string(),
  encoding: z.literal("base64"),
});

type Step = {
  method: "GET" | "POST" | "PATCH";
  path: string;
  body?: unknown;
  // 브랜치를 옮길 때만 409와 422를 다른 커밋이 먼저 올라온 것으로 보고,
  // 통신 실패와 5xx를 게시 여부를 모르는 것으로 본다.
  movesBranch?: boolean;
  // 파일 조회에서만 404를 파일 없음으로 본다.
  missingIsAbsent?: boolean;
};

/** 한 도구 호출 동안 쓰는 token 과 그 token 의 계정에서 정한 프로필 저장소. */
type Session = { token: string; repo: string; repoPath: string };

function statusCode(status: number, movesBranch: boolean): CareerErrorCode {
  if (status === 401) return "CAREER_GITHUB_UNAUTHORIZED";
  if (status === 409 || status === 422)
    return movesBranch ? "CAREER_GITHUB_CONFLICT" : "CAREER_GITHUB_UNAVAILABLE";
  // 5xx는 GitHub이 branch를 옮긴 뒤 응답만 잃었을 수 있다. 429는 처리하지 않고 거절한 것이다.
  if (status >= 500)
    return movesBranch
      ? "CAREER_GITHUB_PUBLISH_UNKNOWN"
      : "CAREER_GITHUB_UNAVAILABLE";
  if (status === 429) return "CAREER_GITHUB_UNAVAILABLE";
  return "CAREER_GITHUB_FORBIDDEN";
}

function decodeBase64Utf8(content: string): string {
  try {
    const binary = atob(content.replace(/\s/g, ""));
    const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch {
    throw new CareerError("CAREER_INVALID_RESPONSE");
  }
}

function refPath(branch: string): string {
  return `heads/${branch.split("/").map(encodeURIComponent).join("/")}`;
}

/**
 * 연결한 GitHub 계정의 프로필 저장소(`<login>/<login>`) README.md 를 읽고, README.md 와 사용량 차트(agent-usage.svg)를 갱신한다.
 * 저장소는 운영 설정이 아니라 token 의 `GET /user` 로 정하고, 한 도구 호출에서 한 번 읽는다.
 * 저장소가 없거나 권한 밖이면 만들지 않고 CAREER_GITHUB_FORBIDDEN 으로 끝낸다.
 */
export class GithubProfileRepo {
  private readonly token: () => Promise<string>;

  /** 직접 입력한 토큰이나 최신 토큰을 돌려주는 함수를 받는다. 한 작업의 요청들은 같은 토큰을 쓴다. */
  constructor(
    config: { token: string | (() => Promise<string>) },
    private readonly fetchImpl: FetchLike = fetch,
  ) {
    const source = config.token;
    this.token =
      typeof source === "string" ? async () => source.trim() : source;
  }

  async check(): Promise<void> {
    const session = await this.open();
    await this.defaultBranch(session);
  }

  /** 먼저 읽은 브랜치 끝 커밋으로 README를 조회해 검토할 내용과 커밋을 맞춘다. */
  async read(): Promise<{
    repo: string;
    branch: string;
    head: string;
    readme: string | null;
  }> {
    const session = await this.open();
    const branch = await this.defaultBranch(session);
    const head = await this.headOf(session, branch);
    const readme = await this.send(
      session,
      this.contentsStep(readmePath, head),
    );
    return {
      repo: session.repo,
      branch,
      head,
      readme:
        readme === null
          ? null
          : decodeBase64Utf8(this.parse(contentSchema, readme).content),
    };
  }

  /**
   * 검토한 브랜치와 커밋이 그대로일 때만 README를 커밋한다. 브랜치는 강제로 옮기지 않는다.
   * `chart` 가 있으면 사용량 차트도 같은 커밋에 넣어, 배지 숫자와 차트가 따로 바뀐 상태가 보이지 않게 한다.
   */
  async commitProfile(
    readme: string,
    message: string,
    expected: { branch: string; head: string },
    chart?: string,
  ): Promise<{ changed: boolean; commitSha: string; branch: string }> {
    const session = await this.open();
    const branch = await this.defaultBranch(session);
    if (branch !== expected.branch)
      throw new CareerError("CAREER_GITHUB_STALE_REVIEW");
    const head = await this.headOf(session, branch);
    if (head !== expected.head)
      throw new CareerError("CAREER_GITHUB_STALE_REVIEW");
    const ref = refPath(branch);
    const baseTree = this.parse(
      commitSchema,
      await this.send(session, { method: "GET", path: `/git/commits/${head}` }),
    ).tree.sha;
    const readmeBlob = await this.createSha(session, "/git/blobs", {
      content: readme,
      encoding: "utf-8",
    });
    const entries = [
      { path: readmePath, mode: "100644", type: "blob", sha: readmeBlob },
    ];
    if (chart !== undefined) {
      const chartBlob = await this.createSha(session, "/git/blobs", {
        content: chart,
        encoding: "utf-8",
      });
      entries.push({
        path: chartPath,
        mode: "100644",
        type: "blob",
        sha: chartBlob,
      });
    }
    const tree = await this.createSha(session, "/git/trees", {
      base_tree: baseTree,
      tree: entries,
    });
    // 이미 같은 내용이면 빈 커밋을 만들지 않는다.
    if (tree === baseTree) return { changed: false, commitSha: head, branch };
    const commit = await this.createSha(session, "/git/commits", {
      message,
      tree,
      parents: [head],
    });
    await this.moveBranch(session, branch, ref, commit);
    return { changed: true, commitSha: commit, branch };
  }

  /**
   * branch를 시도한 커밋으로 한 번만 옮긴다. 응답을 잃으면 branch를 다시 읽어 그 커밋이면 게시된 것으로 본다.
   * 다시 읽지 못하거나 다른 커밋이면 그 사이 다른 커밋이 올라왔을 수도 있어 미게시로 단정하지 않고 결과 불명으로 끝낸다.
   */
  private async moveBranch(
    session: Session,
    branch: string,
    ref: string,
    commit: string,
  ): Promise<void> {
    try {
      await this.send(session, {
        method: "PATCH",
        path: `/git/refs/${ref}`,
        body: { sha: commit, force: false },
        movesBranch: true,
      });
      return;
    } catch (error) {
      if (
        !(error instanceof CareerError) ||
        error.code !== "CAREER_GITHUB_PUBLISH_UNKNOWN"
      )
        throw error;
    }
    const current = await this.headOf(session, branch).catch(() => null);
    if (current === commit) return;
    throw new CareerError("CAREER_GITHUB_PUBLISH_UNKNOWN", undefined, {
      stage: "github_recheck",
      reason: current === null ? "unreadable" : "other_commit",
    });
  }

  /** token 을 한 번 받고 그 token 의 계정 이름으로 프로필 저장소를 정한다. */
  private async open(): Promise<Session> {
    const token = await this.token();
    const user = await this.request(
      token,
      { method: "GET", path: "/user" },
      undefined,
    );
    const { login } = this.parse(userSchema, user);
    return {
      token,
      repo: `${login}/${login}`,
      repoPath: `/repos/${encodeURIComponent(login)}/${encodeURIComponent(login)}`,
    };
  }

  private async defaultBranch(session: Session): Promise<string> {
    return this.parse(
      repoSchema,
      await this.send(session, { method: "GET", path: "" }),
    ).default_branch;
  }

  private async headOf(session: Session, branch: string): Promise<string> {
    return this.parse(
      refSchema,
      await this.send(session, {
        method: "GET",
        path: `/git/ref/${refPath(branch)}`,
      }),
    ).object.sha;
  }

  private contentsStep(file: string, commitSha: string): Step {
    return {
      method: "GET",
      path: `/contents/${file}?ref=${encodeURIComponent(commitSha)}`,
      missingIsAbsent: true,
    };
  }

  private async createSha(
    session: Session,
    path: string,
    body: unknown,
  ): Promise<string> {
    return this.parse(
      shaSchema,
      await this.send(session, { method: "POST", path, body }),
    ).sha;
  }

  private parse<T>(schema: z.ZodType<T>, value: unknown): T {
    const parsed = schema.safeParse(value);
    if (!parsed.success)
      throw new CareerError("CAREER_INVALID_RESPONSE", undefined, {
        stage: "github",
        reason: "schema",
      });
    return parsed.data;
  }

  /** 프로필 저장소 아래 경로로 요청한다. 권한 밖이면 오류에 저장소 이름을 붙여 모델이 안내하게 한다. */
  private send(session: Session, step: Step): Promise<unknown> {
    return this.request(
      session.token,
      { ...step, path: `${session.repoPath}${step.path}` },
      session.repo,
    );
  }

  /** JSON 본문을 돌려준다. 파일 조회가 404이면 null이다. `path` 는 API 주소 뒤 전체 경로다. */
  private async request(
    token: string,
    step: Step,
    repo: string | undefined,
  ): Promise<unknown> {
    const headers: Record<string, string> = {
      Authorization: `Bearer ${token}`,
      Accept: "application/vnd.github+json",
      "X-GitHub-Api-Version": "2022-11-28",
      "User-Agent": "fos-career-connector",
    };
    if (step.body !== undefined) headers["Content-Type"] = "application/json";
    // 쓰기 요청은 재시도하지 않는다. 토큰이 다른 호스트로 가지 않게 리디렉션을 막는다.
    let response: Response;
    try {
      response = await fetchWithRetry(
        `${apiBase}${step.path}`,
        {
          method: step.method,
          headers,
          redirect: "error",
          timeoutMs: 5_000,
          ...(step.body === undefined
            ? {}
            : { body: JSON.stringify(step.body) }),
        },
        this.fetchImpl,
      );
    } catch (error) {
      throw new CareerError(
        step.movesBranch
          ? "CAREER_GITHUB_PUBLISH_UNKNOWN"
          : "CAREER_GITHUB_UNAVAILABLE",
        undefined,
        {
          stage: "github",
          reason: "transport",
          error_class: errorClass(error),
        },
      );
    }
    if (step.missingIsAbsent && response.status === 404) return null;
    if (!response.ok) {
      const code = statusCode(response.status, step.movesBranch === true);
      // 저장소가 없거나 권한 밖일 때 어느 저장소를 만들거나 권한을 줘야 하는지 사용자에게 알릴 수 있게 한다.
      const details =
        code === "CAREER_GITHUB_FORBIDDEN" && repo !== undefined
          ? { repo }
          : undefined;
      throw new CareerError(
        code,
        details,
        {
          stage: "github",
          status: String(response.status),
        },
        readFailure(step.method, response),
      );
    }
    if (step.method === "PATCH") return undefined;
    try {
      return await response.json();
    } catch (error) {
      throw new CareerError("CAREER_INVALID_RESPONSE", undefined, {
        stage: "github",
        status: String(response.status),
        reason: "malformed_json",
        error_class: errorClass(error),
      });
    }
  }
}
