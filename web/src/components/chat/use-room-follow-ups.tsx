"use client";

import { useEffect, useState, type ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { ATTENTION_CHANGED_EVENT } from "@/lib/follow-up-api";
import { readRoomFollowUps, type RoomFollowUp } from "@/lib/follow-up-api";
import { useReportOpenFollowUps } from "@/components/shell/todo-dot";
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
 * 기본 대화의 할 일과 제안을 읽어 답 아래 카드와 옆 패널 「할 일」 절을 만든다. 자리는 `docs/features/chat/chat-flow-only/README.md` 가 갖는다.
 *
 * <p>답 아래에는 그 답이 낸 줄을 그린다. 그 답이 지금 보이지 않는(다시 생성으로 숨은 버전, 아직 받지 않은 앞 기록, 답이 없는 turn) 제안은 대화
 * 맨 아래에 그린다(chat-flow-only spec REQ4). 챙기는 할 일은 「할 일」 절에 늘 있고 그 답이 보이면 답 아래에도 상태가 보인다. 할 일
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
  // 기본 대화는 변경 사건마다 목록을 다시 읽어 알리므로, 여는 동안 점이 따로 읽지 않는다.
  const reportOpen = useReportOpenFollowUps(room && conversationId !== null);

  useEffect(() => {
    const bump = () => setChanges((count) => count + 1);
    window.addEventListener(ATTENTION_CHANGED_EVENT, bump);
    return () => window.removeEventListener(ATTENTION_CHANGED_EVENT, bump);
  }, []);

  useEffect(() => {
    if (!room || conversationId === null) return;
    let stale = false;
    void readRoomFollowUps(conversationId).then((result) => {
      if (stale || !result.ok) return;
      const rows = result.data ?? [];
      setLoaded({ conversationId, rows });
      // 기본 대화는 사용자의 모든 열린 할 일을 받는다. 대화 중 비서가 바로 만든 할 일이 메인 내비게이션의 점에 여기서 잡힌다(todo-screen 설계 「메인 내비게이션과 점(PR1)」).
      reportOpen(rows.filter((row) => row.followUp.status === "OPEN").length);
    });
    return () => {
      stale = true;
    };
  }, [room, conversationId, refreshKey, changes, reportOpen]);

  const rows =
    room && loaded !== null && loaded.conversationId === conversationId
      ? loaded.rows
      : [];
  // 챙기는 할 일은 「할 일」 절에 늘 있고, 그 답이 보이면 답 아래에도 상태가 보인다. 제안은 대화 흐름에만 그린다(chat-flow-only spec REQ4).
  const inPanel = rows
    .filter((row) => row.followUp.status === "OPEN")
    .sort(panelOrder);
  const shownUnder = (row: RoomFollowUp) =>
    row.answerExecutionId !== null && shownAnswers.has(row.answerExecutionId);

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

  /** 낸 답이 화면에 없는 제안이다. 대화 맨 아래에 그린다. 챙기는 할 일은 앞 기록에 쌓인 것이라 「할 일」 절에만 둔다 */
  const loose = rows
    .filter((row) => row.followUp.status === "PROPOSED" && !shownUnder(row))
    .sort(panelOrder)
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
    loose,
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
