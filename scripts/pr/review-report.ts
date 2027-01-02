// 모델이 낸 JSON 을 검사하고 GitHub 리뷰 한 건으로 바꾼다. 네트워크를 쓰지 않는다.
import { folded, inline, labeled, plain, table } from "./review-markdown.ts";
import {
  candidateLines,
  gradeLine,
  mergeFirstLine,
  type report,
} from "./pr-size.mjs";
import { nearestSpot, type DiffFile, type Spot } from "./review-range.ts";

export const SEVERITIES = ["P1", "P2", "P3", "P4", "P5"] as const;
export type Severity = (typeof SEVERITIES)[number];
export type Finding = {
  severity: Severity;
  path: string;
  line: number | null;
  title: string;
  rules: string[];
  body: string;
};
export type PreviousStatus = "fixed" | "answered" | "open";
export type Result = {
  complete: boolean;
  summary: string;
  strengths: string[];
  findings: Finding[];
  previous: { id: number; status: PreviousStatus; note: string }[];
  // 끝까지 보지 못한 부분의 파일
  unfinished: string[];
  // 리뷰를 시작한 뒤 생겨 아무 부분도 맡지 않은 앞 지적의 수
  late: number;
};
// 큰 PR 을 나눈 한 부분. threads 는 이 부분이 확인할 앞 지적이다.
export type Part = { number: number; threads: number[] };
/** 부분 하나의 모델 출력과 그 부분이 맡은 파일 */
export type Output = { result: string; files: string[] };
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
// reviewed 는 끝까지 본 마지막 커밋이고, 아직 없으면 null 이다. requested 는 부르기로 한 모델이다. risk 는 위험 라벨이 붙은 채 봤다는 뜻이고, 라벨이 나중에 붙었는지 이것으로 안다.
export type Mark = {
  reviewed: string | null;
  requested: string;
  settled: number[];
  risk?: true;
};

// 표시는 docs/code-review.md 의 등급 표가 정한다.
export const LABELS: Record<Severity, string> = {
  P1: "🔴 P1 - 꼭 반영해주세요 (머지 전 반영)",
  P2: "🟠 P2 - 적극적으로 고려해주세요 (머지 전 반영 권장)",
  P3: "🟡 P3 - 반영해 주세요 (반영 후 머지)",
  P4: "🟢 P4 - 가볍게 반영해 주세요 (반영 후 머지)",
  P5: "⚪ P5 - 사소하지만 반영해 주세요 (반영 후 머지)",
};
const STATUS: Record<PreviousStatus, string> = {
  fixed: "✅ 반영됨",
  answered: "💬 답글의 근거를 확인함",
  open: "⏳ 남아 있음",
};
const CANDIDATES_SHOWN = 8;
const STRENGTHS_SHOWN = 3;
// docs/code-review.md 가 정한, 리뷰 하나에 올리는 P3 이하의 상한이다.
const ADVICE_SHOWN = 3;

/** P1 과 P2 는 머지를 막는다. 나머지는 수를 줄이고, 닫힌 뒤에는 다시 보지 않는다. */
const blocks = (severity: Severity) => severity === "P1" || severity === "P2";

