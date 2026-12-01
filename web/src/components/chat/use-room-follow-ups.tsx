"use client";

import { useEffect, useState, type ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { ATTENTION_CHANGED_EVENT } from "@/lib/follow-up-api";
import { readRoomFollowUps, type RoomFollowUp } from "@/lib/follow-up-api";
import { FollowUpCard } from "./follow-up-card";
import { FollowUpDialog } from "./follow-up-dialog";

type Loaded = { conversationId: string; rows: RoomFollowUp[] };

/** 제안을 앞에, 챙기는 할 일은 기한이 이른 것부터, 기한이 없는 것은 뒤에 둔다. 같으면 서버 순서(만든 순)다. */
function panelOrder(a: RoomFollowUp, b: RoomFollowUp): number {
  const proposed = (row: RoomFollowUp) =>
    row.followUp.status === "PROPOSED" ? 0 : 1;
  if (proposed(a) !== proposed(b)) return proposed(a) - proposed(b);
  const due = (row: RoomFollowUp) =>
    row.followUp.dueAt === null
      ? Number.POSITIVE_INFINITY
      : Date.parse(row.followUp.dueAt);
  return due(a) - due(b);
}

/**
 * 기본 대화의 할 일과 제안을 읽어 답 아래 카드와 옆 패널 「할 일」 절을 만든다. 자리는 `docs/features/chat/single-chat-ui/design.md` 의
 * 「할 일과 알림의 새 자리(PR1)」 가 갖는다.
 *
 * <p>답 아래에는 그 답이 낸 줄을 그린다. 그 답이 지금 보이지 않으면(다시 생성으로 숨은 버전, 답이 없는 turn) 「할 일」 절에 그린다. 챙기는
 * 할 일은 답 아래에도 상태가 보이고 「할 일」 절에도 늘 있다. 할 일
 * 제안은 turn 도중 저장되고 사건이 없으므로 `refreshKey`(답이 끝난 것이 올린다)와 할 일을 바꾼 사건(`ATTENTION_CHANGED_EVENT`)에
 * 다시 읽는다. 기본 대화가 아니면 읽지 않고 아무것도 그리지 않는다.
 */
export function useRoomFollowUps({
  conversationId,
  room,
  refreshKey,
  shownAnswers,
}: {
  conversationId: string | null;
  room: boolean;
  refreshKey: string;
  shownAnswers: ReadonlySet<number>;
}) {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [changes, setChanges] = useState(0);
  const [adding, setAdding] = useState(false);

  useEffect(() => {
    const bump = () => setChanges((count) => count + 1);
    window.addEventListener(ATTENTION_CHANGED_EVENT, bump);
    return () => window.removeEventListener(ATTENTION_CHANGED_EVENT, bump);
  }, []);

  useEffect(() => {
    if (!room || conversationId === null) return;
    let stale = false;
    void readRoomFollowUps(conversationId).then((result) => {
      if (!stale && result.ok)
        setLoaded({ conversationId, rows: result.data ?? [] });
    });
    return () => {
      stale = true;
    };
  }, [room, conversationId, refreshKey, changes]);

  const rows =
    room && loaded !== null && loaded.conversationId === conversationId
      ? loaded.rows
      : [];
  const inPanel = rows
    .filter(
      (row) =>
        row.followUp.status === "OPEN" ||
        row.answerExecutionId === null ||
        !shownAnswers.has(row.answerExecutionId),
    )
    .sort(panelOrder);

  /** 그 답 아래에 그릴 할 일 카드다. */
  const forAnswer = (executionId: number | null | undefined): ReactNode[] =>
    rows
      .filter(
        (row) =>
          typeof executionId === "number" &&
          row.answerExecutionId === executionId &&
          shownAnswers.has(executionId),
      )
      .map((row) => (
        <FollowUpCard key={row.followUp.id} followUp={row.followUp} />
      ));

  const section = room ? (
    <section
      aria-labelledby="todo-follow-ups"
      data-testid="todo-follow-ups"
      className="flex flex-col gap-2"
    >
      <h3 id="todo-follow-ups" className="text-sm font-medium">
        할 일
      </h3>
      {inPanel.map((row) => (
        <FollowUpCard key={row.followUp.id} followUp={row.followUp} />
      ))}
      <Button
        variant="outline"
        size="sm"
        className="self-start"
        onClick={() => setAdding(true)}
      >
        할 일 더하기
      </Button>
      <FollowUpDialog
        open={adding}
        onOpenChange={setAdding}
        followUp={null}
        onSaved={() => setAdding(false)}
      />
    </section>
  ) : null;

  return {
    forAnswer,
    section,
    /** 옆 패널 「할 일」 절에 보일 줄의 수다. 입력창 위 수에는 세지 않는다(spec DECISION45) */
    panelCount: inPanel.length,
    version: rows
      .map(
        (row) =>
          `${row.followUp.id}:${row.followUp.status}:${row.answerExecutionId}`,
      )
      .join(","),
  };
}
