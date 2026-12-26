// up 의 인자를 읽고, 준비부터 띄운 뒤의 확인과 정리까지 차례로 돌린다.
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

import { langfuseEnabled } from "../langfuse/langfuse.ts";
import { LocalApiError, adminToken, waitForFirstAdmin } from "../shared/api.ts";
import {
  BACKEND_PORT,
  CONTAINER_PREFIX,
  LANGFUSE_PORT,
  SERVICES,
  SLOT,
  WEB_PORT,
  parseEnvFile,
} from "../shared/config.ts";
import { DOCKER_CACHE_STEPS, pruneBuildCache } from "./build-cache.ts";
import { composeArgs } from "./compose.ts";
import { containerStartedAt, projectRunning } from "./containers.ts";
import { ensureEvalDb } from "./eval-db.ts";
import { restartHermes } from "./hermes-container.ts";
import {
  DOCKER_PRUNE_STEPS,
  imageExists,
  pruneImages,
  stackImages,
} from "./images.ts";
import { startLangfuse, syncLangfuseProfiles } from "./langfuse.ts";
import { withBuildLock } from "./locks.ts";
import {
  restoreExistingSandboxDefaults,
  syncPolicyPluginProfiles,
} from "./managed-profiles.ts";
import { type LogMark, agentLogOffsets, ensureMcpReady } from "./mcp-ready.ts";
import {
  ensureModelRoute,
  modelRouteProblem,
  prepareModelRoute,
} from "./model-route.ts";
import { LANGFUSE, PATHS } from "./paths.ts";
import { prepare } from "./prepare.ts";
import { StackError, log, longRun, sh, tryRun } from "./process.ts";
import { reattachEnv } from "./secrets.ts";
import { SANDBOX_LABEL, SANDBOX_NETWORK } from "./side-containers.ts";
import { lockedStart } from "./slot-memory.ts";
import { claimSlot, startClaimed } from "./slot-owner.ts";

/** `hermes/bundle.sh` 가 쓰는 PyYAML 이 없으면 설치 방법을 돌려준다. 원본을 받은 뒤에 멈추지 않게 up 맨 앞에서 본다. */
export function pyYamlProblem(
  importable: () => boolean = () => tryRun("python3", ["-c", "import yaml"]),
): string | undefined {
  return importable()
    ? undefined
    : "python3 에 PyYAML 이 없다. hermes/bundle.sh 가 쓴다. " +
        "`python3 -m pip install --user pyyaml` 로 설치한다. " +
        "pip 이 externally-managed-environment 로 거절하면 `brew install pyyaml`(맥)이나 " +
        "`sudo apt install python3-yaml`(Debian, Ubuntu)을 쓴다";
}

/** Control Plane 도 띄우는가. web 은 backend 에 기대므로 --no-deps 가 아니면 compose 가 backend 도 다시 만든다. */
function startsBackend(services: string[], noDeps: boolean): boolean {
  return (
    services.length === 0 ||
    services.includes("backend") ||
    (services.includes("web") && !noDeps)
  );
}

export function parseUpArgs(args: string[]): {
  services: string[];
  noDeps: boolean;
  takeOver?: true;
  noReattach?: true;
} {
  const takeOver = args.includes("--take-over") || undefined;
  const noReattach = args.includes("--no-reattach") || undefined;
  const noDeps = args.includes("--no-deps");
  const services = args.filter(
    (arg) => !["--no-deps", "--take-over", "--no-reattach"].includes(arg),
  );
  if (noDeps && services.length === 0)
    throw new StackError("--no-deps 를 쓸 때는 띄울 서비스를 지정한다");
  for (const service of services)
    if (!(SERVICES as readonly string[]).includes(service))
      throw new StackError(
        `up 에서 띄울 수 없는 서비스 또는 옵션이다: ${service}`,
      );
  const withBackend = startsBackend(services, noDeps);
  if (noReattach && !withBackend)
    throw new StackError(
      "--no-reattach 는 backend 를 함께 띄울 때만 쓴다(up --no-reattach, up backend --no-reattach)",
    );
  return {
    services,
    noDeps,
    ...(takeOver && { takeOver }),
    ...(noReattach && { noReattach }),
  };
}

