#!/usr/bin/env node
// PR 의 Claude 리뷰를 준비하고 게시한다. .github/workflows/claude-review.yml 이 부른다.
//
//   node claude-review.ts prepare <폴더>    볼 범위를 정하고 모델이 읽을 파일을 폴더에 쓴다. PR head 를 받은 저장소에서 돈다
//   node claude-review.ts record <폴더>     부분 하나의 모델 출력과 실제로 쓴 모델 id 를 폴더에 쓴다
//   node claude-review.ts publish <폴더>    부분마다 낸 JSON 을 합쳐 리뷰 한 건으로 게시한다. 실패하면 체크가 실패한다
//
// diff 가 크면 파일 단위로 나눠 부분마다 모델을 따로 부른다. 작으면 부분이 하나라 한 번만 부른다.
// 모델은 읽기만 하고 게시는 이 스크립트가 한다. 모델을 부르는 job 에는 쓰기 권한이 없다.
// 의존 설치 없이 돌아 Node 내장 모듈과 gh, git 만 쓴다.
import { execFileSync, spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import {
  appendFileSync,
  existsSync,
  mkdirSync,
  readdirSync,
  readFileSync,
  realpathSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import {
  actionDiagnostic,
  isQuotaExhausted,
} from "./claude-review-diagnostic.ts";
import { report } from "./pr-size.mjs";
import {
  git,
  readDiff,
  renderDiff,
  reviewRange,
  splitFiles,
  type DiffFile,
  type Range,
} from "./review-range.ts";
import {
  RESULT_SCHEMA,
  buildReview,
  mergeResults,
  readMark,
  needsCheck,
  type Mark,
  type Output,
  type Part,
  type Thread,
} from "./review-report.ts";

/** 모든 리뷰가 쓰는 모델이다(사용자 결정 2026-12-27). */
export const REVIEW_MODEL = "claude-opus-5-6";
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

export function isRisky(labels: string[]): boolean {
  return labels.some((label) => label.startsWith("위험:"));
}

/**
 * 지난 리뷰를 이어받을지. 다른 모델이 본 리뷰는 이어받지 않는다.
 * 위험 라벨이 그 뒤에 붙었으면 앞선 변경도 위험 관점으로 다시 봐야 해서 이어받지 않는다.
 */
export function continuesFrom(last: Mark | null, risk: boolean): string | null {
  if (!last || last.requested !== REVIEW_MODEL || (risk && !last.risk))
    return null;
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

// 부분이 맡은 파일의 목록. 준비할 때 쓰고 결과를 기록할 때 읽는다.
const PART_FILES = "paths.json";

type PartInput = Part & { files: string[]; diff: string; index: string };

/**
 * 부분마다 모델이 읽을 입력을 만든다. 앞 지적은 그 파일을 보는 부분이, 어느 부분에도 없는 파일의 지적은 첫 부분이 확인한다.
 * 나머지 파일도 이름은 알려 준다. 함께 바뀐 파일을 저장소에서 찾아 읽을 수 있게 하려는 것이다.
 */
export function partInputs(
  changes: DiffFile[],
  threads: Thread[],
  limit?: number,
): PartInput[] {
  const split = splitFiles(changes, limit);
  const ownerOf = (path: string) =>
    Math.max(
      0,
      split.findIndex((files) => files.some((file) => file.path === path)),
    );
  return split.map((files, at) => {
    const { diff, index } = renderDiff(files);
    const inPart = new Set(files);
    const others = changes.filter((file) => !inPart.has(file));
    const rest = renderDiff(others).index.replace(
      /: diff\.txt \d+~\d+줄$/gm,
      ": 다른 부분이 본다",
    );
    return {
      number: at + 1,
      files: files.map(({ path }) => path),
      threads: threads
        .filter(({ path }) => ownerOf(path) === at)
        .map(({ id }) => id),
      diff: files.length > 0 ? diff : "",
      index: [index, rest].filter((text) => text.trim()).join(""),
    };
  });
}

/** 부분 하나의 결과. key 는 준비한 실행의 번호다. 다시 돌렸을 때 앞 준비의 결과를 섞지 않는다. */
export type Recorded = {
  key: string;
  number: number;
  used: string;
  quotaExhausted?: true;
} & Output;

/** 이번 준비에서 나온 결과만 고른다. */
export function outputsOf(records: Recorded[], key: string) {
  const mine = records.filter((record) => key !== "" && record.key === key);
  return {
    results: new Map(mine.map((record) => [record.number, record])),
    used: [
      ...new Set(mine.flatMap(({ used }) => (used ? used.split(", ") : []))),
    ]
      .toSorted()
      .join(", "),
  };
}

type PostedReview = { user: { login: string } | null; body: string | null };

/** 우리 봇이 남긴 가장 최근 기록. 누구나 리뷰를 달 수 있어 작성자를 먼저 본다. */
export function lastMark(reviews: PostedReview[]): Mark | null {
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

/** 우리 봇이 연 스레드 가운데 아직 확인이 끝나지 않은 것. 열린 것은 언제나, 닫힌 막는 지적은 한 번 확인할 때까지 본다. */
export function openThreads(nodes: ThreadNode[], settled: number[]): Thread[] {
  return nodes.flatMap(({ isResolved, path, line, comments }) => {
    const [first, ...replies] = comments.nodes;
    if (!first || !isOurBot(first.author)) return [];
    if (isResolved && settled.includes(first.databaseId)) return [];
    if (!needsCheck({ body: first.body, resolved: isResolved })) return [];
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

/**
 * 실행 기록에서 실제로 답한 모델. 답하는 중에 모델이 바뀌었으면 답한 순서대로 모두 적는다.
 * Claude Code 는 짧은 보조 작업에 작은 모델도 부른다. 그 호출은 사용량에만 있고 답변으로 남지 않아 적지 않는다.
 * 답변이 기록에 없으면 사용량에서, 그것도 없으면 시작할 때 고른 모델을 읽는다.
 */
export function modelsUsed(text: string): string {
  const messages = [JSON.parse(text)].flat() as {
    type?: string;
    subtype?: string;
    model?: string;
    modelUsage?: Record<string, unknown>;
    message?: { model?: string };
  }[];
  const answered = new Set(
    messages.flatMap(({ type, message }) =>
      // `<synthetic>` 은 모델이 답하지 않고 Claude Code 가 만든 글이다
      type === "assistant" && message?.model && !message.model.startsWith("<")
        ? [message.model]
        : [],
    ),
  );
  if (answered.size > 0) return [...answered].join(", ");
  const used = Object.keys(
    messages.findLast(({ type }) => type === "result")?.modelUsage ?? {},
  );
  const chosen = messages.find(
    ({ type, subtype }) => type === "system" && subtype === "init",
  )?.model;
  if (used.length === 0) return chosen ?? "읽지 못함";
  return chosen && used.includes(chosen) ? chosen : used.join(", ");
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

function loadThreadNodes(repo: string, number: string): ThreadNode[] {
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
  if (
    !Array.isArray(result) ||
    result.length === 0 ||
    result.some(
      ({ data }) =>
        !Array.isArray(data?.repository?.pullRequest?.reviewThreads?.nodes),
    )
  )
    throw new Error("리뷰 스레드를 확인하지 못했다");
  return result.flatMap(
    ({ data }) => data.repository.pullRequest.reviewThreads.nodes,
  );
}

function loadThreads(repo: string, number: string, settled: number[]) {
  return openThreads(loadThreadNodes(repo, number), settled);
}

type IssueComment = {
  user: { login: string; type: string } | null;
  body: string | null;
};

/** Codex 앱이 직접 게시한 현재 상태만 읽는다. 짧은 SHA, 요청 댓글, 이전 영수증은 완료 증거가 아니다. */
function codexReviewedHead(comments: IssueComment[], head: string): boolean {
  if (!/^[0-9a-f]{40}$/.test(head)) return false;
  const summaries = comments.filter(
    ({ user, body }) =>
      user?.login === "chatgpt-codex-connector[bot]" &&
      user.type === "Bot" &&
      typeof body === "string" &&
      body.startsWith("<!-- codex-pull-request-review-summary -->\n"),
  );
  if (summaries.length !== 1) return false;
  const state = /^<!-- codex-review-state:v1 (.+) -->$/.exec(
    summaries[0].body?.split("\n")[1] ?? "",
  )?.[1];
  if (!state) return false;
  try {
    const review = JSON.parse(state)?.code_review;
    return (
      review?.commit_sha === head &&
      review.status === "completed" &&
      review.has_any_findings === false &&
      review.has_unresolved_findings === false
    );
  } catch {
    return false;
  }
}

/** 재지 못해도 리뷰는 게시한다. */
export function measureSize(
  base: string,
  head: string,
  measure: typeof report = report,
) {
  try {
    return measure(base, head, ".");
  } catch (error) {
    console.error(error);
    return null;
  }
}

/** 크기 라벨을 어떻게 바꿀지. 앞 등급과, 등급이 대신한 옛 라벨을 뗀다. 등급을 모르면 그대로 둔다. */
export function sizeLabelChange(labels: string[], grade: string | undefined) {
  if (!grade) return { add: [], remove: [] };
  const label = `size/${grade}`;
  return {
    add: labels.includes(label) ? [] : [label],
    remove: labels.filter(
      (name) =>
        name !== label && (name.startsWith("size/") || name === "규모:큼"),
    ),
  };
}

/** 크기 라벨을 등급에 맞춘다. 라벨은 검사가 아니라서 바꾸지 못해도 리뷰는 게시한다. */
export function updateSizeLabel(
  route: string,
  labels: string[],
  grade: string | undefined,
  call: typeof gh = gh,
): void {
  const { add, remove } = sizeLabelChange(labels, grade);
  try {
    if (add.length > 0)
      call(
        ["api", route, "--method", "POST", "--silent", "--input", "-"],
        JSON.stringify({ labels: add }),
      );
    for (const name of remove)
      call([
        "api",
        `${route}/${encodeURIComponent(name)}`,
        "--method",
        "DELETE",
        "--silent",
      ]);
  } catch (error) {
    console.error(error);
  }
}

function prepare(directory: string): void {
  const { repo, number } = target();
  const pull = JSON.parse(gh(["api", `repos/${repo}/pulls/${number}`])) as Pull;
  if (pull.head.repo?.full_name !== repo)
    throw new Error("포크 PR 은 리뷰하지 않는다");
  const labels = pull.labels.map(({ name }) => name);
  const risk = isRisky(labels);
  const head = git(".", ["rev-parse", "HEAD"]).trim();
  const reviews = pages<PostedReview>(
    `repos/${repo}/pulls/${number}/reviews?per_page=100`,
  );
  const last = lastMark(reviews);
  const again =
    process.env.REVIEW_FULL === "true" ? null : continuesFrom(last, risk);
  // 강제 push 로 브랜치에서 빠진 커밋도 GitHub 가 갖고 있으면 받는다. 없으면 전체를 본다.
  if (again)
    spawnSync("git", ["fetch", "--quiet", "--no-tags", "origin", again]);
  const range = reviewRange(".", pull.base.sha, head, again);
  const changes = readDiff(".", range.from, head);
  const { count } = renderDiff(changes);
  const threads = loadThreads(repo, number, last?.settled ?? []);
  const scope =
    range.mode === "full" ? "PR 전체" : `${again!.slice(0, 7)} 뒤의 변경`;

  const inputs = partInputs(changes, threads);
  for (const part of inputs) {
    const folder = join(directory, String(part.number));
    mkdirSync(folder, { recursive: true });
    const write = (name: string, text: string) =>
      writeFileSync(join(folder, name), text);
    const mine = threads.filter(({ id }) => part.threads.includes(id));
    write("diff.txt", part.diff);
    write("files.txt", part.index);
    write(PART_FILES, JSON.stringify(part.files));
    write("previous.json", JSON.stringify(mine, null, 2) + "\n");
    write("pr.md", `# ${pull.title}\n\n${pull.body ?? ""}\n`);
  }
  const prompt = reviewPrompt().replaceAll(
    "{{RISK_LABELS}}",
    labels.filter((label) => label.startsWith("위험:")).join(", ") || "없음",
  );

  const needed = needsModel(count, threads);
  const skipped = needed ? "" : skipReason(range.mode, changes.length);
  output({
    needed: String(needed),
    quotaCheck: "true",
    skipped,
    head,
    model: REVIEW_MODEL,
    risk: String(risk),
    scope: range.mode === "full" ? "" : scope,
    schema: JSON.stringify(RESULT_SCHEMA),
    key: randomUUID(),
    parts: JSON.stringify(
      inputs.map(({ number, threads }) => ({ number, threads })),
    ),
    // 실행 화면의 job 이름과 모델에 줄 지시문이다. 부분마다 job 하나가 돈다.
    matrix: JSON.stringify(
      inputs.map(({ number }) => ({
        number,
        label: inputs.length === 1 ? "" : ` ${number}/${inputs.length}`,
        prompt: prompt
          .replaceAll("{{INPUT}}", join(directory, String(number)))
          .replaceAll(
            "{{SCOPE}}",
            inputs.length === 1
              ? scope
              : `${scope}(파일 단위로 나눈 ${inputs.length}개 가운데 ${number}번째 부분)`,
          ),
      })),
    ),
  });
  summary(
    needed
      ? `리뷰 범위: ${scope}, 파일 ${count}개, 확인할 앞 지적 ${threads.length}건. 부를 모델: \`${REVIEW_MODEL}\`, 부르는 횟수: ${inputs.length}`
      : `${skipped}.`,
  );
}

/** 읽지 못해도 리뷰는 게시한다. */
function readModels(file: string | undefined): string {
  let model = "읽지 못함";
  try {
    if (file) model = modelsUsed(readFileSync(file, "utf8"));
  } catch (error) {
    console.error(error);
  }
  summary(`실제로 쓴 모델: \`${model}\``);
  return model;
}

function record(directory: string): void {
  const env = process.env;
  const failed = env.CLAUDE_OUTCOME === "failure";
  if (failed) {
    if (
      env.REVIEW_RESULT ||
      !isQuotaExhausted(actionDiagnostic(env.EXECUTION_FILE, env.RUNNER_TEMP))
    )
      throw new Error(
        "Claude 실행이 실패했다. 명시적인 사용량 소진을 확인하지 못했다",
      );
  } else if (
    (env.CLAUDE_OUTCOME != null && env.CLAUDE_OUTCOME !== "success") ||
    !env.REVIEW_RESULT?.trim()
  ) {
    throw new Error("Claude 리뷰 결과가 없다");
  }
  const number = Number(env.REVIEW_PART);
  if (!Number.isInteger(number) || number < 1)
    throw new Error("부분 번호는 양의 정수여야 한다");
  const recorded: Recorded = {
    key: env.REVIEW_KEY ?? "",
    number,
    result: env.REVIEW_RESULT ?? "",
    files: JSON.parse(
      readFileSync(
        join(dirname(directory), "input", String(number), PART_FILES),
        "utf8",
      ),
    ) as string[],
    used: failed ? "" : readModels(env.EXECUTION_FILE),
    ...(failed ? { quotaExhausted: true } : {}),
  };
  mkdirSync(directory, { recursive: true });
  writeFileSync(
    join(directory, `result-${number}.json`),
    JSON.stringify(recorded),
  );
}

function readRecords(directory: string): Recorded[] {
  if (!existsSync(directory)) return [];
  return readdirSync(directory)
    .filter((name) => /^result-\d+\.json$/.test(name))
    .map(
      (name) =>
        JSON.parse(readFileSync(join(directory, name), "utf8")) as Recorded,
    );
}

/** 소진 외의 실패가 없을 때만 경고로 마친다. 다른 부분에서 확인한 지적은 미완료로 게시한다. */
export function reviewForPublish(
  parts: Part[],
  results: Map<number, Recorded>,
  threads: Thread[],
) {
  if (![...results.values()].some((r) => r.quotaExhausted === true))
    return mergeResults(parts, results, threads);
  const assigned = new Set(parts.flatMap((part) => part.threads));
  if (results.size !== parts.length || threads.some((t) => !assigned.has(t.id)))
    throw new Error("리뷰 범위가 달라졌다");
  const skipped = new Set<number>();
  const unfinished: string[] = [];
  const reviewed = parts.filter((part) => {
    const record = results.get(part.number);
    if (!record) throw new Error("부분 리뷰 결과가 빠졌다");
    if (record.quotaExhausted !== true) return true;
    if (record.result !== "")
      throw new Error("사용량 소진과 리뷰 결과가 함께 기록됐다");
    for (const id of part.threads) skipped.add(id);
    unfinished.push(...record.files);
    return false;
  });
  if (!reviewed.length) return null;
  const activeThreads = threads.filter((t) => !skipped.has(t.id));
  const result = mergeResults(reviewed, results, activeThreads);
  // 앞 실행에서 이미 기록된 재확인이나 소진된 부분의 지적은 다시 게시하지 않는다.
  const previous = result.previous.filter((p) =>
    activeThreads.some((t) => t.id === p.id),
  );
  const hasFindings =
    result.findings.length > 0 || previous.some((p) => p.status === "open");
  if (!hasFindings && !result.complete)
    throw new Error("끝까지 보지 못한 부분이 있다");
  if (hasFindings || previous.length > 0)
    return {
      ...result,
      previous,
      complete: false,
      summary: hasFindings
        ? "Claude 사용량 소진으로 일부만 검토했습니다. 확인한 지적을 먼저 남깁니다."
        : "Claude 사용량 소진으로 일부만 검토했습니다. 확인한 앞 지적만 기록합니다.",
      unfinished: [...result.unfinished, ...unfinished],
    };
  return null;
}

/** 부분마다 낸 결과를 합친다. */
function readParts(directory: string, threads: Thread[]) {
  const env = process.env;
  const parts = JSON.parse(env.REVIEW_PARTS || "[]") as Part[];
  const { results, used } = outputsOf(
    readRecords(directory),
    env.REVIEW_KEY ?? "",
  );
  const result = reviewForPublish(parts, results, threads);
  if (env.REVIEW_JOB !== "success")
    throw new Error(`리뷰 작업이 성공하지 못했다(${env.REVIEW_JOB})`);
  return {
    result,
    used,
    quotaExhausted: [...results.values()].some(
      (r) => r.quotaExhausted === true,
    ),
  };
}

function quotaWarning(number: string, head: string): void {
  const warning = `Claude 사용량 소진 · PR #${number} · ${head} · 대체 요청 미발송`;
  summary(warning, `orch-claude-review:v1 ${warning}`);
}

function confirmQuotaReview(
  repo: string,
  number: string,
  head: string,
  nodes: ThreadNode[],
  threads: Thread[],
): void {
  const unchecked = threads.filter(({ resolved }) => resolved).length;
  if (unchecked > 0) {
    quotaWarning(number, head);
    throw new Error(
      `needs_review: 닫혔지만 Claude 가 아직 재확인하지 않은 P1·P2 지적이 ${unchecked}건 있다. 사용량이 돌아오면 실행 전체를 다시 돌린다`,
    );
  }
  // 사용량 소진은 검토 결과가 아니다. 다른 모델의 완료 증거를 읽기만 하고
  // 새 검토를 요청하거나 Claude 완료 기록을 남기지 않는다.
  let reviewed = false;
  if (
    threads.length === 0 &&
    nodes.every(({ isResolved }) => isResolved === true)
  ) {
    try {
      reviewed = codexReviewedHead(
        pages<IssueComment>(
          `repos/${repo}/issues/${number}/comments?per_page=100`,
        ),
        head,
      );
    } catch {
      // 조회 실패도 결정되지 않은 검토로 처리한다.
    }
  }
  if (!reviewed) {
    quotaWarning(number, head);
    throw new Error(
      "needs_review: 현재 커밋의 완료된 Codex 리뷰와 해결된 스레드를 확인하지 못했다",
    );
  }
  const current = JSON.parse(
    gh(["api", `repos/${repo}/pulls/${number}`]),
  ) as Pull;
  if (current.head.sha !== head)
    throw new Error("needs_review: 리뷰 확인 중 PR 에 새 커밋이 올라왔다");
  summary(
    `Claude 사용량 소진 · Codex 리뷰 완료 확인 · PR #${number} · ${head}`,
  );
  return;
}

function publish(directory: string): void {
  const { repo, number } = target();
  const env = process.env;
  if (env.REVIEW_PREPARE !== "success")
    throw new Error(`리뷰 작업이 성공하지 못했다(${env.REVIEW_PREPARE})`);
  const pull = JSON.parse(gh(["api", `repos/${repo}/pulls/${number}`])) as Pull;
  const head = env.REVIEW_HEAD ?? "";
  if (pull.head.sha !== head)
    throw new Error("리뷰하는 동안 PR 에 새 커밋이 올라왔다");
  git(".", ["fetch", "--quiet", "--no-tags", "origin", head]);
  // 새로 볼 변경이 없거나 모델이 실패한 실행도 크기 라벨은 맞춘다.
  const size = measureSize(pull.base.sha, head);
  updateSizeLabel(
    `repos/${repo}/issues/${number}/labels`,
    pull.labels.map(({ name }) => name),
    size?.grade,
  );
  const last = lastMark(
    pages(`repos/${repo}/pulls/${number}/reviews?per_page=100`),
  );
  const nodes = loadThreadNodes(repo, number);
  const threads = openThreads(nodes, last?.settled ?? []);
  if (env.REVIEW_NEEDED === "false") {
    // 준비할 때 이런 지적이 있었으면 모델을 불렀다. 여기 있는 것은 준비한 뒤에 닫혀 아무도 확인하지 않았다.
    const unchecked = threads.filter(({ resolved }) => resolved).length;
    if (unchecked > 0)
      throw new Error(
        `닫혔지만 고쳐졌는지 확인하지 않은 지적이 ${unchecked}건 있다. 실패한 job 만 다시 돌리지 말고 실행 전체를 다시 돌린다`,
      );
    summary(`${env.REVIEW_SKIPPED}.`);
    return;
  }
  const { result, used, quotaExhausted } = readParts(directory, threads);
  if (!result) {
    confirmQuotaReview(repo, number, head, nodes, threads);
    return;
  }
  const ancestor = git(".", ["merge-base", pull.base.sha, head]).trim();
  const priorRecheckOnly =
    quotaExhausted &&
    !result.complete &&
    result.previous.length > 0 &&
    result.findings.length === 0 &&
    result.previous.every((p) => p.status !== "open");
  const review = buildReview({
    result,
    priorRecheckOnly,
    threads,
    last,
    files: readDiff(".", ancestor, head),
    title: pull.title,
    head,
    scope: env.REVIEW_SCOPE ?? "",
    model: used,
    requested: env.REVIEW_REQUESTED ?? "",
    risk: env.REVIEW_RISK === "true",
    size,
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
  if (!result.complete) {
    // 완료된 부분의 재확인만 게시한 때는 Claude 가 현재 HEAD 를 전부 검토한 것으로
    // 기록하지 않는다. 실제로 기록한 재확인과 별도로 같은 HEAD 의 Codex 완료를 확인한다.
    if (priorRecheckOnly) {
      const saved = readMark(review.body);
      if (!saved) throw new Error("재확인 기록을 읽지 못했다");
      const currentNodes = loadThreadNodes(repo, number);
      confirmQuotaReview(
        repo,
        number,
        head,
        currentNodes,
        openThreads(currentNodes, saved.settled),
      );
      return;
    }
    // 일부 지적을 성공적으로 게시했더라도 남은 부분은 사용량 소진이다.
    if (quotaExhausted) quotaWarning(number, head);
    const retry = quotaExhausted
      ? "사용량이 돌아오면 실행 전체를 다시 돌린다."
      : "다시 돌린다.";
    throw new Error(
      `모델이 볼 범위를 끝까지 보지 못했다(파일 ${result.unfinished.length}개, 리뷰를 시작한 뒤 생긴 앞 지적 ${result.late}건). ${retry}`,
    );
  }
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

function summary(text: string, log = text): void {
  console.log(log);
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
    else if (command === "record" && argument) record(argument);
    else if (command === "publish" && argument) publish(argument);
    else
      throw new Error(
        "사용법: claude-review.ts prepare <폴더> | record <폴더> | publish <폴더>",
      );
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    console.log(`::error title=Claude 리뷰::${message.replaceAll("\n", " ")}`);
    summary(`실패: ${message}`);
    process.exitCode = 1;
  }
}
