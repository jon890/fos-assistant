import type { ContractData } from "@/lib/control-plane-contract";

/**
 * 「저장한 로그인」 의 서버 라우트와 화면 문구다. 계약은 `docs/features/browser/in-chat-login/design.md` 의 「PR2 목록 API」 가 갖는다.
 * 비밀번호는 응답에도 화면에도 없다.
 */

export type SavedLoginList = ContractData<
  "/api/v1/browser/saved-logins",
  "get"
>;
export type SavedLoginItem = SavedLoginList["items"][number];
export type SavedLoginHistory = SavedLoginItem["history"][number];
/** 줄을 펼쳤을 때 보일 설명이다. 계약은 `docs/features/connectors/connection-guide/design.md` 의 「계약」 이 갖는다. */
export type SavedLoginGuide = SavedLoginItem["guide"];
type SavedLoginMethod = NonNullable<SavedLoginItem["method"]>;

/** 화면에 보일 최근 기록 수다. 나머지는 서버가 90일 동안 갖는다. */
export const RECENT_HISTORY = 3;

export function fetchSavedLogins(): Promise<Response> {
  return fetch("/api/browser/saved-logins", { cache: "no-store" });
}

export type SavedLoginKind = SavedLoginItem["kind"];

/** 줄 하나의 주소다. 같은 사이트에 로그인 줄과 간편인증 줄이 함께 있을 수 있어 간편인증 줄은 `kind` 질의를 붙인다. 없으면 서버가 로그인 줄로 읽는다. */
function savedLoginUrl(site: string, kind: SavedLoginKind = "LOGIN"): string {
  const base = `/api/browser/saved-logins/${encodeURIComponent(site)}`;
  return kind === "LOGIN" ? base : `${base}?kind=${kind}`;
}

/** 줄을 가리키는 열쇠다. 같은 사이트의 로그인 줄과 간편인증 줄을 나눈다. */
export function savedLoginKey(item: { site: string; kind: SavedLoginKind }) {
  return `${item.kind}:${item.site}`;
}

/** `key` 줄의 설명만 바꾼 목록이다. 다른 줄과 칸은 그대로다. */
export function withGuide(
  list: SavedLoginList,
  key: string,
  guide: SavedLoginGuide,
): SavedLoginList {
  return {
    ...list,
    items: list.items.map((entry) =>
      savedLoginKey(entry) === key ? { ...entry, guide } : entry,
    ),
  };
}

/** 줄의 이름이다. 간편인증 줄은 「○○ 간편인증」 이다. */
export function savedLoginTitle(item: {
  siteName: string;
  kind: SavedLoginKind;
}): string {
  return item.kind === "SIMPLE_AUTH"
    ? `${item.siteName} 간편인증`
    : item.siteName;
}

export function setSavedLoginEnabled(
  site: string,
  enabled: boolean,
  kind: SavedLoginKind = "LOGIN",
): Promise<Response> {
  return fetch(savedLoginUrl(site, kind), {
    method: "PATCH",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ enabled }),
  });
}

/** 로그인 방식을 바꾸거나(단추 글, 또는 `"SITE"`) 지운다(`null`). 바뀐 목록이 온다. */
export function setSavedLoginMethod(
  site: string,
  method: string | null,
): Promise<Response> {
  return fetch(`/api/browser/saved-logins/${encodeURIComponent(site)}`, {
    method: "PATCH",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ method }),
  });
}

/** 간편 로그인 방식이 있는 줄의 방식이다. 사이트 아이디 방식이나 방식이 없으면 `null` 이다. */
export function providerMethod(
  item: SavedLoginItem,
): (SavedLoginMethod & { name: string; label: string }) | null {
  const method = item.method;
  if (!method || method.kind !== "PROVIDER" || !method.name || !method.label)
    return null;
  return { ...method, name: method.name, label: method.label };
}

