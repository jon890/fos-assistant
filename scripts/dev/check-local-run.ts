import { spawnSync } from "node:child_process";
import { closeSync, openSync, readFileSync, rmSync, writeSync } from "node:fs";
import { join } from "node:path";
import {
  actions,
  type Action,
  capture,
  chain,
  HERMES_REQUIREMENTS,
  HERMES_YAML_REQUIREMENT,
  run,
} from "./check-local-actions.ts";
import { type FastTest, fastPlan } from "./check-local-select.ts";
import { gradleInvocation, JavaNotFoundError } from "../lib/gradle-java.ts";

/** 단계 실패. message 는 실패한 단계 이름이다. main 이 마지막 줄 `실패: <단계>` 로 보인다. */
export class StepFailed extends Error {}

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
function changedSinceBase(ROOT: string): string[] | null {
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

export function checks(
  ROOT: string,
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
  // Gradle 은 저장소의 Java 로 부른다. 찾지 못하면 Gradle 을 부르지 않고 안내를 단계 로그에 남긴다.
  const gradle =
    (args: string[]): Action =>
    (out) => {
      try {
        const call = gradleInvocation(ROOT, args);
        return run(
          call.command,
          call.args,
          { cwd: join(ROOT, "backend"), env: call.env },
          out,
        );
      } catch (error) {
        if (!(error instanceof JavaNotFoundError)) throw error;
        writeSync(out, `${error.message}\n`);
        return 1;
      }
    };
  const {
    web,
    warnUntrackedDocs,
    checkPrSize,
    checkWebTypes,
    buildWeb,
    checkHermes,
    checkConnectorContracts,
    checkContractFragments,
  } = actions(ROOT);
  const fastTests: Record<FastTest, Action> = {
    "purge-classification": gradle([
      "test",
      "--tests",
      "*PurgeClassificationTest",
    ]),
    "eval-bundles": gradle([":core:test", "--tests", "*EvalBundlesTest"]),
    "profile-install": checkHermes(
      [HERMES_YAML_REQUIREMENT],
      "-p",
      "test_dashboard_profile_api_connector_install_plugin.py",
    ),
    "connector-contract": checkConnectorContracts,
    "plugin-catalog": checkHermes(
      [HERMES_YAML_REQUIREMENT],
      "-p",
      "test_connector_argument_labels.py",
      "-k",
      "test_consumer_fixture_matches_actual_python_producer",
    ),
    "contract-fragments": checkContractFragments,
  };

  const docLength = cmd("node", [
    join(ROOT, "scripts/checks/check-doc-length.mjs"),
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
          [
            "--test",
            "test/**/*.test.ts",
            "scripts/**/*.test.ts",
            "infra/local/**/*.test.ts",
          ],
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
  const archTest = gradle(["archTest"]);

  console.log(`임시 로그(성공 시 삭제, 실패 시 보존): ${logDir}`);
  if (fast) {
    warnUntrackedDocs();
    const files = all ? null : changedSinceBase(ROOT);
    if (!all && files === null)
      console.log("알림: 비교 기준을 구할 수 없어 빠른 검사를 모두 돌린다.");
    const plan = fastPlan(files, all);
    if (plan.skipped.length > 0) {
      console.log("바뀐 경로로 건너뛰는 단계(모두 돌리려면 --fast --all):");
      for (const reason of plan.skipped) console.log(`  ${reason}`);
    }
    step("public-safe", publicSafe);
    const prSizePassed = step("pr-size", checkPrSize, true);
    step("doc-length", docLength);
    // 품질 단계의 oxlint 와 oxfmt 가 web 의 의존성을 쓰므로 품질만 돌 때도 설치한다.
    if (plan.web || plan.quality || plan.jsQuality) {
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
    if (!plan.quality && plan.jsQuality) {
      step("lint", cmd("pnpm", ["--dir", web, "lint"]));
      step("format", cmd("pnpm", ["--dir", web, "format:check"]));
    }
    if (plan.quality) {
      const skip = [...(plan.gradle ? [] : ["--skip-backend"])];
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
  step("doc-length", docLength);
  if (ensurePnpm() !== 0) throw new StepFailed("pnpm");
  step("web-install", webInstall);
  if (!skipBrowser)
    step(
      "playwright",
      cmd("pnpm", ["--dir", web, "exec", "playwright", "install", "chromium"]),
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
  step("backend", gradle(["test"]));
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
