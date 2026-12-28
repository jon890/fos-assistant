#!/usr/bin/env node
// push 전 로컬 검사를 차례로 돌린다. 돌리는 명령과 순서, 작업 폴더는 이 스크립트가 정본이다.
//
// 처음 받은 checkout 에서도 돌도록 필요한 의존성을 lockfile 로 설치한다.
// 전체 검사는 금융 대역이 쓰는 tossinvest 의존성도 준비하고, 브라우저 검사 때만 chromium 을 설치한다.
// `pnpm build` 에는 web/Dockerfile 과 같은 자리표시자 환경 변수를 준다.
//
// 실행마다 $TMPDIR 아래 새 폴더에 단계별 원본 로그를 남긴다(없으면 /tmp).
// 실패하면 마지막 40줄과 원본 로그의 절대 경로를 보이고, 출력의 마지막 줄을 `실패: <단계>` 로 끝낸다.
// 출력을 tail 로 줄여 읽어도 마지막 줄만으로 통과와 실패를 구분하게 하려는 것이다.
// PR 크기 단계는 경고 기준 초과와 층 섞임을 경고로만 보인다. 그 스크립트가 오류로 실패하면 기록하고 나머지 검사를 계속한다.
// 성공한 실행의 로그만 지우고, 실패한 실행의 로그는 조사할 수 있도록 보존한다.
// public-safe 출력에는 비공개 값이 있을 수 있어 성공·실패 모두 화면에 보인 뒤 로그를 지운다.
// 조사 뒤 로그 정리: rm -r -- "<출력한 원본 로그의 상위 폴더>". 자동으로 만료하지 않는다.
//
// --fast 는 20초 안팎에 끝나는 가벼운 단계만 돌고 끝난다. 대기열에 서지 않고, 나머지는 push 뒤 PR CI 가 확인한다.
// 그 밖의 실행은 가벼운 단계를 먼저 돌리고, 모두 통과했을 때만 나머지를 맥 공용 무거운 검사 대기열(orch slot heavy)에 넘긴다.
//   스스로 줄을 서므로 이 명령을 대기열로 감싸지 않는다. 감싸서 불러도 다시 줄을 서지 않고 모든 단계를 그 자리에서 돈다.
//   orch 가 없는 머신과 CI 에서는 줄을 서지 않고 모든 단계를 차례로 돈다. 어느 쪽이든 도는 단계는 같다.
//   PR 크기 단계가 오류로 실패하면 대기열에 넘기지 않고 멈춘다. 줄을 서지 않는 실행은 위처럼 나머지 검사를 계속한다.
//   검사하는 사이 파일이나 커밋이 바뀌면 공개 정보 검사를 포함한 가벼운 단계를 끝에 다시 돈다.
//   대기열 자체가 실패하면 마지막 줄이 `실패: 대기열(종료 코드 N)` 이다.
//
// 사용법: node scripts/dev/check-local.ts [--fast | --no-ci [--all] | --skip-browser] [브라우저 spec ...]
// --fast 는 push 전에 쓴다. 의존성을 설치하지 않는 가벼운 단계만 돈다.
//   공개 정보, PR 크기, 문서 길이 알림, 마이그레이션 버전과 새 SQL 의 COMMENT, 플러그인 버전 조각, 지시문 변경 파일, 바뀐 Java 파일의 중복 import, 백엔드의 타입 없는 Map 과 글자 비교 수 검사다. contracts/ 아래가 바뀌면 계약 변경 조각 검사도 돈다.
//   공개 정보 검사는 push 하면 되돌릴 수 없으므로 빼지 않고 맨 앞에 둔다.
//   이 검사는 추적 파일의 지금 내용만 본다. 커밋 메시지와 앞 커밋에 넣었다 지운 값은 push 전에 직접 확인한다.
//   lint(oxlint)는 CI 의 quality job 이 lint 를 돌릴 변경이면 저장소 전체를 본다. web 의존성이 없으면 건너뛰고 알린다.
//   중복 import 는 브랜치를 합칠 때 Git 이 충돌 없이 남긴 같은 줄만 본다. 다른 Checkstyle 규칙은 CI 가 본다.
//   타입, 테스트, 구조 규칙, 포맷은 돌지 않는다. push 한 뒤 PR 의 CI 가 확인한다. 백엔드(구조 규칙 포함)와 Hermes 테스트는 Ready 로 바꾼 뒤에만 CI 에서 돈다.
// --no-ci 는 CI 가 돌지 못할 때 push 전에 쓴다. 가벼운 단계 다음에 아래 단계를 더 돈다. 바쁜 맥에서는 수십 분이 걸린다.
//   웹 typecheck, 웹 node 테스트, 루트 test/ 와 scripts/, 브라우저 이미지의 단위 테스트, 구조 규칙(archTest), 품질(코드 규칙, 포맷) 검사다.
//   바뀐 파일을 CI 의 경로 판정(scripts/ci/select/ci-paths.mjs 의 classify)으로 나눠, CI 가 돌리지 않을 단계는 건너뛰고 그 까닭을 출력한다.
//     CI 의 web job 이 돌지 않을 변경이면 web-typecheck, web-test 와 품질의 web 포맷 검사를 건너뛴다. 품질의 lint(oxlint)는 저장소 전체를 늘 본다.
//     CI 의 backend 와 quality job 이 함께 돌지 않을 변경이면 archTest 와 품질의 Gradle 검사(Checkstyle, Spotless)를 건너뛴다.
//     CI 의 quality job 이 돌지 않을 변경이면 품질 단계 전체를 건너뛴다. 그래도 검사 대상이 바뀌었으면 lint 와 포맷은 따로 돈다.
//     공개 정보, PR 크기, 문서 길이 알림, 중복 import, 타입 없는 코드, 단위 테스트는 늘 돈다.
//   --all 을 함께 주면 바뀐 경로와 상관없이 빠른 검사를 모두 돈다. 전부터 쓰던 --fast --all 도 이 실행과 같다.
//   추적하지 않는 Markdown 파일이 있으면 경고하고 계속한다. 일부 문서 검사는 추적 파일만 보므로 stage 한 뒤 다시 확인한다.
//   SQL·Java 마이그레이션이나 purge fixture 가 바뀌면 PurgeClassificationTest 만 추가로 돌린다.
//   평가 묶음이 바뀌면 EvalBundlesTest, profile 설치 코드나 fos-ctx 가 바뀌면 Hermes 설치 대조 테스트를 추가로 돌린다.
//   connectors/ 아래가 바뀌면 플러그인 계약 테스트를 돌린다.
//   플러그인의 버전 파일(.claude-plugin/plugin.json), CHANGELOG.md, assistant.json 이 바뀌면 인자 카탈로그 계약 자료 대조 테스트를 돌린다.
//   두 테스트는 플러그인의 생성 entry(dist)를 읽으므로 CI 의 hermes-python job 처럼 플러그인마다 lockfile 설치와 build 를 먼저 한다.
//   contracts/ 아래가 바뀌면 CI quality job 과 같은 계약 변경 조각 검사(scripts/contracts/changes.ts check)를 origin/main 과의 공통 조상부터 HEAD 까지 돌린다.
//   그 검사는 커밋만 읽으므로 커밋하지 않은 계약 변경이 있으면 알리고, 커밋한 뒤 다시 돌려야 확인된다.
//   어느 경로가 어느 테스트를 부르는지는 check-local-select.ts 의 FAST_TEST_PATHS 가 갖는다.
//   경로는 origin/main 과의 공통 조상부터 작업 트리까지 비교하고, 이름 변경 전후 경로와 추적하지 않은 파일도 포함한다.
//   비교 기준이 없으면 모든 단계를 돌린다. 바뀐 파일이 없으면 특정 경로에 한정된 테스트만 건너뛴다.
//   나머지 backend 테스트, MySQL, 웹 빌드, 커넥터, Hermes 는 PR CI 가 확인한다.
//   브라우저 shard 와 e2e 는 PR CI 도 「검사:전체」 라벨이 있을 때만 돌고, 매시간 도는 main 정기 실행이 확인한다.
//   금융 대역을 실행하지 않는 --fast 와 --no-ci 에서는 tossinvest 의존성을 설치하지 않는다.
// 인자는 브라우저 검사에만 넘긴다. 인자가 없으면 브라우저 검사 전체를 돌린다.
// 화면을 고쳤는데 --fast 나 --no-ci 를 쓰지 않을 때는 고친 화면과 그 컴포넌트를 쓰는 화면의 spec 을 준다.
// CI 가 돌지 못하면 머지 전에 인자 없이 전체를 돌린다.
//
// 종료 코드: 0 모두 통과, 1 어느 단계가 실패, 2 사용법이나 Node 버전 오류.
// 단계의 명령은 PATH 에서 찾는다(node, pnpm, bun, git, python3). 저장소의 TypeScript 검사 스크립트만 이 프로세스의 Node 로 부른다.
// pnpm 이 없으면 web-install 전에 멈춘다. Homebrew mise 2026.12.2 미만은 Sigstore 신뢰 루트 서버의 TLS 1.3 에 접속하지 못해 서명 확인이 실패하고, pnpm 버전을 낮춰도 깨끗한 설치는 같이 실패한다.
import { mkdtempSync, rmSync, rmdirSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { capture, run } from "./check-local/check-local-actions.ts";
import {
  checks,
  FAILED_STEP_FILE,
  type Mode,
  QUEUED_LOG_DIR,
  StepFailed,
} from "./check-local/check-local-run.ts";
export { noticeLines, tail } from "./check-local/check-local-run.ts";

// 저장소 root 는 이 파일의 두 단계 위다. 셸의 `cd "$(dirname "$0")/../.." && pwd` 처럼 링크를 풀지 않은 경로를 쓴다.
const ROOT = resolve(
  dirname(process.argv[1] ?? fileURLToPath(import.meta.url)),
  "../..",
);

function main(argv: string[]): number {
  const args = [...argv];
  let mode: Mode = "full";
  let all = false;
  let skipBrowser = false;
  if (args[0] === "--fast" || args[0] === "--no-ci") {
    mode = args.shift() === "--fast" ? "light" : "fast";
    skipBrowser = true;
    if (args[0] === "--all") {
      mode = "fast";
      all = true;
      args.shift();
    }
  } else if (args[0] === "--skip-browser") {
    skipBrowser = true;
    args.shift();
  }
  if (args[0]?.startsWith("--")) {
    console.error(
      `옵션은 --fast, --no-ci [--all], --skip-browser 중 하나만 맨 앞에 준다: ${args[0]}`,
    );
    return 2;
  }
  if (skipBrowser && args.length > 0) {
    console.error(
      "--fast, --no-ci, --skip-browser 와 브라우저 spec 을 함께 줄 수 없다.",
    );
    return 2;
  }

  // test/e2e 와 루트 단위 테스트(test/**, scripts/**)는 PATH 의 Node 로 TypeScript 를 돌린다. 그 Node 를 본다.
  const version = capture("node", ["-p", "process.versions.node"]);
  if (version.status !== 0) return version.status;
  if (
    run("node", [
      "-e",
      'const [a]=process.versions.node.split(".").map(Number); process.exit(a>=24?0:1)',
    ]) !== 0
  ) {
    console.error(
      `Node 24 이상이 필요하다. 지금은 ${version.stdout.trim()} 이다.`,
    );
    return 2;
  }

  // 대기열로 넘겨받은 실행이다. 로그 폴더를 지우는 일과 마지막 줄은 줄을 세운 쪽이 맡는다.
  const queuedLogDir = process.env[QUEUED_LOG_DIR];
  if (queuedLogDir) {
    // 단위 테스트가 부르는 check-local.ts 까지 물려받아 가벼운 단계를 건너뛰지 않게 지운다.
    delete process.env[QUEUED_LOG_DIR];
    try {
      return checks(ROOT, queuedLogDir, mode, all, skipBrowser, args, true);
    } catch (error) {
      if (!(error instanceof StepFailed)) throw error;
      writeFileSync(join(queuedLogDir, FAILED_STEP_FILE), error.message);
      return 1;
    }
  }

  const tmpRoot = resolve(process.env.TMPDIR || "/tmp");
  const logDir = mkdtempSync(join(tmpRoot, "fos-assistant-check."));
  let status = 1;
  try {
    status = checks(ROOT, logDir, mode, all, skipBrowser, args, false);
  } catch (error) {
    if (!(error instanceof StepFailed)) throw error;
    status = 1;
    console.error(`실패: ${error.message}`);
  } finally {
    if (status === 0) rmSync(logDir, { recursive: true, force: true });
    else
      try {
        rmdirSync(logDir);
      } catch {
        /* 실패 로그가 남아 있으면 지우지 않는다 */
      }
  }
  return status;
}

if (import.meta.main) process.exitCode = main(process.argv.slice(2));
