"use client";

import { useEffect, useMemo, useState, type ReactNode } from "react";
import {
  TopBarSlot,
  useShellPresence,
  type PresenceFloat,
  type ShellPresence,
} from "@/components/shell/chat-chrome";
import { PRESENCE_INSET } from "@/components/shell/assistant-presence";
import { runningLine } from "./activity/activity-summary";
import type { ActivityState } from "./activity/activity-state";

/** 도는 답 줄이다. 첫 글 전에는 기다림 줄(`pending-assistant`), 글이 흐르면 그 답 줄(`data-live-answer`)이다 */
const LIVE_ANSWER = '[data-live-answer], [data-testid="pending-assistant"]';

/**
 * 그 대화의 메시지 목록에서 도는 답 줄의 끝이 보이게 옮긴다(docs/features/chat/assistant-presence/design.md 의 DECISION5).
 *
 * <p>도는 답 줄 아래에 맨 아래 카드와 대기 말풍선이 올 수 있어 맨 아래로 가기는 답 자리를 보장하지 못한다. 줄의 끝을 보이므로
 * 길게 흐르는 답도 지금 써지는 곳이 보인다. 새 글 따라가기는 목록의 스크롤 처리가 맨 아래에 가까운지로 다시 정한다.
 * 대화를 옮기는 동안 앞 대화의 목록이 남아 있어도 이 대화의 목록만 본다.
 */
function scrollToLiveAnswer(conversationId: string | null): void {
  messageScrollOf(conversationId)
    ?.querySelector<HTMLElement>(LIVE_ANSWER)
    ?.scrollIntoView({ block: "end" });
}

/** 그 대화의 메시지 스크롤 상자다. 대화를 옮기는 동안 앞 대화의 목록이 남아 있어도 이 대화의 것만 찾는다 */
function messageScrollOf(conversationId: string | null): HTMLElement | null {
  return conversationId === null
    ? document.querySelector('[data-testid="message-scroll"]')
    : document.querySelector(
        `[data-testid="message-scroll"][data-conversation-id="${CSS.escape(conversationId)}"]`,
      );
}

/** 맨 위에서 이만큼 넘게 내려 보면 묶음을 접는다. 스크롤 끝의 작은 튐에 묶음이 접혔다 펴지지 않게 둔다 */
const COMPACT_AFTER_PX = 8;

/**
 * 대화를 맨 위에서 내려 본 동안인지다(docs/features/chat/assistant-presence/spec.md 의 DECISION25). 그 동안 가운데 묶음은
 * 이름을 접고 얼굴만 작게 남겨, 대화가 묶음 아래로 지나가는 자리를 줄인다. 맨 위로 돌아오면 다시 편다.
 * 묶음을 보이지 않는 동안은 스크롤을 보지 않고 편 상태다.
 */
function useScrolledAway(
  conversationId: string | null,
  enabled: boolean,
): boolean {
  const [away, setAway] = useState(false);
  useEffect(() => {
    if (!enabled) return;
    const list = messageScrollOf(conversationId);
    if (!list) return;
    const read = () => setAway(list.scrollTop > COMPACT_AFTER_PX);
    list.addEventListener("scroll", read, { passive: true });
    // 대화를 열 때 맨 아래로 옮긴 스크롤은 이 구독보다 먼저 끝났을 수 있어 다음 그림에서 한 번 읽는다.
    const frame = window.requestAnimationFrame(read);
    return () => {
      window.cancelAnimationFrame(frame);
      list.removeEventListener("scroll", read);
      setAway(false);
    };
  }, [conversationId, enabled]);
  return enabled && away;
}

/**
 * 이름 아래 한 줄의 지금 하는 일이다(docs/features/chat/assistant-presence/spec.md 의 REQ2, DECISION16, DECISION17).
 * 작업 과정 알약과 같은 문장과 대상을 쓰고 걸린 시간은 쓰지 않는다. 누르면 도는 답 줄로 간다.
 *
 * <p>바뀔 때마다 읽기 프로그램이 따로 알리지 않는다. 알약 아래의 읽기 전용 알림 줄이 이미 알린다(DECISION15).
 */
