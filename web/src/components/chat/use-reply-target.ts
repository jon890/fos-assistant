"use client";

import { useRef, useState } from "react";
import { versionOf, type ReplyTarget } from "@/lib/reply";

/**
 * 답장으로 집은 것이다. 이 대화 화면에만 두고 다른 대화로 가거나 새로 고치면 사라진다(스펙 chat-reference DECISION20).
 *
 * <p>입력창이 보내기 함수를 붙잡아 두므로 보낼 때의 집은 것은 `replyRef` 로 읽는다.
 */
export function useReplyTarget() {
  const [replyTo, setReplyState] = useState<ReplyTarget | null>(null);
  const replyRef = useRef<ReplyTarget | null>(null);
  const setReplyTo = (target: ReplyTarget | null) => {
    replyRef.current = target;
    setReplyState(target);
  };
  return { replyTo, replyRef, setReplyTo };
}

/**
 * 원래 메시지로 스크롤하고 잠시 강조한다. 이전 버전이면 먼저 그 버전으로 넘긴다(설계 chat-reference DECISION19).
 *
 * @param onScrolled 맨 아래 따라가기를 끄고 옮긴 자리를 적는 등 스크롤한 직후에 할 일
 * @param askIndex 원래 답 안의 몇 번째 선택 카드로 갈지. 없으면 메시지 줄로 간다
 */
export function jumpToMessage(
  messageId: number,
  turns: { id: number | string; replacesMessageId?: number | null }[],
  onVersionChange: (slotId: number, index: number) => void,
  content: HTMLElement | null,
  onScrolled: () => void,
  askIndex: number | null = null,
) {
  const version = versionOf(turns, messageId);
  if (version) onVersionChange(version.slotId, version.index);
  requestAnimationFrame(() => {
    const row = content?.querySelector<HTMLElement>(
      `[data-message-id="${messageId}"]`,
    );
    // 선택 카드의 답에서 왔으면 답 본문이 아니라 그 카드로 간다(open-ask-cards 스펙 REQ8).
    const element =
      (askIndex === null
        ? null
        : row?.querySelector<HTMLElement>(
            `[data-testid="ask-card"][data-ask-index="${askIndex}"]`,
          )) ?? row;
    if (!element) return;
    element.scrollIntoView({ block: "center" });
    onScrolled();
    element.dataset.highlight = "true";
    setTimeout(() => delete element.dataset.highlight, 1500);
  });
}

/**
 * 대화 목록이 맨 아래에서 100px 안에 있는가. 안에 있으면 새 답을 따라 내려간다.
 *
 * <p>목록 칸의 높이가 막 바뀌었으면 `height` 에 바뀌기 전 높이를 주어 그때 맨 아래였는지 본다.
 */
export function nearBottom(
  element: HTMLElement,
  height = element.clientHeight,
): boolean {
  return element.scrollHeight - element.scrollTop - height <= 100;
}
