// Langfuse 를 준비하고 띄우며, 이미 있는 profile 의 plugin 을 켜짐 표식에 맞춘다. 값과 고정 버전은 ../langfuse 가 갖는다.
import {
  cpSync,
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";

import {
  LANGFUSE_PLUGIN,
  catalogMismatch,
  composeEnvText,
  dockerfileHasSdk,
  fillSecrets,
  hermesEnvText,
  langfuseEnabled,
  loginText,
  sdkMismatch,
  withLangfuseEnabled,
} from "../langfuse/langfuse.ts";
import {
  LANGFUSE_PORT,
  NETWORK,
  parseEnvFile,
  requireOrdinaryControlFile,
} from "../shared/config.ts";
import { requireOrdinaryDataRoot } from "../shared/disposable-namespace.ts";
import { composeArgs, langfuseComposeArgs } from "./compose.ts";
import {
  LANGFUSE,
  LANGFUSE_PLUGIN_SRC,
  LOCAL_DIR,
  MANAGED_MARKER,
  PATHS,
} from "./paths.ts";
import { StackError, log, longRun, sh, tryRun } from "./process.ts";
import { writeSecretFile } from "./secrets.ts";
import { checkout } from "./sources.ts";

/** Langfuse 의 비밀값 파일과 Hermes 에 줄 env 파일, plugin 원본을 준비한다. 있던 비밀값은 그대로 쓴다. */
export function prepareLangfuse(): void {
  for (const dir of [
    "postgres",
    "clickhouse",
    "clickhouse-logs",
    "minio",
    "redis",
  ])
    mkdirSync(join(LANGFUSE.home, dir), { recursive: true });
  const existing = existsSync(LANGFUSE.composeEnv)
    ? parseEnvFile(readFileSync(LANGFUSE.composeEnv, "utf-8"))
    : new Map<string, string>();
  const secrets = fillSecrets(existing);
  writeSecretFile(
    LANGFUSE.composeEnv,
    composeEnvText(secrets, LANGFUSE.home, LANGFUSE_PORT),
  );
  writeSecretFile(LANGFUSE.hermesEnv, hermesEnvText(secrets));
  writeSecretFile(LANGFUSE.login, loginText(secrets, LANGFUSE_PORT));
  checkout(
    "hermes-official-plugins",
    LANGFUSE_PLUGIN.repo,
    LANGFUSE_PLUGIN.sha,
  );
  const problems = [
    sdkMismatch(
      readFileSync(join(LANGFUSE_PLUGIN_SRC, "pyproject.toml"), "utf-8"),
    ),
    dockerfileHasSdk(
      readFileSync(join(LOCAL_DIR, "hermes.Dockerfile"), "utf-8"),
    )
      ? null
      : "hermes.Dockerfile 이 langfuse.ts 의 LANGFUSE_SDK 를 설치하지 않는다",
  ].filter(Boolean);
  if (problems.length > 0) throw new StackError(problems.join("\n"));
}

/** Langfuse 컨테이너를 띄우고 화면이 답할 때까지 기다린다. Hermes 이미지의 카탈로그가 고정값과 같은지도 본다. */
export function startLangfuse(hermesImage: string): void {
  const catalog = sh("docker", [
    "run",
    "--rm",
    "--entrypoint",
    "cat",
    hermesImage,
    "/opt/hermes/plugin-catalog/langfuse.yaml",
  ]);
  const mismatch = catalogMismatch(catalog);
  if (mismatch) throw new StackError(mismatch);
  // 화면 컨테이너가 로컬 스택 망에 붙으므로 망이 먼저 있어야 한다. 처음 up 이면 아직 없다
  if (!tryRun("docker", ["network", "inspect", NETWORK]))
    longRun("network-up", "docker", composeArgs(["up", "--no-start", "mysql"]));
  longRun(
    "langfuse-up",
    "docker",
    langfuseComposeArgs(["up", "-d", "--wait", "--wait-timeout", "600"]),
  );
}

/**
 * 이미 있는 에이전트 profile 의 Langfuse plugin 을 켜짐 표식에 맞춘다. 새 profile 은 설치 묶음의 틀이 맡는다.
 * 대상은 Control Plane 이 만든 profile(관리 표식) 가운데 fos-ctx plugin 이 있는 에이전트 profile 이다. 판정 전용 profile 은 두지 않는다.
 * 켜면 plugin 을 그 profile 의 plugins/langfuse 로 복사하고 plugins.enabled 에 더한다. 끄면 둘 다 되돌린다.
 * 다음 compose up 이 Hermes 를 다시 만들 때 반영된다.
 */
export function syncLangfuseProfiles(): void {
  const on = langfuseEnabled(PATHS.langfuse);
  const profilesDir = join(PATHS.hermesHome, "profiles");
  if (!existsSync(profilesDir)) return;
  const changed: string[] = [];
  for (const name of readdirSync(profilesDir)) {
    const dir = join(profilesDir, name);
    if (
      !existsSync(join(dir, MANAGED_MARKER)) ||
      !existsSync(join(dir, "plugins/fos-ctx"))
    )
      continue;
    const config = join(dir, "config.yaml");
    requireOrdinaryControlFile(config);
    const plugin = join(dir, "plugins/langfuse");
    requireOrdinaryDataRoot(plugin);
    const before = readFileSync(config, "utf-8");
    const after = withLangfuseEnabled(before, on);
    if (after !== before) writeFileSync(config, after);
    const had = existsSync(plugin);
    rmSync(plugin, { recursive: true, force: true });
    if (on)
      cpSync(LANGFUSE_PLUGIN_SRC, plugin, {
        recursive: true,
        filter: (src) => !/\/(tests|__pycache__|\.[^/]*)$/.test(src),
      });
    if (after !== before || had !== on) changed.push(name);
  }
  if (changed.length > 0)
    log(`Langfuse plugin 을 ${on ? "켰다" : "껐다"}: ${changed.join(", ")}`);
}
