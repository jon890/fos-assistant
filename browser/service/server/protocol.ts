// 브라우저 서비스와 Control Plane 사이의 계약이다. 동작 이름과 원인 code, 서명 문자열의 원본은 이 파일 하나다.
//
// 단계마다 이미지 PR 이 OPERATIONS 와 ERROR_CODES 에 더한다. Control Plane 이 쓰려는 동작 목록은 이 목록 안에 있어야 한다.
// 서명과 열쇠의 모양은 docs/features/browser/browser-service/design.md 의 "열쇠", "인증" 이 정한다.
// 이미지의 node 가 타입 제거로 바로 실행한다. enum 처럼 타입 제거로 지울 수 없는 문법을 쓰지 않는다.

import { createHash, createHmac, timingSafeEqual } from "node:crypto";

/** ready 응답의 이름표다. */
export const SERVICE_NAME = "fos-browser-service";

/** 서비스가 가진 동작이다. 값은 HTTP 메서드다. */
export const OPERATIONS = {
  ready: "GET",
  "startup.trim": "POST",
  "evaluation.open": "POST",
  "evaluation.tool": "POST",
  "evaluation.close": "POST",
  "screen.tabs": "POST",
  "screen.read": "POST",
  "screen.screenshot": "POST",
  "document.read": "POST",
  "screen.trim": "POST",
  "screen.recover": "POST",
  "screen.windows": "POST",
  "screen.close": "POST",
  "screen.frame": "POST",
  "screen.blank": "POST",
  "screen.navigate": "POST",
  "screen.act": "POST",
  "screen.stop": "POST",
  "screen.dialog": "POST",
  "screen.entry": "POST",
  "screen.stream": "GET",
  "login.open": "POST",
  "login.reopen": "POST",
  "login.read": "POST",
  "login.site-display": "POST",
  "login.picture": "POST",
  "login.press": "POST",
  "login.keep": "POST",
  "login.fill": "POST",
  "login.auth": "POST",
  "secret.fill": "POST",
  "login.watch": "GET",
  "login.tabs": "POST",
  "login.resume": "POST",
  "login.clear": "POST",
  "login.close": "POST",
  "login.release": "POST",
  "login.marked": "POST",
  "cookies.clear": "POST",
  "file.latest": "POST",
  "file.read": "POST",
  "file.remove": "POST",
  "file.put": "POST",
} as const;

export type Operation = keyof typeof OPERATIONS;

/**
 * 화면을 보기만 하는 동작이다. 나머지는 누가 화면을 조작한 것으로 센다. 세고 나면 앞서 저장한 아이디를 낸 기억을 쓰지 않는다.
 * 탭 정리(screen.trim)는 일이 도는 동안 Control Plane 이 주기로 보낸다. 지금 탭은 닫지 않아 함께 둔다.
 * 새 동작을 여기 적지 않으면 비밀번호를 넣지 않는 쪽으로 끝난다.
 */
export const LOOKS: ReadonlySet<Operation> = new Set<Operation>([
  "ready",
  "screen.tabs",
  "screen.read",
  "screen.screenshot",
  "screen.windows",
  "screen.frame",
  "screen.stream",
  "screen.trim",
  "login.read",
  "login.site-display",
  "login.picture",
  "login.watch",
  "login.tabs",
  "login.marked",
  "file.latest",
  "file.read",
]);

/** 동작마다 닿지 못했을 때 다시 보내도 되는지다. Control Plane 의 서비스 클라이언트가 같은 표를 갖는다. */
export const RETRYABLE: Record<Operation, boolean> = {
  ready: true,
  "startup.trim": true,
  "evaluation.open": false,
  "evaluation.tool": false,
  "evaluation.close": false,
  "screen.tabs": true,
  "screen.read": true,
  "screen.screenshot": true,
  "document.read": true,
  "screen.trim": false,
  "screen.recover": false,
  // 창 목록과 카드 그림은 읽기만 한다. 닫기와 빈 화면은 여러 번 받아도 결과가 같다
  "screen.windows": true,
  "screen.close": true,
  "screen.frame": true,
  "screen.blank": true,
  // 주소로 가기도 한 번만 통하는 링크를 두 번 열 수 있어 다시 보내지 않는다. 멈춤은 여러 번 받아도 같다
  "screen.navigate": false,
  "screen.act": false,
  "screen.stop": true,
  // 답은 한 번만 전한다. 다시 보내면 이어서 뜬 같은 글의 창에 답할 수 있다
  "screen.dialog": false,
  // 여는 항목 누르기도 한 번 눌린 뒤 다시 보내면 바뀐 화면의 다른 것을 누를 수 있다
  "screen.entry": false,
  "screen.stream": false,
  "login.open": false,
  "login.reopen": false,
  "login.read": true,
  "login.site-display": false,
  "login.picture": true,
  "login.press": false,
  "login.keep": false,
  "login.fill": false,
  "login.auth": false,
  // 이미 제출했을 수 있다. 다시 보내면 같은 비밀번호를 두 번 낸다
  "secret.fill": false,
  "login.watch": false,
  "login.tabs": true,
  "login.resume": false,
  "login.clear": false,
  "login.close": false,
  // 이미 일반 탭으로 바꾼 뒤 다시 받으면 전용 창이 아니라고 거절한다
  "login.release": false,
  "login.marked": true,
  "cookies.clear": false,
  // 받은 파일은 지우기 전까지 그대로라 같은 조각을 다시 읽어도 된다. 지우기도 여러 번 받아도 같다
  "file.latest": true,
  "file.read": true,
  "file.remove": true,
  // 같은 조각을 다시 받으면 같은 자리에 다시 쓴다
  "file.put": true,
};

