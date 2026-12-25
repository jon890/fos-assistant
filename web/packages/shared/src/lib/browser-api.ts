/**
 * 사용자 브라우저의 서버 라우트를 부른다. 응답을 읽고 실패를 문구로 바꾸는 일은 부르는 쪽이 한다.
 *
 * 계약에서 만든 응답 타입은 앱의 `browser-api` 가 갖는다. 이 패키지는 앱 별칭을 가져오지 못한다.
 */

export type BrowserStatus =
  | "STOPPED"
  | "STARTING"
  | "RUNNING"
  | "STOPPING"
  | "FAILED";

/** 에이전트 조작 스위치다. `adminAllowed` 가 거짓이면 사용자가 켜 두었어도 쓰지 않는다. */
export type AgentControl = { enabled: boolean; adminAllowed: boolean };

/**
 * 화면의 스위치 모양이다. 스위치는 늘 사용자가 저장한 값을 보인다. 관리자가 꺼 두면 안내를 보이고, 꺼진 사용자는 켤 수 없게 잠근다.
 * 켜 둔 사용자는 그대로 끌 수 있어야 동의를 거둘 수 있다.
 */
export function agentControlSwitch(control: AgentControl): {
  checked: boolean;
  locked: boolean;
  note: string | null;
} {
  return {
    checked: control.enabled,
    locked: !control.adminAllowed && !control.enabled,
    note: control.adminAllowed
      ? null
      : "관리자가 에이전트의 브라우저 조작을 꺼 두었어요. 켜 둔 값은 관리자가 다시 허용할 때 쓰여요.",
  };
}

/** 상태마다 화면 문구와 배지 색이다. */
const BROWSER_STATUS: Record<
  BrowserStatus,
  { label: string; variant: "outline" | "info" | "success" | "destructive" }
> = {
  STOPPED: { label: "꺼져 있어요", variant: "outline" },
  STARTING: { label: "켜는 중이에요", variant: "info" },
  RUNNING: { label: "켜져 있어요", variant: "success" },
  STOPPING: { label: "끄는 중이에요", variant: "info" },
  FAILED: { label: "켜지 못했어요", variant: "destructive" },
};

/** 끄거나 지우다 proxy 호출이 실패했을 때 Control Plane 이 `lastError` 에 남기는 코드다. */
const STOP_FAILED = "stop_failed";

/** 끄다 실패한 `FAILED` 인가. 그 밖의 `FAILED` 는 켜다 실패한 것이다. */
export function failedToStop(
  status: BrowserStatus,
  lastError: string | null | undefined,
): boolean {
  return status === "FAILED" && lastError === STOP_FAILED;
}

/** 상태의 화면 문구와 배지 색이다. `FAILED` 는 `lastError` 로 켜기 실패와 끄기 실패를 나눈다. */
export function browserStatusView(
  status: BrowserStatus,
  lastError: string | null | undefined,
): { label: string; variant: "outline" | "info" | "success" | "destructive" } {
  return failedToStop(status, lastError)
    ? { label: "끄지 못했어요", variant: "destructive" }
    : BROWSER_STATUS[status];
}

export function fetchBrowser(): Promise<Response> {
  return fetch("/api/browser", { cache: "no-store" });
}

/** 「모든 사이트에서 로그아웃」 이다. 비서가 쓰는 브라우저를 모두 끄고 로그인 상태를 지운다. */
export function logOutBrowser(): Promise<Response> {
  return fetch("/api/browser", { method: "DELETE" });
}

const screenQuery = (handoffId: string) =>
  new URLSearchParams({ handoffId }).toString();

/**
 * 카드가 넘긴 화면의 SSE 를 연다. 끝나지 않는 응답이라 `signal` 로 끊는다.
 * 끊긴 연결을 스스로 다시 이을 때는 `reconnect` 를 준다. 서버가 사람이 연 것으로 세지 않는다.
 */
export function openBrowserScreen(
  handoffId: string,
  signal: AbortSignal,
  reconnect: boolean,
): Promise<Response> {
  const query = screenQuery(handoffId) + (reconnect ? "&reconnect=true" : "");
  return fetch(`/api/browser/screen?${query}`, {
    cache: "no-store",
    signal,
  });
}

/** 그 카드로 연 화면에 입력 하나를 보낸다. 본문 모양은 `components/browser/screen-input.ts` 가 정한다. */
export function sendScreenInput(
  handoffId: string,
  body: object,
): Promise<Response> {
  return fetch(`/api/browser/screen/input?${screenQuery(handoffId)}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

/** 에이전트가 내 브라우저를 쓰게 할지 바꾼다. 성공하면 바뀐 브라우저 상태가 온다. */
export function setAgentControl(enabled: boolean): Promise<Response> {
  return fetch("/api/browser/agent-control", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ enabled }),
  });
}
