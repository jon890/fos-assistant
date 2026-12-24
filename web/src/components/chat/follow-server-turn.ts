"use client";

import { fetchRunningTurn } from "@/lib/chat-api";
import type { ErrorPayload, RunningTurn } from "./conversation-session-types";
import { readPayload } from "./conversation-session-helpers";
import { applyMessagePage, readMessagePage } from "./use-message-pages";
import type { ConversationSessionState } from "./use-conversation-session-state";
import type { ConversationHistory } from "./use-conversation-history";

type Context = Pick<
  ConversationSessionState,
  | "conversationIdRef"
  | "sentTurnToken"
  | "autoTurn"
  | "observedTurnFilter"
  | "selectionVersion"
  | "setNotFound"
  | "setTurns"
  | "turnsRef"
  | "setPages"
  | "tailLow"
  | "setTailStart"
> &
  Pick<ConversationHistory, "beginObserving">;

/**
 * 서버가 연 turn 을 받는 함수를 만든다. 대기 줄에 넣은 글로 연 turn(eval-screen-actions 설계 「다시 시도」)과, 대화 단위 SSE 가 끊긴 사이
 * 열린 자동 turn 이 쓴다. 그 turn 은 대화 단위 SSE 가 그리는 지금 길로 오고, 이 함수는 SSE 가 붙기 전에 열려 사건을 놓친 turn 만 맞춘다.
 * 이 화면이 이미 그리는 turn 이 있으면 아무것도 하지 않는다. 이력을 다시 읽고, 돌고 있으면 보는 중 상태로 넘겨 폴링이 그린다. 아직 열리지
 * 않은 turn 은 뒤에 오는 SSE 사건이 연다.
 *
 * <p>실행 번호(`currentExecutionId`)는 답이 끝난 뒤에도 남으므로 그리는 중인지를 그것으로 판단하지 않는다.
 */
export function followServerTurnOf({
  conversationIdRef,
  sentTurnToken,
  autoTurn,
  observedTurnFilter,
  selectionVersion,
  setNotFound,
  setTurns,
  turnsRef,
  setPages,
  tailLow,
  setTailStart,
  beginObserving,
}: Context) {
  return async function followServerTurn(id: string) {
    const drawing = () =>
      conversationIdRef.current !== id ||
      sentTurnToken.current !== null ||
      autoTurn.current !== null ||
      observedTurnFilter.current !== null;
    if (drawing()) return;
    const version = selectionVersion.current;
    let running: RunningTurn | null = null;
    try {
      const response = await fetchRunningTurn(id);
      if (response.ok) running = await readPayload<RunningTurn>(response);
      else if (response.status === 404) {
        const payload = await readPayload<ErrorPayload>(response).catch(
          () => null,
        );
        // 그사이 대화가 지워졌다. 첫 조회와 같은 「찾지 못함」 화면으로 간다.
        if (payload?.code === "CONVERSATION_NOT_FOUND") {
          if (selectionVersion.current === version) setNotFound(true);
          return;
        }
      }
    } catch {
      // 묻지 못하면 돌지 않는 것으로 보고 이력만 읽는다.
    }
    if (selectionVersion.current !== version || drawing()) return;
    // 이력을 먼저 읽어 다시 시도 글을 그린 뒤 도는 답을 본다. 보는 동안 온 그 turn 의 SSE 사건은 보는 중 걸러 낸다.
    // 읽는 사이에 SSE 로 답이 시작됐거나 사람이 새 글을 보냈으면 이력을 덮지 않는다. 덮으면 그 임시 답과 임시 질문이 지워진다.
    // 이력을 읽지 못하면 반영만 건너뛰고, 이미 확인한 도는 실행은 그대로 본다. 보지 않으면 그 답이 끝날 때까지 진행 표시와 중지가 없다.
    const page = await readMessagePage(id, null).catch(() => null);
    if (selectionVersion.current !== version || drawing()) return;
    if (page !== null)
      applyMessagePage(
        { setTurns, turnsRef, setPages, tailLow, setTailStart },
        page,
        null,
      );
    if (running?.running) beginObserving(id, version, running);
  };
}

export type FollowServerTurn = ReturnType<typeof followServerTurnOf>;
