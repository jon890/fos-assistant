// 밤 실행을 맥의 launchd 에 예약하고, 밤에 생긴 일을 원래 checkout 의 알림 자리에 남긴다.
import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, writeFileSync } from "node:fs";
import { homedir } from "node:os";
import { dirname, join, resolve } from "node:path";

import { SOURCE_ROOT as ROOT } from "../../../infra/local/shared/config.ts";
import { RegressError } from "./error.ts";
import { RESULT_ROOT } from "./record.ts";

const PLIST_LABEL = "com.fos-assistant.local-regress";

/** 원래 checkout 의 자리다. 워크트리에서 불러도 같은 값이다. */
function mainCheckout(): string {
  const common = spawnSync(
    "git",
    ["rev-parse", "--path-format=absolute", "--git-common-dir"],
    { cwd: ROOT, encoding: "utf-8" },
  ).stdout.trim();
  return dirname(common);
}

/**
 * launchd 는 로그인 셸의 PATH 를 주지 않는다. 밤 실행이 부르는 docker, java, git 과 지금 node 의 폴더를 PATH 로 넣는다.
 * java 는 Gradle 이 쓰는 Java 25 여야 하므로 지금 셸에서 찾은 것을 쓴다.
 */
function nightlyPath(): string {
  const dirs = [dirname(process.execPath)];
  for (const tool of ["docker", "java", "git"]) {
    const found = spawnSync("sh", ["-c", `command -v ${tool}`], {
      encoding: "utf-8",
    }).stdout.trim();
    if (!found)
      throw new RegressError(`${tool} 을 찾지 못했다. 밤 실행에 필요하다`);
    dirs.push(dirname(found));
  }
  // 없어도 예약한다. 있으면 밤에 스택을 다시 띄울 때도 무거운 검사 대기열을 거친다
  const orch = spawnSync("sh", ["-c", "command -v orch"], {
    encoding: "utf-8",
  }).stdout.trim();
  if (orch) dirs.push(dirname(orch));
  dirs.push("/usr/bin", "/bin", "/usr/sbin", "/sbin");
  return [...new Set(dirs)].join(":");
}

/** 예약 실행이 새 실패를 남기는 자리다. 코디네이터가 보는 원래 checkout 의 `.orch/` 아래다. */
function alertDir(): string {
  return join(mainCheckout(), ".orch/local-regress");
}

export function plist(
  node: string,
  script: string,
  cwd: string,
  logDir: string,
  path: string,
): string {
  return `<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>${PLIST_LABEL}</string>
  <key>ProgramArguments</key>
  <array><string>${node}</string><string>${script}</string><string>--nightly</string></array>
  <key>WorkingDirectory</key><string>${cwd}</string>
  <key>EnvironmentVariables</key><dict><key>PATH</key><string>${path}</string></dict>
  <key>StartCalendarInterval</key><dict><key>Hour</key><integer>3</integer><key>Minute</key><integer>0</integer></dict>
  <key>StandardOutPath</key><string>${logDir}/nightly.log</string>
  <key>StandardErrorPath</key><string>${logDir}/nightly.log</string>
</dict>
</plist>
`;
}

export function schedule(action: string | undefined): void {
  const file = join(homedir(), "Library/LaunchAgents", `${PLIST_LABEL}.plist`);
  if (action === "install") {
    // 워크트리에서 예약하면 그 워크트리를 지운 뒤 밤 실행이 말없이 멈춘다. 원래 checkout 에서만 예약한다
    if (resolve(ROOT) !== resolve(mainCheckout()))
      throw new RegressError(
        `밤 실행은 원래 checkout(${mainCheckout()})에서 예약한다. 워크트리를 지우면 예약이 멈추기 때문이다`,
      );
    mkdirSync(RESULT_ROOT, { recursive: true });
    mkdirSync(dirname(file), { recursive: true });
    spawnSync("launchctl", ["unload", file], { stdio: "ignore" });
    writeFileSync(
      file,
      plist(
        process.execPath,
        join(ROOT, "scripts/dev/local-regress.ts"),
        ROOT,
        RESULT_ROOT,
        nightlyPath(),
      ),
    );
    if (
      spawnSync("launchctl", ["load", file], { stdio: "inherit" }).status !== 0
    )
      throw new RegressError("launchctl load 실패");
    console.log(`매일 03:00 에 ${ROOT} 에서 돈다. 예약 파일: ${file}`);
  } else if (action === "remove") {
    spawnSync("launchctl", ["unload", file], { stdio: "ignore" });
    if (existsSync(file)) writeFileSync(file, "");
    spawnSync("rm", ["-f", file]);
    console.log("예약을 지웠다");
  } else throw new RegressError("schedule install 이나 schedule remove 다");
}

/** 밤 실행에서 새 실패나 실행 실패가 나왔으면 보고서를 알림 자리에 남긴다. */
export function alertNewFailures(startedAt: string, report: string): void {
  const alerts = alertDir();
  mkdirSync(alerts, { recursive: true });
  writeFileSync(
    join(alerts, `new-failures-${startedAt.slice(0, 10)}.md`),
    report,
  );
}

/** 밤 실행이 돌지 못했으면 그 까닭을 알림 자리에 남긴다. 아무 기록 없이 멈추면 코디네이터가 모른다. */
export function alertRunFailure(error: unknown): void {
  const alerts = alertDir();
  mkdirSync(alerts, { recursive: true });
  const message = error instanceof Error ? error.message : String(error);
  writeFileSync(
    join(alerts, `run-failed-${new Date().toISOString().slice(0, 10)}.md`),
    `# 로컬 회귀 밤 실행이 돌지 못했다\n\n${message}\n`,
  );
}
