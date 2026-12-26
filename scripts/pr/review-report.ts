// 모델이 낸 JSON 을 검사하고 GitHub 리뷰 한 건으로 바꾼다. 네트워크를 쓰지 않는다.
import {
  closed,
  flowchart,
  folded,
  inline,
  labeled,
  plain,
  steps,
  table,
} from "./review-markdown.ts";
import {
  candidateLines,
  gradeLine,
  mergeFirstLine,
  type report,
} from "./pr-size.mjs";
import { nearestSpot, type DiffFile, type Spot } from "./review-range.ts";

export const SEVERITIES = ["P0", "P1", "P2", "P3"] as const;
export type Severity = (typeof SEVERITIES)[number];
export type Finding = {
  severity: Severity;
  path: string;
  line: number | null;
  title: string;
  rules: string[];
  problem: string;
  steps: string[];
  crosses: boolean;
  fix: string;
};
export type Change = { area: string; behavior: string };
export type PreviousStatus = "fixed" | "answered" | "open";
export type Result = {
  complete: boolean;
  summary: string;
  changes: Change[];
  findings: Finding[];
  previous: { id: number; status: PreviousStatus; note: string }[];
  // 끝까지 보지 못한 부분의 이름. 한 번만 불렀으면 비어 있다.
  unfinished: string[];
};
// 큰 PR 을 나눈 한 부분. name 은 한 번만 부르면 비어 있다. threads 는 이 부분이 확인할 앞 지적이다.
export type Part = { number: number; name: string; threads: number[] };
// 앞 리뷰가 단 줄 댓글 하나. id 는 스레드 첫 댓글의 번호다.
export type Thread = {
  id: number;
  url: string;
  path: string;
  line: number | null;
  resolved: boolean;
  body: string;
  replies: { author: string; body: string }[];
};
// 리뷰 본문 끝에 숨겨 두는 기록. 다음 실행이 어디까지 봤는지 읽는다.
// reviewed 는 끝까지 본 마지막 커밋이고, 아직 없으면 null 이다. requested 는 부르기로 한 모델이다. 위험 라벨이 나중에 붙었는지 안다.
export type Mark = {
  reviewed: string | null;
  requested: string;
  settled: number[];
};

// 표시는 docs/code-review.md 의 등급 표가 정한다.
export const BADGES: Record<Severity, string> = {
  P0: "🔴 **P0**",
  P1: "🔴 **P1**",
  P2: "🟠 **P2**",
  P3: "🟡 **P3**",
};
const STATUS: Record<PreviousStatus, string> = {
  fixed: "✅ 반영됨",
  answered: "💬 답글의 근거를 확인함",
  open: "⏳ 남아 있음",
};
const CHANGES_SHOWN = 5;
const PREVIOUS_SHOWN = 3;
const CANDIDATES_SHOWN = 8;
// docs/code-review.md 가 정한 리뷰 하나의 P3 상한이다.
const ADVICE_SHOWN = 3;

// claude_args 는 작은따옴표로 감싸 넘기므로 설명에 작은따옴표를 쓰지 않는다.
// 보기 좋게만 하는 칸(changes, title, steps, crosses)은 required 에 넣지 않는다. 빠져도 지적은 게시한다.
export const RESULT_SCHEMA = {
  type: "object",
  additionalProperties: false,
  required: ["complete", "summary", "findings", "previous"],
  properties: {
    complete: {
      type: "boolean",
      description:
        "diff.txt 를 끝까지 읽고 previous.json 의 지적을 모두 봤으면 true",
    },
    summary: {
      type: "string",
      description:
        "변경 전체의 평가 한두 문장. complete 가 false 면 못 본 범위",
    },
    changes: {
      type: "array",
      description:
        "이 변경으로 달라진 동작. 중요한 것부터 다섯 개까지. 없으면 빈 배열",
      items: {
        type: "object",
        additionalProperties: false,
        required: ["area", "behavior"],
        properties: {
          area: { type: "string", description: "바뀐 영역. 한두 낱말" },
          behavior: { type: "string", description: "바뀐 동작 한 문장" },
        },
      },
    },
    findings: {
      type: "array",
      items: {
        type: "object",
        additionalProperties: false,
        required: ["severity", "path", "line", "rules", "problem", "fix"],
        properties: {
          severity: { enum: [...SEVERITIES] },
          path: { type: "string", description: "저장소 root 기준 경로" },
          line: {
            type: ["integer", "null"],
            description:
              "diff.txt 에 적힌 새 파일의 줄 번호. 정할 수 없으면 null",
          },
          title: {
            type: "string",
            description: "무엇이 깨지는지 알 수 있는 짧은 제목. 40자 안팎",
          },
          rules: {
            type: "array",
            items: { type: "string", pattern: "^rule-[0-9]+$" },
          },
          problem: { type: "string", description: "문제와 실패하는 상황" },
          steps: {
            type: "array",
            items: { type: "string" },
            description:
              "깨지는 순서. 시작하는 상황부터 잘못된 결과까지 2개에서 5개, 단계마다 짧은 한 문장. P3 은 빈 배열",
          },
          crosses: {
            type: "boolean",
            description:
              "깨지는 순서가 화면, 서버, 저장소처럼 여러 구성 요소를 거치면 true. 한 구성 요소 안에서 끝나면 false",
          },
          fix: { type: "string", description: "고칠 방향" },
        },
      },
    },
    previous: {
      type: "array",
      items: {
        type: "object",
        additionalProperties: false,
        required: ["id", "status", "note"],
        properties: {
          id: { type: "integer", description: "previous.json 의 id" },
          status: {
            enum: ["fixed", "answered", "open"],
            description:
              "fixed: 코드가 고쳐졌다. answered: 답글의 근거가 코드와 맞아 고칠 것이 없다. open: 결함이 남아 있다",
          },
          note: { type: "string", description: "판단한 근거 한 문장" },
        },
      },
    },
  },
};

