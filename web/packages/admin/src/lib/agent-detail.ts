import type { AdminAgent, AgentToolsView } from "@fos/shared/lib/agent.ts";
import type { ControlPlaneResult } from "@fos/shared/lib/control-plane-result.ts";
import type { SkillListView } from "@fos/shared/lib/skill.ts";

/** 관리자 경로에서만 목록과 숨긴 도구까지 읽는다. 토큰과 로그인 처리는 앱이 맡는다. */
export function readAdminAgentDetail(
  call: <T>(path: string) => Promise<ControlPlaneResult<T>>,
  code: string,
) {
  return Promise.all([
    call<AdminAgent[]>("/api/v1/admin/agents"),
    call<AgentToolsView>(`/api/v1/admin/agents/${code}/tools`),
    call<SkillListView>(`/api/v1/admin/agents/${code}/skills`),
  ]);
}
