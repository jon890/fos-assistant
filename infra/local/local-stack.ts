#!/usr/bin/env node
// 로컬 실제 검증 스택을 띄우고 내리는 얇은 명령이다. 구성은 infra/local/compose.yml 이 갖고,
// 이 파일은 compose 앞뒤의 준비(비밀값, 원본, 묶음, jar)와 사용자 파일 칸 검사만 한다.
// 띄우는 법과 필요한 칸은 infra/local/README.md 가 갖는다. 운영 값은 쓰지 않는다.
//
//   node infra/local/local-stack.ts up [서비스...] [--no-deps] [--take-over] [--no-reattach]  # 준비하고 compose 로 띄운다. --no-deps 는 지정한 서비스만 띄운다. --take-over 는 다른 워크트리가 띄운 슬롯을 이어받는다. --no-reattach 는 연결을 기본 비서에 다시 붙이는 예약을 끈다
//   node infra/local/local-stack.ts down            # 컨테이너만 내린다. 로컬 데이터와 볼륨은 남는다
//   node infra/local/local-stack.ts reset-db        # Control Plane DB 와 그것이 만든 profile 만 비우고 다시 띄운다. Codex 로그인은 남는다
//   node infra/local/local-stack.ts reset-user <admin|evaluation|메일 주소> [--keep-connections] # 사용자 한 명의 대화, 기억, 할 일, 연결만 처음 상태로 되돌린다
//   node infra/local/local-stack.ts wait-connections [연결 id...] [--minutes <분>] # 슬롯의 연결이 모두 준비될 때까지 기다리고 연결마다 상태를 낸다
//   node infra/local/local-stack.ts open [경로] [--file-only] # 첫 관리자 세션으로 이 슬롯의 화면을 연다
//   node infra/local/local-stack.ts status
//   node infra/local/local-stack.ts logs <서비스> [--follow]
//   node infra/local/local-stack.ts login codex|grok # Hermes root 에 공용 모델 계정을 기기 코드로 연결한다
//   node infra/local/local-stack.ts rest codex|grok... # 모든 슬롯에서 그 공용 계정을 쉬게 한다. resume 으로 푼다
//   node infra/local/local-stack.ts compose <인자...> # 같은 env 파일로 docker compose 를 그대로 부른다
//   node infra/local/local-stack.ts --slot <이름> remove # 기본 슬롯이 아닌 슬롯을 내리고 그 데이터와 번호를 지운다
//   node infra/local/local-stack.ts langfuse up|down|status  # 로컬 Langfuse 를 켜고 끈다. 켜면 모든 에이전트 profile 의 모델 호출이 거기 남는다
//
// 어느 명령이든 `--slot <이름>` 을 주면 그 슬롯의 스택을 다룬다. 없으면 메인 체크아웃에서는 기본 슬롯이고, 연결된 워크트리에서는 멈춘다. 슬롯은 README 의 "슬롯" 이 갖는다.
// 비밀값은 출력하지 않는다. 사용자 파일은 칸이 있는지만 보고, 만든 비밀값은 데이터 자리의 mode 600 파일에 둔다.
import { spawn, spawnSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import {
  chmodSync,
  closeSync,
  copyFileSync,
  cpSync,
  existsSync,
  lstatSync,
  statSync,
  mkdirSync,
  mkdtempSync,
  openSync,
  readFileSync,
  readlinkSync,
  readdirSync,
  realpathSync,
  renameSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { basename, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

import {
  BACKEND_PORT,
  BROWSER_LABEL,
  BUILD_LOCK,
  SLOT_START_LOCK,
  CODEX_AUTH_ROOT,
  CONTAINER_PREFIX,
  DATA_ROOT,
  DEFAULT_DATA_ROOT,
  LANGFUSE_PORT,
  NETWORK,
  REST_FILE,
  SERVICES,
  SLOT,
  SLOTS_ROOT,
  USER_ENV_FILE,
  WEB_PORT,
  dataPaths,
  knownSlots,
  localSandboxPolicy,
  loosePermissions,
  GOOGLE_FIELDS,
  googleOffWarning,
  financialAccountEnv,
  googleWebEnv,
  missingFields,
  missingMessage,
  parseEnvFile,
  resolveSlot,
  withoutSlotArgument,
} from "./shared/config.ts";
import {
  type MemoryLimit,
  BROWSER_BUILD_UID,
  DockerHostError,
  currentDockerHost,
  currentSlotMemory,
  hermesNeedsRootImage,
  userSpec,
} from "./docker/docker-host.ts";
import { readQualityBundles } from "./shared/quality-bundles.ts";
import {
  type GradleInvocation,
  type JavaSearch,
  gradleInvocation,
  JavaNotFoundError,
} from "../../scripts/lib/gradle-java.ts";
import {
  LocalApiError,
  waitForFirstAdmin,
  adminToken,
  restoreSandboxDefaults,
} from "./shared/api.ts";
import {
  LANGFUSE_PLUGIN,
  catalogMismatch,
  composeEnvText,
  dockerfileHasSdk,
  fillSecrets,
  hermesEnvText,
  langfuseEnabled,
  langfusePaths,
  loginText,
  sdkMismatch,
  withLangfuseEnabled,
  withLangfuseInTemplate,
} from "./langfuse/langfuse.ts";
import {
  LOCAL_PROVIDERS,
  describeRoute,
  routeBlocker,
  routeCheck,
  restProblem,
  restSlotReport,
  setRested,
  readStates,
  routeStatus,
  stopWatch,
  syncPastStaleList,
  syncRoute,
  usesSubscription,
  watchAlive,
  watchRoute,
  type ConfigChange,
  type RouteOptions,
  type RoutePaths,
} from "./model-account/provider-route.ts";
import { SUBSCRIPTION } from "./model-account/personal-subscription.ts";
import {
  openSession,
  sessionStateFile,
  sessionTarget,
  writeSessionState,
} from "./shared/web-session.ts";
import { parseWaitArgs, waitConnections } from "./verify/connections.ts";
import {
  type Inspected,
  parseResetArgs,
  resetUser,
  targetProblem,
} from "./verify/reset-user.ts";

const LOCAL_DIR = dirname(fileURLToPath(import.meta.url));
const ROOT = resolve(LOCAL_DIR, "../..");
const PATHS = dataPaths(DATA_ROOT);
const SANDBOX_NETWORK = `${SLOT.project}-sandbox`;
const SANDBOX_LABEL = "fos-local-sandbox-slot";
const COMPOSE_FILE = join(LOCAL_DIR, "compose.yml");
const COMPOSE_ENV = join(PATHS.run, "compose.env");
/** `up` 이 쓸 이미지 태그를 compose.env 에 적는 일과 옛 이미지를 지우는 일이 겹치지 않게 하는 잠금 폴더다. 빌드 동안에는 쥐지 않는다. */
const IMAGE_LOCK = join(dirname(BUILD_LOCK), "local-stack-images.lock");
const LANGFUSE = langfusePaths(PATHS.langfuse);
const LANGFUSE_COMPOSE_FILE = join(LOCAL_DIR, "langfuse/langfuse.yml");
const LANGFUSE_HERMES_FILE = join(LOCAL_DIR, "langfuse/langfuse-hermes.yml");
const LANGFUSE_PLUGIN_SRC = join(
  PATHS.src,
  "hermes-official-plugins",
  LANGFUSE_PLUGIN.subdir,
);

class StackError extends Error {}

/** Control Plane 이 토큰으로 만든 profile 에 dashboard-profile-api 가 남기는 표식 파일이다(common.py 의 MANAGED_MARKER). */
const MANAGED_MARKER = ".fos-assistant-managed";

function log(message: string): void {
  console.error(`[local-stack] ${message}`);
}

/**
 * 명령을 돌리고 표준 출력을 돌려준다. 실패하면 명령 이름과 끝 몇 줄만 알린다(인자에 비밀값을 넣지 않는다).
 * `timeout`(ms)을 주면 그 시간에 강제로 끊는다. SIGTERM 은 받은 명령이 미룰 수 있어 쓰지 않는다.
 */
export function sh(
  command: string,
  args: string[],
  cwd = ROOT,
  timeout?: number,
): string {
  const result = spawnSync(command, args, {
    cwd,
    encoding: "utf-8",
    maxBuffer: 64 * 1024 * 1024,
    timeout,
    killSignal: "SIGKILL",
  });
  if (
    timeout !== undefined &&
    (result.error as NodeJS.ErrnoException | undefined)?.code === "ETIMEDOUT"
  )
    throw new StackError(
      `${command} ${args.slice(0, 2).join(" ")} 이 ${timeout / 1000}초 안에 끝나지 않아 멈췄다`,
    );
  if (result.status !== 0) {
    const tail = `${result.stderr ?? ""}${result.stdout ?? ""}`
      .trim()
      .split("\n")
      .slice(-15)
      .join("\n");
    throw new StackError(
      `${command} ${args.slice(0, 2).join(" ")} 실패 (exit ${result.status})\n${tail}`,
    );
  }
  return (result.stdout ?? "").trim();
}

/** 출력을 로그 파일에 쓰며 오래 걸리는 명령을 돌린다. */
function longRun(
  name: string,
  command: string,
  args: string[],
  cwd = ROOT,
  env = process.env,
): void {
  mkdirSync(PATHS.logs, { recursive: true });
  const logFile = join(PATHS.logs, `${name}.log`);
  log(`${name} 진행 중. 기록: ${logFile}`);
  const result = spawnSync(
    "sh",
    ["-c", `exec "$0" "$@" > "${logFile}" 2>&1`, command, ...args],
    { cwd, env, stdio: "inherit" },
  );
  if (result.status !== 0) {
    const tail = readFileSync(logFile, "utf-8")
      .trim()
      .split("\n")
      .slice(-25)
      .join("\n");
    throw new StackError(`${name} 실패 (exit ${result.status})\n${tail}`);
  }
}

function tryRun(command: string, args: string[]): boolean {
  return spawnSync(command, args, { stdio: "ignore" }).status === 0;
}

function writeSecretFile(file: string, content: string): void {
  mkdirSync(dirname(file), { recursive: true });
  writeFileSync(file, content, { mode: 0o600 });
  chmodSync(file, 0o600);
}

/** Hermes dashboard_auth 의 assess_secret_strength 기준이다. */
function acceptedDashboardToken(token: string): boolean {
  const counts = new Map<string, number>();
  const characters = [...token];
  for (const character of characters)
    counts.set(character, (counts.get(character) ?? 0) + 1);
  if (characters.length < 43 || counts.size < 16) return false;
  let bits = 0;
  for (const count of counts.values())
    bits -= count * Math.log2(count / characters.length);
  return bits >= 128;
}

/** Hermes 대시보드가 받는 비밀값을 보존하고 기준에 못 미치는 옛 값을 교체한다. */
export function ensureDashboardToken(file: string): string {
  const existing = existsSync(file) ? readFileSync(file, "utf-8").trim() : "";
  if (acceptedDashboardToken(existing)) return existing;

  let token: string;
  do {
    token = randomBytes(32).toString("base64url");
  } while (!acceptedDashboardToken(token));
  writeSecretFile(file, token);
  return token;
}

/** Langfuse 를 켰으면 Hermes 에 키를 주는 덧붙임 파일도 붙인다. 켜짐이 바뀌면 compose 가 Hermes 를 다시 만든다. */
function composeArgs(args: string[]): string[] {
  const files = ["-f", COMPOSE_FILE];
  if (langfuseEnabled(PATHS.langfuse)) files.push("-f", LANGFUSE_HERMES_FILE);
  return ["compose", "--env-file", COMPOSE_ENV, ...files, ...args];
}

function langfuseComposeArgs(args: string[]): string[] {
  return [
    "compose",
    "--env-file",
    LANGFUSE.composeEnv,
    "-f",
    LANGFUSE_COMPOSE_FILE,
    ...args,
  ];
}

// ---------- 사용자 파일과 만든 비밀값 ----------

function readUserEnv(): Map<string, string> {
  if (existsSync(USER_ENV_FILE) && loosePermissions(USER_ENV_FILE))
    throw new StackError(
      `${USER_ENV_FILE} 을 다른 사람이 읽을 수 있다. chmod 600 으로 바꾼 뒤 다시 실행한다`,
    );
  const values = existsSync(USER_ENV_FILE)
    ? parseEnvFile(readFileSync(USER_ENV_FILE, "utf-8"))
    : null;
  const missing = missingFields(values);
  if (missing.length > 0)
    throw new StackError(missingMessage(USER_ENV_FILE, missing));
  // Google 리디렉션 주소는 기본 슬롯의 web 포트에만 등록돼 있다. 다른 슬롯은 Google 로그인을 끄고 로컬 관리자 토큰으로 돈다
  if (SLOT.index !== 0) {
    for (const key of Object.keys(GOOGLE_FIELDS)) values!.delete(key);
    log(
      `슬롯 ${SLOT.name} 은 Google 로그인 없이 돈다. 화면은 open 명령으로 연다. 사람이 Google 로 로그인해야 하면 기본 슬롯을 쓴다`,
    );
    return values!;
  }
  const googleMissing = missingFields(values, GOOGLE_FIELDS);
  if (googleMissing.length > 0)
    console.warn(googleOffWarning(USER_ENV_FILE, googleMissing));
  return values!;
}

/** 로컬에서만 쓰는 비밀값을 처음 한 번 만든다. 다시 띄워도 같은 값을 써야 로그인과 암호화한 데이터가 남는다. */
function localSecrets(): Record<string, string> {
  const names = [
    "jwt-secret",
    "auth-secret",
    "listener-key",
    "mysql-password",
    "mysql-root-password",
  ];
  const values: Record<string, string> = {};
  for (const name of names) {
    const file = join(PATHS.secrets, name);
    if (!existsSync(file))
      writeSecretFile(file, randomBytes(32).toString("hex"));
    values[name] = readFileSync(file, "utf-8").trim();
  }
  values["dashboard-token"] = withBuildLock(
    "로컬 대시보드 토큰 준비",
    () => ensureDashboardToken(join(PATHS.secrets, "dashboard-token")),
    join(PATHS.run, "dashboard-token.lock"),
  );
  const kek = join(PATHS.secrets, "kek.keys");
  if (!existsSync(kek))
    writeSecretFile(kek, `local-kek-1:${randomBytes(32).toString("base64")}\n`);
  // Control Plane 이 파일로만 읽는다. 바꾸면 이전 키로 만든 주문 줄이 남은 동안 금융이 닫히므로 한 번만 만든다
  const digestKey = join(PATHS.secrets, "financial-digest-key");
  if (!existsSync(digestKey))
    writeSecretFile(digestKey, randomBytes(32).toString("hex"));
  return values;
}

/**
 * `up --no-reattach` 일 때만 다시 붙이기 예약(application.yml 의 `assistant.connector.binding.drift-cron`)을 끄는 칸을 낸다.
 * 켤 때는 칸을 두지 않아 application.yml 의 값을 그대로 쓴다.
 */
export function reattachEnv(on: boolean): Record<string, string> {
  return on ? {} : { ASSISTANT_CONNECTOR_BINDING_DRIFTCRON: "-" };
}

/** 서비스마다 비밀값과 켤 때만 넣는 칸을 담은 env 파일이다. compose.yml 의 env_file 이 읽는다. */
function writeSecretEnvFiles(
  user: Map<string, string>,
  secrets: Record<string, string>,
  reattach: boolean,
): void {
  const files: Record<string, Record<string, string>> = {
    mysql: {
      MYSQL_DATABASE: "assistant",
      MYSQL_USER: "assistant",
      MYSQL_PASSWORD: secrets["mysql-password"],
      MYSQL_ROOT_PASSWORD: secrets["mysql-root-password"],
    },
    // Hermes 환경에는 모델 자격 증명(ANTHROPIC_*, CLAUDE_*)을 두지 않는다. 운영과 같은 길로만 넣는다
    hermes: {
      HERMES_DASHBOARD_PROFILE_API_SECRET: secrets["dashboard-token"],
      API_SERVER_KEY: secrets["listener-key"],
    },
    backend: {
      DB_PASSWORD: secrets["mysql-password"],
      ASSISTANT_JWT_SECRET: secrets["jwt-secret"],
      HERMES_DASHBOARD_TOKEN: secrets["dashboard-token"],
      ASSISTANT_FIRST_ADMIN_EMAIL: user.get("ASSISTANT_FIRST_ADMIN_EMAIL")!,
      ...financialAccountEnv(
        SLOT.index,
        process.env.FOS_LOCAL_FINANCIAL_ACCOUNT,
        user.get("ASSISTANT_FIRST_ADMIN_EMAIL")!,
      ),
      ...reattachEnv(reattach),
    },
    web: {
      ASSISTANT_JWT_SECRET: secrets["jwt-secret"],
      AUTH_SECRET: secrets["auth-secret"],
      // 쿠키는 포트를 가리지 않아 슬롯끼리 localhost 의 로그인 쿠키를 덮는다. 기본 슬롯이 아닌 슬롯은 쿠키 이름을 슬롯마다 다르게 둔다
      ...(SLOT.index === 0
        ? {}
        : { AUTH_COOKIE_PREFIX: `authjs-${SLOT.name}` }),
      ...googleWebEnv(user),
    },
  };
  for (const [name, env] of Object.entries(files))
    writeSecretFile(
      join(PATHS.run, `${name}.env`),
      Object.entries(env)
        .map(([key, value]) => `${key}=${value}`)
        .join("\n") + "\n",
    );
}

// ---------- 원본과 묶음 ----------

/** Hermes 연동 기준 버전이다. hermes/tests/hermes_contract.py 가 원본이다. */
function hermesPins(): {
  version: string;
  commit: string;
  providerRepo: string;
  providerCommit: string;
} {
  const text = readFileSync(
    join(ROOT, "hermes/tests/hermes_contract.py"),
    "utf-8",
  );
  const pick = (name: string) => {
    const match = text.match(new RegExp(`^${name} = "([^"]+)"`, "m"));
    if (!match)
      throw new StackError(`hermes_contract.py 에서 ${name} 를 읽지 못했다`);
    return match[1];
  };
  return {
    version: pick("HERMES_VERSION"),
    commit: pick("HERMES_COMMIT"),
    providerRepo: pick("PROVIDER_PLUGIN_REPOSITORY"),
    providerCommit: pick("PROVIDER_PLUGIN_COMMIT"),
  };
}

/** 고정 commit 의 원본을 데이터 자리에 받는다. 이미 그 commit 이면 그대로 둔다. */
function checkout(name: string, repo: string, commit: string): void {
  const dir = join(PATHS.src, name);
  if (
    existsSync(join(dir, ".git")) &&
    sh("git", ["-C", dir, "rev-parse", "HEAD"]) === commit
  )
    return;
  mkdirSync(dir, { recursive: true });
  if (!existsSync(join(dir, ".git"))) sh("git", ["init", "-q", dir]);
  log(`${name} 원본을 ${commit.slice(0, 12)} 로 받는다`);
  sh("git", ["-C", dir, "fetch", "-q", "--depth", "1", repo, commit]);
  sh("git", ["-C", dir, "checkout", "-q", "--detach", "FETCH_HEAD"]);
}

function imageExists(image: string): boolean {
  return tryRun("docker", ["image", "inspect", image]);
}

/**
 * 종류마다 남길 최근 이미지 수다. 여기 없는 이름의 이미지는 지우지 않는다. 쓰는 중인 이미지는 이 수와 상관없이 남는다.
 * 브랜치마다 바뀌는 web, browser, connectors 는 없어져도 1~2분이면 다시 만들어 최근 셋만 남긴다.
 * 드물게 바뀌고 한 벌이 수 GB 인 나머지는 지금 것과 바로 앞의 것만 남긴다.
 */
export const KEPT_IMAGES: Record<string, number> = {
  "fos-local-web": 3,
  "fos-local-browser": 3,
  "fos-local-connectors": 3,
  "fos-local-hermes": 2,
  "fos-local-hermes-base": 2,
  "fos-local-sandbox": 2,
};

/** compose.env 의 값이 가리키는 이미지 이름이다. 열쇠는 compose 의 서비스 이름이다. */
export function stackImages(values: Record<string, string>) {
  return {
    "hermes-base": `fos-local-hermes-base:${values.HERMES_TAG}`,
    hermes: `fos-local-hermes:${values.HERMES_TAG}-${values.HERMES_DOCKERFILE_TAG}`,
    browser: values.BROWSER_BASE_IMAGE,
    "browser-user": values.BROWSER_IMAGE,
    connectors: `fos-local-connectors:${values.CONNECTORS_TAG}`,
    sandbox: values.SANDBOX_IMAGE,
    web: `fos-local-web:${values.WEB_TAG}`,
  };
}

export type LocalImage = { name: string; created: number };

/** `stackImages` 가 지은 이름에서 그 이미지를 만들 때 쓴 바탕 이미지의 이름을 꺼낸다. 바탕이 없으면 빈 배열이다. */
function baseImage(name: string): string[] {
  const hermes = /^fos-local-hermes:([^-]+)-/.exec(name);
  if (hermes) return [`fos-local-hermes-base:${hermes[1]}`];
  const browser = /^(fos-local-browser:.+)-u\d+$/.exec(name);
  return browser ? [browser[1]] : [];
}

/**
 * 지울 이미지 이름이다. 종류마다 최근 것과 `used` 에 있는 것, 그 둘의 바탕 이미지를 뺀 나머지다.
 * 바탕은 컨테이너가 직접 쓰지 않지만, 없으면 그 슬롯의 다음 `up` 이 다시 만든다. hermes-base 는 5~9분이 걸린다.
 */
export function staleImages(images: LocalImage[], used: string[]): string[] {
  const kinds = Object.entries(KEPT_IMAGES).map(([kind, keep]) => {
    const names = images
      .filter(
        ({ name }) => name.startsWith(`${kind}:`) && !name.endsWith(":<none>"),
      )
      .sort((a, b) => b.created - a.created)
      .map(({ name }) => name);
    return { recent: names.slice(0, keep), old: names.slice(keep) };
  });
  const kept = [...used, ...kinds.flatMap(({ recent }) => recent)];
  const keptOrBase = new Set([...kept, ...kept.flatMap(baseImage)]);
  return kinds
    .flatMap(({ old }) => old)
    .filter((name) => !keptOrBase.has(name));
}

/** compose.env 를 적고 이 시간이 지나지 않은 슬롯은 아직 `up` 이 도는 중일 수 있다고 본다. 첫 빌드 30분과 빌드 차례를 기다리는 시간보다 넉넉하게 둔다. */
const UP_WINDOW_MS = 6 * 60 * 60 * 1000;

/**
 * 최근에 적은 compose.env 들이 가리키는 이미지다. `up` 은 이미지가 있는지 보기 전에 이 파일을 적으므로,
 * 막 만들었거나 곧 쓸 이미지가 아직 컨테이너가 없어도 여기 있다.
 */
export function recentStackImages(
  composeEnvs: string[],
  now = Date.now(),
): string[] {
  return composeEnvs.flatMap((file) => {
    const written = statSync(file, { throwIfNoEntry: false })?.mtimeMs;
    if (written === undefined || now - written > UP_WINDOW_MS) return [];
    const values = Object.fromEntries(
      parseEnvFile(readFileSync(file, "utf-8")),
    );
    return Object.values(stackImages(values)).filter(Boolean);
  });
}

/** 모든 슬롯의 compose.env 자리다. */
function slotComposeEnvs(): string[] {
  const slots = existsSync(SLOTS_ROOT) ? readdirSync(SLOTS_ROOT) : [];
  const roots = [DEFAULT_DATA_ROOT, ...slots.map((n) => join(SLOTS_ROOT, n))];
  return [
    ...new Set([COMPOSE_ENV, ...roots.map((r) => join(r, "run/compose.env"))]),
  ];
}

function localImages(): LocalImage[] {
  return sh("docker", [
    "images",
    "--filter",
    "reference=fos-local-*",
    "--format",
    "{{.Repository}}:{{.Tag}}\t{{.CreatedAt}}",
  ])
    .split("\n")
    .filter(Boolean)
    .map((line) => {
      // 시각은 "2026-01-02 03:04:05 +0900 KST" 꼴이다. 끝의 시간대 이름은 Date 가 읽지 못해 뺀다
      const [name, at] = line.split("\t");
      const created = Date.parse(at.split(" ").slice(0, 3).join(" "));
      if (Number.isNaN(created))
        throw new StackError(`이미지를 만든 시각을 읽지 못했다: ${line}`);
      return { name, created };
    });
}

/**
 * 어느 컨테이너든(멈춘 것도) 쓰는 이미지와, 슬롯의 컨테이너가 나중에 띄울 이미지다.
 * 브라우저와 실행 공간은 쓸 때 컨테이너를 만들어, 그 전에는 backend 와 docker-proxy 의 환경 변수에만 이름이 있다.
 */
function containerImages(): string[] {
  const containers = sh("docker", [
    "ps",
    "-a",
    "--format",
    '{{.ID}}\t{{.Image}}\t{{.Label "com.docker.compose.project"}}',
  ])
    .split("\n")
    .filter(Boolean)
    .map((line) => line.split("\t"));
  const slots = containers
    // 마지막 줄의 컨테이너에 라벨이 없으면 끝의 빈 칸이 잘려 셋째 값이 없다
    .filter(([, , project = ""]) => isLocalProject(project))
    .map(([id]) => id);
  // 환경 변수에는 비밀값도 있어 이미지 이름 둘만 꺼낸다
  const later =
    slots.length === 0
      ? ""
      : sh("docker", [
          "inspect",
          "--format",
          '{{range .Config.Env}}{{$e := split . "="}}{{if or (eq (index $e 0) "ASSISTANT_BROWSER_IMAGE") (eq (index $e 0) "SANDBOX_IMAGE")}}{{println (index $e 1)}}{{end}}{{end}}',
          ...slots,
        ]);
  return [
    ...containers.map(([, image]) => image),
    ...later.split("\n").filter(Boolean),
  ];
}

export type PruneSteps = {
  locked: (run: () => void) => void;
  images: () => LocalImage[];
  used: () => string[];
  remove: (image: string) => void;
  log: (message: string) => void;
};

/** 오류의 까닭을 한 줄로 만든다. */
function reason(error: unknown): string {
  return (error instanceof Error ? error.message : String(error)).replace(
    /\s+/g,
    " ",
  );
}

/** 쓰지 않는 옛 이미지를 지운다. 띄우는 일은 이미 끝났으므로 실패는 한 줄로 알리기만 한다. */
export function pruneImages(steps: PruneSteps): void {
  try {
    steps.locked(() => {
      const removed: string[] = [];
      const failed: string[] = [];
      let why = "";
      for (const image of staleImages(steps.images(), steps.used()))
        try {
          steps.remove(image);
          removed.push(image);
        } catch (error) {
          failed.push(image);
          why ||= reason(error);
        }
      if (removed.length > 0)
        steps.log(
          `쓰지 않는 옛 이미지 ${removed.length}개를 지웠다: ${removed.join(", ")}`,
        );
      if (failed.length > 0)
        steps.log(
          `옛 이미지 ${failed.length}개를 지우지 못했다. 스택에는 영향이 없다: ${failed.join(", ")}. 첫 까닭: ${why}`,
        );
    });
  } catch (error) {
    steps.log(
      `옛 이미지를 정리하지 못했다. 스택에는 영향이 없다: ${reason(error)}`,
    );
  }
}

/** Docker 와 모든 슬롯의 지금 상태를 읽어 정리하는 단계다. 강제 선택지를 쓰지 않아 컨테이너가 쓰는 이미지는 Docker 도 거절한다. */
export const DOCKER_PRUNE_STEPS: PruneSteps = {
  locked: (run) => withBuildLock("옛 이미지 정리", run, IMAGE_LOCK),
  images: localImages,
  used: () => [...recentStackImages(slotComposeEnvs()), ...containerImages()],
  remove: (image) => void sh("docker", ["image", "rm", image]),
  log,
};

/** 빌드 캐시 상한의 기본값(GB)이다. 같은 Docker 를 쓰는 다른 저장소의 캐시까지 합한 크기다. */
const BUILD_CACHE_GB = 20;

/** Docker 가 크기를 적는 단위다. 1000 배씩 커진다. */
const SIZE_UNITS = ["B", "kB", "MB", "GB", "TB"];

function sizeBytes(text: string): number {
  const match = /^([\d.]+)([kMGT]?B)$/.exec(text);
  if (!match) throw new StackError(`빌드 캐시 크기를 읽지 못했다: ${text}`);
  return Number(match[1]) * 1000 ** SIZE_UNITS.indexOf(match[2]);
}

export type CachePruneSteps = {
  /** 줄일 수 있는 캐시의 크기다. `47.85GB` 꼴이다. */
  size: () => string;
  /** 빌드 잠금을 잡고 푸는 함수를 돌려준다. 다른 빌드가 쥐고 있으면 기다리지 않고 undefined 다. */
  tryLock: () => (() => void) | undefined;
  prune: (keepBytes: number) => void;
  log: (message: string) => void;
};

/**
 * 빌드 캐시가 상한을 넘으면 오래 쓰지 않은 것부터 상한까지만 줄인다. `limitGb` 는 FOS_LOCAL_BUILD_CACHE_GB 의 값이다.
 * 띄우는 일은 이미 끝났으므로 실패는 한 줄로 알리기만 한다. 줄이는 동안 빌드 잠금을 쥐어 다른 슬롯의 빌드와 겹치지 않는다.
 */
export function pruneBuildCache(steps: CachePruneSteps, limitGb = ""): void {
  try {
    const gb = limitGb.trim() === "" ? BUILD_CACHE_GB : Number(limitGb);
    // 0 에 가까운 값은 캐시를 모두 비우게 된다
    if (!Number.isFinite(gb) || gb < 1)
      throw new StackError(
        `FOS_LOCAL_BUILD_CACHE_GB 는 1 이상의 숫자(GB)다: ${limitGb}`,
      );
    const limit = Math.floor(gb * 1000 ** 3);
    const size = steps.size();
    if (sizeBytes(size) <= limit) return;
    const release = steps.tryLock();
    if (!release) {
      steps.log(
        `빌드 캐시가 ${size} 로 상한 ${gb}GB 를 넘었지만 다른 슬롯이 빌드하는 중이라 줄이지 않는다. 다음 up 이 다시 본다`,
      );
      return;
    }
    try {
      steps.prune(limit);
    } finally {
      release();
    }
    steps.log(
      `빌드 캐시가 ${size} 라 오래 쓰지 않은 것부터 ${gb}GB 까지 줄였다`,
    );
  } catch (error) {
    steps.log(
      `빌드 캐시를 정리하지 못했다. 스택에는 영향이 없다: ${reason(error)}`,
    );
  }
}

/** 캐시 크기를 읽는 시간과 줄이는 시간의 상한이다. 줄이다 끊기면 그때까지 지운 만큼만 줄고, 다음 `up` 이 이어서 줄인다. */
const CACHE_SIZE_MS = 60_000;
const CACHE_PRUNE_MS = 3 * 60_000;

export const DOCKER_CACHE_STEPS: CachePruneSteps = {
  // 이미지와 나눠 쓰는 캐시는 prune 이 세지도 지우지도 않는다. 그것을 뺀 RECLAIMABLE 을 읽어야 상한과 견주는 값이 같다(실측)
  size: () =>
    sh(
      "docker",
      ["system", "df", "--format", "{{.Type}}\t{{.Reclaimable}}"],
      ROOT,
      CACHE_SIZE_MS,
    )
      .split("\n")
      .find((line) => line.startsWith("Build Cache\t"))
      ?.split("\t")[1] ?? "없음",
  tryLock: () => tryBuildLock(),
  prune: (keepBytes) =>
    void sh(
      "docker",
      ["builder", "prune", "-f", "--keep-storage", String(keepBytes)],
      ROOT,
      CACHE_PRUNE_MS,
    ),
  log,
};

/** 저장소 경로의 지금 내용을 나타내는 짧은 값이다. 커밋한 tree 와 커밋하지 않은 변경을 함께 본다. 이미지 태그로 쓴다. */
function contentHash(dirs: string[]): string {
  const hash = createHash("sha256");
  for (const dir of dirs) {
    hash.update(sh("git", ["rev-parse", `HEAD:${dir}`]));
    hash.update(sh("git", ["diff", "HEAD", "--", dir]));
    for (const file of sh("git", [
      "ls-files",
      "--others",
      "--exclude-standard",
      "--",
      dir,
    ])
      .split("\n")
      .filter(Boolean)) {
      hash.update(file);
      hash.update(readFileSync(join(ROOT, file)));
    }
  }
  return hash.digest("hex").slice(0, 12);
}

/** 폴더 안 파일의 이름과 내용으로 만든 짧은 값이다. 바뀌면 그 폴더를 읽는 컨테이너를 다시 만든다. */
function treeHash(dir: string): string {
  const hash = createHash("sha256");
  const files = readdirSync(dir, { recursive: true, withFileTypes: true })
    .filter((e) => e.isFile())
    .map((e) => join(e.parentPath, e.name))
    .sort();
  for (const file of files) {
    hash.update(file.slice(dir.length));
    hash.update(readFileSync(file));
  }
  return hash.digest("hex").slice(0, 16);
}

/** 저장소의 Java 로 bootJar 를 만드는 호출이다. 그 Java 가 없으면 Gradle 을 부르지 않고 안내하며 멈춘다. */
export function backendJarGradle(search?: JavaSearch): GradleInvocation {
  try {
    return gradleInvocation(ROOT, ["--quiet", ":app:bootJar"], search);
  } catch (error) {
    if (!(error instanceof JavaNotFoundError)) throw error;
    throw new StackError(error.message);
  }
}

/**
 * Control Plane 실행 묶음(bootJar)을 원본 내용 값의 이름으로 데이터 자리에 둔다. 그 이름이 이미 있으면 빌드하지 않는다.
 * 도는 JVM 이 연 jar 를 덮어쓰면 클래스를 읽지 못해 요청이 멈춘다(실측). 그래서 새 이름으로 두고 컨테이너를 바꾼다.
 */
function buildBackendJar(sourceTag: string): void {
  const target = join(PATHS.backend, `app-${sourceTag}.jar`);
  if (existsSync(target)) return;
  const gradle = backendJarGradle();
  withBuildLock("build-backend", () =>
    longRun(
      "build-backend",
      gradle.command,
      gradle.args,
      join(ROOT, "backend"),
      gradle.env,
    ),
  );
  const libs = join(ROOT, "backend/app/build/libs");
  const jar = readdirSync(libs).find(
    (name) => name.endsWith(".jar") && !name.endsWith("-plain.jar"),
  );
  if (!jar) throw new StackError("backend/app/build/libs 에 실행 jar 가 없다");
  mkdirSync(PATHS.backend, { recursive: true });
  copyFileSync(join(libs, jar), `${target}.tmp`);
  renameSync(`${target}.tmp`, target);
  // 지난 jar 는 지우되 이 슬롯의 도는 backend 가 쓰는 jar 는 남긴다.
  // 그 컨테이너가 이번 up 에서 바뀌지 않으면(다른 워크트리가 띄운 backend, Hermes 만 다시 만드는 up) 재시작할 때 그 jar 를 다시 연다(실측)
  for (const old of staleJars(readdirSync(PATHS.backend), [
    target,
    runningBackendJar(),
  ]))
    rmSync(join(PATHS.backend, old));
}

/** 지워도 되는 지난 jar 이름이다. keep 은 남길 jar 의 경로나 이름이다(컨테이너 안 경로여도 파일 이름으로 맞춘다). */
export function staleJars(
  names: string[],
  keep: (string | undefined)[],
): string[] {
  const kept = new Set(keep.filter(Boolean).map((k) => basename(k as string)));
  return names.filter((name) => name.endsWith(".jar") && !kept.has(name));
}

/** 이 슬롯의 backend 컨테이너가 실행하는 jar 의 컨테이너 안 경로다. 컨테이너가 없으면 undefined 다. */
function runningBackendJar(): string | undefined {
  const result = spawnSync(
    "docker",
    ["inspect", "-f", "{{json .Config.Cmd}}", `${CONTAINER_PREFIX}backend`],
    { encoding: "utf-8" },
  );
  if (result.status !== 0) return undefined;
  const cmd = JSON.parse(result.stdout) as string[] | null;
  return cmd?.find((arg) => arg.endsWith(".jar"));
}

/** 이 up 이 backend 컨테이너를 만들거나 바꿀 수 있는지다. web 은 backend 에 기대므로 backend 도 맞춘다. */
export function upTouchesBackend(services: string[]): boolean {
  return (
    services.length === 0 ||
    services.includes("backend") ||
    services.includes("web")
  );
}

/**
 * 가짜 시세가 토스증권 플러그인의 선언에서 가져다 쓰는 도구다. 계좌 도구는 없다.
 * 주문 준비 도구는 승인 카드가 뜨는지, 뜨지 않아야 할 때 부르지 않았는지 보려고 둔다. 주문 실행 도구는 카드를 만들려면 선언해야 해서 두고, 가짜 서버는 늘 실패로 답한다.
 */
const FAKE_QUOTE_TOOLS = [
  "get_quotes",
  "get_candles",
  "get_sector_rankings",
  "get_sector",
  "get_sector_stocks",
  "get_stocks",
  "get_market_indicator_candles",
  "get_market_calendar",
  "prepare_trade",
  "create_order",
];
/** 가짜 시세에 원문을 함께 설치하는 토스증권 플러그인의 스킬이다. */
const FAKE_QUOTE_SKILLS = [
  "investment-study",
  "investment-hypothesis",
  "tossinvest",
];

/**
 * 가짜 플러그인마다의 선언이다. 도구의 이름과 설명을 실제 선언에서 가져와 모델이 실제 연결에서와 같은 도구를 보게 한다.
 * 워크벤치는 실제와 같은 id 를 쓴다. 시세는 실제 토스증권 연결을 가리지 않게 id 를 따로 둔다.
 */
export function fakePluginDeclarations(): Record<
  string,
  Record<string, unknown>
> {
  const declaration = (path: string) =>
    JSON.parse(readFileSync(join(ROOT, path), "utf-8")) as Record<
      string,
      unknown
    >;
  // 헤더는 원격 서버에 보내는 것이라 로컬 서버의 선언에 두지 않는다
  const { headers: _headers, ...workbench } = declaration(
    "hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology/assistant.json",
  );
  const { tools, execution_guard: guard } = declaration(
    "connectors/tossinvest/assistant.json",
  ) as {
    tools: Record<string, unknown>;
    execution_guard: Record<string, unknown> & {
      operations: Record<string, string>;
    };
  };
  return {
    "valuation-ontology": {
      ...workbench,
      title: "금융 워크벤치(로컬 가짜)",
    },
    // 모델에게 보이는 이름에 "가짜" 를 넣지 않는다. 시세의 출처를 서비스 이름으로 적는지 보려는 것이다
    "gasang-securities": {
      schema: 2,
      id: "gasang-securities",
      title: "가상증권 시세",
      description:
        "종목과 지수, 섹터의 시세를 읽고, 승인받을 주문을 준비합니다.",
      link: "https://github.com/jon890/fos-assistant",
      link_kind: "project",
      fields: [
        {
          key: "key",
          env: "GASANG_SECURITIES_KEY",
          label: "자리표시 값",
          description: "가짜 서버는 값을 보지 않습니다.",
          secret: true,
          required: true,
        },
        {
          key: "account",
          env: "GASANG_SECURITIES_ACCOUNT_SEQ",
          label: "지어낸 계좌 순번",
          description: "승인 카드를 만들 때만 씁니다. 실제 계좌가 아닙니다.",
          secret: false,
          required: true,
        },
      ],
      verify: { tool: "get_sector_rankings" },
      default_tool_policy: "deny",
      tools: Object.fromEntries(
        FAKE_QUOTE_TOOLS.map((name) => [name, tools[name]]),
      ),
      // 실제 선언에서 주문 넣기 하나만 남긴 것이다. 이 선언이 있어야 준비가 승인 카드로 이어진다
      execution_guard: {
        protocol: guard.protocol,
        prepare_tool: guard.prepare_tool,
        scope_fields: guard.scope_fields,
        operations: { create_order: guard.operations.create_order },
      },
      errors: {
        INVALID_INPUT: { category: "invalid_input", recovery: "fix_input" },
        UNAVAILABLE: { category: "unavailable", recovery: "retry_later" },
      },
    },
    // 실제 가계부 플러그인이 없어 선언도 여기서 짓는다
    "gasang-ledger": {
      schema: 2,
      id: "gasang-ledger",
      title: "가상 가계부",
      description: "결제 내역을 가계부에 넣습니다.",
      link: "https://github.com/jon890/fos-assistant",
      link_kind: "project",
      fields: [
        {
          key: "key",
          env: "GASANG_LEDGER_KEY",
          label: "자리표시 값",
          description: "가짜 서버는 값을 보지 않습니다.",
          secret: true,
          required: true,
        },
      ],
      verify: { tool: "get_ledger" },
      default_tool_policy: "deny",
      tools: {
        get_ledger: {
          risk: "READ",
          title: "가계부 보기",
          summary: "가계부의 이름과 통화를 읽어요.",
          description: "내 가계부의 이름과 통화를 읽습니다.",
        },
        add_entries: {
          risk: "WRITE",
          approval: "required",
          outbound: false,
          conversation_grant: true,
          title: "가계부에 넣기",
          summary: "결제 내역을 내 가계부에 넣어요.",
          description:
            "결제 내역을 내 가계부에 넣습니다. 부탁받은 내역을 entries 하나에 모두 담아 한 번에 부릅니다. 항목마다 date(YYYY-MM-DD), store(가게 이름), amount(원, 정수)를 적습니다. 모르는 값을 지어내지 않습니다.",
          arg_labels: { entries: "결제 내역" },
        },
      },
      errors: {
        INVALID_INPUT: { category: "invalid_input", recovery: "fix_input" },
      },
    },
  };
}

/** 가짜 플러그인의 서버, 선언, 스킬을 한 폴더에 모으고 플러그인 id 를 돌려준다. */
export function stageFakePlugins(staging: string): string[] {
  cpSync(join(LOCAL_DIR, "fake-plugins"), staging, { recursive: true });
  const declarations = fakePluginDeclarations();
  for (const [id, declared] of Object.entries(declarations))
    writeFileSync(
      join(staging, id, "assistant.json"),
      JSON.stringify(declared),
    );
  // 가짜 워크벤치가 제안이 원문을 옮겼는지 비교할 지어낸 글이다. 공시는 판정 기록에 수치를 적어야 해서 뺀다
  for (const file of readdirSync(join(LOCAL_DIR, "fake-study-site")))
    if (file.endsWith(".txt") && !file.startsWith("filing-"))
      cpSync(
        join(LOCAL_DIR, "fake-study-site", file),
        join(staging, "valuation-ontology/originals", file),
      );
  // 시세를 쓰는 지침은 사본을 두지 않고 원문을 설치해, 고친 글을 그대로 확인한다
  for (const skill of FAKE_QUOTE_SKILLS)
    cpSync(
      join(ROOT, "connectors/tossinvest/skills", skill),
      join(staging, "gasang-securities/skills", skill),
      { recursive: true },
    );
  return Object.keys(declarations);
}

/**
 * 플러그인 묶음 이미지의 설치본과 로컬에서만 쓰는 가짜 플러그인(infra/local/fake-plugins)을 데이터 자리에 둔다.
 * 목록은 대시보드 plugin 이 이 폴더에서 스스로 만든다. 가짜까지 담은 표시가 달라지면 폴더를 비우고 다시 둔다.
 * 가짜의 내용 해시를 돌려준다. compose 라벨에 넣어, 가짜만 바뀌어도 Hermes 를 다시 만들게 한다.
 */
function installConnectors(image: string): string {
  const fakes = mkdtempSync(join(tmpdir(), "fos-local-plugins-"));
  try {
    stageFakePlugins(fakes);
    const fakeTag = treeHash(fakes);
    const marker = join(PATHS.connectors, ".image");
    const installed = `${image} ${fakeTag}`;
    if (existsSync(marker) && readFileSync(marker, "utf-8") === installed)
      return fakeTag;
    const staging = mkdtempSync(join(tmpdir(), "fos-local-connectors-"));
    const id = sh("docker", ["create", image, "/none"]);
    try {
      sh("docker", ["cp", `${id}:/bundle/.`, staging]);
    } finally {
      tryRun("docker", ["rm", "-f", id]);
    }
    // Hermes 가 이 폴더를 바로 붙이고 있어 폴더 자체는 두고 안만 바꾼다. 묶음이 바뀌면 compose 가 Hermes 를 다시 만든다
    mkdirSync(PATHS.connectors, { recursive: true });
    for (const entry of readdirSync(PATHS.connectors))
      rmSync(join(PATHS.connectors, entry), { recursive: true, force: true });
    cpSync(join(staging, "hermes/connectors"), PATHS.connectors, {
      recursive: true,
    });
    cpSync(fakes, PATHS.connectors, { recursive: true });
    rmSync(staging, { recursive: true, force: true });
    // 실행 공간은 플러그인 하위 폴더를 하나씩 붙여 지워진 옛 폴더를 계속 본다. 내려 두면 Hermes 가 다음 사용 때 다시 만든다.
    // 작업 파일과 집은 데이터 자리에 붙인 것이라 남는다
    removeSandboxContainers();
    writeFileSync(marker, installed);
    return fakeTag;
  } finally {
    rmSync(fakes, { recursive: true, force: true });
  }
}

/** 대시보드 plugin 묶음을 만들어 Hermes 집의 plugin 자리에 둔다. MCP 주소는 망 안의 Control Plane 이다. */
function installHermesBundle(): string {
  const staging = mkdtempSync(join(tmpdir(), "fos-local-bundle-"));
  rmSync(staging, { recursive: true, force: true });
  sh("bash", [
    "hermes/bundle.sh",
    "--out",
    staging,
    "--mcp-url",
    "http://fos-local-backend:8080/mcp",
  ]);
  const target = join(PATHS.hermesHome, "plugins/dashboard-profile-api");
  rmSync(target, { recursive: true, force: true });
  mkdirSync(dirname(target), { recursive: true });
  cpSync(staging, target, { recursive: true });
  rmSync(staging, { recursive: true, force: true });
  if (langfuseEnabled(PATHS.langfuse)) addLangfuseToBundle(target);
  const config = join(PATHS.hermesHome, "config.yaml");
  if (!existsSync(config)) writeFileSync(config, ROOT_CONFIG);
  writeFileSync(
    config,
    withRootModel(withPluginLoadTimeout(readFileSync(config, "utf-8"))),
  );
  return treeHash(target);
}

/**
 * Langfuse 를 켰으면 새로 만들 에이전트 profile 도 plugin 을 받게 설치 묶음의 설정 틀을 고친다.
 * 묶음의 만들기 처리기가 틀의 plugins.enabled 에 있는 plugin 을 profile-plugins/<이름>/ 에서 복사한다.
 * 묶음 내용이 바뀌므로 compose 가 Hermes 를 다시 만든다. 끄면 다음 up 이 고치지 않은 묶음을 다시 둔다.
 */
function addLangfuseToBundle(target: string): void {
  const template = join(target, "default-config.yaml.template");
  writeFileSync(
    template,
    withLangfuseInTemplate(readFileSync(template, "utf-8")),
  );
  cpSync(LANGFUSE_PLUGIN_SRC, join(target, "profile-plugins/langfuse"), {
    recursive: true,
    filter: (src) => !/\/(tests|__pycache__|\.[^/]*)$/.test(src),
  });
}

/**
 * 처음 만드는 Hermes root 설정이다. 운영처럼 공용 모델은 Codex(openai-codex)이고 root plugin 은 대시보드 plugin 이다.
 * 기본 모델은 Codex 로그인 뒤 관리자 모델 화면이나 `hermes model` 로 바꾼다.
 */
const ROOT_MODEL = `model:\n  provider: ${LOCAL_PROVIDERS[0].provider}\n  default: ${LOCAL_PROVIDERS[0].model}\n`;
const ROOT_CONFIG = `${ROOT_MODEL}fallback_providers: []\nplugins:\n  enabled:\n    - dashboard-profile-api\n`;

/**
 * root 설정에 model 절이 없으면 운영과 같은 Codex 기본값을 앞에 더한다. 이미 있으면 건드리지 않는다.
 * 새 에이전트 profile 은 이 절을 물려받지 않고 설정 틀의 기본 모델을 쓴다. root 자신의 실행이 이 절을 쓴다.
 */
export function withRootModel(text: string): string {
  return /^model:/m.test(text) ? text : ROOT_MODEL + text;
}

/**
 * 대시보드 plugin 의 적재 한도를 늘린다. 기본 10초는 첫 기동의 import 에 모자라 실측에서 적재가 끊겼고,
 * 그러면 토큰 인증이 등록되지 않아 Control Plane 의 모든 호출이 401 이다. Hermes 가 기동 때 설정을 다시 쓰므로 한 줄만 더한다.
 */
export function withPluginLoadTimeout(text: string): string {
  if (/^\s+load_timeout_seconds:/m.test(text)) return text;
  return text.replace(
    /^plugins:\n/m,
    "plugins:\n  load_timeout_seconds: 120\n",
  );
}

/** 품질 묶음 자리를 만든다. 운영 묶음에 로컬 시나리오 묶음을 더한다. Control Plane 은 기동 때만 읽는다. */
export function writeBundles(bundleDir: string = PATHS.bundles): string {
  const { files } = readQualityBundles();
  rmSync(bundleDir, { recursive: true, force: true });
  mkdirSync(bundleDir, { recursive: true });
  for (const [name, text] of files) writeFileSync(join(bundleDir, name), text);
  return treeHash(bundleDir);
}

/** Hermes 가 Codex 로그인을 두는 파일과 그 갱신을 줄 세우는 잠금 파일이다(Hermes 의 auth.json, auth.lock). */
const CODEX_AUTH_FILES = ["auth.json", "auth.lock"];

/** Hermes 집 안에서 Codex 로그인 파일이 가리킬 상대 링크다. */
export function codexAuthLink(name: string): string {
  return `codex-auth/${name}`;
}

function readLink(file: string): string | undefined {
  return lstatSync(file, { throwIfNoEntry: false })?.isSymbolicLink()
    ? readlinkSync(file)
    : undefined;
}

/**
 * 슬롯의 Hermes 집에 Codex 로그인 파일을 공용 폴더(CODEX_AUTH_ROOT)로 가리키는 링크를 둔다. 결과를 한 줄로 돌려준다.
 * 같은 OAuth 갱신 토큰을 복사해 나누면 한쪽이 갱신할 때 다른 쪽 토큰이 무효가 된다. 링크로 한 파일을 함께 쓰면
 * Hermes 가 링크를 따라 원래 파일 자리에 저장하고, 같은 auth.lock 의 flock 으로 컨테이너끼리 갱신이 줄을 선다(2026-12-15 실측).
 * 링크는 상대 경로 codex-auth/<이름> 이다. 기본 슬롯에서는 Hermes 집 안의 폴더라 어느 브랜치의 compose 로 떠도 풀리고,
 * 다른 슬롯에서는 compose.yml 이 공용 폴더만 Hermes 집의 codex-auth 자리에 붙인다. 옛 절대 경로 링크는 새 링크로 바꾼다.
 *
 * - 기본 슬롯은 처음 한 번 자기 auth.json 을 공용 폴더로 옮긴다(복사하지 않는다). `migrate` 가 거짓이면(Hermes 를 다시 만들지
 *   않는 up) 도는 Hermes 가 공용 폴더를 아직 붙이지 않았으므로 옮기지 않고 미룬다.
 * - 다른 슬롯은 공용 폴더에 로그인이 없으면 멈춘다. 그 슬롯에서 따로 로그인하지 않고 기본 슬롯이 옮기기를 기다린다.
 * - 이미 진짜 파일이 있고 공용 폴더에도 있으면 둘 중 어느 것도 건드리지 않고 알린다.
 */
export function linkSharedCodexAuth(
  hermesHome: string,
  slotIndex: number,
  shared: string,
  migrate: boolean,
): string {
  mkdirSync(hermesHome, { recursive: true });
  const homeAuth = lstatSync(join(hermesHome, "auth.json"), {
    throwIfNoEntry: false,
  });
  const sharedHasLogin = existsSync(join(shared, "auth.json"));
  const linked = CODEX_AUTH_FILES.every(
    (name) => readLink(join(hermesHome, name)) === codexAuthLink(name),
  );
  if (linked && sharedHasLogin) return "Codex 로그인은 공용 폴더의 것을 쓴다";
  if (slotIndex !== 0 && !sharedHasLogin && !homeAuth?.isFile())
    throw new StackError(
      `공용 Codex 로그인 폴더(${shared})에 로그인이 없다. 기본 슬롯을 한 번 up 해 기본 슬롯의 로그인을 그 폴더로 옮긴 뒤 다시 돌린다`,
    );
  if (homeAuth?.isFile() && sharedHasLogin)
    return `${join(hermesHome, "auth.json")} 이 이 슬롯만의 파일이고 공용 폴더에도 로그인이 있다. 공용 로그인을 쓰려면 이 슬롯의 파일을 지우고 다시 up 한다`;
  if (homeAuth?.isFile() && slotIndex !== 0)
    return `${join(hermesHome, "auth.json")} 이 이 슬롯만의 파일이라 그대로 쓴다`;
  if (homeAuth?.isFile() && !migrate)
    return "기본 슬롯의 Codex 로그인을 공용 폴더로 옮기는 일은 Hermes 를 다시 만드는 up 때 한다";
  mkdirSync(shared, { recursive: true, mode: 0o700 });
  for (const name of CODEX_AUTH_FILES) {
    const file = join(hermesHome, name);
    const stat = lstatSync(file, { throwIfNoEntry: false });
    if (stat?.isSymbolicLink()) {
      if (readLink(file) === codexAuthLink(name)) continue;
      rmSync(file);
    } else if (stat?.isFile()) {
      if (existsSync(join(shared, name))) rmSync(file);
      else renameSync(file, join(shared, name));
    }
    symlinkSync(codexAuthLink(name), file);
  }
  return homeAuth?.isFile()
    ? "기본 슬롯의 Codex 로그인을 공용 폴더로 옮기고 링크로 바꿨다"
    : "Codex 로그인 파일을 공용 폴더로 가리키는 링크를 두었다";
}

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
function clearGhostGatewaySocket(hermesHome: string): void {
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
const GHOST_SOCKET_IMAGE = "node:26.15.1-trixie-slim";

/** 이 슬롯의 Hermes 컨테이너가 돌고 있으면 참이다. */
function hermesRunning(): boolean {
  const result = spawnSync(
    "docker",
    ["inspect", "-f", "{{.State.Running}}", `${CONTAINER_PREFIX}hermes`],
    { encoding: "utf-8" },
  );
  return result.status === 0 && result.stdout.trim() === "true";
}

/** 이 슬롯 Hermes 컨테이너의 지금 상태(healthy, unhealthy, starting)다. 컨테이너가 없거나 검사가 없으면 빈 값이다. */
function hermesHealth(): string {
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
  const [saved = "", test] =
    result.status === 0 ? result.stdout.trim().split("\n") : [];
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
export function currentHealth(
  saved: string,
  probe: () => boolean,
  pause: () => void,
): string {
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
  health: string,
  services: string[],
): boolean {
  return (
    running &&
    health === "unhealthy" &&
    (services.length === 0 || services.includes("hermes"))
  );
}

/** 잠금을 잡은 프로세스가 아직 살아 있으면 참이다. */
function alive(pid: number): boolean {
  try {
    process.kill(pid, 0);
    return true;
  } catch {
    return false;
  }
}

/**
 * 그 pid 의 프로세스가 `since` 보다 1분 넘게 늦게 시작했으면 참이다. 잠금을 잡은 프로세스가 죽고 그 번호를 다른 프로세스가
 * 받은 것이다. 시작 시각을 읽지 못하면 거짓이라 잠금을 그대로 둔다. 1분은 시계 보정으로 산 소유자를 죽었다고 보지 않게 둔 여유다.
 */
function startedAfter(pid: number, since: number): boolean {
  const { stdout } = spawnSync("ps", ["-o", "lstart=", "-p", String(pid)], {
    encoding: "utf-8",
    env: { ...process.env, LC_ALL: "C" },
  });
  return Date.parse(stdout ?? "") > since + 60_000;
}

/**
 * 슬롯끼리 이미지와 jar 빌드를 한 번에 하나만 한다. 슬롯 둘이 함께 이미지를 만들자 맥 부하가 100 까지 올라
 * 다른 슬롯의 Hermes 가 생존 확인에 답하지 못하고 내려갔다(2026-12-15). 잠금은 폴더 만들기로 잡고 잡은 pid 를 적는다.
 * 잡은 프로세스가 죽었으면 남은 잠금을 지우고 다시 잡는다.
 */
/** 잠금 소유자 pid 다. 파일이 없거나 아직 비었거나 읽는 사이 지워졌으면 undefined 다. */
function lockOwner(owner: string): number | undefined {
  try {
    const pid = Number(readFileSync(owner, "utf-8").trim());
    return pid > 0 ? pid : undefined;
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return undefined;
    throw error;
  }
}

/**
 * 잠금이 버려졌는지다. 소유자가 죽었거나(그 pid 를 다른 프로세스가 받은 때도 같다), 폴더만 있고 소유자 파일이 30초 넘게 없으면(쓰기 전에 죽었다) 버려진 것이다.
 * 폴더가 없으면 버려진 것이 아니다.
 */
function lockStale(lock: string, owner: string): boolean {
  const since = statSync(lock, { throwIfNoEntry: false })?.mtimeMs;
  if (since === undefined) return false;
  const pid = lockOwner(owner);
  if (pid === undefined) return Date.now() - since > 30_000;
  return !alive(pid) || startedAfter(pid, since);
}

/**
 * 버려진 잠금을 지운다. 기다리는 프로세스 여럿이 함께 지우면 한쪽이 지우고 새로 잡은 잠금을 다른 쪽이 또 지운다.
 * 그래서 회수는 `<잠금>.reclaim` 폴더를 배타적으로 만든 쪽만 하고, 그 안에서 버려졌는지를 다시 본 뒤 지운다.
 * 회수 폴더가 30초 넘게 남아 있으면 회수하던 프로세스가 죽은 것이라 지운다. 회수를 맡았으면 true 다.
 */
function reclaimLock(lock: string, owner: string): boolean {
  const guard = `${lock}.reclaim`;
  try {
    mkdirSync(guard);
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code !== "EEXIST") throw error;
    const since = statSync(guard, { throwIfNoEntry: false })?.mtimeMs;
    if (since !== undefined && Date.now() - since > 30_000)
      rmSync(guard, { recursive: true, force: true });
    return false;
  }
  try {
    if (lockStale(lock, owner)) rmSync(lock, { recursive: true, force: true });
    return true;
  } finally {
    rmSync(guard, { recursive: true, force: true });
  }
}

export function withBuildLock<T>(
  name: string,
  work: () => T,
  lock: string = BUILD_LOCK,
): T {
  const release = acquireLock(name, lock);
  try {
    return work();
  } finally {
    release();
  }
}

/** 잠금을 쥔 쪽이 적어 둔 설명이다. 적지 않았거나 그사이 풀렸으면 빈 글이다. */
function lockHolder(lock: string): string {
  try {
    return readFileSync(join(lock, "holder"), "utf-8").trim();
  } catch {
    return "";
  }
}

/** 잠금을 한 번 잡아 본다. 버려진 잠금은 지우고 다시 잡는다. 다른 프로세스가 쥐고 있으면 거짓이다. */
function tryLock(lock: string, holder?: () => string): boolean {
  const owner = join(lock, "pid");
  // 처음 쓰는 맥에는 잠금의 상위 폴더가 없다. 상위만 만들고 잠금 폴더는 배타적으로 만든다
  mkdirSync(dirname(lock), { recursive: true });
  for (;;) {
    try {
      mkdirSync(lock);
      writeFileSync(owner, String(process.pid));
      if (holder) writeFileSync(join(lock, "holder"), holder());
      return true;
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "EEXIST") throw error;
      // 소유자가 확인과 읽기 사이에 잠금을 풀 수 있다. 잠금 폴더가 사라졌으면 바로 다시 잡는다
      if (!existsSync(lock)) continue;
      // 회수 폴더를 다른 프로세스가 잡고 있으면 그쪽이 회수하도록 기다린다
      if (lockStale(lock, owner) && reclaimLock(lock, owner)) continue;
      return false;
    }
  }
}

/** 빌드 잠금을 한 번만 잡아 보고, 푸는 함수를 돌려준다. 다른 프로세스가 쥐고 있으면 기다리지 않고 undefined 다. */
export function tryBuildLock(
  lock: string = BUILD_LOCK,
): (() => void) | undefined {
  return tryLock(lock)
    ? () => rmSync(lock, { recursive: true, force: true })
    : undefined;
}

/** 기다린다고 알리는 함수다. 거듭 불러도 처음 한 번과, 쥔 쪽이 바뀐 때만 알린다. */
function waitNotice(name: string, lock: string): () => void {
  let announced: string | undefined;
  return () => {
    const held = lockHolder(lock);
    if (announced !== undefined && (!held || held === announced)) return;
    log(
      `${name} 차례를 기다린다. ${held ? `쥐고 있는 쪽: ${held}` : `잠금: ${lock}`}`,
    );
    announced = held;
  };
}

const LOCK_POLL_MS = 2_000;

/** 잠금을 잡고, 푸는 함수를 돌려준다. */
function acquireLock(name: string, lock: string): () => void {
  const notice = waitNotice(name, lock);
  while (!tryLock(lock)) {
    notice();
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, LOCK_POLL_MS);
  }
  return () => rmSync(lock, { recursive: true, force: true });
}

/** 줄에서 내 번호표보다 앞에 살아 있는 프로세스가 없으면 참이다. 죽은 프로세스의 번호표는 지운다. */
function firstInLine(line: string, mine: string): boolean {
  for (const ticket of readdirSync(line).sort()) {
    if (ticket === mine) break;
    const [since, pid] = ticket.split("-").map(Number);
    if (alive(pid) && !startedAfter(pid, since)) return false;
    rmSync(join(line, ticket), { force: true });
  }
  return true;
}

/**
 * 온 순서대로 잠금을 잡고, 푸는 함수를 돌려준다. 풀자마자 다시 잡으려는 프로세스가 먼저 온 쪽을 앞지르지 못한다.
 * 줄은 `<잠금>.line` 폴더이고 번호표 하나가 `<온 시각>-<pid>` 파일이다. 오래 기다리는 동안 Ctrl+C 와 연결 정리가 되게 비동기로 쉰다.
 * `holder` 는 잡은 뒤 불러 적는 한 줄이고, 기다리는 쪽이 누가 쥐고 있는지로 보인다.
 */
export async function acquireLockInTurn(
  name: string,
  lock: string,
  holder: () => string,
): Promise<() => void> {
  const line = `${lock}.line`;
  mkdirSync(line, { recursive: true });
  const ticket = `${Date.now()}-${process.pid}`;
  writeFileSync(join(line, ticket), "");
  const notice = waitNotice(name, lock);
  try {
    while (!firstInLine(line, ticket) || !tryLock(lock, holder)) {
      notice();
      await new Promise((done) => setTimeout(done, LOCK_POLL_MS));
    }
  } finally {
    rmSync(join(line, ticket), { force: true });
  }
  return () => rmSync(lock, { recursive: true, force: true });
}

// ---------- 띄우기 ----------

/** compose 를 부를 값을 준비한다. 사용자 파일 검사, 비밀값, 원본, 묶음, 이미지 태그다. 없는 빌드 전용 이미지는 여기서 만든다. */
function prepare(
  services: string[] = [],
  reattach = true,
): Record<string, string> {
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
  const browserBase = `fos-local-browser:${contentHash(["browser-image"])}`;
  const values: Record<string, string> = {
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
    WEB_TAG: contentHash(["web", "contracts"]),
    BACKEND_SOURCE_TAG: contentHash([
      "backend",
      "contracts",
      "browser-image/service/synthetic-stores.json",
    ]),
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
  if (upTouchesBackend(services)) buildBackendJar(values.BACKEND_SOURCE_TAG);
  return values;
}

/**
 * compose.env 를 적는다. 이미지가 있는지 보기 전에 불러야 한다. 다른 `up` 의 정리가 먼저면 지운 뒤의 상태를 보고 다시 만들고,
 * 이쪽이 먼저면 정리가 이 파일을 읽고 그 이미지를 남긴다.
 */
function writeComposeEnv(values: Record<string, string>): void {
  withBuildLock(
    "이미지 태그 적기",
    () => writeFileSync(COMPOSE_ENV, envText(values)),
    IMAGE_LOCK,
  );
}

/** compose 의 env 파일 줄이다. JSON 값은 작은따옴표로 감싸 compose 가 그대로 읽게 한다. */
export function envText(values: Record<string, string>): string {
  return (
    Object.entries(values)
      .map(
        ([key, value]) =>
          `${key}=${value.startsWith("{") ? `'${value}'` : value}`,
      )
      .join("\n") + "\n"
  );
}

/**
 * 에이전트 profile 하나의 agent.log 에서 Control Plane MCP(fos-assistant) 연결의 마지막 상태를 읽는다.
 * 쉬게 두는 줄은 "parking" 을 쓰고, 다시 붙은 줄은 "revived", 붙은 줄은 "(<전송>): registered N tool(s)" 다.
 * 0개로 붙은 줄과 연결 실패 줄은 붙지 않은 것이다. 기록에 그 서버 줄이 없으면 unknown 이다.
 * 로그 문구는 hermes/tests/contract/test_mcp_park_log_contract.py 가 고정 Hermes 소스에서 지킨다.
 */
export function fosMcpState(log: string): "connected" | "down" | "unknown" {
  let state: "connected" | "down" | "unknown" = "unknown";
  for (const line of log.split("\n")) {
    if (!line.includes("'fos-assistant'")) continue;
    const registered = /\([^)]*\): registered (\d+) tool/.exec(line);
    if (registered) state = Number(registered[1]) > 0 ? "connected" : "down";
    else if (line.includes("revived")) state = "connected";
    else if (
      line.includes("parking") ||
      line.includes("→ parked") ||
      line.includes("Failed to connect to MCP server 'fos-assistant'")
    )
      state = "down";
  }
  return state;
}

/** up 끝에 Control Plane MCP 가 붙기를 기다리는 단계마다의 상한이다. Hermes 를 한 번 다시 띄우면 그때부터 다시 재므로 최대 약 10분이다. */
const MCP_READY_MS = 5 * 60_000;

/** 로그를 어디까지 봤는지다. 같은 경로에 새로 만든 파일을 알아보려고 길이와 함께 파일의 식별자를 둔다. */
export interface LogMark {
  length: number;
  id: string;
}

export function logMark(file: string): LogMark {
  const stat = statSync(file, { throwIfNoEntry: false });
  return stat === undefined
    ? { length: 0, id: "" }
    : { length: stat.size, id: `${stat.ino}:${stat.birthtimeMs}` };
}

/** 표시한 뒤 덧붙은 부분이다. Control Plane 이 profile 을 지우고 다시 만들어 파일이 바뀌었으면 처음부터 읽는다. */
function readSince(file: string, mark: LogMark): string {
  if (!existsSync(file)) return "";
  const now = logMark(file);
  const same = now.id === mark.id && now.length >= mark.length;
  return readFileSync(file)
    .subarray(same ? mark.length : 0)
    .toString("utf-8");
}

function restartHermes(): void {
  longRun("restart-hermes", "docker", composeArgs(["restart", "hermes"]));
  longRun(
    "wait-hermes",
    "docker",
    composeArgs(["up", "-d", "--wait", "--wait-timeout", "1200", "hermes"]),
  );
}

/**
 * up 이 Hermes 를 띄웠거나 Control Plane 을 다시 만들었으면 에이전트 profile 마다 Control Plane MCP 도구가 붙을 때까지 기다린다.
 * Hermes 는 Control Plane 보다 먼저 떠야 해서(Control Plane 이 Hermes healthy 를 기다린다) 처음 연결이 실패하면
 * "다시 연결을 요청할 때까지" 쉬고 스스로 붙지 않는다. 밖에서 다시 붙이라고 부를 길이 Hermes 에 없다.
 * 2026-12-15 에 슬롯 a 의 평가 profile 이 이렇게 쉬어 회귀가 8분을 기다렸고, 기본 슬롯은 사람이 Hermes 를 다시 띄워야 했다.
 * 그래서 쉬는 profile 이 보이면 Control Plane 이 뜬 지금 Hermes 를 한 번 다시 띄우고 다시 본다. 그래도 안 붙거나 상한을 넘으면 멈춘다.
 * Hermes 를 다시 띄우지 않은 up(Control Plane 만 다시 만듦)은 연결이 끊기지 않았으면 기록이 없을 수 있어 unknown 을 붙은 것으로 본다.
 */
export async function ensureMcpReady(
  offsets: Map<string, LogMark>,
  hermesStarted: boolean,
  deps: {
    restart: () => void;
    currentOffsets: () => Map<string, LogMark>;
    sleep?: (ms: number) => Promise<void>;
    now?: () => number;
    limitMs?: number;
  } = { restart: restartHermes, currentOffsets: agentLogOffsets },
): Promise<void> {
  if (offsets.size === 0) return;
  const now = deps.now ?? Date.now;
  const sleep =
    deps.sleep ?? ((ms: number) => new Promise<void>((r) => setTimeout(r, ms)));
  const limitMs = deps.limitMs ?? MCP_READY_MS;
  let since = new Map(offsets);
  let restarted = false;
  let deadline = now() + limitMs;
  const profileOf = (file: string) => file.split("/").at(-3) ?? file;
  for (;;) {
    const states = [...since].map(([file, mark]) => {
      const added = readSince(file, mark);
      return { file, state: fosMcpState(added) };
    });
    const down = states.filter((s) => s.state === "down").map((s) => s.file);
    const unknown = states
      .filter((s) => s.state === "unknown")
      .map((s) => s.file);
    const waitUnknown = hermesStarted || restarted;
    if (down.length === 0 && (unknown.length === 0 || !waitUnknown)) {
      log(
        `MCP 확인: 에이전트 profile ${states.length}개에 Control Plane 도구가 붙었다`,
      );
      return;
    }
    if (down.length > 0) {
      const names = down.map(profileOf).join(", ");
      if (restarted)
        throw new StackError(
          `Hermes 를 다시 띄워도 ${names} 의 Control Plane MCP 가 붙지 않았다. Control Plane 이 healthy 인지 status 로 보고, logs hermes 와 그 profile 의 logs/agent.log 를 본다`,
        );
      log(
        `${names} 의 Control Plane MCP 가 쉬는 상태다(Control Plane 이 뜨기 전에 연결을 시도했다). Hermes 를 한 번 다시 띄운다`,
      );
      since = deps.currentOffsets();
      deps.restart();
      restarted = true;
      deadline = now() + limitMs;
      continue;
    }
    if (now() > deadline)
      throw new StackError(
        `${unknown.map(profileOf).join(", ")} 의 Control Plane MCP 연결 기록이 ${limitMs / 60_000}분 안에 보이지 않았다. logs hermes 와 그 profile 의 logs/agent.log 를 본다`,
      );
    await sleep(5_000);
  }
}

/** 슬롯 하나가 대화를 돌릴 때 쓰는 메모리의 실측 상한이다(backend, Hermes, MySQL 합계 2.5GiB 에 여유를 둔다). */
export const SLOT_MEMORY_BYTES = 3 * 1024 ** 3;

/** 떠 있는 컨테이너다. `project` 는 슬롯의 compose 가 직접 띄운 컨테이너에만 있다. */
export type RunningContainer = {
  name: string;
  project?: string;
  bytes: number;
};

const LANGFUSE_PROJECT = "fos-local-langfuse";

/**
 * 컨테이너의 슬롯 프로젝트다. 브라우저와 실행 공간은 이미지에서 기본 슬롯의 프로젝트 라벨을 물려받아,
 * compose 가 띄운 컨테이너에만 붙는 번호 라벨이 있을 때만 슬롯으로 본다.
 */
function slotProject(project = "", number = ""): string | undefined {
  return number !== "" &&
    isLocalProject(project) &&
    project !== LANGFUSE_PROJECT
    ? project
    : undefined;
}

/** 떠 있는 컨테이너마다 ID, 이름, compose 프로젝트, compose 번호를 탭으로 나눈 줄이다. */
function dockerPs(): string {
  return sh("docker", [
    "ps",
    "--format",
    '{{.ID}}\t{{.Names}}\t{{.Label "com.docker.compose.project"}}\t{{.Label "com.docker.compose.container-number"}}',
  ]);
}

function tabRows(text: string): string[][] {
  return text
    .split("\n")
    .filter(Boolean)
    .map((line) => line.split("\t"));
}

function runningProjects(): Set<string> {
  return new Set(
    tabRows(dockerPs())
      .map(([, , project, number]) => slotProject(project, number))
      .filter((project) => project !== undefined),
  );
}

const MEMORY_UNITS = ["B", "KiB", "MiB", "GiB", "TiB"];

/** `docker stats` 의 "415.6MiB / 1.25GiB" 에서 쓰는 양이다. 막 끝난 컨테이너는 "--" 로 나와 0 으로 센다. */
function usedBytes(usage: string): number {
  const used = usage.split(" / ")[0];
  if (used === "--") return 0;
  const match = /^([\d.]+)([KMGT]iB|B)$/.exec(used);
  if (!match)
    throw new StackError(`컨테이너가 쓰는 메모리를 읽지 못했다: ${usage}`);
  return Number(match[1]) * 1024 ** MEMORY_UNITS.indexOf(match[2]);
}

/** `dockerPs` 의 줄에 `docker stats` 의 ID 와 메모리 줄을 붙인다. 그사이 끝나 stats 에 없는 컨테이너는 0 으로 센다. */
export function runningContainers(
  ps: string,
  stats: string,
): RunningContainer[] {
  const used = new Map(
    tabRows(stats).map(([id, usage]) => [id, usedBytes(usage)] as const),
  );
  return tabRows(ps).map(([id, name, project, number]) => ({
    name,
    project: slotProject(project, number),
    bytes: used.get(id) ?? 0,
  }));
}

/**
 * 새 슬롯을 띄울 메모리가 모자라면 까닭과 켜져 있는 목록을 돌려준다. 이미 켜진 슬롯이면 보지 않는다.
 * 켜진 슬롯은 막 떠서 아직 적게 쓰더라도 한 벌 몫으로 센다. 그 밖의 컨테이너는 지금 쓰는 만큼 센다.
 * 7.7GiB VM 에서 세 슬롯을 띄우자 Hermes 가 메모리 부족으로 멈추고 기본 슬롯이 깨졌다(실측).
 */
export function slotMemoryProblem(
  project: string,
  memory: MemoryLimit,
  containers: RunningContainer[],
  lastRequest: (project: string) => string = () => "모름",
): string | undefined {
  const slots = new Map<string, number>();
  const others: RunningContainer[] = [];
  for (const it of containers)
    if (it.project)
      slots.set(it.project, (slots.get(it.project) ?? 0) + it.bytes);
    else others.push(it);
  if (slots.has(project)) return undefined;
  const reserved = [...slots.values()].map((it) =>
    Math.max(it, SLOT_MEMORY_BYTES),
  );
  const taken = [...reserved, ...others.map((it) => it.bytes)];
  const left = memory.bytes - taken.reduce((sum, it) => sum + it, 0);
  if (left >= SLOT_MEMORY_BYTES) return undefined;
  const gib = (bytes: number) => `${(bytes / 1024 ** 3).toFixed(1)}GiB`;
  const list = (items: [string, number][]) =>
    items
      .sort(([, a], [, b]) => b - a)
      .map(([name, bytes]) => `${name}(${gib(bytes)})`)
      .join(", ") || "없음";
  const slotName = (it: string) =>
    it === "fos-local" ? "default" : it.slice("fos-local-".length);
  return (
    `슬롯 한 벌에 ${gib(SLOT_MEMORY_BYTES)} 가 필요한데 ${memory.source} ${gib(memory.bytes)} 가운데 ${gib(Math.max(0, left))} 만 남아 띄우지 않는다. ` +
    `켜진 슬롯은 적어도 ${gib(SLOT_MEMORY_BYTES)} 씩 쓴다고 센다.\n` +
    `켜져 있는 슬롯: ${list([...slots].map(([it, bytes]) => [slotName(it), bytes]))}\n` +
    [...slots.keys()]
      .map(
        (it) =>
          `  ${slotName(it)}: 비서가 마지막으로 요청을 받은 때 ${lastRequest(it)}\n`,
      )
      .join("") +
    `그 밖의 컨테이너: ${list(others.map((it) => [it.name, it.bytes]))}\n` +
    "쓰지 않는 슬롯을 내리거나(--slot <이름> down) Docker 메모리를 늘린다. 그래도 띄우려면 FOS_LOCAL_IGNORE_MEMORY=1 을 준다"
  );
}

/** 로컬 스택 슬롯의 compose 프로젝트 이름인지다. */
function isLocalProject(name: string): boolean {
  return name === "fos-local" || name.startsWith("fos-local-");
}

function projectRunning(project: string): boolean {
  return runningProjects().has(project);
}

/** 슬롯을 띄운 쪽의 표시다. 슬롯 데이터 자리의 run/owner.json 에 둔다. */
export type SlotOwner = { worktree: string; branch: string; since: string };

const OWNER_FILE = join(PATHS.run, "owner.json");

/** 표시를 읽는다. 없거나 모양이 다르면 undefined 다. */
export function readSlotOwner(file: string): SlotOwner | undefined {
  try {
    const value = JSON.parse(readFileSync(file, "utf-8")) as Partial<SlotOwner>;
    return typeof value.worktree === "string" &&
      typeof value.branch === "string" &&
      typeof value.since === "string"
      ? (value as SlotOwner)
      : undefined;
  } catch (error) {
    if (
      (error as NodeJS.ErrnoException).code === "ENOENT" ||
      error instanceof SyntaxError
    )
      return undefined;
    throw error;
  }
}

/**
 * 다른 워크트리가 쓰는 슬롯이면 멈추는 까닭을 돌려준다. 컨테이너가 돌고, 적힌 워크트리가 지금과 다르고, 그 폴더가 남아 있을 때만이다.
 * 지운 워크트리의 표시와 내려간 슬롯은 누구나 다시 쓴다.
 */
export function slotOwnerProblem(
  owner: SlotOwner | undefined,
  current: {
    worktree: string;
    running: boolean;
    slot: string;
    /** 이어받는 명령이다. `--take-over` 를 받지 않는 명령이 준다. */
    takeOver?: string;
  },
): string | undefined {
  if (!owner || !current.running || !existsSync(owner.worktree))
    return undefined;
  if (realpathSync(owner.worktree) === realpathSync(current.worktree))
    return undefined;
  const since = new Date(owner.since).toLocaleString("sv-SE", {
    timeZone: "Asia/Seoul",
  });
  return (
    `슬롯 ${current.slot} 은 다른 워크트리가 쓰고 있다. 워크트리: ${owner.worktree}, 브랜치: ${owner.branch}, 띄운 시각: ${since} KST. ` +
    "덮어쓰지 않으려면 전용 슬롯을 쓴다(node infra/local/local-stack.ts --slot <이름> up). " +
    `그 작업이 끝난 것을 확인했으면 ${current.takeOver ?? "--take-over 를 주어"} 이어받는다`
  );
}

/** 이 슬롯을 지금 워크트리의 것으로 적는다. 다른 워크트리가 쓰는 중이면 `takeOver` 가 아닌 한 멈춘다. */
function claimSlot(takeOver: boolean): void {
  const previous = readSlotOwner(OWNER_FILE);
  const problem = slotOwnerProblem(previous, {
    worktree: ROOT,
    running: projectRunning(SLOT.project),
    slot: SLOT.name,
  });
  if (problem && !takeOver) throw new StackError(problem);
  const owner: SlotOwner = {
    worktree: ROOT,
    branch: sh("git", ["rev-parse", "--abbrev-ref", "HEAD"]),
    // 같은 워크트리가 다시 up 하면 처음 띄운 시각을 남긴다
    since:
      previous?.worktree === ROOT ? previous.since : new Date().toISOString(),
  };
  mkdirSync(PATHS.run, { recursive: true });
  writeFileSync(OWNER_FILE, `${JSON.stringify(owner)}\n`);
}

/**
 * 소유 검사를 통과한 뒤에만 `work` 를 돌린다. 슬롯 상태를 바꾸는 일은 모두 `work` 에 둔다.
 * 아직 뜨지 않은 슬롯은 검사와 `work` 를 시작 잠금 안에서 돈다. 다른 워크트리가 첫 빌드를 하는 동안에는 컨테이너가 없어,
 * 잠금 밖에서 검사하면 통과해 버리고 그쪽의 표시를 덮어쓴다.
 */
export function startClaimed(steps: {
  running: boolean;
  locked: (run: () => void) => void;
  claim: () => void;
  work: () => void;
}): void {
  const run = () => {
    steps.claim();
    steps.work();
  };
  if (steps.running) run();
  else steps.locked(run);
}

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

/**
 * 비서가 사람이나 평가의 요청을 마지막으로 받은 시각이다. 예약 작업과 살펴보기처럼 스스로 시작한 실행은 세지 않는다.
 * 화면만 열어 본 것은 기록이 없어 세지 못한다.
 */
export const LAST_REQUEST_SQL =
  "SELECT TIMESTAMPDIFF(SECOND, MAX(COALESCE(request_received_at, started_at)), UTC_TIMESTAMP()) FROM agent_execution WHERE unattended = 0 AND COALESCE(from_unattended_work, 0) = 0;";

/** {@link LAST_REQUEST_SQL} 의 답을 시각과 지난 시간으로 바꾼다. */
export function lastRequestText(answer: string, now: Date): string {
  const text = answer.trim();
  if (text === "NULL") return "없음(대화한 적이 없다)";
  if (!/^-?\d+$/.test(text)) return "모름";
  const seconds = Math.max(0, Number(text));
  const at = new Date(now.getTime() - seconds * 1000)
    .toLocaleString("sv-SE", { timeZone: "Asia/Seoul" })
    .slice(0, 16);
  const minutes = Math.floor(seconds / 60);
  const ago =
    minutes < 60
      ? `${minutes}분`
      : minutes < 48 * 60
        ? `${Math.floor(minutes / 60)}시간`
        : `${Math.floor(minutes / 60 / 24)}일`;
  return `${at} KST(${ago} 전)`;
}

/** 메모리가 모자랄 때만 켜진 슬롯마다 묻는다. DB 가 내려갔거나 늦으면 모른다고 적고 안내는 그대로 낸다. */
function slotLastRequest(project: string): string {
  try {
    return lastRequestText(
      slotQuery(`${project}-mysql`, LAST_REQUEST_SQL, 10_000),
      new Date(),
    );
  } catch {
    return "모름";
  }
}

function checkSlotMemory(): void {
  if (process.env.FOS_LOCAL_IGNORE_MEMORY === "1") return;
  const stats = sh("docker", [
    "stats",
    "--no-stream",
    "--format",
    "{{.ID}}\t{{.MemUsage}}",
  ]);
  const problem = slotMemoryProblem(
    SLOT.project,
    currentSlotMemory(),
    runningContainers(dockerPs(), stats),
    slotLastRequest,
  );
  if (problem) throw new StackError(problem);
}

/**
 * 아직 뜨지 않은 슬롯은 메모리 확인부터 띄우기까지 슬롯끼리 한 번에 하나만 한다.
 * 두 worker 가 함께 띄우면 둘 다 상대가 쓸 메모리를 보지 못하고 확인을 통과한다.
 */
function lockedStart(run: () => void): void {
  withBuildLock(
    "slot-start",
    () => {
      checkSlotMemory();
      run();
    },
    SLOT_START_LOCK,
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
  // web 은 backend 에 기대므로 --no-deps 가 아니면 compose 가 backend 도 다시 만든다
  const withBackend =
    services.length === 0 ||
    services.includes("backend") ||
    (services.includes("web") && !noDeps);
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
async function up(args: string[], beforePrepare?: () => void): Promise<void> {
  const { services, noDeps, takeOver, noReattach } = parseUpArgs(args);
  const yaml = pyYamlProblem();
  if (yaml) throw new StackError(yaml);
  const backendName = `${CONTAINER_PREFIX}backend`;
  const backendBefore = containerStartedAt(backendName);
  let hermesStartedBefore = "";
  let logOffsets = new Map<string, number>();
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

/** 앞서 실행 공간 없이 켰던 로컬 profile 을 슬롯에서 한 번만 보정한다. */
async function restoreExistingSandboxDefaults(): Promise<void> {
  const marker = join(PATHS.run, "sandbox-defaults-restored");
  if (existsSync(marker)) return;
  const release = acquireLock("로컬 셸 기본 도구 복구", `${marker}.lock`);
  try {
    if (existsSync(marker)) return;
    const dir = join(PATHS.hermesHome, "profiles");
    const profiles = new Set(
      existsSync(dir)
        ? readdirSync(dir, { withFileTypes: true })
            .filter(
              (entry) =>
                entry.isDirectory() &&
                existsSync(join(dir, entry.name, MANAGED_MARKER)),
            )
            .map((entry) => entry.name)
        : [],
    );
    const { restored, blockedBySkills } = await restoreSandboxDefaults(
      adminToken(),
      profiles,
    );
    writeFileSync(marker, `${restored}\n`);
    log(
      `기존 로컬 에이전트의 셸 기본 도구를 복구했다 (복구 ${restored}개, 비밀값 요청 스킬로 보류 ${blockedBySkills}개)`,
    );
  } finally {
    release();
  }
}

/** 빈 DB 에 채우는 그룹 모델 단계표다. 로컬 기본 모델 하나를 추론 강도만 달리해 세 칸에 둔다. */
export const LOCAL_MODEL_TIERS = {
  tiers: [
    ...(["INSTANT", "MEDIUM", "HIGH"] as const).map((tier, index) => ({
      tier,
      provider: LOCAL_PROVIDERS[0].provider,
      model: LOCAL_PROVIDERS[0].model,
      reasoningEffort: ["low", "medium", "high"][index],
    })),
    { tier: "EXTRA_HIGH" },
    { tier: "PRO" },
  ],
  defaultTier: "MEDIUM",
};

/** 감시 프로세스를 띄우는 안쪽 명령 이름이다. 사람이 부르지 않는다. */
const ROUTE_WATCH = "route-watch";

/** 모델 전환이 보는 자리다. 로그인 파일은 공용 폴더의 것이고, 이 슬롯만의 파일을 쓰는 슬롯은 그 파일이다. */
function routePaths(): RoutePaths {
  const own = join(PATHS.hermesHome, "auth.json");
  const ownFile = lstatSync(own, { throwIfNoEntry: false })?.isFile();
  return {
    auth: ownFile ? own : join(CODEX_AUTH_ROOT, "auth.json"),
    hermesHome: PATHS.hermesHome,
    sourceHome: dataPaths(resolveSlot("default").dataRoot).hermesHome,
    run: PATHS.run,
    rest: REST_FILE,
  };
}

/** Hermes 컨테이너 안에서 대시보드 plugin 의 토큰 경로를 부르는 Python 이다. 본문은 표준 입력, 서비스 토큰은 컨테이너의 환경에서 읽는다. */
const JUDGE_REQUEST = `
import json, os, sys, urllib.error, urllib.request
call = json.load(sys.stdin)
request = urllib.request.Request(
    "http://localhost:" + os.environ["HERMES_DASHBOARD_PORT"] + "/api/model-provider-credentials",
    data=json.dumps(call["body"]).encode(), method=call["method"],
    headers={"Content-Type": "application/json",
             "Authorization": "Bearer " + os.environ["HERMES_DASHBOARD_PROFILE_API_SECRET"]})
try:
    answer = json.load(urllib.request.urlopen(request, timeout=30))
except urllib.error.HTTPError as error:
    sys.exit("HTTP %d" % error.code)
if answer.get("refused"):
    sys.exit(str(answer.get("reason")))
`;

/**
 * Hermes 설정 파일들을 컨테이너 안에서 바꾸는 Python 이다. 파일의 권한은 그대로 둔다.
 * 맥에서 이름을 바꿔 쓰면 컨테이너가 그 파일을 길게는 1초 동안 보지 못한다(2026-12-20 실측). 그 틈에 도는 실행과
 * 대시보드는 설정이 없는 것으로 본다. 컨테이너 안에서 바꾸면 그 틈이 사실상 없다.
 */
export const CONFIG_WRITE = `
import json, os, sys
call = json.load(sys.stdin)
changed = []
for name, change in call["files"].items():
    path = os.path.join(call["root"], name)
    draft = path + ".route"
    with open(os.open(draft, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "wb") as file:
        file.write(change["to"].encode())
    os.chmod(draft, os.stat(path).st_mode & 0o777)
    with open(path, "rb") as file:
        same = file.read() == change["from"].encode()
    if same:
        os.replace(draft, path)
    else:
        os.remove(draft)
        changed.append(name)
if changed:
    sys.exit("맞추는 사이 바뀐 설정이 있어 다음 주기에 다시 한다: " + ", ".join(changed))
`;

/** Hermes 컨테이너 안에서 파일 주인의 계정으로 Python 을 돌린다. 입력은 표준 입력으로만 넘기고, 실패하면 오류의 마지막 줄만 알린다. */
function hermesPython(what: string, script: string, input: unknown): void {
  const user = userSpec(currentDockerHost().hermes);
  const result = spawnSync(
    "docker",
    [
      "exec",
      "-i",
      "-u",
      user,
      `${CONTAINER_PREFIX}hermes`,
      "/opt/hermes/.venv/bin/python",
      "-c",
      script,
    ],
    { input: JSON.stringify(input), encoding: "utf-8" },
  );
  if (result.status !== 0)
    throw new StackError(
      `${what} (${(result.stderr ?? "").trim().split("\n").at(-1)})`,
    );
}

/** 모델 전환이 슬롯의 Hermes 에 쓰는 길이다. */
export const ROUTE_WRITERS = {
  judge: (method: "PUT" | "DELETE", body: Record<string, string>) =>
    hermesPython("판정 profile 의 구독 토큰을 맞추지 못했다", JUDGE_REQUEST, {
      method,
      body,
    }),
  writeConfigs: (files: Record<string, ConfigChange>) =>
    hermesPython("Hermes 기본 모델을 바꾸지 못했다", CONFIG_WRITE, {
      root: "/opt/data",
      files,
    }),
};

const ROUTE_OPTIONS: RouteOptions = {
  defaults: LOCAL_MODEL_TIERS,
  ...ROUTE_WRITERS,
};

/**
 * 모델 전환을 한 번 맞춘다. 멈추는 중인 감시와 up 이 함께 돌면 늦게 쓴 쪽이 원래 모델의 기록을 지운다(2026-12-20 실측).
 * 그래서 슬롯마다 한 번에 하나만 한다.
 */
async function syncModelRoute(
  paths: RoutePaths,
  write: (message: string) => void,
  share = false,
): Promise<void> {
  const release = acquireLock(
    "모델 provider 맞추기",
    join(paths.run, "provider-route.lock"),
  );
  try {
    await syncRoute(paths, write, { ...ROUTE_OPTIONS, share });
  } finally {
    release();
  }
}

/** 한도 기록을 보는 감시를 이 명령과 따로 도는 프로세스로 띄운다. 먼저 돌던 감시는 표식이 바뀐 것을 보고 끝난다. */
function startRouteWatch(): void {
  const out = openSync(join(PATHS.logs, "provider-route.log"), "a");
  spawn(
    process.execPath,
    [fileURLToPath(import.meta.url), "--slot", SLOT.name, ROUTE_WATCH],
    // 워크트리를 지워도 도는 프로세스가 그 폴더를 붙잡지 않게 한다
    { cwd: "/", detached: true, stdio: ["ignore", out, out] },
  ).unref();
  closeSync(out);
}

/** 한 번 맞춘다. 실패하면 까닭만 알린다. 돌면 안 되는 상태는 modelRouteProblem 이 잡는다. */
async function trySyncModelRoute(): Promise<void> {
  try {
    await syncModelRoute(routePaths(), log);
  } catch (error) {
    if (!(error instanceof Error)) throw error;
    log(
      `모델 단계표를 맞추지 못했다: ${error.message}. 모델 provider: ${describeRoute(readStates(routePaths()))}`,
    );
  }
}

/**
 * 그룹 모델 단계표가 비었으면 로컬 기본값으로 채우고, 한도에 걸린 provider 를 바꾼 뒤 감시를 띄운다.
 * 단계표가 비면 Control Plane 이 profile 의 실제 기본 모델만 적어 보내고, 그것도 없으면 실행을 거절한다.
 * 실패해도 띄우기는 끝난 것으로 두고 까닭만 알린다. 쓸 수 있는 계정이 아직 없으면 로그인하거나 한도가 풀린 뒤 감시가 채운다.
 */
async function prepareModelRoute(): Promise<void> {
  const paths = routePaths();
  stopWatch(paths);
  await syncPastStaleList(paths, log, trySyncModelRoute);
  startRouteWatch();
}

/**
 * 감시가 멈춰 있으면(맥을 다시 켠 뒤 등) 한 번 맞추고 다시 띄운다. 회귀 실행기도 돌기 전에 부른다.
 * 쉬게 한 provider 가 있으면 감시의 다음 주기를 기다리지 않고 지금 맞추고, 그 설정을 모르는 옛 감시는 바꿔 띄운다.
 * Claude 범주를 켜지 못한 까닭이 남았을 때도 바꿔 띄워, 고친 뒤의 `up hermes` 가 옛 까닭으로 실패하지 않게 한다.
 */
export async function ensureModelRoute(): Promise<void> {
  const check = routeCheck(routePaths());
  if (check === "restart") await prepareModelRoute();
  else if (check === "sync") await trySyncModelRoute();
}

/** 모델이 맞지 않아 돌면 안 되는 까닭이다. `up` 과 회귀 실행기가 보고 멈춘다. */
export function modelRouteProblem(): string | undefined {
  return routeBlocker(routePaths());
}

/** 설정 파일은 모든 슬롯이 함께 쓴다. 읽기부터 이름 바꾸기까지 잠가, 겹친 `rest` 가 먼저 저장한 것을 지우지 않게 한다. */
export function setRestedLocked(
  file: string,
  names: string[],
  on: boolean,
): ReturnType<typeof setRested> {
  return withBuildLock(
    "쉬게 함 저장",
    () => setRested(file, names, on),
    `${file}.lock`,
  );
}

/** 공용 provider 를 모든 슬롯에서 쉬게 하거나 다시 쓰고, 떠 있는 슬롯마다 언제 바뀌는지 알린다. */
function restProviders(names: string[], on: boolean): void {
  let rested: ReturnType<typeof setRested>;
  try {
    rested = setRestedLocked(REST_FILE, names, on);
  } catch (error) {
    throw new StackError((error as Error).message);
  }
  const labels = LOCAL_PROVIDERS.filter(
    (it) => rested[it.provider] !== undefined,
  ).map((it) => it.label);
  log(`쉬는 provider: ${labels.join(", ") || "없음"}`);
  const running = runningProjects();
  const slots = knownSlots()
    .filter((slot) => running.has(slot.project))
    .map((slot) => ({
      name: slot.name,
      paths: { ...routePaths(), run: dataPaths(slot.dataRoot).run },
    }));
  for (const line of restSlotReport(slots)) log(line);
  const problem = restProblem(routePaths());
  if (problem) log(problem);
}

/**
 * 새로 만든 평가 사용자에게 구독 토큰을 바로 넣는다. 감시를 기다리면 첫 평가가 토큰 없이 Claude 로 가서 실패한다.
 * 평가를 Claude 로 고정했으면 공용 계정이 남아 있어도 넣는다. 공용 기본 모델은 바꾸지 않는다.
 * 둘 다 아니면 아무것도 하지 않아, 새 profile 이 곧바로 도는지 보는 시나리오를 늦추지 않는다.
 */
export async function shareWithEvaluationUser(
  pinnedProvider?: string,
): Promise<void> {
  const pinned = pinnedProvider === SUBSCRIPTION.provider;
  if (pinned || usesSubscription(readStates(routePaths())))
    await syncModelRoute(routePaths(), log, pinned);
}

/** 고정한 모델의 provider 를 지금 쓸 수 없으면 그 까닭을 돌려준다. 이 스택이 모르는 provider 는 판단하지 않는다. */
export function pinnedModelProblem(
  provider: string | undefined,
): string | undefined {
  const states = readStates(routePaths());
  const state = provider === undefined ? undefined : states.get(provider);
  return state && state.kind !== "ready" ? describeRoute(states) : undefined;
}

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

function down(): void {
  stopWatch(routePaths());
  tearDownSlot(["down"]);
  rmSync(OWNER_FILE, { force: true });
  rmSync(sessionStateFile(PATHS.run), { force: true });
  log(
    `슬롯 ${SLOT.name} 을 내렸다. 로컬 데이터(${DATA_ROOT})와 MySQL 볼륨은 남겼다`,
  );
}

/** 기본 슬롯이 아닌 슬롯을 내리고 MySQL 볼륨, 데이터 자리, 번호를 지운다. 기본 슬롯은 지우지 않는다. */
function removeSlot(): void {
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

/** 브라우저 컨테이너는 Control Plane 이 만들어 compose 가 모른다. 이 스택의 망에 붙은 것만 고른다 */
function removeBrowsers(): void {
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
function removeSandboxes(): void {
  removeSandboxContainers();
  if (tryRun("docker", ["network", "inspect", SANDBOX_NETWORK]))
    sh("docker", ["network", "rm", SANDBOX_NETWORK]);
}

/** 이 슬롯의 실행 공간 컨테이너만 지운다. */
function removeSandboxContainers(): void {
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

/** Control Plane DB 와 그것이 만든 profile, profile 키를 비운다. 소유 검사 뒤에만 부른다. */
function emptyDb(): void {
  stopWatch(routePaths());
  longRun(
    "reset-stop",
    "docker",
    composeArgs(["stop", "web", "backend", "hermes"]),
  );
  removeBrowsers();
  longRun(
    "reset-mysql",
    "docker",
    composeArgs(["up", "-d", "--wait", "mysql"]),
  );
  // 비밀번호는 컨테이너 안의 환경 변수로만 넘긴다. 사용자 권한은 DB 단위라 지웠다 만들어도 남는다
  sh("docker", [
    "exec",
    `${CONTAINER_PREFIX}mysql`,
    "sh",
    "-c",
    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -e "DROP DATABASE IF EXISTS assistant; CREATE DATABASE assistant CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"',
  ]);
  const removed = removeManagedProfiles(join(PATHS.hermesHome, "profiles"));
  rmSync(PATHS.profileKeys, { recursive: true, force: true });
  mkdirSync(PATHS.profileKeys, { recursive: true });
  log(
    `DB 를 비우고 Control Plane 이 만든 profile ${removed.length}개(${removed.join(", ") || "없음"})와 profile 키를 지웠다. Codex 로그인은 남겼다`,
  );
}

/**
 * Control Plane DB 와 Control Plane 이 만든 Hermes profile, profile 키만 비우고 다시 띄운다.
 * Hermes root 의 Codex 로그인(auth.json)과 root 설정, 사용자 브라우저 저장 로그인은 남긴다.
 * profile 을 남기면 빈 DB 의 첫 관리자 만들기가 "profile already exists" 로 실패한다.
 */
async function resetDb(args: string[]): Promise<void> {
  if (args.some((arg) => arg !== "--take-over" && arg !== "--no-reattach"))
    throw new StackError("사용법: reset-db [--take-over] [--no-reattach]");
  if (!existsSync(COMPOSE_ENV))
    throw new StackError("스택을 한 번도 띄우지 않았다. up 을 먼저 돌린다");
  const yaml = pyYamlProblem();
  if (yaml) throw new StackError(yaml);
  // DB 를 비우기 전에 본다. 끝의 up 에서 멈추면 이미 다른 워크트리의 데이터를 지운 뒤다.
  // 메모리도 여기서 확인한다. MySQL 이 먼저 떠서 끝의 up 은 이미 켜진 슬롯으로 본다
  startClaimed({
    running: projectRunning(SLOT.project),
    locked: lockedStart,
    claim: () => claimSlot(args.includes("--take-over")),
    work: emptyDb,
  });
  await up(args.filter((arg) => arg === "--no-reattach"));
}

/** 그 컨테이너의 상태다. 없으면 undefined 다. 환경 변수에 비밀값이 있어 출력하지 않는다. */
function inspectContainer(name: string): Inspected | undefined {
  const result = spawnSync(
    "docker",
    ["container", "inspect", "-f", "{{json .}}", name],
    { encoding: "utf-8", maxBuffer: 64 * 1024 * 1024 },
  );
  return result.status === 0
    ? (JSON.parse(result.stdout) as Inspected)
    : undefined;
}

/** 슬롯의 MySQL 컨테이너 안에서 SQL 을 돌린다. 비밀번호는 컨테이너 안의 환경 변수로만 넘긴다. */
function slotQuery(container: string, sql: string, timeout?: number): string {
  const result = spawnSync(
    "docker",
    [
      "exec",
      "-i",
      container,
      "sh",
      "-c",
      'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 --batch --skip-column-names assistant',
    ],
    { encoding: "utf-8", input: sql, timeout },
  );
  if (result.status !== 0)
    throw new StackError(
      `로컬 DB 에 물어보지 못했다\n${(result.stderr ?? "").trim()}`,
    );
  return result.stdout;
}

/** 사용자 한 명만 처음 상태로 되돌린다. 이 슬롯의 DB 인지, 다른 워크트리가 쓰는 슬롯이 아닌지 먼저 본다. */
async function resetSlotUser(args: string[]): Promise<void> {
  const parsed = parseResetArgs(args);
  const mysql = `${CONTAINER_PREFIX}mysql`;
  const problem =
    targetProblem(
      SLOT,
      process.env.DOCKER_HOST ||
        sh("docker", [
          "context",
          "inspect",
          "--format",
          "{{.Endpoints.docker.Host}}",
        ]),
      inspectContainer(mysql),
      inspectContainer(`${CONTAINER_PREFIX}backend`),
    ) ??
    slotOwnerProblem(readSlotOwner(OWNER_FILE), {
      worktree: ROOT,
      running: true,
      slot: SLOT.name,
      takeOver: "up --take-over 를 먼저 돌려",
    });
  if (problem) throw new StackError(problem);
  await resetUser(parsed, (sql) => slotQuery(mysql, sql), log);
}

/** 관리 표식(dashboard-profile-api 의 MANAGED_MARKER)이 있는 profile 만 지운다. 사람이 만든 profile 은 남긴다. */
export function removeManagedProfiles(profilesDir: string): string[] {
  if (!existsSync(profilesDir)) return [];
  const removed: string[] = [];
  for (const name of readdirSync(profilesDir)) {
    const dir = join(profilesDir, name);
    if (!existsSync(join(dir, MANAGED_MARKER))) continue;
    rmSync(dir, { recursive: true, force: true });
    removed.push(name);
  }
  return removed;
}

async function status(): Promise<number> {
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

function logs(target: string | undefined, follow: boolean): void {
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

/** 공용 모델 계정을 Hermes root 에 연결한다. 기기 코드를 사람이 브라우저에서 넣는다. 로그인은 모든 슬롯이 함께 쓴다. */
function loginProvider(name: string | undefined): void {
  const target = LOCAL_PROVIDERS.find((it) => it.login && it.login === name);
  if (!target)
    throw new StackError(
      `login 뒤에는 ${LOCAL_PROVIDERS.flatMap((it) => it.login ?? []).join(", ")} 가운데 하나를 준다`,
    );
  const user = userSpec(currentDockerHost().hermes);
  const result = spawnSync(
    "docker",
    [
      "exec",
      "-it",
      "-u",
      user,
      "-e",
      "HERMES_HOME=/opt/data",
      `${CONTAINER_PREFIX}hermes`,
      "hermes",
      "auth",
      "add",
      target.provider,
    ],
    { stdio: "inherit" },
  );
  if (result.status !== 0)
    throw new StackError(`${target.label} 연결이 끝나지 않았다`);
}

// ---------- Langfuse ----------

/** Langfuse 의 비밀값 파일과 Hermes 에 줄 env 파일, plugin 원본을 준비한다. 있던 비밀값은 그대로 쓴다. */
function prepareLangfuse(): void {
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
function startLangfuse(hermesImage: string): void {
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
function syncLangfuseProfiles(): void {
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
    const before = readFileSync(config, "utf-8");
    const after = withLangfuseEnabled(before, on);
    if (after !== before) writeFileSync(config, after);
    const plugin = join(dir, "plugins/langfuse");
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

/** `__pycache__` 를 뺀 그 폴더 아래 파일의 상대 경로다. 링크도 넣어 링크가 있으면 다르다고 보게 한다. */
function pluginEntries(dir: string): string[] {
  return readdirSync(dir, { recursive: true, withFileTypes: true })
    .filter(
      (e) =>
        (e.isFile() || e.isSymbolicLink()) &&
        !e.parentPath.includes("__pycache__"),
    )
    .map((e) => join(e.parentPath, e.name).slice(dir.length + 1))
    .sort();
}

function samePluginTree(source: string, target: string): boolean {
  if (!existsSync(target) || lstatSync(target).isSymbolicLink()) return false;
  const names = pluginEntries(source);
  const installed = pluginEntries(target);
  if (names.join("\n") !== installed.join("\n")) return false;
  return names.every((name) => {
    const file = join(target, name);
    return (
      !lstatSync(file).isSymbolicLink() &&
      readFileSync(file).equals(readFileSync(join(source, name)))
    );
  });
}

/**
 * 이미 있는 에이전트 profile 의 fos-ctx plugin 을 지금 설치 묶음의 것과 맞추고, 덮어쓴 profile 이름을 돌려준다.
 * profile 을 만들 때만 묶음의 plugin 을 복사하므로, 앞 브랜치가 만든 profile 을 다시 쓰면 옛 파일이 남는다.
 * 그러면 대시보드 plugin 의 정책 hook 확인이 파일 불일치(`plugin_files`)로 거짓이 되어 플러그인 도구가 막힌다.
 * Hermes 는 plugin 을 뜰 때 읽으므로, 덮어쓴 뒤 Hermes 를 다시 띄워야 반영된다.
 */
export function syncPolicyPluginProfiles(
  bundleDir: string,
  profilesDir: string,
): string[] {
  const source = join(bundleDir, "profile-plugins/fos-ctx");
  if (!existsSync(source) || !existsSync(profilesDir)) return [];
  const changed: string[] = [];
  for (const name of readdirSync(profilesDir).sort()) {
    const dir = join(profilesDir, name);
    const target = join(dir, "plugins/fos-ctx");
    if (!existsSync(join(dir, MANAGED_MARKER)) || !existsSync(target)) continue;
    if (samePluginTree(source, target)) continue;
    rmSync(target, { recursive: true, force: true });
    cpSync(source, target, {
      recursive: true,
      filter: (src) => !src.includes("__pycache__"),
    });
    // 묶음의 만들기 처리기와 같은 권한이다
    for (const entry of readdirSync(target, {
      recursive: true,
      withFileTypes: true,
    }))
      chmodSync(
        join(entry.parentPath, entry.name),
        entry.isDirectory() ? 0o755 : 0o644,
      );
    chmodSync(target, 0o755);
    changed.push(name);
  }
  return changed;
}

function containerStartedAt(name: string): string {
  const result = spawnSync(
    "docker",
    ["inspect", "-f", "{{.State.StartedAt}}", name],
    { encoding: "utf-8" },
  );
  return result.status === 0 ? result.stdout.trim() : "";
}

/** 에이전트 profile 마다 agent.log 의 지금 길이다. 다시 띄운 뒤 덧붙은 부분만 읽는다. */
function agentLogOffsets(): Map<string, LogMark> {
  const offsets = new Map<string, LogMark>();
  const profilesDir = join(PATHS.hermesHome, "profiles");
  if (!existsSync(profilesDir)) return offsets;
  for (const name of readdirSync(profilesDir)) {
    if (!existsSync(join(profilesDir, name, "plugins/fos-ctx"))) continue;
    const file = join(profilesDir, name, "logs/agent.log");
    offsets.set(file, logMark(file));
  }
  return offsets;
}

/** `langfuse up|down|status` 다. 켜짐은 표식 파일로 남아 다음 up 에도 이어진다. */
async function langfuse(args: string[]): Promise<number> {
  // Langfuse compose 는 기본 슬롯의 망과 이름, 포트에 붙는다. 다른 슬롯에서 켜면 기본 슬롯의 Langfuse 와 겹친다
  if (SLOT.index !== 0)
    throw new StackError(
      "Langfuse 는 기본 슬롯만 쓴다. --slot default 로 langfuse 를 부른다",
    );
  const takeOver = args.includes("--take-over");
  const [action] = args.filter((arg) => arg !== "--take-over");
  const upArgs = takeOver ? ["--take-over"] : [];
  // 켜짐 표식은 슬롯의 다음 up 이 읽는다. 멈춘 명령이 바꿔 두지 않게 up 의 소유 검사 뒤에 바꾼다
  switch (action) {
    case "up":
      await up(upArgs, () => {
        mkdirSync(LANGFUSE.home, { recursive: true });
        writeFileSync(LANGFUSE.enabled, "");
      });
      return 0;
    case "down":
      await up(upArgs, () => rmSync(LANGFUSE.enabled, { force: true }));
      if (existsSync(LANGFUSE.composeEnv))
        longRun("langfuse-down", "docker", langfuseComposeArgs(["down"]));
      log(`Langfuse 를 껐다. 기록(${LANGFUSE.home})은 남겼다`);
      return 0;
    case "status": {
      console.log(
        `Langfuse: ${langfuseEnabled(PATHS.langfuse) ? "켜짐" : "꺼짐"}`,
      );
      const rows = sh("docker", [
        "stats",
        "--no-stream",
        "--format",
        "{{.Name}}\t{{.MemUsage}}",
      ])
        .split("\n")
        .filter((row) => row.startsWith(`${CONTAINER_PREFIX}langfuse-`));
      console.log(rows.join("\n") || "띄운 Langfuse 컨테이너가 없다");
      return 0;
    }
    default:
      throw new StackError(
        "langfuse up, langfuse down, langfuse status 가운데 하나다",
      );
  }
}

const USAGE = `사용법: node infra/local/local-stack.ts [--slot <이름>] <up [서비스...] [--no-deps] [--take-over] [--no-reattach]|down|open [경로] [--file-only]|reset-db [--take-over] [--no-reattach]|reset-user <admin|evaluation|메일 주소> [--keep-connections]|wait-connections [연결 id...] [--minutes <분>]|status|logs <서비스> [--follow]|login codex/grok|rest <codex|grok>...|resume <codex|grok>...|compose <인자...>|remove|langfuse up|down [--take-over]|langfuse status>
슬롯: ${SLOT.name} (없으면 기본 슬롯. 연결된 워크트리에서는 꼭 적고, 기본 슬롯은 default 다. FOS_LOCAL_SLOT 으로도 준다. langfuse 는 기본 슬롯만 쓴다)
서비스: ${SERVICES.join(", ")}
사용자 파일: ${USER_ENV_FILE} (FOS_LOCAL_ENV 로 바꾼다)
데이터 자리: ${DATA_ROOT} (FOS_LOCAL_STACK_HOME 으로 바꾼다)`;

/** 첫 관리자의 로그인 쿠키를 만들어 이 슬롯의 화면을 연다. 쿠키와 비밀값은 출력하지 않는다. */
async function openWeb(args: string[]): Promise<void> {
  const fileOnly = args.includes("--file-only");
  const [input, ...extra] = args.filter((arg) => arg !== "--file-only");
  if (extra.length > 0 || input?.startsWith("--"))
    throw new StackError("사용법: open [경로] [--file-only]");
  let target: string;
  try {
    target = sessionTarget(input, WEB_PORT);
  } catch (error) {
    throw new StackError((error as Error).message);
  }
  const secretFile = join(PATHS.secrets, "auth-secret");
  const email = readUserEnv().get("ASSISTANT_FIRST_ADMIN_EMAIL")!;
  if (!existsSync(secretFile))
    throw new StackError("로컬 스택 비밀값이 없다. up 을 먼저 돌린다");
  const file = await writeSessionState({
    runDir: PATHS.run,
    secret: readFileSync(secretFile, "utf-8").trim(),
    slot: SLOT,
    email,
  });
  if (fileOnly) {
    log(`로그인 상태 파일을 만들었다: ${file} (down 이 지운다)`);
    return;
  }
  log(`${target} 을 연다. 브라우저 창을 닫으면 끝난다`);
  await openSession(file, target);
}

async function main(argv: string[]): Promise<number> {
  const [command, ...rest] = withoutSlotArgument(argv);
  switch (command) {
    case "up":
      await up(rest);
      return 0;
    case "open":
      await openWeb(rest);
      return 0;
    case "down":
      down();
      return 0;
    case "reset-db":
      await resetDb(rest);
      return 0;
    case "reset-user":
      await resetSlotUser(rest);
      return 0;
    case "wait-connections":
      return (await waitConnections(parseWaitArgs(rest), console.log)) ? 0 : 1;
    case "status":
      return status();
    case "logs":
      logs(rest[0], rest.includes("--follow"));
      return 0;
    case "rest":
      restProviders(rest, true);
      return 0;
    case "resume":
      restProviders(rest, false);
      return 0;
    case "login":
      loginProvider(rest[0]);
      return 0;
    case ROUTE_WATCH:
      await watchRoute(routePaths(), log, (paths, write) =>
        syncModelRoute(paths, write),
      );
      return 0;
    case "remove":
      removeSlot();
      return 0;
    case "langfuse":
      return langfuse(rest);
    case "compose":
      return (
        spawnSync("docker", composeArgs(rest), { stdio: "inherit" }).status ?? 1
      );
    default:
      console.log(USAGE);
      return command === undefined || command === "help" ? 0 : 2;
  }
}

export function runLocalStack(): void {
  main(process.argv.slice(2)).then(
    (code) => process.exit(code),
    (error: unknown) => {
      console.error(
        error instanceof StackError ||
          error instanceof DockerHostError ||
          error instanceof LocalApiError
          ? error.message
          : error,
      );
      process.exit(2);
    },
  );
}

if (import.meta.main) runLocalStack();
