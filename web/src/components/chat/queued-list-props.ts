import { isQueuedBubbleItem } from "@/lib/pending-messages";
import type { PendingQueueControl } from "./use-pending-queue";
import type { QueuedBubblesProps } from "./queued-bubble";

/**
 * 대화 화면이 목록의 대기 말풍선과 입력창 위 steer 상자에 넘길 값을 만든다(instant-bubble 설계 「화면」).
 *
 * <p>"보내기" 단추는 한 곳에만 둔다. 보통 대기 글이 있으면 대기 말풍선 쪽, 없으면 steer 상자 쪽이다. 읽기 전용 대화는 서버가 보내기를
 * 거절하므로 어느 쪽에도 두지 않고 취소만 남긴다.
 */
export function queuedListProps({
  pending,
  busy,
  readOnly,
  onCancel,
  onRelease,
}: {
  pending: PendingQueueControl;
  busy: boolean;
  readOnly: boolean;
  onCancel(pendingId: number): void;
  onRelease(): void;
}): {
  queued: Omit<QueuedBubblesProps, "readMarkerId">;
  boxRelease: (() => void) | undefined;
} {
  const release = readOnly ? undefined : onRelease;
  const bubblesRelease = pending.queue.items.some(isQueuedBubbleItem);
  return {
    queued: {
      items: pending.known,
      held: pending.queue.held,
      busy,
      onCancel,
      onRelease: bubblesRelease ? release : undefined,
    },
    boxRelease: bubblesRelease ? undefined : release,
  };
}