/** 실패 응답의 원인 code 와 HTTP 상태 코드다. */
export const ERROR_CODES = {
  invalid_login_request: 400,
  no_key: 503,
  bad_auth: 401,
  stale_request: 401,
  unknown_operation: 404,
  chromium_unreachable: 502,
  timeout: 504,
  internal: 500,
  blocked_site: 403,
  owned_site: 403,
  tab_in_use: 409,
  page_changed: 409,
  page_unreachable: 502,
  // 앞 화면이 보낸 이동이 아직 응답을 기다려 이번 동작은 아무것도 하지 못했다
  page_waiting: 504,
  navigation_retryable: 502,
  // 접속하지 못한 것이 아니라 다른 이동이나 파일 받기 때문에 이번 이동이 취소됐다
  navigation_canceled: 409,
  site_refused: 403,
  site_refused_screen: 403,
  tab_crashed: 409,
  dialog_open: 409,
  // 비서가 가리킨 창이 지금 열려 있지 않다. 답하지 않았다
  dialog_changed: 409,
  // 사람이 원격 화면으로 그 창의 탭을 보고 있다. 답하지 않았다
  dialog_watched: 409,
  secret_visible: 409,
  too_large: 413,
} as const;

export type ErrorCode = keyof typeof ERROR_CODES;

/** 서명 없이 답하는 원인이다. 맞는 열쇠가 없을 때의 답이라 Control Plane 이 판정에 쓰지 않는다. */
export const UNSIGNED_CODES: readonly ErrorCode[] = ["no_key", "bad_auth"];

/** 요청과 응답의 머리 이름이다. node 의 HTTP 서버가 소문자로 주므로 소문자로 둔다. */
export const HEADERS = {
  time: "x-fos-time",
  nonce: "x-fos-nonce",
  caller: "x-fos-caller",
  deadline: "x-fos-deadline",
  signature: "x-fos-signature",
} as const;

/** 부른 쪽이다. Control Plane 이 정하고 서명에 들어간다. */
export const CALLER =
  /^(?:tool|screen|login|system|plugin:[a-z0-9][a-z0-9._-]{0,63})$/;

/** 한 번만 쓰는 값의 모양이다. 길이를 묶어 기억이 커지지 않게 한다. */
export const NONCE = /^[A-Za-z0-9_-]{16,64}$/;

/** 요청 시각이 서비스의 시계와 이만큼 넘게 다르면 거절한다. */
export const CLOCK_SKEW_MS = 60_000;

/** 마감 시간의 상한이다. 이보다 긴 마감은 이 값으로 줄인다. */
export const MAX_DEADLINE_MS = 120_000;

/** 컨테이너 열쇠의 바이트 수다. 열쇠 파일은 이 길이의 base64 한 줄이다. */
export const KEY_BYTES = 32;

/** 서비스가 받는 포트다. 기준값의 다음 포트가 Chromium 의 loopback CDP 이고 그 다음 포트가 서비스다. */
export function servicePort(basePort: number): number {
  return basePort + 2;
}

/** 열쇠 파일의 글을 컨테이너 열쇠로 읽는다. 모양이 맞지 않으면 null 이다. */
export function parseKey(text: string): Buffer | null {
  const trimmed = text.trim();
  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(trimmed)) return null;
  const key = Buffer.from(trimmed, "base64");
  return key.length === KEY_BYTES ? key : null;
}

/** 컨테이너 열쇠에서 서명 열쇠를 만든다. */
export function authKey(containerKey: Buffer): Buffer {
  return createHmac("sha256", containerKey).update("auth").digest();
}

