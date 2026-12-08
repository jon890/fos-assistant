/**
 * 기본 대화에서 보이는 다른 대화의 기다리는 것이다(single-chat-ui design 「위 막대 한 줄(PR1)」). 맡긴 일 카드 응답의 `elsewhere` 칸을 읽는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import { isConversationId } from "./conversation-id.ts";

/** 다른 대화 하나에서 사람을 기다리는 승인과 넘기기의 수다. 제목은 모델이 지은 글일 수 있어 평문으로만 그린다 */
export type ElsewhereWaiting = {
  conversationId: string;
  title: string;
  approvals: number;
  handoffs: number;
};

/** 줄 하나를 계약대로 읽는다. 모양이 틀리면 null 이다 */
export function safeElsewhere(value: unknown): ElsewhereWaiting | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { conversationId, title, approvals, handoffs } = value as Record<
    string,
    unknown
  >;
  const count = (n: unknown) => Number.isInteger(n) && (n as number) >= 0;
  if (
    typeof conversationId !== "string" ||
    !isConversationId(conversationId) ||
    typeof title !== "string" ||
    !count(approvals) ||
    !count(handoffs)
  )
    return null;
  return {
    conversationId,
    title,
    approvals: approvals as number,
    handoffs: handoffs as number,
  };
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 다른 대화의 기다림 칸을 모두 받는지 타입 검사가 본다 */
export const ELSEWHERE_WAITING_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["ElsewhereWaiting"], ElsewhereWaiting>,
] = [{}];
