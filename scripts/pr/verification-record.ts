#!/usr/bin/env node
// 위험 라벨이 붙은 Ready PR 의 본문에 로컬 실제 검증을 한 기록이 있는지 본다. 없으면 종료 코드가 1 이다.
//
//   node scripts/pr/verification-record.ts   GITHUB_REPOSITORY, PR_NUMBER, GH_TOKEN 을 읽는다
//
// ci.yml 의 quality 가 부르고, ci-pr-requests.yml 이 고치기 전과 뒤의 본문을 judge 로 비교한다. 다시 돌린 실행의 이벤트에는 옛 라벨과 본문이 남아 있어 지금 PR 을 조회한다.
// 본문은 밖에서 온 글이다. 셸에 넘기지 않고, 로그에도 옮기지 않는다.
// 글의 뜻은 해석하지 않는다. 통과 횟수나 「해당 없음」 의 까닭이 있는지만 보고, 내용이 맞는지는 사람과 독립 verify 가 본다.
import { realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { githubApi } from "../ci/browser/browser-ci.mjs";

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

// `3/3 통과` 로 적은 글이나 칸 전체가 `3/3` 인 표다. 0/3 은 통과한 적이 없고, `12/26 배포` 는 날짜다.
// 날짜로 끝난 줄과 다음 줄의 「통과」 를 잇지 않게 한 줄 안에서만 찾는다.
const PASS_COUNT =
  /(?<![\d/])[1-9]\d*[ \t]*\/[ \t]*[1-9]\d*[ \t]*통과|^[ \t]*\|.*(?<=\|)[ \t]*[1-9]\d*[ \t]*\/[ \t]*[1-9]\d*[ \t]*(?:\||$)/m;
// 절의 첫 줄이 「해당 없음」 으로 시작할 때만 절 전체의 면제다. 표의 칸이나 다른 줄의 말은 그 칸만의 것이다.
const EXEMPT = /^\s*(?:[-+]\s+)?해당\s*없(?:음|다|습니다)(.*)/;

function judgeSection(lines: string[]): Verdict {
  const text = lines.join("\n").replace(/[*_`]/g, "");
  if (PASS_COUNT.test(text)) return { pass: true, reason: "통과 횟수가 있다" };
  const exempt = EXEMPT.exec(text);
  if (!exempt)
    return {
      pass: false,
      reason: "통과 횟수가 없고 첫 줄이 「해당 없음」 도 아니다",
    };
  // `해당 없음 (까닭)` 처럼 자리만 남긴 글은 다섯 글자가 안 된다.
  const why = exempt[1].match(/[\p{L}\p{N}]/gu) ?? [];
  return why.length >= 5
    ? { pass: true, reason: "해당 없음과 그 까닭이 있다" }
    : { pass: false, reason: "「해당 없음」 과 같은 줄에 까닭이 없다" };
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
    `::error title=${SECTION}::${reason}. 본문의 「${SECTION}」 절에 통과 횟수를 적거나, 첫 줄에 「해당 없음」 과 까닭을 적는다. 예: 「결제 승인 3/3 통과」 또는 「해당 없음. 로그 문구만 바꿨다」. 본문을 고치면 다시 검사한다.`,
  );
  process.exitCode = 1;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
