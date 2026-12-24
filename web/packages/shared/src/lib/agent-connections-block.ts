import type { AgentConnectionBlock } from "./agent-connection.ts";

export const AGENT_CONNECTION_BLOCK_MESSAGES: Record<
  AgentConnectionBlock,
  string
> = {
  AGENT_NOT_PRIVATE: "비공개 에이전트에만 붙일 수 있어요.",
  PRIMARY_AGENT:
    "연결한 서비스는 비서가 바로 써요. 그만 쓰려면 연결을 끊어 주세요.",
};

export function isAgentConnectionBlock(
  value: string,
): value is AgentConnectionBlock {
  return Object.hasOwn(AGENT_CONNECTION_BLOCK_MESSAGES, value);
}
