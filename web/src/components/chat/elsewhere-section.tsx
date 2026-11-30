"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { Notice } from "@/components/ui/notice";
import type { Handoff } from "@/lib/handoff";
import { closeHandoff, readHandoffs } from "@/lib/handoff-api";
import type { ElsewhereWaiting } from "@/lib/task-card";
import { useApprovalList } from "./approval-list";
import { HandoffCard } from "./handoff-list";

const NONE = () => undefined;

/**
 * 기본 대화의 옆 패널 「다른 대화에서 기다리는 것」 절이다. 맡긴 일 카드 응답의 `elsewhere` 대화마다 제목과 그 대화의 승인 카드, 넘기기 카드를
 * 그린다. 동작은 `docs/features/single-chat-ui/design.md` 의 「위 막대 한 줄(PR1)」 아래 옆 패널 표가 갖는다.
 *
 * <p>승인과 거절은 그 대화의 승인 API 를 그대로 부른다. 넘기기는 「그만할래요」 만 두고 닫기 API 를 `STOP` 으로 부르며 글을 보내지 않는다.
 * 처리하면 `onChanged` 로 기본 대화의 카드 목록을 다시 읽어 수와 절을 맞춘다. 보관함 대화의 새 승인은 패널을 저절로 열지 않는다.
 */
export function ElsewhereSection({
  lines,
  refreshKey,
  onChanged,
}: {
  lines: ElsewhereWaiting[];
  refreshKey: number;
  onChanged: () => void;
}) {
  if (lines.length === 0) return null;
  return (
    <section
      aria-labelledby="todo-elsewhere"
      data-testid="todo-elsewhere"
      className="flex flex-col gap-3"
    >
      <h3 id="todo-elsewhere" className="text-sm font-medium">
        다른 대화에서 기다리는 것
      </h3>
      {lines.map((line) => (
        <ElsewhereConversation
          key={line.conversationId}
          line={line}
          refreshKey={refreshKey}
          onChanged={onChanged}
        />
      ))}
    </section>
  );
}

function ElsewhereConversation({
  line,
  refreshKey,
  onChanged,
}: {
  line: ElsewhereWaiting;
  refreshKey: number;
  onChanged: () => void;
}) {
  const approvals = useApprovalList({
    conversationId: line.conversationId,
    refreshKey,
    onFresh: NONE,
  });
  const [handoffs, setHandoffs] = useState<Handoff[]>([]);
  const [reloads, setReloads] = useState(0);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let stale = false;
    void readHandoffs(line.conversationId).then((result) => {
      if (!stale && result.ok) setHandoffs(result.data);
    });
    return () => {
      stale = true;
    };
  }, [line.conversationId, refreshKey, reloads]);

  // 승인 카드가 승인이나 거절로 줄면 기본 대화의 카드 목록을 다시 읽는다. 처음 읽은 수는 바뀐 것으로 보지 않는다.
  const seen = useRef<number | null>(null);
  useEffect(() => {
    if (!approvals.ready) return;
    if (seen.current !== null && approvals.count < seen.current) onChanged();
    seen.current = approvals.count;
  }, [approvals.ready, approvals.count, onChanged]);

  async function stop(handoff: Handoff) {
    setError(null);
    const result = await closeHandoff(
      line.conversationId,
      handoff.handoffId,
      "STOP",
    );
    if (!result.ok) {
      setError(result.message);
      return;
    }
    setReloads((count) => count + 1);
    onChanged();
  }

  return (
    <div
      data-testid="elsewhere-conversation"
      data-conversation-id={line.conversationId}
      className="flex flex-col gap-2"
    >
      <Link
        href={`/chat/${line.conversationId}`}
        className="text-sm break-words text-muted-foreground underline-offset-4 hover:underline"
      >
        {line.title}
      </Link>
      {approvals.view}
      {handoffs.map((handoff) => (
        <HandoffCard
          key={handoff.handoffId}
          handoff={handoff}
          onStop={() => void stop(handoff)}
        />
      ))}
      {error ? <Notice variant="error">{error}</Notice> : null}
    </div>
  );
}
