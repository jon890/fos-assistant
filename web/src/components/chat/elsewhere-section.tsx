"use client";

import { useEffect, useState } from "react";
import { isPublicId } from "@/lib/conversation-id";
import { TODO_ENTRY_PARAM } from "@/lib/notification";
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
import { SimpleAuthCard } from "./simple-auth-card";

/** 결과 메시지에서 기본 대화 안의 해당 점검 카드로 간다. */
export function elsewhereHref(conversationId: string): string | null {
  return isPublicId(conversationId)
    ? `?${TODO_ENTRY_PARAM}=${conversationId}`
    : null;
}

/**
 * 내부 점검에서 기다리는 승인과 넘기기를 기본 대화 맨 아래에 그린다.
 * 카드를 처리하는 요청은 원래 대화의 식별자로 보내고, 성공하면 기본 대화의 확인할 일 수를 다시 읽는다.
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
      <h3
        id="todo-elsewhere"
        data-flow-todo="true"
        className="text-sm font-medium"
      >
        살펴보기에서 확인할 일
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
  const [error, setError] = useState<{
    id: string;
    message: string;
    code?: string;
  } | null>(null);
  const [loginScreen, setLoginScreen] = useState<string | null>(null);
  const [closing, setClosing] = useState(false);

  useEffect(() => {
    let stale = false;
    void readHandoffs(line.conversationId).then((result) => {
      if (!stale && result.ok)
        setHandoffs(result.data.filter((item) => !item.closedReason));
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
      setError({
        id: handoff.handoffId,
        message: result.message,
        code: result.code,
      });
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
      <p className="text-sm break-words text-muted-foreground">{line.title}</p>
      {approvals.list.loose.map(({ node }) => node)}
      {handoffs.map((handoff) =>
        handoff.need === "CONNECTION" ? (
          <ConnectionCard
            key={handoff.handoffId}
            handoff={handoff}
            conversationId={line.conversationId}
            error={error?.id === handoff.handoffId ? error.message : undefined}
            onDone={(_, action) => void close(handoff, action.outcome)}
          />
        ) : handoff.need === "SIMPLE_AUTH" ? (
          <SimpleAuthCard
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
        ) : handoff.need === "LOGIN" ? (
          <LoginCard
            key={handoff.handoffId}
            handoff={handoff}
            conversationId={line.conversationId}
            screenOpen={loginScreen === handoff.handoffId}
            error={error?.id === handoff.handoffId ? error.message : undefined}
            errorCode={error?.id === handoff.handoffId ? error.code : undefined}
            onErrorClear={() =>
              setError((previous) =>
                previous?.id === handoff.handoffId ? null : previous,
              )
            }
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