export function LiveLine({
  state,
  conversationId,
}: {
  state: ActivityState;
  conversationId: string | null;
}) {
  const { label, target } = runningLine(state);
  return (
    <button
      type="button"
      data-testid="live-line"
      onClick={() => scrollToLiveAnswer(conversationId)}
      className="block max-w-full truncate rounded-sm text-left text-xs text-muted-foreground hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
    >
      {target ? `${label} ${target}` : label}
    </button>
  );
}

/**
 * 대화 화면이 위 막대와 머리 줄 가운데에 알릴 것을 정한다. 가운데 묶음을 보일지 화면 틀에 알리고 기본 대화의 이름 아래 한 줄을
 * 돌려준다(docs/features/chat/assistant-presence/design.md 의 「묶음을 보일지(PR1)」, 「이름 아래 한 줄(PR1)」).
 *
 * <p>한 줄은 브라우저 상태 줄, 지금 하는 일, 맡긴 일 한 줄 순서로 앞의 것 하나다(스펙 DECISION11). 기본 대화가 아니면 null 이다.
 */
export function useRoomChrome({
  notFound,
  settling,
  startScreen,
  room,
  todo,
  live,
  activity,
  conversationId,
}: {
  notFound: boolean;
  /** 이력을 읽는 중이다 */
  settling: boolean;
  /** 새 대화 화면이다 */
  startScreen: boolean;
  room: boolean;
  /** 브라우저 상태 줄(`status`)과 맡긴 일 한 줄(`progress`), 할 일 화면 열기(`openTodo`)다 */
  todo: { status: ReactNode; progress: ReactNode; openTodo: () => void };
  /** 답이 도는지다. 큰 얼굴이 움직이는 조건과 같은 값이라 한 줄과 큰 얼굴이 같은 순간에 바뀐다 */
  live: boolean;
  activity: ActivityState | null;
  conversationId: string | null;
}): {
  presence: ShellPresence;
  line: ReactNode;
  float: PresenceFloat;
  /** 대화 화면에 달 첫 줄 여백이다. 기본 대화이거나 이력을 읽어 목적을 아직 모르는 동안이다 */
  inset: string | null;
} {
  // 이력을 다 읽기 전에는 새 대화 화면인지 몰라 가운데를 비운다(설계 DECISION7). 대화가 없는 화면은 지금처럼 얼굴과 이름을 둔다.
  const presence: ShellPresence = notFound
    ? "shown"
    : settling
      ? "pending"
      : startScreen
        ? "start"
        : "shown";
  // 얼굴과 이름을 누르면 할 일 화면을 연다. 대화를 내려 본 동안은 묶음을 접는다(스펙 DECISION25).
  const compact = useScrolledAway(conversationId, room && presence === "shown");
  const openTodo = room ? todo.openTodo : null;
  const float = useMemo(
    () => ({ compact, onOpen: openTodo }),
    [compact, openTodo],
  );
  useShellPresence(presence, float);
  const line = !room
    ? null
    : (todo.status ??
      (live && activity ? (
        <LiveLine state={activity} conversationId={conversationId} />
      ) : null) ??
      todo.progress ??
      null);
  // 이력을 읽는 동안에도 여백을 둬 기본 대화의 첫 줄이 튀지 않는다(assistant-presence 스펙 DECISION25).
  const inset = room || settling ? PRESENCE_INSET : null;
  return { presence, line, float, inset };
}

/** 휴대폰 위 막대의 이름 아래 한 줄 자리와 오른쪽 끝 자리에 기본 대화의 한 줄과 「할 일」 단추를 넣는다 */
export function RoomTopBar({
  line,
  entry,
}: {
  line: ReactNode;
  entry: ReactNode;
}) {
  return (
    <>
      <TopBarSlot slot="subtitle">{line}</TopBarSlot>
      <TopBarSlot slot="actions">{entry}</TopBarSlot>
    </>
  );
}
