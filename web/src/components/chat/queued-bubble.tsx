"use client";

import { X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { TooltipButton } from "@/components/ui/tooltip-button";
import type { QueuedItem } from "./queued-bubbles";
import { queuedKey } from "./queued-bubbles";
import { BubbleStatus, UserBubbleBox, UserBubbleText } from "./user-bubble";
import { ReplyPreview } from "./reply-box";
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
  onJump?(messageId: number, askIndex?: number | null): void;
};

/**
 * 답이 도는 중 보낸 글을 대화 맨 아래 내 말풍선으로 그린다(instant-bubble 스펙 REQ1, REQ5, REQ9).
 *
 * <p>상태 글은 마지막 읽기 전 말풍선 아래에 하나만 둔다. 멈췄으면 "멈춰 뒀어요" 와 "보내기", 아니면 "답이 끝나면 읽어요" 다.
 * 읽기 전 말풍선의 메뉴는 "보내기 취소" 하나다. 휴대폰은 길게 누르고, 넓은 화면은 말풍선 옆 단추를 누른다.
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
}: QueuedBubblesProps) {
  const lastUnread = items.filter((item) => !item.read).at(-1)?.id;
  // 대기 말풍선들은 한 줄 안에 행 말풍선과 같은 간격으로 둔다. 차례가 열려 행 말풍선으로 바뀔 때 자리가 움직이지 않는다.
  return (
    <li className="flex min-w-0 flex-col items-end gap-1">
      {items.map((item) => (
        <div
          key={queuedKey(item.id)}
          data-queued-id={item.id}
          className="group/bubble relative flex w-full min-w-0 flex-col items-end"
        >
          {quotes?.get(item.id) ? (
            <ReplyPreview
              reply={quotes.get(item.id)!.view}
              conversationId={conversationId}
              onJump={
                onJump
                  ? (messageId) =>
                      onJump(messageId, quotes.get(item.id)!.askIndex)
                  : undefined
              }
              className="mb-1 max-w-[70%]"
            />
          ) : null}
          <div className="flex w-full items-center justify-end gap-1">
            {item.read ? null : (
              <TooltipButton
                label="보내기 취소"
                disabled={busy}
                onClick={() => onCancel(item.id)}
                className="shrink-0 max-md:sr-only md:opacity-0 md:group-hover/bubble:opacity-100 md:group-focus-within/bubble:opacity-100"
              >
                <X aria-hidden="true" />
              </TooltipButton>
            )}
            <UserBubbleBox
              testId="queued-bubble"
              sentAt={item.createdAt}
              appear
              copyText={item.text}
              menuItems={
                item.read
                  ? []
                  : [
                      {
                        label: "보내기 취소",
                        onSelect: () => onCancel(item.id),
                      },
                    ]
              }
            >
              <UserBubbleText>{item.text}</UserBubbleText>
            </UserBubbleBox>
          </div>
          {item.id === readMarkerId ? (
            <BubbleStatus testId="read-marker">읽음</BubbleStatus>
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
      ))}
    </li>
  );
}
