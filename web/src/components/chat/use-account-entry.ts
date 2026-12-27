import { useEffect, useRef } from "react";
import { useSearchParams } from "next/navigation";
import { HANDOFF_ENTRY_PARAM, handoffEntry } from "@/lib/notification";
import type { FlowTarget } from "./todo-entry-focus";

/**
 * 계좌 카드의 알림으로 들어온 대화 화면이 그 카드로 가게 한다. 서버는 계좌 카드도 넘기기와 같은 알림으로 보내고, 알림에는 대화 번호만 있어 어느 카드인지는
 * 모른다. 그래서 `useConversationHandoffs` 가 진입 값을 처리해 주소에서 지운 뒤 열린 넘기기가 없을 때만 계좌 카드로 간다.
 */
export function useAccountEntry(
  conversationId: string | null,
  /** 이 대화에 열린 넘기기가 있는가 */
  handoffOpen: boolean,
  onEntry: (target: FlowTarget) => void,
) {
  const entry =
    handoffEntry(useSearchParams().get(HANDOFF_ENTRY_PARAM), conversationId) ===
    "here";
  /** 알림으로 들어온 대화다. 진입 값이 지워진 뒤에 처리하려고 기억한다 */
  const entered = useRef<string | null>(null);

  useEffect(() => {
    if (entry) {
      entered.current = conversationId;
      return;
    }
    const here = entered.current !== null && entered.current === conversationId;
    entered.current = null;
    if (here && !handoffOpen) onEntry({ account: "newest" });
  }, [entry, conversationId, handoffOpen, onEntry]);
}
