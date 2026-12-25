// 도는 로컬 스택이 이 checkout 의 묶음을 읽었는지 보고, 스택을 다시 띄우거나 비운다.
import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

import { writeBundles } from "../../../infra/local/local-stack.ts";
import { BASE_URL } from "../../../infra/local/shared/api.ts";
import {
  CONTAINER_PREFIX,
  SLOT,
  SOURCE_ROOT as ROOT,
} from "../../../infra/local/shared/config.ts";
import { RegressError } from "./error.ts";

const POLL_MS = 5_000;

/**
 * 무거운 구간의 앞에 붙일 명령이다. `orch` 가 없는 머신에서는 비어 있어 대기열 없이 바로 돈다.
 * 스택 기동은 오래 걸려 짧은 검사와 다른 줄(`--long`)에 선다. 그 옵션을 모르는 옛 `orch` 에는 주지 않는다.
 */
export function heavyPrefix(): string[] {
  const queue = ["slot", "heavy"];
  const help = spawnSync("orch", [...queue, "--help"], { encoding: "utf-8" });
  if (help.status !== 0) return [];
  const lane = help.stdout.includes("--long") ? ["--long"] : [];
  return ["orch", ...queue, ...lane, "--"];
}

/** 스택을 다시 띄우는 `local-stack.ts` 명령만 무거운 검사 대기열에서 돌린다. 명령이 끝나면 자리도 반납된다. */
export function runStack(args: string[]): void {
  const [command, ...rest] = [
    ...heavyPrefix(),
    process.execPath,
    join(ROOT, "infra/local/local-stack.ts"),
    // 빠지면 기본 슬롯을 다룬다
    "--slot",
    SLOT.name,
    ...args,
  ];
  // 표준 출력에는 보고서만 쓴다. 대기열이 알리는 진행 줄은 표준 오류로 보낸다
  const { status } = spawnSync(command, rest, {
    cwd: ROOT,
    stdio: ["ignore", 2, "inherit"],
  });
  if (status !== 0) throw new RegressError(`local-stack ${args[0]} 실패`);
}

/** DB 와 Control Plane 이 만든 profile 을 비우고 다시 띄운다. 끝나면 Control Plane 이 답할 때까지 기다린다. */
export async function resetStack(): Promise<void> {
  runStack(["reset-db"]);
  const deadline = Date.now() + 5 * 60_000;
  while (Date.now() < deadline) {
    const health = await fetch(`${BASE_URL}/actuator/health`, {
      signal: AbortSignal.timeout(5_000),
    }).catch(() => null);
    if (health?.ok) return;
    await new Promise((done) => setTimeout(done, POLL_MS));
  }
  throw new RegressError("reset-db 뒤 Control Plane 이 답하지 않는다");
}

/** 이 checkout 의 시나리오 묶음이 도는 Control Plane 이 기동 때 읽은 묶음과 같으면 참이다(backend 의 fos-local.bundles 라벨). */
export function bundlesLoaded(): boolean {
  const running = spawnSync(
    "docker",
    [
      "inspect",
      "-f",
      '{{index .Config.Labels "fos-local.bundles"}}',
      `${CONTAINER_PREFIX}backend`,
    ],
    { encoding: "utf-8" },
  );
  if (running.status !== 0) return false;
  const scratch = mkdtempSync(join(tmpdir(), "fos-local-bundles-"));
  try {
    return writeBundles(scratch) === running.stdout.trim();
  } finally {
    rmSync(scratch, { recursive: true, force: true });
  }
}
