/**
 * PR 을 읽고 댓글 종류의 리뷰와 리뷰 답글을 다는 도구다(design.md 의 "코드 리뷰 도구(PR2)").
 * 리뷰 종류는 서버가 `COMMENT` 로 고정하고, 모델이 읽은 커밋과 지금 PR 의 마지막 커밋이 같을 때만 올린다.
 */
import { z } from "zod";
import {
  CLOCK_SKEW_MS,
  FILES_RESULT_MAX_LENGTH,
  COMMIT_SHA,
  EXTERNAL_NOTICE,
  ISSUE_BODY_MAX_CHARS,
  PAGE_SIZE,
  PATCH_FILE_MAX_CHARS,
  PULL_FILES_PAGE_SIZE,
  REVIEW_CHECK_PAGES,
  REVIEW_COMMENTS_MAX,
  REVIEW_PATH_MAX_CHARS,
  SEARCH_MAX_RESULTS,
  WRITE_BODY_MAX_CHARS,
} from "./constants.ts";
import { GithubError } from "./errors.ts";
import type { GithubCall, GithubData } from "./github-client.ts";
import {
  codePoints,
  link,
  numberArg,
  pageArg,
  repoArg,
  short,
  textArg,
  truncate,
  wholeNumber,
} from "./inputs.ts";
import { login } from "./issues.ts";
import type { RegisterTool } from "../../core/connector/define.ts";

const STATES = new Set(["open", "closed", "all"]);
const SIDES = new Set(["LEFT", "RIGHT"]);
const REVIEWS_PAGE_SIZE = 10;
/** 줄 댓글 한 쪽의 개수다. 본문과 경로, 링크의 상한을 곱해도 결과가 MCP 상한 안이다. */
const REVIEW_COMMENTS_PAGE_SIZE = 10;
// 긴 총평과 이스케이프 문자가 많은 링크를 함께 담아도 한 쪽이 Hermes 의 MCP 상한을 넘지 않게 한다.
const REVIEW_BODY_MEASURED_MAX = 2_500;
const REVIEW_URL_MEASURED_MAX = 600;

const invalid = () => new GithubError("GITHUB_INVALID_INPUT");

const asObject = (data: unknown) => {
  if (!data || typeof data !== "object" || Array.isArray(data))
    throw new GithubError("GITHUB_UNAVAILABLE", {
      stage: "api",
      reason: "not_object",
    });
  return data as GithubData;
};

/** PR 의 마지막 커밋 SHA 다. 소문자로 맞춰 비교한다. GitHub 이 주지 않으면 빈 글이다. */
const headSha = (pull: GithubData) => {
  const sha = pull.head?.sha;
  return typeof sha === "string" && COMMIT_SHA.test(sha)
    ? sha.toLowerCase()
    : "";
};

async function readPull(call: GithubCall, repo: string, number: number) {
  return asObject(
    (await call.api("GET", `/repos/${repo}/pulls/${number}`, { repo })).data,
  );
}

const pullSummary = (pull: GithubData | undefined) => ({
  number: pull?.number,
  title: short(pull?.title),
  state: short(pull?.state, 20),
  draft: pull?.draft === true,
  author: short(pull?.user?.login, 100),
  base: short(pull?.base?.ref, 200),
  head: short(pull?.head?.ref, 200),
  updated_at: short(pull?.updated_at, 40),
  url: link(pull?.html_url),
});

/**
 * Hermes 가 결과의 크기를 재는 길이로 센 글의 값이다. 결과를 JSON 으로 쓴 뒤 Hermes 가 한 번 더 JSON 으로 감싸 재므로
 * 따옴표와 역슬래시, 줄바꿈은 한 글자보다 길게 센다(hermes/docs/contract/sandbox.md 의 "재는 글").
 * UTF-16 길이로 세어 실제보다 작게 세지 않는다.
 */
export const measuredLength = (text: string) =>
  // 두 번 감싸며 붙은 앞뒤 따옴표 여섯 글자를 뺀다.
  JSON.stringify(JSON.stringify(text)).length - 6;

/** 앞에서부터 잘라 잰 길이가 `limit` 안에 드는 가장 긴 글이다. */
export function fitMeasured(points: string[], limit: number) {
  let low = 0;
  let high = points.length;
  while (low < high) {
    const middle = Math.ceil((low + high) / 2);
    if (measuredLength(points.slice(0, middle).join("")) <= limit) low = middle;
    else high = middle - 1;
  }
  return points.slice(0, low).join("");
}

