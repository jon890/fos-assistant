#!/usr/bin/env node
// Claude 클라우드 세션이 시작될 때 .tool-versions 의 도구를 설치한다. .claude/settings.json 의 SessionStart 훅이 부른다.
//
// CLAUDE_CODE_REMOTE 가 true 가 아니면(맥, 홈서버, CI) 아무것도 하지 않고 끝난다.
// 저장소의 Node 를 설치하기 전에 클라우드의 기본 Node 로 돈다. 그래서 패키지를 import 하지 않고,
// 기본 Node 의 fetch 는 프록시 환경 변수를 따르지 않으므로 내려받기는 curl 과 npm, uv 에 맡긴다.
// 도구마다 버전 이름의 폴더에 설치하고 끝나면 표시 파일을 남긴다. 표시가 있으면 다시 받지 않는다.
// 도구 다음에는 서버 테스트가 쓰는 Gradle 과 라이브러리를 받는다. 라이브러리는 공식 미러에서 먼저 찾고(MAVEN_MIRROR), 실패하면 정한 횟수만 다시 받는다.
// 실패해도 0 으로 끝나 세션을 막지 않고, 받지 못한 것을 한 줄로 알린다.
// 웹 의존성(pnpm install)은 받지 않는다. 쓰는 명령이 필요할 때 받는다.
import { execFile } from "node:child_process";
import { createHash } from "node:crypto";
import {
  appendFileSync,
  existsSync,
  mkdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { homedir } from "node:os";
import { delimiter, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const ROOT = fileURLToPath(new URL("../../", import.meta.url));
/** 도구 설치 명령 하나의 제한이다. */
const COMMAND_TIMEOUT_MS = 240_000;
/** 전체 제한이다. settings.json 의 훅 제한보다 짧아야 실패를 알릴 수 있다. */
const TOTAL_TIMEOUT_MS = 540_000;
/** 라이브러리 받기를 부르는 횟수다. 받은 것은 Gradle 캐시에 남아 다음 번은 빠진 것만 받는다. */
const LIBRARY_ATTEMPTS = 3;
/** 이 파일들이 그대로면 라이브러리를 다시 받지 않는다. */
export const LIBRARY_INPUTS = [
  "backend/build.gradle.kts",
  "backend/settings.gradle.kts",
  "backend/gradle/libs.versions.toml",
  "backend/gradle/wrapper/gradle-wrapper.properties",
];
const MARKER = ".installed";
/**
 * Google 이 운영하는 Maven Central 의 공식 미러다.
 * 클라우드 세션은 나가는 IP 를 함께 써서 Maven Central 의 요청 제한에 걸린다. 그때 429 뿐 아니라 있는 파일에도 404 가 오고,
 * Gradle 은 그 404 를 없는 파일로 캐시해 다시 불러도 실패한다.
 */
const MAVEN_MIRROR =
  "https://maven-central.storage-download.googleapis.com/maven2/";
/** 미러를 저장소 목록의 맨 앞에 둔다. 미러에 없는 것은 원래 저장소에서 받는다. */
const MIRROR_INIT_SCRIPT = `// scripts/dev/cloud-session-setup.ts 가 만든다.
beforeSettings { settings ->
    settings.pluginManagement.repositories {
        maven { url = "${MAVEN_MIRROR}" }
        gradlePluginPortal()
    }
}
// beforeProject 는 루트의 subprojects 블록보다 늦게 돌아 미러가 mavenCentral 뒤에 붙는다.
allprojects {
    repositories {
        maven { url = "${MAVEN_MIRROR}" }
    }
}
`;

/** 명령을 실행하고 표준 출력을 돌려준다. 실패하면 던진다. */
export type Run = (
  command: string,
  args: string[],
  env?: Record<string, string>,
  timeoutMs?: number,
) => Promise<string>;

type Installer = {
  install: (version: string, dir: string, run: Run) => Promise<void>;
  /** PATH 에 더할 폴더다. 설치 폴더 기준이다. */
  bin: string;
  /** 설치 폴더를 가리켜야 하는 환경 변수 이름이다. */
  homeVariable?: string;
};

/**
 * 실패한 명령의 표준 오류에서 사람에게 보일 원인을 고른다.
 * Gradle 은 "* What went wrong:" 에 원인을, "* Try:" 부터 안내를 적고 두 곳 모두 "> " 로 시작하는 줄을 쓴다.
 * Gradle wrapper 의 접속 실패는 예외 뒤에 스택이 붙는다.
 */
export function failureReason(stderr: string): string {
  let advice = false;
  const lines = stderr
    .trim()
    .split("\n")
    .filter((line) => {
      if (/^\* /.test(line)) advice = !line.startsWith("* What went wrong:");
      return !advice && !/^\s+at /.test(line);
    });
  // 받지 못한 라이브러리의 좌표(그룹:이름:버전)가 있으면 그것만 모은다.
  const libraries = lines.flatMap((line) =>
    /^\s*> Could not /.test(line)
      ? (/[\w.-]+:[\w.-]+:[\w.-]*\w/.exec(line)?.slice(0, 1) ?? [])
      : [],
  );
  if (libraries.length) return [...new Set(libraries)].sort().join(", ");
  // 플러그인을 받지 못한 실패처럼 "> " 줄이 없으면 원인 제목의 바로 다음 줄이 요약이다.
  const summary = lines[lines.indexOf("* What went wrong:") + 1];
  const reason =
    lines.findLast((line) => /^\s*> /.test(line)) ??
    (lines.includes("* What went wrong:") ? summary : lines.at(-1));
  return (reason ?? "").replace(/^\s*> /, "");
}

const runCommand: Run = (command, args, env, timeoutMs = COMMAND_TIMEOUT_MS) =>
  new Promise((resolve, reject) => {
    execFile(
      command,
      args,
      {
        env: { ...process.env, ...env },
        timeout: timeoutMs,
        maxBuffer: 16 * 1024 * 1024,
      },
      (error, stdout, stderr) => {
        if (!error) return resolve(stdout);
        if (error.killed)
          return reject(new Error(`${command}: 제한 시간을 넘겼다`));
        reject(
          new Error(`${command}: ${failureReason(stderr) || error.message}`),
        );
      },
    );
  });

const curl = (run: Run, url: string, ...args: string[]) =>
  run("curl", ["-fsSL", "--retry", "2", ...args, url]);

/** 배포처가 함께 올린 SHA-256 과 맞는 파일만 푼다. */
async function installArchive(
  run: Run,
  dir: string,
  url: string,
  checksumUrl: string,
) {
  const file = decodeURIComponent(url.slice(url.lastIndexOf("/") + 1));
  const archive = join(dir, file);
  const [checksums] = await Promise.all([
    curl(run, checksumUrl),
    curl(run, url, "--output", archive),
  ]);
  const expected = checksums
    .split("\n")
    .map((line) => line.trim().split(/\s+/))
    .find(([, name]) => name === file)?.[0];
  const actual = createHash("sha256")
    .update(readFileSync(archive))
    .digest("hex");
  if (actual !== expected) throw new Error(`${file} 의 SHA-256 이 다르다`);
  await run("tar", ["-xzf", archive, "-C", dir, "--strip-components=1"]);
  rmSync(archive);
}

const npmInstall = (run: Run, dir: string, spec: string) =>
  run("npm", [
    "install",
    "--global",
    "--prefix",
    dir,
    "--no-audit",
    "--no-fund",
    spec,
  ]);

/** .tool-versions 의 도구 이름마다 공식 배포처에서 설치하는 방법이다. 클라우드 VM 은 리눅스 x64 다. */
export const INSTALLERS: Record<string, Installer> = {
  nodejs: {
    bin: "bin",
    install: async (version, dir, run) => {
      const base = `https://nodejs.org/dist/v${version}`;
      await installArchive(
        run,
        dir,
        `${base}/node-v${version}-linux-x64.tar.gz`,
        `${base}/SHASUMS256.txt`,
      );
    },
  },
  java: {
    bin: "bin",
    homeVariable: "JAVA_HOME",
    install: async (version, dir, run) => {
      // mise 표기 temurin-<버전>+<빌드>.0.LTS 를 Adoptium 의 릴리스 태그와 파일 이름으로 옮긴다.
      const [, number, build] = /^temurin-([\d.]+)\+(\d+)/.exec(version) ?? [];
      if (!number || !build) throw new Error("Temurin 버전 표기가 아니다");
      const major = number.split(".")[0];
      const url =
        `https://github.com/adoptium/temurin${major}-binaries/releases/download/jdk-${number}%2B${build}/` +
        `OpenJDK${major}U-jdk_x64_linux_hotspot_${number}_${build}.tar.gz`;
      await installArchive(run, dir, url, `${url}.sha256.txt`);
    },
  },
  pnpm: {
    bin: "bin",
    install: async (version, dir, run) => {
      await npmInstall(run, dir, `pnpm@${version}`);
    },
  },
  bun: {
    bin: "lib/node_modules/@oven/bun-linux-x64/bin",
    install: async (version, dir, run) => {
      await npmInstall(run, dir, `@oven/bun-linux-x64@${version}`);
    },
  },
  python: {
    bin: "venv/bin",
    // uv 가 받은 Python 에는 pip 로 바로 설치할 수 없어 venv 를 PATH 에 둔다.
    install: async (version, dir, run) => {
      await run(
        "uv",
        [
          "venv",
          "--seed",
          "--python-preference",
          "only-managed",
          "--python",
          version,
          join(dir, "venv"),
        ],
        { UV_PYTHON_INSTALL_DIR: join(dir, "python") },
      );
    },
  },
};

export function parseToolVersions(text: string): [string, string][] {
  return text.split("\n").flatMap((line): [string, string][] => {
    const [name, version] = line.replace(/#.*/, "").trim().split(/\s+/);
    return name && version ? [[name, version]] : [];
  });
}

export type SetupOptions = {
  env: NodeJS.ProcessEnv;
  run: Run;
  root: string;
  toolsDir: string;
  /** Gradle 의 사용자 폴더다. 여기 init.d 의 스크립트는 세션의 모든 Gradle 명령에 걸린다. */
  gradleHome: string;
};

const reasonOf = (error: unknown) =>
  (error instanceof Error ? error.message : String(error)).replace(/\s+/g, " ");

/**
 * 서버 라이브러리를 받고, 끝내 받지 못한 까닭을 돌려준다. 모두 받았으면 null 이다.
 * resolveCiDependencies 는 모듈마다 처음 실패한 configuration 에서 멈춘다. 그래서 알리는 이름이 빠진 것의 전부는 아닐 수 있다.
 */
async function downloadLibraries(
  options: SetupOptions,
  toolEnv: Record<string, string>,
  deadline: number,
): Promise<string | null> {
  const { root, run, toolsDir, gradleHome } = options;
  const initDir = join(gradleHome, "init.d");
  mkdirSync(initDir, { recursive: true });
  writeFileSync(
    join(initDir, "fos-assistant-maven-mirror.gradle"),
    MIRROR_INIT_SCRIPT,
  );
  const inputs = createHash("sha256");
  for (const file of LIBRARY_INPUTS)
    inputs.update(readFileSync(join(root, file)));
  const marker = join(
    toolsDir,
    `server-libraries-${inputs.digest("hex").slice(0, 16)}`,
  );
  if (existsSync(marker)) return null;

  let problem = "시간이 모자라 시작하지 못했다";
  for (let attempt = 1; attempt <= LIBRARY_ATTEMPTS; attempt++) {
    const remaining = deadline - Date.now();
    if (remaining <= 0) break;
    try {
      await run(
        join(root, "backend/gradlew"),
        [
          "--project-dir",
          join(root, "backend"),
          // backend/gradle.properties 의 긴 재시도 대기가 쌓이면 제한 시간을 다 써 빠진 이름을 알리지 못한다.
          // 여기서는 명령 전체를 다시 부르므로 요청마다의 재시도는 짧게 둔다.
          "-Dorg.gradle.internal.repository.max.tentatives=3",
          "-Dorg.gradle.internal.repository.initial.backoff=1000",
          "--no-daemon",
          "--quiet",
          "--continue",
          "resolveCiDependencies",
        ],
        toolEnv,
        remaining,
      );
      writeFileSync(marker, "");
      return null;
    } catch (error) {
      problem = reasonOf(error);
    }
  }
  return problem;
}

/** 받지 못한 도구와 라이브러리를 알리는 한 줄을 돌려준다. 알릴 것이 없으면 null 이다. */
export async function setUp(options: SetupOptions): Promise<string | null> {
  const { env, run, root, toolsDir } = options;
  if (env.CLAUDE_CODE_REMOTE !== "true") return null;
  const deadline = Date.now() + TOTAL_TIMEOUT_MS;
  const toolVersions = readFileSync(join(root, ".tool-versions"), "utf8");

  const paths: string[] = [];
  const homes: Record<string, string> = {};
  const failures: string[] = [];
  await Promise.all(
    parseToolVersions(toolVersions).map(async ([name, version]) => {
      const dir = join(toolsDir, `${name}-${version}`);
      try {
        const installer = INSTALLERS[name];
        if (!installer) throw new Error("설치 방법이 없다");
        if (!existsSync(join(dir, MARKER))) {
          rmSync(dir, { recursive: true, force: true });
          mkdirSync(dir, { recursive: true });
          await installer.install(version, dir, run);
          writeFileSync(join(dir, MARKER), "");
        }
        paths.push(join(dir, installer.bin));
        if (installer.homeVariable) homes[installer.homeVariable] = dir;
      } catch (error) {
        failures.push(`${name} ${version}(${reasonOf(error)})`);
      }
    }),
  );

  const path = paths.sort().join(delimiter);
  const exports = Object.entries(homes).map(
    ([name, dir]) => `export ${name}="${dir}"`,
  );
  if (path) exports.push(`export PATH="${path}:$PATH"`);
  // 라이브러리를 받다가 훅이 끊겨도 도구는 쓸 수 있게 먼저 적는다.
  if (env.CLAUDE_ENV_FILE && exports.length)
    appendFileSync(env.CLAUDE_ENV_FILE, `${exports.join("\n")}\n`);

  if (homes.JAVA_HOME) {
    const toolEnv = { ...homes, PATH: `${path}${delimiter}${env.PATH ?? ""}` };
    const problem = await downloadLibraries(options, toolEnv, deadline);
    if (problem) failures.push(`서버 라이브러리(${problem})`);
  }
  return failures.length
    ? `클라우드 세션 준비에서 받지 못한 것: ${failures.join(", ")}`
    : null;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  try {
    const notice = await setUp({
      env: process.env,
      run: runCommand,
      root: ROOT,
      toolsDir: join(homedir(), ".local/share/fos-assistant-tools"),
      gradleHome: process.env.GRADLE_USER_HOME || join(homedir(), ".gradle"),
    });
    // systemMessage 는 사람에게, additionalContext 는 에이전트에게 보인다.
    if (notice)
      console.log(
        JSON.stringify({
          systemMessage: notice,
          hookSpecificOutput: {
            hookEventName: "SessionStart",
            additionalContext: notice,
          },
        }),
      );
  } catch (error) {
    console.log(`클라우드 세션 준비가 실패했다: ${String(error)}`);
  }
}
