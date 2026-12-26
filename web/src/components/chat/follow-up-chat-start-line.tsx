"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  ATTENTION_CHANGED_EVENT,
  undoFollowUpChatStart,
  type FollowUpChatStart,
} from "@/lib/follow-up-api";

/** 다시 읽으면 실제 상태가 보이는 실패다. 다른 곳에서 먼저 되돌렸거나 할 일이 바뀌었다. */
const STALE = new Set(["FOLLOW_UP_STATE_CONFLICT", "FOLLOW_UP_NOT_FOUND"]);

/**
 * 비서가 어느 제안을 내렸는지 알리는 한 줄이다. 잘못 내렸으면 「되돌리기」 로 제안을 다시 띄운다.
 *
 * <p>제목은 모델이 쓴 글일 수 있어 평문으로만 그린다. 되돌리면 변경 사건으로 목록을 든 쪽이 다시 읽어 이 줄이 없어지고 제안 카드가 다시 보인다.
 * 되돌리지 못했는데 다시 읽어도 줄이 남으면(같은 제목의 할 일이 열려 있다) 그 까닭을 줄 아래에 남긴다.
 */
export function FollowUpChatStartLine({ start }: { start: FollowUpChatStart }) {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function undo() {
    setPending(true);
    setError(null);
    const result = await undoFollowUpChatStart(
      start.followUpId,
      start.answerExecutionId,
    );
    setPending(false);
    if (result.ok) return;
    const stale = result.code !== null && STALE.has(result.code);
    setError(
      stale
        ? "되돌리지 못했어요. 할 일이 그 사이 바뀌었거나 같은 제목의 할 일이 있어요."
        : result.message || "되돌리지 못했어요. 다시 눌러 주세요.",
    );
    if (stale) window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
  }

  return (
    <div data-testid="follow-up-chat-start" className="text-xs">
      <div className="flex items-center gap-2 text-muted-foreground">
        <p className="min-w-0 break-words">
          대화에서 시작해 제안을 내렸어요 · {start.title}
        </p>
        <Button
          size="sm"
          variant="outline"
          className="shrink-0"
          loading={pending}
          disabled={pending}
          onClick={() => void undo()}
        >
          되돌리기
        </Button>
      </div>
      {error ? (
        <Notice variant="error" className="mt-2">
          {error}
        </Notice>
      ) : null}
    </div>
  );
}
