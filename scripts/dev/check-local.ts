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
// 사용법: node scripts/dev/check-local.ts [--fast [--all] | --skip-browser] [브라우저 spec ...]
// --fast 는 PR 을 열기 전에 쓴다. 몇 분 안에 끝나는 단계만 돈다.
//   공개 정보, PR 크기, 파일 길이, 마이그레이션 버전과 새 SQL 의 COMMENT, 웹 typecheck, 웹 node 테스트, 루트 test/ 와 scripts/, 브라우저 이미지의 단위 테스트, 구조 규칙(archTest), 품질(코드 규칙, 포맷) 검사다.
//   바뀐 파일을 CI 의 경로 판정(scripts/ci/ci-paths.mjs 의 classify)으로 나눠, CI 가 돌리지 않을 단계는 건너뛰고 그 까닭을 출력한다.
//     CI 의 web job 이 돌지 않을 변경이면 web-typecheck, web-test 와 품질의 web 포맷 검사를 건너뛴다. 품질의 lint(oxlint)는 저장소 전체를 늘 본다.
//     CI 의 backend 와 quality job 이 함께 돌지 않을 변경이면 archTest 와 품질의 Gradle 검사(Checkstyle, Spotless)를 건너뛴다.
//     CI 의 quality job 이 돌지 않을 변경이면 품질 단계 전체를 건너뛴다. 그래도 JavaScript 와 TypeScript 가 바뀌었으면 lint 만 돈다.
//     공개 정보, PR 크기, 파일 길이, 단위 테스트는 늘 돈다.
//   --all 을 함께 주면 바뀐 경로와 상관없이 빠른 검사를 모두 돈다.
//   추적하지 않는 Markdown 파일이 있으면 경고하고 계속한다. 일부 문서 검사는 추적 파일만 보므로 stage 한 뒤 다시 확인한다.
//   공개 정보 검사는 push 하면 되돌릴 수 없으므로 빼지 않고 맨 앞에 둔다.
//   이 검사는 추적 파일의 지금 내용만 본다. 커밋 메시지와 앞 커밋에 넣었다 지운 값은 push 전에 직접 확인한다.
//   SQL·Java 마이그레이션이나 purge fixture 가 바뀌면 PurgeClassificationTest 만 추가로 돌린다.
//   평가 묶음이 바뀌면 EvalBundlesTest, profile 설치 코드나 fos-ctx 가 바뀌면 Hermes 설치 대조 테스트를 추가로 돌린다.
//   플러그인의 버전 파일(.claude-plugin/plugin.json), CHANGELOG.md, assistant.json 이 바뀌면 인자 카탈로그 계약 자료 대조 테스트를 돌린다.
//   그 테스트는 플러그인의 생성 entry(dist)를 읽으므로 CI 의 hermes-python job 처럼 플러그인마다 lockfile 설치와 build 를 먼저 한다.
//   contracts/ 아래가 바뀌면 CI unit job 과 같은 계약 변경 조각 검사(scripts/contracts/changes.ts check)를 origin/main 과의 공통 조상부터 HEAD 까지 돌린다.
//   그 검사는 커밋만 읽으므로 커밋하지 않은 계약 변경이 있으면 알리고, 커밋한 뒤 다시 돌려야 확인된다.
//   어느 경로가 어느 테스트를 부르는지는 check-local-select.ts 의 FAST_TEST_PATHS 가 갖는다.
//   경로는 origin/main 과의 공통 조상부터 작업 트리까지 비교하고, 이름 변경 전후 경로와 추적하지 않은 파일도 포함한다.
//   비교 기준이 없으면 모든 단계를 돌린다. 바뀐 파일이 없으면 특정 경로에 한정된 테스트만 건너뛴다.
//   나머지 backend 테스트, MySQL, 웹 빌드, 커넥터, Hermes 는 PR CI 가 확인한다.
//   브라우저 shard 와 e2e 는 PR CI 도 「검사:전체」 라벨이 있을 때만 돌고, 6시간마다 도는 main 정기 실행이 확인한다.
//   금융 대역을 실행하지 않는 --fast 에서는 tossinvest 의존성을 설치하지 않는다.
// 전체 검사는 tossinvest 의존성을 설치하기 전에 로컬 bun 버전을 .tool-versions 의 bun(CI 의 `bun-version-file` 이 읽는 값)과 비교해 다르면 알린다(멈추지 않는다).
// 인자는 브라우저 검사에만 넘긴다. 인자가 없으면 브라우저 검사 전체를 돌린다.
// 화면을 고쳤는데 --fast 를 쓰지 않을 때는 고친 화면과 그 컴포넌트를 쓰는 화면의 spec 을 준다.
// CI 가 돌지 못하면 머지 전에 인자 없이 전체를 돌린다.
//
// 종료 코드: 0 모두 통과, 1 어느 단계가 실패, 2 사용법이나 Node 버전 오류.
// 단계의 명령은 PATH 에서 찾는다(node, pnpm, bun, git, python3). 저장소의 TypeScript 검사 스크립트만 이 프로세스의 Node 로 부른다.
// pnpm 이 없으면 web-install 전에 멈춘다. Homebrew mise 2026.12.2 미만은 Sigstore 신뢰 루트 서버의 TLS 1.3 에 접속하지 못해 서명 확인이 실패하고, pnpm 버전을 낮춰도 깨끗한 설치는 같이 실패한다.
import { spawnSync, type SpawnSyncOptions } from "node:child_process";
import {
  closeSync,
  existsSync,
  mkdtempSync,
  openSync,
  readdirSync,
  readFileSync,
  rmSync,
  rmdirSync,
  writeSync,
} from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { type FastTest, fastPlan } from "./check-local-select.ts";