// claude_args 는 작은따옴표로 감싸 넘기므로 설명에 작은따옴표를 쓰지 않는다.
// 보기 좋게만 하는 칸(strengths)은 required 에 넣지 않는다. 빠져도 지적은 게시한다.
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
    strengths: {
      type: "array",
      items: { type: "string" },
      description: "잘 된 점. 한 문장씩 세 개까지. 없으면 빈 배열",
    },
    findings: {
      type: "array",
      items: {
        type: "object",
        additionalProperties: false,
        required: ["severity", "path", "line", "title", "rules", "body"],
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
          body: {
            type: "string",
            description:
              "근거와 해법. 합쳐 네 문장 안. 다른 파일은 경로:줄 로 쓴다",
          },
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
              "fixed: 코드가 고쳐졌다. answered: 답글의 근거가 코드와 맞아 고칠 것이 없거나, 머지를 막는 종류가 아닌 P2 를 이슈 링크와 함께 다음 PR 로 넘겼다. open: 결함이 남아 있다",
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
        filled(finding.title) &&
        filled(finding.body),
    ) &&
    value.previous.every(({ status }) => status in STATUS);
  if (!valid) throw new Error("모델 출력이 정한 모양과 다르다");
  const answered = new Set(value.previous.map(({ id }) => id));
  if (threads.some(({ id }) => !answered.has(id))) value.complete = false;
  return {
    ...value,
    strengths: (Array.isArray(value.strengths) ? value.strengths : []).filter(
      filled,
    ),
    unfinished: [],
    late: 0,
  };
}

/**
 * 부분마다 낸 출력을 하나로 합친다. 모든 부분이 끝까지 봤을 때만 전체를 끝까지 본 것이다.
 * 출력이 없거나 틀린 부분이 있으면 그 번호를 모아 실패한다. 나머지만 게시하면 다시 돌릴 때 같은 지적이 두 번 달린다.
 */
export function mergeResults(
  parts: Part[],
  outputs: Map<number, Output>,
  threads: Thread[],
): Result {
  if (parts.length === 0) throw new Error("리뷰한 부분이 없다");
  const many = parts.length > 1;
  const failed: string[] = [];
  const results = parts.flatMap(({ number, threads: ids }) => {
    const { result: text = "", files = [] } = outputs.get(number) ?? {};
    try {
      const result = parseResult(
        text,
        threads.filter(({ id }) => ids.includes(id)),
      );
      // 다른 부분이 맡은 앞 지적의 상태는 받지 않는다.
      const previous = result.previous.filter(({ id }) => ids.includes(id));
      return [{ ...result, previous, files }];
    } catch (error) {
      const reason = error instanceof Error ? error.message : String(error);
      failed.push(many ? `${number}/${parts.length} 부분: ${reason}` : reason);
      return [];
    }
  });
  if (failed.length > 0) throw new Error(failed.join(" / "));

  const assigned = new Set(parts.flatMap((part) => part.threads));
  const late = threads.filter(({ id }) => !assigned.has(id)).length;
  const files = results.flatMap((result) => result.files);
  const findings = results.map((result) => result.findings);
  const advice = findings.map((list) =>
    list.filter(({ severity }) => !blocks(severity)),
  );
  return {
    late,
    complete: late === 0 && results.every(({ complete }) => complete),
    summary: many
      ? `파일 ${files.length}개를 ${parts.length}번에 나눠 봤습니다.`
      : results[0].summary,
    strengths: inTurn(
      results.map(({ strengths }) => strengths),
      STRENGTHS_SHOWN,
    ),
    findings: [
      ...findings.flat().filter(({ severity }) => blocks(severity)),
      ...inTurn(advice, Infinity)
        .toSorted((a, b) => rank(a) - rank(b))
        .slice(0, ADVICE_SHOWN),
    ],
    previous: results.flatMap(({ previous }) => previous),
    unfinished: results.flatMap((result) =>
      result.complete ? [] : result.files,
    ),
  };
}

const rank = ({ severity }: Finding) => SEVERITIES.indexOf(severity);

/** 부분을 돌아가며 하나씩 골라 상한까지만 남긴다. */
function inTurn<T>(lists: T[][], limit: number): T[] {
  return lists
    .flatMap((list) => list.map((item, turn) => ({ item, turn })))
    .toSorted((a, b) => a.turn - b.turn)
    .slice(0, limit)
    .map(({ item }) => item);
}

function filled(value: unknown): value is string {
  return typeof value === "string" && value.trim() !== "";
}

