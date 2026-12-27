import { z } from "zod";
import {
  EXTERNAL_NOTICE,
  ISSUE_BODY_MAX_CHARS,
  PAGE_SIZE,
  RECENT_COMMENTS,
  SEARCH_MAX_RESULTS,
} from "./constants.ts";
import { GithubError } from "./errors.ts";
import type { GithubCall, GithubData } from "./github-client.ts";
import {
  codePoints,
  labelsArg,
  link,
  numberArg,
  pageArg,
  repoArg,
  short,
  truncate,
  wholeNumber,
} from "./inputs.ts";
import {
  commentView,
  isPullRequest,
  issueSummary,
  labelNames,
  labelPage,
  login,
  readIssue,
  recentComments,
} from "./issues.ts";
import type { RegisterTool } from "../../core/connector/define.ts";

const QUERY_MAX_CHARS = 200;
const STATES = new Set(["open", "closed", "all"]);

const repositoryView = (item: GithubData) => ({
  repo: short(item?.full_name, 150),
  private: item?.private === true,
  description: short(item?.description),
});

/**
 * 단추 연결이 닿는 저장소의 한 쪽이다. 설치마다 저장소 목록이 따로라, 설치 순서대로 GitHub 의 쪽을 이어 붙여 센다.
 * 한 쪽은 설치 하나의 GitHub 한 쪽이라 100개보다 적을 수 있다.
 */
async function installedRepositories(call: GithubCall, page: number) {
  let skip = page - 1;
  let found: GithubData[] | undefined;
  let hasMore = false;
  for (const installation of await call.installations()) {
    const first = await call.installationRepositories(installation.id, 1);
    const pages = Math.ceil(first.total / PAGE_SIZE);
    if (found) {
      if (pages > 0) {
        hasMore = true;
        break;
      }
      continue;
    }
    if (skip >= pages) {
      skip -= pages;
      continue;
    }
    found =
      skip === 0
        ? first.repositories
        : (await call.installationRepositories(installation.id, skip + 1))
            .repositories;
    if (skip + 1 < pages) {
      hasMore = true;
      break;
    }
  }
  return { repositories: found ?? [], hasMore };
}

export function registerReadTools(register: RegisterTool<GithubCall>) {
  register("check_github_connection", {}, async (_input, call) => ({
    login: short(await login(call), 100),
    auth: call.auth,
  }));

  register(
    "list_github_repositories",
    { page: z.number().int().default(1) },
    async ({ page }, call) => {
      const wanted = pageArg(page);
      if (call.auth === "oauth") {
        const { repositories, hasMore } = await installedRepositories(
          call,
          wanted,
        );
        return {
          auth: "oauth",
          repositories: repositories.map(repositoryView),
          has_more: hasMore,
          notice: EXTERNAL_NOTICE,
        };
      }
      // 직접 입력한 token 은 App 설치를 읽지 못한다. 그 계정이 닿는 저장소를 읽고, token 이 고른 저장소보다 넓을 수 있음을 scope 로 알린다.
      const response = await call.api("GET", "/user/repos", {
        query: { per_page: PAGE_SIZE, page: wanted, sort: "full_name" },
      });
      return {
        auth: "token",
        scope: "account",
        repositories: (Array.isArray(response.data) ? response.data : []).map(
          repositoryView,
        ),
        has_more: response.hasNext,
        notice: EXTERNAL_NOTICE,
      };
    },
  );

  register(
    "search_github_issues",
    {
      repo: z.string().default(""),
      query: z.string().default(""),
      state: z.string().default("open"),
      labels: z.array(z.string()).default([]),
      max_results: z.number().int().default(10),
      page: z.number().int().default(1),
    },
    async ({ repo, query, state, labels, max_results, page }, call) => {
      const target = repoArg(repo);
      const names = labelsArg(labels);
      const wanted = pageArg(page);
      const text = String(query).trim();
      if (
        !STATES.has(state) ||
        max_results < 1 ||
        max_results > SEARCH_MAX_RESULTS ||
        codePoints(text) > QUERY_MAX_CHARS
      )
        throw new GithubError("GITHUB_INVALID_INPUT");
      if (text) {
        // GitHub 검색은 앞 1,000건까지만 준다.
        if (wanted * max_results > 1000)
          throw new GithubError("GITHUB_INVALID_INPUT");
        const q = [
          text,
          `repo:${target}`,
          "is:issue",
          ...(state === "all" ? [] : [`is:${state}`]),
          ...names.map((name) => `label:"${name.replaceAll('"', " ")}"`),
        ].join(" ");
        const data = (
          await call.api("GET", "/search/issues", {
            repo: target,
            unprocessableMeansRepo: true,
            query: { q, per_page: max_results, page: wanted },
          })
        ).data;
        const items: GithubData[] = Array.isArray(data?.items)
          ? data.items
          : [];
        const total = wholeNumber(data?.total_count, items.length);
        return {
          issues: items
            .filter((item) => !isPullRequest(item))
            .map(issueSummary),
          has_more: Math.min(total, 1000) > wanted * max_results,
          notice: EXTERNAL_NOTICE,
        };
      }
      const response = await call.api("GET", `/repos/${target}/issues`, {
        repo: target,
        query: {
          state,
          per_page: max_results,
          page: wanted,
          ...(names.length ? { labels: names.join(",") } : {}),
        },
      });
      const items: GithubData[] = Array.isArray(response.data)
        ? response.data
        : [];
      return {
        // 저장소 이슈 목록에는 PR 이 섞여 온다. 빼고 남은 수가 max_results 보다 적을 수 있다.
        issues: items.filter((item) => !isPullRequest(item)).map(issueSummary),
        has_more: response.hasNext,
        notice: EXTERNAL_NOTICE,
      };
    },
  );

  register(
    "get_github_issue",
    { repo: z.string().default(""), number: z.number().int().default(0) },
    async ({ repo, number }, call) => {
      const target = repoArg(repo);
      const wanted = numberArg(number);
      const issue = await readIssue(call, target, wanted);
      const total = wholeNumber(issue.comments, 0);
      const comments = await recentComments(call, target, wanted, total);
      const body = truncate(issue.body, ISSUE_BODY_MAX_CHARS);
      return {
        number: issue.number,
        title: short(issue.title),
        state: short(issue.state, 20),
        is_pull_request: isPullRequest(issue),
        body: body.text,
        body_truncated: body.truncated,
        labels: labelNames(issue),
        author: short(issue.user?.login, 100),
        created_at: short(issue.created_at, 40),
        updated_at: short(issue.updated_at, 40),
        url: link(issue.html_url),
        comments_total: total,
        comments_truncated: total > RECENT_COMMENTS,
        comments: comments.map(commentView),
        notice: EXTERNAL_NOTICE,
      };
    },
  );

  register(
    "list_github_labels",
    { repo: z.string().default("") },
    async ({ repo }, call) => {
      const { labels, hasNext } = await labelPage(call, repoArg(repo), 1);
      return {
        labels: labels.map((label) => ({
          name: short(label.name),
          description: short(label.description),
        })),
        truncated: hasNext,
        notice: EXTERNAL_NOTICE,
      };
    },
  );
}
