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

export type BrowserAction = "create" | "start" | "stop" | "delete";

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

/** 컨테이너 안의 서비스가 거듭 죽어 컨테이너가 끝났을 때 Control Plane 이 `lastError` 에 남기는 코드다. */
const SERVICE_FAILED = "service_failed";

/** 끄다 실패한 `FAILED` 인가. 그 밖의 `FAILED` 는 켜다 실패한 것이다. */
export function failedToStop(
  status: BrowserStatus,
  lastError: string | null | undefined,
): boolean {
  return status === "FAILED" && lastError === STOP_FAILED;
}

/**
 * `FAILED` 줄 아래에 보이는 안내다. 배지 문구는 `browserStatusView` 가 갖고, 오류 코드는 넣지 않는다.
 * `service_failed` 는 다시 켜면 새 컨테이너가 만들어지는 상태라 그 일을 문장으로 말한다.
 */
export function browserFailureNote(
  status: BrowserStatus,
  lastError: string | null | undefined,
): string | null {
  if (status !== "FAILED") return null;
  if (lastError === STOP_FAILED) return "잠시 뒤 다시 꺼 주세요.";
  if (lastError === SERVICE_FAILED) {
    return "브라우저 서비스가 여러 번 멈춰 꺼졌어요. 다시 켜 주세요.";
  }
  return "잠시 뒤 다시 켜 주세요.";
}

/** 켜기 단추를 둘 상태다. `FAILED` 는 까닭과 상관없이 포함한다. 사람 켜기는 되살리기 상한을 보지 않는다. */
export function browserCanStart(status: BrowserStatus): boolean {
  return status === "STOPPED" || status === "FAILED";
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

const ACTIONS: Record<BrowserAction, { path: string; method: string }> = {
  create: { path: "/api/browser", method: "POST" },
  start: { path: "/api/browser/start", method: "POST" },
  stop: { path: "/api/browser/stop", method: "POST" },
  delete: { path: "/api/browser", method: "DELETE" },
};

export function fetchBrowser(): Promise<Response> {
  return fetch("/api/browser", { cache: "no-store" });
}

export function browserAction(
  action: BrowserAction,
  signal?: AbortSignal,
): Promise<Response> {
  const { path, method } = ACTIONS[action];
  return fetch(path, { method, signal });
}

/** 화면을 넘긴 카드의 번호를 붙인다. 카드 없이 연 화면이면 붙이지 않는다. */
const screenQuery = (handoffId: string | null) =>
  handoffId ? `?${new URLSearchParams({ handoffId })}` : "";

/** 원격 화면 SSE 를 연다. 끝나지 않는 응답이라 `signal` 로 끊는다. */
export function openBrowserScreen(
  handoffId: string | null,
  signal: AbortSignal,
): Promise<Response> {
  return fetch(`/api/browser/screen${screenQuery(handoffId)}`, {
    cache: "no-store",
    signal,
  });
}

/** 같은 카드로 연 화면에 입력 하나를 보낸다. 본문 모양은 `components/browser/screen-input.ts` 가 정한다. */
export function sendScreenInput(
  handoffId: string | null,
  body: object,
): Promise<Response> {
  return fetch(`/api/browser/screen/input${screenQuery(handoffId)}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

/** 「직접 할게요」 다. 대화 패널에서 누르면 그 대화의 공개 번호를 싣는다. */
export function takeOverBrowser(
  conversationId: string | null,
): Promise<Response> {
  return fetch("/api/browser/takeover", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(conversationId ? { conversationId } : {}),
  });
}

/**
 * 「돌려주기」 다. 사람이 쥔 브라우저를 비서에게 돌려주고, 멈춘 일은 서버가 이어 간다(browser-lock 스펙 REQ7).
 * 멈춘 일의 카드에서 누르면 그 카드 번호를 함께 보낸다.
 */
export function giveBackBrowser(handoffId?: string | null): Promise<Response> {
  return fetch("/api/browser/give-back", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(handoffId ? { handoffId } : {}),
  });
}

/** 화면 위 띠의 「다 했어요」 다. 띠에 보이는 부탁 카드 하나를 마치고 이어 가게 한다(browser-lock 설계 「PR2 화면과 API」). */
export function finishHandoff(handoffId: string): Promise<Response> {
  return fetch(`/api/handoffs/${encodeURIComponent(handoffId)}/finish`, {
    method: "POST",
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