export type ReviewComment = Spot & { body: string };
type Input = {
  result: Result;
  threads: Thread[];
  last: Mark | null;
  /** 소진으로 앞 지적만 재확인했고, 체크는 별도의 Codex 증거 확인에 달려 있다. */
  priorRecheckOnly?: boolean;
  files: DiffFile[];
  /** PR 제목 */
  title: string;
  head: string;
  /** 지난 리뷰 뒤의 변경만 봤으면 그 범위. 전체를 봤으면 비어 있다. */
  scope: string;
  model: string;
  requested: string;
  risk: boolean;
  /** 재지 못했으면 null */
  size: PrSize | null;
};
export type PrSize = ReturnType<typeof report>;
type Previous = Result["previous"][number] & { thread: Thread };

/** 지적은 줄 댓글로 달고, 달 줄이 없는 것만 본문에 쓴다. */
export function buildReview(input: Input): {
  body: string;
  comments: ReviewComment[];
} {
  const { result, last, size } = input;
  const byId = new Map(input.threads.map((thread) => [thread.id, thread]));
  const previous = result.previous.flatMap((entry) => {
    const thread = byId.get(entry.id);
    return thread ? [{ ...entry, thread }] : [];
  });
  const findings = result.findings.toSorted((a, b) => rank(a) - rank(b));
  // 등급을 읽지 못한 앞 지적은 막는 것으로 센다.
  const left = previous
    .filter(({ status }) => status === "open")
    .map(({ thread }) => gradeOf(thread.body) ?? "P2");
  // 새 댓글로 다시 연 지적은 그 댓글이 이어받는다. 원래 스레드까지 남기면 실행마다 같은 댓글이 늘어난다.
  const settled = previous
    .filter(({ status, thread }) => status !== "open" || thread.resolved)
    .map(({ id }) => id);
  const placed = findings.map((finding) => place(finding, input.files));
  const comments = placed.filter((entry) => typeof entry !== "string");
  const outside = placed.filter((entry) => typeof entry === "string");
  const sections = [
    `## 코드 리뷰 — ${inline(input.title)}`,
    `리뷰 모델: ${plain(input.model)}, ${size ? gradeLine(size) : "PR 크기: 재지 못함"}`,
    plain(result.summary),
    ...(input.scope ? [`${plain(input.scope)}만 봤습니다.`] : []),
    ...(result.complete
      ? []
      : [unfinishedSection(result, input.priorRecheckOnly)]),
    verdict(
      [...findings.map(({ severity }) => severity), ...left],
      result.complete,
    ),
    tally(
      findings.map(({ severity }) => severity),
      left,
    ),
    ...(size?.grade === "D" ? [sizeSection(size)] : []),
    ...previousSection(previous),
    ...(outside.length > 0 ? ["### 줄에 달 수 없는 발견사항", ...outside] : []),
    ...(result.strengths.length > 0
      ? [
          "### 잘 된 점",
          result.strengths
            .slice(0, STRENGTHS_SHOWN)
            .map((text) => `- ${inline(text)}`)
            .join("\n"),
        ]
      : []),
    // 끝까지 못 본 리뷰는 본 커밋을 앞으로 옮기지 않아 다음 실행이 같은 범위를 다시 본다.
    // 확인한 앞 지적은 그대로 남긴다. 버리면 다시 연 지적을 실행마다 또 연다.
    mark({
      reviewed: result.complete ? input.head : (last?.reviewed ?? null),
      requested: result.complete ? input.requested : (last?.requested ?? ""),
      settled: [...(last?.settled ?? []), ...settled],
      ...((result.complete ? input.risk : last?.risk) ? { risk: true } : {}),
    }),
  ];
  return {
    body: sections.filter(Boolean).join("\n\n"),
    comments: [...comments, ...reopened(previous, input.files)],
  };
}

/**
 * 막는 지적은 그 줄이 PR 에 없으면 가까운 줄에 단다. 스레드가 있어야 해결할 때까지 머지를 막는다.
 * 나머지는 그 줄이 없으면 본문에 둘 글을 돌려준다.
 */
