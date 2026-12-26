#!/usr/bin/env node
// 같은 checkout에서 생성 entry를 비우고 Docker 빌드와 runner 재빌드의 모든 파일을 비교한다.
// 묶음 안 자리는 저장소 경로와 달리 hermes/connectors/<id>/ 다(connectors/core/bundle/package.ts 의 BUNDLE_DIR).
// 생성 파일은 플러그인의 scripts/build.ts 가 내보낸 distBuilds 이고, 그 파일이 없으면 dist/<폴더 이름>-mcp.js 하나다.
//
// 사용법: bun scripts/ci/release/check-connector-package.ts (CI 의 hermes-python job 이 부르고, 그 job 은 Node 를 준비하지 않는다)
// 종료 코드는 처음 실패한 명령의 종료 코드다. 실패하면 생성 파일을 원래 상태로 돌린다.
import { spawnSync } from "node:child_process";
import {
  cpSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { basename, dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const ROOT = fileURLToPath(new URL("../../..", import.meta.url));

class Exit extends Error {
  readonly code: number;
  constructor(code: number) {
    super(`종료 코드 ${code}`);
    this.code = code;
  }
}

// Python을 부르는 기존 커넥터 검사가 다음 Docker context에 캐시를 남기지 않게 한다.
const ENV = { ...process.env, PYTHONDONTWRITEBYTECODE: "1" };

/** 저장소 root 에서 명령을 돌리고 실패하면 그 종료 코드로 끝낸다(셸의 set -e). */
function must(command: string, args: string[], capture = false): string {
  const result = spawnSync(command, args, {
    cwd: ROOT,
    env: ENV,
    encoding: "utf8",
    stdio: ["inherit", capture ? "pipe" : "inherit", "inherit"],
  });
  if (result.error) {
    console.error(`${command}: ${result.error.message}`);
    throw new Exit(127);
  }
  if (result.status !== 0) throw new Exit(result.status ?? 1);
  return (result.stdout ?? "").trim();
}

// cp -p 처럼 권한과 시각을 지켜 복사한다.
function copyPreserving(from: string, to: string): void {
  cpSync(from, to, { preserveTimestamps: true });
}

/** 플러그인이 dist 에 만드는 파일 이름이다. 묶음 빌더(package.ts)의 distBuilds 와 같은 규칙이다. */
async function distNames(dir: string, name: string): Promise<string[]> {
  const script = join(dir, "scripts/build.ts");
  const module = existsSync(script)
    ? await import(pathToFileURL(script).href)
    : {};
  return Object.keys(module.distBuilds ?? { [`${name}-mcp.js`]: null });
}

async function main(): Promise<number> {
  const work = mkdtempSync(
    join(process.env.TMPDIR || tmpdir(), "connector-package."),
  );
  const image = `fos-connector-package-check:${basename(work).toLowerCase()}`;
  // 생성 파일의 checkout 자리와 묶음 안 자리를 같은 순서로 둔다.
  const generated: string[] = [];
  const installed: string[] = [];
  let container = "";
  let success = false;

  try {
    mkdirSync(join(work, "original"));
    const base = join(ROOT, "connectors");
    for (const name of readdirSync(base).sort()) {
      const manifest = join(base, name, "assistant.json");
      if (!existsSync(manifest)) continue;
      // 묶음 안 자리는 폴더 이름이 아니라 assistant.json 의 id 를 따른다.
      const { id } = JSON.parse(readFileSync(manifest, "utf8"));
      // scripts/build.ts 를 읽으려면 그 플러그인의 의존성이 있어야 한다.
      must("bun", ["install", "--cwd", join(base, name), "--frozen-lockfile"]);
      for (const file of await distNames(join(base, name), name)) {
        generated.push(`connectors/${name}/dist/${file}`);
        installed.push(`hermes/connectors/${id}/dist/${file}`);
      }
    }
    generated.forEach((file, index) => {
      const path = join(ROOT, file);
      if (existsSync(path))
        copyPreserving(path, join(work, "original", String(index)));
      // 선언한 생성 파일만 지운다. dist 아래의 다른 추적 파일은 그대로 둔다.
      rmSync(path, { force: true });
    });

    const sha = must("git", ["rev-parse", "HEAD"], true);
    // build context 는 저장소 root 이고 복사 범위는 connectors/Dockerfile.dockerignore 가 정한다.
    must("docker", [
      "build",
      "-f",
      "connectors/Dockerfile",
      "--build-arg",
      `SOURCE_COMMIT=${sha}`,
      "-t",
      image,
      ".",
    ]);
    container = must("docker", ["create", image], true);
    must("docker", ["cp", `${container}:/bundle`, join(work, "bundle")]);
    must("docker", ["rm", container], true);
    container = "";
    must("bun", [
      "run",
      "connectors/core/bundle/package.ts",
      "verify",
      join(work, "bundle"),
      sha,
    ]);
    // 묶음 안 MCP 실행 파일만으로 서버가 뜨고 선언한 도구를 내는지 본다.
    must("bun", [
      "scripts/ci/release/check-connector-bundle-servers.ts",
      join(work, "bundle"),
    ]);
    generated.forEach((file, index) => {
      mkdirSync(dirname(join(ROOT, file)), { recursive: true });
      copyPreserving(join(work, "bundle", installed[index]), join(ROOT, file));
    });
    // 소스에서 entry를 다시 빌드한 뒤 기존 HTTP 대역과 재현성을 검사한다.
    must(process.execPath, ["scripts/checks/plugins/check-connectors.ts"]);
    generated.forEach((file, index) => {
      must("cmp", [join(work, "bundle", installed[index]), file]);
    });
    must("bun", [
      "run",
      "connectors/core/bundle/package.ts",
      "build",
      join(work, "runner"),
      sha,
    ]);
    must("bun", [
      "run",
      "connectors/core/bundle/package.ts",
      "verify",
      join(work, "runner"),
      sha,
    ]);
    must("diff", ["-r", join(work, "bundle"), join(work, "runner")]);
    // 새 checkout의 후속 Hermes 검사가 실행할 entry를 남긴다. 실패 때는 원래 상태로 돌린다.
    success = true;
    console.log(
      "Docker와 runner의 전체 묶음, 소스에서 재빌드한 entry의 바이트가 일치했다",
    );
    return 0;
  } catch (error) {
    if (error instanceof Exit) return error.code;
    throw error;
  } finally {
    if (container) spawnSync("docker", ["rm", container], { stdio: "ignore" });
    spawnSync("docker", ["image", "rm", image], { stdio: "ignore" });
    generated.forEach((file, index) => {
      const original = join(work, "original", String(index));
      if (existsSync(original)) copyPreserving(original, join(ROOT, file));
      else if (!success) rmSync(join(ROOT, file), { force: true });
    });
    rmSync(work, { recursive: true, force: true });
  }
}

if (import.meta.main) process.exitCode = await main();