/** 컨테이너 열쇠에서 봉인 열쇠를 만든다. 6단계의 로그인 값 암호화가 쓴다. */
export function sealKey(containerKey: Buffer): Buffer {
  return createHmac("sha256", containerKey).update("seal").digest();
}

export function sha256Hex(body: Buffer | string): string {
  return createHash("sha256").update(body).digest("hex");
}

export interface RequestParts {
  method: string;
  path: string;
  caller: string;
  time: string;
  deadline: string;
  nonce: string;
  body: Buffer | string;
}

/** 요청 서명에 넣는 글이다. */
export function requestString(parts: RequestParts): string {
  return [
    "v1",
    parts.method,
    parts.path,
    parts.caller,
    parts.time,
    parts.deadline,
    parts.nonce,
    sha256Hex(parts.body),
  ].join("\n");
}

export function signRequest(key: Buffer, parts: RequestParts): string {
  return createHmac("sha256", key).update(requestString(parts)).digest("hex");
}

/** 응답 서명에 넣는 글이다. */
export function responseString(
  nonce: string,
  status: number,
  body: Buffer | string,
): string {
  return ["v1", nonce, String(status), sha256Hex(body)].join("\n");
}

export function signResponse(
  key: Buffer,
  nonce: string,
  status: number,
  body: Buffer | string,
): string {
  return createHmac("sha256", key)
    .update(responseString(nonce, status, body))
    .digest("hex");
}

/** 두 hex 서명이 같은지 시간을 고르게 들여 본다. */
export function sameSignature(expected: string, actual: string): boolean {
  if (!/^[0-9a-f]{64}$/.test(actual)) return false;
  return timingSafeEqual(
    Buffer.from(expected, "hex"),
    Buffer.from(actual, "hex"),
  );
}

// 화면 연결은 HTTP 동작 목록에 광고하되 upgrade 에서만 연다. deadlineMs 는 열기 이후의 수명이다.
export const STREAM_PATH = "/v1/screen.stream";
export const STREAM = {
  payload: 65536,
  inputBytes: 8192,
  queue: 128,
  resizeMs: 150,
  pollMs: 2000,
  retries: 3,
  dialogChars: 500,
  textChars: 500,
  urlChars: 2048,
  wheel: 2000,
  minSize: 320,
  maxWidth: 1600,
  maxHeight: 2000,
} as const;
export const KEYS = {
  Enter: 13,
  Backspace: 8,
  Tab: 9,
  Escape: 27,
  ArrowLeft: 37,
  ArrowUp: 38,
  ArrowRight: 39,
  ArrowDown: 40,
  Delete: 46,
  PageUp: 33,
  PageDown: 34,
  Home: 36,
  End: 35,
  Space: 32,
} as const;
export type ScreenInput =
  | {
      type: "mouse";
      action: "down" | "move" | "up";
      x: number;
      y: number;
      button?: "left";
    }
  | { type: "wheel"; x: number; y: number; deltaY: number }
  | { type: "scroll"; action: "top" | "bottom" }
  | { type: "key"; key: keyof typeof KEYS }
  | { type: "text"; text: string }
  | { type: "navigate"; url: string }
  | { type: "dialog"; action: "accept" | "dismiss" }
  | { type: "resize"; width: number; height: number }
  | { type: "back" | "reload" };
export type CloseReason = "timeout" | "replaced" | "stopped";
export const FRAME_PULL_VERSION = 1;
export type ScreenRequest =
  | { type: "open"; deadlineMs: number; framePull?: number }
  | { type: "nextFrame" }
  | { type: "tabs" }
  | { type: "input"; generation: number; seq: number; input: ScreenInput }
  // Control Plane 은 attached 마다 새 탭의 차지를 판정해 보내고, 이후 차지가 바뀔 때도 보낸다.
  | { type: "claim"; generation: number; claimed: boolean }
  | { type: "close"; reason: CloseReason };
export type ScreenEvent =
  | { type: "accepted"; framePull?: number }
  | {
      type: "attached" | "screen";
      generation: number;
      tabId: string;
      title: string;
      url: string;
      popup: boolean;
      openerTabIds: string[];
    }
  | {
      type: "frame";
      generation: number;
      data: string;
      width: number;
      height: number;
    }
  | {
      type: "dialog";
      generation: number;
      open: boolean;
      kind?: string;
      message?: string;
    }
  | { type: "ack"; seq: number; result: "done" | "discarded" | "failed" }
  | { type: "closed"; reason: CloseReason };
