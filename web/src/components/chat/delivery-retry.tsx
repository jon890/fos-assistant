"use client";

import { Button } from "@/components/ui/button";
import { cn } from "cn";

/**
 * 결과 전달이 끝나지 않은 묶음의 상태 글과 「결과 다시 전달」 단추다. `FAILED` 와 `STOPPED` 일 때만 그린다.
 *
 * <p>한 묶음의 단추는 한 자리에만 있다. 마지막 알림 줄, 알림 줄이 없으면 결과 답, 답도 없으면 실패한 때의 마지막 메시지(그 뒤 대화가 이어지면 없다), 일의 결과 답이면 일 카드다
 * (docs/features/agent/agent-skill/flow.md 의 「결과 다시 전달」). 읽기 전용 대화는 `onRetry` 를 주지 않아 상태만 보인다.
 */
export function DeliveryRetry({
  deliveryId,
  status,
  onRetry,
  retrying,
  className,
}: {
  deliveryId: number;
  status: string;
  onRetry?(deliveryId: number): void;
  retrying: boolean;
  className?: string;
}) {
  if (status !== "FAILED" && status !== "STOPPED") return null;
  return (
    <div
      data-testid="delivery-retry-row"
      className={cn(
        "flex flex-wrap items-center gap-x-2 gap-y-3 text-xs text-muted-foreground",
        className,
      )}
    >
      <span data-testid="delivery-status">
        {status === "FAILED"
          ? "결과를 정리하지 못했어요"
          : "결과 정리를 중지했어요"}
      </span>
      {onRetry ? (
        <Button
          type="button"
          variant={status === "FAILED" ? "outline" : "ghost"}
          size="xs"
          data-testid="delivery-retry"
          disabled={retrying}
          onClick={() => onRetry(deliveryId)}
        >
          결과 다시 전달
        </Button>
      ) : null}
    </div>
  );
}
