// 슬롯을 내리고(down), 기본 슬롯이 아닌 슬롯을 지운다(remove).
import { existsSync, rmSync } from "node:fs";
import { join } from "node:path";

import { stopWatch } from "../model-account/provider-route.ts";
import { DATA_ROOT, NETWORK, SLOT, SLOTS_ROOT } from "../shared/config.ts";
import { sessionStateFile } from "../shared/web-session.ts";
import { composeArgs, langfuseComposeArgs } from "./compose.ts";
import { GHOST_SOCKET_IMAGE } from "./hermes-container.ts";
import { routePaths } from "./model-route.ts";
import { COMPOSE_ENV, LANGFUSE, PATHS } from "./paths.ts";
import { StackError, log, longRun, sh, tryRun } from "./process.ts";
import { removeBrowsers, removeSandboxes } from "./side-containers.ts";
import { OWNER_FILE } from "./slot-owner.ts";

/** 슬롯을 내리는 걸음이다. 테스트가 순서를 보려고 주입한다. */
export type TearDownSteps = {
  stopCreators: () => void;
  removeBrowsers: () => void;
  removeSandboxes: () => void;
  composeDown: () => void;
  /** 내린 뒤에도 남은 슬롯의 망에 붙은 컨테이너 이름이다. 망이 없으면 undefined 다. */
  leftoverNetwork: () => string[] | undefined;
};

/**
 * compose 밖에서 만든 브라우저와 실행 공간을 먼저 지우고 compose 를 내린다. 브라우저 컨테이너가 망에 붙어 있으면
 * compose down 이 망을 지우지 못하고 성공으로 끝나, 번호를 다시 쓰는 슬롯의 망 대역이 겹친다.
 * 지우는 사이 Control Plane 과 Hermes 가 다시 만들지 않게 그 둘을 먼저 멈춘다. 끝에 망이 남았으면 실패한다.
 */
export function tearDown(network: string, steps: TearDownSteps): void {
  steps.stopCreators();
  steps.removeBrowsers();
  steps.removeSandboxes();
  steps.composeDown();
  const left = steps.leftoverNetwork();
  if (left)
    throw new StackError(
      `Docker 망 ${network} 이 남았다. 붙어 있는 컨테이너: ${left.join(", ") || "없음"}. ` +
        `그 컨테이너를 지우고 docker network rm ${network} 를 돌린 뒤 다시 실행한다`,
    );
}

/** 망이 남았으면 붙어 있는 컨테이너 이름을, 없으면 undefined 를 돌려준다. */
function leftoverNetwork(): string[] | undefined {
  if (!tryRun("docker", ["network", "inspect", NETWORK])) return undefined;
  return sh("docker", [
    "ps",
    "-a",
    "--filter",
    `network=${NETWORK}`,
    "--format",
    "{{.Names}}",
  ])
    .split("\n")
    .filter(Boolean);
}

function tearDownSlot(downArgs: string[]): void {
  tearDown(NETWORK, {
    stopCreators: () => {
      if (existsSync(COMPOSE_ENV))
        longRun(
          "compose-stop",
          "docker",
          composeArgs(["stop", "web", "backend", "hermes"]),
        );
      // Langfuse 화면 컨테이너도 기본 슬롯의 망에 붙으므로 망을 지우기 전에 내린다
      if (existsSync(LANGFUSE.composeEnv))
        longRun("langfuse-down", "docker", langfuseComposeArgs(["down"]));
    },
    removeBrowsers,
    removeSandboxes,
    composeDown: () => {
      if (existsSync(COMPOSE_ENV))
        longRun("compose-down", "docker", composeArgs(downArgs));
    },
    leftoverNetwork,
  });
}

export function down(): void {
  stopWatch(routePaths());
  tearDownSlot(["down"]);
  rmSync(OWNER_FILE, { force: true });
  rmSync(sessionStateFile(PATHS.run), { force: true });
  log(
    `슬롯 ${SLOT.name} 을 내렸다. 로컬 데이터(${DATA_ROOT})와 MySQL 볼륨은 남겼다`,
  );
}

/** 기본 슬롯이 아닌 슬롯을 내리고 MySQL 볼륨, 데이터 자리, 번호를 지운다. 기본 슬롯은 지우지 않는다. */
export function removeSlot(): void {
  if (SLOT.index === 0)
    throw new StackError(
      "기본 슬롯은 remove 로 지우지 않는다. down 이나 reset-db 를 쓴다",
    );
  stopWatch(routePaths());
  tearDownSlot(["down", "--volumes"]);
  removeDataRoot(DATA_ROOT);
  rmSync(join(SLOTS_ROOT, ".claims", String(SLOT.index)), { force: true });
  log(`슬롯 ${SLOT.name} 을 지웠다. 번호 ${SLOT.index} 는 다음 슬롯이 쓴다`);
}

/**
 * 슬롯의 데이터 자리를 지운다. 리눅스에서는 실행 공간의 셸이 컨테이너의 0 번으로 돌아, 그 셸이 만든 폴더를 호스트 계정이
 * 지우지 못할 수 있다. 그때만 같은 자리를 붙인 짧은 컨테이너의 0 번으로 안을 비운 뒤 다시 지운다.
 */
function removeDataRoot(dir: string): void {
  try {
    rmSync(dir, { recursive: true, force: true });
    return;
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code ?? "";
    if (!["EACCES", "EPERM"].includes(code)) throw error;
  }
  log(
    "호스트 계정이 지우지 못하는 실행 공간 파일이 있어 컨테이너 안에서 지운다",
  );
  sh("docker", [
    "run",
    "--rm",
    "--network",
    "none",
    "-u",
    "0:0",
    "-v",
    `${dir}:/slot`,
    "--entrypoint",
    "find",
    GHOST_SOCKET_IMAGE,
    "/slot",
    "-mindepth",
    "1",
    "-delete",
  ]);
  rmSync(dir, { recursive: true, force: true });
}
