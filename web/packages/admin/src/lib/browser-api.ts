import type { components } from "@fos/shared/contracts/control-plane";

export type AdminBrowser = components["schemas"]["AdminBrowserView"];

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
