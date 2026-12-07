import { heldSteerItems, isQueuedBubbleItem } from "@/lib/pending-messages";
import type { PendingQueueControl } from "./use-pending-queue";
import type { QueuedBubblesProps } from "./queued-bubble";
import { withLiveState } from "./queued-bubbles";

/**
 * 대화 화면이 목록의 대기 말풍선과 멈춘 steer 말풍선에 넘길 값을 만든다(instant-bubble 설계 「화면」, mid-turn-message 설계 「화면(화면 PR)」).
 *
 * <p>입력창 위 상자는 없다. 끼우는 중인 글은 대기 말풍선, 멈춘 줄에 남은 steer 글은 그 행 말풍선이 그린다. "보내기" 단추는 한 곳에만 둔다.
 * 보통 대기 글이 있으면 대기 말풍선 쪽, 없으면 마지막 steer 말풍선 쪽이다. 읽기 전용 대화는 서버가 보내기와 「지금 반영」 을 거절하므로
 * 두지 않고 취소만 남긴다.
 */
export function queuedListProps({
  pending,
  busy,
  readOnly,
  running,
  onCancel,
  onRelease,
  onSteerNow,
}: {
  pending: PendingQueueControl;
  busy: boolean;
  readOnly: boolean;
  /** 답이 도는 중이다. 「지금 반영」 을 이때만 그린다 */
  running: boolean;
  onCancel(pendingId: number): void;
  onRelease(): void;
  onSteerNow(pendingId: number): void;
}): Omit<QueuedBubblesProps, "readMarkerId"> {
  const release = readOnly ? undefined : onRelease;
  const bubblesRelease = pending.queue.items.some(isQueuedBubbleItem);
  return {
    items: withLiveState(pending.known, pending.queue),
    held: pending.queue.held,
    busy,
    onCancel,
    onRelease: bubblesRelease ? release : undefined,
    running,
    onSteerNow: readOnly ? undefined : onSteerNow,
    heldSteer: heldSteerItems(pending.queue).map((item) => ({
      messageId: item.messageId as number,
      pendingId: item.id,
    })),
    steerRelease: bubblesRelease ? undefined : release,
  };
}
