"use client";

import { describeError } from "@/components/error-message";
import { emptyActivity, failActivity } from "./activity/activity-state";
import type { Turn } from "./message-bubble";
import { createPendingAnswer } from "./pending-answer";
import {
  retryUnansweredQuestion,
  retryDelivery as requestDeliveryRetry,
} from "@/lib/chat-api";
import {
  newTurnStreamState,
  ErrorPayload,
  ConversationSessionProps,
} from "./conversation-session-types";
import { savedIdsOf, readPayload } from "./conversation-session-helpers";
import type { ConversationSessionState } from "./use-conversation-session-state";
import type { ConversationHistory } from "./use-conversation-history";
import type { ConversationEvents } from "./use-conversation-events";

type Context = Pick<
  ConversationSessionState,
  | "sending"
  | "selectionVersion"
  | "turns"
  | "sentTurnToken"
  | "setSending"
  | "setError"
  | "reportTurnError"
  | "clearTurnFailure"
  | "setUnknownSkill"
  | "setActivity"
  | "setLiveExpanded"
  | "liveExpandedRef"
  | "setExpandedOnDone"
  | "currentExecutionId"
  | "setExecutionId"
  | "setStopRequested"
  | "setTurns"
  | "refresh"
  | "setDeliveryRetrying"
> &
  Pick<ConversationSessionProps, "conversationId"> &
  Pick<
    ConversationHistory,
    "refreshMessages" | "refreshAround" | "settleInterruptedStream"
  > &
  Pick<
    ConversationEvents,
    "consumeTurnStream" | "readFinishedTurn" | "finishSentTurn"
  >;