/** 스키마를 지킨 출력인지 다시 본다. 빈 출력이나 빠진 앞 지적을 통과로 읽지 않으려는 것이다. */
export function parseResult(text: string, threads: Thread[]): Result {
  if (!text.trim()) throw new Error("모델이 구조화 출력을 내지 않았다");
  const value = JSON.parse(text) as Result;
  const valid =
    typeof value?.complete === "boolean" &&
    typeof value.summary === "string" &&
    Array.isArray(value.findings) &&
    Array.isArray(value.previous) &&
    value.findings.every(
      (finding) =>
        SEVERITIES.includes(finding.severity) &&
        typeof finding.path === "string" &&
        (finding.line === null || Number.isInteger(finding.line)) &&
        Array.isArray(finding.rules) &&
        Boolean(finding.problem?.trim()) &&
        typeof finding.fix === "string",
    ) &&
    value.previous.every(({ status }) => status in STATUS);
  if (!valid) throw new Error("모델 출력이 정한 모양과 다르다");
  const answered = new Set(value.previous.map(({ id }) => id));
  if (threads.some(({ id }) => !answered.has(id))) value.complete = false;
  return {
    ...value,
    changes: list(value.changes)
      .filter((change) => filled(change?.area) && filled(change.behavior))
      .slice(0, CHANGES_SHOWN),
    unfinished: [],
    findings: value.findings.map((finding) => ({
      ...finding,
      title: filled(finding.title) ? finding.title : "",
      steps: list(finding.steps).filter(filled),
      crosses: finding.crosses === true,
    })),
  };
}

/**
 * 부분마다 낸 출력을 하나로 합친다. 모든 부분이 끝까지 봤을 때만 전체를 끝까지 본 것이다.
 * 출력이 없거나 틀린 부분이 있으면 그 이름을 모아 실패한다. 나머지만 게시하면 다시 돌릴 때 같은 지적이 두 번 달린다.
 */
export function mergeResults(
  parts: Part[],
  outputs: Map<number, string>,
  threads: Thread[],
): Result {
  if (parts.length === 0) throw new Error("리뷰한 부분이 없다");
  const failed: string[] = [];
  const results = parts.flatMap((part) => {
    const mine = threads.filter(({ id }) => part.threads.includes(id));
    try {
      const result = parseResult(outputs.get(part.number) ?? "", mine);
      // 다른 부분이 맡은 앞 지적의 상태는 받지 않는다.
      const previous = result.previous.filter(({ id }) =>
        part.threads.includes(id),
      );
      return [{ part, result: { ...result, previous } }];
    } catch (error) {
      const reason = error instanceof Error ? error.message : String(error);
      failed.push(part.name ? `${part.name}: ${reason}` : reason);
      return [];
    }
  });
  if (failed.length > 0) throw new Error(failed.join(" / "));

  const assigned = new Set(parts.flatMap((part) => part.threads));
  const missed = threads.some(({ id }) => !assigned.has(id));
  const many = results.length > 1;
  return {
    complete: !missed && results.every(({ result }) => result.complete),
    summary: many
      ? results
          .map(({ part, result }) =>
            labeled(`**${part.name}**:`, closed(result.summary.trim())),
          )
          .join("\n\n")
      : results[0].result.summary,
    // 나눴으면 뒤 부분의 변경도 보이게 부분마다 앞의 둘만 쓴다.
    changes: results.flatMap(({ result }) =>
      many ? result.changes.slice(0, 2) : result.changes,
    ),
    findings: many
      ? limitAdvice(results.map(({ result }) => result.findings))
      : results[0].result.findings,
    previous: results.flatMap(({ result }) => result.previous),
    unfinished: [
      ...results
        .filter(({ part, result }) => part.name && !result.complete)
        .map(({ part }) => part.name),
      ...(missed ? ["리뷰를 시작한 뒤 생긴 앞 지적"] : []),
    ],
  };
}

