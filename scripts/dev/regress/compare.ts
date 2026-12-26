// 결과 둘에 모두 있는 문항만 견주는 보고를 쓴다. 문항이 다른 두 실행의 합계를 그대로 견주면 문항이 바뀐 것과 품질이 바뀐 것을 가르지 못한다.
// 보고에는 답 전체가 들어가므로 결과 자리(RESULT_ROOT) 아래에만 쓴다.
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";

import { pickAnswers, readAnswers, type PassedAnswer } from "./answers.ts";
import { cellKey, type Cell } from "./cells.ts";
import { RegressError } from "./error.ts";
import { RESULT_ROOT, type RunRecord } from "./record.ts";

/** 실행기가 적은 `(실행)`, `(칸 없음)` 은 문항이 아니라 돌지 못한 기록이다. */
const isQuestion = (cell: Cell) => !cell.question.startsWith("(");

/** 표 칸을 깨지 않게 한다. */
const text = (value: string) =>
  value.replaceAll("|", "\\|").replaceAll(/\s*\n\s*/g, " ");
const signed = (value: number) => (value > 0 ? `+${value}` : `${value}`);
/** 반복 횟수가 달라도 견줄 수 있게 한 번 돈 값으로 나눈다. */
const each = (sum: number, runs: number) =>
  runs === 0 ? null : Math.round((sum / runs) * 10) / 10;
const change = (
  before: number | null,
  after: number | null,
  unit: string,
): string =>
  before === null || after === null
    ? `${before === null ? "-" : before + unit} → ${after === null ? "-" : after + unit}`
    : `${before}${unit} → ${after}${unit} (${signed(Math.round((after - before) * 10) / 10)})`;

/** 모델 사용량을 남기지 않은 칸(사람 계정 칸)의 도구 수는 0 이 아니라 모르는 값이다. */
const measured = (cell: Cell) => cell.executions > 0;
const tools = (cell: Cell) =>
  measured(cell) ? each(cell.toolCalls, cell.runs) : null;

type Pair = { before: Cell; after: Cell };

export type Matched = {
  common: Pair[];
  onlyBefore: Cell[];
  onlyAfter: Cell[];
};

/** 시나리오와 문항 이름이 같은 칸끼리 짝짓는다. */
export function matchCells(before: Cell[], after: Cell[]): Matched {
  const old = new Map(
    before.filter(isQuestion).map((cell) => [cellKey(cell), cell]),
  );
  const now = after.filter(isQuestion);
  const keys = new Set(now.map(cellKey));
  return {
    common: now.flatMap((cell) => {
      const found = old.get(cellKey(cell));
      return found ? [{ before: found, after: cell }] : [];
    }),
    onlyBefore: [...old.values()].filter((cell) => !keys.has(cellKey(cell))),
    onlyAfter: now.filter((cell) => !old.has(cellKey(cell))),
  };
}

const sum = (cells: Cell[], pick: (cell: Cell) => number) =>
  cells.reduce((total, cell) => total + pick(cell), 0);

function row(
  name: string,
  before: Cell[],
  after: Cell[],
  tool: [number | null, number | null],
): string {
  const side = (cells: Cell[]) => ({
    passed: sum(cells, (cell) => cell.passed),
    runs: sum(cells, (cell) => cell.runs),
    errored: sum(cells, (cell) => cell.errored ?? 0),
    elapsed: sum(cells, (cell) => cell.elapsedMs) / 1000,
  });
  const [a, b] = [side(before), side(after)];
  return `| ${text(name)} | ${a.passed}/${a.runs} → ${b.passed}/${b.runs} | ${signed(b.passed - a.passed)}${a.runs === b.runs ? "" : " (반복 수 다름)"} | ${a.errored} → ${b.errored} | ${change(...tool, "")} | ${change(each(a.elapsed, a.runs), each(b.elapsed, b.runs), "초")} |`;
}