/**
 * 파일 한 쪽의 결과다. `patch` 는 파일 하나에 8,000자까지 담고, 결과 전체(경로와 나머지 칸, JSON 꼴 포함)는 Hermes 가 재는 길이로
 * `FILES_RESULT_MAX_LENGTH` 안에 들게 한다. 경로와 나머지 칸의 길이를 먼저 빼고 남은 예산을 앞 파일부터 `patch` 에 나눈다.
 * 그래야 결과 하나가 Hermes 의 MCP 결과 상한(50,000)을 넘어 파일로 빠지지 않는다.
 * 예산에 닿은 뒤의 파일은 `patch` 를 비우고 잘림 표시만 남긴다. GitHub 이 diff 를 주지 않은 파일(바이너리, 큰 파일)은 `patch` 가 null 이다.
 */
/**
 * 파일 하나의 경로에 쓰는 길이 상한이다(Hermes 가 재는 길이). 한 쪽 30개 파일의 경로와 나머지 칸을 모두 넣어도
 * `FILES_RESULT_MAX_LENGTH` 를 넘지 않게 정한 값이다.
 */
const PATH_MEASURED_MAX = 1_000;

export function filesResult(
  headSha: string,
  files: GithubData[],
  hasMore: boolean,
) {
  const views = files.map((file) => {
    // 경로도 Hermes 가 재는 길이로 상한을 둔다. 그래야 경로가 아무리 길어도 patch 를 뺀 결과가 예산 안에 든다.
    // 잘린 경로는 실제 파일 이름이 아니므로 줄 댓글에 쓰지 않게 path_truncated 로 알린다.
    const name = typeof file?.filename === "string" ? file.filename : "";
    const path = fitMeasured(Array.from(name), PATH_MEASURED_MAX);
    return {
      path,
      path_truncated: path.length < name.length,
      status: short(file?.status, 20),
      additions: wholeNumber(file?.additions, 0),
      deletions: wholeNumber(file?.deletions, 0),
      patch: null as string | null,
      patch_truncated: false,
    };
  });
  const result = {
    head_sha: headSha,
    files: views,
    has_more: hasMore,
    notice: EXTERNAL_NOTICE,
  };
  // patch 를 null 로 둔 결과 전체를 Hermes 처럼 한 번 더 JSON 으로 감싸 잰 길이다(앞뒤 따옴표는 뺀다).
  // null 네 글자는 빈 patch 의 따옴표 두 개를 잰 길이와 같다.
  let budget =
    FILES_RESULT_MAX_LENGTH -
    (JSON.stringify(JSON.stringify(result)).length - 2);
  files.forEach((file, index) => {
    if (typeof file?.patch !== "string") return;
    const points = Array.from(file.patch);
    const patch = fitMeasured(
      points.slice(0, PATCH_FILE_MAX_CHARS),
      Math.max(0, budget),
    );
    budget -= measuredLength(patch);
    views[index]!.patch = patch;
    views[index]!.patch_truncated = Array.from(patch).length < points.length;
  });
  return result;
}

/** 리뷰의 줄 댓글 인자다. 경로와 줄, 쪽, 본문을 검사하고 GitHub 이 받는 모양으로 바꾼다. */
const commentShape = z.object({
  path: z.string().default(""),
  line: z.number().int().default(0),
  side: z.string().default("RIGHT"),
  body: z.string().default(""),
});

function reviewCommentsArg(value: Array<z.output<typeof commentShape>>) {
  if (value.length > REVIEW_COMMENTS_MAX) throw invalid();
  return value.map((item) => {
    // 경로는 Git 의 파일 식별자라 앞뒤 공백도 이름의 일부다. 다듬지 않고 받은 그대로 보낸다.
    const path = item.path;
    if (!path.trim() || codePoints(path) > REVIEW_PATH_MAX_CHARS)
      throw invalid();
    const side = item.side.trim().toUpperCase();
    if (!SIDES.has(side)) throw invalid();
    return {
      path,
      line: numberArg(item.line),
      side,
      body: textArg(item.body, WRITE_BODY_MAX_CHARS),
    };
  });
}