/** P3 은 부분을 돌아가며 하나씩 골라 상한까지만 남긴다. 막는 지적은 모두 남긴다. */
function limitAdvice(parts: Finding[][]): Finding[] {
  const kept = parts
    .flatMap((findings) =>
      findings
        .filter(({ severity }) => severity === "P3")
        .map((finding, turn) => ({ finding, turn })),
    )
    .toSorted((a, b) => a.turn - b.turn)
    .slice(0, ADVICE_SHOWN)
    .map(({ finding }) => finding);
  return [...parts.flat().filter(({ severity }) => severity !== "P3"), ...kept];
}

function list<T>(value: T[]): T[] {
  return Array.isArray(value) ? value : [];
}

function filled(value: unknown): value is string {
  return typeof value === "string" && value.trim() !== "";
}

export type ReviewComment = Spot & { body: string };
type Input = {
  result: Result;
  threads: Thread[];
  last: Mark | null;
  files: DiffFile[];
  repo: string;
  head: string;
  scope: string;
  model: string;
  requested: string;
  /** sizeSection 의 글. 재지 못했으면 비어 있다. */
  size: string;
};
type Previous = Result["previous"][number] & { thread: Thread };

/** 막는 지적은 줄 댓글로, P3 은 본문에 둔다. 줄 댓글은 해결할 때까지 머지를 막기 때문이다. */
export function buildReview(input: Input): {
  body: string;
  comments: ReviewComment[];
} {
  const { result, last } = input;
  const byId = new Map(input.threads.map((thread) => [thread.id, thread]));
  const previous = result.previous.flatMap((entry) => {
    const thread = byId.get(entry.id);
    return thread ? [{ ...entry, thread }] : [];
  });
  const findings = result.findings.toSorted(
    (a, b) => SEVERITIES.indexOf(a.severity) - SEVERITIES.indexOf(b.severity),
  );
  const advice = findings.filter(({ severity }) => severity === "P3");
  const now = findings.map(({ severity }) => severity);
  // 우리 봇의 줄 댓글은 막는 지적뿐이다. 등급을 읽지 못해도 막는 것으로 센다.
  const left = previous
    .filter(({ status }) => status === "open")
    .map(({ thread }) => firstLine(thread).severity ?? "P2");
  // 새 댓글로 다시 연 지적은 그 댓글이 이어받는다. 원래 스레드까지 남기면 실행마다 같은 댓글이 늘어난다.
  const settled = previous
    .filter(({ status, thread }) => status !== "open" || thread.resolved)
    .map(({ id }) => id);
  const unfinished =
    result.unfinished.length > 0
      ? `(${inline(result.unfinished.join(", "))})`
      : "";
  const sections = [
    `## ${verdict([...now, ...left], result.complete)}`,
    tally(now, left),
    plain(result.summary),
    ...(input.size ? [input.size] : []),
    ...(result.complete
      ? []
      : [
          `⚠️ 볼 범위를 끝까지 보지 못했다${unfinished}. 체크를 실패로 두고 다음 실행이 다시 본다.`,
        ]),
    ...changesSection(result.changes),
    ...findingsSection(findings, input),
    ...previousSection(previous),
    ...(advice.length > 0
      ? [
          "### 개선 제안",
          ...advice.map((finding) => adviceNote(finding, input)),
        ]
      : []),
    `<sub>범위: ${input.scope}. 모델: ${plain(input.model)}</sub>`,
    // 끝까지 못 본 리뷰는 본 커밋을 앞으로 옮기지 않아 다음 실행이 같은 범위를 다시 본다.
    // 확인한 앞 지적은 그대로 남긴다. 버리면 다시 연 지적을 실행마다 또 연다.
    mark({
      reviewed: result.complete ? input.head : (last?.reviewed ?? null),
      requested: result.complete ? input.requested : (last?.requested ?? ""),
      settled: [...(last?.settled ?? []), ...settled],
    }),
  ];
  return {
    body: sections.join("\n\n"),
    comments: lineComments(findings, previous, input.files),
  };
}

