#!/usr/bin/env node
// 코드 규칙: rule-42. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// 새 소스 파일은 상한을 넘지 못하고, 이미 넘은 파일은 기준 파일에 적힌 줄 수보다 커지지 못한다.
//
//   node scripts/checks/check-file-length.ts           검사한다. 위반이 있으면 1 로 끝난다. 기준보다 줄어든 파일은 `알림:` 만 낸다.
//   node scripts/checks/check-file-length.ts --update  기준 파일을 지금 줄 수로 다시 만들고, 늘거나 새로 들어간 줄을 보인다.
//
// 기준 파일은 파일마다 한 줄이라 늘어난 값이 diff 에 그대로 드러난다. 머지 충돌이 나면 --update 로 다시 만든다.
// `--root <폴더>` 는 테스트가 다른 저장소를 검사할 때 쓴다.
import { execFileSync } from "node:child_process";
import { lstatSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { lineCount } from "./check-doc-length.mjs";

/** 새 소스 파일의 줄 수 상한이다. 빈 줄과 주석도 센다. */
export const LIMIT = 500;
/** 상한을 넘은 파일마다 얼린 줄 수를 적은 기준 파일이다. */
export const BASELINE = "scripts/checks/file-length-baseline.json";

const COMMAND = "node scripts/checks/check-file-length.ts --update";
export const HELP = [
  "빈 줄이나 주석을 지워 줄 수를 맞추지 않는다. 그것은 고친 것이 아니다(docs/code-rules/rule-42.md).",
  `파일을 옮기기만 했거나 main 을 합쳐 기준이 어긋났으면 \`${COMMAND}\` 로 기준을 다시 만들고, 늘어난 줄의 까닭을 커밋과 PR 본문에 적는다.`,
].join("\n");

const SOURCE = /\.(?:java|kts?|[cm]?[jt]sx?|py|sh|swift)$/;
const TEST =
  /(?:^|\/)(?:test|tests|testFixtures|fixtures)\/|\.(?:test|spec)\.[cm]?[jt]sx?$/;
/** 사람이 나눌 수 없는 파일이다. 생성된 파일과 데이터만 담은 파일만 까닭과 함께 더한다. */
const EXEMPT = new Set([
  // 토스증권 API 명세에서 생성한다.
  "connectors/tossinvest/src/api-contract-generated.ts",
  // HTML 엔터티의 글자 표다.
  "connectors/gmail/src/html-entities.ts",
]);

type Baseline = Record<string, number>;

/** 줄 수를 보는 소스 파일인지다. 테스트와 생성된 파일, 데이터만 담은 파일은 뺀다. */
export function isLimited(file: string): boolean {
  return SOURCE.test(file) && !TEST.test(file) && !EXEMPT.has(file);
}

/** 작업 트리의 소스 파일마다 줄 수다. 추적하지 않은 새 파일도 넣고 .gitignore 에 든 파일은 뺀다. */
function countLines(root: string): Map<string, number> {
  const output = execFileSync(
    "git",
    ["ls-files", "-z", "--cached", "--others", "--exclude-standard"],
    { cwd: root, encoding: "utf8", maxBuffer: 64 * 1024 * 1024 },
  );
  const counts = new Map<string, number>();
  // 충돌한 파일은 단계마다 한 번씩 나오므로 겹친 경로를 합친다.
  for (const file of [...new Set(output.split("\0"))].sort()) {
    if (!isLimited(file)) continue;
    const path = join(root, file);
    if (!lstatSync(path, { throwIfNoEntry: false })?.isFile()) continue;
    counts.set(file, lineCount(readFileSync(path, "utf8")));
  }
  return counts;
}

function readBaseline(root: string): Baseline {
  try {
    return JSON.parse(readFileSync(join(root, BASELINE), "utf8")) as Baseline;
  } catch (error) {
    throw new Error(
      `기준 파일을 읽지 못했다: ${BASELINE}. 머지 충돌이면 \`${COMMAND}\` 로 다시 만든다.`,
      { cause: error },
    );
  }
}

export function checkFileLengths(root: string) {
  const baseline = readBaseline(root);
  const counts = countLines(root);
  const errors: string[] = [];
  const notices: string[] = [];
  for (const [file, count] of counts) {
    const limit = Math.max(baseline[file] ?? LIMIT, LIMIT);
    if (count > limit)
      errors.push(
        `${file}: 지금 ${count}줄, 상한 ${limit}줄. 역할 하나를 새 타입(화면은 컴포넌트, 스크립트는 모듈)으로 뗀다.`,
      );
  }
  for (const [file, frozen] of Object.entries(baseline)) {
    const count = counts.get(file);
    if (count === undefined)
      notices.push(
        `${file}: 기준에만 있고 검사할 파일이 없다. \`${COMMAND}\` 로 기준에서 뺀다.`,
      );
    else if (count <= LIMIT)
      notices.push(
        `${file}: 기준 ${frozen}줄, 지금 ${count}줄. \`${COMMAND}\` 로 기준에서 뺀다.`,
      );
    else if (count < frozen)
      notices.push(
        `${file}: 기준 ${frozen}줄, 지금 ${count}줄. \`${COMMAND}\` 로 기준을 줄인다.`,
      );
  }
  return { errors, notices, checked: counts.size };
}

/** 기준 파일을 지금 줄 수로 다시 만들고, 늘거나 새로 들어간 줄을 돌려준다. 옛 기준을 읽지 못하면 null 이다. */
export function updateBaseline(root: string): string[] | null {
  let before: Baseline | null;
  try {
    before = readBaseline(root);
  } catch {
    before = null;
  }
  const over = [...countLines(root)].filter(([, count]) => count > LIMIT);
  writeFileSync(
    join(root, BASELINE),
    `${JSON.stringify(Object.fromEntries(over), null, 2)}\n`,
  );
  if (before === null) return null;
  const old = before;
  return over
    .filter(([file, count]) => count > (old[file] ?? 0))
    .map(([file, count]) =>
      old[file] === undefined
        ? `${file}: 새로 넣음 → ${count}줄`
        : `${file}: ${old[file]}줄 → ${count}줄`,
    );
}

function main(argv: string[]): number {
  const args = [...argv];
  let root = join(import.meta.dirname, "../..");
  if (args[0] === "--root" && args[1]) root = args.splice(0, 2)[1];
  const update = args[0] === "--update";
  if (args.length > (update ? 1 : 0)) {
    console.error(
      "사용법: node scripts/checks/check-file-length.ts [--update]",
    );
    return 2;
  }
  if (update) {
    const raised = updateBaseline(root);
    console.log(`기준 파일을 다시 만들었다: ${BASELINE}`);
    if (raised === null)
      console.log(
        "알림: 옛 기준을 읽지 못해 늘어난 줄을 가리지 못했다. `git diff origin/main` 으로 확인한다.",
      );
    else if (raised.length > 0)
      console.log(
        `늘거나 새로 들어간 줄이다. 까닭을 커밋과 PR 본문에 적는다.\n${raised.join("\n")}`,
      );
    return 0;
  }
  try {
    const { errors, notices, checked } = checkFileLengths(root);
    for (const notice of notices) console.log(`알림: ${notice}`);
    if (errors.length > 0) {
      console.error(`${errors.join("\n")}\n${HELP}`);
      return 1;
    }
    console.log(`파일 길이: ${checked}개 검사, ${notices.length}개 알림`);
    return 0;
  } catch (error) {
    console.error((error as Error).message);
    return 1;
  }
}

if (import.meta.main) process.exitCode = main(process.argv.slice(2));
