// 이 슬롯 Hermes 컨테이너의 상태를 읽고, 다시 뜨지 못하게 하는 남은 소켓을 치우고 다시 띄운다.
import { spawnSync } from "node:child_process";
import { lstatSync, rmSync } from "node:fs";
import { join } from "node:path";

import { currentDockerHost, userSpec } from "../docker/docker-host.ts";
import { CONTAINER_PREFIX } from "../shared/config.ts";
import { composeArgs } from "./compose.ts";
import { log, longRun } from "./process.ts";

/**
 * Hermes 컨테이너가 돌고 있지 않으면 Hermes 집에 남은 gateway.sock 을 지운다. Hermes 가 비정상으로 끝나면 이 파일이 남고,
 * 다음 gateway 가 "already in use" 로 control listener 를 열지 못해 재시작을 거듭 실패했다(2026-12-15 실측).
 */
export function removeStaleGatewaySocket(
  hermesHome: string,
  hermesRunning: boolean,
): boolean {
  if (hermesRunning) return false;
  const file = join(hermesHome, "gateway.sock");
  if (!lstatSync(file, { throwIfNoEntry: false })?.isSocket()) return false;
  rmSync(file);
  return true;
}

/**
 * Docker Desktop 의 맥 폴더 바인드 마운트에는 Hermes 가 비정상으로 끝난 뒤 맥 쪽에서는 보이지 않는 소켓 항목이 남는다.
 * 컨테이너 안에서 그 경로는 없는 파일로 보이지만 bind 는 EADDRINUSE 로 실패하고, 그 경로에 touch(ENXIO)를 시도한 뒤
 * rm -f 하면 풀렸다(2026-12-15 실측). 그래서 같은 자리를 붙인 짧은 컨테이너 안에서 Hermes 와 같은 사용자로 그렇게 지운다.
 * 이미지는 docker-proxy 가 쓰는 node 이미지라 따로 받지 않는다.
 */
export function clearGhostGatewaySocket(hermesHome: string): void {
  const user = userSpec(currentDockerHost().hermes);
  const result = spawnSync(
    "docker",
    [
      "run",
      "--rm",
      "--network",
      "none",
      "-u",
      user,
      "-v",
      `${hermesHome}:/opt/data`,
      "--entrypoint",
      "sh",
      GHOST_SOCKET_IMAGE,
      "-c",
      "touch /opt/data/gateway.sock 2>/dev/null; rm -f /opt/data/gateway.sock",
    ],
    { encoding: "utf-8" },
  );
  if (result.status !== 0)
    log(
      `남은 gateway.sock 을 컨테이너 안에서 지우지 못했다(exit ${result.status}). Hermes 가 control listener 를 열지 못하면 다시 up 한다`,
    );
}

/** compose.yml 의 docker-proxy 이미지와 같다. */
export const GHOST_SOCKET_IMAGE = "node:26.15.1-trixie-slim";

/** 이 슬롯의 Hermes 컨테이너가 돌고 있으면 참이다. */
export function hermesRunning(): boolean {
  const result = spawnSync(
    "docker",
    ["inspect", "-f", "{{.State.Running}}", `${CONTAINER_PREFIX}hermes`],
    { encoding: "utf-8" },
  );
  return result.status === 0 && result.stdout.trim() === "true";
}

/** Docker 가 적는 컨테이너 상태다. 컨테이너나 검사가 없으면 빈 값이다. */
export type HermesHealth = "healthy" | "unhealthy" | "starting" | "";

/** 이 슬롯 Hermes 컨테이너의 지금 상태(healthy, unhealthy, starting)다. 컨테이너가 없거나 검사가 없으면 빈 값이다. */
export function hermesHealth(): HermesHealth {
  const name = `${CONTAINER_PREFIX}hermes`;
  const result = spawnSync(
    "docker",
    [
      "inspect",
      "-f",
      '{{if .State.Health}}{{.State.Health.Status}}{{"\\n"}}{{json .Config.Healthcheck.Test}}{{end}}',
      name,
    ],
    { encoding: "utf-8" },
  );
  const [status = "", test] =
    result.status === 0 ? result.stdout.trim().split("\n") : [];
  const saved = status as HermesHealth;
  if (!test) return saved;
  const command = (JSON.parse(test) as string[]).slice(1);
  return currentHealth(
    saved,
    () =>
      spawnSync("docker", ["exec", name, ...command], {
        stdio: "ignore",
        timeout: 10_000,
      }).status === 0,
    () =>
      Atomics.wait(
        new Int32Array(new SharedArrayBuffer(4)),
        0,
        0,
        PROBE_GAP_MS,
      ),
  );
}

const PROBE_GAP_MS = 5_000;

/**
 * 정상이 된 뒤의 상태 검사는 60초마다 돌아, 저장된 healthy 는 이미 고장 난 Hermes 의 것일 수 있다.
 * 그래서 healthy 면 같은 검사를 지금 한 번 돌린다. 잠깐 답하지 못한 것과 구분하려고 세 번 이어서 실패할 때만 unhealthy 로 본다.
 */
export function currentHealth<T extends string>(
  saved: T,
  probe: () => boolean,
  pause: () => void,
): T | "unhealthy" {
  if (saved !== "healthy" || probe()) return saved;
  for (let retry = 0; retry < 2; retry++) {
    pause();
    if (probe()) return saved;
  }
  return "unhealthy";
}

/**
 * 띄울 서비스에 Hermes 가 들고(서비스를 주지 않으면 모두다) 돌고 있는 Hermes 가 unhealthy 면 참이다. 그때는 먼저 멈춰 남은 gateway.sock 을
 * 지운 뒤 띄운다. 돌고 있는 컨테이너 안에서 gateway 가 끝나면(메모리 부족에 따른 감시 종료 등) 소켓이 남아 다시 뜬 gateway 가
 * "gateway session bootstrap control listener unavailable" 로 실패하고, 그 컨테이너를 다시 만들어도 같은 소켓 때문에 실패했다(2026-12-16 실측).
 */
export function hermesNeedsFreshStart(
  running: boolean,
  health: HermesHealth,
  services: string[],
): boolean {
  return (
    running &&
    health === "unhealthy" &&
    (services.length === 0 || services.includes("hermes"))
  );
}

export function restartHermes(): void {
  longRun("restart-hermes", "docker", composeArgs(["restart", "hermes"]));
  longRun(
    "wait-hermes",
    "docker",
    composeArgs(["up", "-d", "--wait", "--wait-timeout", "1200", "hermes"]),
  );
}
