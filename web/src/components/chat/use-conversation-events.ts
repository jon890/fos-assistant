"use client";

import { describeError } from "@/components/error-message";
import {
  applyChatEvent,
  emptyActivity,
  failActivity,
} from "./activity/activity-state";
import type { Turn } from "./message-bubble";
import { readEventStream } from "@/lib/stream";
import type { ChatEvent } from "@/lib/chat-event";
import {
  newTurnStreamState,
  TurnStreamState,
  TurnStreamCallbacks,
} from "./conversation-session-types";
import { withAppliedSkill } from "./skill-command";
import {
  belongsToObservedTurn,
  STREAM_SILENT_MS,
} from "./conversation-session-helpers";
import type { ConversationSessionState } from "./use-conversation-session-state";
import type { ConversationHistory } from "./use-conversation-history";
import { askRunningTurn, type ServerTurnFollower } from "./follow-server-turn";
import { applyStreamText } from "./turn-stream-text";
import {
  applyDelegationActivity,
  takeHeldDelegationActivity,
} from "./activity/activity-delegation";
import { createPendingAnswer } from "./pending-answer";

type Context = Pick<
  ConversationSessionState,
  | "selectionVersion"
  | "currentExecutionId"
  | "heldDelegationActivity"
  | "setExecutionId"
  | "setActivity"
  | "setLiveExpanded"
  | "liveExpandedRef"
  | "sentTurnToken"
  | "drainingConversationTasks"
  | "conversationTasks"
  | "conversationIdRef"
  | "autoTurn"
  | "setNotFound"
  | "refresh"
  | "setSending"
  | "setApprovalRefresh"
  | "setTurns"
  | "observedTurnFilter"
  | "reportTurnError"
  | "clearTurnFailure"
  | "setExpandedOnDone"
  | "setStopRequested"
  | "hasPendingItems"
  | "openQuestion"
  | "closeOpenedQuestion"
  | "reportComposerTurnError"
> &
  Pick<
    ConversationHistory,
    "settleFinishedActivity" | "refreshMessages" | "beginObserving"
  > &
  ServerTurnFollower;

