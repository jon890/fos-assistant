"use client";

import { useEffect, useRef } from "react";
import { USE_CASE_PROMPT_KEY } from "@/lib/use-cases";

/**
 * 사용 사례 탭의 「시작하기」 가 탭 사이 저장소에 남긴 글을 꺼내 지우고 한 번 보낸다(single-chat-ui design 「사용 사례」).
 *
 * <p>`ready` 는 기본 대화의 이력을 다 읽었을 때 참이다. 답이 도는 중이면 보내기가 대기열로 넣는다(spec DECISION23).
 * 저장소를 막은 브라우저에서는 꺼낼 글이 없으므로 아무것도 하지 않는다.
 */
export function useUseCaseHandoff(
  ready: boolean,
  send: (text: string) => void,
): void {
  const taken = useRef(false);
  const sendRef = useRef(send);
  useEffect(() => {
    sendRef.current = send;
  });
  useEffect(() => {
    if (!ready || taken.current) return;
    taken.current = true;
    let text: string | null = null;
    try {
      text = sessionStorage.getItem(USE_CASE_PROMPT_KEY);
      if (text !== null) sessionStorage.removeItem(USE_CASE_PROMPT_KEY);
    } catch {
      return;
    }
    if (text?.trim()) sendRef.current(text);
  }, [ready]);
}
