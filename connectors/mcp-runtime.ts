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

/** 프록시가 상속된 Bun은 시작 시 연결 대상을 캐시하므로 깨끗한 자식으로 다시 시작한다. */
export function hasProxyEnvironment(env: Env) {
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
