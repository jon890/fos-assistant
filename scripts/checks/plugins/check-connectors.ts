#!/usr/bin/env node
// 커넥터별 타입, 동작, 소스에서 빌드한 묶음 파일을 한 명령으로 검사한다. 커넥터끼리는 동시에 돈다.
//
// 사용법: node scripts/checks/plugins/check-connectors.ts
// 종료 코드: 0 통과, 1 커넥터 검사 실패, 2 Bun 버전이 다르다. 그 밖에는 실패한 명령의 종료 코드다.
import { spawn, spawnSync } from "node:child_process";
import {
  closeSync,
  existsSync,
  mkdtempSync,
  openSync,
  readdirSync,
  readFileSync,
  rmSync,
  statSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = fileURLToPath(new URL("../../..", import.meta.url));
// 빌드와 검사에 쓰는 Bun 은 저장소 root .tool-versions 의 bun 이 정한다. CI 의 setup-bun 도 같은 파일을 읽는다.
const EXPECTED_BUN = readFileSync(join(ROOT, ".tool-versions"), "utf8").match(
  /^bun\s+(\S+)/m,
)?.[1];

class Exit extends Error {
  readonly code: number;
  constructor(code: number) {
    super(`종료 코드 ${code}`);
    this.code = code;
  }
}

/** 명령을 돌리고 실패하면 그 종료 코드로 끝낸다(셸의 set -e). */
function must(command: string, args: string[]): void {
  const result = spawnSync(command, args, { stdio: "inherit" });
  if (result.error) {
    console.error(`${command}: ${result.error.message}`);
    throw new Exit(127);
  }
  if (result.status !== 0) throw new Exit(result.status ?? 1);
}

/** 명령을 비동기로 돌려 종료 코드를 돌려준다. 출력은 받은 fd 로 보낸다. */
function runTo(out: number, command: string, args: string[]): Promise<number> {
  return new Promise((done) => {
    const child = spawn(command, args, { stdio: ["ignore", out, out] });
    child.on("error", () => done(127));
    child.on("close", (code) => done(code ?? 1));
  });
}

/** 남이 운영하는 원격 서버의 플러그인은 우리 코드가 없어 package.json 이 없다. 설치, 타입 검사, 빌드할 것이 없다. */
function hasCode(dir: string): boolean {
  return existsSync(join(dir, "package.json"));
}

// 타입 검사, 테스트, 묶음 검사를 차례로 돌리고 처음 실패한 종료 코드를 돌려준다.
async function checkConnector(dir: string, out: number): Promise<number> {
  if (!hasCode(dir)) return runTo(out, "bun", ["test", join(dir, "tests")]);
  for (const script of ["typecheck", "test", "check:bundle"]) {
    const code = await runTo(out, "bun", ["run", "--cwd", dir, script]);
    if (code !== 0) return code;
  }
  return 0;
}

async function main(): Promise<number> {
  const version = spawnSync("bun", ["--version"], {
    encoding: "utf8",
    stdio: ["ignore", "pipe", "inherit"],
  });
  if (version.error) throw new Exit(127);
  const actualBun = (version.stdout ?? "").trim();
  if (!EXPECTED_BUN) {
    console.error(".tool-versions 에서 bun 버전을 찾지 못했다.");
    return 2;
  }
  if (actualBun !== EXPECTED_BUN) {
    console.error(
      `커넥터 검사는 Bun ${EXPECTED_BUN}이 필요하다. 현재는 ${actualBun}이다.`,
    );
    return 2;
  }

  const base = join(ROOT, "connectors");
  const connectors = readdirSync(base)
    .sort()
    .map((name) => join(base, name))
    .filter(
      (dir) =>
        statSync(dir).isDirectory() && existsSync(join(dir, "assistant.json")),
    );

  // 설치는 Bun 의 전역 캐시를 함께 쓰므로 차례로 한다. 몇 초면 끝난다.
  for (const dir of connectors.filter(hasCode))
    must("bun", ["install", "--cwd", dir, "--frozen-lockfile"]);

  // 커넥터끼리는 파일과 포트를 공유하지 않으므로 타입 검사, 테스트, 묶음 검사를 커넥터마다 동시에 돈다.
  // 출력이 섞이지 않게 커넥터별 파일에 모았다가 끝난 뒤 차례로 보인다.
  const logDir = mkdtempSync(
    join(process.env.TMPDIR || tmpdir(), "check-connectors."),
  );
  try {
    const running = connectors.map((dir) => {
      const name = dir.split("/").at(-1)!;
      const log = join(logDir, `${name}.log`);
      const fd = openSync(log, "w");
      const state = { name, log, done: false, code: 0 };
      const promise = checkConnector(dir, fd).then((code) => {
        closeSync(fd);
        state.done = true;
        state.code = code;
      });
      return { state, promise };
    });
    // 커넥터 하나가 멈추면 CI 시간 제한에 묻히지 않게 1분마다 아직 도는 커넥터 이름을 알린다.
    const progress = setInterval(() => {
      for (const { state } of running)
        if (!state.done) console.error(`아직 도는 중: ${state.name}`);
    }, 60_000);
    const failed: string[] = [];
    try {
      for (const { state, promise } of running) {
        await promise;
        console.log(`===== ${state.name} =====`);
        process.stdout.write(readFileSync(state.log, "utf8"));
        if (state.code !== 0) failed.push(state.name);
      }
    } finally {
      clearInterval(progress);
    }
    if (failed.length > 0) {
      console.error(`커넥터 검사가 실패했다: ${failed.join(" ")}`);
      return 1;
    }
  } finally {
    rmSync(logDir, { recursive: true, force: true });
  }

  // 공용 묶음 생산 코드(core/bundle)도 커넥터에 고정한 기존 TypeScript 의존성으로 검사한다.
  const gmail = join(base, "gmail/node_modules");
  must("bun", [
    join(gmail, "typescript/bin/tsc"),
    "--noEmit",
    "--strict",
    "--skipLibCheck",
    "--target",
    "ESNext",
    "--module",
    "ESNext",
    "--moduleResolution",
    "bundler",
    "--allowImportingTsExtensions",
    "--typeRoots",
    join(gmail, "@types"),
    join(base, "core/bundle/package.ts"),
    join(base, "core/bundle/package.test.ts"),
    join(base, "core/bundle/plugin-check-bundle.ts"),
    join(base, "core/bundle/agent-skills.test.ts"),
  ]);
  must("bun", [
    "test",
    join(base, "core/bundle/package.test.ts"),
    join(base, "core/bundle/agent-skills.test.ts"),
  ]);
  // 기본 플러그인(core/connector)의 테스트다. 예의 테스트는 example.test.ts 가 플러그인 자리에 펼쳐 돌리므로 폴더째 부르지 않는다.
  must("bun", [
    "test",
    join(base, "core/connector/service-call.test.ts"),
    join(base, "core/connector/example.test.ts"),
  ]);
  return 0;
}

if (import.meta.main) {
  main().then(
    (code) => {
      process.exitCode = code;
    },
    (error) => {
      if (!(error instanceof Exit)) throw error;
      process.exitCode = error.code;
    },
  );
}
