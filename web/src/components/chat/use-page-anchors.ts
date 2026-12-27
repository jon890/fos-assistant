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
import { jumpToMessage, nearBottom } from "./use-reply-target";
import { FLOW_SEEK_EVENT } from "./todo-entry-focus";
import {
  CARD_FOCUS_EVENT,
  CARD_MOVED_EVENT,
  CARD_PLACED_EVENT,
} from "./card-dock";
import { CARD_SHOWN_EVENT, holdCard } from "./card-hold";

type Options = {
  scrollRef: RefObject<HTMLDivElement | null>;
  contentRef: RefObject<HTMLDivElement | null>;
  conversationId: string | null;
  loading: boolean;
  sending: boolean;
  streamedAnswer: boolean;
  /** 메시지의 끝부분 신호다. 바뀌면 맨 아래를 따라가거나 「새 메시지」 단추를 켠다 */
  tailVersion: string;
  /** 맡긴 일 밖의 카드 신호다. 확인할 카드가 새로 오면 「새 메시지」 를 켠다. 맡긴 일 목록과 함께 바뀌면 카드의 자리만 바뀐 것이라 켜지 않는다 */
  cardsVersion?: string;
  /** 맡긴 일 목록 신호다. 맨 아래를 따라가는 중이면 다시 맞추고 「새 메시지」 는 켜지 않는다. 화면 밖의 일은 진행 띠가 알린다 */
  tasksVersion?: string;
  /** 맡긴 일 응답에 함께 온 확인할 것의 열쇠를 쉼표로 이은 값이다. 앞에 없던 열쇠가 생기면 맡긴 일 목록과 함께 바뀌어도 「새 메시지」 를 켠다 */
  waitingVersion?: string;
  /**
   * 대화 흐름의 카드 자리 신호다. 사람 차례가 된 일 카드를 옮기면 바뀐다. 메시지가 그대로여도 원래 자리가 한 줄로 줄어 위쪽 높이가 바뀌므로
   * 읽던 위치를 다시 맞추고, 펼쳐지며 나타나는 동안의 높이 변화도 따라간다(work-in-view design "실패와 일관성")
   */
  placeVersion?: string;
  turns: Turn[];
  paging: MessagePaging;
  jumpTarget: number | null;
  /** 옮길 때 그 답 안의 몇 번째 선택 카드로 갈지 꺼낸다. 원래 답을 그린 뒤 부르고, 꺼내면 비운다(open-ask-cards 스펙 REQ8) */
  takeJumpAsk?(messageId: number, turns: Turn[]): number | null | undefined;
  onVersionChange(slotId: number, index: number): void;
};

/** 카드를 옮긴 뒤 높이 변화를 따라가는 시간(ms)이다. `globals.css` 의 `--duration-slow` 보다 넉넉하게 둔다. */
const PLACE_SETTLE_MS = 600;

/** 화면 맨 위에 걸친 메시지와 스크롤 상자 위쪽에서 그 메시지까지의 거리다. */
type Anchor = { id: string; offset: number };

/** 칸이 스크롤 상자 밖에 있는가. 떠 있는 비서와 입력창에 가리는 만큼(위아래 안쪽 여백) 뺀다. */
function outOfView(field: HTMLElement, scroll: HTMLElement): boolean {
  const at = field.getBoundingClientRect();
  const box = scroll.getBoundingClientRect();
  const { paddingTop, paddingBottom } = getComputedStyle(scroll);
  return (
    at.top < box.top + (Number.parseFloat(paddingTop) || 0) ||
    at.bottom > box.bottom - (Number.parseFloat(paddingBottom) || 0)
  );
}

/** 목록 안의 글 칸(로그인 카드 등)에 글을 넣는 중인가. 선택 카드의 라디오와 체크 칸은 눌러도 초점만 남으므로 세지 않는다. */
function typingInside(scroll: HTMLElement): boolean {
  const focused = document.activeElement;
  return (
    focused !== null &&
    scroll.contains(focused) &&
    focused.matches(
      'input:not([type="radio"], [type="checkbox"]), textarea, select',
    )
  );
}

/** 직전 위치(`lastTop`)보다 위로 올렸고 맨 아래에서 화면 높이보다 더 위에 있는가. 그러면 「최근 대화로」 단추를 켠다. */
function movedUpFar(element: HTMLElement, lastTop: number): boolean {
  return (
    element.scrollTop < lastTop &&
    element.scrollHeight - element.scrollTop - element.clientHeight >
      element.clientHeight
  );
}

/** 쉼표로 이은 열쇠에 앞에 없던 것이 생겼는가. */
function hasNewKey(before: string, now: string): boolean {
  const known = new Set(before.split(","));
  return now !== "" && now.split(",").some((key) => !known.has(key));
}

/** 감시 요소의 `data-page-edge` 값을 커서로 읽는다. */
function cursorOf(value: string | undefined): EdgeCursor | null {
  const match = /^(before|after):(\d+)$/.exec(value ?? "");
  if (!match) return null;
  return match[1] === "before"
    ? { before: Number(match[2]) }
    : { after: Number(match[2]) };
}