// 저장소 root 는 이 파일의 두 단계 위다. 셸의 `cd "$(dirname "$0")/../.." && pwd` 처럼 링크를 풀지 않은 경로를 쓴다.
const ROOT = resolve(
  dirname(process.argv[1] ?? fileURLToPath(import.meta.url)),
  "../..",
);

// CI 의 hermes job 과 같은 버전이어야 한다. 다른 버전이 깔려 있으면 맞춰 설치한 뒤 검사한다.
const HERMES_YAML_REQUIREMENT = "PyYAML==6.0.3";
const HERMES_REQUIREMENTS = [
  "mcp==2.0.0",
  HERMES_YAML_REQUIREMENT,
  "Pillow==12.3.0",
];

/** 단계 하나가 할 일. 출력은 받은 fd(단계 로그)로 보내고 종료 코드를 돌려준다. */
type Action = (out: number) => number;

/** 단계 실패. message 는 실패한 단계 이름이다. main 이 마지막 줄 `실패: <단계>` 로 보인다. */
class StepFailed extends Error {}

/** 명령 하나를 돌려 종료 코드를 돌려준다. out 이 있으면 표준 출력과 오류를 그 fd 로 보낸다. */
function run(
  command: string,
  args: string[],
  options: SpawnSyncOptions = {},
  out?: number,
): number {
  const result = spawnSync(command, args, {
    stdio: out === undefined ? "inherit" : ["inherit", out, out],
    ...options,
  });
  if (result.error) {
    const message = `${command}: ${result.error.message}\n`;
    if (out === undefined) process.stderr.write(message);
    else writeSync(out, message);
    return 127;
  }
  // 신호로 끝나 종료 코드가 없으면 실패로 본다.
  return result.status ?? 1;
}

/** 명령을 차례로 돌리고 처음 실패한 종료 코드를 돌려준다(셸의 a && b && c). */
function chain(...steps: Array<() => number>): number {
  for (const step of steps) {
    const status = step();
    if (status !== 0) return status;
  }
  return 0;
}

function capture(
  command: string,
  args: string[],
): { status: number; stdout: string } {
  const result = spawnSync(command, args, {
    encoding: "utf8",
    stdio: ["inherit", "pipe", "inherit"],
  });
  return {
    status: result.error ? 127 : (result.status ?? 1),
    stdout: result.stdout ?? "",
  };
}

/** grep -A3 '^알림:' 과 같게 알림 줄과 그 뒤 세 줄을 낸다. 떨어진 묶음 사이에는 -- 를 둔다. */
export function noticeLines(log: string): string[] {
  const lines = log.split("\n");
  if (lines.at(-1) === "") lines.pop();
  const shown: string[] = [];
  let last = -1;
  let until = -1;
  lines.forEach((line, index) => {
    if (line.startsWith("알림:")) until = index + 3;
    if (index > until) return;
    if (last >= 0 && index > last + 1) shown.push("--");
    shown.push(line);
    last = index;
  });
  return shown;
}

/** tail -n 40 과 같게 끝 40줄을 낸다. 마지막 줄바꿈이 없으면 그대로 둔다. */
export function tail(log: string, count = 40): string {
  const ends = log.endsWith("\n");
  const lines = (ends ? log.slice(0, -1) : log).split("\n");
  if (log === "") return "";
  return lines.slice(-count).join("\n") + (ends ? "\n" : "");
}

