"use client";

import { X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { TooltipButton } from "@/components/ui/tooltip-button";
import type { QueuedItem } from "./queued-bubbles";
import {
  QUEUED_LINE_TEXT,
  cancellable,
  queuedKey,
  queuedLine,
} from "./queued-bubbles";
import { BubbleStatus, UserBubbleBox } from "./user-bubble";
import { UserMessageText } from "./user-message-text";
import { CardQuote } from "./card-quote";
import type { ReplyQuote } from "./ask-replies";

/** 대화 맨 아래 대기 말풍선이 받는 값이다 */
export type QueuedBubblesProps = {
  /** 그릴 대기 글이다. 행 말풍선으로 보이는 글은 이미 뺐다 */
  items: QueuedItem[];
  /** 대기 줄이 멈췄다. 상태 글이 "멈춰 뒀어요" 가 되고 "보내기" 가 보인다 */
  held: boolean;
  /** 취소나 보내기 요청이 도는 중이다. 같은 요청이 두 번 나가지 않게 막는다 */
  busy: boolean;
  onCancel(pendingId: number): void;
  /** 멈춘 대기 글을 보낸다. 읽기 전용 대화는 넘기지 않아 "보내기" 를 그리지 않는다 */
  onRelease?(): void;
  /** "읽음" 을 붙일 대기 번호다. 확인 읽기로 행이 있다고 알았지만 아직 행을 화면에 넣지 않은 글이다 */
  readMarkerId?: number | null;
  /** 대기 번호마다 지난 선택 카드의 인용 상자다(open-ask-cards 스펙 REQ4) */
  quotes?: Map<number, ReplyQuote>;
  conversationId?: string | null;
  /** 인용 상자를 누르면 원래 카드로 간다 */
  onJump?(messageId: number, card?: ReplyQuote): void;
  /** 답이 도는 중이다. 「답이 끝나면 할게요」 글 아래 「지금 반영」 을 이때만 그린다 */
  running?: boolean;
  /** 「지금 반영」. 읽기 전용 대화는 넘기지 않는다(mid-turn-message 스펙 DECISION3) */
  onSteerNow?(pendingId: number): void;
  /**
   * 멈춘 줄에 남은, 이미 steer 말풍선으로 보인 글의 메시지 번호와 대기 번호다. 대기 말풍선이 아니라 목록이 그 행 말풍선에 취소와 보내기를 그린다
   * (mid-turn-message 설계 「화면(화면 PR)」 의 입력창 위 상자)
   */
  heldSteer?: { messageId: number; pendingId: number }[];
  /** 멈춘 줄에 보통 대기 글이 없을 때 마지막 steer 말풍선이 그리는 「보내기」 다. 「보내기」 는 한 곳에만 둔다 */
  steerRelease?(): void;
};

/**
 * 답이 도는 중 보낸 글을 대화 맨 아래 내 말풍선으로 그린다(instant-bubble 스펙 REQ1, REQ5, REQ9).
 *
 * <p>판단을 거친 글은 말풍선마다 판단 한 줄을 둔다(mid-turn-message 설계 「대기 글의 판단 상태」). 판단하지 않은 글끼리는 마지막 읽기 전
 * 말풍선 아래에 상태 글 하나만 둔다. 멈췄으면 "멈춰 뒀어요" 와 "보내기", 아니면 "답이 끝나면 읽어요" 다.
 * 읽기 전 말풍선의 메뉴는 "보내기 취소" 하나다. 휴대폰은 길게 누르고, 넓은 화면은 말풍선 옆 단추를 누른다. 판단 중이거나 넣는 중,
 * 멈추는 중인 글은 취소를 막는다(스펙 DECISION13).
 */
export function QueuedBubbles({
  items,
  held,
  busy,
  onCancel,
  onRelease,
  readMarkerId = null,
  quotes,
  conversationId = null,
  onJump,
  running = false,
  onSteerNow,
}: QueuedBubblesProps) {
  const lastUnread = items
    .filter((item) => !item.read && queuedLine(item, held) === null)
    .at(-1)?.id;
  // 대기 말풍선들은 한 줄 안에 행 말풍선과 같은 간격으로 둔다. 차례가 열려 행 말풍선으로 바뀔 때 자리가 움직이지 않는다.
  return (
    <li className="flex min-w-0 flex-col items-end gap-1">
      {items.map((item) => {
        const line = item.read ? null : queuedLine(item, held);
        const canCancel = !item.read && cancellable(item);
        return (
          <div
            key={queuedKey(item.id)}
            data-queued-id={item.id}
            className="group/bubble relative flex w-full min-w-0 flex-col items-end"
          >
            <CardQuote
              quote={quotes?.get(item.id)}
              conversationId={conversationId}
              onJump={onJump}
            />
            <div className="flex w-full items-center justify-end gap-1">
              {canCancel ? (
                <TooltipButton
                  label="보내기 취소"
                  disabled={busy}
                  onClick={() => onCancel(item.id)}
                  className="shrink-0 max-md:sr-only md:opacity-0 md:group-hover/bubble:opacity-100 md:group-focus-within/bubble:opacity-100"
                >
                  <X aria-hidden="true" />
                </TooltipButton>
              ) : null}
              <UserBubbleBox
                testId="queued-bubble"
                sentAt={item.createdAt}
                appear
                copyText={item.text}
                menuItems={
                  !canCancel
                    ? []
                    : [
                        {
                          label: "보내기 취소",
                          onSelect: () => onCancel(item.id),
                        },
                      ]
                }
              >
                <UserMessageText text={item.text} />
              </UserBubbleBox>
            </div>
            {item.id === readMarkerId ? (
              <BubbleStatus testId="read-marker">읽음</BubbleStatus>
            ) : null}
            {line ? (
              <BubbleStatus testId="queued-line">
                {QUEUED_LINE_TEXT[line]}
                {line === "LATER" && running && onSteerNow ? (
                  <Button
                    data-testid="steer-now"
                    size="xs"
                    variant="outline"
                    disabled={busy}
                    onClick={() => onSteerNow(item.id)}
                  >
                    지금 반영
                  </Button>
                ) : null}
              </BubbleStatus>
            ) : null}
            {item.id === lastUnread ? (
              <BubbleStatus testId="queued-status">
                {held ? "멈춰 뒀어요" : "답이 끝나면 읽어요"}
                {held && onRelease ? (
                  <Button
                    data-testid="pending-release"
                    aria-label="멈춘 메시지 보내기"
                    size="xs"
                    disabled={busy}
                    onClick={onRelease}
                  >
                    보내기
                  </Button>
                ) : null}
              </BubbleStatus>
            ) : null}
          </div>
        );
      })}
    </li>
  );
}
