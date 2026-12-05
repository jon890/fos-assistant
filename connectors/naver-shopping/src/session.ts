import { CdpSession, httpJson, wsUrlFor } from "./cdp.ts";
import { ToolError } from "./errors.ts";
import { workInTab } from "./tab.ts";

export type Env = Record<string, string | undefined>;

/** 바인딩 설치와 확인 호출이 넣는 중계 주소 env 의 이름이다. assistant.json 의 `owner_browser_env` 와 같다. */
export const BROWSER_URL_ENV = "NAVER_SHOPPING_BROWSER_URL";

/**
 * 중계 주소의 모양이다. `<gateway-base-url>/<접근 표식>` 이다.
 * 대시보드의 `OWNER_BROWSER_VALUE_RE` 와 같은 식이다(ADR-20261008 browser-gateway-token).
 */
export const BROWSER_URL_PATTERN =
  /^https?:\/\/[A-Za-z0-9.-]{1,253}(:[0-9]{1,5})?(\/[A-Za-z0-9._~-]{1,128}){1,8}$/;

const LOGIN_COOKIES = ["NID_AUT", "NID_SES"];
const NAVER_DOMAINS = new Set(["naver.com", ".naver.com"]);

/** 중계 주소를 다시 검사한다. 비었으면 중계가 꺼진 것이라 브라우저에 닿지 못한다고 답한다. */
export function browserUrl(env: Env) {
  const cdpUrl = env[BROWSER_URL_ENV] ?? "";
  if (!cdpUrl) throw new ToolError("NAVER_SHOPPING_BROWSER_UNREACHABLE");
  if (!BROWSER_URL_PATTERN.test(cdpUrl))
    throw new ToolError("NAVER_SHOPPING_INVALID_INPUT");
  return cdpUrl;
}

/** 로그인이 없을 때 여는 네이버 로그인 화면이다. assistant.json 의 `owner_browser_login_url` 과 같다. */
export const LOGIN_URL = "https://nid.naver.com/nidlogin.login";

/**
 * 브라우저 대상에 붙어 `.naver.com` 의 로그인 쿠키 둘이 있는지 본다. 로그인이 있으면 탭은 열지 않는다.
 * 쿠키가 만료됐는지는 보지 않는다. 만료된 로그인은 다음 도구가 로그인 화면을 만나 드러난다.
 * 로그인이 없으면 로그인 화면을 탭으로 열어 남기고 `login` 넘기기와 그 탭으로 끝낸다. 연결 카드가 그 탭으로 사용자를 로그인시킨다.
 */
export async function checkLogin(
  env: Env,
  { timeoutMs = 8_000 }: { timeoutMs?: number } = {},
) {
  const cdpUrl = browserUrl(env);
  if (!(await hasLoginCookies(cdpUrl, timeoutMs)))
    // 로그인 화면이면 workInTab 이 탭을 남기며 넘기기로 끝낸다. 로그인 화면이 아니면 넘기기 없는 로그인 필요다.
    return workInTab(cdpUrl, LOGIN_URL, async () => {
      throw new ToolError("NAVER_SHOPPING_LOGIN_REQUIRED");
    });
  return { browser: "connected", logged_in: true };
}

/** 로그인 쿠키 둘이 있는가. 연결 확인과, 승인한 채우기가 claim 전에 로그인을 볼 때 쓴다. 쿠키 값은 읽어 이름만 본다. */
export async function hasLoginCookies(cdpUrl: string, timeoutMs: number) {
  const deadline = Date.now() + timeoutMs;
  const remaining = () => Math.max(1, deadline - Date.now());
  // 중계는 꺼진 브라우저를 켜느라 이 요청을 붙잡을 수 있어 남은 시간을 모두 쓴다.
  const version = await httpJson(cdpUrl, "/json/version", {
    timeoutMs: remaining(),
  });
  const debuggerUrl = (version as { webSocketDebuggerUrl?: unknown } | null)
    ?.webSocketDebuggerUrl;
  if (typeof debuggerUrl !== "string")
    throw new ToolError("NAVER_SHOPPING_BROWSER_UNREACHABLE");
  const session = await CdpSession.connect(
    wsUrlFor(cdpUrl, debuggerUrl),
    remaining(),
  );
  try {
    const { cookies } = await session.send<{ cookies?: unknown }>(
      "Storage.getCookies",
      {},
      remaining(),
    );
    const names = new Set(
      (Array.isArray(cookies) ? cookies : [])
        .filter((cookie) => NAVER_DOMAINS.has(cookie?.domain))
        .map((cookie) => cookie?.name),
    );
    return LOGIN_COOKIES.every((name) => names.has(name));
  } finally {
    session.close();
  }
}
