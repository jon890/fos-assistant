"use client";

import { cardList, type CardList } from "@/lib/card-list";
import {
  FOLLOW_UP_PROGRESS_REFRESH_MS,
  readRoomFollowUps,
  type RoomFollowUp,
} from "@/lib/follow-up-api";
import { useReportOpenFollowUps } from "@/components/shell/todo-dot";
import { FollowUpCard } from "./follow-up-card";
import {
  FollowUpRedirectNotices,
  useFollowUpRedirectNotices,
} from "./follow-up-redirect-notices";
import { useCardRead } from "./use-card-read";

/** 다른 기기에서 받아들인 제안이 남아 보이지 않게, 화면이 다시 앞으로 올 때도 읽는다 */
const REREAD_ON = ["attention", "visible"] as const;

/** 기한이 이른 것부터, 기한이 없는 것은 뒤에 둔다. 같으면 서버 순서(만든 순)다. */
function dueOrder(a: RoomFollowUp, b: RoomFollowUp): number {
  const due = (row: RoomFollowUp) =>
    row.followUp.dueAt === null
      ? Number.POSITIVE_INFINITY
      : Date.parse(row.followUp.dueAt);
  return due(a) - due(b);
}

/**
 * 기본 대화의 할 일과 제안을 읽어 답 아래 카드와 대화 맨 아래 제안 카드를 만든다. 자리는 `docs/features/chat/chat-flow-only/README.md` 가 갖는다.
 *
 * <p>답 아래에는 그 답이 낸 줄을 그린다. 그 답이 지금 보이지 않는(다시 생성으로 숨은 버전, 아직 받지 않은 앞 기록, 답이 없는 turn) 제안은 대화
 * 맨 아래에 그린다(chat-flow-only spec REQ4). 챙기는 할 일은 앞 기록에 쌓인 것이라 메인 내비게이션의 「할 일」 화면이 갖고, 그 답이 보이면 답 아래에도
 * 상태가 보인다. 보내지 못한 글이 있으면 답이 보이지 않아도 안내를 닫을 때까지 대화 맨 아래에 남긴다.
 * 읽을 때마다 열린 할 일 수를 「할 일」 곳의 점에 알린다. 할 일 제안은 turn 도중 저장되고 사건이 없으므로 `refreshKey`(답이 끝난
 * 것이 올린다)와 할 일을 바꾼 사건(`ATTENTION_CHANGED_EVENT`), 화면이 앞으로 돌아올 때 다시 읽는다. 기본 대화가 아니면 읽지 않고 아무것도 그리지 않는다.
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
}): CardList {
  // 기본 대화는 변경 사건마다 목록을 다시 읽어 알리므로, 여는 동안 점이 따로 읽지 않는다.
  const reportOpen = useReportOpenFollowUps(room && conversationId !== null);
  const notices = useFollowUpRedirectNotices();
  const { data } = useCardRead({
    conversationId: room ? conversationId : null,
    refreshKey,
    read: readRoomFollowUps,
    rereadOn: REREAD_ON,
    // 읽지 못한 때도 예약한다. 단추를 누른 직후의 읽기가 실패하면 카드의 단추가 다음 목록을 받을 때까지 잠겨 있다.
    nextReadIn: (rows) =>
      rows === null || rows.some((row) => row.followUp.runningConversationId)
        ? FOLLOW_UP_PROGRESS_REFRESH_MS
        : null,
    // 기본 대화는 사용자의 모든 열린 할 일을 받는다. 대화 중 비서가 바로 만든 할 일이 메인 내비게이션의 점에 여기서 잡힌다(todo-screen 설계 「메인 내비게이션과 점(PR1)」).
    onRead: (rows) =>
      reportOpen(
        (rows ?? []).filter((row) => row.followUp.status === "OPEN").length,
      ),
  });
  return cardList(data ?? [], shownAnswers, {
    answerOf: (row) => row.answerExecutionId,
    looseWhen: (row) =>
      row.followUp.status === "PROPOSED" ||
      Boolean(notices.texts[row.followUp.id]),
    looseOrder: dueOrder,
    versionOf: (row) =>
      `${row.followUp.id}:${row.followUp.status}:${row.answerExecutionId}`,
    render: (row) => (
      <FollowUpRedirectNotices.Provider key={row.followUp.id} value={notices}>
        <FollowUpCard followUp={row.followUp} />
      </FollowUpRedirectNotices.Provider>
    ),
  });
}
