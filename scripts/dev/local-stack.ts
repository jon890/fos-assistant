#!/usr/bin/env node
// 로컬 실제 검증 스택을 한 명령으로 띄우고 내린다. 실제 Control Plane, 실제 Hermes(실제 모델 호출), 실제 Chromium, web 이다.
// 띄우는 법과 필요한 칸은 scripts/dev/local-stack/README.md 가 갖는다. 운영 값은 쓰지 않는다.
//
//   node scripts/dev/local-stack.ts up            # 없으면 만들고 띄운다. 이미 뜬 것은 설정이 같으면 그대로 둔다
//   node scripts/dev/local-stack.ts down          # 컨테이너만 내린다. 로컬 데이터와 볼륨은 남는다
//   node scripts/dev/local-stack.ts status
//   node scripts/dev/local-stack.ts logs <mysql|proxy|hermes|backend|web> [--follow]
//   node scripts/dev/local-stack.ts login codex   # Hermes 에 Codex(ChatGPT) 계정을 기기 코드로 연결한다
//
// 비밀값은 출력하지 않는다. 사용자 파일은 칸이 있는지만 보고, 만든 비밀값은 데이터 자리의 mode 600 파일에 둔다.
import { execFileSync, spawnSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import {
  chmodSync,
  copyFileSync,
  cpSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

import {
  BACKEND_ADDRESS,
  BACKEND_PORT,
  BROWSER,
  BUN_IMAGE,
  CONTAINERS,
  DATA_ROOT,
  INNER,
  JAVA_IMAGE,
  MYSQL_IMAGE,
  NETWORK,
  NODE_IMAGE,
  PREFIX,
  STACK_LABEL,
  SUBNET,
  USER_ENV_FILE,
  WEB_PORT,
  dataPaths,
  missingFields,
  missingMessage,
  parseEnvFile,
  type Target,
} from "./local-stack/config.ts";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const PATHS = dataPaths(DATA_ROOT);
/** 브라우저 컨테이너에 Control Plane 이 붙이는 라벨이다(DockerProxyBrowserRuntime). `down` 이 이 라벨과 망으로 찾는다. */
const BROWSER_LABEL = "fos-browser";

class StackError extends Error {}

function log(message: string): void {
  console.error(`[local-stack] ${message}`);
}

/** 명령을 돌리고 표준 출력을 돌려준다. 실패하면 명령 이름과 끝 몇 줄만 알린다(인자에 비밀값을 넣지 않는다). */
function sh(
  command: string,
  args: string[],
  options: { cwd?: string; quiet?: boolean; input?: string } = {},
): string {
  const result = spawnSync(command, args, {
    cwd: options.cwd ?? ROOT,
    encoding: "utf-8",
    input: options.input,
    maxBuffer: 64 * 1024 * 1024,
  });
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
): void {
  mkdirSync(PATHS.logs, { recursive: true });
  const logFile = join(PATHS.logs, `${name}.log`);
  log(`${name} 진행 중. 기록: ${logFile}`);
  const result = spawnSync(
    "sh",
    ["-c", `exec "$0" "$@" > "${logFile}" 2>&1`, command, ...args],
    { cwd, stdio: "inherit" },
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

// ---------- 사용자 파일과 만든 비밀값 ----------

function readUserEnv(): Map<string, string> {
  const values = existsSync(USER_ENV_FILE)
    ? parseEnvFile(readFileSync(USER_ENV_FILE, "utf-8"))
    : null;
  const missing = missingFields(values);
  if (missing.length > 0)
    throw new StackError(missingMessage(USER_ENV_FILE, missing));
  return values!;
}

/** 로컬에서만 쓰는 비밀값을 처음 한 번 만든다. 다시 띄워도 같은 값을 써야 로그인과 암호화한 데이터가 남는다. */
function localSecrets(): Record<string, string> {
  const names = [
    "jwt-secret",
    "auth-secret",
    "dashboard-token",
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
  const kek = join(PATHS.secrets, "kek.keys");
  if (!existsSync(kek))
    writeSecretFile(kek, `local-kek-1:${randomBytes(32).toString("base64")}\n`);
  return values;
}

/** 컨테이너에 넘길 env 파일을 mode 600 으로 쓴다. 명령 인자에 비밀값이 보이지 않게 한다. */
function envFile(name: string, env: Record<string, string | number>): string {
  const file = join(PATHS.run, `${name}.env`);
  writeSecretFile(
    file,
    Object.entries(env)
      .map(([key, value]) => `${key}=${value}`)
      .join("\n") + "\n",
  );
  return file;
}

// ---------- 원본과 이미지 ----------

/** Hermes 연동 기준 버전이다. hermes/tests/hermes_contract.py 가 원본이다. */
function hermesPins(): {
  repo: string;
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
    repo: pick("HERMES_REPOSITORY"),
    commit: pick("HERMES_COMMIT"),
    providerRepo: pick("PROVIDER_PLUGIN_REPOSITORY"),
    providerCommit: pick("PROVIDER_PLUGIN_COMMIT"),
  };
}

/** 고정 commit 의 원본을 데이터 자리에 받는다. 이미 그 commit 이면 그대로 둔다. */
function checkout(name: string, repo: string, commit: string): string {
  const dir = join(PATHS.src, name);
  if (existsSync(join(dir, ".git"))) {
    const head = sh("git", ["-C", dir, "rev-parse", "HEAD"]);
    if (head === commit) return dir;
  } else {
    mkdirSync(dir, { recursive: true });
    sh("git", ["init", "-q", dir]);
  }
  log(`${name} 원본을 ${commit.slice(0, 12)} 로 받는다`);
  sh("git", ["-C", dir, "fetch", "-q", "--depth", "1", repo, commit]);
  sh("git", ["-C", dir, "checkout", "-q", "--detach", "FETCH_HEAD"]);
  return dir;
}

function imageExists(image: string): boolean {
  return tryRun("docker", ["image", "inspect", image]);
}

/**
 * 저장소 폴더의 지금 내용을 나타내는 짧은 값이다. 커밋한 tree 와 커밋하지 않은 변경을 함께 본다.
 * 이미지 태그로 써서 내용이 바뀌었을 때만 다시 빌드한다.
 */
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

function headCommit(): string {
  return sh("git", ["rev-parse", "HEAD"]);
}

function buildImages(): {
  hermes: string;
  browser: string;
  web: string;
  connectors: string;
} {
  const pins = hermesPins();
  const hermesSrc = checkout("hermes", pins.repo, pins.commit);
  checkout("providers", pins.providerRepo, pins.providerCommit);

  const base = `${PREFIX}-hermes-base:${pins.commit.slice(0, 12)}`;
  if (!imageExists(base))
    longRun("build-hermes-base", "docker", ["build", "-t", base, hermesSrc]);
  const dockerfile = join(ROOT, "scripts/dev/local-stack/hermes.Dockerfile");
  const hermes = `${PREFIX}-hermes:${pins.commit.slice(0, 12)}-${createHash("sha256").update(readFileSync(dockerfile)).digest("hex").slice(0, 8)}`;
  if (!imageExists(hermes))
    longRun("build-hermes", "docker", [
      "build",
      "-t",
      hermes,
      "-f",
      dockerfile,
      "--build-arg",
      `HERMES_BASE=${base}`,
      "--build-arg",
      `BUN_IMAGE=${BUN_IMAGE}`,
      join(ROOT, "scripts/dev/local-stack"),
    ]);

  const browser = `${PREFIX}-browser:${contentHash(["browser-image"])}`;
  if (!imageExists(browser))
    longRun("build-browser", "docker", [
      "build",
      "-t",
      browser,
      "--build-arg",
      `BROWSER_UID=${BROWSER.uid}`,
      "--build-arg",
      `BROWSER_GID=${BROWSER.gid}`,
      "--build-arg",
      `BROWSER_PROFILE_DIR=${BROWSER.profileDir}`,
      "--build-arg",
      `BROWSER_CDP_PORT=${INNER.cdp}`,
      "--build-arg",
      `BROWSER_BACKEND_ADDRESS=${BACKEND_ADDRESS}`,
      "--build-arg",
      `SOURCE_COMMIT=${headCommit()}`,
      join(ROOT, "browser-image"),
    ]);

  const web = `${PREFIX}-web:${contentHash(["web", "contracts"])}`;
  if (!imageExists(web))
    longRun("build-web", "docker", [
      "build",
      "-t",
      web,
      "--build-context",
      `repo=${ROOT}`,
      "--build-arg",
      `SOURCE_COMMIT=${headCommit()}`,
      join(ROOT, "web"),
    ]);

  const connectors = `${PREFIX}-connectors:${contentHash(["connectors"])}`;
  if (!imageExists(connectors))
    longRun("build-connectors", "docker", [
      "build",
      "-t",
      connectors,
      "-f",
      "connectors/Dockerfile",
      "--build-arg",
      `SOURCE_COMMIT=${headCommit()}`,
      ".",
    ]);
  return { hermes, browser, web, connectors };
}

/** Control Plane 실행 묶음(bootJar)을 만들어 데이터 자리로 복사한다. Gradle 이 바뀐 것만 다시 만든다. */
function buildBackendJar(): void {
  longRun(
    "build-backend",
    "./gradlew",
    ["--quiet", ":app:bootJar"],
    join(ROOT, "backend"),
  );
  const libs = join(ROOT, "backend/app/build/libs");
  const jar = readdirSync(libs).find(
    (name) => name.endsWith(".jar") && !name.endsWith("-plain.jar"),
  );
  if (!jar) throw new StackError("backend/app/build/libs 에 실행 jar 가 없다");
  mkdirSync(dirname(PATHS.backendJar), { recursive: true });
  copyFileSync(join(libs, jar), PATHS.backendJar);
}

/** 플러그인 묶음 이미지에서 설치본을 꺼내 데이터 자리에 둔다. Hermes 컨테이너가 읽기 전용으로 붙인다. */
function installConnectors(image: string): Record<string, { root: string }> {
  const marker = join(PATHS.connectors, ".image");
  if (!existsSync(marker) || readFileSync(marker, "utf-8") !== image) {
    const staging = mkdtempSync(join(tmpdir(), "fos-local-connectors-"));
    const id = sh("docker", ["create", image, "/none"]);
    try {
      sh("docker", ["cp", `${id}:/bundle/.`, staging]);
    } finally {
      tryRun("docker", ["rm", "-f", id]);
    }
    rmSync(PATHS.connectors, { recursive: true, force: true });
    cpSync(join(staging, "hermes/connectors"), PATHS.connectors, {
      recursive: true,
    });
    rmSync(staging, { recursive: true, force: true });
    writeFileSync(marker, image);
  }
  // operator_env 가 없는 플러그인만 목록에 넣는다. 운영자 값이 필요한 플러그인은 로컬에서 쓰지 않는다.
  const roots: Record<string, { root: string }> = {};
  for (const name of readdirSync(PATHS.connectors)) {
    const declaration = join(PATHS.connectors, name, "assistant.json");
    if (!existsSync(declaration)) continue;
    const parsed = JSON.parse(readFileSync(declaration, "utf-8")) as {
      operator_env?: unknown[];
    };
    if ((parsed.operator_env ?? []).length > 0) continue;
    roots[name] = { root: `/data/connectors/${name}` };
  }
  return roots;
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
    `http://${CONTAINERS.backend}:${INNER.backend}/mcp`,
  ]);
  const target = join(PATHS.hermesHome, "plugins/dashboard-profile-api");
  rmSync(target, { recursive: true, force: true });
  mkdirSync(dirname(target), { recursive: true });
  cpSync(staging, target, { recursive: true });
  rmSync(staging, { recursive: true, force: true });
  const config = join(PATHS.hermesHome, "config.yaml");
  if (!existsSync(config))
    writeFileSync(
      config,
      "plugins:\n  enabled:\n    - dashboard-profile-api\n",
    );
  writeFileSync(config, withPluginLoadTimeout(readFileSync(config, "utf-8")));
  return treeHash(target);
}

/** 폴더 안 파일의 이름과 내용으로 만든 짧은 값이다. 바뀌면 그 폴더를 읽는 컨테이너를 다시 띄운다. */
function treeHash(dir: string): string {
  const hash = createHash("sha256");
  for (const entry of readdirSync(dir, { recursive: true, withFileTypes: true })
    .filter((e) => e.isFile())
    .map((e) => join(e.parentPath, e.name))
    .sort()) {
    hash.update(entry);
    hash.update(readFileSync(entry));
  }
  return hash.digest("hex").slice(0, 16);
}

/**
 * 대시보드 plugin 의 적재 한도를 늘린다. 기본 10초는 첫 기동의 바인딩 이관과 import 에 모자라
 * 실측에서 적재가 끊겼고, 그러면 토큰 인증이 등록되지 않아 Control Plane 의 모든 호출이 401 이다.
 * Hermes 가 기동 때 설정을 다시 쓰므로 `plugins:` 바로 아래 한 줄만 더한다.
 */
export function withPluginLoadTimeout(text: string): string {
  if (/^\s+load_timeout_seconds:/m.test(text)) return text;
  return text.replace(
    /^plugins:\n/m,
    "plugins:\n  load_timeout_seconds: 120\n",
  );
}

/** 품질 묶음 자리를 만든다. 운영 묶음에 로컬 시나리오 묶음을 더한다. 바뀌었으면 참이다(Control Plane 은 기동 때만 읽는다). */
export function writeBundles(bundleDir: string = PATHS.bundles): boolean {
  const files = new Map<string, string>();
  const production = join(
    ROOT,
    "backend/core/src/main/resources/quality/bundles",
  );
  for (const name of readdirSync(production).filter((n) => n.endsWith(".json")))
    files.set(name, readFileSync(join(production, name), "utf-8"));
  const scenarios = join(ROOT, "scripts/dev/scenarios");
  for (const name of readdirSync(scenarios).filter((n) =>
    n.endsWith(".json"),
  )) {
    const parsed = JSON.parse(readFileSync(join(scenarios, name), "utf-8")) as {
      bundle?: { id: string };
    };
    if (parsed.bundle)
      files.set(
        `${parsed.bundle.id}.json`,
        JSON.stringify(parsed.bundle, null, 2) + "\n",
      );
  }
  const before = existsSync(bundleDir)
    ? readdirSync(bundleDir)
        .sort()
        .map((n) => n + readFileSync(join(bundleDir, n), "utf-8"))
        .join("\0")
    : "";
  const after = [...files.keys()]
    .sort()
    .map((n) => n + files.get(n))
    .join("\0");
  if (before === after) return false;
  rmSync(bundleDir, { recursive: true, force: true });
  mkdirSync(bundleDir, { recursive: true });
  for (const [name, text] of files) writeFileSync(join(bundleDir, name), text);
  return true;
}

// ---------- 컨테이너 ----------

type Spec = { name: string; image: string; args: string[]; command?: string[] };

function inspect(
  name: string,
): { running: boolean; config: string | null } | null {
  const result = spawnSync(
    "docker",
    [
      "inspect",
      "-f",
      `{{.State.Running}} {{index .Config.Labels "fos-local.config"}}`,
      name,
    ],
    { encoding: "utf-8" },
  );
  if (result.status !== 0) return null;
  const [running, config] = result.stdout.trim().split(" ");
  return { running: running === "true", config: config || null };
}

/**
 * 컨테이너를 띄운다. 같은 설정으로 이미 돌면 그대로 둔다.
 * 설정 값에는 env 파일의 내용도 들어간다. 비밀값이 바뀌어도 다시 만든다.
 */
function ensureContainer(spec: Spec, envFiles: string[] = []): void {
  const hash = createHash("sha256").update(JSON.stringify(spec));
  for (const file of envFiles) hash.update(readFileSync(file));
  const config = hash.digest("hex").slice(0, 16);
  const current = inspect(spec.name);
  if (current?.running && current.config === config) return;
  if (current) sh("docker", ["rm", "-f", spec.name]);
  log(`${spec.name} 를 띄운다`);
  sh("docker", [
    "run",
    "-d",
    "--name",
    spec.name,
    "--restart",
    "unless-stopped",
    "--label",
    `${STACK_LABEL}=1`,
    "--label",
    `fos-local.config=${config}`,
    ...envFiles.flatMap((file) => ["--env-file", file]),
    ...spec.args,
    spec.image,
    ...(spec.command ?? []),
  ]);
}

function ensureNetwork(): void {
  if (tryRun("docker", ["network", "inspect", NETWORK])) return;
  sh("docker", [
    "network",
    "create",
    "--subnet",
    SUBNET,
    "--label",
    `${STACK_LABEL}=1`,
    NETWORK,
  ]);
}

function ensureVolume(name: string): string {
  if (!tryRun("docker", ["volume", "inspect", name]))
    sh("docker", ["volume", "create", "--label", `${STACK_LABEL}=1`, name]);
  return name;
}

async function waitFor(
  what: string,
  check: () => Promise<boolean> | boolean,
  timeoutMs: number,
): Promise<void> {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      if (await check()) return;
    } catch {
      // 아직 뜨지 않았다
    }
    await new Promise((done) => setTimeout(done, 2_000));
  }
  throw new StackError(
    `${what} 가 ${Math.round(timeoutMs / 1000)}초 안에 뜨지 않았다. logs 명령으로 기록을 본다`,
  );
}

