"use client";

import { useEffect, useRef, type Dispatch, type SetStateAction } from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import {
  HANDOFF_ENTRY_OPEN,
  HANDOFF_ENTRY_PARAM,
  handoffEntry,
  TODO_ENTRY_PARAM,
} from "@/lib/notification";
import type { SidePanelTarget } from "./conversation-session-types";
import type { TodoTab } from "./todo-panel";

/**
 * 옆 패널 「맡긴 일」 탭을 여닫는 규칙이다. `useConversationTodo` 가 부른다.
 *
 * <p>주소의 `todo=open`(승인 알림 진입)이 오면 이 대화의 승인 줄과 다른 대화에서 기다리는 것을 처음 성공해 읽은 뒤(`ready`) 다른 대화에서 기다리는 것이 있을 때(`entryContent`) 탭을 연다. 이 대화의 승인은 대화 흐름에 보인다. 탭을 보는 중에 보일 것이 모두
 * 사라지면 빈 패널이 대화를 덮지 않게 닫는다. 보관함 대화의 넘기기 알림(`handoff=<다른 대화 번호>`)도 그 넘기기가 보이는 이 탭으로
 * 같이 연다. 돌려주는 함수는 탭을 바꾼다.
 */
export function useTodoPanelControl({
  conversationId,
  ready,
  hasContent,
  entryContent,
  onEntryInFlow,
  openTodo,
  setPanelTarget,
}: {
  conversationId: string | null;
  ready: boolean;
  hasContent: boolean;
  /** 알림 진입이 패널을 열 만한 것이 있는가. 이 대화의 승인은 대화 흐름에 보이므로 다른 대화에서 기다리는 것만 본다 */
  entryContent: boolean;
  /** 알림 진입이 패널을 열지 않을 때 부른다. 대화 흐름의 승인 카드로 간다 */
  onEntryInFlow?: () => void;
  openTodo: () => void;
  setPanelTarget: Dispatch<SetStateAction<SidePanelTarget | null>>;
}): (tab: TodoTab) => void {
  const searchParams = useSearchParams();
  const todoEntry = searchParams.get(TODO_ENTRY_PARAM) === HANDOFF_ENTRY_OPEN;
  const elsewhereHandoff =
    handoffEntry(searchParams.get(HANDOFF_ENTRY_PARAM), conversationId) ===
    "elsewhere";
  const entry = todoEntry || elsewhereHandoff;
  const router = useRouter();
  const pathname = usePathname();

  useEffect(() => {
    if (!entry || !ready) return;
    if (entryContent) openTodo();
    // 이 대화의 승인 카드는 대화 흐름에 있다. 그린 뒤 그 카드로 간다.
    else if (onEntryInFlow) window.requestAnimationFrame(onEntryInFlow);
    // 경로는 그대로라 대화 화면이 다시 만들어지지 않는다. 다른 검색어는 둔다.
    const rest = new URLSearchParams(searchParams.toString());
    rest.delete(TODO_ENTRY_PARAM);
    if (elsewhereHandoff) rest.delete(HANDOFF_ENTRY_PARAM);
    const query = rest.toString();
    router.replace(query ? `${pathname}?${query}` : pathname);
  }, [
    entry,
    elsewhereHandoff,
    ready,
    entryContent,
    onEntryInFlow,
    openTodo,
    router,
    pathname,
    searchParams,
  ]);

  const hadContent = useRef(hasContent);
  useEffect(() => {
    const had = hadContent.current;
    hadContent.current = hasContent;
    if (!had || hasContent) return;
    setPanelTarget((previous) =>
      previous?.kind === "todo" && previous.tab === "todo" ? null : previous,
    );
  }, [hasContent, setPanelTarget]);

  return (tab: TodoTab) =>
    setPanelTarget((previous) => {
      if (previous?.kind !== "todo") return previous;
      if (tab === "browser")
        return previous.handoff
          ? { kind: "todo", tab: "browser", handoff: previous.handoff }
          : previous;
      return { kind: "todo", tab: "todo", handoff: previous.handoff };
    });
}
