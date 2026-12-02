"use client";

import {
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type RefObject,
} from "react";
import type { EdgeCursor } from "@/lib/message-pages";
import type { Turn } from "./message-types";
import type { MessagePaging } from "./use-message-pages";
import { jumpToMessage } from "./use-reply-target";

type Options = {
  scrollRef: RefObject<HTMLDivElement | null>;
  contentRef: RefObject<HTMLDivElement | null>;
  conversationId: string | null;
  loading: boolean;
  sending: boolean;
  streamedAnswer: boolean;
  /** 끝부분 신호다. 이것이 바뀔 때만 맨 아래를 따라가거나 「새 메시지」 단추를 켠다 */
  tailVersion: string;
  turns: Turn[];
  paging: MessagePaging;
  jumpTarget: number | null;
  onVersionChange(slotId: number, index: number): void;
};

/** 화면 맨 위에 걸친 메시지와 스크롤 상자 위쪽에서 그 메시지까지의 거리다. */
type Anchor = { id: string; offset: number };

/** 감시 요소의 `data-page-edge` 값을 커서로 읽는다. */
function cursorOf(value: string | undefined): EdgeCursor | null {
  const match = /^(before|after):(\d+)$/.exec(value ?? "");
  if (!match) return null;
  return match[1] === "before"
    ? { before: Number(match[2]) }
    : { after: Number(match[2]) };
}

/**
 * 메시지 목록의 스크롤을 맡는다. 맨 아래 따라가기와 「새 메시지」 단추, 앞에 붙이거나 구간을 채운 뒤 읽던 위치 유지,
 * 맨 위와 빈 구간 끝의 감시 요소, 그린 뒤 원문으로 옮기기다(chat-paging 설계 「스크롤」).
 *
 * <p>위치는 직접 맞춘다. iOS Safari 가 `overflow-anchor` 를 지원하지 않는다. 화면 맨 위에 걸친 메시지의 거리를
 * 스크롤할 때마다 적어 두고, 받은 줄이 바뀌어 그린 직후 같은 거리로 `scrollTop` 을 맞춘다.
 */
export function usePageAnchors({
  scrollRef,
  contentRef,
  conversationId,
  loading,
  sending,
  streamedAnswer,
  tailVersion,
  turns,
  paging,
  jumpTarget,
  onVersionChange,
}: Options) {
  const shouldFollow = useRef(true);
  const anchor = useRef<Anchor | null>(null);
  const [hasNewMessage, setHasNewMessage] = useState(false);
  // 대화가 바뀌면 그리는 중에 「새 메시지」 표시를 지운다.
  const [seenConversationId, setSeenConversationId] = useState(conversationId);
  if (seenConversationId !== conversationId) {
    setSeenConversationId(conversationId);
    setHasNewMessage(false);
  }

  const remember = () => {
    const element = scrollRef.current;
    const content = contentRef.current;
    if (!element || !content) return;
    const top = element.getBoundingClientRect().top;
    for (const line of content.querySelectorAll<HTMLElement>(
      "[data-message-id]",
    )) {
      const rect = line.getBoundingClientRect();
      if (rect.bottom > top) {
        anchor.current = {
          id: line.dataset.messageId ?? "",
          offset: rect.top - top,
        };
        return;
      }
    }
    anchor.current = null;
  };

  // 아래 스크롤 맞춤보다 먼저 돌아야 바뀐 대화의 첫 그림부터 맨 아래를 따라간다.
  useLayoutEffect(() => {
    shouldFollow.current = true;
  }, [conversationId]);
  useLayoutEffect(() => {
    const element = scrollRef.current;
    if (!element || loading) return;
    if (shouldFollow.current) {
      element.scrollTop = element.scrollHeight;
      setHasNewMessage(false);
    } else {
      setHasNewMessage(true);
    }
  }, [tailVersion, loading]);
  // 앞선 기록을 붙이거나 구간을 채우면 읽던 메시지를 같은 자리에 둔다. 맨 아래를 따라가는 중이면 맨 아래에 둔다.
  useLayoutEffect(() => {
    const element = scrollRef.current;
    if (!element || loading) return;
    if (shouldFollow.current) {
      element.scrollTop = element.scrollHeight;
    } else if (anchor.current) {
      const line = contentRef.current?.querySelector<HTMLElement>(
        `[data-message-id="${anchor.current.id}"]`,
      );
      if (line) {
        const offset =
          line.getBoundingClientRect().top -
          element.getBoundingClientRect().top;
        element.scrollTop += offset - anchor.current.offset;
      }
    }
    remember();
  }, [turns, loading, paging.pages]);
  // 답을 풀어 그리는 동안 실제 높이는 뒤늦게 늘어난다. 끝난 답의 작업 과정을 펼친 것은 따라가지 않는다.
  useLayoutEffect(() => {
    const element = scrollRef.current;
    const content = contentRef.current;
    if (!element || !content || loading || (!sending && !streamedAnswer))
      return;
    const observer = new ResizeObserver(() => {
      if (shouldFollow.current) element.scrollTop = element.scrollHeight;
    });
    observer.observe(content);
    observer.observe(element);
    return () => observer.disconnect();
  }, [loading, sending, streamedAnswer]);
  // 받지 않은 원문을 연 뒤에도 그 줄을 그린 다음에 옮긴다.
  useLayoutEffect(() => {
    if (jumpTarget === null) return;
    if (!turns.some((turn) => turn.id === jumpTarget)) return;
    paging.jumpTo(null);
    jumpToMessage(
      jumpTarget,
      turns,
      onVersionChange,
      contentRef.current,
      () => {
        shouldFollow.current = false;
      },
    );
  }, [jumpTarget, turns]);

  // 맨 위와 빈 구간 끝이 화면 가까이 오면 이어 받는다. 받은 뒤에도 보이면 감시를 다시 걸어 한 번 더 묻는다.
  const edgesKey = JSON.stringify([paging.edges, paging.edgeStatus]);
  useEffect(() => {
    const element = scrollRef.current;
    const content = contentRef.current;
    if (!element || !content || loading) return;
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (!entry.isIntersecting) continue;
          const key = (entry.target as HTMLElement).dataset.pageEdge;
          const cursor = cursorOf(key);
          if (cursor === null || paging.edgeStatus[key!] !== undefined)
            continue;
          void paging.loadEdge(cursor);
        }
      },
      { root: element, rootMargin: "100% 0px" },
    );
    for (const edge of content.querySelectorAll("[data-page-edge]"))
      observer.observe(edge);
    return () => observer.disconnect();
  }, [edgesKey, loading]);

  return {
    hasNewMessage,
    setHasNewMessage,
    onScroll: (element: HTMLDivElement) => {
      shouldFollow.current =
        element.scrollHeight - element.scrollTop - element.clientHeight <= 100;
      if (shouldFollow.current) setHasNewMessage(false);
      remember();
    },
    scrollToBottom: () => {
      const element = scrollRef.current;
      if (!element) return;
      shouldFollow.current = true;
      element.scrollTo({
        top: element.scrollHeight,
        behavior: window.matchMedia("(prefers-reduced-motion: reduce)").matches
          ? "auto"
          : "smooth",
      });
      setHasNewMessage(false);
    },
  };
}
