#!/usr/bin/env node
// PR 이 바꾼 파일을 보고 CI 의 무거운 job 을 돌릴지 정한다. 필수 검사의 통과는 gate 로 정하고 ci-required.ts 가 부른다.
//
//   node scripts/ci/ci-paths.mjs changes       바뀐 파일로 job 마다 true/false 를 GITHUB_OUTPUT 에 쓴다
//   node scripts/ci/ci-paths.mjs main-browser  main push 가 브라우저 검사의 입력을 바꿨는지 browser=true/false 로 쓴다
//
// 규칙과 까닭은 docs/adr/ADR-20261202-ci-job-selection.md 가 갖는다.
// 어느 규칙에도 맞지 않는 파일은 모든 job 을 돌린다. 새 디렉터리나 설정 파일이 검사를 건너뛰게 두지 않는다.
// CI 의 changes job 은 의존을 설치하지 않으므로 Node 내장 모듈만 쓴다.
import { execFileSync } from "node:child_process";
import { appendFileSync, realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";

// unit, public-safe 와 quality 의 파일 길이 검사는 언제나 돌아 여기에 두지 않는다.
export const JOBS = ["backend", "web", "browser", "e2e", "hermes", "quality"];
const ALL = JOBS;
// main push 에서 돌리는 가벼운 검사. quality job 이 웹 테스트, typecheck, 빌드를 함께 돈다.
const PUSH_JOBS = ["web", "quality"];
// PR 에서 기본으로 건너뛰는 느린 검사. 정기 실행, 수동 실행, 전체 검사 라벨이 붙은 PR 에서만 돈다.
export const SLOW_JOBS = ["browser", "e2e"];
export const FULL_LABEL = "검사:전체";
// 서버 없는 브라우저 spec(web/test/browser/playwright.pure.config.ts)을 돌릴지 내는 출력 이름.
export const PURE_OUTPUT = "browser-pure";
// 수동 실행의 범위 입력. main-browser.yml 이 브라우저 범위로 CI 를 부를 때 쓴다.
export const BROWSER_SCOPE = "browser";
const NONE = [];

// 위에서부터 처음 맞는 규칙 하나만 쓴다. 좁은 규칙을 넓은 규칙보다 위에 둔다.
export const RULES = [
  // 판정 자체를 바꾸는 파일은 모두 돌린다.
  [/^\.github\/workflows\/ci\.yml$/, ALL],
  [/^scripts\/ci\/ci-paths\.mjs$/, ALL],
  [/^scripts\/ci\/ci-required\.ts$/, ALL],
  // 스킬 본문은 실행에 주입하므로 설명 문서와 달리 Hermes 관련 검사를 돌린다.
  [/^hermes\/.*\/skills\/.*\.md$/, ["backend", "e2e", "hermes", "quality"]],
  [/^connectors\/(?!career\/)[^/]+\/(?:.*\/)?skills\/.*\.md$/, ["backend", "e2e", "hermes", "quality"]],
  // Hermes 계약 문서와 커넥터 README 존재 여부는 hermes 테스트의 입력이다.
  [/^hermes\/docs\/contract\/[^/]+\.md$/, ["hermes"]],
  [/^connectors\/(?!career\/)[^/]+\/README\.md$/, ["hermes"]],
  [/^\.github\/CODEOWNERS$/, ["hermes"]],

  // 어느 job 의 입력도 아닌 문서다. 문서를 읽는 테스트는 언제나 도는 unit 에 있다.
  [/^(docs|tasks|\.claude)\//, NONE],
  [/(^|\/)(README(?:\.[^/.]+)?|AGENTS|CLAUDE|ICON-SOURCE)\.md$/, NONE],
  [/^(LICENSE|\.gitignore)$/, NONE],
  [/^(backend|web|hermes)\/docs\//, NONE],
  // 다른 workflow 와 리뷰 지시문은 CI job 이 읽지 않는다. 이것을 검사하는 테스트는 unit 에 있다.
  [/^\.github\/workflows\/(claude-code-review|claude-architecture-audit|pr-size)\.yml$/, NONE],
  [/^\.github\/workflows\/[^/]+\.txt$/, NONE],
  // main 에서만 도는 이미지 게시와 그 묶음 조립이다. CI job 이 읽지 않고, 모양과 조립 함수는 unit 의 테스트가 검사한다.
  [/^\.github\/workflows\/publish-images\.yml$/, NONE],
  // main push 마다 브라우저 범위 CI 를 부르는 workflow 다. CI job 이 읽지 않고, 모양은 unit 의 테스트가 검사한다.
  [/^\.github\/workflows\/main-browser\.yml$/, NONE],
  [/^scripts\/ci\/release-bundle\.(?:ts|Dockerfile)$/, NONE],
  [/^scripts\/ci\/wait-ci\.ts$/, NONE],
  // 사람이 CI 시간을 잴 때 돌리는 측정 도구다. CI job 이 부르지 않는다.
  [/^scripts\/ci\/ci-timing\.ts$/, NONE],

  // 브라우저가 쓰는 테스트 지원 API 와 리소스는 smokeRun 의 입력이다.
  [/^backend\/src\/test\/(java\/com\/bifos\/assistant\/testsupport\/|resources\/)/, ["backend", "browser", "e2e", "hermes", "quality"]],
  // 그 밖의 backend 테스트 소스만 바꾸면 브라우저 shard 는 건너뛴다.
  [/^backend\/src\/test\//, ["backend", "e2e", "hermes", "quality"]],
  // 웹 테스트는 주인 모듈 안에 있다. 단위 테스트는 web 검사만, 화면 테스트는 브라우저 검사만 입력으로 본다.
  [/^web\/test\/(?:node|unit)\//, ["web"]],
  [/^web\/test\/(?:browser|screenshots)\//, ["browser"]],
  // 브라우저 검사가 Control Plane 을, E2E 가 Control Plane 과 web/src 를 띄운다.
  [/^backend\//, ["backend", "browser", "e2e", "quality"]],
  [/^web\//, ["web", "browser", "e2e", "quality"]],
  // 커리어 모듈의 설치 단위(plugin/)와 로컬 실행기 소스(scripts/, config/, public/)는 hermes-connectors 가 검사한다.
  [/^connectors\/career\//, ["hermes"]],
  // 플러그인 카드 검사가 실제 manifest 와 아이콘을 읽는다.
  [/^connectors\/[^/]+\/(assistant\.json|[^/]+\.svg)$/, ["backend", "browser", "e2e", "hermes", "quality"]],
  // backend 테스트가 플러그인과 plugin 원본을 읽는다. 플러그인이나 Hermes 만 바꾸면 브라우저 shard 는 건너뛴다.
  [/^connectors\//, ["hermes", "backend", "e2e", "quality"]],
  [/^hermes\//, ["hermes", "backend", "e2e", "quality"]],

  // 저장소 규칙 검사와 가짜 Hermes·테스트 부품의 단위 테스트, 스크립트 옆의 테스트는 언제나 도는 unit 에 있다.
  [/^test\/(?:repo|e2e\/unit)\//, NONE],
  [/^(?:test\/support|scripts\/(?:ci|checks|dev|pr))\/[^/]*\.test\.ts$/, NONE],
  // 운영에서 사람이 돌리는 평가의 판정 함수와 데이터 테스트다. 평가마다 폴더가 하나씩 있다.
  [/^test\/model-eval\/(?:[^/]+\/)*[^/]*\.test\.ts$/, NONE],
  // 브라우저 검사가 E2E 의 가짜 Hermes 를, backend 와 hermes 테스트가 E2E 의 Python plugin 을 쓴다.
  [/^test\/e2e\//, ["e2e", "browser", "backend", "hermes"]],
  [/^test\/spotless-jdt\.test\.ts$/, ["quality"]],
  // 합성 커넥터 catalog 는 backend 와 hermes 계약 검사가 읽고 브라우저 대역은 읽지 않는다.
  [/^test\/resources\/connector-argument-(?:masked-)?catalog\.json$/, ["backend", "hermes"]],

  [/^scripts\/checks\/check-mysql-migration\.ts$/, ["backend"]],
  [/^scripts\/checks\/(check-connectors\.ts|check-hermes-contract\.ts|run-hermes-python-tests\.ts)$/, ["hermes"]],
  [/^scripts\/ci\/check-connector-(?:package|bundle-servers)\.ts$/, ["hermes"]],
  [/^scripts\/checks\/(quality\.ts|quality-report\.mjs|format-connectors\.mjs|check-file-length\.mjs|file-length-baseline\.json)$/, ["quality"]],
  [/^scripts\/(?:ci\/)?browser-[^/]+\.mjs$/, ["browser"]],
  // 정기 E2E 실패 이슈 스크립트는 e2e-failures job 이 부른다. 그 job 은 정기·수동 실행에서만 돈다.
  [/^scripts\/ci\/e2e-ci\.mjs$/, ["e2e"]],
  // unit 과 public-safe 가 언제나 부르는 검사와, CI job 이 부르지 않는 로컬 입구와 PR 스크립트다.
  [/^scripts\/checks\/(check-public-safe\.ts|check-migration-versions\.mjs)$/, NONE],
  [/^scripts\/ci\/check-feature-covers\.mjs$/, NONE],
  [/^scripts\/(dev|pr)\//, NONE],
  // 알 수 없는 스크립트도 기본값 ALL 을 쓴다. 다른 스크립트에서 간접 호출해도 검사를 놓치지 않는다.
];

/** 파일 하나가 돌려야 하는 job 목록. 맞는 규칙이 없으면 모두 돌린다. */
export function jobsFor(file) {
  for (const [pattern, jobs] of RULES) {
    if (pattern.test(file)) return jobs;
  }
  return ALL;
}

/**
 * 바뀐 파일 목록으로 job 마다 돌릴지와 처음 그렇게 정한 파일을 낸다.
 * 목록이 비면 판정이 잘못됐을 수 있어 모두 돌린다.
 */
export function classify(files) {
  const result = Object.fromEntries(JOBS.map((job) => [job, { run: false, because: null }]));
  if (files.length === 0) {
    for (const job of JOBS) result[job] = { run: true, because: "(바뀐 파일을 찾지 못함)" };
    return result;
  }
  for (const file of files) {
    for (const job of jobsFor(file)) {
      if (!result[job].run) result[job] = { run: true, because: file };
    }
  }
  return result;
}

/**
 * 필수 검사 이름 하나의 통과 여부. 돌려야 했으면 성공만, 돌리지 않기로 했으면 생략만 통과다.
 * 판정 job 이 실패하거나 취소되면 그 뒤 job 도 생략되므로 판정 job 의 성공을 먼저 본다.
 */
export function gate({ changes, run, result }) {
  if (changes !== "success") return { pass: false, reason: `변경 판정 job 결과가 ${changes || "없음"}` };
  if (run === "true") {
    return result === "success"
      ? { pass: true, reason: "돌려야 하는 검사가 통과했다" }
      : { pass: false, reason: `돌려야 하는 검사의 결과가 ${result || "없음"}` };
  }
  if (run === "false") {
    return result === "skipped"
      ? { pass: true, reason: "바뀐 파일이 이 검사의 입력이 아니어서 건너뛰었다" }
      : { pass: false, reason: `건너뛰기로 한 검사의 결과가 ${result || "없음"}` };
  }
  return { pass: false, reason: `돌릴지 여부가 올바르지 않다: ${run || "없음"}` };
}

/**
 * PR 판정에서 느린 검사를 뺀다. 전체 검사 라벨이 붙었으면 그대로 둔다.
 * keep 에 든 느린 job 은 라벨이 없어도 판정대로 돌린다.
 * 화면 회귀는 정기 실행이 하루 안에 잡는다. 결정과 까닭은 ADR-20261202-ci-job-selection 이 갖는다.
 */
export function withoutSlow(result, full, keep = []) {
  if (full) return result;
  const next = { ...result };
  for (const job of SLOW_JOBS) {
    if (next[job].run && !keep.includes(job)) next[job] = { run: false, because: `(PR 에서는 정기 실행으로 미룸. 「${FULL_LABEL}」 라벨로 돌린다)` };
  }
  return next;
}

// 지우거나 이름을 바꾸면 e2e 와 브라우저 검사가 그 경로를 부르는지 PR 에서 확인해야 하는 파일.
// 컨트롤러는 API 경로를, 웹 api·page·components 는 화면과 호출 경로를 정한다.
export const ROUTE_FILES = [
  /^backend\/src\/main\/java\/.*\/presentation\/(?:.*\/)?[^/]*Controller\.java$/,
  /^web\/src\/app\/api\//,
  /^web\/src\/app\/(?:.*\/)?page\.tsx$/,
  /^web\/src\/components\//,
];

/** 지워진(이름 변경의 옛 경로 포함) 파일 중 API 나 화면 경로를 정하던 것이 있으면 true. */
export function removesRoute(removed) {
  return removed.some((file) => ROUTE_FILES.some((pattern) => pattern.test(file)));
}

// 모델이 받는 지시문을 만드는 파일. 고치면 가짜 Hermes 가 답에서 지침을 빼는 규칙과 어긋나 E2E 가 깨질 수 있다.
// 앞 둘은 지침 상수를 가진 Control Plane 클래스(조립하는 클래스와 절마다 둔 *Instructions 클래스), 뒤는 가짜 Hermes 의 MODEL_GUIDE_HEADERS 를 가진 파일이다.
export const GUIDE_FILES = [
  /^backend\/src\/main\/java\/com\/bifos\/assistant\/context\/application\/ContextAssembler\.java$/,
  /^backend\/src\/main\/java\/com\/bifos\/assistant\/context\/application\/[A-Za-z]+Instructions\.java$/,
  /^test\/e2e\/fake-hermes\/scenario-fixtures\.ts$/,
];

/** 바꾼 파일(추가, 수정, 삭제, 이름 변경의 두 경로 모두) 중 모델 지시문을 만드는 것이 있으면 true. */
export function touchesGuide(files) {
  return files.some((file) => GUIDE_FILES.some((pattern) => pattern.test(file)));
}

// profile 의 Hermes toolset 목록을 정하고 쓰는 파일과, 그 쓰기를 받는 가짜 Hermes 다. 고치면 도구 켜기 E2E 와 브라우저 검사가 깨질 수 있다.
// 앞 넷은 Control Plane 이 목록을 만들고 보내는 클래스, 뒤 둘은 가짜 Hermes 가 목록을 검사하는 경로와 그 toolset 목록이다.
export const TOOLSET_FILES = [
  /^backend\/src\/main\/java\/com\/bifos\/assistant\/agent\/domain\/AgentToolPolicy\.java$/,
  /^backend\/src\/main\/java\/com\/bifos\/assistant\/agent\/application\/(?:AgentToolService|AgentDefaultToolsets)\.java$/,
  /^backend\/src\/main\/java\/com\/bifos\/assistant\/hermes\/infra\/HttpHermesToolsetClient\.java$/,
  /^test\/e2e\/fake-hermes\/(?:dashboard|runtime-fixtures)\.ts$/,
];

/** 바꾼 파일 중 Hermes toolset 목록을 정하거나 받는 것이 있으면 true. */
export function touchesToolsets(files) {
  return files.some((file) => TOOLSET_FILES.some((pattern) => pattern.test(file)));
}

/** 라벨 없이도 PR 에서 돌릴 느린 job. 모델 지시문은 E2E 만, toolset 목록은 E2E 와 브라우저를 돌린다. */
export function slowJobsToKeep(files) {
  const keep = new Set();
  if (touchesGuide(files)) keep.add("e2e");
  if (touchesToolsets(files)) for (const job of SLOW_JOBS) keep.add(job);
  return [...keep];
}

/**
 * PR 밖 실행의 job 판정. main push 는 가벼운 검사만, 브라우저 범위 수동 실행은 브라우저 검사만, 그 밖은 모두 돌린다.
 * main push 의 브라우저 검사는 배포가 기다리는 push 실행과 나누려고 main-browser.yml 이 브라우저 범위 수동 실행으로 부른다.
 */
export function outsidePr(event, scope) {
  const browserOnly = event === "workflow_dispatch" && scope === BROWSER_SCOPE;
  return Object.fromEntries(JOBS.map((job) => {
    if (event === "push") return [job, { run: PUSH_JOBS.includes(job), because: "(main push 빠른 검사)" }];
    if (browserOnly) return [job, { run: job === "browser", because: "(main push 의 브라우저 검사)" }];
    return [job, { run: true, because: `(${event || "PR 밖"} 실행)` }];
  }));
}

/** main push 의 바뀐 파일 중 브라우저 검사의 입력이 있으면 돌린다. 목록이 비면 판정을 믿지 않고 돌린다. */
export function mainBrowser(files) {
  return classify(files).browser;
}

/** main push 커밋이 첫 부모(직전 main)에 대해 바꾼 파일. merge 커밋과 squash 커밋 모두 첫 부모가 직전 main 이다. */
function pushedFiles() {
  return execFileSync("git", ["diff", "--name-only", "--no-renames", "-z", "HEAD^1", "HEAD"], { encoding: "utf8" }).split("\0").filter(Boolean);
}

/** PR 의 merge 커밋이 첫 부모(base) 에 대해 바꾼 파일과 지운 파일. 이름 변경은 옛 경로(지움)와 새 경로(추가)로 낸다. */
function changedFiles() {
  const parents = execFileSync("git", ["rev-list", "--parents", "-n", "1", "HEAD"], { encoding: "utf8" }).trim().split(" ");
  if (parents.length !== 3) throw new Error(`PR merge 커밋이 아니다(부모 ${parents.length - 1}개). checkout 의 ref 와 fetch-depth 를 확인한다`);
  const output = execFileSync("git", ["diff", "--name-status", "--no-renames", "-z", "HEAD^1", "HEAD"], { encoding: "utf8" });
  const tokens = output.split("\0").filter(Boolean);
  const files = [];
  const removed = [];
  // --name-status -z 는 상태와 경로를 번갈아 낸다. --no-renames 라 경로는 항상 하나다.
  for (let i = 0; i + 1 < tokens.length; i += 2) {
    files.push(tokens[i + 1]);
    if (tokens[i] === "D") removed.push(tokens[i + 1]);
  }
  return { files, removed };
}

function main() {
  const [command] = process.argv.slice(2);
  if (command === "changes") {
    // main 에 들어온 커밋은 PR CI 를 이미 통과했다. push 는 빌드가 깨졌는지만 보고,
    // 정기 실행과 수동 실행이 모든 검사를 돌려 판정 규칙이 놓친 것을 잡는다.
    const event = process.env.GITHUB_EVENT_NAME;
    let result;
    let pure;
    if (event === "pull_request") {
      const { files, removed } = changedFiles();
      // 경로를 지운 PR 은 라벨이 없어도 e2e 와 브라우저를 돌린다. 지운 경로를 부르는 쪽은 PR 에서 드러나야 한다.
      // 모델 지시문을 만드는 파일을 바꾼 PR 은 E2E 만 라벨 없이 돌린다. 브라우저는 그 파일을 읽지 않는다.
      // Hermes toolset 목록을 정하거나 받는 파일을 바꾼 PR 은 E2E 와 브라우저를 라벨 없이 돌린다.
      const classified = classify(files);
      result = withoutSlow(classified, process.env.FULL_LABEL === "true" || removesRoute(removed), slowJobsToKeep(files));
      // 서버 없는 브라우저 spec 은 몇 분 걸리는 shard 와 달리 짧아, 브라우저 검사의 입력이 바뀐 PR 이면 라벨 없이도 돌린다.
      pure = classified.browser.run;
    } else {
      result = outsidePr(event, process.env.CI_SCOPE);
      pure = result.browser.run;
    }
    // browser-pure 는 필수 검사 판정이 없는 job 이라 JOBS 에 두지 않는다. 실패하면 merge-ready.mjs 가 머지를 막는다.
    const lines = [...JOBS.map((job) => `${job}=${result[job].run}`), `${PURE_OUTPUT}=${pure}`];
    if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, `${lines.join("\n")}\n`);
    const table = ["| job | 실행 | 처음 맞은 파일 |", "| --- | --- | --- |",
      ...JOBS.map((job) => `| ${job} | ${result[job].run ? "돌림" : "건너뜀"} | ${result[job].because ?? ""} |`)];
    if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${table.join("\n")}\n`);
    console.log(lines.join("\n"));
    return;
  }
  if (command === "main-browser") {
    const browser = mainBrowser(pushedFiles());
    if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, `browser=${browser.run}\n`);
    const line = browser.run ? `브라우저 검사를 부른다. 처음 맞은 파일: ${browser.because}` : "브라우저 검사의 입력이 바뀌지 않아 부르지 않는다";
    if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${line}\n`);
    console.log(`browser=${browser.run}\n${line}`);
    return;
  }
  console.error("사용법: node scripts/ci/ci-paths.mjs changes | main-browser");
  process.exit(2);
}

if (process.argv[1] && import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href) main();
