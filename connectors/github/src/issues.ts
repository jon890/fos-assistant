import {
  COMMENT_BODY_MAX_CHARS,
  LABEL_CHECK_PAGES,
  PAGE_SIZE,
  RECENT_COMMENTS,
} from "./constants.ts";
import { GithubError } from "./errors.ts";
import type { GithubCall, GithubData } from "./github-client.ts";
import { link, short, truncate, wholeNumber } from "./inputs.ts";

/** GitHub 이슈의 라벨 이름이다. 라벨은 글이나 `{name}` 객체로 온다. */
export const labelNames = (issue: GithubData | undefined): string[] =>
  (Array.isArray(issue?.labels) ? issue.labels : [])
    .map((label) => (typeof label === "string" ? label : label?.name))
    .filter((name: unknown): name is string => typeof name === "string")
    .map((name: string) => short(name));

export const isPullRequest = (issue: GithubData | undefined) =>
  issue?.pull_request !== undefined && issue?.pull_request !== null;

/** 목록과 검색 결과에 담는 이슈 하나다. 본문은 담지 않는다. */
export const issueSummary = (issue: GithubData | undefined) => ({
  number: issue?.number,
  title: short(issue?.title),
  state: short(issue?.state, 20),
  labels: labelNames(issue),
  author: short(issue?.user?.login, 100),
  created_at: short(issue?.created_at, 40),
  updated_at: short(issue?.updated_at, 40),
  comments: wholeNumber(issue?.comments, 0),
  url: link(issue?.html_url),
});

export const commentView = (comment: GithubData | undefined) => {
  const body = truncate(comment?.body, COMMENT_BODY_MAX_CHARS);
  return {
    author: short(comment?.user?.login, 100),
    created_at: short(comment?.created_at, 40),
    body: body.text,
    body_truncated: body.truncated,
    url: link(comment?.html_url),
  };
};

export async function login(call: GithubCall) {
  const value = (await call.api("GET", "/user")).data?.login;
  if (typeof value !== "string" || !value)
    throw new GithubError("GITHUB_UNAVAILABLE", {
      stage: "api",
      reason: "no_login",
    });
  return value;
}

export async function readIssue(
  call: GithubCall,
  repo: string,
  number: number,
) {
  const issue = (
    await call.api("GET", `/repos/${repo}/issues/${number}`, { repo })
  ).data;
  if (!issue || typeof issue !== "object" || Array.isArray(issue))
    throw new GithubError("GITHUB_UNAVAILABLE", {
      stage: "api",
      reason: "not_object",
    });
  return issue;
}

/**
 * 이슈의 최근 댓글이다. GitHub 은 이슈 하나의 댓글을 오래된 것부터 주므로, 전체 댓글 수로 마지막 쪽을 계산해 읽는다.
 * 마지막 쪽이 덜 찼으면 그 앞쪽을 하나 더 읽어 끝에서 30개를 채운다.
 */
export async function recentComments(
  call: GithubCall,
  repo: string,
  number: number,
  total: number,
): Promise<GithubData[]> {
  if (total <= 0) return [];
  const path = `/repos/${repo}/issues/${number}/comments`;
  const last = Math.ceil(total / RECENT_COMMENTS);
  const read = async (page: number): Promise<GithubData[]> => {
    const data = (
      await call.api("GET", path, {
        repo,
        query: { per_page: RECENT_COMMENTS, page },
      })
    ).data;
    return Array.isArray(data) ? data : [];
  };
  const tail = await read(last);
  if (tail.length >= RECENT_COMMENTS || last === 1) return tail;
  return [...(await read(last - 1)), ...tail].slice(-RECENT_COMMENTS);
}

/** 저장소 라벨의 한 쪽이다. */
export async function labelPage(call: GithubCall, repo: string, page: number) {
  const response = await call.api("GET", `/repos/${repo}/labels`, {
    repo,
    query: { per_page: PAGE_SIZE, page },
  });
  const labels: GithubData[] = Array.isArray(response.data)
    ? response.data
    : [];
  return {
    labels: labels.filter(
      (label): label is GithubData & { name: string } =>
        typeof label?.name === "string",
    ),
    hasNext: response.hasNext,
  };
}

/**
 * 받은 라벨 이름을 저장소 라벨과 대소문자 구분 없이 대조해 저장소의 표기로 돌려준다.
 * 없는 이름이 하나라도 있으면 `GITHUB_UNKNOWN_LABEL` 이다. GitHub 이 없는 라벨을 버리거나 새로 만드는 동작에 기대지 않는다.
 */
export async function resolveLabels(
  call: GithubCall,
  repo: string,
  names: string[],
) {
  if (!names.length) return [];
  const known = new Map<string, string>();
  for (let page = 1; page <= LABEL_CHECK_PAGES; page += 1) {
    const { labels, hasNext } = await labelPage(call, repo, page);
    for (const label of labels) known.set(label.name.toLowerCase(), label.name);
    if (!hasNext || names.every((name) => known.has(name.toLowerCase()))) break;
  }
  return names.map((name) => {
    const found = known.get(name.toLowerCase());
    if (!found) throw new GithubError("GITHUB_UNKNOWN_LABEL");
    return found;
  });
}
