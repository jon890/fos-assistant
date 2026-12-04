import type { ModelTierCode } from "@/lib/model-tiers";

export type Conversation = {
  id: string;
  title: string;
  agentCode: string | null;
  agentName: string | null;
  /** 대화의 에이전트 아이콘과 색. 지운 에이전트와 고르지 않은 에이전트는 null 이다 */
  agentIcon?: string | null;
  agentColor?: string | null;
  updatedAt: string;
  /** 칸을 고른 대화는 `TIER` 다. 고르지 않은 대화는 null 이고 사용자 기본 칸, 그룹 기본 칸 차례로 돈다. */
  modelSelectionMode?: "TIER" | null;
  modelTier?: ModelTierCode | null;
  purpose: "CHAT" | "CHECK" | "CHECK_RUN" | "ROOM";
  /** 예약 작업이 만든 대화면 그 작업이다. 아니면 null 이다 */
  taskId: string | null;
  /**
   * 사람이 이어 쓸 수 있는 대화다. 대화의 에이전트가 기본 비서가 아니면 거짓이다(docs/features/chat/assistant-hub/spec.md 의 REQ5).
   * 기본 비서 변경 뒤 응답에 거짓이 올 수 있다.
   */
  writable?: boolean;
  taskTitle: string | null;
};

export function requestConversation(id: string): Promise<Response> {
  return fetch(`/api/chat/conversations/${id}`, { cache: "no-store" });
}
