"use client";

import Link from "next/link";
import { HANDOFF_ENTRY_OPEN, TODO_ENTRY_PARAM } from "@/lib/notification";
import type { ElsewhereWaiting } from "@/lib/task-card";

/**
 * 기본 대화 맨 아래에 다른 대화에서 사람을 기다리는 승인과 넘기기를 대화마다 한 줄로 보인다(chat-flow-only spec REQ3). 누르면 그 대화로 가고,
 * 그 대화는 알림 진입처럼 대화 흐름의 카드로 간다. 승인과 넘기기는 그 대화에서만 처리한다.
 *
 * <p>제목은 모델이 지은 글일 수 있어 평문으로만 그린다.
 */
export function ElsewhereLines({ lines }: { lines: ElsewhereWaiting[] }) {
  if (lines.length === 0) return null;
  return (
    <div
      data-testid="elsewhere-lines"
      className="flex min-w-0 flex-col items-center gap-1.5 px-4 pt-3"
    >
      {lines.map((line) => (
        <Link
          key={line.conversationId}
          data-testid="elsewhere-line"
          data-flow-todo="true"
          data-conversation-id={line.conversationId}
          href={elsewhereHref(line.conversationId)}
          className="max-w-full rounded-sm text-center text-xs break-words text-muted-foreground underline-offset-4 hover:text-foreground hover:underline focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
        >
          {elsewhereText(line)}
        </Link>
      ))}
    </div>
  );
}

/**
 * 다른 대화에서 기다리는 승인과 넘기기가 보이는 자리다. 결과 메시지의 승인 줄 링크도 이 함수로 만든다(check-result-message 설계 「승인 줄(PR1)」).
 * 승인 카드의 자리를 바꾸는 작업은 이 함수 한 곳만 고친다.
 */
export function elsewhereHref(conversationId: string): string {
  return `/chat/${conversationId}?${TODO_ENTRY_PARAM}=${HANDOFF_ENTRY_OPEN}`;
}

/** 「제목」 대화에 확인할 일 3건이 있어요 */
export function elsewhereText(line: ElsewhereWaiting): string {
  return `「${line.title}」 대화에 확인할 일 ${line.approvals + line.handoffs}건이 있어요`;
}
