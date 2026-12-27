import { useEffect, useRef } from "react";
import { useSearchParams } from "next/navigation";
import { HANDOFF_ENTRY_PARAM, handoffEntry } from "@/lib/notification";
import type { FlowTarget } from "./todo-entry-focus";

/** 계좌 카드 목록을 읽은 상태다. */
export type AccountReads = {
  /** 목록의 답(실패 포함)을 받은 횟수다 */
  answers: number;
  /** 마지막 답이 성공했고 답을 기다리는 카드가 있는가 */
  open: boolean;
  reload(): void;
};

/**
 * 계좌 카드의 알림으로 들어온 대화 화면이 그 카드로 가게 한다. 서버는 계좌 카드도 넘기기와 같은 알림으로 보내고, 알림에는 대화 번호만 있어 어느 카드인지는
 * 모른다. 그래서 `useConversationHandoffs` 가 진입 값을 처리해 주소에서 지우고 계좌 카드를 새로 읽은 뒤, 열린 넘기기가 없고 답을 기다리는 계좌 카드가 있을
 * 때만 그 카드로 간다. 이미 끝난 알림이거나 목록을 읽지 못했으면 진입을 버린다. 찾기를 남겨 두면 나중에 뜬 카드로 화면이 옮겨진다.
 */
export function useAccountEntry(
  conversationId: string | null,
  /** 이 대화에 열린 넘기기가 있는가 */
  handoffOpen: boolean,
  { answers, open, reload }: AccountReads,
  onEntry: (target: FlowTarget) => void,
) {
  const entry =
    handoffEntry(useSearchParams().get(HANDOFF_ENTRY_PARAM), conversationId) ===
    "here";
  /** 알림으로 들어온 대화와, 그때까지 받은 답의 수다 */
  const entered = useRef<{ conversationId: string; answers: number } | null>(
    null,
  );

  useEffect(() => {
    if (
      conversationId === null ||
      entered.current?.conversationId !== conversationId
    )
      entered.current = null;
    if (entry && conversationId !== null) {
      if (entered.current !== null) return;
      entered.current = { conversationId, answers };
      // 대화를 보는 중에 온 알림이면 있던 목록에 그 카드가 없을 수 있다
      reload();
      return;
    }
    if (entered.current === null || answers <= entered.current.answers) return;
    entered.current = null;
    if (open && !handoffOpen) onEntry({ account: "newest" });
  }, [entry, conversationId, handoffOpen, answers, open, reload, onEntry]);
}
