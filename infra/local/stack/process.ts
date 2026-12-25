// 명령을 돌리고 진행과 실패를 알린다. 인자와 오류에 비밀값을 싣지 않는 것은 부르는 쪽이 지킨다.
import { spawnSync } from "node:child_process";
import { mkdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

import { PATHS, ROOT } from "./paths.ts";

export class StackError extends Error {}

export function log(message: string): void {
  console.error(`[local-stack] ${message}`);
}

/**
 * 명령을 돌리고 표준 출력을 돌려준다. 실패하면 명령 이름과 끝 몇 줄만 알린다(인자에 비밀값을 넣지 않는다).
 * `timeout`(ms)을 주면 그 시간에 강제로 끊는다. SIGTERM 은 받은 명령이 미룰 수 있어 쓰지 않는다.
 */
export function sh(
  command: string,
  args: string[],
  cwd = ROOT,
  timeout?: number,
): string {
  const result = spawnSync(command, args, {
    cwd,
    encoding: "utf-8",
    maxBuffer: 64 * 1024 * 1024,
    timeout,
    killSignal: "SIGKILL",
  });
  if (
    timeout !== undefined &&
    (result.error as NodeJS.ErrnoException | undefined)?.code === "ETIMEDOUT"
  )
    throw new StackError(
      `${command} ${args.slice(0, 2).join(" ")} 이 ${timeout / 1000}초 안에 끝나지 않아 멈췄다`,
    );
  if (result.status !== 0) {
    const tail = `${result.stderr ?? ""}${result.stdout ?? ""}`
      .trim()
      .split("\n")
      .slice(-15)
      .join("\n");
    throw new StackError(
      `${command} ${args.slice(0, 2).join(" ")} 실패 (exit ${result.status})\n${tail}`,
    );
  }
  return (result.stdout ?? "").trim();
}

/** 출력을 로그 파일에 쓰며 오래 걸리는 명령을 돌린다. */
export function longRun(
  name: string,
  command: string,
  args: string[],
  cwd = ROOT,
  env = process.env,
): void {
  mkdirSync(PATHS.logs, { recursive: true });
  const logFile = join(PATHS.logs, `${name}.log`);
  log(`${name} 진행 중. 기록: ${logFile}`);
  const result = spawnSync(
    "sh",
    ["-c", `exec "$0" "$@" > "${logFile}" 2>&1`, command, ...args],
    { cwd, env, stdio: "inherit" },
  );
  if (result.status !== 0) {
    const tail = readFileSync(logFile, "utf-8")
      .trim()
      .split("\n")
      .slice(-25)
      .join("\n");
    throw new StackError(`${name} 실패 (exit ${result.status})\n${tail}`);
  }
}

export function tryRun(command: string, args: string[]): boolean {
  return spawnSync(command, args, { stdio: "ignore" }).status === 0;
}

/** 오류의 까닭을 한 줄로 만든다. */
export function reason(error: unknown): string {
  return (error instanceof Error ? error.message : String(error)).replace(
    /\s+/g,
    " ",
  );
}
