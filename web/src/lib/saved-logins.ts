/**
 * 「저장한 로그인」 의 서버 라우트와 화면 문구다. 계약은 `docs/features/browser/in-chat-login/design.md` 의 「PR2 목록 API」 가 갖는다.
 * 비밀번호는 응답에도 화면에도 없다.
 */

export type SavedLoginStatus = "READY" | "RECHECK";

/** 기록 한 항목이다. 같은 날 같은 종류와 까닭의 사건은 `count` 로 묶여 온다. */
export type SavedLoginHistory = {
  day: string;
  kind: string;
  result: string | null;
  count: number;
  lastAt: string;
};

export type SavedLoginItem = {
  site: string;
  siteName: string;
  username: string;
  savedAt: string;
  lastUsedAt: string | null;
  status: SavedLoginStatus;
  blocked: boolean;
  enabled: boolean;
  history: SavedLoginHistory[];
};

export type DeletedSavedLogin = {
  site: string;
  siteName: string;
  enabled: boolean;
  history: SavedLoginHistory[];
};

export type SavedLoginList = {
  available: boolean;
  items: SavedLoginItem[];
  deleted: DeletedSavedLogin[];
};

/** 화면에 보일 최근 기록 수다. 나머지는 서버가 90일 동안 갖는다. */
export const RECENT_HISTORY = 3;

export function fetchSavedLogins(): Promise<Response> {
  return fetch("/api/browser/saved-logins", { cache: "no-store" });
}

export function setSavedLoginEnabled(
  site: string,
  enabled: boolean,
): Promise<Response> {
  return fetch(`/api/browser/saved-logins/${encodeURIComponent(site)}`, {
    method: "PATCH",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ enabled }),
  });
}

export function deleteSavedLogin(site: string): Promise<Response> {
  return fetch(`/api/browser/saved-logins/${encodeURIComponent(site)}`, {
    method: "DELETE",
  });
}

/** 상태 표시다. 막힌 사이트가 다시 확인 필요보다 먼저다. 막힌 동안은 값을 쓰지 않기 때문이다. */
export function savedLoginStatusView(item: SavedLoginItem): {
  label: string;
  variant: "success" | "warning" | "destructive";
} {
  if (item.blocked) return { label: "막힌 사이트", variant: "destructive" };
  if (item.status === "RECHECK")
    return { label: "다시 확인 필요", variant: "warning" };
  return { label: "쓸 수 있음", variant: "success" };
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
  site_blocked: "막힌 사이트",
};

/** 기록 한 줄의 문구다. 여러 번이면 횟수를 붙인다. 모르는 종류는 그대로 보이지 않고 「기록」 으로 둔다. */
export function savedLoginHistoryText(entry: SavedLoginHistory): string {
  const kind = KIND_TEXT[entry.kind] ?? "기록";
  const result = entry.result ? RESULT_TEXT[entry.result] : undefined;
  const count = entry.count > 1 ? ` ${entry.count}번` : "";
  return result ? `${kind}(${result})${count}` : `${kind}${count}`;
}
