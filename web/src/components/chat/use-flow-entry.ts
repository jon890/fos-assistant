"use client";

import { useEffect } from "react";
import { isPublicId } from "@/lib/conversation-id";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import {
  HANDOFF_ENTRY_OPEN,
  HANDOFF_ENTRY_PARAM,
  handoffEntry,
  TODO_ENTRY_PARAM,
} from "@/lib/notification";
import type { FlowTarget } from "./todo-entry-focus";

/**
 * 승인 알림과 보관함 대화의 넘기기 알림으로 들어온 대화 화면이 대화 흐름의 카드로 가게 한다. `useConversationTodo` 가 부른다.
 *
 * <p>주소의 `todo=open`(승인 알림 진입)이 오면 이 대화의 승인 줄과 다른 대화에서 기다리는 것을 처음 성공해 읽은 뒤(`ready`)
 * 대화 흐름의 맨 위 카드로 간다(chat-flow-only spec REQ5). `todo=<점검 대화 번호>` 는 그 대화의 「다른 대화에서 기다리는 것」 줄로 간다.
 * 보관함 대화의 넘기기 알림(`handoff=<다른 대화 번호>`)도 같다. 기본 대화의 그 줄이 그 넘기기를 가리킨다. 이 대화의 넘기기 알림은
 * `useConversationHandoffs` 가 맡는다. 처리한 진입 값은 주소에서 지운다.
 */
export function useFlowEntry({
  conversationId,
  ready,
  onEntry,
}: {
  conversationId: string | null;
  ready: boolean;
  /** 지정한 대화 줄로 간다. 번호가 없으면 맨 위 카드로 간다 */
  onEntry: (target?: FlowTarget) => void;
}) {
  const searchParams = useSearchParams();
  const value = searchParams.get(TODO_ENTRY_PARAM);
  const target = value !== null && isPublicId(value) ? value : undefined;
  const approvalEntry = value === HANDOFF_ENTRY_OPEN || target !== undefined;
  const elsewhereHandoff =
    handoffEntry(searchParams.get(HANDOFF_ENTRY_PARAM), conversationId) ===
    "elsewhere";
  const entry = approvalEntry || elsewhereHandoff;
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
}
