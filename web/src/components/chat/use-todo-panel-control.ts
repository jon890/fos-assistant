"use client";

import { useEffect, useRef, type Dispatch, type SetStateAction } from "react";
import { isPublicId } from "@/lib/conversation-id";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import {
  HANDOFF_ENTRY_OPEN,
  HANDOFF_ENTRY_PARAM,
  handoffEntry,
  TODO_ENTRY_PARAM,
} from "@/lib/notification";
import type { SidePanelTarget } from "./conversation-session-types";
import type { TodoTab } from "./todo-panel";
import type { FlowTarget } from "./todo-entry-focus";

/**
 * 옆 패널 「할 일」 탭을 여닫는 규칙이다. `useConversationTodo` 가 부른다.
 *
 * <p>주소의 `todo=open`(승인 알림 진입)이 오면 이 대화의 승인 줄과 다른 대화에서 기다리는 것을 처음 성공해 읽은 뒤(`ready`) 패널을 열지 않고
 * 대화 흐름의 카드로 간다(`onEntry`, chat-flow-only spec REQ5). 보관함 대화의 넘기기 알림(`handoff=<다른 대화 번호>`)도 같다. 기본 대화의
 * 「다른 대화에서 기다리는 것」 줄이 그 넘기기를 가리킨다. 탭을 보는 중에 보일 것이 모두 사라지면 빈 패널이 대화를 덮지 않게 닫는다.
 * 돌려주는 함수는 탭을 바꾼다.
 */
export function useTodoPanelControl({
  conversationId,
  ready,
  hasContent,
  onEntry,
  setPanelTarget,
}: {
  conversationId: string | null;
  ready: boolean;
  hasContent: boolean;
  /** 지정한 점검의 카드로 간다. 번호가 없으면 맨 위 카드로 간다 */
  onEntry: (target?: FlowTarget) => void;
  setPanelTarget: Dispatch<SetStateAction<SidePanelTarget | null>>;
}): (tab: TodoTab) => void {
  const searchParams = useSearchParams();
  const value = searchParams.get(TODO_ENTRY_PARAM);
  const target = value !== null && isPublicId(value) ? value : undefined;
  const todoEntry = value === HANDOFF_ENTRY_OPEN || target !== undefined;
  const elsewhereHandoff =
    handoffEntry(searchParams.get(HANDOFF_ENTRY_PARAM), conversationId) ===
    "elsewhere";
  const entry = todoEntry || elsewhereHandoff;
  const router = useRouter();
  const pathname = usePathname();

  useEffect(() => {
    if (!entry || !ready) return;
    onEntry(target === undefined ? undefined : { elsewhere: target });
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
    onEntry,
    router,
    pathname,
    searchParams,
    target,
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
