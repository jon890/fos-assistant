import type { AgentConnectionBlock } from "./agent-connection.ts";

export const AGENT_CONNECTION_BLOCK_MESSAGES: Record<
  AgentConnectionBlock,
  string
> = {
  AGENT_NOT_PRIVATE: "비공개 에이전트에만 붙일 수 있어요.",
  PRIMARY_AGENT:
    "비서에는 연결을 붙이지 않아요. 연결은 전문 에이전트에 붙이고 비서가 맡겨요. 이미 붙은 연결은 뗄 수 있어요.",
};

export function isAgentConnectionBlock(
  value: string,
): value is AgentConnectionBlock {
  return Object.hasOwn(AGENT_CONNECTION_BLOCK_MESSAGES, value);
}
