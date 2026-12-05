"use client";

import { useCallback, useState } from "react";
import type { Handoff } from "@/lib/handoff";

const EMPTY_EXECUTIONS: readonly number[] = [];

/**
 * 이 화면에서 이어 가게 닫은 넘기기(`RESUMED`, `CONTINUE`)를 띄운 실행이다. 요청 카드가 그 뒤 이어 간 실행을 처음 요청 카드에 묶으려고 읽는다
 * (chat-service-connection spec DECISION98). 대화가 바뀌면 비운다. 맡긴 일 카드의 넘기기(`attached`)는 하위 작업이 이어 가므로 적지 않는다.
 */
export function useHandoffResumes(
  conversationId: string | null,
  attached: ReadonlySet<string>,
) {
  const [resumed, setResumed] = useState<{
    conversationId: string;
    ids: readonly number[];
  } | null>(null);
  const record = useCallback(
    (handoff: Handoff) => {
      const origin = handoff.originExecutionId;
      if (conversationId === null || origin == null) return;
      if (attached.has(handoff.handoffId)) return;
      setResumed((previous) => ({
        conversationId,
        ids: [
          ...(previous?.conversationId === conversationId ? previous.ids : []),
          origin,
        ],
      }));
    },
    [attached, conversationId],
  );
  return {
    resumedFrom:
      resumed !== null && resumed.conversationId === conversationId
        ? resumed.ids
        : EMPTY_EXECUTIONS,
    record,
  };
}
