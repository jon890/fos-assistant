// 이미지 검사가 docker 명령을 동기로 부르고, 그 사이를 기다린다.

import { spawnSync } from "node:child_process";

// 측정 컨테이너의 로그는 남기지 않는다.
export const QUIET = ["--log-driver", "none"];

export function docker(
  args: string[],
  options: { input?: string; quiet?: boolean } = {},
): string {
  const run = spawnSync("docker", args, {
    encoding: "utf8",
    input: options.input,
    stdio: ["pipe", "pipe", options.quiet ? "ignore" : "inherit"],
    maxBuffer: 8 * 1024 * 1024,
  });
  if (run.status !== 0)
    throw new Error(
      "docker " +
        args[0] +
        " 실패: " +
        (run.status ?? run.error?.name ?? "signal"),
    );
  return run.stdout.trim();
}

/** 컨테이너가 끝났는지 본다. */
export function containerExited(identifier: string): boolean {
  return (
    docker(["inspect", "-f", "{{.State.Running}}", identifier], {
      quiet: true,
    }) !== "true"
  );
}

export function sleepMs(ms: number): void {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}