async function httpOk(url: string): Promise<boolean> {
  const response = await fetch(url, { signal: AbortSignal.timeout(5_000) });
  return response.status < 500;
}

/** 망 안의 주소는 맥에서 닿지 않는다. Docker 중계 컨테이너의 node 로 대신 부른다. */
function insideNetwork(url: string): boolean {
  return tryRun("docker", [
    "exec",
    CONTAINERS.proxy,
    "node",
    "-e",
    `fetch(${JSON.stringify(url)}, { signal: AbortSignal.timeout(5000) }).then(() => process.exit(0), () => process.exit(1))`,
  ]);
}

function mount(host: string, inner: string, mode = "rw"): string[] {
  mkdirSync(host, { recursive: true });
  return ["-v", `${host}:${inner}:${mode}`];
}

async function up(): Promise<void> {
  const user = readUserEnv();
  const secrets = localSecrets();
  for (const dir of Object.values(PATHS))
    if (!dir.endsWith(".jar")) mkdirSync(dir, { recursive: true });

  const images = buildImages();
  const backendSource = contentHash([
    "backend",
    "contracts",
    "browser-image/service/synthetic-stores.json",
  ]);
  buildBackendJar();
  const connectorRoots = installConnectors(images.connectors);
  const bundleHash = installHermesBundle();
  writeBundles();
  for (const image of [MYSQL_IMAGE, JAVA_IMAGE, NODE_IMAGE])
    if (!imageExists(image))
      longRun(`pull-${image.split(":")[0]}`, "docker", ["pull", image]);
  ensureNetwork();
  const uid = process.getuid?.() ?? 501;
  const gid = process.getgid?.() ?? 20;

  // MySQL. 데이터는 이름 있는 볼륨에 남는다.
  const mysqlEnv = envFile("mysql", {
    MYSQL_DATABASE: "assistant",
    MYSQL_USER: "assistant",
    MYSQL_PASSWORD: secrets["mysql-password"],
    MYSQL_ROOT_PASSWORD: secrets["mysql-root-password"],
  });
  ensureContainer(
    {
      name: CONTAINERS.mysql,
      image: MYSQL_IMAGE,
      args: [
        "--network",
        NETWORK,
        "-v",
        `${ensureVolume(`${PREFIX}-mysql`)}:/var/lib/mysql`,
      ],
      command: [
        "--character-set-server=utf8mb4",
        "--collation-server=utf8mb4_unicode_ci",
      ],
    },
    [mysqlEnv],
  );

  // 브라우저 전용 Docker 중계. 로컬 브라우저 이미지로만 컨테이너를 만든다.
  ensureContainer({
    name: CONTAINERS.proxy,
    image: NODE_IMAGE,
    args: [
      "--network",
      NETWORK,
      "-v",
      "/var/run/docker.sock:/var/run/docker.sock",
      "-v",
      `${join(ROOT, "scripts/dev/local-stack/docker-proxy.ts")}:/proxy/docker-proxy.ts:ro`,
      "-e",
      `PROXY_PORT=${INNER.proxy}`,
      "-e",
      `PROXY_IMAGE_PREFIX=${PREFIX}-browser:`,
    ],
    command: ["node", "/proxy/docker-proxy.ts"],
  });

  // Hermes. 상류 이미지의 s6 가 대시보드를 감독하고, 주 프로그램으로 gateway 를 띄운다.
  const hermesEnv = envFile("hermes", {
    HERMES_UID: uid,
    HERMES_GID: gid,
    HERMES_DASHBOARD: "1",
    HERMES_DASHBOARD_HOST: "0.0.0.0",
    HERMES_DASHBOARD_PORT: INNER.dashboard,
    HERMES_DASHBOARD_PROFILE_API_SECRET: secrets["dashboard-token"],
    API_SERVER_ENABLED: "true",
    API_SERVER_HOST: "0.0.0.0",
    API_SERVER_PORT: INNER.listener,
    API_SERVER_KEY: secrets["listener-key"],
    GATEWAY_MULTIPLEX_PROFILES: "true",
    // 상류의 기본 plugin 을 profile 마다 내려받지 않는다. 실측에서 profile 하나 만들기가 2분 넘게 걸려
    // Control Plane 의 대시보드 호출 한도(30초)를 넘겼다. 우리 profile 은 틀이 정한 plugin 만 쓴다
    HERMES_DISABLE_LAZY_INSTALLS: "1",
    FOS_CTX_POLICY_URL: `http://${CONTAINERS.backend}:${INNER.backend}/internal/hermes/connector-policy`,
    FOS_CTX_SUBAGENT_URL: `http://${CONTAINERS.backend}:${INNER.backend}/internal/hermes/session-bindings/subagent`,
    FOS_ATTACHMENT_INSPECT_URL: `http://${CONTAINERS.backend}:${INNER.backend}/internal/hermes/attachment-inspect`,
    FOS_ASSISTANT_SKILL_AGENT_ROOT: "/data/skills",
    FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT: "/data/providers",
    FOS_ASSISTANT_CONNECTOR_ROOTS: JSON.stringify(connectorRoots),
    FOS_ASSISTANT_CONNECTOR_AGENT_ROOT: "/data/connectors",
    FOS_ASSISTANT_CONNECTOR_COMMAND: "/usr/local/bin/bun",
    ...(user.get("CLAUDE_CODE_OAUTH_TOKEN")
      ? { CLAUDE_CODE_OAUTH_TOKEN: user.get("CLAUDE_CODE_OAUTH_TOKEN")! }
      : {}),
  });
  ensureContainer(
    {
      name: CONTAINERS.hermes,
      image: images.hermes,
      args: [
        "--network",
        NETWORK,
        ...mount(PATHS.hermesHome, "/opt/data"),
        ...mount(PATHS.attachments, "/data/attachments"),
        ...mount(PATHS.artifacts, "/data/artifacts"),
        ...mount(PATHS.skills, "/data/skills", "ro"),
        ...mount(PATHS.connectors, "/data/connectors", "ro"),
        ...mount(join(PATHS.src, "providers"), "/data/providers", "ro"),
        // 대시보드 plugin 묶음은 기동 때만 읽힌다. 바뀌면 컨테이너를 다시 띄운다
        "--label",
        `fos-local.bundle=${bundleHash}`,
      ],
      command: ["gateway", "run"],
    },
    [hermesEnv],
  );

  // Control Plane 은 기동할 때 첫 관리자의 profile 을 대시보드로 만든다. 대시보드가 먼저 답해야 한다.
  // 첫 기동은 Hermes 가 기본 plugin 을 받느라 몇 분 걸린다
  await waitFor(
    "Hermes 대시보드",
    () => insideNetwork(`http://${CONTAINERS.hermes}:${INNER.dashboard}/`),
    900_000,
  );
  // 공유 listener 는 대시보드보다 늦게 연다. 실측에서 gateway 시작 뒤 2분쯤 걸렸다. 열리기 전의 실행은 연결 거절로 실패한다
  await waitFor(
    "Hermes 공유 listener",
    () => insideNetwork(`http://${CONTAINERS.hermes}:${INNER.listener}/health`),
    600_000,
  );

  // Control Plane. 브라우저 컨테이너의 망 주소로 붙어야 해서 같은 망의 컨테이너로 띄운다.
  const backendEnv = envFile("backend", {
    DB_URL: `jdbc:mysql://${CONTAINERS.mysql}:${INNER.mysql}/assistant`,
    DB_USERNAME: "assistant",
    DB_PASSWORD: secrets["mysql-password"],
    SERVER_PORT: INNER.backend,
    ASSISTANT_JWT_SECRET: secrets["jwt-secret"],
    ASSISTANT_DATA_ENCRYPTION_KEK_FILE: "/data/secrets/kek.keys",
    ASSISTANT_DATA_ENCRYPTION_ACTIVE_KEK_ID: "local-kek-1",
    ASSISTANT_FIRST_ADMIN_EMAIL: user.get("ASSISTANT_FIRST_ADMIN_EMAIL")!,
    ASSISTANT_FIRST_ADMIN_DISPLAY_NAME: "관리자",
    ASSISTANT_FIRST_ADMIN_HERMES_PROFILE: "local-admin",
    HERMES_PROFILE_KEY_DIR: "/data/profile-keys",
    HERMES_DASHBOARD_BASE_URL: `http://${CONTAINERS.hermes}:${INNER.dashboard}`,
    HERMES_DASHBOARD_TOKEN: secrets["dashboard-token"],
    HERMES_SHARED_LISTENER_BASE_URL: `http://${CONTAINERS.hermes}:${INNER.listener}`,
    ASSISTANT_ATTACHMENT_ROOT: "/data/attachments",
    ASSISTANT_ATTACHMENT_AGENT_ROOT: "/data/attachments",
    ASSISTANT_ARTIFACT_ROOT: "/data/artifacts",
    ASSISTANT_ARTIFACT_AGENT_ROOT: "/data/artifacts",
    ASSISTANT_SKILL_ROOT: "/data/skills",
    ASSISTANT_SKILL_AGENT_ROOT: "/data/skills",
    ASSISTANT_QUALITY_BUNDLE_LOCATION: "file:/data/quality-bundles/",
    ASSISTANT_BROWSER_ENABLED: "true",
    ASSISTANT_BROWSER_PROXY_URL: `http://${CONTAINERS.proxy}:${INNER.proxy}`,
    ASSISTANT_BROWSER_IMAGE: images.browser,
    ASSISTANT_BROWSER_NETWORK: NETWORK,
    ASSISTANT_BROWSER_CDP_PORT: INNER.cdp,
    ASSISTANT_BROWSER_PROFILE_ROOT: "/data/browser-profiles",
    ASSISTANT_BROWSER_PROFILE_HOST_ROOT: PATHS.browserProfiles,
    ASSISTANT_BROWSER_PROFILE_MOUNT: BROWSER.profileDir,
    ASSISTANT_BROWSER_CPU: "1",
    ASSISTANT_BROWSER_PIDS_LIMIT: "512",
    ASSISTANT_BROWSER_SHM_MB: "512",
    ASSISTANT_BROWSER_GATEWAY_BASE_URL: `http://${CONTAINERS.backend}:${INNER.backend}/internal/browser-gateway`,
    // 로컬은 사람이 보지 않는 동안에도 돌므로 매일 도는 제안 실행을 끈다. 토큰을 쓰지 않게 하려는 것이다
    ASSISTANT_TASK_CATALOG_SUGGESTIONS_ENABLED: "false",
    JAVA_TOOL_OPTIONS: "-XX:MaxRAMPercentage=70",
  });
  ensureContainer(
    {
      name: CONTAINERS.backend,
      image: JAVA_IMAGE,
      args: [
        "--network",
        NETWORK,
        "--ip",
        BACKEND_ADDRESS,
        "--user",
        `${BROWSER.uid}:${BROWSER.gid}`,
        "-p",
        `127.0.0.1:${BACKEND_PORT}:${INNER.backend}`,
        ...mount(dirname(PATHS.backendJar), "/app", "ro"),
        ...mount(PATHS.secrets, "/data/secrets", "ro"),
        ...mount(PATHS.attachments, "/data/attachments"),
        ...mount(PATHS.artifacts, "/data/artifacts"),
        ...mount(PATHS.skills, "/data/skills"),
        ...mount(PATHS.browserProfiles, "/data/browser-profiles"),
        ...mount(PATHS.profileKeys, "/data/profile-keys"),
        ...mount(PATHS.bundles, "/data/quality-bundles", "ro"),
        // jar 는 빌드마다 바이트가 달라진다(빌드 정보의 시각). 그래서 원본 내용이 바뀌었을 때만 컨테이너를 다시 만든다
        "--label",
        `fos-local.source=${backendSource}`,
        "--label",
        `fos-local.bundles=${createHash("sha256")
          .update(
            readdirSync(PATHS.bundles)
              .sort()
              .map((n) => readFileSync(join(PATHS.bundles, n), "utf-8"))
              .join("\0"),
          )
          .digest("hex")
          .slice(0, 16)}`,
      ],
      command: ["java", "-jar", "/app/app.jar"],
    },
    [backendEnv],
  );

  const webEnv = envFile("web", {
    CONTROL_PLANE_BASE_URL: `http://${CONTAINERS.backend}:${INNER.backend}`,
    ASSISTANT_JWT_SECRET: secrets["jwt-secret"],
    AUTH_SECRET: secrets["auth-secret"],
    AUTH_GOOGLE_ID: user.get("AUTH_GOOGLE_ID")!,
    AUTH_GOOGLE_SECRET: user.get("AUTH_GOOGLE_SECRET")!,
    AUTH_TRUST_HOST: "true",
    AUTH_URL: `http://localhost:${WEB_PORT}`,
  });
  ensureContainer(
    {
      name: CONTAINERS.web,
      image: images.web,
      args: ["--network", NETWORK, "-p", `127.0.0.1:${WEB_PORT}:${INNER.web}`],
    },
    [webEnv],
  );

  await waitFor(
    "Control Plane",
    () => httpOk(`http://127.0.0.1:${BACKEND_PORT}/actuator/health`),
    300_000,
  );
  await waitFor(
    "web",
    () => httpOk(`http://127.0.0.1:${WEB_PORT}/signin`),
    120_000,
  );
  log(
    `떴다. web: http://localhost:${WEB_PORT}  Control Plane: http://127.0.0.1:${BACKEND_PORT}`,
  );
  log(
    `Codex 계정을 아직 연결하지 않았으면: node scripts/dev/local-stack.ts login codex`,
  );
}

