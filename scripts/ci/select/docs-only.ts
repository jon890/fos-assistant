#!/usr/bin/env node
// 문서만 바꾼 PR 인지 정한다. 그런 PR 은 quality 의 저장소 단위 검사가 문서를 읽는 테스트만 돌린다.
//
//   node scripts/ci/select/docs-only.ts <base>  base 부터 HEAD 까지 문서만 바꿨으면 docs-only=true 를 GITHUB_OUTPUT 에 쓴다
//
// 규칙과 까닭은 docs/adr/ADR-20261202-ci-job-selection.md 의 「문서만 바꾼 PR」 이 갖는다.
// 그런 PR 은 의존을 설치하지 않으므로 Node 내장 모듈만 쓴다.
import { execFileSync } from "node:child_process";
import { appendFileSync, realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";

// 실행에 넣는 스킬 본문, 서버와 Hermes 테스트가 읽는 계약 문서와 커넥터 README, 커리어 플러그인 테스트가 읽는 커넥터 흐름 문서는
// 제품의 입력이라 문서로 보지 않는다.
const PRODUCT_INPUT =
  /^(?:connectors|playbook|plugin-changes|contracts)\/|^hermes\/docs\/contract\/|^docs\/features\/connectors\/connector\/flow\.md$|\/skills\//;
const DOCS =
  /^(?:docs|backend\/docs|web\/docs|hermes\/docs)\/.*\.(?:md|json|svg|png)$|(?:^|\/)(?:README(?:\.en)?|AGENTS|CLAUDE)\.md$/;

export function isDoc(file: string): boolean {
  return DOCS.test(file) && !PRODUCT_INPUT.test(file);
}

/** 목록이 비면 판정이 잘못됐을 수 있어 문서만 바꾼 것으로 보지 않는다. */
export function isDocsOnly(files: string[]): boolean {
  return files.length > 0 && files.every(isDoc);
}

function main(): void {
  const [base] = process.argv.slice(2);
  if (!base) {
    console.error("사용법: node scripts/ci/select/docs-only.ts <base>");
    process.exit(2);
  }
  // 이름을 바꾼 파일은 옛 경로도 봐야 코드를 문서로 옮긴 PR 을 놓치지 않는다.
  const files = execFileSync(
    "git",
    ["diff", "--name-only", "--no-renames", "-z", base, "HEAD"],
    { encoding: "utf8" },
  )
    .split("\0")
    .filter(Boolean);
  const line = `docs-only=${isDocsOnly(files)}`;
  if (process.env.GITHUB_OUTPUT)
    appendFileSync(process.env.GITHUB_OUTPUT, `${line}\n`);
  console.log(line);
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  main();
