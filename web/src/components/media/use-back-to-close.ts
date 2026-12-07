"use client";

import { useCallback, useEffect, useRef } from "react";

/** 이 화면이 넣은 이력 칸에 적는 표시다. 같은 칸을 두 번 넣지 않게 한다. */
const LAYER_KEY = "__backToClose";

/**
 * 열린 동안 이력에 한 칸을 넣어 휴대폰의 뒤로 가기가 이 층(큰 사진 보기, 고르기)만 닫게 한다(스펙 workspace DECISION44).
 *
 * <p>뒤로 가기면 브라우저가 이미 칸을 뺐으므로 `onBack` 만 부른다. 닫기 단추와 Esc 는 돌려준 `close` 를 불러 `history.back()` 으로
 * 칸을 빼고, 그 뒤의 `popstate` 에서 `onBack` 이 불린다. 다른 화면으로 가는 단추는 `router.replace` 로 넣은 칸을 덮는다.
 */
export function useBackToClose(open: boolean, onBack: () => void) {
  const latest = useRef(onBack);
  const pushed = useRef(false);
  useEffect(() => {
    latest.current = onBack;
  });
  useEffect(() => {
    if (!open) return;
    const state: unknown = window.history.state;
    const marked =
      typeof state === "object" &&
      state !== null &&
      LAYER_KEY in (state as Record<string, unknown>);
    if (!marked) {
      // Next.js 가 이력 칸에 둔 내부 값을 그대로 옮겨 앞 칸으로 돌아갈 때 라우터가 화면을 다시 읽지 않게 한다.
      window.history.pushState(
        { ...(state as Record<string, unknown> | null), [LAYER_KEY]: true },
        "",
      );
    }
    pushed.current = true;
    function handlePop() {
      if (!pushed.current) return;
      pushed.current = false;
      latest.current();
    }
    window.addEventListener("popstate", handlePop);
    return () => window.removeEventListener("popstate", handlePop);
  }, [open]);
  /** 넣은 칸을 빼며 닫는다. 칸이 없으면 바로 닫는다. */
  return useCallback(() => {
    if (pushed.current) window.history.back();
    else latest.current();
  }, []);
}