function lineComments(
  findings: Finding[],
  previous: Previous[],
  files: DiffFile[],
): ReviewComment[] {
  const attach = (
    path: string,
    line: number | null,
    render: (moved: boolean) => string,
  ): ReviewComment => {
    const spot = nearestSpot(files, path, line);
    if (!spot) throw new Error("막는 지적을 달 줄이 PR 에 없다");
    return {
      ...spot,
      body: render(spot.path !== path || spot.line !== line),
    };
  };
  return [
    ...findings
      .filter(({ severity }) => severity !== "P3")
      .map((finding) =>
        attach(finding.path, finding.line, (moved) =>
          [
            `${BADGES[finding.severity]} ${inline(finding.title)}`.trim(),
            ...(moved ? [`**위치**: \`${location(finding)}\``] : []),
            labeled("**문제**:", described(finding)),
            ...broken(finding),
            labeled("**수정**:", plain(finding.fix)),
          ].join("\n\n"),
        ),
      ),
    // 해결로 닫혔지만 코드에 남은 결함은 새 댓글로 다시 연다. 열린 스레드는 이미 머지를 막고 있다.
    ...previous
      .filter(({ status, thread }) => status === "open" && thread.resolved)
      .map(({ note, thread }) => {
        const { severity, title, text } = firstLine(thread);
        const badge = severity ? `${BADGES[severity]} ${title}`.trim() : text;
        return attach(
          thread.path,
          thread.line,
          () =>
            `${badge}\n\n${labeled(`**문제**: 해결로 닫힌 [앞 지적](${thread.url})이 코드에 남아 있다.`, plain(note))}`,
        );
      }),
  ];
}

/** 우리가 단 댓글의 첫 줄. 등급은 색이 아니라 맨 앞의 글자로 읽는다. 표시의 색이 바뀌기 전에 달린 지적도 지금 표시로 다시 연다. */
function firstLine({ body }: Thread): {
  severity: Severity | null;
  title: string;
  text: string;
} {
  const text = body.split("\n")[0].trim();
  const match = /\*\*(P[0-3])\*\*(.*)$/.exec(text);
  return {
    severity: match ? (match[1] as Severity) : null,
    title: match ? match[2].trim() : "",
    text,
  };
}

/** 크기는 결함이 아니라 지적으로 세지 않는다. D 면 넘은 기준과 나눌 경계 후보를 보인다. */
export function sizeSection(size: ReturnType<typeof report>): string {
  const line = gradeLine(size);
  if (size.grade !== "D") return line;
  // 계획서 후보가 많아도 폴더 후보가 잘리지 않게 폴더를 먼저 보인다.
  const candidates = candidateLines({
    split_candidates: size.split_candidates.toSorted(
      (a, b) => Number(b.kind === "area") - Number(a.kind === "area"),
    ),
  });
  const hidden = candidates.length - CANDIDATES_SHOWN;
  return [
    `${line}. 넘은 기준: ${size.over.join(", ")}`,
    ...[mergeFirstLine(size)].filter((text) => text !== null),
    folded(
      "나눌 경계 후보",
      [
        ...candidates
          .slice(0, CANDIDATES_SHOWN)
          .map((text: string) => `- ${inline(text.replace(/^- /, ""))}`),
        ...(hidden > 0
          ? [
              `- 그 밖의 후보 ${hidden}개는 \`node scripts/pr/pr-size.mjs origin/main HEAD\` 가 보입니다.`,
            ]
          : []),
      ].join("\n"),
    ),
  ].join("\n\n");
}

/** 머지 판단은 모델에게 묻지 않고 건수로 정한다. 덜 본 리뷰라도 이미 찾은 P0, P1 은 고쳐야 한다. */
function verdict(severities: Severity[], complete: boolean): string {
  if (severities.some((severity) => severity === "P0" || severity === "P1"))
    return "🔴 머지 전에 고쳐야 합니다";
  if (!complete) return "⚪ 아직 판단하지 못했습니다";
  if (severities.includes("P2")) return "🟠 고친 뒤 머지합니다";
  return "🟢 머지해도 됩니다";
}

