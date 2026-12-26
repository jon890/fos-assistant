"use client";

import { cardList, type CardList } from "@/lib/card-list";
import {
  readFollowUpChatStarts,
  type FollowUpChatStart,
} from "@/lib/follow-up-api";
import { FollowUpChatStartLine } from "./follow-up-chat-start-line";
import { useCardRead } from "./use-card-read";

const REREAD_ON = ["attention"] as const;

const keyOf = (start: FollowUpChatStart) =>
  `${start.answerExecutionId}:${start.followUpId}`;

/**
 * 대화에서 시작해 비서가 내린 제안을 그 답 아래에 한 줄로 놓는다(`docs/features/proactive/attention/flow.md` 의 「대화에서 시작한 제안」).
 *
 * <p>확인 카드(`useFollowUpConfirms`)와 같은 때에 다시 읽는다. 사람이 해야 할 일이 아니라 알림이므로 그 답이 화면에 없으면 그리지 않는다.
 */
export function useFollowUpChatStarts({
  conversationId,
  refreshKey,
  shownAnswers,
}: {
  conversationId: string | null;
  refreshKey: string;
  shownAnswers: ReadonlySet<number>;
}): CardList {
  const { data } = useCardRead({
    conversationId,
    refreshKey,
    read: readFollowUpChatStarts,
    rereadOn: REREAD_ON,
  });
  return cardList(data ?? [], shownAnswers, {
    answerOf: (start) => start.answerExecutionId,
    looseWhen: () => false,
    versionOf: (start) => `${keyOf(start)}:${start.title}`,
    render: (start) => (
      <FollowUpChatStartLine key={keyOf(start)} start={start} />
    ),
  });
}
