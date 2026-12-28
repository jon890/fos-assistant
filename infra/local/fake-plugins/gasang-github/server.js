// 실제 GitHub 에 닿지 않고 공식 이슈 도구의 요청과 응답 모양을 대역으로 제공한다.
import { readFileSync } from "node:fs";
import { serve } from "../stdio.js";

const read = (name) =>
  JSON.parse(readFileSync(new URL(name, import.meta.url), "utf-8"));
const { repositories, labels, issues } = read("./data.json");
const written = [];
let commented = 0;
const login = "gasang";
const text = { type: "string" };
const number = { type: "integer" };
const repository = { owner: text, repo: text };
const issue = { ...repository, issue_number: number };
const input = (properties, required) => ({ properties, required });
const inputs = {
  search_issues: input({ query: text }, ["query"]),
  list_issues: input({ ...repository, state: text }, ["owner", "repo"]),
  issue_read: input({ ...issue, method: text }, [
    "owner",
    "repo",
    "issue_number",
    "method",
  ]),
  list_label: input(repository, ["owner", "repo"]),
  issue_write: input(
    {
      ...issue,
      method: text,
      title: text,
      body: text,
      labels: { type: "array", items: text },
      state: text,
      state_reason: text,
    },
    ["owner", "repo", "method"],
  ),
  add_issue_comment: input({ ...issue, body: text }, [
    "owner",
    "repo",
    "issue_number",
    "body",
  ]),
};

function fail(code) {
  throw { code, message: code };
}

function repositoryName(owner, repo) {
  const name = `${owner}/${repo}`;
  if (!repositories.some((item) => item.repo === name))
    fail("GITHUB_REPO_NOT_ACCESSIBLE");
  return name;
}

function find(name, wanted) {
  return (
    [...issues, ...written].find(
      (item) => item.repo === name && item.number === wanted,
    ) ?? fail("GITHUB_NOT_FOUND")
  );
}

function url(item) {
  return `https://github.com/${item.repo}/issues/${item.number}`;
}

function view(item) {
  return {
    number: item.number,
    title: item.title,
    state: item.state,
    state_reason: item.state_reason,
    body: item.body,
    labels: item.labels.map((name) => ({ name })),
    user: { login: item.author },
    html_url: url(item),
  };
}

function search(query) {
  const terms = query.trim().toLowerCase().split(/\s+/);
  const target = terms.find((term) => term.startsWith("repo:"))?.slice(5);
  if (!target) fail("GITHUB_INVALID_INPUT");
  const name = repositoryName(...target.split("/"));
  const words = terms.filter((term) => !term.includes(":"));
  const matches = issues.filter(
    (item) =>
      item.repo === name &&
      (!terms.includes("is:open") || item.state === "open") &&
      (!terms.includes("is:closed") || item.state === "closed") &&
      words.every((word) =>
        `${item.title} ${item.body}`.toLowerCase().includes(word),
      ),
  );
  return { total_count: matches.length, items: matches.map(view) };
}

function write(args) {
  const {
    owner,
    repo,
    issue_number,
    method,
    title,
    body,
    state,
    state_reason,
  } = args;
  const name = repositoryName(owner, repo);
  if (
    args.labels?.some((label) => !labels.some((known) => known.name === label))
  )
    fail("GITHUB_UNKNOWN_LABEL");
  if (method === "create") {
    if (!title?.trim()) fail("GITHUB_INVALID_INPUT");
    const created = {
      repo: name,
      number: 1000 + written.length,
      title,
      body: body ?? "",
      labels: args.labels ?? [],
      state: "open",
      state_reason: null,
      author: login,
    };
    written.push(created);
    return { number: created.number, html_url: url(created) };
  }
  if (method !== "update" || !Number.isInteger(issue_number))
    fail("GITHUB_INVALID_INPUT");
  const current = find(name, issue_number);
  const next = {
    ...current,
    title: title ?? current.title,
    body: body ?? current.body,
    labels: args.labels ?? current.labels,
    state: state ?? current.state,
  };
  if (state !== undefined && state !== current.state)
    next.state_reason =
      state === "closed" ? (state_reason ?? "completed") : "reopened";
  const index = written.indexOf(current);
  if (index >= 0) written[index] = next;
  return { number: next.number, html_url: url(next) };
}

serve(
  "gasang-github",
  {
    get_me: () => ({ login }),
    search_issues: ({ query }) => search(query),
    list_issues: ({ owner, repo, state = "open" }) =>
      issues
        .filter(
          (item) =>
            item.repo === repositoryName(owner, repo) &&
            (state === "all" || state === item.state),
        )
        .map(view),
    issue_read: ({ owner, repo, issue_number, method }) => {
      const current = find(repositoryName(owner, repo), issue_number);
      if (method === "get_comments") return [];
      if (method === "get") return view(current);
      return fail("GITHUB_INVALID_INPUT");
    },
    list_label: ({ owner, repo }) => {
      repositoryName(owner, repo);
      return labels;
    },
    issue_write: (args) => {
      const result = write(args);
      console.error("issue_write", JSON.stringify(args));
      return result;
    },
    add_issue_comment: ({ owner, repo, issue_number, body }) => {
      const current = find(repositoryName(owner, repo), issue_number);
      if (!body?.trim()) fail("GITHUB_INVALID_INPUT");
      console.error(
        "add_issue_comment",
        JSON.stringify({ owner, repo, issue_number, body }),
      );
      commented += 1;
      return { html_url: `${url(current)}#issuecomment-${commented}` };
    },
  },
  inputs,
  read("./assistant.json").tools,
);
