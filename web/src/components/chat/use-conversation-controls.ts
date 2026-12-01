"use client";

import { describeError } from "@/components/error-message";
import { stopExecution } from "@/lib/chat-api";
import type { ErrorPayload } from "./conversation-session-types";
import { readPayload } from "./conversation-session-helpers";
import type { ConversationSessionState } from "./use-conversation-session-state";

type Context = Pick<
  ConversationSessionState,
  "currentExecutionId" | "stopRequested" | "setStopRequested" | "setError"
>;

export function useConversationControls({
  currentExecutionId,
  stopRequested,
  setStopRequested,
  setError,
}: Context) {
  async function stop() {
    const executionId = currentExecutionId.current;
    if (executionId === null || stopRequested) return;
    setStopRequested(true);
    try {
      const response = await stopExecution(executionId);
      if (response.status === 202) return;
      const payload = await readPayload<ErrorPayload>(response);
      if (payload.code === "EXECUTION_NOT_RUNNING") return;
      setStopRequested(false);
      setError(describeError(payload.code, payload.message));
    } catch {
      setStopRequested(false);
      setError(
        describeError("HERMES_UNAVAILABLE", "중지 요청을 보내지 못했어요."),
      );
    }
  }
  return { stop };
}
export type ConversationControls = ReturnType<typeof useConversationControls>;
