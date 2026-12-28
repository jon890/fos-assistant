#!/usr/bin/env node
// PR 이 바꾼 파일을 보고 CI 의 무거운 job 을 돌릴지 정한다. 필수 검사의 통과는 gate 로 정하고 ci-required.ts 가 부른다.
//
//   node scripts/ci/select/ci-paths.mjs changes  바뀐 파일로 job 마다 true/false 를 GITHUB_OUTPUT 에 쓴다
//
// 규칙과 까닭은 docs/adr/ADR-20261202-ci-job-selection.md 가 갖는다.
// 어느 규칙에도 맞지 않는 파일은 모든 job 을 돌린다. 새 디렉터리나 설정 파일이 검사를 건너뛰게 두지 않는다.
// CI 의 changes job 은 의존을 설치하지 않으므로 Node 내장 모듈만 쓴다.
import { execFileSync } from "node:child_process";
import { appendFileSync, realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { versionOnly } from "./version-only.ts";

// public-safe 와 quality 의 저장소 단위 검사, 문서 길이 알림은 언제나 돌아 여기에 두지 않는다.
// 여기의 quality 는 그 job 안의 품질 검사(Gradle, lint, 포맷)를 돌릴지만 정한다.
export const JOBS = ["backend", "web", "browser", "e2e", "hermes", "quality"];
const ALL = JOBS;
// main push 에서 돌리는 가벼운 검사. quality job 이 웹 테스트, typecheck, 빌드를 함께 돈다.
// Draft PR 도 이것만 돈다.
const LIGHT_JOBS = ["web", "quality"];
// PR 과 main push 에서 건너뛰는 느린 검사. 정기 실행(매시간), 수동 실행, 전체 검사 라벨이 붙은 PR 에서만 돈다.
export const SLOW_JOBS = ["browser", "e2e"];
export const FULL_LABEL = "검사:전체";
// 서버 없는 브라우저 spec(web/test/browser/shard-files.ts 의 PURE_SPECS)을 돌릴지 내는 출력 이름.
export const PURE_OUTPUT = "browser-pure";
// quality job 에서 Gradle 없이 lint 와 포맷을 돌릴지 내는 출력 이름.
export const JS_QUALITY_OUTPUT = "js-quality";
export const GRADLE_QUALITY_OUTPUT = "gradle-quality";
// Draft 라 가벼운 검사만 도는 실행인지 내는 출력 이름. true 면 관련 브라우저 테스트를 고르지 않는다.
export const LIGHT_OUTPUT = "light";
// 같은 main 커밋이 전체 검사를 이미 통과해 아무 검사도 돌리지 않는 실행인지 내는 출력 이름.
export const ALREADY_PASSED_OUTPUT = "already-passed";
// 플러그인의 버전 줄만 바꾼 PR 인지 내는 출력 이름. true 면 hermes 대신 quality 가 버전과 바뀐 점을 읽는 테스트만 돌린다.
export const PLUGIN_VERSION_OUTPUT = "plugin-version-only";
const NONE = [];

// 위에서부터 처음 맞는 규칙 하나만 쓴다. 좁은 규칙을 넓은 규칙보다 위에 둔다.
export const RULES = [
  // 판정 자체를 바꾸는 파일은 모두 돌린다.
  [/^\.github\/workflows\/ci\.yml$/, ALL],
  [/^scripts\/ci\/select\/ci-paths\.mjs$/, ALL],
  [/^scripts\/ci\/run\/ci-required\.ts$/, ALL],
  // 저장소 전체 lint 와 포맷 설정이다. quality job 이 lint 를, web 의 node 테스트가 규칙 표본을 돌린다.
  [/^(?:oxlint\.config\.ts|\.oxfmtrc\.json)$/, ["web", "quality"]],
  // 스킬 본문은 실행에 주입하므로 설명 문서와 달리 Hermes 관련 검사를 돌린다.
  [/^hermes\/.*\/skills\/.*\.md$/, ["backend", "e2e", "hermes", "quality"]],
  [
    /^connectors\/[^/]+\/(?:.*\/)?skills\/.*\.md$/,
    ["backend", "e2e", "hermes", "quality"],
  ],
  // Hermes 계약 문서와 커넥터 README 존재 여부는 hermes 테스트의 입력이다.
  [/^hermes\/docs\/contract\/[^/]+\.md$/, ["hermes"]],
  [/^connectors\/[^/]+\/README\.md$/, ["hermes"]],
  [/^\.github\/CODEOWNERS$/, ["hermes"]],

  // 지시문의 사본과 변경 파일은 서버 이미지에 들어가 빈 DB 를 채운다. README 는 빼므로 아래의 README 규칙보다 위에 두되 이름으로 가른다.
  [
    /^instructions\/(?!README\.md$).+\.md$/,
    ["backend", "browser", "e2e", "quality"],
  ],

  // 커리어 플러그인의 테스트가 오류 코드 표를 이 흐름 문서에서 읽는다. 아래 문서 규칙보다 위에 둔다.
  [/^docs\/features\/connectors\/connector\/flow\.md$/, ["hermes"]],
  // 어느 job 의 입력도 아닌 문서다. 문서를 읽는 테스트는 언제나 도는 저장소 단위 검사에 있다.
  [/^(docs|tasks|\.claude)\//, NONE],
  // 플러그인 바뀐 점 조각은 언제나 도는 플러그인 버전 조각 검사만 읽는다. 아래의 넓은 connectors/ 규칙보다 위에 둔다.
  [/^connectors\/changes\//, NONE],
  // 공용 playbook 사본은 서버와 빌드가 읽지 않는다. 공개 정보와 문서 자리 검사는 언제나 돈다.
  [/^playbook\//, NONE],
  [/(^|\/)(README(?:\.[^/.]+)?|AGENTS|CLAUDE)\.md$/, NONE],
  [/^(LICENSE|\.gitignore)$/, NONE],
  [/^(backend|web|hermes|browser|connectors)\/docs\//, NONE],
  // 다른 workflow 와 리뷰 지시문은 CI job 이 읽지 않는다. 이것을 검사하는 테스트는 저장소 단위 검사에 있다.
  [
    /^\.github\/workflows\/(claude-architecture-audit|claude-review)\.yml$/,
    NONE,
  ],
  [/^\.github\/prompts\//, NONE],
  // 정기 실행과 수동 실행에서만 도는 별도 workflow 다. 내용은 저장소 단위 테스트가 검사한다.
  [/^\.github\/workflows\/bun-audit\.yml$/, NONE],
  // main 에서만 도는 이미지 게시와 그 묶음 조립이다. CI job 이 읽지 않고, 모양과 조립 함수는 저장소 단위 테스트가 검사한다.
  [/^\.github\/workflows\/publish-(?:images|start)\.yml$/, NONE],
  // main 의 CI 가 끝난 뒤 캐시만 지운다. 모양과 명령은 저장소 단위 테스트가 검사한다.
  [/^\.github\/workflows\/trim-gradle-cache\.yml$/, NONE],
  // main 의 CI 가 끝난 뒤 전체 검사를 시작할지 정한다. 모양과 판정은 저장소 단위 테스트가 검사한다.
  [/^\.github\/workflows\/main-full-check\.yml$/, NONE],
  [/^scripts\/ci\/run\/main-full-check\.ts$/, NONE],
  // 손으로 부를 때만 고른 테스트를 돌린다. CI job 이 읽지 않고, 모양과 입력 검사는 unit 의 테스트가 검사한다.
  [/^\.github\/workflows\/pick-tests\.yml$/, NONE],
  [/^scripts\/ci\/run\/pick-tests\.ts$/, NONE],
  // 사람이 시작하거나 main 의 CI 가 끝난 뒤 저절로 도는 실제 모델 회귀다. 순서와 공개할 칸은 unit 의 테스트가 검사한다.
  [/^\.github\/workflows\/model-regress\.yml$/, NONE],
  [/^scripts\/ci\/run\/model-regress(?:-main)?\.ts$/, NONE],
  [/^scripts\/ci\/release\/release-bundle\.(?:ts|Dockerfile)$/, NONE],
  [/^scripts\/ci\/release\/publish-start\.ts$/, NONE],
  // 사용자 브라우저 이미지는 browser-image workflow 가 빌드하고 띄워 본다. 그 단위 테스트는 언제나 도는 저장소 단위 검사가 돌린다.
  [/^\.github\/workflows\/browser-image\.yml$/, NONE],
  // 모의 가게를 고친 PR 에서만 모든 상황을 사 보는 별도 workflow 다. CI job 이 읽지 않는다.
  [/^\.github\/workflows\/mock-store\.yml$/, NONE],
  // 브라우저 서비스의 응답과 서명 견본은 Control Plane 의 서비스 대역 테스트도 읽는다. 아래 넓은 규칙보다 위에 둔다.
  [/^browser\/tests\/fixtures\//, ["backend"]],
  [/^browser\/service\/synthetic\/synthetic-stores\.json$/, ["backend"]],
  [/^browser\//, NONE],

  // 계약은 backend 의 경로 대조 테스트와 web 의 타입 생성, quality 의 계약 lint 가 읽는다.
  [/^contracts\//, ["backend", "web", "quality"]],
  // 조각 검사 스크립트와 그 테스트는 언제나 도는 저장소 단위 검사가 돌린다.
  [/^scripts\/contracts\//, NONE],

  // 브라우저가 쓰는 테스트 지원 API 와 리소스는 smokeRun 의 입력이다.
  [
    /^backend\/src\/test\/(java\/com\/bifos\/assistant\/testsupport\/|resources\/)/,
    ["backend", "browser", "e2e", "hermes", "quality"],
  ],
  [
    /^backend\/(?:shared|core)\/src\/testFixtures\/java\/com\/bifos\/assistant\/testsupport\//,
    ["backend", "browser", "e2e", "hermes", "quality"],
  ],
  [
    /^backend\/(?:shared|core)\/src\/testFixtures\/resources\//,
    ["backend", "browser", "e2e", "hermes", "quality"],
  ],
  // hermes-python 이 읽는 backend 파일이다. 토스 플러그인 테스트와 Hermes 계약 테스트가 소스의 글자를 대조한다.
  // 한 줄에 `backend/….확장자` 로 적은 경로를 새로 읽거나 옮기면 ci-paths.test.ts 가 실패한다. `"backend" / "core"` 처럼 나눠 적은 경로는
  // 그 테스트가 찾지 못하므로 여기에 직접 더한다. 모든 소스를 훑는 칸 이름 검사는 아래 changesAnswerFields 가 고른다.
  [
    /^backend\/app\/src\/test\/java\/com\/bifos\/assistant\/connector\/ConnectorExecutionClaimMvcTest\.java$/,
    ["backend", "e2e", "hermes", "quality"],
  ],
  [
    /^backend\/core\/src\/main\/(?:resources\/application\.yml|java\/com\/bifos\/assistant\/(?:chat\/conversation\/domain\/RunSession|connector\/financial\/application\/ConnectorExecutionClaim(?:Codec|s)|connector\/financial\/presentation\/ConnectorExecutionClaimDtos|hermes\/application\/dto\/UnselectedProvider|mcp\/domain\/ToolResultSize)\.java)$/,
    ["backend", "browser", "e2e", "hermes", "quality"],
  ],
  // 그 밖의 backend 테스트 소스만 바꾸면 브라우저 shard 와 hermes 는 건너뛴다.
  [/^backend\/src\/test\//, ["backend", "e2e", "quality"]],
  [
    /^backend\/(?:shared|user|core|quality|admin|app)\/src\/test\//,
    ["backend", "e2e", "quality"],
  ],
  [
    /^backend\/(?:shared|core)\/src\/testFixtures\//,
    ["backend", "e2e", "hermes", "quality"],
  ],
  // 웹 테스트는 주인 모듈 안에 있다. 단위 테스트는 web 검사만, 화면 테스트는 브라우저 검사만 입력으로 본다.
  [/^web\/test\/(?:node|unit)\//, ["web"]],
  // web 의 Node 테스트가 직접 가져오는 브라우저 테스트 도우미다. 바뀌면 그 Node 테스트도 돌린다.
  [
    /^web\/test\/browser\/(?:shard-files|server-group|run|web-server)\.ts$/,
    ["web", "browser"],
  ],
  [/^web\/test\/(?:browser|screenshots)\//, ["browser"]],
  // 브라우저 검사가 Control Plane 을, E2E 가 Control Plane 과 web/src 를 띄운다.
  [/^backend\//, ["backend", "browser", "e2e", "quality"]],
  [/^web\//, ["web", "browser", "e2e", "quality"]],
  // 플러그인의 노트북 실행기 소스(runner/)는 hermes-python 이 검사하고 backend 테스트는 읽지 않는다.
  [/^connectors\/[^/]+\/runner\//, ["hermes"]],
  // 플러그인 카드 검사가 실제 manifest 와 아이콘을 읽는다.
  [
    /^connectors\/[^/]+\/(assistant\.json|[^/]+\.svg)$/,
    ["backend", "browser", "e2e", "hermes", "quality"],
  ],
  // backend 테스트가 플러그인과 plugin 원본을 읽는다. 플러그인이나 Hermes 만 바꾸면 브라우저 shard 는 건너뛴다.
  [/^connectors\//, ["hermes", "backend", "e2e", "quality"]],
  [/^hermes\//, ["hermes", "backend", "e2e", "quality"]],

  // 저장소 규칙 검사와 가짜 Hermes·테스트 부품의 단위 테스트, 스크립트 옆의 테스트는 언제나 도는 저장소 단위 검사에 있다.
  [/^test\/(?:repo|e2e\/unit)\//, NONE],
  [
    /^(?:test\/support\/|scripts\/(?:ci|checks|dev|pr)\/(?:[^/]+\/)*)[^/]*\.test\.ts$/,
    NONE,
  ],
  // 운영에서 사람이 돌리는 평가의 판정 함수와 데이터 테스트다. 평가마다 폴더가 하나씩 있다.
  [/^test\/model-eval\/(?:[^/]+\/)*[^/]*\.test\.ts$/, NONE],
  // 브라우저 검사가 E2E 의 가짜 Hermes 를, backend 와 hermes 테스트가 E2E 의 Python plugin 을 쓴다.
  [/^test\/e2e\//, ["e2e", "browser", "backend", "hermes"]],
  [/^test\/spotless-jdt\.test\.ts$/, ["quality"]],
  // 합성 커넥터 catalog 는 backend 와 hermes 계약 검사가 읽고 브라우저 대역은 읽지 않는다.
  [
    /^test\/resources\/connector-argument-(?:masked-)?catalog\.json$/,
    ["backend", "hermes"],
  ],

  [/^scripts\/checks\/migrations\/check-mysql-migration\.ts$/, ["backend"]],
  [
    /^scripts\/checks\/(?:plugins\/check-connectors|hermes\/check-hermes-contract|hermes\/run-hermes-python-tests)\.ts$/,
    ["hermes"],
  ],
  [
    /^scripts\/ci\/release\/check-connector-(?:package|bundle-servers)\.ts$/,
    ["hermes"],
  ],
  [
    /^scripts\/checks\/repo\/(quality\.ts|quality-report\.mjs|check-doc-length\.mjs)$/,
    ["quality"],
  ],
  [/^scripts\/ci\/browser\/browser-[^/]+\.mjs$/, ["browser"]],
  // 정기 E2E 실패 이슈 스크립트는 e2e-failures job 이 부른다. 그 job 은 정기·수동 실행에서만 돈다.
  [/^scripts\/ci\/browser\/e2e-ci\.mjs$/, ["e2e"]],
  // 저장소 단위 검사와 public-safe 가 언제나 부르는 검사와, CI job 이 부르지 않는 로컬 입구와 PR 스크립트다.
  [
    /^scripts\/checks\/(?:repo\/check-public-safe\.ts|migrations\/check-migration-versions\.mjs)$/,
    NONE,
  ],
  [/^scripts\/ci\/run\/check-feature-covers\.mjs$/, NONE],
  // hermes job 이 package.json 의 Claude Code 버전을 설치해 모델 목록을 읽어 보고, Hermes 계약 테스트가 Dockerfile 의 설정을 읽는다.
  [
    /^infra\/local\/(?:hermes\.Dockerfile|claude-code\/package\.json)$/,
    ["hermes"],
  ],
  // 로컬 스택 자체는 CI 에서 띄우지 않고, 옆에 둔 테스트만 저장소 단위 검사가 돌린다.
  [/^infra\/local\//, NONE],
  // 실제 서버 이미지의 파비콘 변환 검사는 backend job 하나가 부른다. 아래 넓은 규칙보다 위에 둔다.
  [/^scripts\/dev\/check-login-icon-image\.ts$/, ["backend"]],
  // 여기 적힌 테스트용 mcp SDK 버전을 hermes-python 의 테스트가 Hermes 의 고정 버전과 비교한다.
  [/^scripts\/dev\/check-local\/check-local-actions\.ts$/, ["hermes"]],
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
 * lint 와 포맷을 돌릴 파일인지. 두 검사는 저장소 전체를 보며,
 * job 규칙과 따로 quality job 의 한 단계로 돈다. 바뀐 파일 목록이 비면 판정이 잘못됐을 수 있어 돌린다.
 */
export function needsJsQuality(files) {
  return (
    files.length === 0 || files.some((file) => JS_QUALITY_INPUT.test(file))
  );
}
const JS_QUALITY_INPUT =
  /(?:\.[cm]?[jt]sx?|^web\/.*\.(?:jsonc?|css|scss|less|html|ya?ml))$/;

/** 화면 소스가 품질 검사를 켰어도 Java 검사 입력이 그대로면 Gradle을 띄우지 않는다. */
export function needsGradleQuality(files) {
  return (
    files.length === 0 ||
    files.some((file) => {
      if (file.startsWith("web/src/")) return false;
      const jobs = jobsFor(file);
      return jobs.includes("backend") || jobs.includes("quality");
    })
  );
}

/**
 * 바뀐 파일 목록으로 job 마다 돌릴지와 처음 그렇게 정한 파일을 낸다.
 * 목록이 비면 판정이 잘못됐을 수 있어 모두 돌린다.
 */
export function classify(files) {
  const result = Object.fromEntries(
    JOBS.map((job) => [job, { run: false, because: null }]),
  );
  if (files.length === 0) {
    for (const job of JOBS)
      result[job] = { run: true, because: "(바뀐 파일을 찾지 못함)" };
    return result;
  }
  for (const file of files) {
    for (const job of jobsFor(file)) {
      if (!result[job].run) result[job] = { run: true, because: file };
    }
  }
  return result;
}

// Hermes 계약 테스트(hermes/tests/contract/test_answer_redaction_contract.py)의 answer_fields 가 backend 소스에서 뽑는 파일과 JSON 칸 이름이다.
const ANSWER_SOURCE = /^backend\/[^/]+\/src\/main\/.*\.(?:java|txt)$/;
export const ANSWER_FIELD = /\\?"([A-Za-z0-9_.-]{1,64})\\?":/g;

/**
 * 바뀐 backend 소스에 적힌 JSON 칸 이름의 목록이 달라졌는지. 그 계약 테스트의 입력은 이 목록뿐이라, 같으면 결과도 같다.
 * read 는 파일의 앞뒤 내용을 읽고, 없는 파일은 null 을 준다.
 */
export function changesAnswerFields(files, read) {
  const names = (contents) =>
    JSON.stringify(
      [
        ...new Set(
          contents.flatMap((text) =>
            [...(text ?? "").matchAll(ANSWER_FIELD)].map(([, name]) => name),
          ),
        ),
      ].sort(),
    );
  const sources = files.filter((file) => ANSWER_SOURCE.test(file));
  return names(sources.map(read.before)) !== names(sources.map(read.after));
}

/**
 * 버전 줄과 바뀐 점만 바꾼 PR 의 판정에서 그 값으로 결과가 달라질 수 없는 검사를 뺀다.
 * 남기는 것은 계약 lint, 포맷과 lint 를 도는 quality 와, 계약에서 타입을 만드는 web 이다. 까닭은 ADR 의 「버전만 바꾼 PR」 이 갖는다.
 */
export function forVersionOnly(result) {
  return Object.fromEntries(
    Object.entries(result).map(([job, judged]) => [
      job,
      judged.run && !LIGHT_JOBS.includes(job)
        ? { run: false, because: "(버전 줄과 바뀐 점만 바뀜)" }
        : judged,
    ]),
  );
}

/**
 * 필수 검사 이름 하나의 통과 여부. 돌려야 했으면 성공만, 돌리지 않기로 했으면 생략만 통과다.
 * 판정 job 이 실패하거나 취소되면 그 뒤 job 도 생략되므로 판정 job 의 성공을 먼저 본다.
 */
export function gate({ changes, run, result }) {
  if (changes !== "success")
    return { pass: false, reason: `변경 판정 job 결과가 ${changes || "없음"}` };
  if (run === "true") {
    return result === "success"
      ? { pass: true, reason: "돌려야 하는 검사가 통과했다" }
      : {
          pass: false,
          reason: `돌려야 하는 검사의 결과가 ${result || "없음"}`,
        };
  }
  if (run === "false") {
    return result === "skipped"
      ? {
          pass: true,
          reason: "바뀐 파일이 이 검사의 입력이 아니어서 건너뛰었다",
        }
      : {
          pass: false,
          reason: `건너뛰기로 한 검사의 결과가 ${result || "없음"}`,
        };
  }
  return {
    pass: false,
    reason: `돌릴지 여부가 올바르지 않다: ${run || "없음"}`,
  };
}

/**
 * PR 판정에서 느린 검사를 뺀다. 전체 검사 라벨이 붙었으면 그대로 둔다.
 * 느린 검사는 매시간 도는 정기 실행이 main 에서 잡는다. 결정과 까닭은 ADR-20261202-ci-job-selection 이 갖는다.
 */
export function withoutSlow(result, full) {
  if (full) return result;
  const next = { ...result };
  for (const job of SLOW_JOBS) {
    if (next[job].run)
      next[job] = {
        run: false,
        because: `(PR 에서는 정기 실행으로 미룸. 「${FULL_LABEL}」 라벨로 돌린다)`,
      };
  }
  return next;
}

/** Draft PR 의 판정에서 가벼운 검사가 아닌 것을 뺀다. Ready 로 바꾸면 새 실행이 경로 판정대로 모두 돌린다. */
export function lightOnly(result) {
  return Object.fromEntries(
    Object.entries(result).map(([job, judged]) => [
      job,
      judged.run && !LIGHT_JOBS.includes(job)
        ? {
            run: false,
            because: "(Draft 에서는 건너뜀. Ready 로 바꾸면 돌린다)",
          }
        : judged,
    ]),
  );
}

const git = (...args) =>
  execFileSync("git", args, {
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
    stdio: ["ignore", "pipe", "pipe"],
  });

/** 커밋 하나에 있는 파일의 내용. 없으면 null 이다. */
const readAt = (rev) => (path) =>
  git("ls-tree", "--name-only", rev, "--", path) === ""
    ? null
    : git("show", `${rev}:${path}`);

/** PR 의 merge 커밋에서 합친 main 과 결과의 내용. */
const sides = { before: readAt("HEAD^1"), after: readAt("HEAD") };

/** PR 의 merge 커밋이 첫 부모(base) 에 대해 바꾼 파일. 이름 변경은 옛 경로와 새 경로를 모두 낸다. */
function changedFiles() {
  const parents = git("rev-list", "--parents", "-n", "1", "HEAD")
    .trim()
    .split(" ");
  if (parents.length !== 3)
    throw new Error(
      `PR merge 커밋이 아니다(부모 ${parents.length - 1}개). checkout 의 ref 와 fetch-depth 를 확인한다`,
    );
  const fields = git("diff", "--raw", "--no-renames", "-z", "HEAD^1", "HEAD")
    .split("\0")
    .filter(Boolean);
  const files = [];
  for (let at = 0; at < fields.length; at += 2) {
    const [before, after] = fields[at].slice(1).split(" ");
    files.push({ path: fields[at + 1], sameMode: before === after });
  }
  return files;
}

/** 버전 줄과 바뀐 점만 바꾼 PR 인지. 경로가 맞을 때만 내용을 읽는다. */
function isVersionOnly(files) {
  const mayBe = /^(?:connectors|contracts)\//;
  if (files.length === 0 || !files.every(({ path }) => mayBe.test(path)))
    return false;
  return versionOnly(
    files.map((file) => ({
      ...file,
      before: sides.before(file.path),
      after: sides.after(file.path),
    })),
    sides,
  );
}

function main() {
  const [command] = process.argv.slice(2);
  if (command === "changes") {
    // main 에 들어온 커밋은 PR CI 를 이미 통과했다. push 는 빌드가 깨졌는지만 보고,
    // 매시간 도는 정기 실행과 수동 실행이 느린 검사를 포함한 모든 검사를 돌려 판정 규칙이 놓친 것을 잡는다.
    const event = process.env.GITHUB_EVENT_NAME;
    let result;
    let pure;
    let jsQuality = true;
    let gradleQuality = true;
    let light = false;
    let pluginVersion = false;
    // ci.yml 은 정기 실행과 저절로 시작한 실행에서만 표시를 찾는다. 사람이 시작한 수동 실행은 값이 비어 같은 커밋이어도 다시 돌린다.
    const alreadyPassed =
      ["schedule", "workflow_dispatch"].includes(event ?? "") &&
      process.env.ALREADY_PASSED === "true";
    if (event === "pull_request") {
      const changes = changedFiles();
      const files = changes.map(({ path }) => path);
      jsQuality = needsJsQuality(files);
      gradleQuality = needsGradleQuality(files);
      // 느린 검사는 라벨이 있을 때만 PR 에서 돈다. 위험한 PR 은 작성자가 라벨로 미리 돌린다.
      const full = process.env.FULL_LABEL === "true";
      // 라벨로 전체를 고른 PR 은 버전만 바꿨어도 경로대로 모두 돌린다.
      const version = !full && isVersionOnly(changes);
      const classified = version
        ? forVersionOnly(classify(files))
        : classify(files);
      if (version) gradleQuality = false;
      if (
        !classified.hermes.run &&
        !version &&
        changesAnswerFields(files, sides)
      )
        classified.hermes = {
          run: true,
          because: "(모델이 답하는 JSON 칸 이름이 바뀜)",
        };
      pluginVersion =
        version && files.some((file) => file.startsWith("connectors/"));
      result = withoutSlow(classified, full);
      // 서버 없는 브라우저 spec 은 몇 분 걸리는 shard 와 달리 짧아, 브라우저 검사의 입력이 바뀐 PR 이면 라벨 없이도 돌린다.
      pure = classified.browser.run;
      // 전체 검사 라벨이 있으면 Draft 여도 모두 돌린다.
      light = process.env.PR_DRAFT === "true" && !full;
      if (light) {
        result = lightOnly(result);
        pure = false;
      }
    } else if (alreadyPassed) {
      const because = "(이 커밋의 전체 검사가 이미 통과함)";
      result = Object.fromEntries(
        JOBS.map((job) => [job, { run: false, because }]),
      );
      pure = false;
      jsQuality = false;
      gradleQuality = false;
    } else {
      result = Object.fromEntries(
        JOBS.map((job) => [
          job,
          event === "push"
            ? {
                run: LIGHT_JOBS.includes(job),
                because: "(main push 빠른 검사)",
              }
            : { run: true, because: `(${event || "PR 밖"} 실행)` },
        ]),
      );
      pure = result.browser.run;
    }
    // browser-pure 는 browser 의 경로 규칙을 그대로 써 따로 JOBS 에 두지 않는다. 판정은 ci-required.ts 가 한다.
    const lines = [
      ...JOBS.map((job) => `${job}=${result[job].run}`),
      `${PURE_OUTPUT}=${pure}`,
      `${JS_QUALITY_OUTPUT}=${jsQuality}`,
      `${GRADLE_QUALITY_OUTPUT}=${gradleQuality}`,
      `${PLUGIN_VERSION_OUTPUT}=${pluginVersion}`,
      `${LIGHT_OUTPUT}=${light}`,
      `${ALREADY_PASSED_OUTPUT}=${alreadyPassed}`,
    ];
    if (process.env.GITHUB_OUTPUT)
      appendFileSync(process.env.GITHUB_OUTPUT, `${lines.join("\n")}\n`);
    const table = [
      "| job | 실행 | 처음 맞은 파일 |",
      "| --- | --- | --- |",
      ...JOBS.map(
        (job) =>
          `| ${job} | ${result[job].run ? "돌림" : "건너뜀"} | ${result[job].because ?? ""} |`,
      ),
    ];
    if (process.env.GITHUB_STEP_SUMMARY)
      appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${table.join("\n")}\n`);
    console.log(lines.join("\n"));
    return;
  }
  console.error("사용법: node scripts/ci/select/ci-paths.mjs changes");
  process.exit(2);
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  main();