/**
 * 메시지 목록의 스크롤을 맡는다. 맨 아래 따라가기와 「새 메시지」, 「최근 대화로」 단추, 앞에 붙이거나 구간을 채운 뒤 읽던 위치 유지,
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
  cardsVersion = "",
  tasksVersion = "",
  waitingVersion = "",
  placeVersion = "",
  turns,
  paging,
  jumpTarget,
  takeJumpAsk,
  onVersionChange,
}: Options) {
  const shouldFollow = useRef(true);
  const anchor = useRef<Anchor | null>(null);
  const [hasNewMessage, setHasNewMessage] = useState(false);
  // 위로 올려 읽는 중이면 새 메시지가 없어도 「최근 대화로」 단추를 보인다. 위로 올린 스크롤만 켜서 맨 아래로 부드럽게 내려가는 동안 다시 켜지지 않는다.
  const [awayFromLatest, setAwayFromLatest] = useState(false);
  const lastTop = useRef(0);
  // 대화가 바뀌면 그리는 중에 「새 메시지」, 「최근 대화로」 표시를 지운다.
  const [seenConversationId, setSeenConversationId] = useState(conversationId);
  if (seenConversationId !== conversationId) {
    setSeenConversationId(conversationId);
    setHasNewMessage(false);
    setAwayFromLatest(false);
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

  // 대화 흐름의 카드로 간 뒤(`FLOW_SEEK_EVENT`)에는 아래에 카드가 더 그려져도 맨 아래로 내리지 않는다. 사람이 다시 맨 아래로 내리면 따라간다.
  useEffect(() => {
    const element = scrollRef.current;
    if (!element) return;
    const stop = () => {
      shouldFollow.current = false;
    };
    element.addEventListener(FLOW_SEEK_EVENT, stop);
    return () => element.removeEventListener(FLOW_SEEK_EVENT, stop);
  }, [scrollRef, loading]);
  // 아래 스크롤 맞춤보다 먼저 돌아야 바뀐 대화의 첫 그림부터 맨 아래를 따라간다.
  useLayoutEffect(() => {
    shouldFollow.current = true;
  }, [conversationId]);
  /** 바로 앞에 그린 신호다. 처음 읽는 동안에는 없다 */
  const drawn = useRef<{
    tail: string;
    cards: string;
    tasks: string;
    waiting: string;
  }>(null);
  useLayoutEffect(() => {
    const element = scrollRef.current;
    const before = drawn.current;
    drawn.current = loading
      ? null
      : {
          tail: tailVersion,
          cards: cardsVersion,
          tasks: tasksVersion,
          waiting: waitingVersion,
        };
    if (!element || loading) return;
    if (shouldFollow.current) {
      element.scrollTop = element.scrollHeight;
      setHasNewMessage(false);
    } else if (
      before?.tail !== tailVersion ||
      (before.cards !== cardsVersion && before.tasks === tasksVersion) ||
      hasNewKey(before.waiting, waitingVersion)
    ) {
      setHasNewMessage(true);
    }
  }, [tailVersion, cardsVersion, tasksVersion, waitingVersion, loading]);
  /** 맨 아래를 따라가는 중이면 맨 아래에, 아니면 읽던 메시지를 적어 둔 자리에 둔다. */
  const keepPlace = () => {
    const element = scrollRef.current;
    if (!element) return;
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
  };
  // 자리를 옮겨 다니는 카드(`card-dock.tsx`)가 알리는 것을 듣는다. 카드는 이 목록이 스크롤을 맞춘 바로 다음에 그려지므로 그리기 전에 건다.
  useLayoutEffect(() => {
    const element = scrollRef.current;
    if (!element) return;
    // 맨 아래를 따라가는 중에만 맞춘다. 위로 올려 읽는 중이면 화면을 움직이지 않는다.
    const placed = () => {
      if (shouldFollow.current) element.scrollTop = element.scrollHeight;
    };
    // 화면 밖에 있을 때만 옮긴다. 이미 보이는데 따라가기를 멈추면 스크롤 사건이 없어 다시 켜지지 않고 이어지는 답을 따라가지 않는다.
    // 옮길 때는 이어지는 높이 변화가 되돌리지 않게 맨 아래 따라가기를 멈추고, 옮긴 자리를 읽던 자리로 적는다.
    const show = (event: Event, block: ScrollLogicalPosition) => {
      const { target } = event;
      if (!(target instanceof HTMLElement) || !outOfView(target, element))
        return;
      const before = element.scrollTop;
      target.scrollIntoView({ block, behavior: "instant" });
      // 화면보다 큰 카드처럼 더 옮길 수 없으면 그대로 둔다
      if (element.scrollTop === before) return;
      shouldFollow.current = false;
      remember();
    };
    // 넣던 칸이다.
    const focused = (event: Event) => show(event, "center");
    // 알림이나 새 카드로 간 카드가 첫 자리를 찾아 옮겨졌다.
    const moved = (event: Event) => show(event, "nearest");
    // 알림이나 새 카드로 화면이 간 카드다. 뒤늦게 길어지거나 입력창이 높아져 가려지면 `moved` 로 다시 맞춘다.
    let drop = () => {};
    const shown = ({ target }: Event) => {
      drop();
      if (target instanceof HTMLElement) drop = holdCard(target, element);
    };
    element.addEventListener(CARD_SHOWN_EVENT, shown);
    element.addEventListener(CARD_PLACED_EVENT, placed);
    element.addEventListener(CARD_FOCUS_EVENT, focused);
    element.addEventListener(CARD_MOVED_EVENT, moved);
    return () => {
      drop();
      element.removeEventListener(CARD_SHOWN_EVENT, shown);
      element.removeEventListener(CARD_PLACED_EVENT, placed);
      element.removeEventListener(CARD_FOCUS_EVENT, focused);
      element.removeEventListener(CARD_MOVED_EVENT, moved);
    };
    // remember 는 ref 만 읽는다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [scrollRef]);
  // 앞선 기록을 붙이거나 구간을 채우면 읽던 메시지를 같은 자리에 둔다. 맨 아래를 따라가는 중이면 맨 아래에 둔다.
  useLayoutEffect(() => {
    if (!scrollRef.current || loading) return;
    keepPlace();
    remember();
    // keepPlace 와 remember 는 ref 만 읽는다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [turns, loading, paging.pages]);
  // 카드를 옮기면 메시지가 그대로여도 위쪽 높이가 바뀐다. 그린 직후와, 펼쳐지며 나타나는 동안(접힘 움직임 시간)의 높이 변화마다 자리를 맞춘다.
  useLayoutEffect(() => {
    const content = contentRef.current;
    if (!scrollRef.current || !content || loading || placeVersion === "")
      return;
    keepPlace();
    const observer = new ResizeObserver(() => keepPlace());
    observer.observe(content);
    const timer = window.setTimeout(() => {
      observer.disconnect();
      remember();
    }, PLACE_SETTLE_MS);
    return () => {
      observer.disconnect();
      window.clearTimeout(timer);
    };
    // keepPlace 와 remember 는 ref 만 읽는다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [placeVersion, loading]);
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
  // 떠 있는 입력창 위에 안내가 뜨거나 입력창이 커지면 아래 안쪽 여백(`--composer-inset`)이 늘고, 키보드가 올라오면 목록 칸이 줄어 마지막 답의 끝이
  // 가려진다. 보이는 높이가 바뀌기 직전에 맨 아래였을 때만 다시 맨 아래에 둔다. 위로 올려 읽는 중이면 화면을 움직이지 않는다.
  // 끝난 답의 작업 과정을 펼치면 스크롤 사건이 없어 `shouldFollow` 가 켜진 채라 직전 위치를 함께 본다. 목록 안의 칸에 넣는 중이면 키보드가 올라와
  // 줄어도 그 칸을 화면 밖으로 밀지 않게 그대로 둔다.
  useLayoutEffect(() => {
    const element = scrollRef.current;
    if (!element || loading) return;
    const covered = () =>
      Number.parseFloat(getComputedStyle(element).paddingBottom) || 0;
    let visible = element.clientHeight - covered();
    const observer = new ResizeObserver(() => {
      const before = visible;
      const inset = covered();
      visible = element.clientHeight - inset;
      if (visible === before || !shouldFollow.current) return;
      // 늘어난 여백은 목록의 전체 높이에도 들어 있어, 바뀌기 전 높이에 지금 여백을 더해 견준다.
      if (nearBottom(element, before + inset) && !typingInside(element))
        element.scrollTop = element.scrollHeight;
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, [scrollRef, loading]);
  // 받지 않은 원문을 연 뒤에도 그 줄을 그린 다음에 옮긴다.
  useLayoutEffect(() => {
    if (jumpTarget === null) return;
    if (!turns.some((turn) => turn.id === jumpTarget)) return;
    paging.clearJump();
    const askIndex = takeJumpAsk?.(jumpTarget, turns) ?? null;
    jumpToMessage(
      jumpTarget,
      turns,
      onVersionChange,
      contentRef.current,
      () => {
        shouldFollow.current = false;
        // 스크롤 사건은 다음 그림 때 온다. 그 전에 다른 기록이 붙으면 옮기기 전의 자리로 되돌리므로 옮긴 자리를 바로 적는다.
        remember();
      },
      askIndex,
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
    awayFromLatest,
    onScroll: (element: HTMLDivElement) => {
      shouldFollow.current = nearBottom(element);
      if (shouldFollow.current) {
        setHasNewMessage(false);
        setAwayFromLatest(false);
      } else if (movedUpFar(element, lastTop.current)) setAwayFromLatest(true);
      lastTop.current = element.scrollTop;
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
      setAwayFromLatest(false);
    },
  };
}
