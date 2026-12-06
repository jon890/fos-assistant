import type { BrowserStatus } from "@fos/shared/lib/browser-api.ts";

export type AdminBrowser = {
  id: number;
  userId: number;
  userName: string;
  status: BrowserStatus;
  lastError: string | null;
  startedAt: string | null;
  lastActiveAt: string | null;
};

export function fetchAdminBrowsers(): Promise<Response> {
  return fetch("/api/admin/browsers", { cache: "no-store" });
}

export function adminBrowserAction(
  id: number,
  action: "stop" | "delete",
): Promise<Response> {
  return action === "stop"
    ? fetch(`/api/admin/browsers/${id}/stop`, { method: "POST" })
    : fetch(`/api/admin/browsers/${id}`, { method: "DELETE" });
}

/** 관리자. 그룹 전체의 에이전트 브라우저 조작 스위치다. 응답은 `{ enabled }` 다. */
export function fetchAdminAgentControl(): Promise<Response> {
  return fetch("/api/admin/browsers/agent-control", { cache: "no-store" });
}

/** 관리자. 그룹 전체 스위치를 바꾼다. 끄면 켜 둔 사용자도 다음 호출부터 쓰지 못한다. */
export function setAdminAgentControl(enabled: boolean): Promise<Response> {
  return fetch("/api/admin/browsers/agent-control", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ enabled }),
  });
}

/**
 * `sites` 는 그룹이 막는 사이트다. `defaults` 는 이전 서버 응답과 호환하는 칸이며 새 서버는 빈 목록을 돌려준다.
 * `readable` 이 거짓이면 저장한 목록을 읽지 못해 모든 사이트를 막는 중이다. 다시 저장하면 풀린다.
 */
export type BlockedSites = {
  defaults: string[];
  sites: string[];
  readable: boolean;
};

/** 관리자. 그룹이 막는 사이트 목록이다. 응답은 `BlockedSites` 다. */
export function fetchAdminBlockedSites(): Promise<Response> {
  return fetch("/api/admin/browsers/blocked-sites", { cache: "no-store" });
}

/** 관리자. 그룹이 더한 목록을 통째로 바꾼다. 호스트 이름이 아닌 항목이 있으면 아무것도 바꾸지 않고 400 이다. */
export function setAdminBlockedSites(sites: string[]): Promise<Response> {
  return fetch("/api/admin/browsers/blocked-sites", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ sites }),
  });
}