/** origin/main 과의 공통 조상부터 작업 트리까지 바뀐 파일과 추적하지 않은 파일. 비교 기준을 구하지 못하면 null. */
function changedSinceBase(): string[] | null {
  const base = capture("git", [
    "-C",
    ROOT,
    "merge-base",
    "origin/main",
    "HEAD",
  ]);
  if (base.status !== 0 || base.stdout.trim() === "") return null;
  // -z 로 받아 한글이나 공백이 든 경로도 따옴표 없이 그대로 읽는다. 이름 변경은 옛 경로와 새 경로를 모두 낸다.
  const changed = capture("git", [
    "-C",
    ROOT,
    "diff",
    "--name-only",
    "--no-renames",
    "-z",
    base.stdout.trim(),
  ]);
  const untracked = capture("git", [
    "-C",
    ROOT,
    "ls-files",
    "-z",
    "--others",
    "--exclude-standard",
  ]);
  if (changed.status !== 0 || untracked.status !== 0) return null;
  return [
    ...changed.stdout.split("\0"),
    ...untracked.stdout.split("\0"),
  ].filter(Boolean);
}

function main(argv: string[]): number {
  const args = [...argv];
  let fast = false;
  let all = false;
  let skipBrowser = false;
  if (args[0] === "--fast") {
    fast = true;
    skipBrowser = true;
    args.shift();
    if (args[0] === "--all") {
      all = true;
      args.shift();
    }
  } else if (args[0] === "--skip-browser") {
    skipBrowser = true;
    args.shift();
  }
  if (args[0]?.startsWith("--")) {
    console.error(
      `옵션은 --fast [--all] 나 --skip-browser 중 하나만 맨 앞에 준다: ${args[0]}`,
    );
    return 2;
  }
  if (skipBrowser && args.length > 0) {
    console.error(
      "--fast 나 --skip-browser 와 브라우저 spec 을 함께 줄 수 없다.",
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

  const tmpRoot = resolve(process.env.TMPDIR || "/tmp");
  const logDir = mkdtempSync(join(tmpRoot, "fos-assistant-check."));
  let status = 1;
  try {
    status = checks(logDir, fast, all, skipBrowser, args);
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

function checks(
  logDir: string,
  fast: boolean,
  all: boolean,
  skipBrowser: boolean,
  specs: string[],
): number {
  const seconds = () => Math.floor(Date.now() / 1000);

  // 단계를 돌린다. 실패하면 StepFailed 를 던진다. allowFailure 면 던지지 않고 false 를 돌려준다.
  function step(name: string, action: Action, allowFailure = false): boolean {
    const log = join(logDir, `${name}.log`);
    const started = seconds();
    process.stdout.write(name.padEnd(16));
    const fd = openSync(log, "w");
    let code: number;
    try {
      code = action(fd);
    } finally {
      closeSync(fd);
    }
    const output = readFileSync(log, "utf8");
    if (code === 0) {
      console.log(`통과 (${seconds() - started}초)`);
      // 통과해도 검사 범위가 줄었다는 알림은 보인다. 공개 정보 검사는 값 목록이 없으면 형태만 검사하고 통과한다.
      if (name === "pr-size") process.stdout.write(output);
      else for (const line of noticeLines(output)) console.log(line);
      if (name === "public-safe") rmSync(log, { force: true });
      return true;
    }
    console.log(`실패 (${seconds() - started}초)`);
    console.error(`--- ${log} 의 끝 ---`);
    process.stderr.write(tail(output));
    if (name === "public-safe") {
      rmSync(log, { force: true });
      console.error(
        "공개 정보 검사 로그는 비공개 값이 남지 않도록 보존하지 않는다.",
      );
    } else {
      console.error(`원본 로그: ${log}`);
    }
    if (allowFailure) return false;
    throw new StepFailed(name);
  }

  const cmd =
    (command: string, args: string[], cwd?: string): Action =>
    (out) =>
      run(command, args, cwd ? { cwd } : {}, out);
  const web = join(ROOT, "web");

  function warnUntrackedDocs(): void {
    const listed = spawnSync(
      "git",
      [
        "-C",
        ROOT,
        "ls-files",
        "-z",
        "--others",
        "--exclude-standard",
        "--",
        "*.md",
      ],
      { encoding: "utf8", stdio: ["inherit", "pipe", "inherit"] },
    );
    const files = (listed.stdout ?? "").split("\0").filter(Boolean);
    if (files.length === 0) return;
    console.log(
      "알림: 추적하지 않는 Markdown 파일이 있다. 일부 문서 검사에서 빠질 수 있으므로 stage 한 뒤 다시 검사한다(계속 진행).",
    );
    for (const file of files) console.log(`  ${file}`);
  }

  const checkPrSize: Action = (out) => {
    const branch = spawnSync("git", ["-C", ROOT, "branch", "--show-current"], {
      encoding: "utf8",
      stdio: ["inherit", "pipe", out],
    });
    const base = spawnSync(
      "git",
      ["-C", ROOT, "merge-base", "origin/main", "HEAD"],
      { stdio: ["inherit", "ignore", "ignore"] },
    );
    if ((branch.stdout ?? "").trim() === "main" || base.status !== 0) {
      writeSync(
        out,
        "알림: main 브랜치이거나 공통 조상을 구할 수 없어 PR 크기를 건너뛴다.\n",
      );
      return 0;
    }
    return run(
      "node",
      ["scripts/pr/pr-size.mjs", "origin/main", "HEAD"],
      { cwd: ROOT },
      out,
    );
  };

  // 브라우저 빌드와 개발 서버가 남긴 검증 파일에는 지워진 라우트가 있을 수 있다.
  const checkWebTypes: Action = (out) =>
    chain(
      () => {
        for (const types of [".next/types", ".next/dev/types"])
          rmSync(join(web, types), { recursive: true, force: true });
        return 0;
      },
      () => run("pnpm", ["--dir", web, "exec", "next", "typegen"], {}, out),
      () => run("pnpm", ["--dir", web, "typecheck"], {}, out),
    );

  const buildWeb: Action = (out) =>
    run(
      "pnpm",
      ["--dir", web, "build"],
      {
        env: {
          ...process.env,
          AUTH_SECRET: "build-time-placeholder",
          ASSISTANT_JWT_SECRET: "build-time-placeholder",
          CONTROL_PLANE_BASE_URL: "http://build-time-placeholder",
          AUTH_GOOGLE_ID: "build-time-placeholder",
          AUTH_GOOGLE_SECRET: "build-time-placeholder",
        },
      },
      out,
    );

  const checkHermes =
    (requirements: string[], ...args: string[]): Action =>
    (out) => {
      const probe = spawnSync("python3", ["-", ...requirements], {
        cwd: ROOT,
        input: [
          "import importlib.metadata as metadata",
          "import sys",
          "",
          "for requirement in sys.argv[1:]:",
          '    name, wanted = requirement.split("==")',
          "    try:",
          "        if metadata.version(name) != wanted:",
          "            sys.exit(1)",
          "    except metadata.PackageNotFoundError:",
          "        sys.exit(1)",
          "",
        ].join("\n"),
        stdio: ["pipe", out, out],
      });
      if (probe.error || probe.status !== 0) {
        const installed = run(
          "python3",
          ["-m", "pip", "install", ...requirements],
          { cwd: ROOT },
          out,
        );
        if (installed !== 0) return installed;
      }
      return run(
        "python3",
        ["-m", "unittest", "discover", "-s", "hermes/tests", ...args],
        { cwd: ROOT },
        out,
      );
    };
  // CI 의 hermes-python job 처럼 assistant.json 이 있는 플러그인마다 의존성과 생성 entry 를 준비한 뒤 테스트 하나만 돌린다.
  const checkCatalog: Action = (out) => {
    const connectors = join(ROOT, "connectors");
    const prepared = (
      existsSync(connectors)
        ? readdirSync(connectors, { withFileTypes: true })
        : []
    )
      .filter(
        (entry) =>
          entry.isDirectory() &&
          existsSync(join(connectors, entry.name, "assistant.json")),
      )
      .map((entry) => join(connectors, entry.name));
    return chain(
      ...prepared.flatMap((dir) => [
        () =>
          run("bun", ["install", "--cwd", dir, "--frozen-lockfile"], {}, out),
        () => run("bun", ["run", "--cwd", dir, "build"], {}, out),
      ]),
      () =>
        checkHermes(
          [HERMES_YAML_REQUIREMENT],
          "-p",
          "test_connector_argument_labels.py",
          "-k",
          "test_consumer_fixture_matches_actual_python_producer",
        )(out),
    );
  };
  // CI 는 PR 의 base 와 head 브랜치 이름을 넘긴다. 로컬은 origin/main 과의 공통 조상과 지금 브랜치 이름으로 같은 판정을 한다.
  const checkContractFragments: Action = (out) => {
    const base = capture("git", [
      "-C",
      ROOT,
      "merge-base",
      "origin/main",
      "HEAD",
    ]).stdout.trim();
    // PR 크기 단계처럼 공통 조상이 없으면 알리고 넘어간다. 판정은 PR CI 의 같은 검사가 한다.
    if (base === "") {
      writeSync(
        out,
        "알림: 공통 조상을 구할 수 없어 계약 변경 조각 검사를 건너뛴다. PR CI 가 확인한다.\n",
      );
      return 0;
    }
    if (
      capture("git", [
        "-C",
        ROOT,
        "status",
        "--porcelain",
        "--",
        "contracts",
      ]).stdout.trim() !== ""
    )
      writeSync(
        out,
        "알림: 커밋하지 않은 계약 변경은 이 검사가 보지 않는다. 커밋한 뒤 다시 돌린다.\n",
      );
    const headRef = capture("git", [
      "-C",
      ROOT,
      "branch",
      "--show-current",
    ]).stdout.trim();
    return run(
      process.execPath,
      [
        join(ROOT, "scripts/contracts/changes.ts"),
        "check",
        "--base",
        base,
        "--head",
        "HEAD",
        ...(headRef ? ["--head-ref", headRef] : []),
      ],
      { cwd: ROOT },
      out,
    );
  };
  const fastTests: Record<FastTest, Action> = {
    "purge-classification": cmd(
      "./gradlew",
      ["test", "--tests", "*PurgeClassificationTest"],
      join(ROOT, "backend"),
    ),
    "eval-bundles": cmd(
      "./gradlew",
      [":core:test", "--tests", "*EvalBundlesTest"],
      join(ROOT, "backend"),
    ),
    "profile-install": checkHermes(
      [HERMES_YAML_REQUIREMENT],
      "-p",
      "test_dashboard_profile_api_connector_install_plugin.py",
    ),
    "plugin-catalog": checkCatalog,
    "contract-fragments": checkContractFragments,
  };

  const fileLength = cmd("node", [
    join(ROOT, "scripts/checks/check-file-length.mjs"),
  ]);
  const webInstall = cmd("pnpm", [
    "--dir",
    web,
    "install",
    "--frozen-lockfile",
  ]);
  // 없는 pnpm 은 mise 가 받다가 서명 확인에서 실패한다. 그 오류만 보면 버전을 내리게 되므로, web-install 전에 까닭을 적는다.
  const ensurePnpm = (): number => {
    const version = spawnSync("pnpm", ["--version"], { encoding: "utf8" });
    if (!version.error && version.status === 0) return 0;
    console.error(
      "pnpm 을 실행하지 못했다. Homebrew mise 2026.12.2 미만은 Sigstore 신뢰 루트 서버(TLS 1.3)에 접속하지 못해 pnpm 서명 확인이 실패한다. " +
        "pnpm 버전을 낮춰도 깨끗한 설치는 같이 실패한다. mise 2026.12.2 이상으로 맞춘 뒤 저장소 root 에서 `mise install` 을 다시 돌린다.",
    );
    const detail =
      `${version.stderr ?? ""}${version.error?.message ?? ""}`.trim();
    if (detail) console.error(detail);
    return 1;
  };
  const webTest = cmd("pnpm", ["--dir", web, "test:node"]);
  // CI 의 unit job 처럼 브라우저 이미지의 테스트도 함께 돈다.
  const unit: Action = (out) =>
    chain(
      () =>
        cmd(
          "node",
          ["--test", "test/**/*.test.ts", "scripts/**/*.test.ts"],
          ROOT,
        )(out),
      () =>
        cmd(
          "npm",
          ["ci", "--omit=dev", "--ignore-scripts"],
          join(ROOT, "browser-image"),
        )(out),
      () => cmd("node", ["--test", "browser-image/**/*.test.ts"], ROOT)(out),
    );
  // 저장소의 TypeScript 검사 스크립트는 이 프로세스의 Node 로 부른다.
  const script = (path: string, ...args: string[]): Action =>
    cmd(process.execPath, [join(ROOT, path), ...args], ROOT);
  const publicSafe = script("scripts/checks/check-public-safe.ts");
  const quality = script("scripts/checks/quality.ts", "check");
  const archTest = cmd("./gradlew", ["archTest"], join(ROOT, "backend"));

  console.log(`임시 로그(성공 시 삭제, 실패 시 보존): ${logDir}`);
  if (fast) {
    warnUntrackedDocs();
    const files = all ? null : changedSinceBase();
    if (!all && files === null)
      console.log("알림: 비교 기준을 구할 수 없어 빠른 검사를 모두 돌린다.");
    const plan = fastPlan(files, all);
    if (plan.skipped.length > 0) {
      console.log("바뀐 경로로 건너뛰는 단계(모두 돌리려면 --fast --all):");
      for (const reason of plan.skipped) console.log(`  ${reason}`);
    }
    step("public-safe", publicSafe);
    const prSizePassed = step("pr-size", checkPrSize, true);
    step("file-length", fileLength);
    // 품질 단계의 oxlint 와 커넥터 oxfmt 가 web 의 의존성을 쓰므로 품질만 돌 때도 설치한다.
    if (plan.web || plan.quality || plan.lint) {
      if (ensurePnpm() !== 0) throw new StepFailed("pnpm");
      step("web-install", webInstall);
    }
    step(
      "migration-versions",
      cmd(
        "node",
        ["scripts/checks/check-migration-versions.mjs", "--check-comments"],
        ROOT,
      ),
    );
    step(
      "plugin-versions",
      script("scripts/checks/check-plugin-versions.ts", "origin/main"),
    );
    for (const name of plan.tests) step(name, fastTests[name]);
    if (plan.web) {
      step("web-typecheck", checkWebTypes);
      step("web-test", webTest);
    }
    step("unit", unit);
    // 구조 규칙은 Gradle 의 test 가 돌리고 qualityCheck 에는 없다. --fast 는 test 를 돌리지 않으므로 따로 부른다.
    if (plan.gradle) step("arch-test", archTest);
    if (!plan.quality && plan.lint)
      step("lint", cmd("pnpm", ["--dir", web, "lint"]));
    if (plan.quality) {
      const skip = [
        ...(plan.gradle ? [] : ["--skip-backend"]),
        ...(plan.web ? [] : ["--skip-web"]),
      ];
      step(
        "quality",
        skip.length === 0
          ? quality
          : script("scripts/checks/quality.ts", "check", ...skip),
      );
    }
    if (!prSizePassed) {
      console.error(
        "나머지 빠른 검사를 통과했다. PR 크기 단계가 오류로 실패했다.",
      );
      throw new StepFailed("pr-size");
    }
    console.log("빠른 검사를 모두 통과했다. 나머지는 PR CI 가 확인한다.");
    return 0;
  }
  if (specs.length > 0)
    console.log(`브라우저 검사는 인자로 준 spec 만 돌린다: ${specs.join(" ")}`);
  // 파일 길이는 무거운 검사 전에 먼저 실패시킨다. 마지막 quality 단계에서도 독립 실행을 위해 다시 확인한다.
  step("file-length", fileLength);
  if (ensurePnpm() !== 0) throw new StepFailed("pnpm");
  step("web-install", webInstall);
  if (!skipBrowser)
    step(
      "playwright",
      cmd("pnpm", ["--dir", web, "exec", "playwright", "install", "chromium"]),
    );
  step(
    "bun-version",
    cmd("node", [join(ROOT, "scripts/dev/check-bun-version.ts")]),
  );
  step(
    "tossinvest-install",
    cmd("bun", [
      "install",
      "--frozen-lockfile",
      "--cwd",
      join(ROOT, "connectors/tossinvest"),
    ]),
  );
  step("backend", cmd("./gradlew", ["test"], join(ROOT, "backend")));
  step(
    "migration-versions",
    cmd("node", ["scripts/checks/check-migration-versions.mjs"], ROOT),
  );
  step("mysql-migration", script("scripts/checks/check-mysql-migration.ts"));
  step("web-typecheck", checkWebTypes);
  step("web-test", webTest);
  step("web-build", buildWeb);
  if (!skipBrowser)
    step("browser", cmd("pnpm", ["--dir", web, "test:browser", ...specs]));
  else
    console.log(
      "관련 화면 spec 이 없어 브라우저 검사를 생략한다. 전체 검사는 PR CI 가 확인한다.",
    );
  step("e2e", cmd("node", ["test/e2e/run.ts"], ROOT));
  step("unit", unit);
  step("connectors", script("scripts/checks/check-connectors.ts"));
  step("hermes", checkHermes(HERMES_REQUIREMENTS));
  step("public-safe", publicSafe);
  step("quality", quality);
  console.log("모두 통과했다");
  return 0;
}

if (import.meta.main) process.exitCode = main(process.argv.slice(2));
