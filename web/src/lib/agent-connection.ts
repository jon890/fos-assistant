import {
  bindingStateLabel,
  connectionCall,
  type BindingStatus,
  type ConnectionStatus,
} from "@/lib/connection";
import type { SkippedSkill } from "@/lib/skipped-skill";

/**
 * 에이전트 상세의 「이 에이전트가 쓰는 연결」 한 줄이다.
 * `status` 는 붙어 있지 않으면 null 이다. `toolCount` 는 플러그인이 선언한 도구 수이고 `skills` 는 붙이면 설치할 수 있는 스킬
 * 이름(에이전트용 스킬 포함)이다. `skippedSkills` 는 마지막 설치가 이 에이전트에 설치하지 못한 에이전트용 스킬이고 붙어 있지 않으면 비어 있다.
 */
export type AgentConnectionView = {
  connectorId: string;
  title: string;
  connectionStatus: ConnectionStatus;
  bound: boolean;
  status: BindingStatus | null;
  restartRequired: boolean;
  /** 자동 반영이 실패했다. 관리자가 다시 확인하기 전에는 바뀌지 않는다. */
  applyFailed: boolean;
  toolCount: number;
  skills: string[];
  skippedSkills: SkippedSkill[];
};

/** 붙일 수 없는 에이전트의 까닭이다. 연결은 비공개 에이전트에만 붙인다. */
/** 붙일 수 없는 까닭이다. 기본 비서는 연결을 붙이지 않고 떼기만 한다(docs/features/chat/assistant-hub/spec.md 의 REQ9). */
export type AgentConnectionBlock = "AGENT_NOT_PRIVATE" | "PRIMARY_AGENT";

export type AgentConnectionsList = {
  connections: AgentConnectionView[];
  blockedReason: AgentConnectionBlock | null;
};

/**
 * 셸이나 파일에 닿는 도구다. 실행 공간 격리를 적용하지 않은 profile 에서 켜면 붙인 연결의 비밀값을 읽고 연결 도구의 승인 없이 그
 * 서비스를 부를 수 있다. 격리한 profile 에서도 읽은 내용을 인터넷으로 보낼 수 있다(ADR-086).
 */
export const SHELL_OR_FILE_TOOLSETS = ["terminal", "file", "code_execution"];

/** 도구 확인 창이 셸, 파일, 코드 실행 도구를 켤 때 보이는 설명이다. 연결 완료 안내의 셸 경고도 같은 문구를 쓴다. */
export const SHELL_TOOL_RISK_MESSAGE =
  "안전하게 분리되지 않은 에이전트는 다른 사용자의 파일과 서버 설정에 접근할 수 있어요. 분리된 에이전트도 허용된 파일과 서비스를 이용하고 파일이나 읽은 내용을 인터넷으로 보낼 수 있어요.";

/** 연결이 붙은 에이전트에 셸이나 파일 도구를 켤 때 덧붙이는 위험이다. */
export const CONNECTION_RISK_MESSAGE =
  "안전하게 분리되지 않은 에이전트는 연결 정보를 읽고 승인 없이 서비스를 이용할 수 있어요. 분리된 에이전트도 읽은 내용을 인터넷으로 보낼 수 있어요.";

export function hasShellOrFileTool(enabled: readonly string[]): boolean {
  return enabled.some((name) => SHELL_OR_FILE_TOOLSETS.includes(name));
}

/** 줄의 상태를 화면 말로 바꾼다. 붙었지만 아직 쓸 수 있다고 확인되지 않았으면 붙이는 중이고, 자동 반영이 실패했으면 반영 실패다. */
export function agentConnectionLabel(view: AgentConnectionView): string {
  if (!view.bound) return "붙지 않음";
  return bindingStateLabel(view);
}

export const listAgentConnections = (code: string) =>
  connectionCall<AgentConnectionsList>(`/api/agents/${code}/connections`);

export const bindAgentConnection = (code: string, connectorId: string) =>
  connectionCall<AgentConnectionView>(
    `/api/agents/${code}/connections/${connectorId}`,
    { method: "PUT" },
  );

export const unbindAgentConnection = (code: string, connectorId: string) =>
  connectionCall<null>(`/api/agents/${code}/connections/${connectorId}`, {
    method: "DELETE",
  });
