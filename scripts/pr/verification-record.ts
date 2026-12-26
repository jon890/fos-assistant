#!/usr/bin/env node
// 위험 라벨이 붙은 Ready PR 의 본문에 로컬 실제 검증을 한 기록이 있는지 본다. 없으면 종료 코드가 1 이다.
//
//   node scripts/pr/verification-record.ts   GITHUB_REPOSITORY, PR_NUMBER, GH_TOKEN 을 읽는다
//
// ci.yml 의 quality 가 부른다. 다시 돌린 실행의 이벤트에는 옛 라벨과 본문이 남아 있어 지금 PR 을 조회한다.
// 본문은 밖에서 온 글이다. 셸에 넘기지 않고, 로그에도 옮기지 않는다.
// 글의 내용이 맞는지는 사람과 독립 verify 가 본다. 여기서는 자리만 있거나 아직 돌리지 않은 것만 거른다.
import { realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { githubApi } from "../ci/browser-ci.mjs";

export const SECTION = "로컬 실제 검증";
export const RISK_LABELS = ["위험:금융", "위험:보안"];

export type Pull = {
  body: string | null;
  draft: boolean;
  labels: { name: string }[];
};
export type Verdict = { pass: boolean; reason: string };

/** 제목에 「로컬 실제 검증」 이 든 절의 줄들. 같은 단계나 더 큰 제목에서 끝난다. 코드 블록 안의 # 은 제목이 아니다. */
export function sections(body: string): string[][] {
  const found: string[][] = [];
  let level = 0;
  let fence = "";
  for (const line of body
    .replace(/<!--[\s\S]*?(?:-->|$)/g, "")
    .split(/\r?\n/)) {
    const mark = /^ {0,3}(`{3,}|~{3,})/.exec(line)?.[1] ?? "";
    if (mark && (!fence || mark.startsWith(fence))) {
      fence = fence ? "" : mark;
      continue;
    }
    const heading = fence ? null : /^ {0,3}(#{1,6})\s+(.*)$/.exec(line);
    if (heading && (level === 0 || heading[1].length <= level)) {
      level = heading[2].includes(SECTION) ? heading[1].length : 0;
      if (level > 0) found.push([]);
    } else if (level > 0) found.at(-1)!.push(line);
  }
  return found;
}

// 앞으로 할 일이거나 아직 하지 않았다는 글이다.
const PENDING =
  /아직|남음|미실행|미정|예정|도는 중|진행 ?중|돌리는 중|돌리기 전|TODO|TBD|(?:돌리|실행하|확인하|검증하|끝나)지 (?:않|못)|(?:^|\s)하지 (?:않|못)|(?:머지|배포)(?:한|하고)? ?(?:뒤|전|후)/i;
// 돌린 결과를 적은 글이다. 앞으로 할 일과 한 줄에 섞여 있으면 결과를 앞세운다.
const RESULT =
  /(?<!\d)[1-9]\d*\s*\/\s*[1-9]\d*(?!\d)|(?:(?:통과|성공|실패|확인)했|돌렸)(?!는지|을)|^(?:통과|성공|실패)$/;
// 돌린 횟수와 통과 횟수를 두 칸에 나눠 적은 표의 칸이다.
const COUNT = /^\d+\s*(?:번|회)?$/;
// 0/3 은 아직 돌리지 않은 칸에 미리 적어 두는 꼴이라 빈 칸으로 본다.
const EMPTY = /^(?:[-–—.…?]*|0\s*\/\s*\d+|없음|\(.*\)|\[.*\]|<.*>)$/;

const letters = (text: string) => (text.match(/[\p{L}\p{N}]/gu) ?? []).length;

/** 목록 표시와 강조를 뗀 한 줄. */
const bare = (line: string) =>
  line
    .replace(/^\s*(?:>\s*)*(?:(?:[-*+]|\d+[.)])\s+)?(?:\[[ xX]\]\s*)?/, "")
    .replace(/[*_`]/g, "")
    .trim();

// cells 는 표의 줄일 때만 있다.
type Entry = { text: string; cells: string[] };
/** 표의 머리와 구분선, 제목, 작성 표시를 뺀 글. */
function entries(lines: string[]): Entry[] {
  const separator = /^\s*\|?(?:\s*:?-+:?\s*\|)+(?:\s*:?-+:?\s*)?$/;
  return lines.flatMap((line, at) => {
    if (
      !line.trim() ||
      separator.test(line) ||
      separator.test(lines[at + 1] ?? "") ||
      /^\s*(?:#{1,6}\s|(?:-{3,}|\*{3,}|_{3,})\s*$)/.test(line) ||
      /Generated (?:with|by) \[Claude Code\]/.test(line)
    )
      return [];
    const cells = /^\s*\|/.test(line)
      ? line
          .trim()
          .replace(/^\||\|$/g, "")
          .split("|")
          .map(bare)
      : [];
    return [{ text: cells.length > 0 ? cells.join(" ") : bare(line), cells }];
  });
}

function judgeSection(lines: string[]): Verdict {
  const all = entries(lines);
  const text = all.map((entry) => entry.text).join(" ");
  const exempt = /^해당\s*(?:없음|없다|없습니다)/.exec(text);
  if (exempt) {
    // `해당 없음 (까닭)` 처럼 자리만 남긴 틀은 까닭으로 보지 않는다.
    const why = text
      .slice(exempt[0].length)
      .replace(/까닭|이유|작성|적는다|적기/g, "");
    return letters(why) >= 5
      ? { pass: true, reason: "해당 없음과 그 까닭이 있다" }
      : { pass: false, reason: "「해당 없음」 의 까닭이 없다" };
  }
  const isPending = ({ text, cells }: Entry) =>
    cells.length === 0
      ? PENDING.test(text)
      : // 표에서는 짧은 칸만 상태로 읽는다. 긴 칸은 돌린 상황의 설명이다.
        cells.some((cell) => letters(cell) <= 12 && PENDING.test(cell));
  const hasResult = (entry: Entry) => {
    if ([entry.text, ...entry.cells].some((part) => RESULT.test(part)))
      return true;
    const counts = entry.cells.slice(1).filter((cell) => COUNT.test(cell));
    return (
      counts.length >= 2 && parseInt(counts[0], 10) > 0 && !isPending(entry)
    );
  };
  const filled = all.filter((entry) => {
    if (hasResult(entry)) return true;
    if (isPending(entry)) return false;
    // 결과 칸을 비워 둔 표의 줄은 돌릴 칸의 이름만 적은 것이다.
    if (entry.cells.slice(1).some((cell) => EMPTY.test(cell))) return false;
    return !EMPTY.test(entry.text) && letters(entry.text) > 0;
  });
  if (filled.length === 0)
    return { pass: false, reason: "비었거나 아직 돌리지 않은 칸만 있다" };
  // 「아직 돌리지 않음」 아래에 돌릴 칸만 늘어놓은 글이다.
  if (all.some(isPending) && !filled.some(hasResult))
    return { pass: false, reason: "돌릴 칸만 있고 돌린 결과가 없다" };
  return { pass: true, reason: "돌린 기록이 있다" };
}

export function judge({ body, draft, labels }: Pull): Verdict {
  const risks = labels
    .map(({ name }) => name)
    .filter((name) => RISK_LABELS.includes(name));
  if (risks.length === 0)
    return { pass: true, reason: `${RISK_LABELS.join(", ")} 라벨이 없다` };
  if (draft) return { pass: true, reason: "Draft 라 아직 보지 않는다" };
  const verdicts = sections(body ?? "").map(judgeSection);
  return (
    verdicts.find(({ pass }) => pass) ??
    verdicts[0] ?? { pass: false, reason: `본문에 「${SECTION}」 절이 없다` }
  );
}

async function main(): Promise<void> {
  const repository = process.env.GITHUB_REPOSITORY ?? "";
  const number = process.env.PR_NUMBER ?? "";
  if (!repository || !/^[1-9]\d*$/.test(number))
    throw new Error("GITHUB_REPOSITORY 와 PR_NUMBER 가 있어야 한다");
  const pull = (await githubApi(process.env.GH_TOKEN)(
    "GET",
    `repos/${repository}/pulls/${number}`,
  )) as Pull;
  const { pass, reason } = judge(pull);
  if (pass) {
    console.log(`통과: ${reason}`);
    return;
  }
  console.log(
    `::error title=${SECTION}::${reason}. 결제나 보안을 바꾸는 PR 은 본문의 「${SECTION}」 절에 돌린 칸, 쓴 모델, 반복 횟수와 통과 횟수를 적는다. 화면이나 모델이 걸리지 않으면 「해당 없음」 과 까닭을 적는다. 본문을 고치면 다시 검사한다.`,
  );
  process.exitCode = 1;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
