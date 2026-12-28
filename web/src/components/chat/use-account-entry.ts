import { useEffect, useRef } from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { isPublicId } from "@/lib/conversation-id";
import { ACCOUNT_ENTRY_PARAM } from "@/lib/notification";
import type { FlowTarget } from "./todo-entry-focus";

/** 계좌 카드 목록을 읽은 상태다. */
export type AccountReads = {
  /** 목록의 답(실패 포함)을 받은 횟수다 */
  answers: number;
  /** 마지막 답이 성공했고 그 카드가 답을 기다리는가 */
  isOpen(cardId: string): boolean;
  reload(): void;
};

/**
 * 계좌 카드의 알림(`?account=<카드 번호>`)으로 들어온 대화 화면이 그 카드로 가게 한다. 진입 값은 바로 주소에서 지우고, 계좌 카드를 새로 읽은 뒤 그 카드가
 * 답을 기다릴 때만 간다. 이미 끝난 카드거나 목록을 읽지 못했으면 진입을 버린다. 찾기를 남겨 두면 나중에 화면이 옮겨진다.
 */
export function useAccountEntry(
  conversationId: string | null,
  { answers, isOpen, reload }: AccountReads,
  onEntry: (target: FlowTarget) => void,
) {
  const searchParams = useSearchParams();
  const value = searchParams.get(ACCOUNT_ENTRY_PARAM);
  const router = useRouter();
  const pathname = usePathname();
  /** 알림으로 들어온 대화와 카드, 그때까지 받은 답의 수다 */
  const entered = useRef<{
    conversationId: string;
    cardId: string;
    answers: number;
  } | null>(null);

  useEffect(() => {
    if (value === null || conversationId === null) return;
    const now = entered.current;
    if (
      isPublicId(value) &&
      (now?.conversationId !== conversationId || now.cardId !== value)
    ) {
      entered.current = { conversationId, cardId: value, answers };
      // 대화를 보는 중에 온 알림이면 있던 목록에 그 카드가 없을 수 있다
      reload();
    }
    // 경로는 그대로라 대화 화면이 다시 만들어지지 않는다. 다른 검색어는 둔다.
    const rest = new URLSearchParams(searchParams.toString());
    rest.delete(ACCOUNT_ENTRY_PARAM);
    const query = rest.toString();
    router.replace(query ? `${pathname}?${query}` : pathname);
  }, [value, conversationId, answers, reload, router, pathname, searchParams]);

  useEffect(() => {
    const now = entered.current;
    if (now === null) return;
    if (now.conversationId !== conversationId) {
      entered.current = null;
      return;
    }
    // 진입 값이 지워지기 전에 버리면 같은 알림을 다시 처리한다
    if (value !== null || answers <= now.answers) return;
    entered.current = null;
    if (isOpen(now.cardId)) onEntry({ account: now.cardId });
  }, [value, conversationId, answers, isOpen, onEntry]);
}
