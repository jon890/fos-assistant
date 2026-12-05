"use client";

import { useCallback, useState } from "react";
import type { Handoff } from "@/lib/handoff";
import type { ResumeEvent } from "@/lib/request-links";

const NO_EVENTS: readonly ResumeEvent[] = [];

type Events = { conversationId: string; list: readonly ResumeEvent[] } | null;

function current(events: Events, conversationId: string) {
  return events?.conversationId === conversationId ? events.list : NO_EVENTS;
}

/**
 * 이 화면에서 「다 했어요」 로 닫는 넘기기마다 남기는 이어 가기 기록이다. 요청 카드가 그 뒤 이어 간 실행을 처음 요청 카드에 묶으려고 읽는다
 * (chat-service-connection spec DECISION98). 닫기 응답보다 이어 간 실행이 먼저 보일 수 있어 닫기 요청을 보내기 전에 남기고(`start`),
 * 닫기에 실패했거나 이어 가지 않는 답이면 지운다(`cancel`). 대화가 바뀌면 비운다. 맡긴 일 카드의 넘기기(`attached`)는 하위 작업이 이어 가므로 남기지 않는다.
 */
export function useHandoffResumes(
  conversationId: string | null,
  attached: ReadonlySet<string>,
) {
  const [events, setEvents] = useState<Events>(null);
  const start = useCallback(
    (handoff: Handoff) => {
      const origin = handoff.originExecutionId;
      if (conversationId === null || origin == null) return;
      if (attached.has(handoff.handoffId)) return;
      setEvents((previous) => ({
        conversationId,
        list: [
          ...current(previous, conversationId),
          { key: handoff.handoffId, origin },
        ],
      }));
    },
    [attached, conversationId],
  );
  const cancel = useCallback(
    (handoff: Handoff) => {
      if (conversationId === null) return;
      setEvents((previous) => ({
        conversationId,
        list: current(previous, conversationId).filter(
          (event) => event.key !== handoff.handoffId,
        ),
      }));
    },
    [conversationId],
  );
  return {
    resumes:
      conversationId === null ? NO_EVENTS : current(events, conversationId),
    start,
    cancel,
  };
}