/**
 * 답을 받지 못한 리뷰를 찾는다. 그 PR 의 리뷰에서 이 사용자가 이번 요청 무렵에 같은 커밋에 올린 같은 총평을 찾는다.
 * 리뷰 목록은 오래된 것부터 오므로 쪽을 끝까지(최대 `REVIEW_CHECK_PAGES` 쪽) 읽고 뒤에서부터 본다.
 */
async function findPostedReview(
  call: GithubCall,
  repo: string,
  number: number,
  commitId: string,
  body: string,
  startedAt: number,
) {
  const author = await login(call);
  const reviews: GithubData[] = [];
  for (let page = 1; page <= REVIEW_CHECK_PAGES; page += 1) {
    const response = await call.api(
      "GET",
      `/repos/${repo}/pulls/${number}/reviews`,
      { repo, query: { per_page: PAGE_SIZE, page } },
    );
    if (Array.isArray(response.data)) reviews.push(...response.data);
    if (!response.hasNext) break;
  }
  return reviews
    .reverse()
    .find(
      (review) =>
        review?.user?.login === author &&
        (review?.body ?? "") === body &&
        typeof review?.commit_id === "string" &&
        review.commit_id.toLowerCase() === commitId &&
        Date.parse(review?.submitted_at ?? "") >= startedAt - CLOCK_SKEW_MS,
    );
}