function tally(now: Severity[], left: Severity[]): string {
  const row = (name: string, severities: Severity[]) => [
    name,
    ...SEVERITIES.map((grade) => {
      const count = severities.filter((severity) => severity === grade).length;
      return count > 0 ? `**${count}**` : "0";
    }),
  ];
  return table(
    ["구분", ...SEVERITIES.map((grade) => BADGES[grade].replaceAll("*", ""))],
    [
      row("이번 지적", now),
      ...(left.length > 0 ? [row("남은 앞 지적", left)] : []),
    ],
  );
}

function changesSection(changes: Change[]): string[] {
  if (changes.length === 0) return [];
  const rows = changes.map(({ area, behavior }) => [
    inline(area),
    inline(behavior),
  ]);
  return ["### 바뀐 것", table(["영역", "바뀐 동작"], rows)];
}

function findingsSection(findings: Finding[], input: Input): string[] {
  if (findings.length === 0) return [];
  const rows = findings.map((finding) => [
    BADGES[finding.severity],
    titleOf(finding),
    locationLink(finding, input),
  ]);
  return ["### 지적", table(["등급", "제목", "위치"], rows)];
}

/** 많으면 확인이 끝난 것만 접는다. 남아 있는 것은 할 일이라 늘 펼친다. */
function previousSection(previous: Previous[]): string[] {
  if (previous.length === 0) return [];
  const draw = (entries: Previous[]) =>
    table(
      ["상태", "지적", "확인한 근거"],
      entries.map(({ status, note, thread }) => [
        STATUS[status],
        `[${firstLine(thread).title || inline(thread.path)}](${thread.url})`,
        inline(note),
      ]),
    );
  const open = previous.filter(({ status }) => status === "open");
  const done = previous.filter(({ status }) => status !== "open");
  if (previous.length <= PREVIOUS_SHOWN)
    return ["### 앞 지적", draw([...open, ...done])];
  return [
    "### 앞 지적",
    ...(open.length > 0 ? [draw(open)] : []),
    ...(done.length > 0
      ? [folded(`확인이 끝난 앞 지적 ${done.length}건`, draw(done))]
      : []),
  ];
}

function adviceNote(finding: Finding, input: Input): string {
  return folded(
    `🟡 <b>P3</b> ${titleOf(finding)}`,
    [
      locationLink(finding, input),
      described(finding),
      labeled("**수정**:", plain(finding.fix)),
    ].join("\n\n"),
  );
}

/** 단계가 하나면 순서가 아니므로 그리지 않는다. */
function broken(finding: Finding): string[] {
  if (finding.steps.length < 2) return [];
  return [
    `**깨지는 순서**:\n\n${steps(finding.steps)}`,
    ...(finding.crosses ? [flowchart(finding.steps)] : []),
  ];
}

/** 제목이 빠진 지적은 문제의 앞부분으로 대신한다. */
function titleOf({ title, problem }: Finding): string {
  if (title) return inline(title);
  const letters = Array.from(problem.trim());
  return inline(
    letters.length > 60 ? `${letters.slice(0, 60).join("")}…` : problem,
  );
}

function location({ path, line }: Finding): string {
  return (line === null ? path : `${path}:${line}`).replaceAll("`", "");
}

/** 지운 파일은 그 커밋에 없어 링크하지 않는다. */
function locationLink(finding: Finding, { files, repo, head }: Input): string {
  const { path, line } = finding;
  const text = inline(`\`${location(finding)}\``);
  const spot = nearestSpot(files, path, line);
  if (spot?.path === path && spot.side === "LEFT") return text;
  const target = path
    .split("/")
    .map((part) => encodeURIComponent(part))
    .join("/")
    // Next.js 의 (그룹) 폴더가 Markdown 링크를 일찍 닫지 않게 한다.
    .replaceAll("(", "%28")
    .replaceAll(")", "%29");
  const anchor = line === null ? "" : `#L${line}`;
  return `[${text}](https://github.com/${repo}/blob/${head}/${target}${anchor})`;
}

function described({ rules, problem }: Finding): string {
  const tags = rules.map((rule) => `[${rule}]`).join("");
  return tags ? labeled(tags, plain(problem)) : plain(problem);
}

function mark(value: Mark): string {
  return `<!-- claude-review ${JSON.stringify(value)} -->`;
}

/** 본문 맨 끝의 기록만 읽는다. */
export function readMark(body: string): Mark | null {
  const match =
    /<!-- claude-review (\{"reviewed":(?:"[0-9a-f]{40}"|null),"requested":"[\w.-]*","settled":\[[\d,]*\]\}) -->\s*$/.exec(
      body,
    );
  return match ? (JSON.parse(match[1]) as Mark) : null;
}
