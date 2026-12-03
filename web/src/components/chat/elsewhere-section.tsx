"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { Notice } from "@/components/ui/notice";
import {
  inChatHandoff,
  type Handoff,
  type HandoffOutcome,
} from "@/lib/handoff";
import { closeHandoff, readHandoffs } from "@/lib/handoff-api";
import type { ElsewhereWaiting } from "@/lib/task-card";
import { useApprovalList } from "./approval-list";
import { HandoffCard } from "./handoff-list";
import { ConnectionCard } from "./connection-card";
import { LoginCard } from "./login-card";

/**
 * 기본 대화의 옆 패널 「다른 대화에서 기다리는 것」 절이다. 맡긴 일 카드 응답의 `elsewhere` 대화마다 제목과 그 대화의 승인 카드, 넘기기 카드를
 * 그린다. 동작은 `docs/features/chat/single-chat-ui/design.md` 의 「위 막대 한 줄(PR1)」 아래 옆 패널 표가 갖는다.
 *
 * <p>승인과 거절은 그 대화의 승인 API 를 그대로 부른다. 로그인은 서버가 원래 대화에서 이어 간다. 나머지 넘기기는 「그만할래요」 만 둔다.
 * 승인, 거절, 닫기가 성공하면 `onChanged` 로 기본 대화의 카드 목록을 다시 읽어 수와 절을 맞춘다. 보관함 대화의 새 승인은 패널을 저절로 열지 않는다.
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
  // 기본 대화가 다시 읽어 수가 바뀌면(다른 대화의 새 승인, 알림 사건) 그 대화의 카드를 다시 읽는다. 부품을 다시 만들지 않아 「모두 승인」 의 진행과
  // 잠금이 남는다.
  const [counted, setCounted] = useState({ key: "", reads: 0 });
  const countKey = `${line.approvals}:${line.handoffs}`;
  if (counted.key !== countKey)
    setCounted({ key: countKey, reads: counted.reads + 1 });
  const approvals = useApprovalList({
    conversationId: line.conversationId,
    refreshKey: refreshKey * 1000 + counted.reads,
    onChanged,
  });
  const [handoffs, setHandoffs] = useState<Handoff[]>([]);
  const [reloads, setReloads] = useState(0);
  const [error, setError] = useState<{ id: string; message: string } | null>(
    null,
  );
  const [loginScreen, setLoginScreen] = useState<string | null>(null);
  const [closing, setClosing] = useState(false);

  useEffect(() => {
    let stale = false;
    void readHandoffs(line.conversationId).then((result) => {
      if (!stale && result.ok) setHandoffs(result.data);
    });
    return () => {
      stale = true;
    };
  }, [line.conversationId, refreshKey, reloads, counted.reads]);

  async function close(handoff: Handoff, outcome: HandoffOutcome) {
    if (closing) return;
    setClosing(true);
    setError(null);
    const result = await closeHandoff(
      line.conversationId,
      handoff.handoffId,
      outcome,
    );
    setClosing(false);
    if (!result.ok) {
      setError({ id: handoff.handoffId, message: result.message });
      return;
    }
    setHandoffs((current) =>
      current.filter((item) => item.handoffId !== handoff.handoffId),
    );
    setLoginScreen((current) =>
      current === handoff.handoffId ? null : current,
    );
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
      {approvals.history}
      {handoffs.map((handoff) =>
        handoff.need === "CONNECTION" ? (
          <ConnectionCard
            key={handoff.handoffId}
            handoff={handoff}
            conversationId={line.conversationId}
            error={error?.id === handoff.handoffId ? error.message : undefined}
            onDone={(_, action) => void close(handoff, action.outcome)}
          />
        ) : handoff.need === "LOGIN" ? (
          <LoginCard
            key={handoff.handoffId}
            handoff={handoff}
            conversationId={line.conversationId}
            screenOpen={loginScreen === handoff.handoffId}
            error={error?.id === handoff.handoffId ? error.message : undefined}
            onScreenChange={(open) =>
              setLoginScreen(open ? handoff.handoffId : null)
            }
            onDone={(_, action) => void close(handoff, action.outcome)}
          />
        ) : (
          <HandoffCard
            key={handoff.handoffId}
            handoff={handoff}
            onStop={() => void close(handoff, "STOP")}
          />
        ),
      )}
      {error &&
      handoffs.some(
        (handoff) =>
          handoff.handoffId === error.id && !inChatHandoff(handoff.need),
      ) ? (
        <Notice variant="error">{error.message}</Notice>
      ) : null}
    </div>
  );
}