/** `beforePrepare` 는 소유 검사를 통과한 뒤, 준비를 시작하기 전에 슬롯 상태를 바꾸는 자리다. */
export async function up(
  args: string[],
  beforePrepare?: () => void,
): Promise<void> {
  const { services, noDeps, takeOver, noReattach } = parseUpArgs(args);
  const yaml = pyYamlProblem();
  if (yaml) throw new StackError(yaml);
  const backendName = `${CONTAINER_PREFIX}backend`;
  const backendBefore = containerStartedAt(backendName);
  let hermesStartedBefore = "";
  let logOffsets = new Map<string, LogMark>();
  let pluginSynced: string[] = [];
  const start = () => {
    beforePrepare?.();
    const backendEnv = join(PATHS.run, "backend.env");
    const [reattachKey] = Object.keys(reattachEnv(false));
    if (
      !noReattach &&
      existsSync(backendEnv) &&
      parseEnvFile(readFileSync(backendEnv, "utf-8")).has(reattachKey)
    )
      log(
        "--no-reattach 가 없어 연결을 기본 비서에 다시 붙이는 예약이 Control Plane 을 다시 만들 때 켜진다",
      );
    const values = prepare(services, !noReattach);
    if (!tryRun("docker", ["network", "inspect", SANDBOX_NETWORK])) {
      sh("docker", [
        "network",
        "create",
        "--label",
        SANDBOX_LABEL,
        SANDBOX_NETWORK,
      ]);
    }
    // hermes 와 web 이미지는 태그에 내용 값이 들어 있다. 태그가 없을 때만 빌드한다
    const images = stackImages(values);
    const missing = () =>
      (["hermes", "web"] as const).filter(
        (service) => !imageExists(images[service]),
      );
    if (missing().length > 0)
      withBuildLock("build-images", () => {
        const builds = missing();
        if (builds.length > 0)
          longRun("build-images", "docker", composeArgs(["build", ...builds]));
      });
    if (langfuseEnabled(PATHS.langfuse)) startLangfuse(images.hermes);
    syncLangfuseProfiles();
    pluginSynced = syncPolicyPluginProfiles(
      join(PATHS.hermesHome, "plugins/dashboard-profile-api"),
      join(PATHS.hermesHome, "profiles"),
    );
    if (pluginSynced.length > 0)
      log(
        `fos-ctx plugin 을 지금 설치 묶음과 맞췄다: ${pluginSynced.join(", ")}`,
      );
    hermesStartedBefore = containerStartedAt(`${CONTAINER_PREFIX}hermes`);
    logOffsets = agentLogOffsets();
    // web 만 바꿔 띄우는 때처럼 Control Plane 을 건드리지 않으면 건너뛴다
    if (startsBackend(services, noDeps)) ensureEvalDb();
    longRun(
      "compose-up",
      "docker",
      composeArgs([
        "up",
        "-d",
        "--wait",
        "--wait-timeout",
        "1200",
        ...(noDeps ? ["--no-deps"] : []),
        ...services,
      ]),
    );
  };
  startClaimed({
    running: projectRunning(SLOT.project),
    locked: lockedStart,
    claim: () => claimSlot(takeOver === true),
    work: start,
  });
  log(
    `슬롯 ${SLOT.name} 이 떴다. web: http://localhost:${WEB_PORT}, Control Plane: http://127.0.0.1:${BACKEND_PORT}`,
  );
  if (noReattach)
    log(
      "연결을 기본 비서에 다시 붙이는 예약을 껐다. 다음 up 에 --no-reattach 를 주지 않으면 다시 켜진다",
    );
  if (langfuseEnabled(PATHS.langfuse))
    log(
      `Langfuse: http://localhost:${LANGFUSE_PORT} (로그인 정보: ${LANGFUSE.login})`,
    );
  let hermesStarted =
    containerStartedAt(`${CONTAINER_PREFIX}hermes`) !== hermesStartedBefore;
  // 묶음이 같아 compose 가 Hermes 를 그대로 두었으면 덮어쓴 plugin 을 읽게 한 번 다시 띄운다
  if (pluginSynced.length > 0 && !hermesStarted) {
    logOffsets = agentLogOffsets();
    restartHermes();
    hermesStarted = true;
  }
  const backendStarted = containerStartedAt(backendName) !== backendBefore;
  if (hermesStarted || backendStarted)
    await ensureMcpReady(logOffsets, hermesStarted);
  if (services.length === 0 || services.includes("backend") || backendStarted) {
    try {
      await waitForFirstAdmin(adminToken());
    } catch (error) {
      if (!(error instanceof LocalApiError)) throw error;
      throw new StackError(`첫 관리자 확인 실패. ${error.message}`);
    }
  }
  if (services.length === 0 || services.includes("backend"))
    await prepareModelRoute();
  else await ensureModelRoute();
  if (services.length === 0) await restoreExistingSandboxDefaults();
  // 토큰을 넣을 화면이 떠 있어야 하므로 다 띄운 뒤에 멈춘다
  const problem = modelRouteProblem();
  if (problem)
    throw new StackError(`스택은 떴지만 검증을 시작할 수 없다. ${problem}`);
  pruneImages(DOCKER_PRUNE_STEPS);
  pruneBuildCache(DOCKER_CACHE_STEPS, process.env.FOS_LOCAL_BUILD_CACHE_GB);
}