function place(finding: Finding, files: DiffFile[]): ReviewComment | string {
  const { severity, path, line } = finding;
  const spot = nearestSpot(files, path, line);
  const exact = spot?.path === path && spot.line === line;
  const where = `\`${(line === null ? path : `${path}:${line}`).replaceAll("`", "")}\``;
  const tags = finding.rules.map((rule) => `[${rule}]`).join("");
  const text = (location: string[]) =>
    comment(severity, inline(finding.title), [
      ...location,
      tags ? labeled(tags, plain(finding.body)) : plain(finding.body),
    ]);
  if (spot && (exact || blocks(severity)))
    return { ...spot, body: text(exact ? [] : [where]) };
  if (blocks(severity)) throw new Error("막는 지적을 달 줄이 PR 에 없다");
  return text([where]);
}

/**
 * 댓글 하나의 글. 끝의 숨은 배지는 머지 도구가 등급을 읽는 표시다. 그 도구는 🟢 를 등급 표시로 알지 못해,
 * 배지가 없으면 P4 를 등급을 모르는 막는 지적으로 읽는다.
 */
function comment(severity: Severity, title: string, rest: string[]): string {
  return [
    `**${LABELS[severity]}**`,
    title,
    ...rest,
    `<!-- ![${severity} Badge] -->`,
  ].join("\n\n");
}

/** 해결로 닫혔지만 코드에 남은 결함은 새 댓글로 다시 연다. 열린 스레드는 이미 머지를 막고 있다. */
function reopened(previous: Previous[], files: DiffFile[]): ReviewComment[] {
  return previous
    .filter(({ status, thread }) => status === "open" && thread.resolved)
    .map(({ note, thread }) => {
      const spot = nearestSpot(files, thread.path, thread.line);
      if (!spot) throw new Error("막는 지적을 달 줄이 PR 에 없다");
      return {
        ...spot,
        body: comment(gradeOf(thread.body) ?? "P2", titleOf(thread), [
          `해결로 닫힌 [앞 지적](${thread.url})이 코드에 남아 있습니다. ${inline(note)}`,
        ]),
      };
    });
}

// 우리가 단 댓글의 첫 줄. 등급은 색이 아니라 글자로 읽는다.
// 지금 모양은 `**🟠 P2 - 말**` 이고, 옛 모양은 `🟠 **P2** 제목` 이다. 옛 등급은 P0 부터 P3 까지였다.
const FIRST_LINE =
  /^(?:\*\*(?:🔴|🟠|🟡|🟢|⚪) P([1-5]) - .*\*\*|(?:🔴|🟠|🟡) \*\*P([0-3])\*\*(.*))$/u;

export function gradeOf(body: string): Severity | null {
  const [, now, old] = FIRST_LINE.exec(body.split("\n")[0].trim()) ?? [];
  const grade = now ?? old;
  if (!grade) return null;
  return grade === "0" ? "P1" : (`P${grade}` as Severity);
}

/** 이미 이스케이프한 글이라 그대로 쓴다. 제목이 없는 옛 댓글은 파일 이름으로 보인다. */
function titleOf({ body, path }: Thread): string {
  const [first, ...rest] = body.split("\n");
  const [, now, , old] = FIRST_LINE.exec(first.trim()) ?? [];
  const title = now ? rest.find((line) => line.trim()) : old;
  return title?.trim() || inline(path);
}

/** 닫힌 P3 이하는 고칠지를 작성자가 정한 것이라 다시 확인하지 않는다. */
export function needsCheck({
  body,
  resolved,
}: Pick<Thread, "body" | "resolved">): boolean {
  return !resolved || blocks(gradeOf(body) ?? "P2");
}

