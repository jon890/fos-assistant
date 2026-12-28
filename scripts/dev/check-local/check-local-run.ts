import { spawnSync } from "node:child_process";
import {
  closeSync,
  existsSync,
  openSync,
  readFileSync,
  rmSync,
  writeSync,
} from "node:fs";
import { join } from "node:path";
import {
  actions,
  type Action,
  capture,
  chain,
  heavyPrefix,
  HERMES_REQUIREMENTS,
  HERMES_YAML_REQUIREMENT,
  run,
  treeState,
} from "./check-local-actions.ts";
import { checkJavaImports } from "./check-local-imports.ts";
import {
  type FastPlan,
  type FastTest,
  fastPlan,
} from "./check-local-select.ts";
import { gradleInvocation, JavaNotFoundError } from "../../lib/gradle-java.ts";

/** 단계 실패. message 는 실패한 단계 이름이다. main 이 마지막 줄 `실패: <단계>` 로 보인다. */
export class StepFailed extends Error {}

/**
 * 대기열로 넘긴 실행에 로그 폴더를 알리는 환경 변수다. 이 값이 있으면 무거운 단계만 돌고 다시 줄을 서지 않는다.
 * 대기열은 옵션 없이 부른 전체 검사와 `--no-ci` 같은 옵션을 준 검사를 명령줄로 나눈다. 그 기준이 맞도록 명령줄을 바꾸지 않는다.
 */
export const QUEUED_LOG_DIR = "CHECK_LOCAL_QUEUED_LOG_DIR";
/** 대기열로 넘긴 실행이 실패한 단계 이름을 적는 파일이다. 줄을 세운 쪽이 읽어 마지막 줄에 보인다. */
export const FAILED_STEP_FILE = "failed-step";

/**
 * 저장소 Node 테스트의 동시 실행 수. 기본값(CPU 수 - 1)이면 검사 스크립트를 자식 프로세스로 띄우는 테스트들이
 * 맥의 다른 작업과 겹쳐 제한 시간에 걸린다. CI 는 ci.yml 이 따로 부르므로 이 값을 쓰지 않는다.
 */
const UNIT_CONCURRENCY = 4;

/**
 * 어느 단계까지 돌지 정한다. light 는 가벼운 단계만, fast 는 바뀐 경로에 맞는 빠른 검사까지, full 은 전체 검사다.
 * light 는 의존성을 설치하지 않고 대기열에 서지 않는다.
 */