function stackContainers(): string[] {
  const own = sh("docker", ["ps", "-aq", "--filter", `label=${STACK_LABEL}=1`])
    .split("\n")
    .filter(Boolean);
  // 브라우저 컨테이너는 Control Plane 이 만들어 스택 라벨이 없다. 이 스택의 망에 붙은 것만 고른다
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
  return [...own, ...browsers];
}

function down(): void {
  const ids = stackContainers();
  if (ids.length > 0) sh("docker", ["rm", "-f", ...ids]);
  log(
    `컨테이너 ${ids.length}개를 내렸다. 로컬 데이터(${DATA_ROOT})와 MySQL 볼륨은 남겼다`,
  );
}

async function status(): Promise<number> {
  const rows = sh("docker", [
    "ps",
    "-a",
    "--filter",
    `label=${STACK_LABEL}=1`,
    "--format",
    "{{.Names}}\t{{.Status}}",
  ]);
  console.log(rows || "띄운 컨테이너가 없다");
  const checks: [string, string][] = [
    ["Control Plane", `http://127.0.0.1:${BACKEND_PORT}/actuator/health`],
    ["web", `http://127.0.0.1:${WEB_PORT}/signin`],
  ];
  let bad = 0;
  for (const [name, url] of checks) {
    const ok = await httpOk(url).catch(() => false);
    if (!ok) bad++;
    console.log(`${name}: ${ok ? "응답함" : "응답 없음"}`);
  }
  return bad === 0 ? 0 : 1;
}

