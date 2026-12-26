// 플러그인의 stdio MCP 서버가 함께 쓰는 실행 준비다. 빌드가 플러그인마다의 묶음 파일에 넣는다.
// 이 자리에는 node_modules 가 없으므로 npm 패키지를 import 하지 않는다.
const PROXY_ENVIRONMENT_KEYS = [
  "HTTP_PROXY",
  "HTTPS_PROXY",
  "ALL_PROXY",
  "http_proxy",
  "https_proxy",
  "all_proxy",
] as const;

export type Env = Record<string, string | undefined>;

function hasProxyEnvironment(env: Env) {
  return PROXY_ENVIRONMENT_KEYS.some((key) => Boolean(env[key]));
}

export function proxyFreeEnvironment(env: Env): Env {
  const cleaned = { ...env };
  for (const key of PROXY_ENVIRONMENT_KEYS) delete cleaned[key];
  return cleaned;
}

/** 테스트처럼 이미 실행 중인 factory에서도 다음 요청이 프록시 값을 읽지 않게 한다. */
export function clearProxyEnvironment() {
  for (const key of PROXY_ENVIRONMENT_KEYS) delete process.env[key];
}

/** 플러그인이 정한 실행 하한 `minimum` 의 release 이상인지 SemVer 숫자로 비교한다. */
export function isSupportedBunVersion(
  version: string,
  minimum: readonly [number, number, number],
) {
  const match =
    /^(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$/.exec(
      version,
    );
  if (!match) return false;

  const major = Number(match[1]);
  const minor = Number(match[2]);
  const patch = Number(match[3]);
  const prerelease = match[4] !== undefined;
  if (major !== minimum[0]) return major > minimum[0];
  if (minor !== minimum[1]) return minor > minimum[1];
  if (patch !== minimum[2]) return patch > minimum[2];
  return !prerelease;
}

/**
 * 서버를 프록시 없는 프로세스에서 연다. 프록시가 상속된 Bun은 시작 시 연결 대상을 캐시하므로,
 * 프록시가 있으면 같은 Bun과 인자로 다시 시작한 뒤 표준 입출력을 그대로 연결한다.
 */
export async function serveWithoutProxy(serve: () => Promise<void>) {
  if (!hasProxyEnvironment(process.env)) return serve();

  const child = Bun.spawn([process.execPath, ...process.argv.slice(1)], {
    cwd: process.cwd(),
    env: proxyFreeEnvironment(process.env),
    stdin: "inherit",
    stdout: "inherit",
    stderr: "inherit",
  });
  const forwardSigterm = () => child.kill("SIGTERM");
  const forwardSigint = () => child.kill("SIGINT");
  process.once("SIGTERM", forwardSigterm);
  process.once("SIGINT", forwardSigint);
  try {
    process.exitCode = await child.exited;
  } finally {
    process.off("SIGTERM", forwardSigterm);
    process.off("SIGINT", forwardSigint);
  }
}

/**
 * 묶음 파일의 진입점이다. Bun 이 실행 하한보다 낮으면 종료 코드 1, 시작하지 못하면 2 로 끝낸다.
 * `service` 는 오류 코드의 접두어다(`GMAIL` 처럼 대문자와 밑줄).
 */
export async function startServer(options: {
  service: string;
  minimumBunVersion: readonly [number, number, number];
  run: () => Promise<void>;
  logStartFailure: (error: unknown) => void;
}) {
  const { service, minimumBunVersion } = options;
  if (!isSupportedBunVersion(Bun.version, minimumBunVersion)) {
    process.stderr.write(
      `${service}_MCP_UNSUPPORTED_BUN_VERSION: expected Bun ${minimumBunVersion.join(".")} or later, got ${Bun.version}\n`,
    );
    process.exitCode = 1;
    return;
  }
  try {
    await options.run();
  } catch (error) {
    options.logStartFailure(error);
    process.exitCode = 2;
  }
}