export function useConversationRetry({
  sending,
  selectionVersion,
  turns,
  sentTurnToken,
  setSending,
  setError,
  reportTurnError,
  clearTurnFailure,
  setUnknownSkill,
  setActivity,
  setLiveExpanded,
  liveExpandedRef,
  setExpandedOnDone,
  currentExecutionId,
  setExecutionId,
  setStopRequested,
  setTurns,
  refresh,
  setDeliveryRetrying,
  conversationId,
  refreshMessages,
  refreshAround,
  consumeTurnStream,
  readFinishedTurn,
  settleInterruptedStream,
  finishSentTurn,
}: Context) {
  /**
   * 답을 받지 못한 마지막 질문을 다시 돌린다(「다시 시도」). 서버는 기존 주소로 답 없는 질문만 받는다.
   */
  async function retryQuestion() {
    if (conversationId === null || sending) return;
    const version = selectionVersion.current;
    const pendingId = `assistant-retry-question-${Date.now()}`;
    const answer = createPendingAnswer(setTurns, pendingId);
    const stream = newTurnStreamState();
    const savedBefore = savedIdsOf(turns);
    /** 다시 시도하는 질문이다. 실행이 시작하기 전에 실패하면 이 질문 뒤의 답으로 이어졌는지 본다. */
    const questionId = turns.findLast(
      (turn): turn is Turn & { id: number } =>
        turn.role === "USER" && typeof turn.id === "number",
    )?.id;
    /** 스트림이 끊겨 보는 창으로 넘어갔다. 보기가 입력창을 풀므로 끝낼 때 풀지 않는다. */
    let handedOff = false;
    /** 끊긴 turn 을 판단하며 이력을 이미 다시 읽었다. 실패 처리에서 한 번 더 읽지 않는다. */
    let historyRead = false;
    sentTurnToken.current = pendingId;
    setSending(true);
    setError(null);
    clearTurnFailure();
    setUnknownSkill(null);
    setActivity(emptyActivity(Date.now()));
    setLiveExpanded(false);
    liveExpandedRef.current = false;
    setExpandedOnDone(null);
    currentExecutionId.current = null;
    setExecutionId(null);
    setStopRequested(false);
    try {
      const response = await retryUnansweredQuestion(conversationId);
      if (!response.ok) {
        const payload = await readPayload<ErrorPayload>(response);
        setError(describeError(payload.code, payload.message));
        if (payload.code === "MESSAGE_NOT_LATEST")
          await refreshMessages(conversationId, version);
        return;
      }
      try {
        await consumeTurnStream(response, version, stream, {
          onDelta: answer.onDelta,
          onReset: answer.onReset,
          onReplace: answer.onReplace,
          onError: async (event) => {
            setTurns((previous) =>
              previous.filter((turn) => turn.id !== pendingId),
            );
            reportTurnError(
              describeError(
                event.code ?? "INTERNAL_ERROR",
                event.message ?? "요청을 처리하지 못했어요.",
              ),
              { executionId: currentExecutionId.current, questionId },
            );
            if (event.code === "MESSAGE_NOT_LATEST")
              await readFinishedTurn(conversationId, version);
          },
          onDone: async (event) => {
            // 받은 답은 이력이 저장된 줄로 바꿀 때까지 둔다. 이력을 읽지 못해도 답은 성공했으므로 오류로 끝내지 않는다.
            await answer.finish();
            await Promise.all([
              refresh(),
              readFinishedTurn(event.conversationId!, version),
            ]);
          },
        });
      } catch (reason) {
        // 끝 사건을 받은 뒤의 실패는 그대로 올린다. 받기 전에 읽기가 깨졌으면 끊긴 것으로 보고 아래에서 묻는다.
        if (stream.done || stream.reportedError) throw reason;
      }
      if (!stream.done && !stream.reportedError) {
        const kind = await settleInterruptedStream(
          version,
          savedBefore,
          pendingId,
          {
            onMissing: async (history) => {
              historyRead = history !== null;
            },
          },
        );
        if (kind === "observing") handedOff = true;
        if (kind !== "missing") return;
        throw new Error(
          describeError("STREAM_INTERRUPTED", "응답 연결이 끊겼어요."),
        );
      }
    } catch (reason) {
      if (selectionVersion.current === version) {
        setTurns((previous) =>
          previous.filter((turn) => turn.id !== pendingId),
        );
        setActivity(
          (previous) => previous && failActivity(previous, Date.now()),
        );
        reportTurnError(
          reason instanceof Error ? reason.message : "다시 시도하지 못했어요.",
          { executionId: currentExecutionId.current, questionId, historyRead },
        );
        if (!historyRead)
          await refreshMessages(conversationId, version).catch(() => {});
      }
    } finally {
      if (selectionVersion.current === version && !handedOff) {
        setSending(false);
      }
      void finishSentTurn(pendingId);
    }
  }

  /**
   * 실패하거나 중지한 결과 전달을 저장된 결과만으로 다시 전달하고 그 답을 흘려 그린다. 보낸 turn 과 같은 방식으로
   * 입력창을 막고, 끊긴 스트림과 끝 처리도 「다시 시도」 와 같다.
   */
  async function retryDeliveryTurn(deliveryId: number) {
    if (conversationId === null || sending || sentTurnToken.current !== null)
      return;
    const version = selectionVersion.current;
    const pendingId = `assistant-retry-${Date.now()}`;
    const answer = createPendingAnswer(setTurns, pendingId);
    const stream = newTurnStreamState();
    const savedBefore = savedIdsOf(turns);
    const deliveryLine = turns.find(
      (turn) => turn.delivery?.id === deliveryId,
    )?.id;
    /** 스트림이 끊겨 보는 창으로 넘어갔다. 보기가 입력창을 풀므로 끝낼 때 풀지 않는다. */
    let handedOff = false;
    /** 끊긴 turn 을 판단하며 이력을 이미 다시 읽었다. 실패 처리에서 한 번 더 읽지 않는다. */
    let historyRead = false;
    sentTurnToken.current = pendingId;
    setDeliveryRetrying(true);
    setSending(true);
    setError(null);
    clearTurnFailure();
    setUnknownSkill(null);
    setActivity(emptyActivity(Date.now()));
    setLiveExpanded(false);
    liveExpandedRef.current = false;
    setExpandedOnDone(null);
    currentExecutionId.current = null;
    setExecutionId(null);
    setStopRequested(false);
    try {
      const response = await requestDeliveryRetry(conversationId, deliveryId);
      if (!response.ok) {
        const payload = await readPayload<ErrorPayload>(response);
        setError(describeError(payload.code, payload.message));
        setActivity(null);
        // 한도와 대화 잠금, 배포 중 받지 않기는 잠시 뒤 다시 누르면 되므로 단추를 그대로 둔다. 나머지는 서버의 상태대로 다시 그린다.
        if (
          payload.code !== "CONVERSATION_BUSY" &&
          payload.code !== "USER_BUSY" &&
          payload.code !== "SERVICE_UPDATING"
        )
          await refreshMessages(conversationId, version).catch(() => {});
        return;
      }
      try {
        await consumeTurnStream(response, version, stream, {
          onSystem: (event) => {
            const line: Turn = {
              id: event.messageId ?? `system-${Date.now()}`,
              role: "SYSTEM",
              content: event.text ?? "",
              senderName: null,
            };
            setTurns((previous) =>
              previous.some((turn) => turn.id === line.id)
                ? previous
                : [...previous, line],
            );
          },
          onDelta: answer.onDelta,
          onReset: answer.onReset,
          onReplace: answer.onReplace,
          onError: async (event) => {
            setTurns((previous) =>
              previous.filter((turn) => turn.id !== pendingId),
            );
            reportTurnError(
              describeError(
                event.code ?? "INTERNAL_ERROR",
                event.message ?? "요청을 처리하지 못했어요.",
              ),
              { executionId: currentExecutionId.current },
            );
            await readFinishedTurn(conversationId, version);
          },
          onDone: async (event) => {
            // 받은 답은 이력이 저장된 줄로 바꿀 때까지 둔다. 이력을 읽지 못해도 답은 성공했으므로 오류로 끝내지 않는다.
            await answer.finish();
            await Promise.all([
              refresh(),
              readFinishedTurn(event.conversationId!, version),
            ]);
          },
        });
      } catch (reason) {
        // 끝 사건을 받은 뒤의 실패는 그대로 올린다. 받기 전에 읽기가 깨졌으면 끊긴 것으로 보고 아래에서 묻는다.
        if (stream.done || stream.reportedError) throw reason;
      }
      if (!stream.done && !stream.reportedError) {
        const kind = await settleInterruptedStream(
          version,
          savedBefore,
          pendingId,
          {
            onMissing: async (history) => {
              historyRead = history !== null;
            },
          },
        );
        if (kind === "observing") handedOff = true;
        if (kind !== "missing") return;
        throw new Error(
          describeError("STREAM_INTERRUPTED", "응답 연결이 끊겼어요."),
        );
      }
    } catch (reason) {
      if (selectionVersion.current === version) {
        setTurns((previous) =>
          previous.filter((turn) => turn.id !== pendingId),
        );
        setActivity(
          (previous) => previous && failActivity(previous, Date.now()),
        );
        reportTurnError(
          reason instanceof Error
            ? reason.message
            : "결과를 다시 전달하지 못했어요.",
          { executionId: currentExecutionId.current, historyRead },
        );
        if (!historyRead)
          await refreshMessages(conversationId, version).catch(() => {});
      }
    } finally {
      if (selectionVersion.current === version && !handedOff) {
        setSending(false);
      }
      setDeliveryRetrying(false);
      void finishSentTurn(pendingId);
      // 다시 전달을 누른 알림 줄이 끝부분 밖이면 그 줄만 다시 받아 실패 표시와 단추를 바꾼다(chat-paging 설계 DECISION11).
      if (typeof deliveryLine === "number")
        void refreshAround(conversationId, version, deliveryLine).catch(
          () => {},
        );
    }
  }
  return { retryQuestion, retryDeliveryTurn };
}
export type ConversationRetry = ReturnType<typeof useConversationRetry>;
