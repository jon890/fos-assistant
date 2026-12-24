"use client";

import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";

/** 마지막 질문에 답이 없을 때 질문 아래에 두는 줄이다. 다시 시도할 수 있으면 단추를 함께 둔다 */
export function NoAnswerRow({ onRetry }: { onRetry?(): void }) {
  return (
    // 넓은 화면에는 질문 아래 틈에 복사, 답장 단추가 떠 있다. 「다시 시도」 의 누르는 자리(44px)가 그 단추들의
    // 누르는 자리와 겹치지 않게 내린다.
    <li
      data-testid="no-answer"
      className="-mt-4 md:mt-6 flex animate-fade-in items-center justify-end gap-2 text-xs text-muted-foreground"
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

/** 목록 끝의 턴 오류 줄이다. 다시 돌릴 수 있는 답 없는 질문이면 그 질문 아래의 답 없음 줄이 「다시 시도」 를 보인다 */
export function TurnErrorRow({ message }: { message: string }) {
  return (
    <li data-testid="turn-error" className="animate-fade-in">
      <Notice variant="error">{message}</Notice>
    </li>
  );
}
