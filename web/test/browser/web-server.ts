import { watchServerGroup } from "./server-group.ts";
import { once } from "node:events";
import { spawn } from "node:child_process";
import { rmSync } from "node:fs";
import { cp } from "node:fs/promises";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { DEV_DOCS_COMMIT, writeDevDocsFixture } from "./dev-docs-fixture.ts";

/**
 * 브라우저 검사가 띄우는 웹 서버다. `playwright.config.ts` 의 `webServer` 가 부른다.
 *
 * <p>기본은 운영과 같은 빌드 결과를 띄운다. `BROWSER_WEB_SERVER=dev` 를 주면 개발 서버를 띄운다.
 * 화면을 고치며 같은 검사를 되풀이할 때 빌드를 기다리지 않으려는 길이다.
 *
 * <p>로컬은 소스 삭제와 브랜치 전환까지 반영하도록 매번 빌드한다. 로컬 전체 검사의 두 폭과 CI의 같은 shard에서
 * 이어지는 반복 검사는 방금 만든 standalone 결과를 쓴다. 실행 프로세스와 임시 문서는 매번 새로 만든다.
 *
 * <p>빌드에는 `Dockerfile` 과 같은 자리표시자를 주고, 검사용 값은 서버를 띄울 때만 준다. 운영 이미지도
 * 자리표시자로 빌드하고 실행할 때 값을 받으므로, 빌드 때 값을 읽어 굳히는 코드가 생기면 여기서 드러난다.
 */

const WEB_DIR = join(import.meta.dirname, "../..");
const STANDALONE_DIR = join(WEB_DIR, ".next/standalone");

const BUILD_PLACEHOLDER_ENV = {
  NEXT_TELEMETRY_DISABLED: "1",
  AUTH_SECRET: "build-time-placeholder",
  ASSISTANT_JWT_SECRET: "build-time-placeholder",
  CONTROL_PLANE_BASE_URL: "http://build-time-placeholder",
  AUTH_GOOGLE_ID: "build-time-placeholder",
  AUTH_GOOGLE_SECRET: "build-time-placeholder",
  // 실행할 때 주는 이름과 다르게 둔다. 이 값이 화면에 보이면 이름이 빌드에 굳은 것이다.
  APP_NAME: "build-time-name",
};

const groupLeader = process.argv.includes("--group-leader");
const mode = process.env.BROWSER_WEB_SERVER ?? "build";
const port = process.argv[2];
if (port === "--build-only") {
  await build();
  process.exit(0);
}
if (!port) throw new Error("포트를 첫째 인자로 주어야 한다.");

// 「개발 문서」 화면이 읽을 가짜 문서 트리와 커밋이다. 두 모드 모두 같은 값을 받는다.
const DEV_DOCS_ROOT = await writeDevDocsFixture();
// 서버가 끝나면 임시 문서 트리를 지운다.
function removeDocs() {
  rmSync(DEV_DOCS_ROOT, { recursive: true, force: true });
}
process.on("exit", removeDocs);

// Playwright가 강제로 끝내도 자손까지 함께 끝나도록 같은 그룹에 둔다.
// 직접 실행할 때만 자식이 새 그룹을 만든다.
function watchChild(pid: number | undefined) {
  if (!pid) throw new Error("브라우저 검사 프로세스를 시작하지 못했다.");
  return groupLeader
    ? watchServerGroup(process.pid, removeDocs)
    : watchServerGroup(pid);
}
const DEV_DOCS_ENV = { DEV_DOCS_ROOT, SOURCE_COMMIT: DEV_DOCS_COMMIT };

// 웹 서버가 실제 Google 에 연결하지 않게 대역을 먼저 읽힌다. 까닭은 google-discovery.ts 에 있다.
const googleDiscovery = pathToFileURL(
  join(import.meta.dirname, "google-discovery.ts"),
);
const GOOGLE_ENV = {
  NODE_OPTIONS:
    `${process.env.NODE_OPTIONS ?? ""} --import=${googleDiscovery.href}`.trim(),
};

console.error(
  `브라우저 검사의 웹 서버: ${mode === "dev" ? "개발 서버" : "빌드한 서버"}`,
);
if (mode === "dev") {
  run("pnpm", ["dev", "--hostname", "127.0.0.1", "--port", port], {
    ...DEV_DOCS_ENV,
    ...GOOGLE_ENV,
  });
} else if (mode === "build") {
  const reuseBuild =
    process.env.BROWSER_LOCAL_BUILD === "1" ||
    (process.env.GITHUB_ACTIONS === "true" &&
      process.env.BROWSER_REUSE_SHARD_BUILD === "1");
  if (!reuseBuild) {
    await build();
  }
  run("node", [join(STANDALONE_DIR, "server.js")], {
    NODE_ENV: "production",
    NEXT_TELEMETRY_DISABLED: "1",
    // macOS 셸은 HOSTNAME 에 기계 이름을 넣어 둔다. 여기서 정하지 않으면 standalone 서버가 그 이름의 주소로 듣는다.
    HOSTNAME: "127.0.0.1",
    PORT: port,
    ...DEV_DOCS_ENV,
    ...GOOGLE_ENV,
  });
} else {
  throw new Error(`BROWSER_WEB_SERVER 는 build 나 dev 여야 한다: ${mode}`);
}

async function build(): Promise<void> {
  // Playwright 는 웹 서버의 표준 출력을 버리고 표준 오류만 보인다. 빌드가 왜 실패했는지 보이도록 둘 다 표준 오류로 보낸다.
  const result = spawn("pnpm", ["build"], {
    cwd: WEB_DIR,
    env: { ...process.env, ...BUILD_PLACEHOLDER_ENV },
    stdio: ["ignore", 2, 2],
    detached: !groupLeader,
  });
  const unwatch = watchChild(result.pid);
  const [status] = await once(result, "exit");
  unwatch();
  if (status !== 0) {
    throw new Error(
      `브라우저 검사 전에 웹을 빌드하지 못했다: 종료 코드 ${status}`,
    );
  }
  // standalone 결과는 정적 파일을 담지 않는다. `Dockerfile` 이 옮기는 것과 같은 두 디렉터리를 옮긴다.
  await cp(
    join(WEB_DIR, ".next/static"),
    join(STANDALONE_DIR, ".next/static"),
    { recursive: true },
  );
  await cp(join(WEB_DIR, "public"), join(STANDALONE_DIR, "public"), {
    recursive: true,
  });
}

/** 서버를 띄우고 그 서버가 끝나면 같은 코드로 끝난다. Playwright 가 보내는 종료 신호를 서버에 넘긴다. */
function run(
  command: string,
  args: string[],
  env: Record<string, string>,
): void {
  const server = spawn(command, args, {
    cwd: WEB_DIR,
    env: { ...process.env, ...env },
    stdio: "inherit",
    detached: !groupLeader,
  });
  watchChild(server.pid);
  server.on("exit", (code, signal) => process.exit(code ?? (signal ? 1 : 0)));
}