/** 앱에 코드를 넣거나 QR 을 찍어 로그인한 줄의 방식 글이다. 그 밖에는 `null` 이다. 이런 줄에는 아이디와 비밀번호가 없을 수 있다. */
export function phoneMethodText(item: SavedLoginItem): string | null {
  if (item.method?.kind === "CODE") return "앱에 코드 넣기로 로그인";
  return item.method?.kind === "QR" ? "앱으로 QR 찍기로 로그인" : null;
}

export function deleteSavedLogin(
  site: string,
  kind: SavedLoginKind = "LOGIN",
): Promise<Response> {
  return fetch(savedLoginUrl(site, kind), {
    method: "DELETE",
  });
}

/** 저장한 값을 다시 확인해야 하는지 표시한다. */
export function savedLoginStatusView(item: SavedLoginItem): {
  label: string;
  variant: "success" | "warning";
} {
  // 저장한 값 없이 방식만 기억한 줄이다
  if (item.username === "" && phoneMethodText(item) !== null)
    return { label: "로그인 방식 기억함", variant: "success" };
  if (item.status === "RECHECK")
    return { label: "다시 확인 필요", variant: "warning" };
  // 그 값으로 로그인한 적이 없다. 자동 로그인에는 쓰고 한 번 되면 "로그인 저장됨" 이 된다
  if (item.status === "UNVERIFIED")
    return { label: "확인 안 됨", variant: "warning" };
  // 로그인을 저장했다는 뜻이다. 그 사이트의 일을 모두 할 수 있다고 읽히지 않게 저장한 사실만 말한다
  return { label: "로그인 저장됨", variant: "success" };
}

const KIND_TEXT: Record<string, string> = {
  SAVED: "저장했어요",
  REPLACED: "새 값으로 바꿨어요",
  DELETED: "지웠어요",
  USED: "다시 로그인에 썼어요",
  FAILED: "다시 로그인하지 못했어요",
  BLOCKED: "꺼내려는 것을 막았어요",
};

const RESULT_TEXT: Record<string, string> = {
  wrong_password: "비밀번호가 맞지 않음",
  wrong_unsure: "비밀번호 확인 안 됨",
  needs_human: "직접 확인 필요",
  timeout: "시간 초과",
  rate_limited: "시도 횟수 초과",
  not_login_page: "로그인 화면이 아님",
  unrelated_run: "상관없는 대화",
  // 이미 저장된 로그인 기록을 읽을 때 당시 사유를 표시한다.
  site_blocked: "막힌 사이트",
  method_missing: "같은 로그인 단추를 찾지 못함",
  judged_not_login: "로그인 화면이 아니라고 판단함",
  site_rejected: "사이트가 로그인을 받지 않음",
  silent_return: "안내 없이 로그인 화면으로 돌아옴",
};

/** 로그인 방식의 기록이다. 까닭 `method` 로 온다. */
const METHOD_TEXT: Record<string, string> = {
  SAVED: "로그인 방식을 기억했어요",
  REPLACED: "로그인 방식을 바꿨어요",
  DELETED: "로그인 방식을 지웠어요",
};

/** 간편인증 줄에서 로그인 줄과 다르게 쓰는 문구다. */
const SIMPLE_AUTH_KIND_TEXT: Record<string, string> = {
  USED: "간편인증 요청에 썼어요",
  FAILED: "간편인증을 요청하지 못했어요",
};

/** 기록 한 줄의 문구다. 여러 번이면 횟수를 붙인다. 모르는 종류는 그대로 보이지 않고 「기록」 으로 둔다. */
export function savedLoginHistoryText(
  entry: SavedLoginHistory,
  rowKind: SavedLoginKind = "LOGIN",
): string {
  const count = entry.count > 1 ? ` ${entry.count}번` : "";
  const method =
    entry.result === "method" ? METHOD_TEXT[entry.kind] : undefined;
  if (method) return `${method}${count}`;
  const kind =
    (rowKind === "SIMPLE_AUTH" ? SIMPLE_AUTH_KIND_TEXT[entry.kind] : null) ??
    KIND_TEXT[entry.kind] ??
    "기록";
  const result = entry.result ? RESULT_TEXT[entry.result] : undefined;
  return result ? `${kind}(${result})${count}` : `${kind}${count}`;
}
