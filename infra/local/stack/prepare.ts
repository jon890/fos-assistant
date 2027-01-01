// compose 를 부르기 전의 준비를 차례로 돌리고 compose.env 의 값을 정한다.
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { mkdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

import {
  BROWSER_BUILD_UID,
  currentDockerHost,
  hermesNeedsRootImage,
  userSpec,
} from "../docker/docker-host.ts";
import { langfuseEnabled } from "../langfuse/langfuse.ts";
import {
  BACKEND_PORT,
  CODEX_AUTH_ROOT,
  CONTAINER_PREFIX,
  DATA_ROOT,
  SLOT,
  WEB_PORT,
  localSandboxPolicy,
} from "../shared/config.ts";
import {
  backendJarBuild,
  buildBackendJar,
  upTouchesBackend,
} from "./backend-jar.ts";
import { linkSharedCodexAuth } from "./codex-login.ts";
import { composeArgs, writeComposeEnv } from "./compose.ts";
import { installConnectors } from "./connectors.ts";
import { contentHash } from "./content-hash.ts";
import { installHermesBundle } from "./hermes-bundle.ts";
import {
  clearGhostGatewaySocket,
  hermesHealth,
  hermesNeedsFreshStart,
  hermesRunning,
  removeStaleGatewaySocket,
} from "./hermes-container.ts";
import { type ImageTags, imageExists, stackImages } from "./images.ts";
import { prepareLangfuse } from "./langfuse.ts";
import { withBuildLock } from "./locks.ts";
import { LOCAL_DIR, PATHS } from "./paths.ts";
import { log, longRun, sh } from "./process.ts";
import { writeBundles } from "./quality-bundles.ts";
import { localSecrets, readUserEnv, writeSecretEnvFiles } from "./secrets.ts";
import { SANDBOX_NETWORK } from "./side-containers.ts";
import { checkout, hermesPins } from "./sources.ts";
import { webBuild } from "./web-build.ts";

/** compose.env 에 적는 값이다. 이미지 이름을 정하는 칸은 빠지면 안 된다. */
export type ComposeValues = ImageTags & Record<string, string>;

/** compose 를 부를 값을 준비한다. 사용자 파일 검사, 비밀값, 원본, 묶음, 이미지 태그다. 없는 빌드 전용 이미지는 여기서 만든다. */
export function prepare(
  services: string[] = [],
  reattach = true,
  noDeps = false,
): ComposeValues {
  // 띄울 수 없는 Docker 면 파일을 만들기 전에 멈춘다
  const host = currentDockerHost();
  const user = readUserEnv();
  const secrets = localSecrets();
  for (const dir of Object.values(PATHS)) mkdirSync(dir, { recursive: true });
  mkdirSync(join(PATHS.hermesHome, "profiles"), { recursive: true });
  writeSecretEnvFiles(user, secrets, reattach);

  const pins = hermesPins();
  checkout("providers", pins.providerRepo, pins.providerCommit);
  if (langfuseEnabled(PATHS.langfuse)) prepareLangfuse();
  const sourceCommit = sh("git", ["rev-parse", "HEAD"]);
  let running = hermesRunning();
  if (hermesNeedsFreshStart(running, hermesHealth(), services)) {
    log("Hermes 가 unhealthy 라 남은 gateway.sock 을 지우려고 먼저 멈춘다");
    spawnSync("docker", ["stop", `${CONTAINER_PREFIX}hermes`], {
      stdio: "ignore",
    });
    running = hermesRunning();
  }
  if (removeStaleGatewaySocket(PATHS.hermesHome, running))
    log("Hermes 가 돌지 않는데 남아 있던 gateway.sock 을 지웠다");
  if (!running) clearGhostGatewaySocket(PATHS.hermesHome);
  log(
    linkSharedCodexAuth(
      PATHS.hermesHome,
      SLOT.index,
      CODEX_AUTH_ROOT,
      !running || services.length === 0 || services.includes("hermes"),
    ),
  );
  const browserBase = `fos-local-browser:${contentHash(["browser"])}`;
  const backendBuild = backendJarBuild(
    contentHash([
      "backend",
      "contracts",
      "browser/service/synthetic/synthetic-stores.json",
    ]),
  );
  const web = webBuild();
  const values: ComposeValues = {
    FOS_LOCAL_PROJECT: SLOT.project,
    FOS_LOCAL_PREFIX: SLOT.containerPrefix,
    FOS_LOCAL_NETWORK: SLOT.network,
    SANDBOX_NETWORK,
    SANDBOX_IMAGE: "fos-local-sandbox:python3.12-bun1.4.5",
    FOS_LOCAL_SUBNET: SLOT.subnet,
    FOS_LOCAL_MYSQL_VOLUME: SLOT.mysqlVolume,
    BACKEND_ADDRESS: SLOT.backendAddress,
    CODEX_SHARED_HOME: CODEX_AUTH_ROOT,
    FOS_LOCAL_STACK_HOME: DATA_ROOT,
    DOCKER_SOCKET: host.socket,
    HERMES_UID: String(host.hermes.uid),
    HERMES_GID: String(host.hermes.gid),
    HERMES_RUN_AS_ROOT: hermesNeedsRootImage(host) ? "1" : "",
    BACKEND_USER: userSpec(host.backend),
    WEB_PORT: String(WEB_PORT),
    BACKEND_PORT: String(BACKEND_PORT),
    SOURCE_COMMIT: sourceCommit,
    HERMES_VERSION: pins.version,
    HERMES_TAG: pins.commit.slice(0, 12),
    HERMES_DOCKERFILE_TAG:
      createHash("sha256")
        .update(readFileSync(join(LOCAL_DIR, "hermes.Dockerfile")))
        // 이미지에 넣는 Claude Code 의 버전이다. 버전만 바꿔도 이미지를 다시 만든다
        .update(readFileSync(join(LOCAL_DIR, "claude-code/package.json")))
        .digest("hex")
        .slice(0, 8) + (hermesNeedsRootImage(host) ? "-root" : ""),
    BROWSER_UID: String(host.browserUid),
    BROWSER_BASE_IMAGE: browserBase,
    BROWSER_IMAGE:
      host.browserUid === BROWSER_BUILD_UID
        ? browserBase
        : `${browserBase}-u${host.browserUid}`,
    CONNECTORS_TAG: contentHash(["connectors"]),
    WEB_TAG: web.sourceTag,
    WEB_SOURCE_COMMIT: web.sourceCommit,
    BACKEND_SOURCE_TAG: backendBuild.sourceTag,
    QUALITY_BUNDLES_TAG: writeBundles(),
    HERMES_BUNDLE_TAG: installHermesBundle(),
    // 묶음 이미지를 만든 뒤 installConnectors 가 채운다
    FAKE_PLUGINS_TAG: "",
  };
  values.SANDBOX_POLICY = JSON.stringify(
    localSandboxPolicy(PATHS, values.SANDBOX_NETWORK, values.SANDBOX_IMAGE),
  );
  values.DOCKER_PROXY_TAG = createHash("sha256")
    .update(readFileSync(join(LOCAL_DIR, "docker/docker-proxy.ts")))
    .update(readFileSync(join(LOCAL_DIR, "docker/sandbox-proxy.ts")))
    .update(readFileSync(join(LOCAL_DIR, "docker/request-block.ts")))
    .update(readFileSync(join(LOCAL_DIR, "docker/request-guard.ts")))
    .digest("hex")
    .slice(0, 12);
  writeComposeEnv(values);
  const images = stackImages(values);
  // 빌드 전용 서비스(브라우저, 플러그인 묶음)는 compose up 이 만들지 않는다. 태그가 없을 때만 만든다
  const buildOnly = [
    "hermes-base",
    "browser",
    // 번호를 바꿀 필요가 없으면 두 태그가 같아 만들지 않는다
    "browser-user",
    "connectors",
    "sandbox",
  ] as const;
  // 잠금을 기다리는 사이 다른 슬롯이 같은 태그를 만들었을 수 있어 잠금 안에서 한 번 더 본다
  for (const service of buildOnly) {
    const image = images[service];
    if (!imageExists(image))
      withBuildLock(`build-${service}`, () => {
        if (!imageExists(image))
          longRun(
            `build-${service}`,
            "docker",
            composeArgs(["--profile", "build", "build", service]),
          );
      });
  }
  values.FAKE_PLUGINS_TAG = installConnectors(images.connectors);
  writeComposeEnv(values);
  // Hermes 만 다시 만드는 up 은 jar 를 만들지도 지우지도 않는다. 다른 워크트리가 띄운 backend 의 jar 를 지우지 않게 한다
  if (upTouchesBackend(services, noDeps)) buildBackendJar(backendBuild);
  return values;
}
