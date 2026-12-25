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

/** 이름과 값을 docker 의 `-e` 인자로 편다. */
export function envArgs(env: Record<string, string | number>): string[] {
  return Object.entries(env).flatMap(([name, value]) => [
    "-e",
    `${name}=${value}`,
  ]);
}

/** 떠 있는 컨테이너 안의 node 로 모듈 소스를 돌리고 출력을 돌려준다. */
export function runModule(
  identifier: string,
  env: Record<string, string | number>,
  source: string,
): string {
  return docker(
    [
      "exec",
      "-i",
      ...envArgs(env),
      identifier,
      "node",
      "--input-type=module",
      "-",
    ],
    { input: source },
  );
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
