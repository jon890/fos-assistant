import {
  existsSync,
  mkdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { homedir } from "node:os";
import { basename, dirname, isAbsolute, join, resolve } from "node:path";
import { staleCollectionWarning } from "./collection_status.ts";
import { resolveUsageFilePath, USAGE_FILE_ENV } from "./usage_file.ts";

export const LAUNCHD_LABEL = "com.fos-assistant.career.agent-usage";

/** 저장소를 옮기기 전에 쓰던 label. install 과 uninstall 이 같은 작업이 두 번 돌지 않게 내리고 plist 를 지운다. */
export const LEGACY_LAUNCHD_LABELS = [
  "com.fos-agents.career-os.agent-usage",
] as const;

export type LaunchdDeps = {
  home: string;
  uid: number;
  repoRoot: string;
  bunPath: string;
  environment?: Record<string, string | undefined>;
  now?: Date;
  run: (command: string, args: string[]) => { status: number; stdout: string };
  write: (line: string) => void;
};

/**
 * Claude Code 가 세션 기록을 지우기까지의 날수로 권하는 최솟값.
 * 수집기는 달이 끝난 뒤 처음 돌 때 그 달 전체를 재므로, 그 달 1일의 기록이 측정 때까지 남아 있어야 한다.
 * 노트북이 며칠 꺼져 있어도 남도록 한 달(31일)보다 넉넉히 잡는다. 기본값 30일이면 지난달 앞부분이 지워진다.
 */
const DEFAULT_CLEANUP_PERIOD_DAYS = 30;

/** `~/.claude/settings.json` 의 cleanupPeriodDays. 파일이나 값이 없으면 Claude Code 기본값이다. 읽지 못하면 null. */
export function claudeCleanupPeriodDays(home: string): number | null {
  const settingsPath = join(home, ".claude", "settings.json");
  if (!existsSync(settingsPath)) return DEFAULT_CLEANUP_PERIOD_DAYS;
  try {
    const value = (
      JSON.parse(readFileSync(settingsPath, "utf8")) as {
        cleanupPeriodDays?: unknown;
      }
    ).cleanupPeriodDays;
    if (value === undefined) return DEFAULT_CLEANUP_PERIOD_DAYS;
    return typeof value === "number" && Number.isFinite(value) ? value : null;
  } catch {
    return null;
  }
}

const usage = `사용법: manage_launchd.ts <명령> [--dry-run]

사용량 수집기를 매일 10시(이 맥의 현지 시각)에 돌리는 launchd 작업을 관리한다.
수집기는 현지 날짜별 사용량을 저장하고 끝난 달의 합계를 만든다.
노트북이 그 시각에 잠들어 있으면 launchd 가 깨어난 뒤 한 번 돌린다.
status 는 Claude Code 의 세션 기록 보관 기간을 보여 준다.

명령:
  install [--dry-run]    plist 를 쓰고 launchd 에 등록한다. 옛 label 의 작업은 내린다
  uninstall [--dry-run]  launchd 에서 내리고 plist 를 지운다. 옛 label 의 작업도 함께 지운다
  status                 등록 여부, plist 존재, 기록 보존 기간, 수집 지연, 로그 끝 다섯 줄을 낸다
  help, --help, -h
`;

function escapeXml(value: string): string {
  return value
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}

/** 매번 바뀌는 도구 설치 디렉터리 대신 mise 와 Homebrew 가 갱신하는 링크를 쓴다. */
export function stableBunPath(executable: string): string {
  const toolDir = dirname(dirname(dirname(executable)));
  const owner = dirname(toolDir);
  const stable =
    basename(toolDir) === "bun" && basename(owner) === "installs"
      ? join(toolDir, "latest", "bin", "bun")
      : basename(owner) === "Cellar"
        ? join(dirname(owner), "opt", basename(toolDir), "bin", "bun")
        : executable;
  return existsSync(stable) ? stable : executable;
}

export function renderPlist(
  template: string,
  values: { bunPath: string; repoRoot: string; logDir: string },
  environment: Record<string, string | undefined> = {},
): string {
  for (const [name, value] of Object.entries(values)) {
    if (!isAbsolute(value))
      throw new Error(`${name} 는 절대 경로여야 한다: ${value}`);
  }
  const collectorEnv = ["GROK_HOME", USAGE_FILE_ENV]
    .filter((key) => environment[key]?.trim())
    .map(
      (key) =>
        `    <key>${key}</key>\n    <string>${escapeXml(environment[key]!)}</string>\n`,
    )
    .join("");
  const rendered = template
    .replace("{{COLLECTOR_ENV}}\n", () => collectorEnv)
    .replaceAll("{{BUN_PATH}}", () => escapeXml(values.bunPath))
    .replaceAll("{{REPO_ROOT}}", () => escapeXml(values.repoRoot))
    .replaceAll("{{LOG_DIR}}", () => escapeXml(values.logDir));
  if (rendered.includes("{{"))
    throw new Error("채우지 못한 자리표시자가 남았다");
  return rendered;
}

export function manageLaunchd(args: string[], deps: LaunchdDeps): number {
  const [command, ...rest] = args;
  const dryRun = rest.includes("--dry-run");
  const { home, uid, repoRoot, run, write } = deps;
  const plistPath = join(
    home,
    "Library",
    "LaunchAgents",
    `${LAUNCHD_LABEL}.plist`,
  );
  const logDir = join(home, "Library", "Logs", "fos-career-os");
  const logPath = join(logDir, "agent-usage.log");
  const domain = `gui/${uid}`;
  const target = `${domain}/${LAUNCHD_LABEL}`;
  const legacy = LEGACY_LAUNCHD_LABELS.map((label) => ({
    target: `${domain}/${label}`,
    plistPath: join(home, "Library", "LaunchAgents", `${label}.plist`),
  }));
  const removeLegacy = () => {
    for (const item of legacy) {
      run("launchctl", ["bootout", item.target]);
      rmSync(item.plistPath, { force: true });
    }
  };
  const describeLegacy = () => {
    for (const item of legacy) {
      write(`지울 옛 파일: ${item.plistPath}`);
      write(`실행할 명령: launchctl bootout ${item.target}`);
    }
  };

  switch (command) {
    case "help":
    case "--help":
    case "-h":
      write(usage);
      return 0;
    case "install": {
      const environment = { ...deps.environment };
      if (environment[USAGE_FILE_ENV]?.trim())
        environment[USAGE_FILE_ENV] = resolveUsageFilePath(environment, home);
      const grokHome = environment.GROK_HOME;
      if (grokHome && !grokHome.startsWith("~"))
        environment.GROK_HOME = resolve(grokHome);
      const template = readFileSync(
        join(import.meta.dir, "launchd", "agent-usage.plist.template"),
        "utf8",
      );
      const plist = renderPlist(
        template,
        { bunPath: stableBunPath(deps.bunPath), repoRoot, logDir },
        environment,
      );
      if (dryRun) {
        write(`쓸 파일: ${plistPath}`);
        write(`실행할 명령: launchctl bootout ${target}`);
        write(`실행할 명령: launchctl bootstrap ${domain} ${plistPath}`);
        describeLegacy();
        write(plist);
        return 0;
      }
      mkdirSync(logDir, { recursive: true });
      mkdirSync(join(home, "Library", "LaunchAgents"), { recursive: true });
      writeFileSync(plistPath, plist);
      removeLegacy();
      run("launchctl", ["bootout", target]);
      const result = run("launchctl", ["bootstrap", domain, plistPath]);
      if (result.status !== 0) {
        write(`launchctl bootstrap 실패: status ${result.status}`);
        return 1;
      }
      write(`등록했다: ${plistPath}`);
      return 0;
    }
    case "uninstall":
      if (dryRun) {
        write(`지울 파일: ${plistPath}`);
        write(`실행할 명령: launchctl bootout ${target}`);
        describeLegacy();
        return 0;
      }
      run("launchctl", ["bootout", target]);
      rmSync(plistPath, { force: true });
      removeLegacy();
      write(`내렸다: ${plistPath}`);
      return 0;
    case "status": {
      write(
        run("launchctl", ["print", target]).status === 0
          ? "LOADED"
          : "NOT_LOADED",
      );
      write(existsSync(plistPath) ? "PLIST_PRESENT" : "PLIST_MISSING");
      const cleanupDays = claudeCleanupPeriodDays(home);
      if (cleanupDays === null) {
        write("CLEANUP_PERIOD_UNKNOWN ~/.claude/settings.json 을 읽지 못했다");
      } else {
        write(`CLEANUP_PERIOD ${cleanupDays}일`);
      }
      const installedEnv = existsSync(plistPath)
        ? run("plutil", [
            "-extract",
            `EnvironmentVariables.${USAGE_FILE_ENV}`,
            "raw",
            "-o",
            "-",
            plistPath,
          ])
        : undefined;
      const environment = installedEnv
        ? {
            [USAGE_FILE_ENV]:
              installedEnv.status === 0
                ? installedEnv.stdout.trim()
                : undefined,
          }
        : (deps.environment ?? {});
      const warning = staleCollectionWarning(
        resolveUsageFilePath(environment, home),
        deps.now ?? new Date(),
      );
      if (warning) write(warning);
      if (existsSync(logPath)) {
        const lines = readFileSync(logPath, "utf8")
          .split("\n")
          .filter((line) => line !== "");
        for (const line of lines.slice(-5)) write(line);
      }
      return 0;
    }
    default:
      process.stderr.write(usage);
      return 2;
  }
}

if (import.meta.main) {
  const code = manageLaunchd(process.argv.slice(2), {
    home: homedir(),
    uid: process.getuid?.() ?? 0,
    repoRoot: resolve(import.meta.dir, "../../../.."),
    bunPath: process.execPath,
    environment: process.env,
    run: (command, args) => {
      const result = Bun.spawnSync([command, ...args]);
      return { status: result.exitCode ?? 1, stdout: result.stdout.toString() };
    },
    write: (line) => console.log(line),
  });
  process.exit(code);
}
