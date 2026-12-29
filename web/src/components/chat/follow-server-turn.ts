"use client";

import { fetchRunningTurn } from "@/lib/chat-api";
import type { ErrorPayload, RunningTurn } from "./conversation-session-types";
import { readPayload } from "./conversation-session-helpers";
import {
  INTERRUPTED_RECHECK_INTERVAL_MS,
  recheckUntilKnown,
  waitFor,
} from "./interrupted-recheck";
import {
  applyMessagePage,
  PageError,
  readMessagePage,
} from "./use-message-pages";
import type { MessagePage } from "@/lib/message-pages";
import type { Turn } from "./message-types";
import type { ConversationSessionState } from "./use-conversation-session-state";
import type { ConversationHistory } from "./use-conversation-history";

type Context = Pick<
  ConversationSessionState,
  | "conversationIdRef"
  | "sentTurnToken"
  | "autoTurn"
  | "observedTurnFilter"
  | "followAttempt"
  | "selectionVersion"
  | "setNotFound"
  | "setTurns"
  | "turnsRef"
  | "setPages"
  | "tailLow"
  | "setTailStart"
  | "settleHistoryRead"
  | "openedQuestion"
  | "closeOpenedQuestion"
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
  followAttempt,
  selectionVersion,
  setNotFound,
  setTurns,
  turnsRef,
  setPages,
  tailLow,
  setTailStart,
  settleHistoryRead,
  openedQuestion,
  closeOpenedQuestion,
  beginObserving,
}: Context) {
  /** 대화를 옮겼거나 다른 길이 이미 답을 그린다. 이 물음이 할 일이 없다. */
  const settled = (id: string) =>
    conversationIdRef.current !== id ||
    autoTurn.current !== null ||
    observedTurnFilter.current !== null;
  /** 보낸 요청이 도는 중이다. 서버가 거절할 수도 있어 답을 그리기 시작했다는 뜻은 아니다. */
  const sending = () => sentTurnToken.current !== null;
  const drawing = (id: string) => settled(id) || sending();

  /**
   * 물은 결과를 반영한다. `running` 이 null 이면 묻지 못한 것이라 이력만 읽는다. 보낸 요청이 도는 중이거나 끝난 답이 든 이력을
   * 읽지 못해 반영하지 못했으면 false 다. 그대로 두면 그 답을 그릴 길이 없으므로 부른 쪽이 다시 묻는다.
   *
   * @param opened 묻기 전에 답을 기다리던 질문이다. 돌지 않는다는 답이면 이 질문만 그만 기다린다. 묻는 사이 열린 질문은 남긴다
   */
  async function applyAsked(
    id: string,
    version: number,
    running: RunningTurn | "missing" | null,
    opened: number | null,
  ): Promise<boolean> {
    if (selectionVersion.current !== version) return true;
    if (running === "missing") {
      // 그사이 대화가 지워졌다. 첫 조회와 같은 「찾지 못함」 화면으로 간다.
      setNotFound(true);
      return true;
    }
    if (drawing(id)) return settled(id);
    // 이력을 먼저 읽어 다시 시도 글을 그린 뒤 도는 답을 본다. 보는 동안 온 그 turn 의 SSE 사건은 보는 중 걸러 낸다.
    // 읽는 사이에 SSE 로 답이 시작됐거나 사람이 새 글을 보냈으면 이력을 덮지 않는다. 덮으면 그 임시 답과 임시 질문이 지워진다.
    // 이력을 읽지 못하면 반영만 건너뛰고, 이미 확인한 도는 실행은 그대로 본다. 보지 않으면 그 답이 끝날 때까지 진행 표시와 중지가 없다.
    let page: MessagePage<Turn> | null = null;
    // 서버가 4xx 로 답했으면 다시 읽어도 같다. 닿지 못했거나 5xx 면 다시 읽는다.
    let readable = true;
    try {
      page = await readMessagePage(id, null);
    } catch (reason) {
      readable = !(
        reason instanceof PageError &&
        reason.status !== undefined &&
        reason.status < 500
      );
    }
    if (selectionVersion.current !== version) return true;
    if (drawing(id)) return settled(id);
    if (page !== null)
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
        null,
      );
    if (running?.running) {
      beginObserving(id, version, running);
      return true;
    }
    // 연결이 끊긴 사이 실패나 끝 사건을 놓친 질문이다.
    if (running !== null && openedQuestion.current === opened)
      closeOpenedQuestion();
    return page !== null || !readable;
  }

  /**
   * 도는 turn 을 묻지 못했을 때 서버에 다시 닿을 때까지 뒤에서 묻는다. 닿으면 이력을 다시 읽고, 돌고 있으면 다시 본다.
   *
   * <p>그사이 다른 길로 답을 그리기 시작했으면 멈춘다. 보낸 요청이 도는 동안에는 끝내지 않고 이번 물음만 건너뛴다. 횟수와 간격은 `interrupted-recheck.ts` 가 갖고, 그보다 오래 닿지
   * 않으면 대화 단위 SSE 도 끊긴 것이라 다시 붙은 뒤의 `followServerTurn` 이 맞춘다. 새로 부르면 앞의 묻기는 그만둔다.
   */
  async function followWhenReachable(id: string) {
    const version = selectionVersion.current;
    const attempt = ++followAttempt.current;
    const over = () =>
      followAttempt.current !== attempt ||
      selectionVersion.current !== version ||
      settled(id);
    // 방금 묻지 못했으므로 한 번 쉬고 묻는다.
    await waitFor(INTERRUPTED_RECHECK_INTERVAL_MS);
    await recheckUntilKnown(async () => {
      if (over()) return true;
      if (sending()) return null;
      const opened = openedQuestion.current;
      const running = await askRunningTurn(id);
      if (over()) return true;
      if (running === null) return null;
      return (await applyAsked(id, version, running, opened)) || null;
    });
  }

  async function followServerTurn(id: string) {
    if (drawing(id)) return;
    const version = selectionVersion.current;
    const opened = openedQuestion.current;
    const running = await askRunningTurn(id);
    const applied = await applyAsked(id, version, running, opened);
    if (
      (running === null || !applied) &&
      selectionVersion.current === version &&
      !settled(id)
    )
      void followWhenReachable(id);
  }

  return { followServerTurn, followWhenReachable };
}

/**
 * 도는 turn 을 한 번 묻는다. 대화가 지워졌으면 `missing`, 서버에 닿지 못했거나 5xx 라 모르면 null 이다. 그 밖의 4xx 는 다시
 * 물어도 같으므로 돌지 않는 것으로 본다.
 */
export async function askRunningTurn(
  id: string,
): Promise<RunningTurn | "missing" | null> {
  try {
    const response = await fetchRunningTurn(id);
    if (response.ok) return await readPayload<RunningTurn>(response);
    if (response.status >= 500) return null;
    if (response.status === 404) {
      const payload = await readPayload<ErrorPayload>(response).catch(
        () => null,
      );
      if (payload?.code === "CONVERSATION_NOT_FOUND") return "missing";
    }
    return { running: false, executionId: null, startedAt: null };
  } catch {
    return null;
  }
}

export type ServerTurnFollower = ReturnType<typeof followServerTurnOf>;