/** 답의 글에 든 ``` 보다 긴 울타리로 감싸, 답의 마크다운이 보고의 절을 깨지 않게 한다. */
function fenced(content: string): string[] {
  const longest = Math.max(
    2,
    ...[...content.matchAll(/`+/g)].map((match) => match[0].length),
  );
  const fence = "`".repeat(longest + 1);
  return [`${fence}text`, content, fence];
}

/** `SYSTEM` 은 서버가 대화에 적은 알림이다. 사람이 물은 글로 읽지 않게 가른다. */
const SPEAKER: Record<string, string> = {
  USER: "질문",
  ASSISTANT: "답",
  SYSTEM: "알림",
};

function answerSection(answer: PassedAnswer): string[] {
  return [
    `### ${cellKey(answer)} (${answer.round}번째 반복)`,
    "",
    ...(answer.settled
      ? []
      : [
          "서버가 대화를 지우기 전에 마지막으로 읽은 글이다. 그 뒤에 더해진 글이 있으면 빠져 있다.",
          "",
        ]),
    ...answer.messages.flatMap(({ role, content }) => [
      `${SPEAKER[role] ?? role}:`,
      "",
      ...fenced(content ?? ""),
      "",
    ]),
  ];
}

/** 두 실행을 견준 보고다. 답은 뒤 실행에서 통과한 것만 문항마다 하나씩 싣는다. */
export function renderCompare(
  before: RunRecord,
  after: RunRecord,
  answers: PassedAnswer[],
): string {
  const { common, onlyBefore, onlyAfter } = matchCells(
    before.cells,
    after.cells,
  );
  const about = (name: string, record: RunRecord) =>
    `- ${name}: ${record.startedAt}, commit ${record.commit.slice(0, 12)}, 모델 ${[...new Set(record.cells.flatMap((cell) => cell.models))].join(", ") || "모름"}${record.stopped ? ". 중간에 멈춘 실행이다" : ""}`;
  const lines = [
    "# 같은 문항끼리 비교",
    "",
    about("앞", before),
    about("뒤", after),
    "",
    `## 두 실행에 모두 있는 문항 ${common.length}개`,
    "",
  ];
  if (common.length === 0) lines.push("견줄 문항이 없다.");
  else {
    // 도구 수는 양쪽에서 모두 잰 문항만 더한다
    const both = common.filter(
      (pair) => measured(pair.before) && measured(pair.after),
    );
    const mean = (side: keyof Pair) => {
      const cells = both.map((pair) => pair[side]);
      return each(
        sum(cells, (cell) => cell.toolCalls),
        sum(cells, (cell) => cell.runs),
      );
    };
    lines.push(
      "도구 호출과 걸린 시간은 한 번 돈 평균이다.",
      "",
      "| 문항 | 통과 | 통과 변화 | 실행 실패 | 도구 호출 | 걸린 시간 |",
      "| --- | --- | --- | --- | --- | --- |",
      ...common.map((pair) =>
        row(
          cellKey(pair.after),
          [pair.before],
          [pair.after],
          [tools(pair.before), tools(pair.after)],
        ),
      ),
      row(
        "합계",
        common.map((pair) => pair.before),
        common.map((pair) => pair.after),
        [mean("before"), mean("after")],
      ),
    );
  }
  for (const [name, cells] of [
    ["앞 실행에만 있는 문항", onlyBefore],
    ["뒤 실행에만 있는 문항", onlyAfter],
  ] as const)
    if (cells.length > 0)
      lines.push(
        "",
        `## ${name} ${cells.length}개`,
        "",
        "합계에 넣지 않았다.",
        "",
        ...cells.map(
          (cell) => `- ${cellKey(cell)}: ${cell.passed}/${cell.runs} 통과`,
        ),
      );
  const broken = [
    ...before.cells.map((cell) => ({ side: "앞", cell })),
    ...after.cells.map((cell) => ({ side: "뒤", cell })),
  ].filter(({ cell }) => !isQuestion(cell));
  if (broken.length > 0)
    lines.push(
      "",
      "## 문항을 판정하지 못한 실행",
      "",
      "합계에 넣지 않았다.",
      "",
      ...broken.map(
        ({ side, cell }) =>
          `- ${side} ${cellKey(cell)}: ${text(cell.failures.join(" / "))}`,
      ),
    );

  const picked = pickAnswers(answers);
  const passed = after.cells.filter(
    (cell) => isQuestion(cell) && cell.passed > 0,
  );
  const missing = passed.filter((cell) => !picked.has(cellKey(cell)));
  lines.push(
    "",
    "## 통과한 답 읽어 보기",
    "",
    "뒤 실행에서 통과한 답을 문항마다 하나씩 골랐다. 자동 판정이 틀린 답을 통과시켰는지 읽어 본다.",
    "",
  );
  for (const cell of passed) {
    const answer = picked.get(cellKey(cell));
    if (answer) lines.push(...answerSection(answer));
  }
  if (missing.length > 0)
    lines.push(
      "통과했지만 답을 모으지 못한 문항이다. 답을 남기기 전의 결과이거나, 사람 계정 칸이거나, 읽기 전에 대화가 지워졌다.",
      "",
      ...missing.map((cell) => `- ${cellKey(cell)}`),
    );
  return lines.join("\n").trimEnd() + "\n";
}

/** 결과 폴더의 이름이나 경로, `result.json` 의 경로를 받아 그 폴더를 준다. */
function resultDir(value: string): string {
  const named = join(RESULT_ROOT, value);
  const found = existsSync(named) ? named : resolve(value);
  const dir = basename(found) === "result.json" ? dirname(found) : found;
  if (!existsSync(join(dir, "result.json")))
    throw new RegressError(`${value}: result.json 이 없다`);
  return dir;
}

/** 두 결과를 견준 보고를 결과 자리의 `compare/` 에 쓰고 그 경로를 준다. */
export function compareResults(names: string[]): string {
  if (names.length !== 2)
    throw new RegressError("compare 에는 앞 결과와 뒤 결과 둘을 준다");
  const [before, after] = names.map(resultDir);
  const read = (dir: string) =>
    JSON.parse(readFileSync(join(dir, "result.json"), "utf-8")) as RunRecord;
  const report = renderCompare(read(before), read(after), readAnswers(after));
  const dir = join(RESULT_ROOT, "compare");
  mkdirSync(dir, { recursive: true });
  const file = join(dir, `${basename(before)}--${basename(after)}.md`);
  writeFileSync(file, report, { mode: 0o600 });
  return file;
}
