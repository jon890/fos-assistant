import type { components } from "@fos/shared/contracts/control-plane";
/** 관리자 용량의 공간 하나다. `name` 은 사용자나 에이전트 이름이고 찾지 못하면 빈 값이다. `partial` 은 일부만 셌는지다. */
export type WorkspaceSpaceUsage = components["schemas"]["AdminSpaceView"];

/** `GET /api/admin/workspaces` 의 응답이다. 파일 이름과 경로는 담지 않는다. */
export type WorkspaceUsageReport = components["schemas"]["AdminUsageView"];

/** 관리자. 실행 공간마다 용량을 읽는다. */
export function fetchWorkspaceUsage(): Promise<Response> {
  return fetch("/api/admin/workspaces", { cache: "no-store" });
}