export function registerPullTools(register: RegisterTool<GithubCall>) {
  register(
    "list_github_pull_requests",
    {
      repo: z.string().default(""),
      state: z.string().default("open"),
      max_results: z.number().int().default(10),
      page: z.number().int().default(1),
    },
    async ({ repo, state, max_results, page }, call) => {
      const target = repoArg(repo);
      const wanted = pageArg(page);
      if (
        !STATES.has(state) ||
        max_results < 1 ||
        max_results > SEARCH_MAX_RESULTS
      )
        throw invalid();
      const response = await call.api("GET", `/repos/${target}/pulls`, {
        repo: target,
        query: { state, per_page: max_results, page: wanted },
      });
      return {
        pull_requests: (Array.isArray(response.data) ? response.data : []).map(
          pullSummary,
        ),
        has_more: response.hasNext,
        notice: EXTERNAL_NOTICE,
      };
    },
  );

  register(
    "get_github_pull_request",
    { repo: z.string().default(""), number: z.number().int().default(0) },
    async ({ repo, number }, call) => {
      const target = repoArg(repo);
      const pull = await readPull(call, target, numberArg(number));
      const body = truncate(pull.body, ISSUE_BODY_MAX_CHARS);
      return {
        ...pullSummary(pull),
        body: body.text,
        body_truncated: body.truncated,
        merged: pull.merged === true,
        head_sha: headSha(pull),
        changed_files: wholeNumber(pull.changed_files, 0),
        additions: wholeNumber(pull.additions, 0),
        deletions: wholeNumber(pull.deletions, 0),
        created_at: short(pull.created_at, 40),
        notice: EXTERNAL_NOTICE,
      };
    },
  );

  register(
    "list_github_pull_request_files",
    {
      repo: z.string().default(""),
      number: z.number().int().default(0),
      page: z.number().int().default(1),
    },
    async ({ repo, number, page }, call) => {
      const target = repoArg(repo);
      const pullNumber = numberArg(number);
      const wanted = pageArg(page);
      // PR 을 먼저 읽는다. 둘 사이에 새 커밋이 올라오면 옛 head_sha 를 주게 되고, 그 값으로 올린 리뷰는 대조에서 멈춘다.
      // 순서를 바꾸면 옛 파일에 새 head_sha 를 붙여 주게 되어 리뷰가 다른 코드에 붙을 수 있다.
      const pull = await readPull(call, target, pullNumber);
      const response = await call.api(
        "GET",
        `/repos/${target}/pulls/${pullNumber}/files`,
        {
          repo: target,
          query: { per_page: PULL_FILES_PAGE_SIZE, page: wanted },
        },
      );
      return filesResult(
        headSha(pull),
        Array.isArray(response.data) ? response.data : [],
        response.hasNext,
      );
    },
  );

  register(
    "list_github_pull_request_reviews",
    {
      repo: z.string().default(""),
      number: z.number().int().default(0),
      page: z.number().int().default(1),
    },
    async ({ repo, number, page }, call) => {
      const target = repoArg(repo);
      const pullNumber = numberArg(number);
      const wanted = pageArg(page);
      const response = await call.api(
        "GET",
        `/repos/${target}/pulls/${pullNumber}/reviews`,
        { repo: target, query: { per_page: REVIEWS_PAGE_SIZE, page: wanted } },
      );
      if (!Array.isArray(response.data))
        throw new GithubError("GITHUB_UNAVAILABLE", {
          stage: "api",
          reason: "not_array",
        });
      return {
        reviews: response.data.slice(0, REVIEWS_PAGE_SIZE).map((item) => {
          const review = asObject(item);
          const body = typeof review.body === "string" ? review.body : "";
          const preview = fitMeasured(
            Array.from(body),
            REVIEW_BODY_MEASURED_MAX,
          );
          const url = link(review.html_url);
          return {
            author: short(review.user?.login, 100),
            state: short(review.state, 40),
            commit_id: short(review.commit_id, 40),
            submitted_at: short(review.submitted_at, 40),
            body: preview,
            body_truncated: preview.length < body.length,
            url:
              url && measuredLength(url) <= REVIEW_URL_MEASURED_MAX
                ? url
                : null,
          };
        }),
        has_more: response.hasNext,
        notice: EXTERNAL_NOTICE,
      };
    },
  );

  register(
    "list_github_pull_request_review_comments",
    {
      repo: z.string().default(""),
      number: z.number().int().default(0),
      page: z.number().int().default(1),
    },
    async ({ repo, number, page }, call) => {
      const target = repoArg(repo);
      const response = await call.api(
        "GET",
        `/repos/${target}/pulls/${numberArg(number)}/comments`,
        {
          repo: target,
          query: { per_page: REVIEW_COMMENTS_PAGE_SIZE, page: pageArg(page) },
        },
      );
      if (!Array.isArray(response.data))
        throw new GithubError("GITHUB_UNAVAILABLE", {
          stage: "api",
          reason: "not_array",
        });
      return {
        comments: response.data
          .slice(0, REVIEW_COMMENTS_PAGE_SIZE)
          .map((item) => {
            const comment = asObject(item);
            const body = typeof comment.body === "string" ? comment.body : "";
            const preview = fitMeasured(
              Array.from(body),
              REVIEW_BODY_MEASURED_MAX,
            );
            const url = link(comment.html_url);
            const id = wholeNumber(comment.id, 0);
            return {
              // GitHub 은 스레드의 첫 댓글에만 답글을 받는다. 답글이면 그 첫 댓글의 번호를 준다.
              thread_id: wholeNumber(comment.in_reply_to_id, id),
              is_reply: wholeNumber(comment.in_reply_to_id, 0) > 0,
              author: short(comment.user?.login, 100),
              path: short(comment.path),
              line: wholeNumber(comment.line, 0) || null,
              created_at: short(comment.created_at, 40),
              body: preview,
              body_truncated: preview.length < body.length,
              url:
                url && measuredLength(url) <= REVIEW_URL_MEASURED_MAX
                  ? url
                  : null,
            };
          }),
        has_more: response.hasNext,
        notice: EXTERNAL_NOTICE,
      };
    },
  );

  register(
    "reply_github_pull_request_review_comment",
    {
      repo: z.string().default(""),
      number: z.number().int().default(0),
      thread_id: z.number().int().default(0),
      body: z.string().default(""),
    },
    async ({ repo, number, thread_id, body }, call) => {
      const target = repoArg(repo);
      const pullPath = `/repos/${target}/pulls/${numberArg(number)}`;
      const threadId = numberArg(thread_id);
      const content = textArg(body, WRITE_BODY_MAX_CHARS);
      const startedAt = Date.now();
      let posted: GithubData;
      try {
        posted = asObject(
          (
            await call.api("POST", `${pullPath}/comments/${threadId}/replies`, {
              repo: target,
              body: { body: content },
            })
          ).data,
        );
      } catch (error) {
        if (!(error instanceof GithubError) || !error.outcomeUnknown)
          throw error;
        // 답을 받지 못했다. 다시 보내지 않고 이 사용자가 그 스레드에 방금 단 같은 본문을 찾는다.
        const made = await (async () => {
          const author = await login(call);
          const recent = (
            await call.api("GET", `${pullPath}/comments`, {
              repo: target,
              query: {
                sort: "created",
                direction: "desc",
                per_page: PAGE_SIZE,
              },
            })
          ).data;
          return (Array.isArray(recent) ? (recent as GithubData[]) : []).find(
            (comment) =>
              comment?.in_reply_to_id === threadId &&
              comment?.user?.login === author &&
              comment?.body === content &&
              Date.parse(comment?.created_at ?? "") >=
                startedAt - CLOCK_SKEW_MS,
          );
        })().catch(() => undefined);
        if (!made)
          throw new GithubError("GITHUB_WRITE_UNKNOWN", {
            stage: "review_reply",
            ...error.diagnostic,
          });
        return { url: link(made.html_url), verified: true };
      }
      const replyId = wholeNumber(posted.id, 0);
      if (replyId < 1)
        throw new GithubError("GITHUB_WRITE_UNKNOWN", {
          stage: "review_reply",
          reason: "no_id",
        });
      const verified = await call
        .api("GET", `/repos/${target}/pulls/comments/${replyId}`, {
          repo: target,
        })
        .then(
          (response) => response.data?.id === replyId,
          () => false,
        );
      return { url: link(posted.html_url), verified };
    },
  );

  register(
    "create_github_pull_request_review",
    {
      repo: z.string().default(""),
      number: z.number().int().default(0),
      commit_id: z.string().default(""),
      body: z.string().default(""),
      comments: z.array(commentShape).default([]),
    },
    async ({ repo, number, commit_id, body, comments }, call) => {
      const target = repoArg(repo);
      const pullNumber = numberArg(number);
      const commitId = commit_id.trim().toLowerCase();
      if (!COMMIT_SHA.test(commitId)) throw invalid();
      const content = textArg(body, WRITE_BODY_MAX_CHARS, false);
      const lines = reviewCommentsArg(comments);
      if (!content.trim() && !lines.length) throw invalid();
      // 읽은 커밋에만 단다. 읽은 뒤 새 커밋이 올라왔으면 같은 경로와 줄 번호의 다른 코드에 댓글이 붙으므로 아무것도 올리지 않는다.
      const current = headSha(await readPull(call, target, pullNumber));
      if (current !== commitId)
        throw new GithubError("GITHUB_PULL_REQUEST_CHANGED", {
          stage: "review",
          reason: current ? "head_moved" : "no_head",
        });
      const path = `/repos/${target}/pulls/${pullNumber}/reviews`;
      const startedAt = Date.now();
      let posted: GithubData;
      try {
        posted = asObject(
          (
            await call.api("POST", path, {
              repo: target,
              body: {
                commit_id: commitId,
                // 리뷰 종류는 인자로 받지 않는다. 승인과 변경 요청은 하지 않는다(spec DECISION10).
                event: "COMMENT",
                ...(content.trim() ? { body: content } : {}),
                ...(lines.length ? { comments: lines } : {}),
              },
            })
          ).data,
        );
      } catch (error) {
        if (!(error instanceof GithubError) || !error.outcomeUnknown)
          throw error;
        // 답을 받지 못했다. 다시 보내지 않고 이 사용자가 방금 올린 같은 총평의 리뷰를 찾는다.
        const made = await findPostedReview(
          call,
          target,
          pullNumber,
          commitId,
          content.trim() ? content : "",
          startedAt,
        ).catch(() => undefined);
        if (!made)
          throw new GithubError("GITHUB_WRITE_UNKNOWN", {
            stage: "review",
            ...error.diagnostic,
          });
        return {
          url: link(made.html_url),
          comments_posted: null,
          verified: true,
        };
      }
      const reviewId = wholeNumber(posted.id, 0);
      if (reviewId < 1)
        throw new GithubError("GITHUB_WRITE_UNKNOWN", {
          stage: "review",
          reason: "no_id",
        });
      // 올린 리뷰와 그 줄 댓글을 다시 읽어 확인한다. 읽지 못해도 리뷰는 올라갔으므로 verified 만 거짓으로 둔다.
      const reread = await call
        .api("GET", `${path}/${reviewId}`, { repo: target })
        .then(
          (response) => response.data?.id === reviewId,
          () => false,
        );
      const posted_comments = await call
        .api("GET", `${path}/${reviewId}/comments`, {
          repo: target,
          query: { per_page: PAGE_SIZE },
        })
        .then(
          (response) =>
            Array.isArray(response.data) ? response.data.length : null,
          () => null,
        );
      return {
        url: link(posted.html_url),
        comments_posted: posted_comments,
        verified: reread && posted_comments === lines.length,
      };
    },
  );
}