export type Mode = "light" | "fast" | "full";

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
  mode: Mode,
  all: boolean,
  skipBrowser: boolean,
  specs: string[],
  queued: boolean,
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

  // 무거운 단계만 도는 실행을 같은 인자로 대기열에 넘긴다. 단계 출력은 그대로 이어서 보인다.
  function handOff(prefix: string[]): void {
    const [command, ...rest] = [
      ...prefix,
      process.execPath,
      ...process.argv.slice(1),
    ];
    console.log("가벼운 단계를 통과했다. 나머지 단계는 대기열에서 돈다.");
    const code = run(command, rest, {
      env: { ...process.env, [QUEUED_LOG_DIR]: logDir },
    });
    if (code === 0) return;
    const failed = join(logDir, FAILED_STEP_FILE);
    if (!existsSync(failed)) throw new StepFailed(`대기열(종료 코드 ${code})`);
    const name = readFileSync(failed, "utf8");
    rmSync(failed);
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
    "eval-bundles": gradle([":quality:test", "--tests", "*EvalBundlesTest"]),
    "profile-install": checkHermes(
      [HERMES_YAML_REQUIREMENT],
      "hermes/plugins/dashboard-profile-api/tests",
      "-p",
      "test_connector_install_plugin.py",
    ),
    "connector-contract": checkConnectorContracts,
    "plugin-catalog": checkHermes(
      [HERMES_YAML_REQUIREMENT],
      "hermes/plugins/dashboard-profile-api/tests",
      "-p",
      "test_connector_argument_labels.py",
      "-k",
      "test_consumer_fixture_matches_actual_python_producer",
    ),
    "contract-fragments": checkContractFragments,
  };

  const docLength = cmd("node", [
    join(ROOT, "scripts/checks/repo/check-doc-length.mjs"),
  ]);
  // 기준 파일과 견주므로 바뀐 경로와 상관없이 저장소 전체를 센다. 1초 안팎에 끝난다.
  const untypedCode = cmd("node", [
    join(ROOT, "scripts/checks/check-untyped-code.ts"),
    "check",
  ]);
  const javaImports: Action = (out) =>
    checkJavaImports(ROOT, changedSinceBase(ROOT), out);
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
  // CI 의 quality job 처럼 브라우저 이미지의 테스트도 함께 돈다.
  const unit: Action = (out) =>
    chain(
      () =>
        cmd(
          "node",
          [
            "--test",
            `--test-concurrency=${UNIT_CONCURRENCY}`,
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
          join(ROOT, "browser"),
        )(out),
      () =>
        cmd(
          "node",
          [
            "--test",
            `--test-concurrency=${UNIT_CONCURRENCY}`,
            "browser/**/*.test.ts",
          ],
          ROOT,
        )(out),
    );
  // 저장소의 TypeScript 검사 스크립트는 이 프로세스의 Node 로 부른다.
  const script = (path: string, ...args: string[]): Action =>
    cmd(process.execPath, [join(ROOT, path), ...args], ROOT);
  const publicSafe = script("scripts/checks/repo/check-public-safe.ts");
  const quality = script("scripts/checks/repo/quality.ts", "check");
  const archTest = gradle(["archTest"]);

  const contractFragments = "contract-fragments";
  const migrationVersions = (...args: string[]): Action =>
    cmd(
      "node",
      ["scripts/checks/migrations/check-migration-versions.mjs", ...args],
      ROOT,
    );

  function planFast(): FastPlan {
    const files = all ? null : changedSinceBase(ROOT);
    if (!all && files === null)
      console.log(
        mode === "light"
          ? "알림: 비교 기준을 구할 수 없어 경로와 상관없이 가벼운 단계를 모두 돌린다."
          : "알림: 비교 기준을 구할 수 없어 빠른 검사를 모두 돌린다.",
      );
    return fastPlan(files, all);
  }

  /**
   * CI 의 quality job 과 같은 조건, 같은 범위로 저장소 전체를 lint 한다. --no-ci 와 전체 검사는 품질 단계가 맡는다.
   * --fast 는 의존성을 설치하지 않으므로 oxlint 가 없으면 건너뛰고 알린다.
   * pnpm 으로 부르면 lockfile 이 바뀌었을 때 pnpm 이 lint 앞에서 설치를 돌릴 수 있어, web 의 `lint` 스크립트처럼 root 에서 바로 부른다.
   */
  function lintInstalled(): void {
    const oxlint = join(ROOT, "web/node_modules/.bin/oxlint");
    if (existsSync(oxlint)) step("lint", cmd(oxlint, [], ROOT));
    else
      console.log(
        "알림: web 의존성이 없어 lint 를 건너뛴다. `pnpm --dir web install --frozen-lockfile` 뒤에 다시 돌리면 확인한다.",
      );
  }

  /** 의존성 설치 없이 몇 초에 끝나는 단계다. 대기열에 서기 전에 돈다. PR 크기 단계가 오류로 끝났으면 false 를 돌려준다. */
  function light(plan: FastPlan | null): boolean {
    step("public-safe", publicSafe);
    const prSizePassed = plan ? step("pr-size", checkPrSize, true) : true;
    step("doc-length", docLength);
    step("java-imports", javaImports);
    step("untyped-code", untypedCode);
    step(
      "migration-versions",
      plan ? migrationVersions("--check-comments") : migrationVersions(),
    );
    if (plan) {
      step(
        "plugin-versions",
        script(
          "scripts/checks/plugins/check-plugin-versions.ts",
          "origin/main",
        ),
      );
      step(
        "instructions",
        script(
          "scripts/checks/repo/check-instruction-changes.ts",
          "origin/main",
        ),
      );
      if (plan.tests.includes(contractFragments))
        step(contractFragments, fastTests[contractFragments]);
    }
    if (mode === "light") {
      if (plan?.quality || plan?.jsQuality) lintInstalled();
      return prSizePassed;
    }
    // 품질 단계의 oxlint 와 oxfmt 가 web 의 의존성을 쓰므로 품질만 돌 때도 pnpm 이 있어야 한다.
    if (!plan || plan.web || plan.quality || plan.jsQuality)
      if (ensurePnpm() !== 0) throw new StepFailed("pnpm");
    return prSizePassed;
  }

  function heavyFast(plan: FastPlan): void {
    if (plan.web || plan.quality || plan.jsQuality)
      step("web-install", webInstall);
    for (const name of plan.tests)
      if (name !== contractFragments) step(name, fastTests[name]);
    if (plan.web) {
      step("web-typecheck", checkWebTypes);
      step("web-test", webTest);
    }
    step("unit", unit);
    // 구조 규칙은 Gradle 의 test 가 돌리고 qualityCheck 에는 없다. 빠른 검사는 test 를 돌리지 않으므로 따로 부른다.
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
          : script("scripts/checks/repo/quality.ts", "check", ...skip),
      );
    }
  }

  function heavyFull(): void {
    step("web-install", webInstall);
    if (!skipBrowser)
      step(
        "playwright",
        cmd("pnpm", [
          "--dir",
          web,
          "exec",
          "playwright",
          "install",
          "chromium",
        ]),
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
      "mysql-migration",
      script("scripts/checks/migrations/check-mysql-migration.ts"),
    );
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
    step("connectors", script("scripts/checks/plugins/check-connectors.ts"));
    step("hermes", checkHermes(HERMES_REQUIREMENTS));
    step("quality", quality);
  }

  if (queued) {
    // 줄을 서는 사이 바뀐 파일도 보도록 계획을 다시 세운다. 가벼운 단계는 줄을 세운 쪽이 맡는다.
    if (mode === "fast") heavyFast(planFast());
    else heavyFull();
    return 0;
  }

  console.log(`임시 로그(성공 시 삭제, 실패 시 보존): ${logDir}`);
  const before = treeState(ROOT);
  let plan: FastPlan | null = null;
  if (mode !== "full") {
    warnUntrackedDocs();
    plan = planFast();
    if (mode === "fast" && plan.skipped.length > 0) {
      console.log("바뀐 경로로 건너뛰는 단계(모두 돌리려면 --no-ci --all):");
      for (const reason of plan.skipped) console.log(`  ${reason}`);
    }
  } else if (specs.length > 0)
    console.log(`브라우저 검사는 인자로 준 spec 만 돌린다: ${specs.join(" ")}`);

  let prSizePassed = light(plan);
  if (mode !== "light") {
    // 이미 자리를 쥔 채 불렸으면(orch slot heavy 로 감싼 호출) 다시 줄을 서지 않는다.
    const prefix = process.env.HEAVY_SLOT_HELD ? [] : heavyPrefix();
    if (prefix.length > 0) {
      if (!prSizePassed) throw new StepFailed("pr-size");
      handOff(prefix);
    } else if (plan) heavyFast(plan);
    else heavyFull();
  }

  const after = treeState(ROOT);
  if (before === null || after !== before) {
    console.log(
      `알림: 검사하는 사이 파일이 바뀌어 가벼운 단계를 다시 돈다.${mode === "light" ? "" : " 무거운 단계의 결과도 낡았을 수 있다."}`,
    );
    prSizePassed = light(mode === "full" ? null : planFast()) && prSizePassed;
  }
  if (!prSizePassed) {
    console.error("나머지 검사를 통과했다. PR 크기 단계가 오류로 실패했다.");
    throw new StepFailed("pr-size");
  }
  console.log(
    {
      light: "가벼운 검사를 통과했다. 나머지는 push 뒤 PR CI 가 확인한다.",
      fast: "빠른 검사를 모두 통과했다. 나머지는 PR CI 가 확인한다.",
      full: "모두 통과했다",
    }[mode],
  );
  return 0;
}
