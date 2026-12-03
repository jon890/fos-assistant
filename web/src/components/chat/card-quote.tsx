"use client";

import type { ReplyQuote } from "./ask-replies";
import { ReplyPreview } from "./reply-box";

/** 지난 선택 카드의 답 위에 그리는 인용 상자다. 누르면 원래 답 안의 그 카드로 간다(open-ask-cards 스펙 REQ8) */
export function CardQuote({
  quote,
  conversationId,
  onJump,
}: {
  quote: ReplyQuote | null | undefined;
  conversationId: string | null;
  onJump?(messageId: number, askIndex?: number | null): void;
}) {
  if (!quote) return null;
  return (
    <ReplyPreview
      reply={quote.view}
      conversationId={conversationId}
      onJump={
        onJump ? (messageId) => onJump(messageId, quote.askIndex) : undefined
      }
      className="mb-1 max-w-[70%]"
    />
  );
}
