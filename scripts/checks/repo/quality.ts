#!/usr/bin/env node
// 코드 규칙: rule-45. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// backend 와 web 의 품질 검사를 한 번에 돌리거나 자동으로 고칠 수 있는 것을 고친다.
//
//   node scripts/checks/repo/quality.ts check  파일을 바꾸지 않고 검사한다. backend 와 web 을 모두 돌린 뒤 하나라도 실패하면 1 로 끝난다.
//   node scripts/checks/repo/quality.ts fix    사람이 판단하지 않아도 되는 것만 고친 뒤 check 를 돌린다. 새 위반을 ArchUnit 기준 파일에 더하지 않는다.
//   ArchUnit 구조 규칙은 backend 의 test 가 돌리므로 check 에 들지 않는다. fix 만 archTest 로 기준을 줄인다.
//   타입 없는 코드의 기준은 fix 도 낮추지 않는다. 정리가 끝난 뒤 check-untyped-code.ts fix 로 한 번에 낮춘다.
//
// 규칙은 backend 는 ArchitectureRules.java 와 backend/config/checkstyle/, check-untyped-code.ts 가, JavaScript 와 TypeScript 는 저장소 root 의 oxlint.config.ts 가 갖는다.
// ArchUnit 과 타입 없는 코드의 기준 파일을 다루는 방법은 backend/docs/code-architecture.md 에, lint 와 Checkstyle 의 위반과 예외는 docs/code-rules/rule-45.md 에 있다.
import { spawnSync } from "node:child_process";
import { closeSync, existsSync, mkdirSync, openSync, rmSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { gradleInvocation, JavaNotFoundError } from "../../lib/gradle-java.ts";

const ROOT = fileURLToPath(new URL("../../..", import.meta.url));
const BACKEND = join(ROOT, "backend");
const WEB = join(ROOT, "web");

function usage(): void {
  console.error(
    "사용법: node scripts/checks/repo/quality.ts <check [--skip-backend]|fix>",
  );
  console.error();
  console.error("  fix    자동으로 고칠 수 있는 것을 고친 뒤 check 를 돌린다");
}

/** 명령을 돌려 종료 코드를 돌려준다. 실패해도 멈추지 않는다. output 을 주면 표준 출력을 그 파일에 쓴다. */
function run(
  command: string,
  args: string[],
  cwd = ROOT,
  output?: string,
  env = process.env,
): number {
  const fd = output === undefined ? undefined : openSync(output, "w");
  const result = spawnSync(command, args, {
    cwd,
    env,
    stdio: ["inherit", fd ?? "inherit", "inherit"],
  });
  if (fd !== undefined) closeSync(fd);
  if (result.error) {
    console.error(`${command}: ${result.error.message}`);
    return 127;
  }
  return result.status ?? 1;
}

/** backend 에서 저장소의 Java 로 Gradle 을 돌린다. 그 Java 가 없으면 Gradle 을 부르지 않고 1 을 돌려준다. */
function gradle(args: string[]): number {
  try {
    const call = gradleInvocation(ROOT, args);
    return run(call.command, call.args, BACKEND, undefined, call.env);
  } catch (error) {
    if (!(error instanceof JavaNotFoundError)) throw error;
    console.error(error.message);
    return 1;
  }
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

/** 백엔드의 타입 없는 Map 과 글자 비교를 기준 파일과 견준다. Gradle 없이 1초 안팎에 끝나 --skip-backend 여도 돈다. */
function untypedCode(): number {
  return run("node", [
    join(ROOT, "scripts/checks/check-untyped-code.ts"),
    "check",
  ]);
}

function runCheck(skipBackend = false): number {
  const untyped = untypedCode();
  // --continue: 앞 검사가 실패해도 나머지를 돌려 한 번에 모든 위반을 본다.
  const backend = skipBackend
    ? SKIPPED
    : gradle([
        "qualityCheck",
        "--continue",
        // 모듈의 컴파일과 Checkstyle 을 함께 돌린다. 여러 작업이 도는 개발 컴퓨터에서는 CPU 를 더 다투지 않게 차례로 둔다.
        ...(process.env.CI ? ["--parallel"] : []),
      ]);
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
  const format = run("pnpm", ["format:check"], WEB);

  console.log("");
  describe("타입 없는 코드 (check-untyped-code)", untyped);
  describe("backend (qualityCheck)", backend);
  describe("lint (oxlint)", lint);
  describe("저장소 (format:check)", format);
  console.log("");
  // 보고서 도구가 실패하면 그 종료 코드로 끝낸다.
  const report = run("node", [
    join(ROOT, "scripts/checks/repo/quality-report.mjs"),
  ]);
  if (report !== 0) return report;

  return [untyped, backend, lint, format].every(
    (code) => code === 0 || code === SKIPPED,
  )
    ? 0
    : 1;
}

// fix: 앞 단계가 실패해도 다음 단계로 가고, 끝에 check 로 남은 위반을 본다.
function runFix(): number {
  const rewrite = gradle(["rewriteChanged"]);
  // archTest 는 고친 위반을 기준에서 빼기만 한다. 새 위반은 그대로 실패한다.
  const spotless = gradle([
    "spotlessApply",
    "archTest",
    "--rerun",
    "-Parchunit.freeze.store.default.allowStoreUpdate=true",
  ]);
  const lintFix = run("pnpm", ["--dir", WEB, "lint", "--fix"]);
  const format = run("pnpm", ["format:write"], WEB);

  console.log("");
  describe("OpenRewrite (rewriteChanged)", rewrite);
  describe("Spotless 와 ArchUnit 기준 줄이기", spotless);
  describe("oxlint --fix", lintFix);
  describe("oxfmt (format:write)", format);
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
  const known = ["--skip-backend"];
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
    ? runCheck(options.includes("--skip-backend"))
    : runFix();
}

if (import.meta.main) process.exitCode = main(process.argv.slice(2));
