"use client";

import { useState } from "react";
import type { Turn } from "./message-types";
import { newestAnswerId } from "./newest-answer";

/**
 * 대화 화면에 알리는 오류 글이다. turn 이 실패해 뜬 글은 그 일이 이어지면 지우고, 사진이나 취소의 오류(`setError`)는 그대로 둔다.
 *
 * <p>turn 의 실패는 두 자리에 뜬다. 질문이 저장돼 있으면 목록 끝(`turnError`), 답 자리가 없으면 입력창 위(`reportComposerTurnError`)다.
 * 새 turn 이 시작하거나 도는 turn 을 보기 시작하면 부른 쪽이 `clearTurnFailure` 로 지운다. 사건 없이 이력으로만 답을 받은 길이 여럿이라,
 * 알린 뒤에 더 새 답을 받았는지는 그릴 때 여기서 본다.
 *
 * @param loading 처음 이력을 읽는 중이다. 앞선 답을 새 답으로 잘못 보지 않게 기다린다
 * @param onAnswered 새 답을 받아 글을 지울 때 함께 부른다
 */
export function useTurnFailure(
  turns: Turn[],
  loading: boolean,
  onAnswered: () => void,
) {
  const [otherError, setOtherError] = useState<string | null>(null);
  const [composerTurnError, setComposerTurnError] = useState<string | null>(
    null,
  );
  const [turnError, setTurnError] = useState<string | null>(null);
  /** 떠 있는 실패 글과, 그것을 처음 그릴 때 있던 가장 새 답의 번호다 */
  const [shown, setShown] = useState<{
    message: string;
    answerId: number;
  } | null>(null);

  /** 입력창 위의 글을 바꾸거나 지운다. */
  function setError(message: string | null) {
    setComposerTurnError(null);
    setOtherError(message);
  }

  /** 답 자리가 없는 turn 의 실패를 입력창 위에 알린다. */
  function reportComposerTurnError(message: string) {
    setOtherError(null);
    setComposerTurnError(message);
  }

  function clearTurnFailure() {
    setComposerTurnError(null);
    setTurnError(null);
  }

  const message = turnError ?? composerTurnError;
  if (message === null) {
    if (shown !== null) setShown(null);
  } else if (!loading) {
    const answerId = newestAnswerId(turns);
    if (shown?.message !== message) {
      setShown({ message, answerId });
    } else if (answerId > shown.answerId) {
      setShown(null);
      clearTurnFailure();
      onAnswered();
    }
  }

  return {
    error: otherError ?? composerTurnError,
    setError,
    reportComposerTurnError,
    turnError,
    setTurnError,
    clearTurnFailure,
  };
}
