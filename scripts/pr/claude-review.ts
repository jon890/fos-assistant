#!/usr/bin/env node
// PR 의 Claude 리뷰를 준비하고 게시한다. .github/workflows/claude-review.yml 이 부른다.
//
//   node claude-review.ts prepare <폴더>    볼 범위를 정하고 모델이 읽을 파일을 폴더에 쓴다. PR head 를 받은 저장소에서 돈다
//   node claude-review.ts model <실행 기록>  실제로 쓴 모델 id 를 남긴다
//   node claude-review.ts publish           모델이 낸 JSON 을 리뷰 한 건으로 게시한다. 실패하면 체크가 실패한다
//
// 모델은 읽기만 하고 게시는 이 스크립트가 한다. 모델을 부르는 job 에는 쓰기 권한이 없다.
// 의존 설치 없이 돌아 Node 내장 모듈과 gh, git 만 쓴다.
import { execFileSync, spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import {
  appendFileSync,
  mkdirSync,
  readFileSync,
  realpathSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import {
  git,
  readDiff,
  renderDiff,
  reviewRange,
  type Range,
} from "./review-range.ts";
import {
  RESULT_SCHEMA,
  buildReview,
  parseResult,
  readMark,
  type Mark,
  type Thread,
} from "./review-report.ts";

export const DEFAULT_MODEL = "claude-sonnet-5-6";
export const RISK_MODEL = "claude-opus-5-6";
// GITHUB_TOKEN 으로 단 글의 작성자다. REST 와 GraphQL 이 이름을 다르게 준다.
const BOT = "github-actions[bot]";
const BOT_GRAPHQL = "github-actions";
type Author = { login: string; __typename: string } | null;

/** GraphQL 이름에는 [bot] 이 없어 같은 이름의 사용자 계정과 섞이지 않게 종류도 본다. */
function isOurBot(author: Author): boolean {
  return author?.login === BOT_GRAPHQL && author.__typename === "Bot";
}
// 이 스크립트를 받은 저장소다. 리뷰 실행에서는 기본 브랜치를 받은 폴더다.
const TOOLS = join(dirname(fileURLToPath(import.meta.url)), "../..");

/**
 * 리뷰 지시문. 작업 폴더의 파일이 아니라 이 스크립트와 같은 커밋에서 읽는다.
 * 지시문을 옮긴 뒤 옛 workflow 로 다시 돌린 실행은 새 경로를 작업 폴더에 받지 않는다. 그때도 커밋에는 있다.
 */
export function reviewPrompt(tools = TOOLS): string {
  return git(tools, ["show", "HEAD:.github/prompts/claude-review.md"]);
}

type Pull = {
  title: string;
  body: string | null;
  state: string;
  labels: { name: string }[];
  head: { sha: string; repo: { full_name: string } | null };
  base: { sha: string };
};

export function modelFor(labels: string[]): string {
  return labels.some((label) => label.startsWith("위험:"))
    ? RISK_MODEL
    : DEFAULT_MODEL;
}

/** 지난 리뷰를 이어받을지. 위험 라벨이 그 뒤에 붙었으면 앞선 변경도 위험 관점으로 다시 봐야 해서 이어받지 않는다. */
export function continuesFrom(last: Mark | null, model: string): string | null {
  if (!last || (model === RISK_MODEL && last.requested !== model)) return null;
  return last.reviewed;
}

/** 모델을 부르지 않은 까닭. 생성 파일뿐인 PR 을 리뷰한 것처럼 적지 않는다. */
export function skipReason(mode: Range["mode"], changed: number): string {
  const inherits = "모델을 부르지 않고 앞 결과를 이어받는다";
  if (changed === 0) return `새로 볼 변경이 없어 ${inherits}`;
  return mode === "full"
    ? "바뀐 파일이 생성 파일뿐이라 리뷰하지 않았다"
    : `새 변경이 생성 파일뿐이라 ${inherits}`;
}

/** 볼 변경이 있거나, 닫혔지만 고쳐졌는지 아직 확인하지 않은 지적이 있으면 모델을 부른다. */
export function needsModel(files: number, threads: Thread[]): boolean {
  return files > 0 || threads.some(({ resolved }) => resolved);
}

/** 우리 봇이 남긴 가장 최근 기록. 누구나 리뷰를 달 수 있어 작성자를 먼저 본다. */
export function lastMark(
  reviews: { user: { login: string } | null; body: string | null }[],
): Mark | null {
  return reviews
    .filter(({ user }) => user?.login === BOT)
    .map(({ body }) => readMark(body ?? ""))
    .reduce((last, mark) => mark ?? last, null);
}

type ThreadNode = {
  isResolved: boolean;
  path: string;
  line: number | null;
  comments: {
    nodes: {
      databaseId: number;
      url: string;
      body: string;
      author: Author;
      authorAssociation: string;
    }[];
  };
};

// 공개 저장소라 누구나 답글을 단다. 저장소에 쓸 수 있는 사람과 우리 봇의 답글만 모델에 준다.
const TRUSTED = ["OWNER", "MEMBER", "COLLABORATOR"];

/** 우리 봇이 연 스레드 가운데 아직 확인이 끝나지 않은 것. 열린 것은 언제나, 닫힌 것은 한 번 확인할 때까지 본다. */
export function openThreads(nodes: ThreadNode[], settled: number[]): Thread[] {
  return nodes.flatMap(({ isResolved, path, line, comments }) => {
    const [first, ...replies] = comments.nodes;
    if (!first || !isOurBot(first.author)) return [];
    if (isResolved && settled.includes(first.databaseId)) return [];
    return [
      {
        id: first.databaseId,
        url: first.url,
        path,
        line,
        resolved: isResolved,
        body: first.body,
        replies: replies
          .filter(
            ({ author, authorAssociation }) =>
              TRUSTED.includes(authorAssociation) || isOurBot(author),
          )
          .map(({ author, body }) => ({
            author: author?.login ?? "알 수 없음",
            body,
          })),
      },
    ];
  });
}

/** 실행 기록에서 실제로 답한 모델. 결과가 없으면 시작할 때 고른 모델이다. */
export function modelsUsed(text: string): string {
  const messages = [JSON.parse(text)].flat() as {
    type?: string;
    subtype?: string;
    model?: string;
    modelUsage?: Record<string, unknown>;
  }[];
  const used = Object.keys(
    messages.findLast(({ type }) => type === "result")?.modelUsage ?? {},
  );
  if (used.length > 0) return used.join(", ");
  return (
    messages.find(
      ({ type, subtype }) => type === "system" && subtype === "init",
    )?.model ?? "읽지 못함"
  );
}

function gh(args: string[], input?: string): string {
  return execFileSync("gh", args, {
    encoding: "utf8",
    input,
    maxBuffer: 256 * 1024 * 1024,
    stdio: ["pipe", "pipe", "inherit"],
  });
}

function pages<T>(route: string): T[] {
  return (
    JSON.parse(gh(["api", "--paginate", "--slurp", route])) as T[][]
  ).flat();
}

function loadThreads(repo: string, number: string, settled: number[]) {
  const [owner, name] = repo.split("/");
  const query = `query($owner: String!, $name: String!, $number: Int!, $endCursor: String) {
    repository(owner: $owner, name: $name) { pullRequest(number: $number) {
      reviewThreads(first: 50, after: $endCursor) {
        pageInfo { hasNextPage endCursor }
        nodes { isResolved path line comments(first: 50) { nodes { databaseId url body author { login __typename } authorAssociation } } }
      }
    } }
  }`;
  const result = JSON.parse(
    gh([
      "api",
      "graphql",
      "--paginate",
      "--slurp",
      "-f",
      `query=${query}`,
      "-f",
      `owner=${owner}`,
      "-f",
      `name=${name}`,
      "-F",
      `number=${number}`,
    ]),
  ) as {
    data: {
      repository: { pullRequest: { reviewThreads: { nodes: ThreadNode[] } } };
    };
  }[];
  return openThreads(
    result.flatMap(
      ({ data }) => data.repository.pullRequest.reviewThreads.nodes,
    ),
    settled,
  );
}

function prepare(directory: string): void {
  const { repo, number } = target();
  const pull = JSON.parse(gh(["api", `repos/${repo}/pulls/${number}`])) as Pull;
  if (pull.head.repo?.full_name !== repo)
    throw new Error("포크 PR 은 리뷰하지 않는다");
  const labels = pull.labels.map(({ name }) => name);
  const model = modelFor(labels);
  const head = git(".", ["rev-parse", "HEAD"]).trim();
  const last = lastMark(
    pages(`repos/${repo}/pulls/${number}/reviews?per_page=100`),
  );
  const again =
    process.env.REVIEW_FULL === "true" ? null : continuesFrom(last, model);
  // 강제 push 로 브랜치에서 빠진 커밋도 GitHub 가 갖고 있으면 받는다. 없으면 전체를 본다.
  if (again)
    spawnSync("git", ["fetch", "--quiet", "--no-tags", "origin", again]);
  const range = reviewRange(".", pull.base.sha, head, again);
  const changes = readDiff(".", range.from, head);
  const { diff, index, count } = renderDiff(changes);
  const threads = loadThreads(repo, number, last?.settled ?? []);
  const scope =
    range.mode === "full" ? "PR 전체" : `${again!.slice(0, 7)} 뒤의 변경`;

  mkdirSync(directory, { recursive: true });
  const write = (name: string, text: string) =>
    writeFileSync(join(directory, name), text);
  write("diff.txt", diff);
  write("files.txt", index);
  write("previous.json", JSON.stringify(threads, null, 2) + "\n");
  write("pr.md", `# ${pull.title}\n\n${pull.body ?? ""}\n`);

  const needed = needsModel(count, threads);
  const skipped = needed ? "" : skipReason(range.mode, changes.length);
  output({
    needed: String(needed),
    skipped,
    head,
    model,
    scope,
    schema: JSON.stringify(RESULT_SCHEMA),
    prompt: reviewPrompt()
      .replaceAll("{{INPUT}}", directory)
      .replaceAll("{{SCOPE}}", scope)
      .replaceAll(
        "{{RISK_LABELS}}",
        labels.filter((label) => label.startsWith("위험:")).join(", ") ||
          "없음",
      ),
  });
  summary(
    needed
      ? `리뷰 범위: ${scope}, 파일 ${count}개, 확인할 앞 지적 ${threads.length}건. 부를 모델: \`${model}\``
      : `${skipped}.`,
  );
}

function recordModel(file: string | undefined): void {
  let model = "읽지 못함";
  try {
    if (file) model = modelsUsed(readFileSync(file, "utf8"));
  } catch (error) {
    console.error(error);
  }
  output({ used: model });
  summary(`실제로 쓴 모델: \`${model}\``);
}

function publish(): void {
  const { repo, number } = target();
  const env = process.env;
  if (env.REVIEW_JOB !== "success")
    throw new Error(`리뷰 작업이 성공하지 못했다(${env.REVIEW_JOB})`);
  const pull = JSON.parse(gh(["api", `repos/${repo}/pulls/${number}`])) as Pull;
  const head = env.REVIEW_HEAD ?? "";
  if (pull.head.sha !== head)
    throw new Error("리뷰하는 동안 PR 에 새 커밋이 올라왔다");
  if (env.REVIEW_NEEDED === "false") {
    summary(`${env.REVIEW_SKIPPED}.`);
    return;
  }
  git(".", ["fetch", "--quiet", "--no-tags", "origin", head]);
  const last = lastMark(
    pages(`repos/${repo}/pulls/${number}/reviews?per_page=100`),
  );
  const threads = loadThreads(repo, number, last?.settled ?? []);
  const result = parseResult(env.REVIEW_RESULT ?? "", threads);
  const ancestor = git(".", ["merge-base", pull.base.sha, head]).trim();
  const review = buildReview({
    result,
    threads,
    last,
    files: readDiff(".", ancestor, head),
    repo,
    head,
    scope: env.REVIEW_SCOPE ?? "",
    model: env.REVIEW_MODEL ?? "",
    requested: env.REVIEW_REQUESTED ?? "",
  });
  const posted = JSON.parse(
    gh(
      [
        "api",
        `repos/${repo}/pulls/${number}/reviews`,
        "--method",
        "POST",
        "--input",
        "-",
      ],
      JSON.stringify({ commit_id: head, event: "COMMENT", ...review }),
    ),
  ) as { html_url: string };
  summary(`리뷰를 게시했다: ${posted.html_url}`);
  if (!result.complete)
    throw new Error("모델이 볼 범위를 끝까지 보지 못했다. 다시 돌린다");
}

function target(): { repo: string; number: string } {
  const repo = process.env.GITHUB_REPOSITORY ?? "";
  const number = process.env.PR_NUMBER ?? "";
  if (!/^[1-9]\d*$/.test(number))
    throw new Error("PR 번호는 양의 정수여야 한다");
  return { repo, number };
}

function output(values: Record<string, string>): void {
  const file = process.env.GITHUB_OUTPUT;
  for (const [name, value] of Object.entries(values)) {
    const end = randomUUID();
    if (file) appendFileSync(file, `${name}<<${end}\n${value}\n${end}\n`);
  }
}

function summary(text: string): void {
  console.log(text);
  if (process.env.GITHUB_STEP_SUMMARY)
    appendFileSync(process.env.GITHUB_STEP_SUMMARY, text + "\n\n");
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
) {
  const [command, argument] = process.argv.slice(2);
  try {
    if (command === "prepare" && argument) prepare(argument);
    else if (command === "model") recordModel(argument);
    else if (command === "publish") publish();
    else
      throw new Error(
        "사용법: claude-review.ts prepare <폴더> | model <실행 기록> | publish",
      );
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    console.log(`::error title=Claude 리뷰::${message.replaceAll("\n", " ")}`);
    summary(`실패: ${message}`);
    process.exitCode = 1;
  }
}
