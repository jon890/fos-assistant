#!/usr/bin/env node
// Claude 클라우드 세션이 시작될 때 .tool-versions 의 도구를 설치한다. .claude/settings.json 의 SessionStart 훅이 부른다.
//
// CLAUDE_CODE_REMOTE 가 true 가 아니면(맥, 홈서버, CI) 아무것도 하지 않고 끝난다.
// 저장소의 Node 를 설치하기 전에 클라우드의 기본 Node 로 돈다. 그래서 패키지를 import 하지 않고,
// 기본 Node 의 fetch 는 프록시 환경 변수를 따르지 않으므로 내려받기는 curl 과 npm, uv 에 맡긴다.
// 도구마다 버전 이름의 폴더에 설치하고 끝나면 표시 파일을 남긴다. 표시가 있으면 다시 받지 않는다.
// 도구 다음에는 서버 테스트가 쓰는 Gradle 과 라이브러리를 받는다. 클라우드에서 Maven 받기가 가끔 끊겨 정한 횟수만 다시 받는다.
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
  "scripts/dev/cloud-server-libraries.init.gradle.kts",
];
const MARKER = ".installed";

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
        // Gradle 은 원인을 "> " 로 시작하는 줄에 적고 그 뒤에 안내를 더 붙인다.
        // Gradle wrapper 의 접속 실패는 예외 뒤에 스택이 붙어 스택 줄은 뺀다.
        const lines = stderr
          .trim()
          .split("\n")
          .filter((line) => !/^\s+at /.test(line));
        const reason =
          lines.findLast((line) => /^\s*> /.test(line)) ??
          (lines.at(-1) || error.message);
        reject(new Error(`${command}: ${reason}`));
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
};

const reasonOf = (error: unknown) =>
  (error instanceof Error ? error.message : String(error)).replace(/\s+/g, " ");

/** 서버 라이브러리를 받고, 끝내 받지 못한 까닭을 돌려준다. 모두 받았으면 null 이다. */
async function downloadLibraries(
  options: SetupOptions,
  toolEnv: Record<string, string>,
  deadline: number,
): Promise<string | null> {
  const { root, run, toolsDir } = options;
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
      const output = await run(
        join(root, "backend/gradlew"),
        [
          "--project-dir",
          join(root, "backend"),
          "--init-script",
          join(root, "scripts/dev/cloud-server-libraries.init.gradle.kts"),
          // backend/gradle.properties 의 긴 재시도 대기가 쌓이면 제한 시간을 다 써 빠진 이름을 알리지 못한다.
          // 여기서는 명령 전체를 다시 부르므로 요청마다의 재시도는 짧게 둔다.
          "-Dorg.gradle.internal.repository.max.tentatives=3",
          "-Dorg.gradle.internal.repository.initial.backoff=1000",
          "--no-daemon",
          "--quiet",
          "downloadLibraries",
        ],
        toolEnv,
        remaining,
      );
      const missing = output
        .split("\n")
        .filter((line) => line.startsWith("MISSING "))
        // "Could not download a.jar (그룹:이름:버전)" 처럼 온 문장에서 좌표만 남긴다.
        .map(
          (line) =>
            /[\w.-]+:[\w.-]+:[\w.-]*\w/.exec(line)?.[0] ?? line.slice(8),
        );
      if (!missing.length) {
        writeFileSync(marker, "");
        return null;
      }
      problem = [...new Set(missing)].sort().join(", ");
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