function logs(target: string | undefined, follow: boolean): void {
  if (!target || !(target in CONTAINERS))
    throw new StackError(
      `대상은 ${Object.keys(CONTAINERS).join(", ")} 가운데 하나다`,
    );
  spawnSync(
    "docker",
    [
      "logs",
      "--tail",
      "200",
      ...(follow ? ["-f"] : []),
      CONTAINERS[target as Target],
    ],
    { stdio: "inherit" },
  );
}

/** Codex 계정을 Hermes 의 공용 provider(openai-codex)로 연결한다. 기기 코드를 사람이 브라우저에서 넣는다. */
function loginCodex(): void {
  const uid = process.getuid?.() ?? 501;
  const gid = process.getgid?.() ?? 20;
  const result = spawnSync(
    "docker",
    [
      "exec",
      "-it",
      "-u",
      `${uid}:${gid}`,
      "-e",
      "HERMES_HOME=/opt/data",
      CONTAINERS.hermes,
      "hermes",
      "auth",
      "add",
      "openai-codex",
    ],
    { stdio: "inherit" },
  );
  if (result.status !== 0) throw new StackError("Codex 연결이 끝나지 않았다");
}

const USAGE = `사용법: node scripts/dev/local-stack.ts <up|down|status|logs <대상> [--follow]|login codex>
사용자 파일: ${USER_ENV_FILE} (FOS_LOCAL_ENV 로 바꾼다)
데이터 자리: ${DATA_ROOT} (FOS_LOCAL_STACK_HOME 으로 바꾼다)`;

async function main(argv: string[]): Promise<number> {
  const [command, arg] = argv;
  switch (command) {
    case "up":
      await up();
      return 0;
    case "down":
      down();
      return 0;
    case "status":
      return status();
    case "logs":
      logs(arg, argv.includes("--follow"));
      return 0;
    case "login":
      if (arg !== "codex") throw new StackError("지금은 login codex 만 있다");
      loginCodex();
      return 0;
    default:
      console.log(USAGE);
      return command === undefined || command === "help" ? 0 : 2;
  }
}

if (import.meta.main) {
  main(process.argv.slice(2)).then(
    (code) => process.exit(code),
    (error: unknown) => {
      console.error(error instanceof StackError ? error.message : error);
      process.exit(2);
    },
  );
}

export { execFileSync };
