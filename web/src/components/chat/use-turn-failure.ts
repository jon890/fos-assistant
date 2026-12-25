"use client";

import { useRef, useState } from "react";
import type { Turn } from "./message-types";
import { answersFailure, newestAnswerId } from "./newest-answer";

/** 실패한 turn 을 가리키는 값이다. 아는 것만 준다 */
export type FailedTurn = {
  /** `started` 로 받은 실행 번호다 */
  executionId?: number | null;
  /** 실행이 시작하지 못했을 때, 답을 받지 못한 질문의 메시지 번호다 */
  questionId?: number | null;
  /** 실패를 안 뒤 이력을 이미 읽었다. 거기에 이 turn 의 답은 없었다 */
  historyRead?: boolean;
  /** 이력을 읽지 못해 덧붙인 안내다. 이력을 읽으면 이 글만 뺀다 */
  unreadNote?: string;
};

type TurnFailure = FailedTurn & {
  message: string;
  /** 실행도 질문도 모를 때 이보다 새 답이 오면 이어진 것으로 본다. 오류 뒤에 이력을 아직 읽지 않았으면 null 이다 */
  answeredUpTo: number | null;
};

/** 입력창 위의 글이다. 한 번에 하나만 보인다 */
type ComposerNotice =
  | ({ kind: "turn" } & TurnFailure)
  /** 이력을 읽지 못했다 */
  | { kind: "history"; message: string }
  /** 사진이나 취소처럼 turn 과 상관없는 오류다 */
  | { kind: "other"; message: string };

type Shown = { list: TurnFailure | null; composer: ComposerNotice | null };

const NOTHING: Shown = { list: null, composer: null };

/**
 * 대화 화면에 알리는 오류 글과, 그 글을 언제 지울지를 갖는다.
 *
 * <p>turn 의 실패는 두 자리에 뜬다. 질문이 저장돼 있으면 목록 끝(`reportTurnError`), 답 자리가 없으면 입력창 위
 * (`reportComposerTurnError`)다. 새 turn 이 시작하거나 도는 turn 을 보기 시작하면 부른 쪽이 `clearTurnFailure` 로 지운다. 사건 없이
 * 이력으로만 답을 받는 길이 여럿이라, 실패한 turn 이 답을 받았는지는 최근 이력을 읽을 때마다 `settleHistoryRead` 가 본다.
 * 이력을 읽지 못한 글(`reportHistoryError`)도 그때 지운다. 그 밖의 오류(`setError`)는 그대로 둔다.
 *
 * @param onAnswered 답을 받아 turn 의 글을 지울 때 함께 부른다
 */
export function useTurnFailure(onAnswered: () => void) {
  const [shown, setShown] = useState<Shown>(NOTHING);
  /** 이력을 읽는 동안에도 마지막 값을 보게 한다. 부르는 자리의 렌더가 낡았을 수 있다 */
  const shownRef = useRef<Shown>(NOTHING);
  /** 마지막으로 읽은 이력의 가장 새 답이다 */
  const newestReadRef = useRef(0);

  function show(change: Partial<Shown>) {
    shownRef.current = { ...shownRef.current, ...change };
    setShown(shownRef.current);
  }

  function failureOf(message: string, failed: FailedTurn): TurnFailure {
    return {
      ...failed,
      message,
      answeredUpTo: failed.historyRead ? newestReadRef.current : null,
    };
  }

  /** 입력창 위의 글을 바꾸거나 지운다. */
  function setError(message: string | null) {
    show({ composer: message === null ? null : { kind: "other", message } });
  }

  /** 이력을 읽지 못했다고 입력창 위에 알린다. */
  function reportHistoryError(message: string) {
    show({ composer: { kind: "history", message } });
  }

  /** 질문이 저장된 turn 의 실패를 목록 끝에 알린다. */
  function reportTurnError(message: string, failed: FailedTurn) {
    show({ list: failureOf(message, failed) });
  }

  /** 답 자리가 없는 turn 의 실패를 입력창 위에 알린다. */
  function reportComposerTurnError(message: string, failed: FailedTurn = {}) {
    show({ composer: { kind: "turn", ...failureOf(message, failed) } });
  }

  function clearTurnFailure() {
    const { composer } = shownRef.current;
    show({
      list: null,
      composer: composer?.kind === "turn" ? null : composer,
    });
  }

  /** 최근 이력을 읽었다. `turns` 는 화면의 줄에 합친 값이다. */
  function settleHistoryRead(turns: Turn[]) {
    newestReadRef.current = newestAnswerId(turns);
    const { list, composer } = shownRef.current;
    if (list === null && composer === null) return;
    const settle = <T extends TurnFailure>(failure: T): T | null =>
      answersFailure(turns, failure)
        ? null
        : {
            ...failure,
            unreadNote: undefined,
            answeredUpTo: failure.answeredUpTo ?? newestReadRef.current,
          };
    const nextList = list && settle(list);
    const nextComposer =
      composer?.kind === "turn"
        ? settle(composer)
        : composer?.kind === "history"
          ? null
          : composer;
    show({ list: nextList, composer: nextComposer });
    if (
      (list !== null && nextList === null) ||
      (composer?.kind === "turn" && nextComposer === null)
    )
      onAnswered();
  }

  return {
    error: textOf(shown.composer),
    setError,
    reportHistoryError,
    reportComposerTurnError,
    turnError: textOf(shown.list),
    reportTurnError,
    clearTurnFailure,
    settleHistoryRead,
  };
}

function textOf(notice: { message: string; unreadNote?: string } | null) {
  if (notice === null) return null;
  return notice.unreadNote
    ? `${notice.message} ${notice.unreadNote}`
    : notice.message;
}
