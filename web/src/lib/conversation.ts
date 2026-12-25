import type { components } from "@/lib/contracts/generated/control-plane";

/**
 * 대화 한 줄이다. `ChatDtos.ConversationView` 를 그대로 받는다.
 *
 * <p>칸을 고르지 않은 대화는 `modelSelectionMode` 와 `modelTier` 가 null 이고 사용자 기본, 그룹 기본 차례로 범주와 칸을 정한다.
 * `writable` 이 거짓이면 대화의 에이전트가 기본 비서가 아니라 이어 쓸 수 없다(docs/features/chat/assistant-hub/spec.md 의 REQ5).
 */
export type Conversation = components["schemas"]["ConversationView"];

export function requestConversation(id: string): Promise<Response> {
  return fetch(`/api/chat/conversations/${id}`, { cache: "no-store" });
}