export function useConversationEvents({
  selectionVersion,
  currentExecutionId,
  heldDelegationActivity,
  setExecutionId,
  setActivity,
  setLiveExpanded,
  liveExpandedRef,
  sentTurnToken,
  drainingConversationTasks,
  conversationTasks,
  conversationIdRef,
  autoTurn,
  setNotFound,
  refresh,
  setSending,
  setApprovalRefresh,
  setTurns,
  observedTurnFilter,
  reportTurnError,
  clearTurnFailure,
  setExpandedOnDone,
  setStopRequested,
  hasPendingItems,
  openQuestion,
  closeOpenedQuestion,
  reportComposerTurnError,
  settleFinishedActivity,
  refreshMessages,
  beginObserving,
  followServerTurn,
  followWhenReachable,
}: Context) {
  /** 모든 turn 요청이 같은 사건과 실행 상태를 처리한다. 메시지 저장 방식만 호출자가 정한다. */
  async function consumeTurnStream(
    response: Response,
    version: number,
    state: TurnStreamState,
    callbacks: TurnStreamCallbacks,
  ) {
    // 끝났다는 신호 없이 조용해진 연결은 끊긴 것으로 넘긴다. 그대로 기다리면 입력창과 보류한 사건이 풀리지 않는다.
    await readEventStream<ChatEvent>(
      response,
      async (event) => {
        if (selectionVersion.current !== version) return;
        await applyTurnEvent(event, state, callbacks);
      },
      { silentMs: STREAM_SILENT_MS },
    );
  }

  /** turn 사건 하나를 실행 상태와 작업 과정에 반영한다. 보낸 turn 과 대화 단위 SSE 의 자동 turn 이 함께 쓴다. */
  async function applyTurnEvent(
    event: ChatEvent,
    state: TurnStreamState,
    callbacks: TurnStreamCallbacks,
  ) {
    state.textState ??= { text: "", interimKeys: new Set() };
    const reclassified = applyStreamText(state.textState, event);
    if (event.type === "system") {
      callbacks.onSystem?.(event);
    } else if (event.type === "started") {
      state.started = true;
      currentExecutionId.current = event.executionId ?? null;
      setExecutionId(event.executionId ?? null);
      const skill = event.appliedSkillName;
      if (skill) setTurns((previous) => withAppliedSkill(previous, skill));
      await callbacks.onStarted?.(event);
      // 실행 번호가 정해지기 전에 온 맡긴 실행의 도구 사건 가운데 이 답의 것만 넣는다. 작업 과정을 만든 `onStarted` 뒤에 넣는다
      const held = takeHeldDelegationActivity(
        heldDelegationActivity.current,
        currentExecutionId.current,
      );
      if (held.length > 0)
        setActivity(
          (previous) =>
            previous &&
            held.reduce(
              (activity, item) => applyDelegationActivity(activity, item),
              previous,
            ),
        );
    } else if (event.type === "delta" && event.text) {
      // 답 글의 첫 조각에서 한 번만 접는다. 중간 안내가 본문을 비워도 다시 접지 않는다.
      if (!state.activityAutoCollapsed) {
        state.activityAutoCollapsed = true;
        setLiveExpanded(false);
        liveExpandedRef.current = false;
      }
      callbacks.onDelta?.(event.text);
    } else if (event.type === "reset") {
      // 답 글을 다시 시작하면 다음 첫 조각에서 한 번 더 접는다.
      state.activityAutoCollapsed = false;
      callbacks.onReset?.();
      setActivity((previous) => previous && applyChatEvent(previous, event));
    } else if (event.type === "interim") {
      if (reclassified) callbacks.onReplace?.(state.textState.text);
      setActivity((previous) => previous && applyChatEvent(previous, event));
    } else if (["tool", "subagent"].includes(event.type)) {
      setActivity((previous) => previous && applyChatEvent(previous, event));
    } else if (
      (event.type === "done" || event.type === "stopped") &&
      event.conversationId
    ) {
      state.done = true;
      setActivity((previous) => previous && applyChatEvent(previous, event));
      const finishedExecutionId =
        event.executionId ?? currentExecutionId.current;
      settleFinishedActivity(finishedExecutionId);
      await callbacks.onDone?.(event);
      setActivity(null);
    } else if (event.type === "error") {
      state.reportedError = true;
      setActivity((previous) => previous && failActivity(previous, Date.now()));
      setLiveExpanded(false);
      liveExpandedRef.current = false;
      await callbacks.onError?.(event);
    }
  }

  /** 끝난 답이 든 이력을 읽는다. 읽지 못하면 뒤에서 다시 묻는다. 넘기면 새로 고칠 때까지 그 답이 보이지 않는다. */
  async function readFinishedTurn(id: string, version: number) {
    try {
      await refreshMessages(id, version);
    } catch {
      if (selectionVersion.current === version) void followWhenReachable(id);
    }
  }

  /**
   * 대화 단위 SSE 로 온 일을 처리한다. 보낸 turn 이 돌거나 보류한 일을 처리하는 중이면 순서대로 보류한다.
   */
  async function runConversationTask(task: () => Promise<void>) {
    if (sentTurnToken.current !== null || drainingConversationTasks.current) {
      conversationTasks.current.push(task);
      return;
    }
    await task();
  }

  /**
   * 대화 단위 SSE 를 다시 연 뒤 끊긴 사이의 일을 맞춘다.
   *
   * <p>받던 자동 turn 이 없으면 이력을 한 번 다시 읽어 그사이 열리고 끝난 자동 turn 을 보이고, 그사이 열려 아직 도는
   * turn 은 `started` 가 다시 오지 않으므로 물어서 보는 중 상태로 넘긴다. 이미 보는 중이면 폴링이 그 turn 의 끝을
   * 알리므로 이력만 읽는다.
   *
   * <p>받던 자동 turn 이 있으면 그 끝 사건을 놓쳤을 수 있어 도는 turn 을 묻는다. 돌고 있으면 보는 중 상태로 넘겨
   * 폴링이 끝을 알리고, 돌지 않으면 그 turn 을 정리하고 이력을 다시 읽어 입력창을 푼다. 묻지 못하면 돌지 않는 것으로
   * 보고 입력창을 풀되, 조회가 다시 닿으면 또 본다.
   */
  async function resumeAfterReconnect(id: string) {
    if (conversationIdRef.current !== id) return;
    const version = selectionVersion.current;
    const current = autoTurn.current;
    if (current === null) {
      if (observedTurnFilter.current !== null)
        await refreshMessages(id, version).catch(() => {});
      else await followServerTurn(id);
      return;
    }
    const running = await askRunningTurn(id);
    if (running === "missing") {
      if (selectionVersion.current === version) setNotFound(true);
      return;
    }
    if (selectionVersion.current !== version || autoTurn.current !== current)
      return;
    autoTurn.current = null;
    if (running?.running) {
      beginObserving(id, version, running);
      return;
    }
    const finished = currentExecutionId.current;
    settleFinishedActivity(finished);
    // 끝 사건을 받았을 때처럼 이력을 다 읽은 뒤에 비운다. 먼저 비우면 그사이 이 답 아래의 카드가 놓일 답을 찾지 못해 대화 맨 아래로 갔다가 돌아온다
    await Promise.all([refresh(), readFinishedTurn(id, version)]);
    // 읽는 사이 같은 답이 아직 도는 것을 알아 보기 시작했으면 그 작업 과정과 「중지」 를 지우지 않는다
    if (
      selectionVersion.current !== version ||
      observedTurnFilter.current !== null
    )
      return;
    if (currentExecutionId.current === finished) {
      setActivity(null);
      currentExecutionId.current = null;
      setExecutionId(null);
    }
    setSending(false);
    if (running === null) void followWhenReachable(id);
  }

  /**
   * 보낸 turn 의 끝 처리가 모두 끝났다. 그동안 보류한 대화 단위 SSE 의 일을 받은 순서대로 처리한다.
   *
   * <p>그사이 대화를 옮겼거나 다음 turn 을 보냈으면 식별자가 달라 아무것도 하지 않는다.
   */
  async function finishSentTurn(token: string) {
    if (sentTurnToken.current !== token) return;
    sentTurnToken.current = null;
    if (drainingConversationTasks.current) return;
    drainingConversationTasks.current = true;
    try {
      while (
        sentTurnToken.current === null &&
        conversationTasks.current.length > 0
      ) {
        const task = conversationTasks.current.shift()!;
        try {
          await task();
        } catch {
          // 사건 하나를 그리지 못해도 뒤의 사건은 그린다. 자동 turn 이 끝나면 이력을 다시 읽어 맞춘다.
        }
      }
    } finally {
      drainingConversationTasks.current = false;
    }
  }

  /**
   * 대화 단위 SSE 로 받은 사건을 그린다. 이 스트림에는 요청한 연결 없이 도는 turn 의 사건만 온다.
   *
   * <p>보는 중인 turn 의 사건은 폴링이 그리므로 버린다. `started` 를 받지 못한 채 온 끝 사건은 이력을 다시 읽어
   * 저장된 답을 보인다. 대기 메시지로 연 turn 도 이 길로 온다. `pending` 사건은 여기까지 오지 않고 받는 자리에서
   * 곧바로 대기 줄을 다시 읽는다.
   */
  async function applyConversationEvent(id: string, event: ChatEvent) {
    if (conversationIdRef.current !== id) return;
    if (event.type === "system") {
      // 승인 줄의 결과는 알림 줄로 온다. 끝난 카드를 치우게 승인 줄도 다시 읽는다.
      setApprovalRefresh((count) => count + 1);
      const line: Turn = {
        id: event.messageId ?? `system-${Date.now()}`,
        role: "SYSTEM",
        content: event.text ?? "",
        senderName: null,
        // 위임 결과 알림 줄은 전한 결과를 함께 받아, 이력을 다시 읽기 전에도 이름표 줄로 그린다.
        deliveredResults: event.deliveredResults ?? undefined,
        nativeResult: event.nativeResult ?? undefined,
        arrivedLive: true,
        // 기본 대화의 알림 줄은 갈 곳을 함께 받아 이력을 다시 읽기 전에도 링크를 그리고 끼어든 줄로 알아본다.
        notice: event.notice ?? undefined,
      };
      setTurns((previous) =>
        previous.some((turn) => turn.id === line.id)
          ? previous
          : [...previous, line],
      );
      return;
    }
    if (event.type === "user") {
      // 대기 메시지를 합쳐 저장한 사용자 메시지다. 요청한 연결이 없어 이 사건으로만 온다. 이어 오는 `started` 가 그 답을 연다.
      const line: Turn = {
        id: event.messageId ?? `user-${Date.now()}`,
        role: "USER",
        content: event.text ?? "",
        senderName: null,
        // 글마다의 경계다. 보낸 대로 말풍선을 나누고 대기 말풍선을 이 행으로 바꾼다.
        parts: event.parts ?? undefined,
      };
      setTurns((previous) =>
        previous.some((turn) => turn.id === line.id)
          ? previous
          : [...previous, line],
      );
      // 서버가 이 질문의 답을 이미 열었다. `started` 가 올 때까지 답이 없는 질문으로 그리지 않는다.
      if (event.messageId != null) openQuestion(event.messageId);
      return;
    }
    // 답이 시작했거나, 시작하기 전에 실패하거나 멈췄다. 보는 중이라 아래에서 버리는 사건도 이 질문의 기다림은 끝낸다.
    if (["started", "done", "stopped", "error"].includes(event.type))
      closeOpenedQuestion();
    if (belongsToObservedTurn(observedTurnFilter.current, event)) return;

    if (event.type === "started") {
      const pendingId = `assistant-auto-${Date.now()}`;
      autoTurn.current = {
        state: newTurnStreamState(),
        pendingId,
        answer: createPendingAnswer(
          setTurns,
          pendingId,
          event.continuesMessageId,
        ),
      };
      setSending(true);
      clearTurnFailure();
      setActivity({
        ...emptyActivity(Date.now()),
        continuesMessageId: event.continuesMessageId,
      });
      setLiveExpanded(false);
      liveExpandedRef.current = false;
      setExpandedOnDone(null);
      setStopRequested(false);
    }
    const current = autoTurn.current;
    if (current === null) {
      // 이 창이 연결되기 전에 시작한 turn 이다. 끝나면 저장된 답을 읽어 보인다.
      if (event.type === "done" || event.type === "stopped") {
        await readFinishedTurn(id, selectionVersion.current);
      } else if (event.type === "error") {
        if (hasPendingItems.current) {
          // 대기 메시지를 보내려다 사용자 메시지를 저장하기 전에 실패했다. turn 이 열리지 않아 답 자리가 없으므로
          // 입력창 위에 까닭을 알린다. 대기 줄은 멈춘 채 남고 이어 오는 `pending` 사건이 그것을 보인다.
          reportComposerTurnError(
            describeError(
              event.code ?? "INTERNAL_ERROR",
              event.message ?? "요청을 처리하지 못했어요.",
            ),
          );
        }
        // `started` 전에 실패한 자동 turn 도 전달 상태가 바뀌었으므로 이력을 다시 읽어 「결과 다시 전달」 을 그린다.
        // 알림 줄 없는 위임 결과의 단추는 카드 응답의 대화 끝에 있어 카드도 다시 읽는다.
        setApprovalRefresh((count) => count + 1);
        await refreshMessages(id, selectionVersion.current).catch(() => {});
      }
      return;
    }
    const { pendingId, answer } = current;
    const finish = async () => {
      if (autoTurn.current === current) autoTurn.current = null;
      if (conversationIdRef.current !== id) return;
      // 이력을 다 읽은 뒤에 입력창을 푼다. 먼저 풀면 그사이 보낸 질문의 임시 줄을 다시 읽은 이력이 덮는다.
      await Promise.all([
        refresh(),
        readFinishedTurn(id, selectionVersion.current),
      ]);
      // 다시 붙는 사이 쌓인 앞 turn 의 사건을 그리는 동안 다음 turn 을 보기 시작했으면, 보는 쪽이 끝날 때 푼다.
      if (
        conversationIdRef.current === id &&
        observedTurnFilter.current === null
      )
        setSending(false);
    };
    await applyTurnEvent(event, current.state, {
      onDelta: answer.onDelta,
      onReset: answer.onReset,
      onReplace: answer.onReplace,
      onDone: async () => {
        await answer.finish();
        await finish();
      },
      onError: async (failed) => {
        setTurns((previous) =>
          previous.filter((turn) => turn.id !== pendingId),
        );
        reportTurnError(
          describeError(
            failed.code ?? "INTERNAL_ERROR",
            failed.message ?? "요청을 처리하지 못했어요.",
          ),
          { executionId: currentExecutionId.current },
        );
        await finish();
      },
    });
  }
  return {
    consumeTurnStream,
    readFinishedTurn,
    applyTurnEvent,
    runConversationTask,
    resumeAfterReconnect,
    finishSentTurn,
    applyConversationEvent,
  };
}
export type ConversationEvents = ReturnType<typeof useConversationEvents>;
