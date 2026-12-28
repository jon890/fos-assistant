"use client";

import { useRef } from "react";
import { emptyActivity } from "./activity/activity-state";
import type { Turn } from "./message-bubble";
import { createConversation, fetchRunningTurn } from "@/lib/chat-api";
import {
  applyMessagePage,
  PageError,
  readMessagePage,
} from "./use-message-pages";
import { recheckUntilKnown } from "./interrupted-recheck";
import {
  RunningTurn,
  InterruptedOutcome,
  ErrorPayload,
  InterruptedHandlers,
  ConversationSessionProps,
} from "./conversation-session-types";
import {
  readPayload,
  answerAfterLastQuestion,
} from "./conversation-session-helpers";
import type { ConversationSessionState } from "./use-conversation-session-state";

type Context = Pick<
  ConversationSessionState,
  | "disposed"
  | "conversationIdRef"
  | "setSending"
  | "setStopRequested"
  | "currentExecutionId"
  | "setExecutionId"
  | "setActivity"
  | "observedTurnFilter"
  | "setObserving"
  | "selectionVersion"
  | "setNotFound"
  | "setTurns"
  | "turnsRef"
  | "setPages"
  | "tailLow"
  | "setTailStart"
  | "refresh"
  | "setExpandedOnDone"
  | "liveExpandedRef"
  | "setPanelTarget"
  | "clearTurnFailure"
  | "settleHistoryRead"
  | "closeOpenedQuestion"
> &
  Pick<ConversationSessionProps, "onConversationIdChange" | "agentCode">;

