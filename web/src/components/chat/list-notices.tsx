"use client";

import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";

/** 마지막 질문에 답이 없을 때 질문 아래에 두는 줄이다. 다시 시도할 수 있으면 단추를 함께 둔다 */
export function NoAnswerRow({ onRetry }: { onRetry?(): void }) {
  return (
    <li
      data-testid="no-answer"
      className="-mt-4 flex animate-fade-in items-center justify-end gap-2 text-xs text-muted-foreground"
    >
      <span>답을 받지 못했어요</span>
      {onRetry ? (
        <Button type="button" variant="link" size="xs" onClick={onRetry}>
          다시 시도
        </Button>
      ) : null}
    </li>
  );
}

/** 목록 끝의 턴 오류 줄이다. 답 없음 줄이 다시 시도를 보이면 여기서는 보이지 않는다 */
export function TurnErrorRow({
  message,
  onRetry,
}: {
  message: string;
  onRetry?(): void;
}) {
  return (
    <li data-testid="turn-error" className="animate-fade-in">
      <Notice variant="error">
        {message}
        {onRetry ? (
          <Button
            type="button"
            variant="link"
            size="xs"
            data-testid="turn-error-retry"
            onClick={onRetry}
            className="ml-2"
          >
            다시 시도
          </Button>
        ) : null}
      </Notice>
    </li>
  );
}
