"use client";

import { useRef, useState } from "react";

/**
 * 서버가 답을 열었다고 알려 준 질문을 기억한다.
 *
 * <p>대기 줄에 넣은 글(할 일의 「지금 하기」 도 같다)은 `user` 사건으로 먼저 저장된 질문이 오고, 서버가 실행을 만든 뒤에 `started` 가 온다. 그
 * 사이에는 답 줄도 보내는 중 표시도 없어, 이 기억이 없으면 돌고 있는 답을 「답을 받지 못했어요」 로 그린다. 답이 시작하거나 실패하거나 끝났다고
 * 알면 잊는다.
 */
export function useOpenedQuestion() {
  const [openedQuestionId, setOpenedQuestionId] = useState<number | null>(null);
  /** 요청을 보내기 전의 값을 읽는다. 부르는 자리의 렌더가 낡았을 수 있다 */
  const openedQuestion = useRef<number | null>(null);

  function openQuestion(messageId: number) {
    openedQuestion.current = messageId;
    setOpenedQuestionId(messageId);
  }

  /** 답이 시작했거나 더 오지 않는다. */
  function closeOpenedQuestion() {
    openedQuestion.current = null;
    setOpenedQuestionId(null);
  }

  return {
    openedQuestionId,
    openedQuestion,
    openQuestion,
    closeOpenedQuestion,
  };
}