/** 머지 판단은 모델에게 묻지 않고 건수로 정한다. 덜 본 리뷰라도 이미 찾은 P1 은 고쳐야 한다. */
function verdict(severities: Severity[], complete: boolean): string {
  const count = (grade: Severity) =>
    severities.filter((severity) => severity === grade).length;
  if (count("P1")) return `**머지 전 반영 필요** — P1 ${count("P1")}건`;
  if (!complete) return "**판단 보류** — 볼 범위를 끝까지 보지 못함";
  if (count("P2")) return `**반영 후 머지 권장** — P2 ${count("P2")}건`;
  return "**머지 가능** — P1·P2 없음";
}

/** 첫 칸을 등급으로 시작하지 않는다. 머지 도구가 등급으로 시작하는 줄을 지적으로 읽는다. */
function tally(now: Severity[], left: Severity[]): string {
  const row = (name: string, severities: Severity[]) => [
    name,
    ...SEVERITIES.map((grade) => {
      const count = severities.filter((severity) => severity === grade).length;
      return count > 0 ? `**${count}**` : "0";
    }),
  ];
  return table(
    ["등급", ...SEVERITIES.map((grade) => LABELS[grade].split(" - ")[0])],
    [
      row("이번 지적", now),
      ...(left.length > 0 ? [row("남은 앞 지적", left)] : []),
    ],
  );
}

function unfinishedSection(
  { unfinished: files, late }: Result,
  priorRecheckOnly = false,
): string {
  const text = [
    priorRecheckOnly
      ? "⚠️ 볼 범위를 끝까지 보지 못했습니다. 체크 결과는 현재 커밋의 Codex 리뷰 완료와 스레드 확인에 따릅니다."
      : "⚠️ 볼 범위를 끝까지 보지 못했습니다. 체크를 실패로 두고 다음 실행이 다시 봅니다.",
    ...(late > 0
      ? [`리뷰를 시작한 뒤 생긴 앞 지적 ${late}건은 확인하지 않았습니다.`]
      : []),
  ].join(" ");
  if (files.length === 0) return text;
  const list = files.map((file) => `- ${inline(`\`${file}\``)}`).join("\n");
  return `${text}\n\n${folded(`끝까지 보지 못한 부분의 파일 ${files.length}개`, list)}`;
}

/** 크기는 결함이 아니라 지적으로 세지 않는다. D 일 때만 넘은 기준과 나눌 경계 후보를 보인다. */
function sizeSection(size: PrSize): string {
  // 계획서 후보가 많아도 폴더 후보가 잘리지 않게 폴더를 먼저 보인다.
  const candidates = candidateLines({
    split_candidates: size.split_candidates.toSorted(
      (a, b) => Number(b.kind === "area") - Number(a.kind === "area"),
    ),
  });
  const hidden = candidates.length - CANDIDATES_SHOWN;
  return [
    `PR 크기가 D 입니다. 넘은 기준: ${size.over.join(", ")}`,
    mergeFirstLine(size),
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
  ]
    .filter(Boolean)
    .join("\n\n");
}

function previousSection(previous: Previous[]): string[] {
  if (previous.length === 0) return [];
  const list = previous.map(
    ({ status, note, thread }) =>
      `- ${STATUS[status]}: [${titleOf(thread)}](${thread.url}) ${inline(note)}`,
  );
  return [
    folded(`앞 지적 ${previous.length}건을 확인한 결과`, list.join("\n")),
  ];
}

function mark(value: Mark): string {
  return `<!-- claude-review ${JSON.stringify(value)} -->`;
}

/** 본문 맨 끝의 기록만 읽는다. */
export function readMark(body: string): Mark | null {
  const match =
    /<!-- claude-review (\{"reviewed":(?:"[0-9a-f]{40}"|null),"requested":"[\w.-]*","settled":\[[\d,]*\](?:,"risk":true)?\}) -->\s*$/.exec(
      body,
    );
  return match ? (JSON.parse(match[1]) as Mark) : null;
}
