// compose 밖에서 만드는 브라우저와 실행 공간의 이름을 갖고, 이 슬롯의 것만 지운다.
import { BROWSER_LABEL, NETWORK, SLOT } from "../shared/config.ts";
import { sh, tryRun } from "./process.ts";

export const SANDBOX_NETWORK = `${SLOT.project}-sandbox`;

export const SANDBOX_LABEL = "fos-local-sandbox-slot";

/** 브라우저 컨테이너는 Control Plane 이 만들어 compose 가 모른다. 이 스택의 망에 붙은 것만 고른다 */
export function removeBrowsers(): void {
  const browsers = sh("docker", [
    "ps",
    "-aq",
    "--filter",
    `label=${BROWSER_LABEL}`,
    "--filter",
    `network=${NETWORK}`,
  ])
    .split("\n")
    .filter(Boolean);
  if (browsers.length > 0) sh("docker", ["rm", "-f", ...browsers]);
}

/** 실행 공간은 Compose 밖에서 만들므로 슬롯 라벨로 정리한다. */
export function removeSandboxes(): void {
  removeSandboxContainers();
  if (tryRun("docker", ["network", "inspect", SANDBOX_NETWORK]))
    sh("docker", ["network", "rm", SANDBOX_NETWORK]);
}

/** 이 슬롯의 실행 공간 컨테이너만 지운다. */
export function removeSandboxContainers(): void {
  const containers = sh("docker", [
    "ps",
    "-aq",
    "--filter",
    `label=${SANDBOX_LABEL}=${SANDBOX_NETWORK}`,
  ])
    .split("\n")
    .filter(Boolean);
  if (containers.length > 0) sh("docker", ["rm", "-f", ...containers]);
}
