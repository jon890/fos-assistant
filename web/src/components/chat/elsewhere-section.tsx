"use client";

import { useEffect, useState } from "react";
import { isPublicId } from "@/lib/conversation-id";
import { TODO_ENTRY_PARAM } from "@/lib/notification";
import {
  type Handoff,
  type HandoffAction,
  type HandoffOutcome,
} from "@/lib/handoff";
import { closeHandoff, readHandoffs } from "@/lib/handoff-api";
import type { ElsewhereWaiting } from "@/lib/task-card";
import { useApprovalList } from "./approval-list";
import { HandoffCard } from "./handoff-list";
import { HandoffScreen, useHandoffWatches } from "./handoff-screen";
import { ConnectionCard } from "./connection-card";
import { LoginCard } from "./login-card";
import { SimpleAuthCard } from "./simple-auth-card";
import type { FinishEnd } from "./use-auto-finish";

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
  /** 원격 화면을 펼친 카드의 번호다. 한 번에 하나만 펼친다 */
  const [loginScreen, setLoginScreen] = useState<string | null>(null);
  const watches = useHandoffWatches();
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

  async function close(
    handoff: Handoff,
    outcome: HandoffOutcome,
  ): Promise<FinishEnd> {
    if (closing) return { closed: false, message: "" };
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
      return { closed: false, message: result.message };
    }
    setHandoffs((current) =>
      current.filter((item) => item.handoffId !== handoff.handoffId),
    );
    setLoginScreen((current) =>
      current === handoff.handoffId ? null : current,
    );
    setReloads((count) => count + 1);
    onChanged();
    return { closed: true };
  }

  function foldScreen(handoff: Handoff) {
    watches.fold(handoff);
    setLoginScreen((current) =>
      current === handoff.handoffId ? null : current,
    );
  }

  function toggleScreen(handoff: Handoff) {
    if (loginScreen === handoff.handoffId) return foldScreen(handoff);
    const opened = handoffs.find((item) => item.handoffId === loginScreen);
    if (opened) watches.fold(opened);
    watches.reset(handoff);
    setLoginScreen(handoff.handoffId);
  }

  // 거절된 까닭이 카드에 보이게 화면을 먼저 접는다
  function finish(handoff: Handoff, action: HandoffAction) {
    foldScreen(handoff);
    void close(handoff, action.outcome);
  }

  const screenFor = (handoff: Handoff) =>
    loginScreen === handoff.handoffId ? (
      <HandoffScreen
        handoff={handoff}
        conversationId={line.conversationId}
        changed={watches.changed(handoff)}
        folded={watches.folded(handoff)}
        onScreen={(view) => watches.onScreen(handoff, view)}
        onReset={() => watches.reset(handoff)}
        onClose={() => foldScreen(handoff)}
        onDone={(action) => finish(handoff, action)}
      />
    ) : null;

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
            onDone={(_, action) => close(handoff, action.outcome)}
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
            onDone={(_, action) => close(handoff, action.outcome)}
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
            onActed={(action) =>
              setError((previous) =>
                previous?.id === handoff.handoffId &&
                action === "screen" &&
                previous.code !== "BROWSER_LOGIN_UNCONFIRMED"
                  ? null
                  : previous,
              )
            }
            onScreenChange={(open) =>
              setLoginScreen(open ? handoff.handoffId : null)
            }
            onDone={(_, action) => close(handoff, action.outcome)}
          />
        ) : (
          <HandoffCard
            key={handoff.handoffId}
            handoff={handoff}
            screen={screenFor(handoff)}
            error={error?.id === handoff.handoffId ? error.message : null}
            onOpen={() => toggleScreen(handoff)}
            onDone={(action) => finish(handoff, action)}
          />
        ),
      )}
    </div>
  );
}
