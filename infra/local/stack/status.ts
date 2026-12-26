// 슬롯의 지금 상태와 컨테이너의 기록을 보인다.
import { spawnSync } from "node:child_process";

import { routeStatus } from "../model-account/route-sync.ts";
import { watchAlive } from "../model-account/route-watch.ts";
import {
  BACKEND_PORT,
  CONTAINER_PREFIX,
  SERVICES,
  SLOT,
  WEB_PORT,
} from "../shared/config.ts";
import { hermesHealth } from "./hermes-container.ts";
import { routePaths } from "./model-route.ts";
import { StackError, sh } from "./process.ts";

export async function status(): Promise<number> {
  const rows = sh("docker", [
    "ps",
    "-a",
    "--filter",
    `label=com.docker.compose.project=${SLOT.project}`,
    "--format",
    "{{.Names}}\t{{.Status}}",
  ]);
  console.log(
    `슬롯: ${SLOT.name} (web ${WEB_PORT}, Control Plane ${BACKEND_PORT})`,
  );
  console.log(rows || "띄운 컨테이너가 없다");
  const response = await fetch(
    `http://127.0.0.1:${BACKEND_PORT}/actuator/health`,
    { signal: AbortSignal.timeout(5_000) },
  ).catch(() => null);
  console.log(`Control Plane: ${response?.ok ? "응답함" : "응답 없음"}`);
  for (const line of routeStatus(routePaths())) console.log(line);
  if (response?.ok && !watchAlive(routePaths()))
    console.log(
      "모델 provider 감시가 돌지 않아 한도에 걸려도 바꾸지 못한다. up 이나 회귀 실행이 다시 띄운다",
    );
  if (hermesHealth() === "unhealthy")
    console.log(
      "Hermes 가 unhealthy 다. 로그에 control listener unavailable 이 있으면 남은 gateway.sock 때문이다. up hermes 가 Hermes 를 멈추고 소켓을 지운 뒤 다시 띄운다",
    );
  return response?.ok ? 0 : 1;
}

export function logs(target: string | undefined, follow: boolean): void {
  if (!target || !(SERVICES as readonly string[]).includes(target))
    throw new StackError(`대상은 ${SERVICES.join(", ")} 가운데 하나다`);
  spawnSync(
    "docker",
    [
      "logs",
      "--tail",
      "200",
      ...(follow ? ["-f"] : []),
      `${CONTAINER_PREFIX}${target}`,
    ],
    { stdio: "inherit" },
  );
}
