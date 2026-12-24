// 모델이 낸 JSON 을 검사하고 GitHub 리뷰 한 건으로 바꾼다. 네트워크를 쓰지 않는다.
import { nearestSpot, type DiffFile, type Spot } from "./review-range.ts";

export const SEVERITIES = ["P0", "P1", "P2", "P3"] as const;
export type Severity = (typeof SEVERITIES)[number];
export type Finding = {
  severity: Severity;
  path: string;
  line: number | null;
  rules: string[];
  problem: string;
  fix: string;
};
export type PreviousStatus = "fixed" | "answered" | "open";
export type Result = {
  complete: boolean;
  summary: string;
  findings: Finding[];
  previous: { id: number; status: PreviousStatus; note: string }[];
};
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
  fixed: "반영됨",
  answered: "답글의 근거를 확인함",
  open: "남아 있음",
};

// claude_args 는 작은따옴표로 감싸 넘기므로 설명에 작은따옴표를 쓰지 않는다.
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
          rules: {
            type: "array",
            items: { type: "string", pattern: "^rule-[0-9]+$" },
          },
          problem: { type: "string", description: "문제와 실패하는 상황" },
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
  return value;
}

export type ReviewComment = Spot & { body: string };

/** 막는 지적은 줄 댓글로, P3 은 본문에 둔다. 줄 댓글은 해결할 때까지 머지를 막기 때문이다. */
export function buildReview(input: {
  result: Result;
  threads: Thread[];
  last: Mark | null;
  files: DiffFile[];
  head: string;
  scope: string;
  model: string;
  requested: string;
}): { body: string; comments: ReviewComment[] } {
  const { result, threads, files, last } = input;
  const byId = new Map(threads.map((thread) => [thread.id, thread]));
  const previous = result.previous.flatMap((entry) => {
    const thread = byId.get(entry.id);
    return thread ? [{ ...entry, thread }] : [];
  });
  const comments: ReviewComment[] = [];
  const attach = (
    path: string,
    line: number | null,
    render: (moved: boolean) => string,
  ) => {
    const spot = nearestSpot(files, path, line);
    if (!spot) throw new Error("막는 지적을 달 줄이 PR 에 없다");
    comments.push({
      ...spot,
      body: render(spot.path !== path || spot.line !== line),
    });
  };

  const blocking = result.findings.filter(({ severity }) => severity !== "P3");
  const advice = result.findings.filter(({ severity }) => severity === "P3");
  for (const finding of blocking) {
    attach(finding.path, finding.line, (moved) =>
      [
        BADGES[finding.severity],
        ...(moved ? [`**위치**: \`${location(finding)}\``] : []),
        `**문제**: ${described(finding)}`,
        `**수정**: ${plain(finding.fix)}`,
      ].join("\n\n"),
    );
  }
  // 해결로 닫혔지만 코드에 남은 결함은 새 댓글로 다시 연다. 열린 스레드는 이미 머지를 막고 있다.
  for (const { status, note, thread } of previous) {
    if (status !== "open" || !thread.resolved) continue;
    // 등급은 색이 아니라 글자로 읽는다. 표시의 색이 바뀌기 전에 달린 지적도 지금 표시로 다시 연다.
    const first = thread.body.split("\n")[0];
    const severity = SEVERITIES.find((grade) => first.includes(`**${grade}**`));
    const badge = severity ? BADGES[severity] : first;
    attach(
      thread.path,
      thread.line,
      () =>
        `${badge}\n\n**문제**: 해결로 닫힌 [앞 지적](${thread.url})이 코드에 남아 있다. ${plain(note)}`,
    );
  }

  const counts = SEVERITIES.map(
    (severity) =>
      `${severity} ${result.findings.filter((finding) => finding.severity === severity).length}건`,
  ).join(", ");
  // 새 댓글로 다시 연 지적은 그 댓글이 이어받는다. 원래 스레드까지 남기면 실행마다 같은 댓글이 늘어난다.
  const settled = previous
    .filter(({ status, thread }) => status !== "open" || thread.resolved)
    .map(({ id }) => id);
  const sections = [
    `**Claude 리뷰**: ${counts}`,
    plain(result.summary),
    ...(result.complete
      ? []
      : [
          "⚠️ 볼 범위를 끝까지 보지 못했다. 체크를 실패로 두고 다음 실행이 다시 본다.",
        ]),
    ...(previous.length > 0
      ? [
          [
            "앞 지적",
            "",
            ...previous.map(
              ({ status, note, thread }) =>
                `- [${thread.path}](${thread.url}): ${STATUS[status]}. ${plain(note)}`,
            ),
          ].join("\n"),
        ]
      : []),
    ...advice.map(
      (finding) =>
        `${BADGES.P3} \`${location(finding)}\`\n\n${described(finding)}\n\n**수정**: ${plain(finding.fix)}`,
    ),
    `<sub>범위: ${input.scope}. 모델: ${plain(input.model)}</sub>`,
    // 끝까지 못 본 리뷰는 본 커밋을 앞으로 옮기지 않아 다음 실행이 같은 범위를 다시 본다.
    // 확인한 앞 지적은 그대로 남긴다. 버리면 다시 연 지적을 실행마다 또 연다.
    mark({
      reviewed: result.complete ? input.head : (last?.reviewed ?? null),
      requested: result.complete ? input.requested : (last?.requested ?? ""),
      settled: [...(last?.settled ?? []), ...settled],
    }),
  ];
  return { body: sections.join("\n\n"), comments };
}

function location({ path, line }: Finding): string {
  return (line === null ? path : `${path}:${line}`).replaceAll("`", "");
}

function described({ rules, problem }: Finding): string {
  const tags = rules.map((rule) => `[${rule}]`).join("");
  return tags ? `${tags} ${plain(problem)}` : plain(problem);
}

/** 모델이 쓴 글이 사람을 부르거나 숨은 기록을 흉내 내지 못하게 한다. 백틱 안은 GitHub 가 부르지 않아 그대로 둔다. */
export function plain(text: string): string {
  return text
    .trim()
    .split(/(```[\s\S]*?```|`[^`\n]*`)/)
    .map((part, index) =>
      index % 2 === 1 ? part : part.replace(/@(?=[A-Za-z0-9])/g, "@\u200b"),
    )
    .join("")
    .replaceAll("<!--", "&lt;!--");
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
