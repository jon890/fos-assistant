#!/usr/bin/env node
// 코드 규칙: rule-45. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// backend 와 web 의 품질 검사를 한 번에 돌리거나 자동으로 고칠 수 있는 것을 고친다.
//
//   node scripts/checks/quality.ts check  파일을 바꾸지 않고 검사한다. backend 와 web 을 모두 돌린 뒤 하나라도 실패하면 1 로 끝난다.
//   node scripts/checks/quality.ts fix    사람이 판단하지 않아도 되는 것만 고친 뒤 check 를 돌린다. 새 위반을 기준 파일에 더하지 않는다.
//   check 뒤에 --skip-backend 나 --skip-web 을 주면 그쪽 검사를 건너뛴다. check-local.ts --fast 가 바뀐 경로로 정해 넘긴다.
//   --skip-web 은 web 의 포맷 검사만 건너뛴다. lint(oxlint)는 저장소 전체를 1초 안에 보므로 늘 돈다.
//   ArchUnit 구조 규칙은 backend 의 test 가 돌리므로 check 에 들지 않는다. fix 만 archTest 로 기준을 줄인다.
//
// 규칙은 backend 는 ArchitectureRules.java 와 backend/config/checkstyle/ 이, JavaScript 와 TypeScript 는 저장소 root 의 oxlint.config.ts 가 갖는다.
// 기준 파일을 다루는 방법은 backend/docs/code-architecture.md 와 docs/code-rules/rule-45.md 에 있다.
import { spawnSync } from "node:child_process";
import { closeSync, existsSync, mkdirSync, openSync, rmSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = fileURLToPath(new URL("../..", import.meta.url));
const BACKEND = join(ROOT, "backend");
const WEB = join(ROOT, "web");

function usage(): void {
  console.error("사용법: node scripts/checks/quality.ts <check|fix>");
  console.error(
    "  check  파일을 바꾸지 않고 검사한다. --skip-backend, --skip-web 으로 한쪽을 건너뛴다",
  );
  console.error("  fix    자동으로 고칠 수 있는 것을 고친 뒤 check 를 돌린다");
}

/** 명령을 돌려 종료 코드를 돌려준다. 실패해도 멈추지 않는다. output 을 주면 표준 출력을 그 파일에 쓴다. */
function run(
  command: string,
  args: string[],
  cwd = ROOT,
  output?: string,
): number {
  const fd = output === undefined ? undefined : openSync(output, "w");
  const result = spawnSync(command, args, {
    cwd,
    stdio: ["inherit", fd ?? "inherit", "inherit"],
  });
  if (fd !== undefined) closeSync(fd);
  if (result.error) {
    console.error(`${command}: ${result.error.message}`);
    return 127;
  }
  return result.status ?? 1;
}

// 단계의 종료 코드를 알린다.
function describe(name: string, code: number): void {
  console.log(
    code === SKIPPED
      ? `${name}: 건너뜀`
      : code === 0
        ? `${name}: 통과`
        : `${name}: 실패 (종료 코드 ${code})`,
  );
}

// 건너뛴 단계의 종료 코드. 통과와 구분해 알린다.
const SKIPPED = -1;

function runCheck(
  skip: { backend: boolean; web: boolean } = { backend: false, web: false },
): number {
  const fileLength = run("node", [
    join(ROOT, "scripts/checks/check-file-length.mjs"),
  ]);
  // --continue: 앞 검사가 실패해도 나머지를 돌려 한 번에 모든 위반을 본다.
  const backend = skip.backend
    ? SKIPPED
    : run("./gradlew", ["qualityCheck", "--continue"], BACKEND);
  // 옛 보고서를 읽어 이미 고친 위반을 보이지 않도록 지우고 시작한다.
  const lintReport = join(WEB, "build/oxlint-report.json");
  rmSync(lintReport, { force: true });
  mkdirSync(join(WEB, "build"), { recursive: true });
  // JSON 보고서는 파일로 받는다. 실패한 위반과 경고는 quality-report.mjs 가 같은 JSON 에서 뽑는다.
  // --silent: pnpm 이 표준 출력에 내는 실행 줄(`> ... lint`)이 보고서에 섞이면 JSON 으로 읽지 못한다.
  const lint = run(
    "pnpm",
    ["--silent", "--dir", WEB, "lint", "--format", "json"],
    ROOT,
    lintReport,
  );
  const format = skip.web ? SKIPPED : run("pnpm", ["format:check"], WEB);
  const connectorFormat = run("node", [
    join(ROOT, "scripts/checks/format-connectors.mjs"),
    "check",
  ]);

  console.log("");
  describe("파일 길이", fileLength);
  describe("backend (qualityCheck)", backend);
  describe("lint (oxlint)", lint);
  describe("web (format:check)", format);
  describe("커넥터 TypeScript (oxfmt)", connectorFormat);
  console.log("");
  // 보고서 도구가 실패하면 그 종료 코드로 끝낸다.
  const report = run("node", [join(ROOT, "scripts/checks/quality-report.mjs")]);
  if (report !== 0) return report;

  return [fileLength, backend, lint, format, connectorFormat].every(
    (code) => code === 0 || code === SKIPPED,
  )
    ? 0
    : 1;
}

// fix: 앞 단계가 실패해도 다음 단계로 가고, 끝에 check 로 남은 위반을 본다.
function runFix(): number {
  const rewrite = run("./gradlew", ["rewriteChanged"], BACKEND);
  // archTest 는 고친 위반을 기준에서 빼기만 한다. 새 위반은 그대로 실패한다.
  const spotless = run(
    "./gradlew",
    [
      "spotlessApply",
      "archTest",
      "--rerun",
      "-Parchunit.freeze.store.default.allowStoreUpdate=true",
    ],
    BACKEND,
  );
  const lintFix = run("pnpm", [
    "--dir",
    WEB,
    "lint",
    "--fix",
    "--prune-suppressions",
  ]);
  const format = run("pnpm", ["format:changed"], WEB);
  const connectorFormat = run("node", [
    join(ROOT, "scripts/checks/format-connectors.mjs"),
    "fix",
  ]);

  console.log("");
  describe("OpenRewrite (rewriteChanged)", rewrite);
  describe("Spotless 와 ArchUnit 기준 줄이기", spotless);
  describe("oxlint --fix --prune-suppressions", lintFix);
  describe("oxfmt (format:changed)", format);
  describe("커넥터 TypeScript (oxfmt)", connectorFormat);
  console.log("");
  console.log("남은 위반을 확인하려고 check 를 돌린다.");
  const status = runCheck();
  if (status !== 0) {
    console.log("");
    console.log(
      "사람이 판단할 위반이 남았다. 위 목록을 직접 고친다. 새 위반은 기준 파일에 더하지 않는다.",
    );
  }
  return status;
}

function main(args: string[]): number {
  const [mode, ...options] = args;
  const known = ["--skip-backend", "--skip-web"];
  if (
    (mode !== "check" && mode !== "fix") ||
    (mode === "fix" && options.length > 0) ||
    options.some((option) => !known.includes(option))
  ) {
    usage();
    return 2;
  }
  if (!existsSync(join(WEB, "node_modules"))) {
    console.error(
      "web/node_modules 가 없다. 먼저 'cd web && pnpm install --frozen-lockfile' 을 실행한다.",
    );
    return 1;
  }
  return mode === "check"
    ? runCheck({
        backend: options.includes("--skip-backend"),
        web: options.includes("--skip-web"),
      })
    : runFix();
}

if (import.meta.main) process.exitCode = main(process.argv.slice(2));