export function useConversationHistory({
  disposed,
  conversationIdRef,
  setSending,
  setStopRequested,
  // 두 값은 렌더에 쓰지 않는 ref 다. 이름으로 드러내야 lint 가 props 를 바꾸는 것과 구별한다.
  currentExecutionId: currentExecutionIdRef,
  setExecutionId,
  setActivity,
  observedTurnFilter: observedTurnFilterRef,
  setObserving,
  selectionVersion,
  setNotFound,
  setTurns,
  turnsRef,
  setPages,
  tailLow,
  setTailStart,
  refresh,
  setExpandedOnDone,
  liveExpandedRef,
  setPanelTarget,
  clearTurnFailure,
  settleHistoryRead,
  closeOpenedQuestion,
  onConversationIdChange,
  agentCode,
}: Context) {
  const creatingConversation = useRef<Promise<string | null> | null>(null);

  function assignConversationId(id: string) {
    if (disposed.current) return;
    conversationIdRef.current = id;
    onConversationIdChange(id);
  }

  /** 사진·모델 선택과 송신이 같은 빈 대화를 확보한다. 실패한 생성 요청은 자동 재시도하지 않는다. */
  async function ensureConversation(
    refreshList = true,
  ): Promise<string | null> {
    if (conversationIdRef.current !== null) return conversationIdRef.current;
    if (creatingConversation.current !== null)
      return creatingConversation.current;
    const version = selectionVersion.current;
    const promise = (async () => {
      const response = await createConversation(agentCode);
      const payload = await readPayload<
        ErrorPayload & { conversationId?: string }
      >(response);
      if (!response.ok || !payload.conversationId)
        throw new Error(
          "대화를 시작하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
        );
      if (disposed.current || selectionVersion.current !== version) return null;
      window.history.replaceState(null, "", `/chat/${payload.conversationId}`);
      assignConversationId(payload.conversationId);
      // 첫 송신은 started가 목록을 읽는다. 사진·모델 선택은 빈 대화를 바로 목록에 보인다.
      if (refreshList) void refresh();
      return payload.conversationId;
    })();
    creatingConversation.current = promise;
    try {
      return await promise;
    } finally {
      creatingConversation.current = null;
    }
  }

  /**
   * 도는 turn 을 보기 시작한다. 보낸 창과 같은 상태를 채워 기다리는 표시와 중지가 같이 동작한다.
   *
   * <p>스트림이 끊겨 넘어온 창은 저장 가능한 작업 과정만 두고, 다음 트리 조회가 그것을 덮는다.
   */
  function beginObserving(
    id: string,
    version: number,
    running: RunningTurn,
    sentHere = false,
  ) {
    const startedAt = running.startedAt
      ? Date.parse(running.startedAt)
      : Date.now();
    setSending(true);
    clearTurnFailure();
    setStopRequested(false);
    currentExecutionIdRef.current = running.executionId;
    setExecutionId(running.executionId);
    setActivity((previous) => ({
      ...emptyActivity(startedAt),
      items: previous?.items.filter((item) => item.kind !== "interim") ?? [],
    }));
    observedTurnFilterRef.current = {
      watchedId: running.executionId,
      phase: "waiting",
    };
    setObserving({ conversationId: id, version, sentHere });
  }

  /**
   * 보낸 창의 스트림이 `done`, `stopped`, `error` 없이 끝났을 때 도는 turn 을 묻는다.
   *
   * <p>스트림이 끊겨도 실행은 계속될 수 있다. 실제로 끊긴 뒤 13분을 더 돌아 성공했는데 화면은 그동안 실패로
   * 보였다. 돌고 있으면 보는 창으로 넘어가고, 돌지 않으면 이력을 다시 읽어 답이 저장됐는지 본다.
   *
   * <p>도는 turn 을 이력보다 먼저 묻는다. 대화를 열 때와 같은 까닭이다. 넘어갈 때 받던 답 조각은 치운다.
   * 저장된 답이 아니고, 남으면 기다리는 표시 대신 멈춘 답으로 보인다. 이력을 다시 읽으면 임시 질문도 저장된
   * 질문으로 바뀌고, 보기가 끝나면 이력을 한 번 더 읽어 저장된 것만 남는다.
   *
   * @param savedBefore 보내기 전에 화면에 있던 저장된 메시지의 번호다. 그 밖의 답이 마지막 질문 뒤에 있으면 답이 저장된 것이다.
   * @param streamedId 받던 답 조각의 임시 식별자다.
   */
  async function handOffInterruptedStream(
    version: number,
    savedBefore: ReadonlySet<Turn["id"]>,
    streamedId: string,
  ): Promise<InterruptedOutcome> {
    const id = conversationIdRef.current;
    if (id === null) return { kind: "missing", history: null };
    // 배포로 웹 서버가 다시 뜨는 동안에는 상태 조회와 이력 읽기도 닿지 않는다. 그것을 「돌지 않음」 으로 보면
    // 서버에서 이어 도는 실행이 실패로 보인다. 닿을 때까지 상한 안에서 다시 묻는다.
    const outcome = await recheckUntilKnown(() =>
      checkInterruptedStream(id, version, savedBefore, streamedId),
    );
    return outcome ?? { kind: "missing", history: null };
  }

  /**
   * 끊긴 스트림의 실행 상태를 한 번 묻는다. 서버에 닿지 못해 판단할 수 없으면 `null` 을 돌려준다.
   * 서버가 답한 4xx 는 다시 물어도 같으므로 예전처럼 돌지 않는 것으로 본다. 5xx 는 오류 코드가 있어도 다시 묻는다.
   */
  async function checkInterruptedStream(
    id: string,
    version: number,
    savedBefore: ReadonlySet<Turn["id"]>,
    streamedId: string,
  ): Promise<InterruptedOutcome | null> {
    if (disposed.current || selectionVersion.current !== version)
      return { kind: "gone" };
    let running: RunningTurn | null = null;
    try {
      const response = await fetchRunningTurn(id);
      if (response.ok) {
        running = await readPayload<RunningTurn>(response);
      } else if (response.status === 404) {
        const payload = await readPayload<ErrorPayload>(response).catch(
          () => null,
        );
        if (payload?.code === "CONVERSATION_NOT_FOUND") {
          // 대화를 열 때와 보는 중과 같게 대화를 찾을 수 없어요는 화면으로 간다.
          if (selectionVersion.current === version) setNotFound(true);
          return { kind: "gone" };
        }
      } else if (response.status >= 500) {
        return null;
      }
    } catch {
      // 서버에 닿지 못했다. 다음 물음에서 다시 본다.
      return null;
    }
    if (disposed.current || selectionVersion.current !== version)
      return { kind: "gone" };
    if (running?.running) {
      setTurns((previous) => previous.filter((turn) => turn.id !== streamedId));
      await refreshMessages(id, version).catch(() => {
        // 이력을 못 읽으면 임시 질문을 둔 채 본다. 보기가 끝날 때 이력을 다시 읽는다.
      });
      if (selectionVersion.current !== version) return { kind: "gone" };
      beginObserving(id, version, running, true);
      return { kind: "observing" };
    }
    let loaded: Turn[];
    try {
      loaded = await refreshMessages(id, version);
    } catch (reason) {
      // 서버가 4xx 로 답했으면 다시 읽어도 같다. 닿지 못했거나 5xx 면 다시 묻는다.
      // 재기동 중의 5xx 는 `SERVICE_UPDATING` 처럼 오류 코드를 갖고 오므로 코드가 아니라 상태로 나눈다.
      if (
        reason instanceof PageError &&
        reason.status !== undefined &&
        reason.status < 500
      )
        return { kind: "missing", history: null };
      return null;
    }
    if (selectionVersion.current !== version) return { kind: "gone" };
    const answer = answerAfterLastQuestion(loaded, savedBefore);
    return answer
      ? { kind: "answered", executionId: answer.executionId ?? null }
      : { kind: "missing", history: loaded };
  }

  /**
   * 끊긴 스트림의 결과를 보내기와 「다시 시도」 가 같은 방식으로 마무리한다. 넘어가면 보는 창이 입력창을 풀고, 답이
   * 저장돼 있으면 끝 사건을 받았을 때처럼 정리하며, 답이 없을 때만 호출자에게 넘긴다.
   */
  async function settleInterruptedStream(
    version: number,
    savedBefore: ReadonlySet<Turn["id"]>,
    streamedId: string,
    handlers: InterruptedHandlers,
  ): Promise<InterruptedOutcome["kind"]> {
    const outcome = await handOffInterruptedStream(
      version,
      savedBefore,
      streamedId,
    );
    if (outcome.kind === "answered") {
      setActivity(null);
      settleFinishedActivity(outcome.executionId);
      void refresh();
      handlers.onAnswered?.();
    } else if (outcome.kind === "missing") {
      await handlers.onMissing(outcome.history);
    }
    return outcome.kind;
  }

  /**
   * 끝난 turn 의 작업 과정을 저장된 답으로 넘긴다. 펼쳐 둔 상태를 저장된 블록이 이어받고, live 패널은 저장된
   * 트리로 바뀐다. 답의 실행 번호가 없으면 보일 것이 없어 live 패널을 닫는다.
   */
  function settleFinishedActivity(finishedExecutionId: number | null) {
    if (finishedExecutionId !== null) {
      setExpandedOnDone({
        executionId: finishedExecutionId,
        expanded: liveExpandedRef.current,
      });
    }
    // 결과물 패널은 turn 이 끝나도 그대로 둔다.
    setPanelTarget((previous) => {
      if (previous?.kind !== "activity" || previous.target.mode !== "live")
        return previous;
      return finishedExecutionId !== null
        ? {
            kind: "activity",
            target: { mode: "saved", executionId: finishedExecutionId },
          }
        : null;
    });
  }

  /**
   * 보는 상태를 모두 되돌린다. 끝났을 때와 조회가 이어 실패했을 때 쓴다.
   *
   * @param finishedExecutionId 끝난 답의 실행 번호다. 없으면 live 작업 과정 패널을 닫는다.
   */
  function releaseObserving(finishedExecutionId: number | null = null) {
    settleFinishedActivity(finishedExecutionId);
    // 보는 동안 온 `started` 는 놓쳤을 수 있다. 끝난 답의 질문을 계속 기다리지 않는다.
    closeOpenedQuestion();
    setSending(false);
    setObserving(null);
    observedTurnFilterRef.current = null;
    setActivity(null);
    currentExecutionIdRef.current = null;
    setExecutionId(null);
    setStopRequested(false);
  }

  /**
   * 최근 30개를 다시 받아 끝부분만 바꾼다. 받은 범위와 겹치지 않으면 사이는 빈 구간으로 남는다(chat-paging 설계
   * DECISION4). 합친 뒤의 전체 줄을 돌려준다. 다른 대화로 옮긴 뒤면 받은 것만 돌려주고 화면은 두지 않는다.
   */
  async function refreshMessages(id: string, version: number): Promise<Turn[]> {
    const page = await readMessagePage(id, null);
    if (selectionVersion.current !== version) return page.messages;
    return applyMessagePage(
      {
        setTurns,
        turnsRef,
        setPages,
        tailLow,
        setTailStart,
        settleHistoryRead,
      },
      page,
      null,
    );
  }

  /**
   * 끝부분 밖의 줄을 주변째 다시 받아 덮는다. 오래된 알림 줄에서 다시 전달한 뒤 그 줄의 실패 표시와 단추를 바꾼다
   * (chat-paging 설계 「실패와 일관성」). 끝부분 안이면 묻지 않는다.
   */
  async function refreshAround(id: string, version: number, messageId: number) {
    if (tailLow.current !== null && messageId >= tailLow.current) return;
    const page = await readMessagePage(id, { around: messageId });
    if (selectionVersion.current !== version) return;
    applyMessagePage(
      {
        setTurns,
        turnsRef,
        setPages,
        tailLow,
        setTailStart,
        settleHistoryRead,
      },
      page,
      {
        around: messageId,
      },
    );
  }

  return {
    ensureConversation,
    assignConversationId,
    beginObserving,
    handOffInterruptedStream,
    settleInterruptedStream,
    settleFinishedActivity,
    releaseObserving,
    refreshMessages,
    refreshAround,
  };
}
export type ConversationHistory = ReturnType<typeof useConversationHistory>;
